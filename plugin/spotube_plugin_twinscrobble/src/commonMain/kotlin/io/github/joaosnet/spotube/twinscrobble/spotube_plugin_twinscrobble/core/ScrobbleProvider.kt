package io.github.joaosnet.spotube.twinscrobble.spotube_plugin_twinscrobble.core

import io.github.joaosnet.spotube.twinscrobble.spotube_plugin_twinscrobble.core.model.PendingScrobble

/**
 * Fixed text on purpose: an exception from the host can quote the request, and with it a token or
 * password, so its own message is never logged, stored or shown.
 */
const val NETWORK_ERROR = "network error"

/** What happened to one request, from the scrobbler's point of view. */
sealed interface SendOutcome {
    data object Ok : SendOutcome

    /** The service asked us to slow down; nothing is sent to it until [retryAfterMs] has passed. */
    data class RateLimited(val retryAfterMs: Long) : SendOutcome

    /** Network error, timeout or server error: keep the plays and try again later. */
    data class Retryable(val reason: String) : SendOutcome

    /** The token or session is no longer accepted: keep the plays until the user signs in again. */
    data class AuthFailed(val reason: String) : SendOutcome

    /** The service refused this data for good (e.g. invalid payload): drop it. */
    data class Rejected(val reason: String) : SendOutcome
}

/**
 * One account of a service, with the credentials it had when this was created. A request made
 * through it can never go out with the token of an account connected later.
 */
interface ProviderSession {
    suspend fun nowPlaying(play: PendingScrobble): SendOutcome

    suspend fun scrobble(plays: List<PendingScrobble>): SendOutcome
}

/** One scrobbling service (ListenBrainz or Last.fm). */
interface ScrobbleProvider {
    /** Stable id used for storage keys and logs. */
    val id: String

    /** Largest number of plays accepted in one [ProviderSession.scrobble] call. */
    val maxBatch: Int

    /** Plays older than this are no longer accepted by the service (null = no limit). */
    val maxAgeSeconds: Long?

    /** The connected account, or null when there is none. */
    suspend fun session(): ProviderSession?
}

suspend fun ScrobbleProvider.isConfigured() = session() != null
