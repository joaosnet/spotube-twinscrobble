package io.github.joaosnet.spotube.twinscrobble.spotube_plugin_twinscrobble.test_utils

import io.github.joaosnet.spotube.twinscrobble.spotube_plugin_twinscrobble.core.Twinscrobble
import io.github.joaosnet.spotube.twinscrobble.spotube_plugin_twinscrobble.core.model.PendingScrobble
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flowOf
import org.spotube.plugin_interfaces.host_apis.Cookie
import org.spotube.plugin_interfaces.host_apis.HttpClientAPI
import org.spotube.plugin_interfaces.host_apis.HttpMethod
import org.spotube.plugin_interfaces.host_apis.HttpResponse
import org.spotube.plugin_interfaces.host_apis.PersistedStorageAPI
import org.spotube.plugin_interfaces.host_apis.WebViewAPI
import org.spotube.plugin_interfaces.plugin_apis.scrobble.ScrobbleTrack
import java.net.URLDecoder
import java.security.MessageDigest

data class RecordedRequest(
    val method: HttpMethod,
    val url: String,
    val headers: Map<String, String>,
    val body: String?,
) {
    /** Decoded form fields of an x-www-form-urlencoded body. */
    val form: Map<String, String> by lazy {
        body.orEmpty().split('&').filter { it.contains('=') }.associate {
            val (k, v) = it.split('=', limit = 2)
            URLDecoder.decode(k, "UTF-8") to URLDecoder.decode(v, "UTF-8")
        }
    }
}

/** Fake host HTTP client: answers with [handler] and records every request. */
class FakeHttp(var handler: suspend (RecordedRequest) -> HttpResponse = { ok() }) : HttpClientAPI {
    val requests = mutableListOf<RecordedRequest>()

    override suspend fun request(
        method: HttpMethod,
        url: String,
        requestHeaders: Map<String, String>?,
        body: String?,
    ): HttpResponse {
        val request = RecordedRequest(method, url, requestHeaders.orEmpty(), body)
        requests += request
        return handler(request)
    }

    fun to(host: String) = requests.filter { host in it.url }

    companion object {
        fun ok(body: String = """{"status":"ok"}""", headers: Map<String, String> = emptyMap()) =
            HttpResponse(200, headers, body)

        fun status(code: Int, body: String = "{}", headers: Map<String, String> = emptyMap()) =
            HttpResponse(code, headers, body)
    }
}

class FakeStorage(initial: Map<String, String> = emptyMap()) : PersistedStorageAPI {
    val values = initial.toMutableMap()
    /** Runs before each write or removal: throw or delay here to act as a failing or slow storage. */
    var onChange: suspend (key: String) -> Unit = {}
    /** Runs before each read. */
    var onRead: suspend (key: String) -> Unit = {}
    override suspend fun putString(key: String, value: String) { onChange(key); values[key] = value }
    override suspend fun getString(key: String): String? { onRead(key); return values[key] }
    override suspend fun remove(key: String) { onChange(key); values.remove(key) }
    override suspend fun getKeys(): List<String> = values.keys.toList()
}

/** Fake WebView: [pageOutbox] holds what `window.twinTake()` returns on each poll. */
class FakeWebView : WebViewAPI {
    val pageOutbox = ArrayDeque<String?>()
    val bridgeMessages = MutableSharedFlow<String>(replay = 16)
    val scripts = mutableListOf<String>()
    var html: String? = null
    var exited = false
    /** Emit to act as the user closing the window; like the host, nothing is replayed. */
    val closed = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    /** Runs on each poll, before the answer. */
    var onTake: suspend () -> Unit = {}

    override fun navigateTo(url: String) = Unit
    override fun navigateToHTML(html: String) { this.html = html }
    override suspend fun getCookies(url: String): List<Cookie> = emptyList()
    override suspend fun evaluateJavaScript(script: String): String? {
        scripts += script
        if (script.contains("twinTake")) onTake()
        return if (script.contains("twinTake")) pageOutbox.removeFirstOrNull() ?: "[]" else "\"ok\""
    }
    override fun urlChangeFlow(): Flow<String> = emptyFlow()
    override fun webviewCreatedFlow(): Flow<Unit> = flowOf(Unit)
    override fun postMessagesFlow(): Flow<String> = bridgeMessages
    override fun webviewClosedFlow(): Flow<Unit> = closed
    override fun exitWebView() { exited = true }

    val updates get() = scripts.filter { it.contains("twinUpdate") }
}

class TestClock(var ms: Long = 1_750_000_000_000L) {
    val now: () -> Long = { ms }
}

val jdkMd5: suspend (ByteArray) -> ByteArray = { MessageDigest.getInstance("MD5").digest(it) }

fun md5Hex(text: String): String =
    MessageDigest.getInstance("MD5").digest(text.toByteArray()).joinToString("") { "%02x".format(it) }

fun service(http: FakeHttp, clock: TestClock = TestClock(), log: MutableList<String> = mutableListOf()) =
    Twinscrobble(httpClientAPI = http, md5 = jdkMd5, nowMs = clock.now, log = { log += it })

object TestFixture {
    const val LB_TOKEN = "lb-test-token-0000"
    const val LFM_KEY = "test-api-key"
    const val LFM_SECRET = "test-api-secret"
    const val LFM_SESSION = "test-session"

    val play = PendingScrobble(
        timestamp = 1_750_000_000L,
        artist = "Caetano Veloso",
        track = "Sozinho",
        album = "Prenda Minha",
        durationMs = 215_000L,
        provider = "spotify",
    )

    val track = ScrobbleTrack(
        timestamp = 1_750_000_000L,
        trackId = "t1",
        artistId = "a1",
        albumId = "al1",
        trackName = "Sozinho",
        artistName = "Caetano Veloso",
        albumName = "Prenda Minha",
        streamingProvider = "spotify",
        durationMs = 215_000L,
    )

    fun lbValid(user: String = "joao") = """{"code":200,"message":"Token valid.","valid":true,"user_name":"$user"}"""
    const val LB_INVALID = """{"code":200,"message":"Token invalid.","valid":false}"""
    const val LFM_SESSION_OK = """{"session":{"name":"joaolfm","key":"new-session","subscriber":0}}"""
    const val LFM_SCROBBLE_OK = """{"scrobbles":{"@attr":{"accepted":1,"ignored":0}}}"""
    const val LFM_NOW_OK = """{"nowplaying":{}}"""

    fun lfmError(code: Int, message: String = "error") = """{"error":$code,"message":"$message"}"""
}
