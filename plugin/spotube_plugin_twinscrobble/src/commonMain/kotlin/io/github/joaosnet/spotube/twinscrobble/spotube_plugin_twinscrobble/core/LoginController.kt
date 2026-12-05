package io.github.joaosnet.spotube.twinscrobble.spotube_plugin_twinscrobble.core

import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
import org.spotube.plugin_interfaces.host_apis.PersistedStorageAPI

/** A message from the plugin's own login page. Secrets are only kept in memory while handled. */
@Serializable
data class LoginMessage(
    val id: Long = 0,
    val action: String,
    @SerialName("lbToken") val lbToken: String? = null,
    @SerialName("lfmUser") val lfmUser: String? = null,
    @SerialName("lfmPassword") val lfmPassword: String? = null,
    @SerialName("lfmApiKey") val lfmApiKey: String? = null,
    @SerialName("lfmApiSecret") val lfmApiSecret: String? = null,
    val which: String? = null,
) {
    override fun toString() = "LoginMessage(id=$id, action=$action, which=$which)"
}

/**
 * Result of one service on the login page. [code] is a stable id the page translates
 * (EN/PT/ES); [message] is the user name on success or a technical detail on failure.
 */
@Serializable
data class ServiceResult(val ok: Boolean, val message: String, val code: String = if (ok) "ok" else "")

/** Sent back to the page. Contains user names and flags only, never tokens or passwords. */
@Serializable
data class LoginStatus(
    val listenbrainzUser: String? = null,
    val lastfmUser: String? = null,
    val lastfmBuiltInKey: Boolean = false,
    val lastfmCustomKey: Boolean = false,
    val listenbrainzAuthError: String? = null,
    val lastfmAuthError: String? = null,
    val listenbrainz: ServiceResult? = null,
    val lastfm: ServiceResult? = null,
    val done: Boolean = false,
)

