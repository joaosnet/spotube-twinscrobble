package io.github.joaosnet.spotube.twinscrobble.spotube_plugin_twinscrobble.core

import io.github.joaosnet.spotube.twinscrobble.spotube_plugin_twinscrobble.core.model.PendingScrobble
import io.github.joaosnet.spotube.twinscrobble.spotube_plugin_twinscrobble.plugin_apis.scrobble.RealScrobbleAPI
import io.github.joaosnet.spotube.twinscrobble.spotube_plugin_twinscrobble.plugin_apis.scrobble.toPendingScrobble
import io.github.joaosnet.spotube.twinscrobble.spotube_plugin_twinscrobble.test_utils.FakeHttp
import io.github.joaosnet.spotube.twinscrobble.spotube_plugin_twinscrobble.test_utils.FakeStorage
import io.github.joaosnet.spotube.twinscrobble.spotube_plugin_twinscrobble.test_utils.RecordedRequest
import io.github.joaosnet.spotube.twinscrobble.spotube_plugin_twinscrobble.test_utils.TestClock
import io.github.joaosnet.spotube.twinscrobble.spotube_plugin_twinscrobble.test_utils.TestFixture
import io.github.joaosnet.spotube.twinscrobble.spotube_plugin_twinscrobble.test_utils.service
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.builtins.ListSerializer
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

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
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
        assertEquals("Last.fm error 9", s.storage.values[StorageKeys.authError("lastfm")])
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

    private fun play(n: Int) = TestFixture.play.copy(timestamp = TestFixture.play.timestamp + n * 300, track = "Track $n")
    private fun type(request: RecordedRequest) =
        Json.parseToJsonElement(request.body!!).jsonObject["listen_type"]!!.jsonPrimitive.content

    @Test
    fun aSlowRetryDoesNotQueueThePlayThatWasJustSent() = runTest {
        var mode = "down"
        val s = Setup(lfmConnected = false, lb = { request ->
            when {
                mode == "down" -> FakeHttp.status(503)
                // The new play goes through; only the retry of the old ones gets stuck.
                type(request) == "single" && "Track 1\"" in request.body!! -> { delay(60_000); FakeHttp.ok() }
                else -> FakeHttp.ok()
            }
        })
        s.scrobbler.submit(play(1))
        mode = "slow"

        assertEquals(ProviderReport.SENT, s.scrobbler.submit(play(2))["listenbrainz"])

        assertEquals(listOf("Track 1"), s.scrobbler.loadQueue(s.lbProvider).map { it.track })
        assertEquals(LastError.TIMEOUT, s.scrobbler.syncState("listenbrainz")!!.error!!.kind)
    }

    @Test
    fun playsSentAtTheSameTimeAreAllKept() = runTest {
        val s = Setup(lfmConnected = false, lb = { delay(60_000); FakeHttp.ok() })

        (1..5).map { n -> async { s.scrobbler.submit(play(n)) } }.awaitAll()

        assertEquals(5, s.scrobbler.loadQueue(s.lbProvider).size)
    }

    @Test
    fun retryNowSendsTheWaitingPlaysAndClearsTheError() = runTest {
        var down = true
        val s = Setup(lb = { if (down) FakeHttp.status(503) else FakeHttp.ok() })
        s.scrobbler.submit(play(1))
        s.scrobbler.submit(play(2))
        val before = s.scrobbler.syncState("listenbrainz")!!
        assertEquals(2, before.queued)
        assertEquals(LastError.RETRY, before.error!!.kind)
        assertEquals(s.clock.ms, before.error!!.at)
        assertEquals(SyncState(), s.scrobbler.syncState("lastfm"))

        s.scrobbler.retryQueued()
        assertEquals(2, s.scrobbler.syncState("listenbrainz")!!.queued, "still down: nothing is lost")

        down = false
        s.scrobbler.retryQueued("lastfm")
        assertEquals(2, s.scrobbler.syncState("listenbrainz")!!.queued)
        s.scrobbler.retryQueued("listenbrainz")
        assertEquals(SyncState(), s.scrobbler.syncState("listenbrainz"))
        assertEquals("import", s.lbTypes().last())
    }

    @Test
    fun retryNowRespectsTheWaitAskedByTheService() = runTest {
        val s = Setup(lfmConnected = false, lb = { FakeHttp.status(429, headers = mapOf("X-RateLimit-Reset-In" to "30")) })
        s.scrobbler.submit(play(1))
        val calls = s.lbRequests.size

        s.scrobbler.retryQueued()

        assertEquals(calls, s.lbRequests.size)
        assertEquals(s.clock.ms + 30_000, s.scrobbler.syncState("listenbrainz")!!.blockedUntil)
        s.clock.ms += 31_000
        assertNull(s.scrobbler.syncState("listenbrainz")!!.blockedUntil)
    }

    @Test
    fun aPausedServiceGetsNothingAndTheOtherKeepsWorking() = runTest {
        val s = Setup()
        s.scrobbler.setPaused("listenbrainz", true)

        val reports = s.scrobbler.submit(play(1))
        s.scrobbler.retryQueued()

        assertEquals(ProviderReport.PAUSED, reports["listenbrainz"])
        assertEquals(ProviderReport.SENT, reports["lastfm"])
        assertTrue(s.lbRequests.isEmpty())
        assertEquals(SyncState(paused = true), s.scrobbler.syncState("listenbrainz"))

        s.scrobbler.setPaused("listenbrainz", false)
        assertEquals(ProviderReport.SENT, s.scrobbler.submit(play(2))["listenbrainz"])
    }

    @Test
    fun oneRefusedPlayDoesNotTakeTheOthersInTheQueueWithIt() = runTest {
        var down = true
        val delivered = mutableListOf<String>()
        val s = Setup(lfmConnected = false, lb = { request ->
            val body = request.body!!
            when {
                down -> FakeHttp.status(503)
                "Track 3\"" in body -> FakeHttp.status(400)
                else -> FakeHttp.ok().also { if (type(request) != "playing_now") delivered += Regex("Track \\d").findAll(body).map { it.value } }
            }
        })
        (1..5).forEach { s.scrobbler.submit(play(it)) }
        down = false

        s.scrobbler.retryQueued()

        assertEquals(listOf("Track 1", "Track 2", "Track 4", "Track 5"), delivered)
        assertTrue(s.scrobbler.loadQueue(s.lbProvider).isEmpty())
    }

    @Test
    fun disconnectingDuringARequestLeavesNothingStored() = runTest {
        lateinit var s: Setup
        s = Setup(lfmConnected = false, lb = { s.storage.values.clear(); FakeHttp.status(503) })

        s.scrobbler.submit(play(1))

        assertTrue(s.storage.values.isEmpty(), s.storage.values.keys.toString())
    }

    private fun Setup.fillLbQueue(count: Int) {
        storage.values[StorageKeys.queue("listenbrainz")] = Json.encodeToString(
            ListSerializer(PendingScrobble.serializer()),
            List(count) { TestFixture.play.copy(timestamp = 1_750_000_000L - it, track = "Waiting $it") },
        )
    }

    @Test
    fun pausingDuringABatchStopsTheNextOne() = runTest {
        lateinit var s: Setup
        s = Setup(lb = { s.scrobbler.setPaused("listenbrainz", true); FakeHttp.ok() })
        s.fillLbQueue(101)

        s.scrobbler.retryQueued("listenbrainz")

        assertEquals(1, s.lbRequests.size)
        assertEquals(1, s.scrobbler.loadQueue(s.lbProvider).size)
    }

    @Test
    fun pausingAfterNowPlayingKeepsTheScrobbleWaiting() = runTest {
        lateinit var s: Setup
        s = Setup(lb = { s.scrobbler.setPaused("listenbrainz", true); FakeHttp.ok() })

        val reports = s.scrobbler.submit(TestFixture.play)

        assertEquals(ProviderReport.QUEUED, reports["listenbrainz"])
        assertEquals(listOf("playing_now"), s.lbTypes())
        assertEquals(1, s.scrobbler.loadQueue(s.lbProvider).size)
    }

    @Test
    fun aPlayHeardWhilePausedIsNotSentAfterResuming() = runTest {
        val gate = CompletableDeferred<Unit>()
        val s = Setup(lb = { gate.await(); FakeHttp.ok() }, lfmConnected = false)
        val first = launch { s.scrobbler.submit(TestFixture.play) }
        runCurrent()
        s.scrobbler.setPaused("listenbrainz", true)
        val second = async { s.scrobbler.submit(TestFixture.play.copy(timestamp = 1_750_000_300L, track = "Heard while paused")) }
        runCurrent()
        s.scrobbler.setPaused("listenbrainz", false)
        gate.complete(Unit)
        first.join()

        assertEquals(ProviderReport.PAUSED, second.await()["listenbrainz"])
        assertEquals(listOf("playing_now", "single"), s.lbTypes())
        assertTrue(s.lbRequests.none { "Heard while paused" in it.body!! })
        assertTrue(s.scrobbler.loadQueue(s.lbProvider).isEmpty())
    }

    @Test
    fun aPlayWhosePauseCannotBeReadIsNeverKept() = runTest {
        val problems = listOf<suspend () -> Unit>({ throw IOException("disk busy") }, { awaitCancellation() })
        for (problem in problems) {
            val s = Setup(lfmConnected = false)
            s.scrobbler.setPaused("listenbrainz", true)
            var failed = false
            s.storage.onRead = { key ->
                if (!failed && key == StorageKeys.paused("listenbrainz")) {
                    failed = true
                    problem()
                }
            }

            s.scrobbler.submit(TestFixture.play)
            assertTrue(failed)
            assertTrue(s.scrobbler.loadQueue(s.lbProvider).isEmpty())

            s.scrobbler.setPaused("listenbrainz", false)
            s.scrobbler.retryQueued()
            assertEquals(0, s.lbRequests.size)
        }
    }

    @Test
    fun aDeliveredPlayIsNotQueuedWhenTheStorageFailsOrIsSlow() = runTest {
        val problems = listOf<suspend (String) -> Unit>({ throw IOException("disk full") }, { delay(60_000) })
        for (problem in problems) {
            val s = Setup(lfmConnected = false)
            s.storage.onChange = problem

            assertEquals(ProviderReport.SENT, s.scrobbler.submit(TestFixture.play)["listenbrainz"])

            s.storage.onChange = {}
            assertTrue(s.scrobbler.loadQueue(s.lbProvider).isEmpty())
        }
    }

    @Test
    fun aDeliveredBatchIsNotSentAgainWhenTheStorageFailsOrIsSlow() = runTest {
        val problems = listOf<suspend (String) -> Unit>({ throw IOException("disk full") }, { delay(60_000) })
        for (problem in problems) {
            val s = Setup(lfmConnected = false)
            s.fillLbQueue(3)
            s.storage.onChange = problem
            s.scrobbler.retryQueued("listenbrainz")
            assertEquals(0, s.scrobbler.syncState("listenbrainz")!!.queued)

            s.storage.onChange = {}
            s.scrobbler.retryQueued("listenbrainz")

            assertEquals(1, s.lbRequests.size)
            assertTrue(s.scrobbler.loadQueue(s.lbProvider).isEmpty())
        }
    }

    @Test
    fun aLateFailureOfTheOldAccountLeavesNothingInTheNewOne() = runTest {
        val gate = CompletableDeferred<Unit>()
        val s = Setup(lb = { gate.await(); FakeHttp.status(500) }, lfmConnected = false)
        val old = launch { s.scrobbler.submit(TestFixture.play) }
        runCurrent()

        s.scrobbler.disconnect("listenbrainz") { s.storage.remove(StorageKeys.LB_TOKEN) }
        s.scrobbler.connect("listenbrainz", sameAccount = { false }, removeSecret = {}) { s.storage.putString(StorageKeys.LB_TOKEN, "new-token") }
        gate.complete(Unit)
        old.join()

        assertEquals(1, s.lbRequests.size, "the scrobble must not go out after the account changed")
        assertEquals(SyncState(), s.scrobbler.syncState("listenbrainz"))
    }

    @Test
    fun aRefusalOfTheOldTokenDoesNotFlagTheNewOne() = runTest {
        val gate = CompletableDeferred<Unit>()
        val s = Setup(lb = { gate.await(); FakeHttp.status(401) }, lfmConnected = false)
        s.fillLbQueue(1)
        val old = launch { s.scrobbler.retryQueued("listenbrainz") }
        runCurrent()

        s.scrobbler.connect("listenbrainz", sameAccount = { true }, removeSecret = {}) { s.storage.putString(StorageKeys.LB_TOKEN, "new-token") }
        gate.complete(Unit)
        old.join()

        assertNull(s.storage.values[StorageKeys.authError("listenbrainz")])
        assertEquals(1, s.scrobbler.loadQueue(s.lbProvider).size)
    }

    @Test
    fun aSecretInAnExceptionReachesNeitherTheLogNorTheStorage() = runTest {
        val s = Setup(lb = { throw IOException("bad header: leaked-secret") }, lfm = { throw IllegalStateException("sk=leaked-secret") })

        s.scrobbler.submit(TestFixture.play)
        s.scrobbler.retryQueued()

        assertTrue(s.log.isNotEmpty())
        assertTrue((s.log + s.storage.values.values).none { "leaked-secret" in it })
    }
}
