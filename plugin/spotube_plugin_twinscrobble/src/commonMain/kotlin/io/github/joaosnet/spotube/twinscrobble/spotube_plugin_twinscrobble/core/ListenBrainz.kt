package io.github.joaosnet.spotube.twinscrobble.spotube_plugin_twinscrobble.core

import io.github.joaosnet.spotube.twinscrobble.spotube_plugin_twinscrobble.core.model.LbAdditionalInfo
import io.github.joaosnet.spotube.twinscrobble.spotube_plugin_twinscrobble.core.model.LbListen
import io.github.joaosnet.spotube.twinscrobble.spotube_plugin_twinscrobble.core.model.LbListenType
import io.github.joaosnet.spotube.twinscrobble.spotube_plugin_twinscrobble.core.model.LbSubmitListens
import io.github.joaosnet.spotube.twinscrobble.spotube_plugin_twinscrobble.core.model.LbTrackMetadata
import io.github.joaosnet.spotube.twinscrobble.spotube_plugin_twinscrobble.core.model.LbValidateTokenResponse
import io.github.joaosnet.spotube.twinscrobble.spotube_plugin_twinscrobble.core.model.PendingScrobble
import kotlinx.coroutines.CancellationException
import org.spotube.plugin_interfaces.host_apis.HttpMethod
import org.spotube.plugin_interfaces.host_apis.HttpResponse
import org.spotube.plugin_interfaces.host_apis.PersistedStorageAPI

sealed interface TokenCheck {
    data class Valid(val userName: String) : TokenCheck
    data class Invalid(val message: String) : TokenCheck
    /** [busy]: ListenBrainz answered but asked to wait (HTTP 429) or failed on its side (5xx). */
    data class Unavailable(val message: String, val busy: Boolean = false) : TokenCheck
}

/** Thin client for the ListenBrainz API (https://listenbrainz.readthedocs.io). */
class ListenBrainzClient(
    private val service: Twinscrobble,
    private val baseUrl: String = BASE_URL,
) {
    suspend fun validateToken(token: String): TokenCheck {
        val response = try {
            service.httpClientAPI.request(
                method = HttpMethod.Get,
                url = "$baseUrl/1/validate-token",
                requestHeaders = headers(token),
                body = null,
            )
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            return TokenCheck.Unavailable("Could not reach ListenBrainz: ${error.message ?: error::class.simpleName}")
        }
        if (response.statusCode == 429) return TokenCheck.Unavailable("ListenBrainz is rate limiting requests; try again in a minute", busy = true)
        if (response.statusCode >= 500) return TokenCheck.Unavailable("ListenBrainz returned HTTP ${response.statusCode}", busy = true)
        val parsed = runCatching {
            Twinscrobble.json.decodeFromString(LbValidateTokenResponse.serializer(), response.body.orEmpty())
        }.getOrNull() ?: return TokenCheck.Unavailable("Unexpected ListenBrainz answer (HTTP ${response.statusCode})")
        val user = parsed.userName
        return if (parsed.valid && !user.isNullOrBlank()) {
            TokenCheck.Valid(user)
        } else {
            TokenCheck.Invalid(parsed.message ?: "Token invalid")
        }
    }

    suspend fun submit(token: String, type: LbListenType, listens: List<LbListen>): SendOutcome {
        val body = Twinscrobble.json.encodeToString(LbSubmitListens.serializer(), LbSubmitListens(type, listens))
        val response = try {
            service.httpClientAPI.request(
                method = HttpMethod.Post,
                url = "$baseUrl/1/submit-listens",
                requestHeaders = headers(token) + ("Content-Type" to "application/json"),
                body = body,
            )
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            return SendOutcome.Retryable("network: ${error.message ?: error::class.simpleName}")
        }
        return outcomeOf(response)
    }

    private fun headers(token: String) = mapOf(
        "Authorization" to "Token $token",
        "User-Agent" to Twinscrobble.USER_AGENT,
        "Accept" to "application/json",
    )

    companion object {
        const val BASE_URL = "https://api.listenbrainz.org"
        const val DEFAULT_RETRY_MS = 60_000L

        fun outcomeOf(response: HttpResponse): SendOutcome = when (val code = response.statusCode) {
            in 200..299 -> SendOutcome.Ok
            429 -> SendOutcome.RateLimited(resetInMs(response) ?: DEFAULT_RETRY_MS)
            401, 403 -> SendOutcome.AuthFailed("ListenBrainz refused the token (HTTP $code)")
            in 400..499 -> SendOutcome.Rejected("ListenBrainz refused the listen (HTTP $code)")
            else -> SendOutcome.Retryable("ListenBrainz HTTP $code")
        }

        /** `X-RateLimit-Reset-In` is the number of seconds until the limit resets. */
        fun resetInMs(response: HttpResponse): Long? =
            response.headers.header("X-RateLimit-Reset-In")?.trim()?.toDoubleOrNull()
                ?.let { (it * 1000).toLong().coerceAtLeast(1_000L) }

        fun listenOf(play: PendingScrobble, includeTimestamp: Boolean) = LbListen(
            listenedAt = if (includeTimestamp) play.timestamp else null,
            trackMetadata = LbTrackMetadata(
                artistName = play.artist,
                trackName = play.track,
                releaseName = play.album?.takeIf(String::isNotBlank),
                additionalInfo = LbAdditionalInfo(
                    submissionClient = Twinscrobble.CLIENT_NAME,
                    submissionClientVersion = Twinscrobble.VERSION,
                    mediaPlayer = "Spotube",
                    musicServiceName = play.provider?.takeIf { it.isNotBlank() && it != "unknown" && it != "local" },
                    durationMs = play.durationMs?.takeIf { it > 0 },
                ),
            ),
        )
    }
}

class ListenBrainzProvider(
    private val client: ListenBrainzClient,
    private val storage: PersistedStorageAPI,
) : ScrobbleProvider {
    override val id = ID
    override val maxBatch = 100
    override val maxAgeSeconds: Long? = null

    override suspend fun isConfigured() = !storage.getString(StorageKeys.LB_TOKEN).isNullOrBlank()

    override suspend fun nowPlaying(play: PendingScrobble): SendOutcome {
        val token = token() ?: return SendOutcome.AuthFailed("not connected")
        val current = play.copy(durationMs = play.nowPlayingRemainingMs())
        return client.submit(token, LbListenType.PLAYING_NOW, listOf(ListenBrainzClient.listenOf(current, includeTimestamp = false)))
    }

    override suspend fun scrobble(plays: List<PendingScrobble>): SendOutcome {
        if (plays.isEmpty()) return SendOutcome.Ok
        val token = token() ?: return SendOutcome.AuthFailed("not connected")
        val type = if (plays.size == 1) LbListenType.SINGLE else LbListenType.IMPORT
        return client.submit(token, type, plays.map { ListenBrainzClient.listenOf(it, includeTimestamp = true) })
    }

    private suspend fun token() = storage.getString(StorageKeys.LB_TOKEN)?.takeIf(String::isNotBlank)

    companion object {
        const val ID = "listenbrainz"
    }
}
