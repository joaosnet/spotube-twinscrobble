package io.github.joaosnet.spotube.twinscrobble.spotube_plugin_twinscrobble.core

import io.github.joaosnet.spotube.twinscrobble.spotube_plugin_twinscrobble.core.model.PendingScrobble
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.spotube.plugin_interfaces.host_apis.HttpMethod
import org.spotube.plugin_interfaces.host_apis.HttpResponse
import org.spotube.plugin_interfaces.host_apis.PersistedStorageAPI

data class LastfmCredentials(val apiKey: String, val apiSecret: String)

sealed interface SessionResult {
    data class Ok(val sessionKey: String, val userName: String) : SessionResult
    data class Failed(val message: String) : SessionResult
}

/**
 * Last.fm API 2.0 client for authenticated write calls (https://www.last.fm/api).
 * Every write call is a signed POST: md5 of the sorted `key+value` pairs plus the API secret.
 */
class LastfmClient(
    private val service: Twinscrobble,
    private val apiUrl: String = API_URL,
) {
    suspend fun getMobileSession(credentials: LastfmCredentials, username: String, password: String): SessionResult {
        val params = linkedMapOf(
            "method" to "auth.getMobileSession",
            "api_key" to credentials.apiKey,
            "username" to username,
            "password" to password,
        )
        val response = try {
            post(params, credentials.apiSecret)
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            return SessionResult.Failed("Could not reach Last.fm: ${error.message ?: error::class.simpleName}")
        }
        val json = parse(response)
        lastfmError(json)?.let { (code, message) ->
            return SessionResult.Failed(
                when (code) {
                    4 -> "Last.fm rejected the user name or password"
                    10, 26 -> "Last.fm rejected the API key ($message)"
                    13 -> "Last.fm rejected the API secret (invalid signature)"
                    29 -> "Last.fm is rate limiting sign-ins; wait a few minutes"
                    else -> "Last.fm error $code: $message"
                },
            )
        }
        if (response.statusCode !in 200..299) return SessionResult.Failed("Last.fm sign-in failed with HTTP ${response.statusCode}")
        val session = json?.get("session")?.jsonObject
        val key = session?.get("key")?.jsonPrimitive?.contentOrNull?.takeIf(String::isNotBlank)
            ?: return SessionResult.Failed("Last.fm did not return a session")
        val name = session["name"]?.jsonPrimitive?.contentOrNull?.takeIf(String::isNotBlank) ?: username
        return SessionResult.Ok(key, name)
    }

    suspend fun updateNowPlaying(credentials: LastfmCredentials, sessionKey: String, play: PendingScrobble): SendOutcome {
        val params = linkedMapOf(
            "method" to "track.updateNowPlaying",
            "api_key" to credentials.apiKey,
            "sk" to sessionKey,
            "artist" to play.artist,
            "track" to play.track,
        )
        play.album?.takeIf(String::isNotBlank)?.let { params["album"] = it }
        // Time left, not the full length: see PendingScrobble.nowPlayingRemainingMs.
        play.nowPlayingRemainingMs()?.let { params["duration"] = (it / 1_000).toString() }
        return send(params, credentials.apiSecret)
    }

    suspend fun scrobble(credentials: LastfmCredentials, sessionKey: String, plays: List<PendingScrobble>): SendOutcome {
        require(plays.size in 1..MAX_BATCH) { "Last.fm accepts 1 to $MAX_BATCH scrobbles per request" }
        val params = linkedMapOf(
            "method" to "track.scrobble",
            "api_key" to credentials.apiKey,
            "sk" to sessionKey,
        )
        plays.forEachIndexed { index, play ->
            params["artist[$index]"] = play.artist
            params["track[$index]"] = play.track
            params["timestamp[$index]"] = play.timestamp.toString()
            play.album?.takeIf(String::isNotBlank)?.let { params["album[$index]"] = it }
            play.durationMs?.takeIf { it > 0 }?.let { params["duration[$index]"] = (it / 1_000).toString() }
        }
        return send(params, credentials.apiSecret)
    }

    private suspend fun send(params: Map<String, String>, apiSecret: String): SendOutcome {
        val response = try {
            post(params, apiSecret)
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            return SendOutcome.Retryable("network: ${error.message ?: error::class.simpleName}")
        }
        return outcomeOf(response)
    }

    private suspend fun post(params: Map<String, String>, apiSecret: String): HttpResponse {
        val signature = sign(params, apiSecret)
        val body = (params + ("api_sig" to signature) + ("format" to "json")).toFormBody()
        return service.httpClientAPI.request(
            method = HttpMethod.Post,
            url = apiUrl,
            requestHeaders = mapOf(
                "Content-Type" to "application/x-www-form-urlencoded",
                "User-Agent" to Twinscrobble.USER_AGENT,
                "Accept" to "application/json",
            ),
            body = body,
        )
    }

    /** api_sig: md5(sorted key+value pairs + secret), without `format` and `callback`. */
    suspend fun sign(params: Map<String, String>, apiSecret: String): String {
        val input = params.filterKeys { it != "format" && it != "callback" }
            .entries.sortedBy { it.key }
            .joinToString("") { (key, value) -> key + value } + apiSecret
        return service.md5(input.encodeToByteArray()).toLowerHex()
    }

    companion object {
        const val API_URL = "https://ws.audioscrobbler.com/2.0/"
        const val MAX_BATCH = 50
        const val RATE_LIMIT_BACKOFF_MS = 5 * 60_000L

        fun outcomeOf(response: HttpResponse): SendOutcome {
            val error = lastfmError(parse(response))
            if (error != null) {
                val (code, message) = error
                return when (code) {
                    29 -> SendOutcome.RateLimited(RATE_LIMIT_BACKOFF_MS)
                    4, 9, 10, 13, 14, 15, 26 -> SendOutcome.AuthFailed("Last.fm error $code: $message")
                    8, 11, 16 -> SendOutcome.Retryable("Last.fm error $code: $message")
                    else -> SendOutcome.Rejected("Last.fm error $code: $message")
                }
            }
            return when (val code = response.statusCode) {
                in 200..299 -> SendOutcome.Ok
                429 -> SendOutcome.RateLimited(RATE_LIMIT_BACKOFF_MS)
                401, 403 -> SendOutcome.AuthFailed("Last.fm HTTP $code")
                in 400..499 -> SendOutcome.Rejected("Last.fm HTTP $code")
                else -> SendOutcome.Retryable("Last.fm HTTP $code")
            }
        }

        private fun parse(response: HttpResponse): JsonObject? = runCatching {
            Twinscrobble.json.parseToJsonElement(response.body.orEmpty()).jsonObject
        }.getOrNull()

        private fun lastfmError(json: JsonObject?): Pair<Int, String>? {
            val code = json?.get("error")?.jsonPrimitive?.contentOrNull?.toIntOrNull() ?: return null
            return code to (json["message"]?.jsonPrimitive?.contentOrNull ?: "unknown error")
        }
    }
}

