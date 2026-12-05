package io.github.joaosnet.spotube.twinscrobble.spotube_plugin_twinscrobble.core

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import net.swiftzer.semver.SemVer
import org.spotube.plugin_interfaces.host_apis.HttpMethod
import org.spotube.plugin_interfaces.host_apis.PersistedStorageAPI
import org.spotube.plugin_interfaces.host_apis.WebViewAPI
import org.spotube.plugin_interfaces.plugin_apis.core.CoreAPI
import org.spotube.plugin_interfaces.plugin_apis.core.PluginUpdateInfo

/**
 * Sign-in for both services runs on the plugin's own page. The page talks to the plugin through
 * two independent channels, so a WebView whose JavaScript bridge never becomes ready (the cause of
 * "The app connection is not ready") still works:
 *  1. the host bridge (`window.sendMessage` / `kmpJsBridge`) -> [WebViewAPI.postMessagesFlow];
 *  2. the plugin polling the page with [WebViewAPI.evaluateJavaScript] (`window.twinTake()`).
 */
class RealCoreAPI(
    private val webViewAPI: WebViewAPI,
    private val storage: PersistedStorageAPI,
    private val service: Twinscrobble,
    private val controller: LoginController,
    private val pollIntervalMs: Long = 700L,
    private val loginTimeoutMs: Long = 20 * 60_000L,
    initScope: CoroutineScope? = CoroutineScope(SupervisorJob() + Dispatchers.Default),
) : CoreAPI {
    override val requiresAuthentication: Boolean = true

    private val _loggedInFlow = MutableStateFlow(false)
    override val loggedInFlow: StateFlow<Boolean> = _loggedInFlow.asStateFlow()

    init {
        initScope?.launch { refreshLoginState() }
    }

    suspend fun refreshLoginState() {
        _loggedInFlow.value = !storage.getString(StorageKeys.LB_TOKEN).isNullOrBlank() ||
            !storage.getString(StorageKeys.LASTFM_SESSION).isNullOrBlank()
    }

    override suspend fun checkPluginUpdates(currentVersion: SemVer): PluginUpdateInfo? {
        val response = try {
            service.httpClientAPI.request(
                method = HttpMethod.Get,
                url = LATEST_RELEASE_URL,
                requestHeaders = mapOf(
                    "Accept" to "application/vnd.github+json",
                    "X-GitHub-Api-Version" to "2022-11-28",
                    "User-Agent" to Twinscrobble.USER_AGENT,
                ),
                body = null,
            )
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            return null
        }
        if (response.statusCode !in 200..299) return null
        val release = runCatching { Twinscrobble.json.parseToJsonElement(response.body.orEmpty()).jsonObject }.getOrNull()
            ?: return null
        val version = RELEASE_TAG.matchEntire(release.text("tag_name").orEmpty())?.groupValues?.get(1)
            ?.let { runCatching { SemVer.parse(it) }.getOrNull() }
            ?: return null
        if (version <= currentVersion) return null
        val url = release["assets"]?.jsonArray?.map { it.jsonObject }
            ?.firstOrNull { it.text("name") == RELEASE_ASSET_NAME }
            ?.text("browser_download_url")
            ?: return null
        return PluginUpdateInfo(
            latestVersion = version.toString(),
            directDownloadUrl = url,
            releaseNotes = release.text("body") ?: "See ${release.text("html_url").orEmpty()}",
        )
    }

    override fun supportMarkdownText(currentVersion: SemVer): String = """
        **TwinScrobble** sends your Spotube plays to **ListenBrainz** (free) and, optionally, to **Last.fm**.

        - ListenBrainz: paste your User Token from [listenbrainz.org/settings](https://listenbrainz.org/settings/).
        - Last.fm (optional): sign in with your user name and password plus your own API account from [last.fm/api](https://www.last.fm/api/account/create), which now requires Last.fm Pro.
        - If one service is down or rate limited, the other keeps working and missed plays are retried later.

        Find your musical twin: ${Twinscrobble.REPOSITORY}
    """.trimIndent()

    override suspend fun login() {
        withTimeoutOrNull(loginTimeoutMs) { runLoginPage() }
        refreshLoginState()
    }

    private suspend fun runLoginPage() = coroutineScope {
        val inbox = Channel<String>(Channel.UNLIMITED)
        val bridge = launch(start = CoroutineStart.UNDISPATCHED) {
            try {
                webViewAPI.postMessagesFlow().collect { inbox.send(it) }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                service.log("Login bridge unavailable; using polling only")
            }
        }
        // Kept free of `return` inside try/finally: QuickJS (Zipline's compiler) rejects the
        // generator code Kotlin/JS emits for that shape ("unconsistent stack size").
        try {
            webViewAPI.navigateToHTML(LoginPage.HTML)
            pollLoginPage(inbox)
        } finally {
            bridge.cancel()
            inbox.close()
            runCatching { webViewAPI.exitWebView() }
        }
    }

    private suspend fun pollLoginPage(inbox: Channel<String>) {
        val seen = mutableSetOf<Long>()
        val pageReady = booleanArrayOf(false)
        var done = false
        while (!done) {
            val batch = mutableListOf<LoginMessage>()
            var raw = inbox.tryReceive().getOrNull()
            while (raw != null) {
                LoginController.decodeMessages(raw)?.let(batch::addAll)
                raw = inbox.tryReceive().getOrNull()
            }
            val polledMessages = LoginController.decodeMessages(pollPage())
            if (polledMessages != null) {
                batch += polledMessages
                if (!pageReady[0]) {
                    pageReady[0] = true
                    push(controller.status())
                }
            }
            done = handleBatch(batch, seen)
            if (!done) delay(pollIntervalMs)
        }
    }

    private suspend fun pollPage(): String? = try {
        webViewAPI.evaluateJavaScript(TAKE_SCRIPT)
    } catch (error: CancellationException) {
        throw error
    } catch (error: Exception) {
        null
    }

    /** Handles new messages; returns true once the user pressed "Done". */
    private suspend fun handleBatch(batch: List<LoginMessage>, seen: MutableSet<Long>): Boolean {
        var done = false
        for (message in batch) {
            if (done || (message.id != 0L && !seen.add(message.id))) continue
            val status = handleSafely(message)
            refreshLoginState()
            if (status.done) done = true else push(status)
        }
        return done
    }

    private suspend fun handleSafely(message: LoginMessage): LoginStatus = try {
        controller.handle(message)
    } catch (error: CancellationException) {
        throw error
    } catch (error: Exception) {
        controller.status(listenbrainz = ServiceResult(false, error.message ?: "error"))
    }

    private suspend fun push(status: LoginStatus) {
        val payload = LoginController.encodeStatus(status)
        try {
            webViewAPI.evaluateJavaScript("window.twinUpdate && window.twinUpdate($payload); 'ok'")
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            service.log("Could not update the login page")
        }
    }

    override suspend fun logout() {
        controller.logoutAll()
        refreshLoginState()
    }

    private fun JsonObject.text(key: String): String? = this[key]?.jsonPrimitive?.contentOrNull

    companion object {
        const val TAKE_SCRIPT = "(window.twinTake ? window.twinTake() : null)"
        const val LATEST_RELEASE_URL = "https://api.github.com/repos/joaosnet/spotube-twinscrobble/releases/latest"
        const val RELEASE_ASSET_NAME = "spotube-twinscrobble.smplug"
        private val RELEASE_TAG = Regex("""^v(\d+\.\d+\.\d+.*)$""")
    }
}
