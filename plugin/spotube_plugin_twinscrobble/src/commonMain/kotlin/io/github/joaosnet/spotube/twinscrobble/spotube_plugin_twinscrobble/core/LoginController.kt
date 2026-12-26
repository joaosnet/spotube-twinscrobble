package io.github.joaosnet.spotube.twinscrobble.spotube_plugin_twinscrobble.core

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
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
    val listenbrainzSync: SyncState? = null,
    val lastfmSync: SyncState? = null,
    val done: Boolean = false,
    /** Result of sending the waiting plays; it does not answer a sign-in still in progress. */
    val background: Boolean = false,
    /** Id of the page's message this answers; 0 when the plugin sent it on its own. */
    val replyTo: Long = 0,
)

/** Handles login page actions; independent of the WebView so it can be unit tested. */
class LoginController(
    private val storage: PersistedStorageAPI,
    private val listenBrainz: ListenBrainzClient,
    private val lastfm: LastfmClient,
    private val scrobbler: DualScrobbler,
    private val lastfmCredentials: suspend () -> LastfmCredentials?,
    private val hasBuiltInLastfmKey: () -> Boolean,
    private val onLoginStateChanged: suspend () -> Unit,
    /** A stuck request must not leave the page waiting forever; each service gets this long. */
    private val serviceTimeoutMs: Long = 30_000L,
) {
    suspend fun handle(message: LoginMessage): LoginStatus = answer(message).copy(replyTo = message.id)

    private suspend fun answer(message: LoginMessage): LoginStatus = when (message.action) {
        "save" -> save(message)
        "logout" -> {
            when (message.which) {
                "listenbrainz" -> logoutListenBrainz()
                "lastfm" -> logoutLastfm()
                else -> logoutAll()
            }
            status()
        }
        "pause", "resume" -> {
            message.which?.takeIf { it in SERVICES }?.let { scrobbler.setPaused(it, message.action == "pause") }
            status()
        }
        "retry" -> {
            // Shorter than the page's own limit, even when a play is being sent at this moment.
            withTimeoutOrNull(serviceTimeoutMs) { scrobbler.retryQueued(message.which) }
            status().copy(background = true)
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
        listenbrainzSync = scrobbler.syncState(ListenBrainzProvider.ID),
        lastfmSync = scrobbler.syncState(LastfmProvider.ID),
    )

    /** Both services are checked at the same time, so the page never waits longer than one limit. */
    private suspend fun save(message: LoginMessage): LoginStatus = coroutineScope {
        val token = message.lbToken?.trim()?.takeIf(String::isNotEmpty)
        val user = message.lfmUser?.trim()?.takeIf(String::isNotEmpty)
        val lbResult = async { token?.let { saveListenBrainz(it) } }
        val lfmResult = async {
            user?.let { saveLastfm(it, message.lfmPassword.orEmpty(), message.lfmApiKey?.trim(), message.lfmApiSecret?.trim()) }
        }
        val results = lbResult.await() to lfmResult.await()
        if (token == null && user == null) {
            status(listenbrainz = ServiceResult(false, "nothing-to-save", "nothing-to-save"))
        } else {
            onLoginStateChanged()
            status(results.first, results.second)
        }
    }

    // This time limit covers only the check: storing the account has its own ([DualScrobbler.connect]).
    private suspend fun saveListenBrainz(token: String): ServiceResult =
        when (val check = withTimeoutOrNull(serviceTimeoutMs) { listenBrainz.validateToken(token) }) {
            null -> ServiceResult(false, "ListenBrainz did not answer in time", "lb-timeout")
            is TokenCheck.Valid -> stored(check.userName) {
                scrobbler.connect(
                    ListenBrainzProvider.ID,
                    sameAccount = {
                        storage.getString(StorageKeys.LB_TOKEN) == token || sameUser(StorageKeys.LB_USER, check.userName)
                    },
                    removeSecret = { storage.remove(StorageKeys.LB_TOKEN) },
                ) {
                    storage.putString(StorageKeys.LB_USER, check.userName)
                    storage.putString(StorageKeys.LB_TOKEN, token)
                }
            }
            is TokenCheck.Invalid -> ServiceResult(false, "ListenBrainz: ${check.message}", "lb-token-invalid")
            is TokenCheck.Unavailable -> ServiceResult(false, check.message, if (check.busy) "lb-busy" else "lb-unavailable")
        }

    private suspend fun saveLastfm(user: String, password: String, apiKey: String?, apiSecret: String?): ServiceResult {
        if (password.isBlank()) return ServiceResult(false, "Last.fm: password missing", "lfm-password-missing")
        val custom = if (!apiKey.isNullOrBlank() && !apiSecret.isNullOrBlank()) LastfmCredentials(apiKey, apiSecret) else null
        val credentials = custom ?: lastfmCredentials()
            ?: return ServiceResult(false, "lastfm-key-missing", "lastfm-key-missing")
        return when (val result = withTimeoutOrNull(serviceTimeoutMs) { lastfm.getMobileSession(credentials, user, password) }) {
            null -> ServiceResult(false, "Last.fm did not answer in time", "lfm-timeout")
            is SessionResult.Ok -> stored(result.userName) {
                scrobbler.connect(
                    LastfmProvider.ID,
                    sameAccount = { sameUser(StorageKeys.LASTFM_USER, result.userName) },
                    removeSecret = { storage.remove(StorageKeys.LASTFM_SESSION) },
                ) {
                    storage.putString(StorageKeys.LASTFM_USER, result.userName)
                    if (custom != null) {
                        storage.putString(StorageKeys.LASTFM_API_KEY, custom.apiKey)
                        storage.putString(StorageKeys.LASTFM_API_SECRET, custom.apiSecret)
                    }
                    storage.putString(StorageKeys.LASTFM_SESSION, result.sessionKey)
                }
            }
            is SessionResult.Failed -> ServiceResult(false, result.message, "lfm-failed")
        }
    }

    /** One service that could not be stored does not undo the other's sign-in. */
    private suspend fun stored(userName: String, connect: suspend () -> Unit): ServiceResult = try {
        connect()
        ServiceResult(true, userName)
    } catch (error: CancellationException) {
        throw error
    } catch (error: Throwable) {
        ServiceResult(false, "Spotube could not store the sign-in", "not-saved")
    }

    /** User names are case-insensitive in both services. */
    private suspend fun sameUser(key: String, userName: String) =
        storage.getString(key)?.equals(userName, ignoreCase = true) == true

    suspend fun logoutListenBrainz() {
        scrobbler.disconnect(ListenBrainzProvider.ID) { StorageKeys.LISTENBRAINZ_KEYS.forEach { storage.remove(it) } }
        onLoginStateChanged()
    }

    suspend fun logoutLastfm() {
        scrobbler.disconnect(LastfmProvider.ID) { StorageKeys.LASTFM_KEYS.forEach { storage.remove(it) } }
        onLoginStateChanged()
    }

    suspend fun logoutAll() {
        // A failure in one still disconnects the other.
        val first = runCatching { logoutListenBrainz() }
        logoutLastfm()
        first.getOrThrow()
    }

    companion object {
        private val SERVICES = setOf(ListenBrainzProvider.ID, LastfmProvider.ID)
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