class LastfmProvider(
    private val client: LastfmClient,
    private val storage: PersistedStorageAPI,
    private val builtInCredentials: () -> LastfmCredentials? = { LastfmBuild.credentials() },
) : ScrobbleProvider {
    override val id = ID
    override val maxBatch = LastfmClient.MAX_BATCH
    /** Last.fm ignores scrobbles older than 14 days. */
    override val maxAgeSeconds: Long = 14L * 24 * 60 * 60

    override suspend fun isConfigured(): Boolean =
        !storage.getString(StorageKeys.LASTFM_SESSION).isNullOrBlank() && credentials() != null

    override suspend fun nowPlaying(play: PendingScrobble): SendOutcome {
        val (credentials, session) = auth() ?: return SendOutcome.AuthFailed("not connected")
        return client.updateNowPlaying(credentials, session, play)
    }

    override suspend fun scrobble(plays: List<PendingScrobble>): SendOutcome {
        if (plays.isEmpty()) return SendOutcome.Ok
        val (credentials, session) = auth() ?: return SendOutcome.AuthFailed("not connected")
        return client.scrobble(credentials, session, plays)
    }

    /** User-supplied API account first, then the one embedded at build time. */
    suspend fun credentials(): LastfmCredentials? {
        val key = storage.getString(StorageKeys.LASTFM_API_KEY)?.trim()
        val secret = storage.getString(StorageKeys.LASTFM_API_SECRET)?.trim()
        if (!key.isNullOrBlank() && !secret.isNullOrBlank()) return LastfmCredentials(key, secret)
        return builtInCredentials()
    }

    private suspend fun auth(): Pair<LastfmCredentials, String>? {
        val session = storage.getString(StorageKeys.LASTFM_SESSION)?.takeIf(String::isNotBlank) ?: return null
        val credentials = credentials() ?: return null
        return credentials to session
    }

    companion object {
        const val ID = "lastfm"
    }
}

/** Reads the Last.fm API account embedded at build time (empty when none was provided). */
object LastfmBuild {
    fun credentials(): LastfmCredentials? {
        val key = LastfmBuildCredentials.apiKey()
        val secret = LastfmBuildCredentials.apiSecret()
        return if (key.isNotBlank() && secret.isNotBlank()) LastfmCredentials(key, secret) else null
    }

    fun hasBuiltIn(): Boolean = credentials() != null
}
