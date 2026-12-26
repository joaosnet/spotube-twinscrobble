package io.github.joaosnet.spotube.twinscrobble.spotube_plugin_twinscrobble.core

import io.github.joaosnet.spotube.twinscrobble.spotube_plugin_twinscrobble.test_utils.FakeHttp
import io.github.joaosnet.spotube.twinscrobble.spotube_plugin_twinscrobble.test_utils.FakeStorage
import io.github.joaosnet.spotube.twinscrobble.spotube_plugin_twinscrobble.test_utils.TestFixture
import io.github.joaosnet.spotube.twinscrobble.spotube_plugin_twinscrobble.test_utils.md5Hex
import io.github.joaosnet.spotube.twinscrobble.spotube_plugin_twinscrobble.test_utils.service
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull

class LastfmTest {
    private val credentials = LastfmCredentials(TestFixture.LFM_KEY, TestFixture.LFM_SECRET)

    private fun provider(http: FakeHttp, storage: FakeStorage = connectedStorage(), builtIn: LastfmCredentials? = credentials) =
        LastfmProvider(LastfmClient(service(http)), storage) { builtIn }

    private fun connectedStorage() = FakeStorage(mapOf(StorageKeys.LASTFM_SESSION to TestFixture.LFM_SESSION))

    @Test
    fun signatureFollowsLastfmRules() = runTest {
        val client = LastfmClient(service(FakeHttp()))
        val params = mapOf("method" to "track.scrobble", "api_key" to "k", "sk" to "s", "format" to "json", "artist[0]" to "A")
        // Sorted by key, format excluded, secret appended.
        assertEquals(md5Hex("api_keykartist[0]Amethodtrack.scrobblesks" + "secret"), client.sign(params, "secret"))
    }

    @Test
    fun scrobblePayloadIsSignedAndComplete() = runTest {
        val http = FakeHttp { FakeHttp.ok(TestFixture.LFM_SCROBBLE_OK) }

        assertEquals(SendOutcome.Ok, provider(http).session()!!.scrobble(listOf(TestFixture.play)))

        val request = http.requests.single()
        assertEquals(LastfmClient.API_URL, request.url)
        assertEquals(Twinscrobble.USER_AGENT, request.headers["User-Agent"])
        val form = request.form
        assertEquals("track.scrobble", form["method"])
        assertEquals("Caetano Veloso", form["artist[0]"])
        assertEquals("Sozinho", form["track[0]"])
        assertEquals("1750000000", form["timestamp[0]"])
        assertEquals("Prenda Minha", form["album[0]"])
        assertEquals("215", form["duration[0]"])
        assertEquals(TestFixture.LFM_SESSION, form["sk"])
        assertEquals("json", form["format"])
        val expected = form.filterKeys { it != "api_sig" && it != "format" }.entries.sortedBy { it.key }
            .joinToString("") { it.key + it.value } + TestFixture.LFM_SECRET
        assertEquals(md5Hex(expected), form["api_sig"])
    }

    @Test
    fun nowPlayingUsesUpdateNowPlaying() = runTest {
        val http = FakeHttp { FakeHttp.ok(TestFixture.LFM_NOW_OK) }

        assertEquals(SendOutcome.Ok, provider(http).session()!!.nowPlaying(TestFixture.play))

        val form = http.requests.single().form
        assertEquals("track.updateNowPlaying", form["method"])
        assertEquals("Sozinho", form["track"])
        assertEquals("107", form["duration"]) // seconds left after Spotube's half-track report
        assertFalse("timestamp" in form)
    }

    @Test
    fun errorsMapToOutcomes() = runTest {
        val cases = mapOf(
            TestFixture.lfmError(29, "Rate limit exceeded") to SendOutcome.RateLimited::class,
            TestFixture.lfmError(9, "Invalid session key") to SendOutcome.AuthFailed::class,
            TestFixture.lfmError(11, "Service Offline") to SendOutcome.Retryable::class,
            TestFixture.lfmError(6, "Invalid parameters") to SendOutcome.Rejected::class,
        )
        for ((body, expected) in cases) {
            val http = FakeHttp { FakeHttp.status(400, body) }
            val outcome = provider(http).session()!!.scrobble(listOf(TestFixture.play))
            assertEquals(expected, outcome::class, body)
        }
        val http429 = FakeHttp { FakeHttp.status(429, "") }
        assertIs<SendOutcome.RateLimited>(provider(http429).session()!!.scrobble(listOf(TestFixture.play)))
    }

    @Test
    fun mobileSessionReturnsKeyAndName() = runTest {
        val http = FakeHttp { FakeHttp.ok(TestFixture.LFM_SESSION_OK) }
        val result = LastfmClient(service(http)).getMobileSession(credentials, "joao", "pw")

        assertEquals(SessionResult.Ok("new-session", "joaolfm"), result)
        val form = http.requests.single().form
        assertEquals("auth.getMobileSession", form["method"])
        assertEquals("pw", form["password"])
    }

    @Test
    fun wrongPasswordGivesClearMessage() = runTest {
        val http = FakeHttp { FakeHttp.status(403, TestFixture.lfmError(4, "Authentication Failed")) }
        val result = LastfmClient(service(http)).getMobileSession(credentials, "joao", "bad")
        assertEquals(SessionResult.Failed("Last.fm rejected the user name or password"), result)
    }

    @Test
    fun userApiAccountWinsOverBuiltIn() = runTest {
        val storage = connectedStorage().apply {
            values[StorageKeys.LASTFM_API_KEY] = "mine"
            values[StorageKeys.LASTFM_API_SECRET] = "my-secret"
        }
        assertEquals(LastfmCredentials("mine", "my-secret"), provider(FakeHttp(), storage).credentials())
    }

    @Test
    fun notConfiguredWithoutAnyApiAccount() = runTest {
        val p = provider(FakeHttp(), builtIn = null)
        assertNull(p.credentials())
        assertFalse(p.isConfigured())
    }
}
