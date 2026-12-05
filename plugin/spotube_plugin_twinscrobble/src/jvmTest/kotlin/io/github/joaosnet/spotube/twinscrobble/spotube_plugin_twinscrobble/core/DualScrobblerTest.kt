package io.github.joaosnet.spotube.twinscrobble.spotube_plugin_twinscrobble.core

import io.github.joaosnet.spotube.twinscrobble.spotube_plugin_twinscrobble.plugin_apis.scrobble.RealScrobbleAPI
import io.github.joaosnet.spotube.twinscrobble.spotube_plugin_twinscrobble.plugin_apis.scrobble.toPendingScrobble
import io.github.joaosnet.spotube.twinscrobble.spotube_plugin_twinscrobble.test_utils.FakeHttp
import io.github.joaosnet.spotube.twinscrobble.spotube_plugin_twinscrobble.test_utils.FakeStorage
import io.github.joaosnet.spotube.twinscrobble.spotube_plugin_twinscrobble.test_utils.RecordedRequest
import io.github.joaosnet.spotube.twinscrobble.spotube_plugin_twinscrobble.test_utils.TestClock
import io.github.joaosnet.spotube.twinscrobble.spotube_plugin_twinscrobble.test_utils.TestFixture
import io.github.joaosnet.spotube.twinscrobble.spotube_plugin_twinscrobble.test_utils.service
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.spotube.plugin_interfaces.host_apis.HttpResponse
import java.io.IOException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DualScrobblerTest {
    private class Setup(
        lb: suspend (RecordedRequest) -> HttpResponse = { FakeHttp.ok() },
        lfm: suspend (RecordedRequest) -> HttpResponse = { FakeHttp.ok(TestFixture.LFM_SCROBBLE_OK) },
        lbConnected: Boolean = true,
        lfmConnected: Boolean = true,
    ) {
        val clock = TestClock()
        val log = mutableListOf<String>()
        val http = FakeHttp { request -> if ("listenbrainz" in request.url) lb(request) else lfm(request) }
        val storage = FakeStorage().apply {
            if (lbConnected) values[StorageKeys.LB_TOKEN] = TestFixture.LB_TOKEN
            if (lfmConnected) values[StorageKeys.LASTFM_SESSION] = TestFixture.LFM_SESSION
        }
        val service = service(http, clock, log)
        val lbProvider = ListenBrainzProvider(ListenBrainzClient(service), storage)
        val lfmProvider = LastfmProvider(LastfmClient(service), storage) {
            LastfmCredentials(TestFixture.LFM_KEY, TestFixture.LFM_SECRET)
        }
        val scrobbler = DualScrobbler(listOf(lbProvider, lfmProvider), storage, clock.now, { log += it })

        val lbRequests get() = http.to("listenbrainz")
        val lfmRequests get() = http.to("audioscrobbler")
        fun lbTypes() = lbRequests.map { Json.parseToJsonElement(it.body!!).jsonObject["listen_type"]!!.jsonPrimitive.content }
        fun lfmMethods() = lfmRequests.map { it.form["method"] }
    }

    @Test
    fun sendsNowPlayingAndScrobbleToBothServices() = runTest {
        val s = Setup()

        val reports = s.scrobbler.submit(TestFixture.play)

        assertEquals(mapOf("listenbrainz" to ProviderReport.SENT, "lastfm" to ProviderReport.SENT), reports)
        assertEquals(listOf("playing_now", "single"), s.lbTypes())
        assertEquals(listOf("track.updateNowPlaying", "track.scrobble"), s.lfmMethods())
    }

    @Test
    fun listenBrainzServerErrorDoesNotAffectLastfm() = runTest {
        val s = Setup(lb = { FakeHttp.status(500) })

        val reports = s.scrobbler.submit(TestFixture.play)

        assertEquals(ProviderReport.QUEUED, reports["listenbrainz"])
        assertEquals(ProviderReport.SENT, reports["lastfm"])
        assertEquals(1, s.scrobbler.loadQueue(s.lbProvider).size)
        assertTrue(s.scrobbler.loadQueue(s.lfmProvider).isEmpty())
    }

    @Test
    fun lastfmExceptionDoesNotAffectListenBrainz() = runTest {
        val s = Setup(lfm = { throw IOException("connection reset") })

        val reports = s.scrobbler.submit(TestFixture.play)

        assertEquals(ProviderReport.SENT, reports["listenbrainz"])
        assertEquals(ProviderReport.QUEUED, reports["lastfm"])
    }

    @Test
    fun slowServiceTimesOutWithoutBlockingTheOther() = runTest {
        val s = Setup(lfm = { delay(60_000); FakeHttp.ok() })

        val reports = s.scrobbler.submit(TestFixture.play)

        assertEquals(ProviderReport.SENT, reports["listenbrainz"])
        assertEquals(ProviderReport.QUEUED, reports["lastfm"])
    }

    @Test
    fun rateLimitBlocksOnlyThatServiceAndQueuedPlaysAreFlushedLater() = runTest {
        var limited = true
        val s = Setup(lb = { request ->
            val type = Json.parseToJsonElement(request.body!!).jsonObject["listen_type"]!!.jsonPrimitive.content
            if (limited && type != "playing_now") FakeHttp.status(429, headers = mapOf("X-RateLimit-Reset-In" to "30")) else FakeHttp.ok()
        })

        // 1st play: ListenBrainz answers 429 with Reset-In 30 s; Last.fm unaffected.
        val first = s.scrobbler.submit(TestFixture.play)
        assertEquals(ProviderReport.QUEUED, first["listenbrainz"])
        assertEquals(ProviderReport.SENT, first["lastfm"])
        val lbCallsAfterFirst = s.lbRequests.size

        // 2nd play 10 s later: still blocked, no ListenBrainz request at all.
        s.clock.ms += 10_000
        val second = s.scrobbler.submit(TestFixture.play.copy(timestamp = TestFixture.play.timestamp + 10, track = "Leãozinho"))
        assertEquals(ProviderReport.QUEUED, second["listenbrainz"])
        assertEquals(ProviderReport.SENT, second["lastfm"])
        assertEquals(lbCallsAfterFirst, s.lbRequests.size)
        assertEquals(2, s.scrobbler.loadQueue(s.lbProvider).size)

        // 3rd play after the reset: sent, then both queued plays go out as one import.
        limited = false
        s.clock.ms += 25_000
        val third = s.scrobbler.submit(TestFixture.play.copy(timestamp = TestFixture.play.timestamp + 400, track = "Terra"))
        assertEquals(ProviderReport.SENT, third["listenbrainz"])
        val last = Json.parseToJsonElement(s.lbRequests.last().body!!).jsonObject
        assertEquals("import", last["listen_type"]!!.jsonPrimitive.content)
        assertEquals(2, last["payload"]!!.jsonArray.size)
        assertTrue(s.scrobbler.loadQueue(s.lbProvider).isEmpty())
    }

    @Test
    fun onlyConnectedServicesAreUsed() = runTest {
        val s = Setup(lfmConnected = false)

        val reports = s.scrobbler.submit(TestFixture.play)

        assertEquals(ProviderReport.SENT, reports["listenbrainz"])
        assertEquals(ProviderReport.SKIPPED, reports["lastfm"])
        assertTrue(s.lfmRequests.isEmpty())
    }

    @Test
    fun expiredSessionKeepsPlaysAndFlagsSignIn() = runTest {
        val s = Setup(lfm = { FakeHttp.status(403, TestFixture.lfmError(9, "Invalid session key")) })

        val reports = s.scrobbler.submit(TestFixture.play)

        assertEquals(ProviderReport.QUEUED, reports["lastfm"])
        assertTrue(s.storage.values[StorageKeys.authError("lastfm")]!!.contains("Invalid session key"))
    }

    @Test
    fun rejectedPlayIsDropped() = runTest {
        val s = Setup(lb = { FakeHttp.status(400) })

        assertEquals(ProviderReport.DROPPED, s.scrobbler.submit(TestFixture.play)["listenbrainz"])
        assertTrue(s.scrobbler.loadQueue(s.lbProvider).isEmpty())
    }

    @Test
    fun lastfmQueueSkipsPlaysOlderThanTwoWeeks() = runTest {
        var fail = true
        val s = Setup(lfm = { if (fail) FakeHttp.status(503, TestFixture.lfmError(11, "offline")) else FakeHttp.ok(TestFixture.LFM_SCROBBLE_OK) })
        s.scrobbler.submit(TestFixture.play.copy(timestamp = s.clock.ms / 1000 - 20L * 24 * 3600))
        fail = false
        s.scrobbler.submit(TestFixture.play.copy(timestamp = s.clock.ms / 1000))

        assertEquals(listOf("track.updateNowPlaying", "track.scrobble", "track.updateNowPlaying", "track.scrobble"), s.lfmMethods())
        assertTrue(s.scrobbler.loadQueue(s.lfmProvider).isEmpty())
    }

    @Test
    fun scrobbleApiNeverThrows() = runTest {
        val s = Setup(lb = { throw IllegalStateException("boom") }, lfm = { throw IOException("down") })
        RealScrobbleAPI(s.scrobbler).scrobble(TestFixture.track)
        RealScrobbleAPI(s.scrobbler).scrobble(TestFixture.track.copy(trackName = " "))
    }

    @Test
    fun trackConversionAcceptsMilliseconds() {
        val play = TestFixture.track.copy(timestamp = 1_750_000_000_123L).toPendingScrobble()!!
        assertEquals(1_750_000_000L, play.timestamp)
        assertNull(TestFixture.track.copy(artistName = "").toPendingScrobble())
    }
}