/** Handles login page actions; independent of the WebView so it can be unit tested. */
class LoginController(
    private val storage: PersistedStorageAPI,
    private val listenBrainz: ListenBrainzClient,
    private val lastfm: LastfmClient,
    private val lastfmCredentials: suspend () -> LastfmCredentials?,
    private val hasBuiltInLastfmKey: () -> Boolean,
    private val onLoginStateChanged: suspend () -> Unit,
    /** A stuck request must not leave the page waiting forever; each service gets this long. */
    private val serviceTimeoutMs: Long = 30_000L,
) {
    suspend fun handle(message: LoginMessage): LoginStatus = when (message.action) {
        "save" -> save(message)
        "logout" -> {
            when (message.which) {
                "listenbrainz" -> logoutListenBrainz()
                "lastfm" -> logoutLastfm()
                else -> logoutAll()
            }
            status()
        }
        "done" -> status().copy(done = true)
        else -> status()
    }

    suspend fun status(
        listenbrainz: ServiceResult? = null,
        lastfm: ServiceResult? = null,
    ) = LoginStatus(
        listenbrainzUser = storage.getString(StorageKeys.LB_USER)
            ?.takeIf { !storage.getString(StorageKeys.LB_TOKEN).isNullOrBlank() },
        lastfmUser = storage.getString(StorageKeys.LASTFM_USER)
            ?.takeIf { !storage.getString(StorageKeys.LASTFM_SESSION).isNullOrBlank() },
        lastfmBuiltInKey = hasBuiltInLastfmKey(),
        lastfmCustomKey = !storage.getString(StorageKeys.LASTFM_API_KEY).isNullOrBlank(),
        listenbrainzAuthError = storage.getString(StorageKeys.authError(ListenBrainzProvider.ID)),
        lastfmAuthError = storage.getString(StorageKeys.authError(LastfmProvider.ID)),
        listenbrainz = listenbrainz,
        lastfm = lastfm,
    )

    private suspend fun save(message: LoginMessage): LoginStatus {
        val lbResult = message.lbToken?.trim()?.takeIf(String::isNotEmpty)?.let { token ->
            withTimeoutOrNull(serviceTimeoutMs) { saveListenBrainz(token) }
                ?: ServiceResult(false, "ListenBrainz did not answer in time", "lb-timeout")
        }
        val lfmResult = message.lfmUser?.trim()?.takeIf(String::isNotEmpty)?.let { user ->
            withTimeoutOrNull(serviceTimeoutMs) {
                saveLastfm(user, message.lfmPassword.orEmpty(), message.lfmApiKey?.trim(), message.lfmApiSecret?.trim())
            } ?: ServiceResult(false, "Last.fm did not answer in time", "lfm-timeout")
        }
        if (lbResult == null && lfmResult == null) {
            return status(
                listenbrainz = ServiceResult(false, "nothing-to-save", "nothing-to-save"),
            )
        }
        onLoginStateChanged()
        return status(lbResult, lfmResult)
    }

    private suspend fun saveListenBrainz(token: String): ServiceResult =
        when (val check = listenBrainz.validateToken(token)) {
            is TokenCheck.Valid -> {
                storage.putString(StorageKeys.LB_TOKEN, token)
                storage.putString(StorageKeys.LB_USER, check.userName)
                storage.remove(StorageKeys.authError(ListenBrainzProvider.ID))
                ServiceResult(true, check.userName)
            }
            is TokenCheck.Invalid -> ServiceResult(false, "ListenBrainz: ${check.message}", "lb-token-invalid")
            is TokenCheck.Unavailable -> ServiceResult(false, check.message, if (check.busy) "lb-busy" else "lb-unavailable")
        }

    private suspend fun saveLastfm(user: String, password: String, apiKey: String?, apiSecret: String?): ServiceResult {
        if (password.isBlank()) return ServiceResult(false, "Last.fm: password missing", "lfm-password-missing")
        val custom = if (!apiKey.isNullOrBlank() && !apiSecret.isNullOrBlank()) LastfmCredentials(apiKey, apiSecret) else null
        val credentials = custom ?: lastfmCredentials()
            ?: return ServiceResult(false, "lastfm-key-missing", "lastfm-key-missing")
        return when (val result = lastfm.getMobileSession(credentials, user, password)) {
            is SessionResult.Ok -> {
                if (custom != null) {
                    storage.putString(StorageKeys.LASTFM_API_KEY, custom.apiKey)
                    storage.putString(StorageKeys.LASTFM_API_SECRET, custom.apiSecret)
                }
                storage.putString(StorageKeys.LASTFM_SESSION, result.sessionKey)
                storage.putString(StorageKeys.LASTFM_USER, result.userName)
                storage.remove(StorageKeys.authError(LastfmProvider.ID))
                ServiceResult(true, result.userName)
            }
            is SessionResult.Failed -> ServiceResult(false, result.message, "lfm-failed")
        }
    }

    suspend fun logoutListenBrainz() {
        StorageKeys.LISTENBRAINZ_KEYS.forEach { storage.remove(it) }
        clearProviderState(ListenBrainzProvider.ID)
        onLoginStateChanged()
    }

    suspend fun logoutLastfm() {
        StorageKeys.LASTFM_KEYS.forEach { storage.remove(it) }
        clearProviderState(LastfmProvider.ID)
        onLoginStateChanged()
    }

    suspend fun logoutAll() {
        logoutListenBrainz()
        logoutLastfm()
    }

    private suspend fun clearProviderState(id: String) {
        storage.remove(StorageKeys.queue(id))
        storage.remove(StorageKeys.blockedUntil(id))
        storage.remove(StorageKeys.authError(id))
    }

    companion object {
        private val messagesSerializer = ListSerializer(LoginMessage.serializer())

        /**
         * Decodes what the page returns: a JSON array of messages, possibly wrapped in one or two
         * layers of JSON string quoting depending on the host WebView, or a single message.
         */
        fun decodeMessages(raw: String?): List<LoginMessage>? {
            var text = raw?.trim() ?: return null
            if (text.isEmpty() || text == "null" || text == "undefined") return null
            repeat(2) {
                if (text.startsWith("\"")) {
                    text = runCatching { Twinscrobble.json.decodeFromString(String.serializer(), text) }.getOrNull()?.trim() ?: return null
                }
            }
            if (text.isEmpty() || text == "null") return null
            return runCatching { Twinscrobble.json.decodeFromString(messagesSerializer, text) }.getOrNull()
                ?: runCatching { listOf(Twinscrobble.json.decodeFromString(LoginMessage.serializer(), text)) }.getOrNull()
        }

        fun encodeStatus(status: LoginStatus): String =
            Twinscrobble.json.encodeToString(LoginStatus.serializer(), status)
    }
}
