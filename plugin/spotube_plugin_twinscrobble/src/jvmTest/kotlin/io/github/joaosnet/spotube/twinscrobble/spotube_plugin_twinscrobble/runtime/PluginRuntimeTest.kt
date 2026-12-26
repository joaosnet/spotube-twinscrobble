package io.github.joaosnet.spotube.twinscrobble.spotube_plugin_twinscrobble.runtime

import app.cash.zipline.Zipline
import app.cash.zipline.loader.DefaultFreshnessCheckerNotFresh
import app.cash.zipline.loader.LoadResult
import app.cash.zipline.loader.ManifestVerifier
import app.cash.zipline.loader.ZiplineHttpClient
import app.cash.zipline.loader.ZiplineLoader
import io.github.joaosnet.spotube.twinscrobble.spotube_plugin_twinscrobble.core.StorageKeys
import io.github.joaosnet.spotube.twinscrobble.spotube_plugin_twinscrobble.test_utils.FakeHttp
import io.github.joaosnet.spotube.twinscrobble.spotube_plugin_twinscrobble.test_utils.FakeStorage
import io.github.joaosnet.spotube.twinscrobble.spotube_plugin_twinscrobble.test_utils.FakeWebView
import io.github.joaosnet.spotube.twinscrobble.spotube_plugin_twinscrobble.test_utils.TestFixture
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.first
import kotlinx.serialization.builtins.serializer
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okio.ByteString
import okio.ByteString.Companion.toByteString
import org.spotube.plugin_interfaces.core.Initializer
import org.spotube.plugin_interfaces.core.Initializer_SERVICE_NAME
import org.spotube.plugin_interfaces.host_apis.CryptoAPI
import org.spotube.plugin_interfaces.host_apis.CryptoAPI_SERVICE_NAME
import org.spotube.plugin_interfaces.host_apis.HttpClientAPI
import org.spotube.plugin_interfaces.host_apis.HttpClientAPI_SERVICE_NAME
import org.spotube.plugin_interfaces.host_apis.PersistedStorageAPI
import org.spotube.plugin_interfaces.host_apis.PersistedStorageAPI_SERVICE_NAME
import org.spotube.plugin_interfaces.host_apis.WebViewAPI
import org.spotube.plugin_interfaces.host_apis.WebViewAPI_SERVICE_NAME
import org.spotube.plugin_interfaces.plugin_apis.core.CoreAPI
import org.spotube.plugin_interfaces.plugin_apis.core.CoreAPI_SERVICE_NAME
import org.spotube.plugin_interfaces.plugin_apis.scrobble.ScrobbleAPI
import org.spotube.plugin_interfaces.plugin_apis.scrobble.ScrobbleAPI_SERVICE_NAME
import java.io.File
import java.util.concurrent.Executors
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Loads the compiled production plugin (QuickJS bytecode) the same way Spotube does, binds fake
 * host APIs and drives login and scrobbling through the real Zipline bridge.
 */
class PluginRuntimeTest {
    private val ziplineDir = System.getProperty("twinscrobble.ziplineDir")?.let(::File)

    private class FileHttpClient(private val dir: File) : ZiplineHttpClient() {
        override suspend fun download(url: String, requestHeaders: List<Pair<String, String>>): ByteString =
            dir.resolve(url.substringAfterLast('/')).readBytes().toByteString()
    }

