package io.github.joaosnet.spotube.twinscrobble.spotube_plugin_twinscrobble.core

import io.github.joaosnet.spotube.twinscrobble.spotube_plugin_twinscrobble.core.model.PendingScrobble
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.supervisorScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import org.spotube.plugin_interfaces.host_apis.PersistedStorageAPI

/** Result of one play for one provider, used for logs and tests. */
enum class ProviderReport {
    /** The play (and any queued plays that fit) reached the service. */
    SENT,
    /** The service is not connected; nothing was done. */
    SKIPPED,
    /** The user paused this service; the play is not sent and not kept. */
    PAUSED,
    /** Kept in the retry queue: rate limited, offline, server error, timeout or expired sign-in. */
    QUEUED,
    /** The service refused the play for good; it was dropped. */
    DROPPED,
}

/** Why the last request to a service did not deliver; [at] is Unix milliseconds. */
@Serializable
data class LastError(val kind: String, val detail: String? = null, val at: Long) {
    companion object {
        /** Network or server problem: the plays are kept and sent later. */
        const val RETRY = "retry"
        const val TIMEOUT = "timeout"
        /** The service refused the play for good. */
        const val REJECTED = "rejected"
    }
}

/** Delivery state of one connected service, shown on the plugin's page. */
@Serializable
data class SyncState(
    val queued: Int = 0,
    val paused: Boolean = false,
    /** Unix milliseconds until which the service asked us to wait. */
    val blockedUntil: Long? = null,
    val error: LastError? = null,
)

/**
 * Sends each play to every connected provider. Providers run in parallel and in isolation: one
 * that fails, is slow or is rate limited never stops the others, and nothing is thrown back to
 * Spotube's player. Plays that could not be delivered stay in a small per-provider queue that is
 * sent after the next successful request, when Spotube starts, or when the user asks for it.
 *
 * Three rules keep the user's choices true while requests are running:
 *  - a play belongs to the account it was heard on: it is sent only with that account's
 *    credentials, and is dropped when the user connects another one;
 *  - the pause is checked right before every request;
 *  - a delivered play is never queued again, whatever goes wrong while tidying up afterwards.
 */
