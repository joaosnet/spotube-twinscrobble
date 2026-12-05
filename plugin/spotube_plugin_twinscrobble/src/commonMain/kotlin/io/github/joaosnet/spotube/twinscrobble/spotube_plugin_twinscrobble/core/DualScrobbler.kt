package io.github.joaosnet.spotube.twinscrobble.spotube_plugin_twinscrobble.core

import io.github.joaosnet.spotube.twinscrobble.spotube_plugin_twinscrobble.core.model.PendingScrobble
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.supervisorScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.builtins.ListSerializer
import org.spotube.plugin_interfaces.host_apis.PersistedStorageAPI

/** Result of one play for one provider, used for logs and tests. */
enum class ProviderReport {
    /** The play (and any queued plays that fit) reached the service. */
    SENT,
    /** The service is not connected; nothing was done. */
    SKIPPED,
    /** Kept in the retry queue: rate limited, offline, server error, timeout or expired sign-in. */
    QUEUED,
    /** The service refused the play for good; it was dropped. */
    DROPPED,
}

/**
 * Sends each play to every connected provider. Providers run in parallel and in isolation: one
 * that fails, is slow or is rate limited never stops the others, and nothing is thrown back to
 * Spotube's player. Plays that could not be delivered stay in a small per-provider queue that is
 * flushed on the next successful request.
 */
class DualScrobbler(
    private val providers: List<ScrobbleProvider>,
    private val storage: PersistedStorageAPI,
    private val nowMs: () -> Long,
    private val log: (String) -> Unit = {},
    private val providerTimeoutMs: Long = PROVIDER_TIMEOUT_MS,
) {
    private val locks = providers.associate { it.id to Mutex() }

    suspend fun submit(play: PendingScrobble): Map<String, ProviderReport> = supervisorScope {
        providers.map { provider ->
            async {
                val report = try {
                    withTimeoutOrNull(providerTimeoutMs) {
                        locks.getValue(provider.id).withLock { submitTo(provider, play) }
                    } ?: run {
                        log("[${provider.id}] timed out; play kept for retry")
                        enqueue(provider, listOf(play))
                        ProviderReport.QUEUED
                    }
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Throwable) {
                    log("[${provider.id}] unexpected error: ${error.message ?: error::class.simpleName}")
                    runCatching { enqueue(provider, listOf(play)) }
                    ProviderReport.QUEUED
                }
                provider.id to report
            }
        }.awaitAll().toMap()
    }

    private suspend fun submitTo(provider: ScrobbleProvider, play: PendingScrobble): ProviderReport {
        if (!provider.isConfigured()) return ProviderReport.SKIPPED

        val blockedUntil = storage.getString(StorageKeys.blockedUntil(provider.id))?.toLongOrNull() ?: 0L
        if (nowMs() < blockedUntil) {
            log("[${provider.id}] rate limited; play queued")
            enqueue(provider, listOf(play))
            return ProviderReport.QUEUED
        }

        // Spotube only calls the plugin once the play qualifies as a scrobble, so "now playing"
        // is sent at that moment, while the track is still playing.
        when (val nowPlaying = provider.nowPlaying(play)) {
            is SendOutcome.RateLimited -> {
                block(provider, nowPlaying.retryAfterMs)
                enqueue(provider, listOf(play))
                return ProviderReport.QUEUED
            }
            SendOutcome.Ok -> Unit
            else -> log("[${provider.id}] now playing not sent: ${describe(nowPlaying)}")
        }

        val report = handle(provider, listOf(play), provider.scrobble(listOf(play)))
        if (report == ProviderReport.SENT) flushQueue(provider)
        return report
    }

    private suspend fun flushQueue(provider: ScrobbleProvider) {
        val minTimestamp = provider.maxAgeSeconds?.let { nowMs() / 1000 - it }
        var queue = loadQueue(provider).filter { minTimestamp == null || it.timestamp >= minTimestamp }
        saveQueue(provider, queue)
        while (queue.isNotEmpty()) {
            val batch = queue.take(provider.maxBatch)
            val outcome = provider.scrobble(batch)
            when (outcome) {
                SendOutcome.Ok, is SendOutcome.Rejected -> {
                    if (outcome is SendOutcome.Rejected) log("[${provider.id}] dropped ${batch.size} queued plays: ${outcome.reason}")
                    queue = queue.drop(batch.size)
                    saveQueue(provider, queue)
                }
                is SendOutcome.RateLimited -> {
                    block(provider, outcome.retryAfterMs)
                    return
                }
                else -> return
            }
        }
    }

    private suspend fun handle(provider: ScrobbleProvider, plays: List<PendingScrobble>, outcome: SendOutcome): ProviderReport =
        when (outcome) {
            SendOutcome.Ok -> {
                storage.remove(StorageKeys.authError(provider.id))
                ProviderReport.SENT
            }
            is SendOutcome.RateLimited -> {
                block(provider, outcome.retryAfterMs)
                enqueue(provider, plays)
                ProviderReport.QUEUED
            }
            is SendOutcome.Retryable -> {
                log("[${provider.id}] will retry: ${outcome.reason}")
                enqueue(provider, plays)
                ProviderReport.QUEUED
            }
            is SendOutcome.AuthFailed -> {
                log("[${provider.id}] sign-in needed: ${outcome.reason}")
                storage.putString(StorageKeys.authError(provider.id), outcome.reason)
                enqueue(provider, plays)
                ProviderReport.QUEUED
            }
            is SendOutcome.Rejected -> {
                log("[${provider.id}] play dropped: ${outcome.reason}")
                ProviderReport.DROPPED
            }
        }

    private suspend fun block(provider: ScrobbleProvider, retryAfterMs: Long) {
        val until = nowMs() + retryAfterMs.coerceIn(1_000L, MAX_BLOCK_MS)
        log("[${provider.id}] rate limited for ${retryAfterMs / 1000}s")
        storage.putString(StorageKeys.blockedUntil(provider.id), until.toString())
    }

    private suspend fun enqueue(provider: ScrobbleProvider, plays: List<PendingScrobble>) {
        val existing = loadQueue(provider)
        val merged = (existing + plays)
            .distinctBy { Triple(it.timestamp, it.artist, it.track) }
            .takeLast(MAX_QUEUE)
        saveQueue(provider, merged)
    }

    suspend fun loadQueue(provider: ScrobbleProvider): List<PendingScrobble> =
        storage.getString(StorageKeys.queue(provider.id))?.let { raw ->
            runCatching { Twinscrobble.json.decodeFromString(queueSerializer, raw) }.getOrNull()
        }.orEmpty()

    private suspend fun saveQueue(provider: ScrobbleProvider, queue: List<PendingScrobble>) {
        if (queue.isEmpty()) storage.remove(StorageKeys.queue(provider.id))
        else storage.putString(StorageKeys.queue(provider.id), Twinscrobble.json.encodeToString(queueSerializer, queue))
    }

    private fun describe(outcome: SendOutcome) = when (outcome) {
        SendOutcome.Ok -> "ok"
        is SendOutcome.RateLimited -> "rate limited"
        is SendOutcome.Retryable -> outcome.reason
        is SendOutcome.AuthFailed -> outcome.reason
        is SendOutcome.Rejected -> outcome.reason
    }

    companion object {
        const val PROVIDER_TIMEOUT_MS = 20_000L
        const val MAX_QUEUE = 500
        const val MAX_BLOCK_MS = 60 * 60_000L
        private val queueSerializer = ListSerializer(PendingScrobble.serializer())
    }
}
