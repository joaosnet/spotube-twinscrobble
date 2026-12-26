package io.github.joaosnet.spotube.twinscrobble.spotube_plugin_twinscrobble.core

/** Keys in Spotube's per-plugin storage. Values are never written to logs. */
object StorageKeys {
    const val LB_TOKEN = "listenbrainz.token"
    const val LB_USER = "listenbrainz.user"

    const val LASTFM_SESSION = "lastfm.session_key"
    const val LASTFM_USER = "lastfm.user"
    /** Only set when the user supplied their own Last.fm API account instead of the built-in one. */
    const val LASTFM_API_KEY = "lastfm.api_key"
    const val LASTFM_API_SECRET = "lastfm.api_secret"

    fun queue(providerId: String) = "queue.$providerId"
    fun blockedUntil(providerId: String) = "blocked_until.$providerId"
    fun authError(providerId: String) = "auth_error.$providerId"

    /** Last delivery problem ([LastError] as JSON); removed by the next successful request. */
    fun lastError(providerId: String) = "last_error.$providerId"

    /** "true" while the user has paused this service. */
    fun paused(providerId: String) = "paused.$providerId"

    val LISTENBRAINZ_KEYS = listOf(LB_TOKEN, LB_USER)
    val LASTFM_KEYS = listOf(LASTFM_SESSION, LASTFM_USER, LASTFM_API_KEY, LASTFM_API_SECRET)
}
