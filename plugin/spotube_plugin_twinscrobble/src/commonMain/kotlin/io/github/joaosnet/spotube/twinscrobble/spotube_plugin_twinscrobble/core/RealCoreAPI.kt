package io.github.joaosnet.spotube.twinscrobble.spotube_plugin_twinscrobble.core

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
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
    /** Safety net only: the page normally ends with "Close" or when its window is closed. */
    private val pageTimeoutMs: Long = 2 * 60 * 60_000L,
    /** Sends the plays left from the last session, once Spotube has loaded the plugin. */
    private val onStart: suspend () -> Unit = {},
    /** How long the accounts may take to be read before the last known answer stays. */
    private val storageTimeoutMs: Long = DualScrobbler.STORAGE_TIMEOUT_MS,
    initScope: CoroutineScope? = CoroutineScope(SupervisorJob() + Dispatchers.Default),
) : CoreAPI {
    override val requiresAuthentication: Boolean = true

    private val pageLock = Mutex()
    private val _loggedInFlow = MutableStateFlow(false)
    override val loggedInFlow: StateFlow<Boolean> = _loggedInFlow.asStateFlow()

    init {
        initScope?.launch {
            refreshLoginState()
            onStart()
        }
    }

    /**
     * Never waits forever and never throws: [login] and [configure] end with it, so a storage that
     * stops answering would otherwise leave the button in Spotube loading. The last known state stays.
     */
    suspend fun refreshLoginState() {
        val loggedIn = try {
            withTimeoutOrNull(storageTimeoutMs) {
                !storage.getString(StorageKeys.LB_TOKEN).isNullOrBlank() ||
                    !storage.getString(StorageKeys.LASTFM_SESSION).isNullOrBlank()
            }
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            null
        }
        if (loggedIn == null) service.log("The accounts could not be read; keeping the last known state")
        else _loggedInFlow.value = loggedIn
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
        - The gear opens your accounts, the plays waiting to be sent, the pause of each service and **My twin**.

        Find your musical twin: ${Twinscrobble.REPOSITORY}
    """.trimIndent()

    override suspend fun login() = openPage()

    /** The gear in Spotube's plugin list (6.3+): the same page, with the accounts already connected. */
    override suspend fun configure() = openPage()

    private suspend fun openPage() {
        if (!pageLock.tryLock()) {
            service.log("The plugin page is already open")
            return
        }
        try {
            withTimeoutOrNull(pageTimeoutMs) { runPage() }
        } finally {
            pageLock.unlock()
        }
        refreshLoginState()
    }

    /** State of one opened page. */
    private class PageSession {
        val inbox = Channel<String>(Channel.UNLIMITED)
        val seen = mutableSetOf<Long>()
        var closed = false
    }

    private suspend fun runPage() = coroutineScope {
        val session = PageSession()
        val bridge = launch(start = CoroutineStart.UNDISPATCHED) {
            collectSafely("Login bridge unavailable; using polling only") {
                webViewAPI.postMessagesFlow().collect { session.inbox.send(it) }
            }
        }
        val retries = Job(coroutineContext[Job])
        val poll = launch(start = CoroutineStart.LAZY) {
            webViewAPI.navigateToHTML(LoginPage.HTML)
            pollPage(session, CoroutineScope(coroutineContext + retries))
        }
        // Subscribed before the window opens, because the host does not repeat the event. A script
        // call may never answer once the window is gone, so the polling is cancelled, not only told.
        // That also gives up a sign-in still being checked; one already accepted gets a few seconds to be stored.
        val closeWatch = launch(start = CoroutineStart.UNDISPATCHED) {
            collectSafely("Cannot tell when the window closes") {
                webViewAPI.webviewClosedFlow().first()
                session.closed = true
                poll.cancel()
            }
        }
        // Kept free of `return` inside try/finally: QuickJS (Zipline's compiler) rejects the
        // generator code Kotlin/JS emits for that shape ("unconsistent stack size").
        try {
            poll.join()
        } finally {
            closeWatch.cancel()
            bridge.cancel()
            retries.cancel()
            session.inbox.close()
            if (!session.closed) runCatching { webViewAPI.exitWebView() }
        }
    }

    private suspend fun collectSafely(problem: String, block: suspend () -> Unit) {
        try {
            block()
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            service.log(problem)
        }
    }

    private suspend fun pollPage(session: PageSession, retryScope: CoroutineScope) {
        var pageReady = false
        var done = false
        while (!done && !session.closed) {
            val batch = mutableListOf<LoginMessage>()
            var raw = session.inbox.tryReceive().getOrNull()
            while (raw != null) {
                LoginController.decodeMessages(raw)?.let(batch::addAll)
                raw = session.inbox.tryReceive().getOrNull()
            }
            val polledMessages = LoginController.decodeMessages(takeFromPage())
            if (polledMessages != null) {
                batch += polledMessages
                if (!pageReady) {
                    pageReady = true
                    push(controller.status())
                }
            }
            done = handleBatch(batch, session, retryScope)
            if (!done && !session.closed) delay(pollIntervalMs)
        }
    }

    private suspend fun takeFromPage(): String? = try {
        webViewAPI.evaluateJavaScript(TAKE_SCRIPT)
    } catch (error: CancellationException) {
        throw error
    } catch (error: Exception) {
        null
    }

    /** Handles new messages; returns true once the user pressed "Close". */
    private suspend fun handleBatch(batch: List<LoginMessage>, session: PageSession, retryScope: CoroutineScope): Boolean {
        var done = false
        for (message in batch) {
            if (done || (message.id != 0L && !session.seen.add(message.id))) continue
            if (message.action == "retry") {
                // Sending can take a while; the page keeps answering (and closing) meanwhile.
                retryScope.launch { push(handleSafely(message)) }
                continue
            }
            val status = handleSafely(message)
            refreshLoginState()
            if (status.done) done = true
            else if (!session.closed) {
                push(status)
                // A service that works again gets the plays that were waiting for it.
                if (message.action == "save" || message.action == "resume") {
                    retryScope.launch { retryWaiting(status) }
                }
            }
        }
        return done
    }

    private suspend fun retryWaiting(status: LoginStatus) {
        val waiting = listOfNotNull(status.listenbrainzSync, status.lastfmSync).any { it.queued > 0 && !it.paused }
        if (waiting) push(handleSafely(LoginMessage(action = "retry")))
    }

    private suspend fun handleSafely(message: LoginMessage): LoginStatus = try {
        controller.handle(message)
    } catch (error: CancellationException) {
        throw error
    } catch (error: Exception) {
        // Never the exception's own text: it can quote a token or a password.
        controller.status(listenbrainz = ServiceResult(false, "unexpected error", "unexpected"))
            .copy(background = message.action == "retry", replyTo = message.id)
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
        val result = runCatching { controller.logoutAll() }
        refreshLoginState()
        result.getOrThrow()
    }

    private fun JsonObject.text(key: String): String? = this[key]?.jsonPrimitive?.contentOrNull

    companion object {
        const val TAKE_SCRIPT = "(window.twinTake ? window.twinTake() : null)"
        const val LATEST_RELEASE_URL = "https://api.github.com/repos/joaosnet/spotube-twinscrobble/releases/latest"
        const val RELEASE_ASSET_NAME = "spotube-twinscrobble.smplug"
        private val RELEASE_TAG = Regex("""^v(\d+\.\d+\.\d+.*)$""")
    }
}
