package io.github.joaosnet.spotube.twinscrobble.spotube_plugin_twinscrobble.core

import io.github.joaosnet.spotube.twinscrobble.spotube_plugin_twinscrobble.test_utils.FakeHttp
import io.github.joaosnet.spotube.twinscrobble.spotube_plugin_twinscrobble.test_utils.FakeStorage
import io.github.joaosnet.spotube.twinscrobble.spotube_plugin_twinscrobble.test_utils.FakeWebView
import io.github.joaosnet.spotube.twinscrobble.spotube_plugin_twinscrobble.test_utils.TestFixture
import io.github.joaosnet.spotube.twinscrobble.spotube_plugin_twinscrobble.test_utils.service
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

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
        val controller = LoginController(
            storage = storage,
            listenBrainz = ListenBrainzClient(service),
            lastfm = LastfmClient(service),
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
}
