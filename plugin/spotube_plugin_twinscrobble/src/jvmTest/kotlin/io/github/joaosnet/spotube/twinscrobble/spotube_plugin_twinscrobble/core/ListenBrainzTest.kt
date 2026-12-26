package io.github.joaosnet.spotube.twinscrobble.spotube_plugin_twinscrobble.core

import io.github.joaosnet.spotube.twinscrobble.spotube_plugin_twinscrobble.core.model.LbListenType
import io.github.joaosnet.spotube.twinscrobble.spotube_plugin_twinscrobble.test_utils.FakeHttp
import io.github.joaosnet.spotube.twinscrobble.spotube_plugin_twinscrobble.test_utils.FakeStorage
import io.github.joaosnet.spotube.twinscrobble.spotube_plugin_twinscrobble.test_utils.TestFixture
import io.github.joaosnet.spotube.twinscrobble.spotube_plugin_twinscrobble.test_utils.service
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import org.spotube.plugin_interfaces.host_apis.HttpMethod
import java.io.IOException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

class ListenBrainzTest {
    private fun body(http: FakeHttp): JsonObject = Json.parseToJsonElement(http.requests.last().body!!).jsonObject

    @Test
    fun playingNowPayloadHasNoTimestamp() = runTest {
        val http = FakeHttp()
        val provider = ListenBrainzProvider(ListenBrainzClient(service(http)), FakeStorage(mapOf(StorageKeys.LB_TOKEN to TestFixture.LB_TOKEN)))

        assertEquals(SendOutcome.Ok, provider.session()!!.nowPlaying(TestFixture.play))

        val request = http.requests.single()
        assertEquals(HttpMethod.Post, request.method)
        assertEquals("https://api.listenbrainz.org/1/submit-listens", request.url)
        assertEquals("Token ${TestFixture.LB_TOKEN}", request.headers["Authorization"])
        assertEquals("application/json", request.headers["Content-Type"])
        assertEquals(Twinscrobble.USER_AGENT, request.headers["User-Agent"])
        assertTrue(Twinscrobble.USER_AGENT.startsWith("SpotubeTwinScrobble/${Twinscrobble.VERSION} (https://github.com/"))

        val json = body(http)
        assertEquals("playing_now", json["listen_type"]!!.jsonPrimitive.content)
        val listen = json["payload"]!!.jsonArray.single().jsonObject
        assertFalse("listened_at" in listen, "playing_now must not carry listened_at")
        val meta = listen["track_metadata"]!!.jsonObject
        assertEquals("Caetano Veloso", meta["artist_name"]!!.jsonPrimitive.content)
        assertEquals("Sozinho", meta["track_name"]!!.jsonPrimitive.content)
        assertEquals("Prenda Minha", meta["release_name"]!!.jsonPrimitive.content)
        val info = meta["additional_info"]!!.jsonObject
        assertEquals("SpotubeTwinScrobble", info["submission_client"]!!.jsonPrimitive.content)
        // Spotube reports the play at half the track, so "now playing" only lasts for the half that is left.
        assertEquals(107_500L, info["duration_ms"]!!.jsonPrimitive.long)
        assertEquals("spotify", info["music_service_name"]!!.jsonPrimitive.content)
    }

    @Test
    fun nowPlayingLastsOnlyForTheTimeLeft() {
        assertEquals(107_500L, TestFixture.play.nowPlayingRemainingMs()) // 3:35 track, reported at half
        assertEquals(360_000L, TestFixture.play.copy(durationMs = 600_000L).nowPlayingRemainingMs()) // 10 min, reported at 4 min
        assertEquals(30_000L, TestFixture.play.copy(durationMs = 40_000L).nowPlayingRemainingMs()) // never shorter than 30 s
        assertEquals(null, TestFixture.play.copy(durationMs = null).nowPlayingRemainingMs())
    }

    @Test
    fun singlePayloadHasListenedAt() = runTest {
        val http = FakeHttp()
        val provider = ListenBrainzProvider(ListenBrainzClient(service(http)), FakeStorage(mapOf(StorageKeys.LB_TOKEN to TestFixture.LB_TOKEN)))

        provider.session()!!.scrobble(listOf(TestFixture.play.copy(album = null, provider = "local")))

        val json = body(http)
        assertEquals("single", json["listen_type"]!!.jsonPrimitive.content)
        val listen = json["payload"]!!.jsonArray.single().jsonObject
        assertEquals(1_750_000_000L, listen["listened_at"]!!.jsonPrimitive.long)
        val meta = listen["track_metadata"]!!.jsonObject
        assertFalse("release_name" in meta)
        assertFalse("music_service_name" in meta["additional_info"]!!.jsonObject)
    }

    @Test
    fun severalPlaysAreSentAsImport() = runTest {
        val http = FakeHttp()
        val provider = ListenBrainzProvider(ListenBrainzClient(service(http)), FakeStorage(mapOf(StorageKeys.LB_TOKEN to TestFixture.LB_TOKEN)))

        provider.session()!!.scrobble(listOf(TestFixture.play, TestFixture.play.copy(timestamp = 1_750_000_300L)))

        val json = body(http)
        assertEquals("import", json["listen_type"]!!.jsonPrimitive.content)
        assertEquals(2, json["payload"]!!.jsonArray.size)
    }

    @Test
    fun validTokenReturnsUserName() = runTest {
        val http = FakeHttp { FakeHttp.ok(TestFixture.lbValid("joao")) }
        val check = ListenBrainzClient(service(http)).validateToken("abc")

        assertEquals(TokenCheck.Valid("joao"), check)
        val request = http.requests.single()
        assertEquals(HttpMethod.Get, request.method)
        assertEquals("https://api.listenbrainz.org/1/validate-token", request.url)
        assertEquals("Token abc", request.headers["Authorization"])
    }

    @Test
    fun invalidTokenIsReported() = runTest {
        val http = FakeHttp { FakeHttp.ok(TestFixture.LB_INVALID) }
        assertIs<TokenCheck.Invalid>(ListenBrainzClient(service(http)).validateToken("bad"))
    }

    @Test
    fun networkErrorDuringValidationIsUnavailableNotInvalid() = runTest {
        val http = FakeHttp { throw IOException("offline") }
        assertIs<TokenCheck.Unavailable>(ListenBrainzClient(service(http)).validateToken("abc"))
    }

    @Test
    fun httpStatusesMapToOutcomes() = runTest {
        val cases = mapOf(
            FakeHttp.status(429, headers = mapOf("x-ratelimit-reset-in" to "42")) to SendOutcome.RateLimited(42_000),
            FakeHttp.status(401) to SendOutcome.AuthFailed("ListenBrainz refused the token (HTTP 401)"),
            FakeHttp.status(400) to SendOutcome.Rejected("ListenBrainz refused the listen (HTTP 400)"),
            FakeHttp.status(503) to SendOutcome.Retryable("ListenBrainz HTTP 503"),
        )
        for ((response, expected) in cases) {
            val http = FakeHttp { response }
            val outcome = ListenBrainzClient(service(http)).submit("t", LbListenType.SINGLE, emptyList())
            assertEquals(expected, outcome)
        }
    }

    @Test
    fun rateLimitWithoutHeaderFallsBackToOneMinute() = runTest {
        val http = FakeHttp { FakeHttp.status(429) }
        val outcome = ListenBrainzClient(service(http)).submit("t", LbListenType.SINGLE, emptyList())
        assertEquals(SendOutcome.RateLimited(ListenBrainzClient.DEFAULT_RETRY_MS), outcome)
    }
}
