package io.github.joaosnet.spotube.twinscrobble.spotube_plugin_twinscrobble

import app.cash.zipline.Zipline
import io.github.joaosnet.spotube.twinscrobble.spotube_plugin_twinscrobble.core.DualScrobbler
import io.github.joaosnet.spotube.twinscrobble.spotube_plugin_twinscrobble.core.LastfmBuild
import io.github.joaosnet.spotube.twinscrobble.spotube_plugin_twinscrobble.core.LastfmClient
import io.github.joaosnet.spotube.twinscrobble.spotube_plugin_twinscrobble.core.LastfmProvider
import io.github.joaosnet.spotube.twinscrobble.spotube_plugin_twinscrobble.core.ListenBrainzClient
import io.github.joaosnet.spotube.twinscrobble.spotube_plugin_twinscrobble.core.ListenBrainzProvider
import io.github.joaosnet.spotube.twinscrobble.spotube_plugin_twinscrobble.core.LoginController
import io.github.joaosnet.spotube.twinscrobble.spotube_plugin_twinscrobble.core.RealCoreAPI
import io.github.joaosnet.spotube.twinscrobble.spotube_plugin_twinscrobble.core.Twinscrobble
import io.github.joaosnet.spotube.twinscrobble.spotube_plugin_twinscrobble.plugin_apis.scrobble.RealScrobbleAPI
import org.spotube.plugin_interfaces.core.runPluginInitialized
import org.spotube.plugin_interfaces.extras.logger.Logger
import org.spotube.plugin_interfaces.host_apis.CryptoAPI
import org.spotube.plugin_interfaces.host_apis.CryptoAPI_SERVICE_NAME
import org.spotube.plugin_interfaces.host_apis.HashAlgorithms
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

private val zipline by lazy { Zipline.get() }

@OptIn(ExperimentalJsExport::class)
@JsExport
fun main() {
    runPluginInitialized {
        val httpClient = zipline.take<HttpClientAPI>(HttpClientAPI_SERVICE_NAME)
        val crypto = zipline.take<CryptoAPI>(CryptoAPI_SERVICE_NAME)
        val webview = zipline.take<WebViewAPI>(WebViewAPI_SERVICE_NAME)
        val storage = zipline.take<PersistedStorageAPI>(PersistedStorageAPI_SERVICE_NAME)
        val logger = Logger("TwinScrobble")

        val service = Twinscrobble(
            httpClientAPI = httpClient,
            md5 = { bytes -> crypto.hash(HashAlgorithms.MD5, bytes) },
            log = { message -> logger.i { message } },
        )
        val listenBrainz = ListenBrainzClient(service)
        val lastfm = LastfmClient(service)
        val lastfmProvider = LastfmProvider(lastfm, storage)
        val scrobbler = DualScrobbler(
            providers = listOf(ListenBrainzProvider(listenBrainz, storage), lastfmProvider),
            storage = storage,
            nowMs = service.nowMs,
            log = service.log,
        )

        lateinit var core: RealCoreAPI
        val controller = LoginController(
            storage = storage,
            listenBrainz = listenBrainz,
            lastfm = lastfm,
            scrobbler = scrobbler,
            lastfmCredentials = { lastfmProvider.credentials() },
            hasBuiltInLastfmKey = { LastfmBuild.hasBuiltIn() },
            onLoginStateChanged = { core.refreshLoginState() },
        )
        core = RealCoreAPI(webview, storage, service, controller, onStart = { scrobbler.retryQueued() })

        zipline.bind<CoreAPI>(CoreAPI_SERVICE_NAME, core)
        zipline.bind<ScrobbleAPI>(ScrobbleAPI_SERVICE_NAME, RealScrobbleAPI(scrobbler, service.log))
    }
}
