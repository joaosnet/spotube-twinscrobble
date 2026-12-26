package io.github.joaosnet.spotube.twinscrobble.spotube_plugin_twinscrobble.core

import io.github.joaosnet.spotube.twinscrobble.spotube_plugin_twinscrobble.test_utils.FakeHttp
import io.github.joaosnet.spotube.twinscrobble.spotube_plugin_twinscrobble.test_utils.FakeStorage
import io.github.joaosnet.spotube.twinscrobble.spotube_plugin_twinscrobble.test_utils.FakeWebView
import io.github.joaosnet.spotube.twinscrobble.spotube_plugin_twinscrobble.test_utils.TestFixture
import io.github.joaosnet.spotube.twinscrobble.spotube_plugin_twinscrobble.test_utils.service
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class LoginTest {
    private class Setup(builtIn: LastfmCredentials? = null) {
        val storage = FakeStorage()
        val http = FakeHttp { request ->
            when {
                "validate-token" in request.url ->
                    if (request.headers["Authorization"] == "Token good") FakeHttp.ok(TestFixture.lbValid("joao")) else FakeHttp.ok(TestFixture.LB_INVALID)
                "audioscrobbler" in request.url ->
                    if (request.form["password"] == "right") FakeHttp.ok(TestFixture.LFM_SESSION_OK) else FakeHttp.status(403, TestFixture.lfmError(4, "Authentication Failed"))
                else -> FakeHttp.status(404)
            }
        }
        val service = service(http)
        val lastfmProvider = LastfmProvider(LastfmClient(service), storage) { builtIn }
        var stateChanges = 0
        val scrobbler = DualScrobbler(
            listOf(ListenBrainzProvider(ListenBrainzClient(service), storage), lastfmProvider), storage, service.nowMs,
        )
        val controller = LoginController(
            storage = storage,
            listenBrainz = ListenBrainzClient(service),
            lastfm = LastfmClient(service),
            scrobbler = scrobbler,
            lastfmCredentials = { lastfmProvider.credentials() },
            hasBuiltInLastfmKey = { builtIn != null },
            onLoginStateChanged = { stateChanges++ },
        )
    }

    @Test
    fun listenBrainzTokenIsValidatedAndStored() = runTest {
        val s = Setup()
        val status = s.controller.handle(LoginMessage(action = "save", lbToken = " good "))

        assertEquals(ServiceResult(true, "joao"), status.listenbrainz)
        assertEquals("joao", status.listenbrainzUser)
        assertEquals("good", s.storage.values[StorageKeys.LB_TOKEN])
        assertNull(status.lastfm)
        assertFalse(LoginController.encodeStatus(status).contains("good"), "status must never echo the token")
    }

    @Test
    fun invalidTokenIsNotStored() = runTest {
        val s = Setup()
        val status = s.controller.handle(LoginMessage(action = "save", lbToken = "bad"))

        assertFalse(status.listenbrainz!!.ok)
        assertEquals("lb-token-invalid", status.listenbrainz!!.code)
        assertNull(s.storage.values[StorageKeys.LB_TOKEN])
    }

    @Test
    fun lastfmWithOwnApiAccountStoresSessionNotPassword() = runTest {
        val s = Setup()
        val status = s.controller.handle(
            LoginMessage(action = "save", lfmUser = "joao", lfmPassword = "right", lfmApiKey = "k", lfmApiSecret = "sec"),
        )

        assertEquals(ServiceResult(true, "joaolfm"), status.lastfm)
        assertEquals("new-session", s.storage.values[StorageKeys.LASTFM_SESSION])
        assertEquals("k", s.storage.values[StorageKeys.LASTFM_API_KEY])
        assertFalse(s.storage.values.values.contains("right"), "the password must not be stored")
    }

    @Test
    fun lastfmWithoutAnyApiAccountAsksForOne() = runTest {
        val s = Setup(builtIn = null)
        val status = s.controller.handle(LoginMessage(action = "save", lfmUser = "joao", lfmPassword = "right"))

        assertEquals(ServiceResult(false, "lastfm-key-missing", "lastfm-key-missing"), status.lastfm)
        assertTrue(s.http.requests.isEmpty())
    }

    @Test
    fun statusActionOnlyReportsState() = runTest {
        val s = Setup()
        s.controller.handle(LoginMessage(action = "save", lbToken = "good"))
        val status = s.controller.handle(LoginMessage(action = "status"))

        assertEquals("joao", status.listenbrainzUser)
        assertNull(status.listenbrainz)
        assertFalse(status.done)
    }

    @Test
    fun bothServicesAreIndependent() = runTest {
        val s = Setup(builtIn = LastfmCredentials("k", "s"))
        val status = s.controller.handle(LoginMessage(action = "save", lbToken = "good", lfmUser = "joao", lfmPassword = "wrong"))

        assertTrue(status.listenbrainz!!.ok)
        assertEquals("Last.fm rejected the user name or password", status.lastfm!!.message)
        assertEquals("lfm-failed", status.lastfm!!.code)
        assertEquals("joao", status.listenbrainzUser)
        assertNull(status.lastfmUser)
    }

    @Test
    fun logoutOneServiceKeepsTheOther() = runTest {
        val s = Setup(builtIn = LastfmCredentials("k", "s"))
        s.controller.handle(LoginMessage(action = "save", lbToken = "good", lfmUser = "joao", lfmPassword = "right"))
        s.storage.values[StorageKeys.queue("lastfm")] = "[]"

        val status = s.controller.handle(LoginMessage(action = "logout", which = "lastfm"))

        assertEquals("joao", status.listenbrainzUser)
        assertNull(status.lastfmUser)
        assertNull(s.storage.values[StorageKeys.LASTFM_SESSION])
        assertNull(s.storage.values[StorageKeys.queue("lastfm")])
        assertNotNull(s.storage.values[StorageKeys.LB_TOKEN])

        s.controller.logoutAll()
        assertTrue(s.storage.values.isEmpty())
    }

    @Test
    fun decodesEveryShapeTheWebViewMayReturn() {
        val array = """[{"id":5,"action":"done"}]"""
        assertEquals(5L, LoginController.decodeMessages(array)!!.single().id)
        val quoted = "\"" + array.replace("\"", "\\\"") + "\""
        assertEquals("done", LoginController.decodeMessages(quoted)!!.single().action)
        assertEquals("save", LoginController.decodeMessages("""{"action":"save"}""")!!.single().action)
        assertEquals(emptyList(), LoginController.decodeMessages("[]"))
        assertNull(LoginController.decodeMessages(null))
        assertNull(LoginController.decodeMessages("null"))
        assertNull(LoginController.decodeMessages("garbage"))
    }

    @Test
    fun loginPageWorksThroughPollingWhenTheBridgeIsSilent() = runTest {
        val s = Setup()
        val webView = FakeWebView()
        val core = RealCoreAPI(webView, s.storage, s.service, s.controller, pollIntervalMs = 10, initScope = null)
        webView.pageOutbox.addAll(
            listOf(
                null, // page not loaded yet
                "[]",
                """[{"id":1,"action":"save","lbToken":"good"}]""",
                """[{"id":1,"action":"save","lbToken":"good"}]""", // duplicate id: ignored
                """[{"id":2,"action":"done"}]""",
            ),
        )

        core.login()

        assertNotNull(webView.html)
        assertTrue(webView.html!!.contains("twinTake"))
        assertTrue(webView.exited)
        assertTrue(core.loggedInFlow.value)
        assertEquals(1, s.http.requests.count { "validate-token" in it.url })
        assertTrue(webView.updates.any { "\"listenbrainzUser\":\"joao\"" in it })
    }

    @Test
    fun busyListenBrainzHasItsOwnCode() = runTest {
        val s = Setup()
        for (code in listOf(429, 503)) {
            s.http.handler = { FakeHttp.status(code) }
            val status = s.controller.handle(LoginMessage(action = "save", lbToken = "good"))
            assertEquals("lb-busy", status.listenbrainz!!.code, "HTTP $code")
        }
        s.http.handler = { throw IllegalStateException("offline") }
        assertEquals("lb-unavailable", s.controller.handle(LoginMessage(action = "save", lbToken = "good")).listenbrainz!!.code)
        assertNull(s.storage.values[StorageKeys.LB_TOKEN])
    }

    @Test
    fun aStuckServiceTimesOutWithoutBlockingTheOther() = runTest {
        val s = Setup()
        val answer = s.http.handler
        s.http.handler = { request ->
            if ("validate-token" in request.url) awaitCancellation() else answer(request)
        }
        val status = s.controller.handle(
            LoginMessage(action = "save", lbToken = "good", lfmUser = "joao", lfmPassword = "right", lfmApiKey = "k", lfmApiSecret = "s"),
        )

        assertEquals("lb-timeout", status.listenbrainz!!.code)
        assertTrue(status.lastfm!!.ok)
        assertNull(s.storage.values[StorageKeys.LB_TOKEN])
    }

    @Test
    fun loginPageWorksThroughTheBridge() = runTest {
        val s = Setup()
        val webView = FakeWebView()
        val core = RealCoreAPI(webView, s.storage, s.service, s.controller, pollIntervalMs = 10, initScope = null)
        webView.bridgeMessages.tryEmit("""[{"id":7,"action":"save","lbToken":"good"}]""")
        webView.pageOutbox.addAll(listOf("[]", "[]", "[]", """[{"id":8,"action":"done"}]"""))

        core.login()

        assertTrue(core.loggedInFlow.value)
        core.logout()
        assertFalse(core.loggedInFlow.value)
    }

    private fun Setup.core(webView: FakeWebView) =
        RealCoreAPI(webView, storage, service, controller, pollIntervalMs = 10, initScope = null)

    @Test
    fun theGearOpensThePageWithTheAccountsAndKeepsThem() = runTest {
        val s = Setup()
        s.controller.handle(LoginMessage(action = "save", lbToken = "good"))
        val webView = FakeWebView()
        webView.pageOutbox.addAll(listOf("[]", """[{"id":1,"action":"done"}]"""))

        s.core(webView).configure()

        assertTrue(webView.html!!.contains("twinTake"))
        assertTrue(webView.exited)
        assertTrue(webView.updates.first().contains("\"listenbrainzUser\":\"joao\""))
        assertEquals("good", s.storage.values[StorageKeys.LB_TOKEN])
    }

    @Test
    fun closingTheWindowEndsTheLoginEvenIfThePageNeverAnswersAgain() = runTest {
        val s = Setup()
        val webView = FakeWebView()
        var polls = 0
        webView.onTake = {
            if (++polls == 3) {
                webView.closed.tryEmit(Unit)
                awaitCancellation()
            }
        }
        val core = s.core(webView)

        core.login()

        assertEquals(3, polls)
        assertTrue(currentTime < 1_000, "took $currentTime ms")
        assertFalse(webView.exited, "the window is already gone; closing again could hit another one")
        assertFalse(core.loggedInFlow.value)
        // The page opens again afterwards.
        webView.onTake = {}
        webView.pageOutbox.add("""[{"id":9,"action":"done"}]""")
        core.login()
        assertTrue(webView.exited)
    }

    @Test
    fun closingTheWindowDuringASignInEndsItAndThePageOpensAgain() = runTest {
        val s = Setup()
        val checking = CompletableDeferred<Unit>()
        s.http.handler = { checking.complete(Unit); awaitCancellation() }
        val webView = FakeWebView()
        webView.pageOutbox.add("""[{"id":1,"action":"save","lbToken":"good","lfmUser":"joao","lfmPassword":"right","lfmApiKey":"k","lfmApiSecret":"s"}]""")
        launch { checking.await(); webView.closed.tryEmit(Unit) }
        val core = s.core(webView)

        core.login()

        assertTrue(currentTime < 1_000, "took $currentTime ms")
        assertTrue(s.storage.values.isEmpty())
        assertFalse(core.loggedInFlow.value)

        webView.html = null
        webView.pageOutbox.add("""[{"id":1,"action":"done"}]""")
        core.configure()
        assertNotNull(webView.html)
    }

    @Test
    fun aSecondRequestWhileThePageIsOpenDoesNotOpenAnother() = runTest {
        val s = Setup()
        val webView = FakeWebView()
        val core = s.core(webView)
        val first = launch { core.login() }
        delay(50)
        webView.html = null

        core.configure()

        assertNull(webView.html)
        webView.pageOutbox.add("""[{"id":1,"action":"done"}]""")
        first.join()
    }

    @Test
    fun closeWorksWhileTheWaitingPlaysAreBeingSent() = runTest {
        val s = Setup()
        s.storage.values[StorageKeys.LB_TOKEN] = "good"
        s.storage.values[StorageKeys.LB_USER] = "joao"
        s.storage.values[StorageKeys.queue("listenbrainz")] = """[{"timestamp":1,"artist":"a","track":"t"}]"""
        s.http.handler = { awaitCancellation() }
        val webView = FakeWebView()
        webView.pageOutbox.addAll(listOf("""[{"id":1,"action":"retry","which":"listenbrainz"}]""", """[{"id":2,"action":"done"}]"""))

        s.core(webView).configure()

        assertTrue(currentTime < 1_000, "took $currentTime ms")
        assertEquals(1, s.controller.status().listenbrainzSync!!.queued)
    }

    @Test
    fun pauseIsKeptReportedAndClearedByDisconnecting() = runTest {
        val s = Setup()
        s.controller.handle(LoginMessage(action = "save", lbToken = "good"))
        assertEquals(SyncState(), s.controller.status().listenbrainzSync)
        assertNull(s.controller.status().lastfmSync)

        assertTrue(s.controller.handle(LoginMessage(action = "pause", which = "listenbrainz")).listenbrainzSync!!.paused)
        s.controller.handle(LoginMessage(action = "pause", which = "../other"))
        assertFalse(s.controller.handle(LoginMessage(action = "resume", which = "listenbrainz")).listenbrainzSync!!.paused)

        s.controller.handle(LoginMessage(action = "pause", which = "listenbrainz"))
        s.storage.values[StorageKeys.lastError("listenbrainz")] = "{}"
        s.controller.logoutAll()
        assertTrue(s.storage.values.isEmpty())
    }

    private fun Setup.connectedAs(user: String) {
        storage.values[StorageKeys.LB_TOKEN] = "old"
        storage.values[StorageKeys.LB_USER] = user
        storage.values[StorageKeys.queue("listenbrainz")] = """[{"timestamp":1,"artist":"a","track":"t"}]"""
    }

    @Test
    fun anotherAccountNeverGetsThePlaysOfThePreviousOne() = runTest {
        val s = Setup()
        s.connectedAs("someone-else")

        val status = s.controller.handle(LoginMessage(action = "save", lbToken = "good"))
        s.scrobbler.retryQueued()

        assertEquals(0, status.listenbrainzSync!!.queued)
        assertTrue(s.http.requests.none { "submit-listens" in it.url })
    }

    @Test
    fun aNewTokenOfTheSameAccountKeepsTheWaitingPlays() = runTest {
        val s = Setup()
        s.connectedAs("Joao")

        val status = s.controller.handle(LoginMessage(action = "save", lbToken = "good"))

        assertEquals(1, status.listenbrainzSync!!.queued)
        assertEquals("good", s.storage.values[StorageKeys.LB_TOKEN])
    }

    @Test
    fun bothServicesStuckAnswerBeforeThePageGivesUp() = runTest {
        val s = Setup(builtIn = LastfmCredentials("k", "s"))
        s.http.handler = { awaitCancellation() }

        val status = s.controller.handle(LoginMessage(id = 7, action = "save", lbToken = "good", lfmUser = "joao", lfmPassword = "right"))

        assertTrue(currentTime < 45_000, "took $currentTime ms")
        assertEquals("lb-timeout", status.listenbrainz!!.code)
        assertEquals("lfm-timeout", status.lastfm!!.code)
        assertEquals(7, status.replyTo)
    }

    @Test
    fun aSecretInAnExceptionNeverReachesThePage() = runTest {
        val s = Setup(builtIn = LastfmCredentials("k", "s"))
        s.http.handler = { error("Token leaked-secret password=leaked-secret") }
        val webView = FakeWebView()
        webView.pageOutbox.add("""[{"id":1,"action":"save","lbToken":"leaked-secret","lfmUser":"joao","lfmPassword":"leaked-secret"}]""")
        webView.pageOutbox.add("""[{"id":2,"action":"done"}]""")

        s.core(webView).login()

        assertTrue(webView.updates.any { "lb-unavailable" in it })
        assertTrue(webView.updates.none { "leaked-secret" in it })
    }

    @Test
    fun closingTheWindowWhileTheTokenIsStoredForeverFreesThePage() = runTest {
        val s = Setup()
        s.storage.onChange = { key -> if (key == StorageKeys.LB_TOKEN) awaitCancellation() }
        val webView = FakeWebView()
        webView.pageOutbox.add("""[{"id":1,"action":"save","lbToken":"good"}]""")
        val core = s.core(webView)
        val login = launch { core.login() }
        delay(2_000)
        webView.closed.emit(Unit)
        login.join()
        assertTrue(currentTime < 10_000, "took $currentTime ms")
        assertFalse(core.loggedInFlow.value)

        s.storage.onChange = {}
        webView.pageOutbox.add("""[{"id":1,"action":"save","lbToken":"good"}]""")
        webView.pageOutbox.add("""[{"id":2,"action":"done"}]""")
        core.login()

        assertEquals("good", s.storage.values[StorageKeys.LB_TOKEN])
        assertEquals("joao", s.controller.status().listenbrainzUser)
    }

    @Test
    fun accountsThatCannotBeReadAfterClosingDoNotHoldThePage() = runTest {
        for (problem in listOf<suspend () -> Unit>({ awaitCancellation() }, { error("disk gone") })) {
            val s = Setup()
            s.controller.handle(LoginMessage(action = "save", lbToken = "good"))
            val webView = FakeWebView()
            val core = s.core(webView)
            core.refreshLoginState()
            val start = currentTime
            val page = launch { core.configure() }
            delay(1_000)
            s.storage.onRead = { problem() }
            webView.closed.emit(Unit)
            page.join()

            assertTrue(currentTime - start < 10_000, "took ${currentTime - start} ms")
            assertTrue(core.loggedInFlow.value, "the last known state stays")

            s.storage.onRead = {}
            webView.html = null
            webView.pageOutbox.add("""[{"id":1,"action":"done"}]""")
            core.login()
            assertNotNull(webView.html, "the page opens again")
        }
    }

    /** "Not saved" and a working sign-in never go together, whichever change of the storage stops. */
    @Test
    fun theAnswerAlwaysMatchesWhatWasStored() = runTest {
        val problems = listOf<suspend () -> Unit>({ error("disk full") }, { awaitCancellation() })
        val failed = mutableSetOf<String>()
        for (problem in problems) for (previous in listOf(null, "joao", "someone-else")) for (step in 1..14) {
            val s = Setup(builtIn = LastfmCredentials("k", "s"))
            if (previous != null) {
                s.connectedAs(previous)
                s.storage.values[StorageKeys.LASTFM_SESSION] = "old"
                s.storage.values[StorageKeys.LASTFM_USER] = if (previous == "joao") "joaolfm" else previous
                s.storage.values[StorageKeys.authError("listenbrainz")] = "refused"
                s.storage.values[StorageKeys.authError("lastfm")] = "refused"
            }
            val seen = mutableMapOf<String, Int>()
            // Only this one change stops: the ones after it would work.
            s.storage.onChange = { key ->
                val service = if ("lastfm" in key) "lastfm" else "listenbrainz"
                seen[service] = (seen[service] ?: 0) + 1
                if (seen.getValue(service) == step) { failed += key; problem() }
            }

            val status = s.controller.handle(LoginMessage(action = "save", lbToken = "good", lfmUser = "joao", lfmPassword = "right"))

            val case = "previous $previous, step $step"
            assertEquals(s.storage.values[StorageKeys.LB_TOKEN] == "good", status.listenbrainz!!.ok, "listenbrainz, $case")
            assertEquals(s.storage.values[StorageKeys.LASTFM_SESSION] == "new-session", status.lastfm!!.ok, "lastfm, $case")
        }
        val expected = setOf("listenbrainz", "lastfm").map { StorageKeys.authError(it) } + StorageKeys.LB_TOKEN + StorageKeys.LASTFM_SESSION
        assertTrue(failed.containsAll(expected), "the test stopped at $failed")
    }

    /** Stops the storage at each change of an account switch: what is left must never mix two accounts. */
    @Test
    fun anAccountSwitchStoppedAtAnyStepNeverMixesTwoAccounts() = runTest {
        val problems = listOf<suspend () -> Unit>({ error("disk full") }, { awaitCancellation() })
        for (problem in problems) for (step in 1..14) {
            val s = Setup(builtIn = LastfmCredentials("k", "s"))
            s.connectedAs("someone-else")
            s.storage.values[StorageKeys.LASTFM_SESSION] = "old"
            s.storage.values[StorageKeys.LASTFM_USER] = "someone-else"
            s.storage.values[StorageKeys.queue("lastfm")] = s.storage.values.getValue(StorageKeys.queue("listenbrainz"))
            val seen = mutableMapOf<String, Int>()
            s.storage.onChange = { key ->
                val service = if ("lastfm" in key) "lastfm" else "listenbrainz"
                seen[service] = (seen[service] ?: 0) + 1
                if (seen.getValue(service) >= step) problem()
            }

            s.controller.handle(LoginMessage(action = "save", lbToken = "good", lfmUser = "joao", lfmPassword = "right"))

            val accounts = listOf(
                Triple(StorageKeys.LB_TOKEN, StorageKeys.LB_USER, "listenbrainz"),
                Triple(StorageKeys.LASTFM_SESSION, StorageKeys.LASTFM_USER, "lastfm"),
            )
            for ((secret, user, service) in accounts) {
                val queued = s.storage.values[StorageKeys.queue(service)] != null
                val name = s.storage.values[user]
                assertNotNull(name, "$service step $step")
                when (s.storage.values[secret]) {
                    null -> assertTrue(!queued || name == "someone-else", "$service step $step")
                    "old" -> assertTrue(queued && name == "someone-else", "$service step $step")
                    else -> assertTrue(!queued && name != "someone-else", "$service step $step")
                }
            }
        }
    }

    @Test
    fun aFailingStorageGivesAFixedMessage() = runTest {
        val s = Setup()
        s.storage.onChange = { error("could not write leaked-secret") }
        val webView = FakeWebView()
        webView.pageOutbox.add("""[{"id":1,"action":"save","lbToken":"good"}]""")
        webView.pageOutbox.add("""[{"id":2,"action":"done"}]""")

        s.core(webView).login()

        assertTrue(webView.updates.any { "\"not-saved\"" in it })
        assertTrue(webView.updates.none { "leaked-secret" in it })
    }
}