    @Test
    fun compiledPluginLogsInAndScrobblesInsideQuickJs() {
        val dir = ziplineDir ?: error("twinscrobble.ziplineDir not set")
        assertTrue(dir.resolve("manifest.zipline.json").isFile, "missing compiled plugin in $dir")
        val executor = Executors.newSingleThreadExecutor { Thread(null, it, "zipline", 64L * 1024 * 1024) }
        val dispatcher = executor.asCoroutineDispatcher()

        var rateLimited = false
        val http = FakeHttp { request ->
            when {
                "validate-token" in request.url -> FakeHttp.ok(TestFixture.lbValid("joao"))
                "submit-listens" in request.url && rateLimited ->
                    FakeHttp.status(429, headers = mapOf("X-RateLimit-Reset-In" to "120"))
                else -> FakeHttp.ok()
            }
        }
        val storage = FakeStorage()
        val webView = FakeWebView().apply {
            pageOutbox.addAll(
                listOf(
                    "[]",
                    // Some WebViews return the script result JSON-quoted.
                    Json.encodeToString(String.serializer(), """[{"id":1,"action":"save","lbToken":"good-token"}]"""),
                    """[{"id":2,"action":"done"}]""",
                ),
            )
        }

        runBlocking {
            withContext(dispatcher) {
                val loader = ZiplineLoader(dispatcher, ManifestVerifier.NO_SIGNATURE_CHECKS, FileHttpClient(dir))
                val result = loader.loadOnce("twinscrobble-test", DefaultFreshnessCheckerNotFresh, "http://localhost/manifest.zipline.json")
                check(result is LoadResult.Success) { "load failed: $result" }
                val zipline: Zipline = result.zipline
                try {
                    val initializer = zipline.take<Initializer>(Initializer_SERVICE_NAME)
                    zipline.bind<HttpClientAPI>(HttpClientAPI_SERVICE_NAME, http)
                    zipline.bind<CryptoAPI>(CryptoAPI_SERVICE_NAME, Md5OnlyCrypto())
                    zipline.bind<WebViewAPI>(WebViewAPI_SERVICE_NAME, webView)
                    zipline.bind<PersistedStorageAPI>(PersistedStorageAPI_SERVICE_NAME, storage)
                    initializer.initialize()

                    val core = zipline.take<CoreAPI>(CoreAPI_SERVICE_NAME)
                    val scrobble = zipline.take<ScrobbleAPI>(ScrobbleAPI_SERVICE_NAME)

                    withTimeout(30_000) { core.login() }
                    assertTrue(webView.exited, "login page should close after Done")
                    assertEquals("good-token", storage.values[StorageKeys.LB_TOKEN])
                    withTimeout(5_000) { core.loggedInFlow.first { it } }

                    scrobble.scrobble(TestFixture.track)
                    val types = http.to("submit-listens").map {
                        Json.parseToJsonElement(it.body!!).jsonObject["listen_type"]!!.jsonPrimitive.content
                    }
                    assertEquals(listOf("playing_now", "single"), types)
                    assertTrue(http.to("audioscrobbler").isEmpty(), "Last.fm is not connected")
                    assertEquals("Token good-token", http.to("submit-listens").first().headers["Authorization"])

                    // 429: the play is queued and the next one does not hit ListenBrainz.
                    rateLimited = true
                    scrobble.scrobble(TestFixture.track.copy(timestamp = TestFixture.track.timestamp + 300))
                    val afterLimit = http.to("submit-listens").size
                    scrobble.scrobble(TestFixture.track.copy(timestamp = TestFixture.track.timestamp + 600))
                    assertEquals(afterLimit, http.to("submit-listens").size)
                    assertTrue(storage.values[StorageKeys.queue("listenbrainz")]!!.contains("Sozinho"))

                    // The gear: "Try now" after the limit is over sends both; then pause ListenBrainz.
                    rateLimited = false
                    storage.values.remove(StorageKeys.blockedUntil("listenbrainz"))
                    webView.exited = false
                    webView.scripts.clear()
                    webView.pageOutbox.addAll(listOf("[]", """[{"id":11,"action":"retry","which":"listenbrainz"}]"""))
                    webView.onTake = {
                        if (storage.values[StorageKeys.queue("listenbrainz")] == null && webView.pageOutbox.isEmpty()) {
                            webView.pageOutbox.add("""[{"id":12,"action":"pause","which":"listenbrainz"},{"id":13,"action":"done"}]""")
                        }
                    }
                    withTimeout(30_000) { core.configure() }
                    assertTrue(webView.exited)
                    assertTrue(webView.updates.first().contains("\"queued\":2"), webView.updates.first())
                    assertTrue(http.to("submit-listens").last().body!!.contains("\"import\""))
                    assertEquals("true", storage.values[StorageKeys.paused("listenbrainz")])
                    val beforePaused = http.to("submit-listens").size
                    scrobble.scrobble(TestFixture.track.copy(timestamp = TestFixture.track.timestamp + 900))
                    assertEquals(beforePaused, http.to("submit-listens").size)

                    // Closing the window ends the call, even with a script that never answers.
                    webView.exited = false
                    webView.onTake = { webView.closed.tryEmit(Unit); awaitCancellation() }
                    withTimeout(10_000) { core.configure() }
                    assertEquals(false, webView.exited)

                    core.logout()
                    assertTrue(storage.values.isEmpty())
                } finally {
                    zipline.close()
                }
            }
        }
        executor.shutdown()
    }
}