class DualScrobbler(
    private val providers: List<ScrobbleProvider>,
    private val storage: PersistedStorageAPI,
    private val nowMs: () -> Long,
    private val log: (String) -> Unit = {},
    private val providerTimeoutMs: Long = PROVIDER_TIMEOUT_MS,
    /** A storage that never answers must not hold a service, a sign-in or the page forever. */
    private val storageTimeoutMs: Long = STORAGE_TIMEOUT_MS,
) {
    private class Lane(val provider: ScrobbleProvider) {
        val id get() = provider.id
        /** Held during network requests, so one service gets one request at a time. */
        val sending = Mutex()
        /** Held only for short storage work, so pausing or disconnecting never waits for a request. */
        val state = Mutex()
        /** Changes when another account is connected or this one is disconnected. */
        var account = 0
        /** Also changes when the same account signs in again. */
        var signIn = 0
        /** Delivered plays that could not be removed from the stored queue yet. */
        val settled = mutableSetOf<PlayKey>()
    }

    private data class PlayKey(val timestamp: Long, val artist: String, val track: String)

    /** Whether the next request may go out, decided right before it. */
    private sealed interface Clearance {
        class Go(val session: ProviderSession, val signIn: Int, val plays: List<PendingScrobble>) : Clearance
        data object Paused : Clearance
        data object Blocked : Clearance
        /** Disconnected, or another account is connected now. */
        data object Gone : Clearance
    }

    /** A request's answer (null = none in time) and the sign-in that made it. */
    private class Reply(val outcome: SendOutcome?, val signIn: Int)

    private val lanes = providers.map(::Lane)
    private fun lane(providerId: String) = lanes.firstOrNull { it.id == providerId }

    suspend fun submit(play: PendingScrobble): Map<String, ProviderReport> = supervisorScope {
        lanes.map { lane -> async { lane.id to submitTo(lane, play) } }.awaitAll().toMap()
    }

    private suspend fun submitTo(lane: Lane, play: PendingScrobble): ProviderReport {
        // The account and the pause that count are the ones at the moment the play arrives, not
        // the ones found after waiting for the requests ahead of it.
        val account = lane.account
        var accepted = false
        return try {
            when (clearance(lane, account)) {
                Clearance.Gone -> ProviderReport.SKIPPED
                Clearance.Paused -> ProviderReport.PAUSED
                else -> {
                    accepted = true
                    lane.sending.holding { deliver(lane, account, play) }
                }
            }
        } catch (error: CancellationException) {
            throw error
        } catch (error: Throwable) {
            if (accepted) {
                log("[${lane.id}] unexpected error; play kept for retry")
                runCatching { keep(lane, account, play, LastError.RETRY) }
                ProviderReport.QUEUED
            } else {
                // Perhaps the user paused this service: a play that may be private is never kept.
                log("[${lane.id}] could not read the pause; play not sent")
                ProviderReport.DROPPED
            }
        }
    }

    private suspend fun deliver(lane: Lane, account: Int, play: PendingScrobble): ProviderReport {
        var stopped: Clearance? = null
        var reply: Reply? = null
        withTimeoutOrNull(providerTimeoutMs) {
            // Spotube only calls the plugin once the play qualifies as a scrobble, so "now playing"
            // is sent at that moment, while the track is still playing.
            val first = clearance(lane, account)
            if (first is Clearance.Go) {
                val nowPlaying = request { first.session.nowPlaying(play) }
                if (nowPlaying is SendOutcome.RateLimited) {
                    reply = Reply(nowPlaying, first.signIn)
                } else {
                    if (nowPlaying != SendOutcome.Ok) log("[${lane.id}] now playing not sent: ${describe(nowPlaying)}")
                    val second = clearance(lane, account)
                    if (second is Clearance.Go) reply = Reply(request { second.session.scrobble(listOf(play)) }, second.signIn)
                    else stopped = second
                }
            } else {
                stopped = first
            }
        }
        // From here on the answer is known: nothing below may turn a delivered play into a queued one.
        return when (stopped) {
            null -> {
                val report = conclude(lane, account, play, reply ?: Reply(null, lane.signIn))
                if (report == ProviderReport.SENT) flushSafely(lane, account)
                report
            }
            Clearance.Gone -> ProviderReport.SKIPPED
            else -> {
                // Paused or blocked after the play arrived: it waits with the others.
                log("[${lane.id}] play queued")
                keep(lane, account, play)
                ProviderReport.QUEUED
            }
        }
    }

    private suspend fun conclude(lane: Lane, account: Int, play: PendingScrobble, reply: Reply): ProviderReport =
        when (val outcome = reply.outcome) {
            SendOutcome.Ok -> {
                tidy(lane) { whileConnected(lane, account) { clearErrors(lane) } }
                ProviderReport.SENT
            }
            is SendOutcome.Rejected -> {
                tidy(lane) { noteOutcome(lane, account, reply) }
                ProviderReport.DROPPED
            }
            else -> {
                keep(lane, account, play)
                tidy(lane) { noteOutcome(lane, account, reply) }
                if (outcome == null) log("[${lane.id}] timed out; play kept for retry")
                ProviderReport.QUEUED
            }
        }

    /**
     * Sends the waiting plays now, without waiting for a new one: when Spotube starts, after a new
     * sign-in and from the page's "Try now". A pause or a rate limit is respected. Never throws.
     */
    suspend fun retryQueued(which: String? = null) = supervisorScope {
        lanes.filter { which == null || it.id == which }.map { lane ->
            async { lane.sending.holding { flushSafely(lane, lane.account) } }
        }.awaitAll()
        Unit
    }

    private suspend fun flushSafely(lane: Lane, account: Int) {
        try {
            val finished = withTimeoutOrNull(providerTimeoutMs) {
                flushQueue(lane, account)
                true
            }
            if (finished == null) {
                log("[${lane.id}] retry timed out; plays kept")
                whileConnected(lane, account) { noteError(lane, LastError.TIMEOUT) }
            }
        } catch (error: CancellationException) {
            throw error
        } catch (error: Throwable) {
            log("[${lane.id}] retry failed: unexpected error")
        }
    }

    private suspend fun flushQueue(lane: Lane, account: Int) {
        var batchSize = lane.provider.maxBatch
        var sending = true
        while (sending) {
            val next = clearance(lane, account, batchSize)
            sending = next is Clearance.Go && next.plays.isNotEmpty()
            if (next is Clearance.Go && next.plays.isNotEmpty()) {
                val reply = Reply(request { next.session.scrobble(next.plays) }, next.signIn)
                val outcome = reply.outcome
                if (outcome is SendOutcome.Rejected && next.plays.size > 1) {
                    // One bad play makes the service refuse the whole batch: split it to lose only that one.
                    batchSize = next.plays.size / 2
                } else if (outcome == SendOutcome.Ok || outcome is SendOutcome.Rejected) {
                    if (lane.account == account) lane.settled += next.plays.map(::keyOf)
                    tidy(lane) {
                        whileConnected(lane, account) {
                            dropSettled(lane)
                            if (outcome == SendOutcome.Ok) clearErrors(lane)
                        }
                        if (outcome != SendOutcome.Ok) noteOutcome(lane, account, reply)
                    }
                } else {
                    tidy(lane) { noteOutcome(lane, account, reply) }
                    sending = false
                }
            }
        }
    }

    /** Checks account, pause and rate limit, and takes the credentials, in one step. */
    private suspend fun clearance(lane: Lane, account: Int, batchSize: Int = 0): Clearance = withState(lane) {
        val session = if (lane.account == account) lane.provider.session() else null
        when {
            session == null -> Clearance.Gone
            isPaused(lane.id) -> Clearance.Paused
            nowMs() < blockedUntil(lane) -> Clearance.Blocked
            else -> Clearance.Go(session, lane.signIn, if (batchSize > 0) nextBatch(lane, batchSize) else emptyList())
        }
    }

    /** Short storage work on one service, one at a time. Throws when the storage does not answer in time. */
    private suspend fun <T> withState(lane: Lane, work: suspend () -> T): T {
        val done = withTimeoutOrNull(storageTimeoutMs) { Done(lane.state.holding(work)) }
        return (done ?: error("storage did not answer in time")).value
    }

    private class Done<T>(val value: T)

    private suspend fun nextBatch(lane: Lane, size: Int): List<PendingScrobble> {
        val stored = loadQueue(lane.provider)
        val minTimestamp = lane.provider.maxAgeSeconds?.let { nowMs() / 1000 - it }
        val queue = stored.filter { (minTimestamp == null || it.timestamp >= minTimestamp) && keyOf(it) !in lane.settled }
        if (queue.size != stored.size) saveQueue(lane, queue)
        return queue.take(size)
    }

    private suspend fun request(call: suspend () -> SendOutcome): SendOutcome = try {
        call()
    } catch (error: CancellationException) {
        throw error
    } catch (error: Throwable) {
        SendOutcome.Retryable("unexpected error")
    }

    /** Storage work after an answer: it completes even if the caller leaves, and its failure changes nothing. */
    private suspend fun tidy(lane: Lane, work: suspend () -> Unit) = withContext(NonCancellable) {
        try {
            if (withTimeoutOrNull(providerTimeoutMs) { work(); true } == null) log("[${lane.id}] storage is slow")
        } catch (error: Throwable) {
            log("[${lane.id}] could not update the stored state")
        }
    }

    /** Runs [work] only while the account that started the request is still the connected one. */
    private suspend fun whileConnected(lane: Lane, account: Int, work: suspend () -> Unit) = withState(lane) {
        if (lane.account == account && lane.provider.isConfigured()) work()
    }

    private suspend fun keep(lane: Lane, account: Int, play: PendingScrobble, error: String? = null) =
        whileConnected(lane, account) {
            val merged = (loadQueue(lane.provider) + play).distinctBy(::keyOf).takeLast(MAX_QUEUE)
            saveQueue(lane, merged)
            if (error != null) noteError(lane, error)
        }

    private suspend fun noteOutcome(lane: Lane, account: Int, reply: Reply) = whileConnected(lane, account) {
        when (val outcome = reply.outcome) {
            null -> noteError(lane, LastError.TIMEOUT)
            SendOutcome.Ok -> Unit
            is SendOutcome.RateLimited -> {
                log("[${lane.id}] rate limited for ${outcome.retryAfterMs / 1000}s")
                val until = nowMs() + outcome.retryAfterMs.coerceIn(1_000L, MAX_BLOCK_MS)
                storage.putString(StorageKeys.blockedUntil(lane.id), until.toString())
            }
            is SendOutcome.Retryable -> {
                log("[${lane.id}] will retry: ${outcome.reason}")
                noteError(lane, LastError.RETRY, outcome.reason)
            }
            is SendOutcome.AuthFailed -> {
                log("[${lane.id}] sign-in needed: ${outcome.reason}")
                // An answer to the old token says nothing about the one that replaced it meanwhile.
                if (reply.signIn == lane.signIn) storage.putString(StorageKeys.authError(lane.id), outcome.reason)
            }
            is SendOutcome.Rejected -> {
                log("[${lane.id}] play dropped: ${outcome.reason}")
                noteError(lane, LastError.REJECTED, outcome.reason)
            }
        }
    }

    suspend fun setPaused(providerId: String, paused: Boolean) {
        val lane = lane(providerId) ?: return
        withState(lane) {
            if (paused) storage.putString(StorageKeys.paused(providerId), "true")
            else storage.remove(StorageKeys.paused(providerId))
        }
    }

    /**
     * Replaces the credentials. The waiting plays stay only when [sameAccount] says so; otherwise
     * they belong to someone else and are removed before the new credentials exist.
     *
     * It goes on when the caller leaves, but the storage may fail or stop answering at any step, and
     * then this throws. The order keeps every step safe to stop at: [removeSecret] first removes the
     * old token, and [write] is the very last step and stores the user name before the new token. So
     * a stored token always has its own name and queue, anything less is simply a disconnected
     * service, and a failure is never reported for a sign-in that works.
     */
    suspend fun connect(
        providerId: String,
        sameAccount: suspend () -> Boolean,
        removeSecret: suspend () -> Unit,
        write: suspend () -> Unit,
    ) =
        changeAccount(providerId) { lane ->
            val same = sameAccount()
            lane.signIn++
            removeSecret()
            if (!same) forgetAccount(lane)
            storage.remove(StorageKeys.authError(lane.id))
            write()
        }

    /** Removes the credentials with [remove] and everything stored about the account. */
    suspend fun disconnect(providerId: String, remove: suspend () -> Unit) = changeAccount(providerId) { lane ->
        lane.signIn++
        remove()
        forgetAccount(lane)
        storage.remove(StorageKeys.paused(lane.id))
    }

    private suspend fun changeAccount(providerId: String, change: suspend (Lane) -> Unit) = withContext(NonCancellable) {
        val lane = lanes.first { it.id == providerId }
        withState(lane) { change(lane) }
    }

    private suspend fun forgetAccount(lane: Lane) {
        lane.account++
        lane.settled.clear()
        storage.remove(StorageKeys.queue(lane.id))
        storage.remove(StorageKeys.blockedUntil(lane.id))
        storage.remove(StorageKeys.authError(lane.id))
        storage.remove(StorageKeys.lastError(lane.id))
    }

    /** What the plugin's page shows about one service; null when it is not connected. */
    suspend fun syncState(providerId: String): SyncState? {
        val lane = lane(providerId)?.takeIf { it.provider.isConfigured() } ?: return null
        val error = storage.getString(StorageKeys.lastError(providerId))
            ?.let { raw -> runCatching { Twinscrobble.json.decodeFromString(LastError.serializer(), raw) }.getOrNull() }
        return SyncState(
            queued = loadQueue(lane.provider).count { keyOf(it) !in lane.settled },
            paused = isPaused(providerId),
            blockedUntil = blockedUntil(lane).takeIf { it > nowMs() },
            error = error,
        )
    }

    private suspend fun isPaused(providerId: String) = storage.getString(StorageKeys.paused(providerId)) == "true"

    private suspend fun clearErrors(lane: Lane) {
        storage.remove(StorageKeys.authError(lane.id))
        storage.remove(StorageKeys.lastError(lane.id))
    }

    private suspend fun noteError(lane: Lane, kind: String, detail: String? = null) {
        val error = LastError(kind, detail?.take(MAX_DETAIL), nowMs())
        storage.putString(StorageKeys.lastError(lane.id), Twinscrobble.json.encodeToString(LastError.serializer(), error))
    }

    private suspend fun blockedUntil(lane: Lane): Long =
        storage.getString(StorageKeys.blockedUntil(lane.id))?.toLongOrNull() ?: 0L

    suspend fun loadQueue(provider: ScrobbleProvider): List<PendingScrobble> =
        storage.getString(StorageKeys.queue(provider.id))?.let { raw ->
            runCatching { Twinscrobble.json.decodeFromString(queueSerializer, raw) }.getOrNull()
        }.orEmpty()

    private suspend fun dropSettled(lane: Lane) {
        val stored = loadQueue(lane.provider)
        val left = stored.filter { keyOf(it) !in lane.settled }
        if (left.size != stored.size) saveQueue(lane, left)
        lane.settled.clear()
    }

    private suspend fun saveQueue(lane: Lane, queue: List<PendingScrobble>) {
        if (queue.isEmpty()) storage.remove(StorageKeys.queue(lane.id))
        else storage.putString(StorageKeys.queue(lane.id), Twinscrobble.json.encodeToString(queueSerializer, queue))
    }

    private fun keyOf(play: PendingScrobble) = PlayKey(play.timestamp, play.artist, play.track)

    private fun describe(outcome: SendOutcome) = when (outcome) {
        SendOutcome.Ok -> "ok"
        is SendOutcome.RateLimited -> "rate limited"
        is SendOutcome.Retryable -> outcome.reason
        is SendOutcome.AuthFailed -> outcome.reason
        is SendOutcome.Rejected -> outcome.reason
    }

    companion object {
        const val PROVIDER_TIMEOUT_MS = 20_000L
        const val STORAGE_TIMEOUT_MS = 5_000L
        const val MAX_QUEUE = 500
        const val MAX_DETAIL = 200
        const val MAX_BLOCK_MS = 60 * 60_000L
        private val queueSerializer = ListSerializer(PendingScrobble.serializer())
    }
}

/**
 * Like `withLock`, which is inlined and returns from inside try/finally: QuickJS (Zipline's compiler)
 * rejects the generator code Kotlin/JS emits for that shape ("unconsistent stack size").
 */
private suspend fun <T> Mutex.holding(block: suspend () -> T): T {
    lock()
    val result = runCatching { block() }
    unlock()
    return result.getOrThrow()
}
