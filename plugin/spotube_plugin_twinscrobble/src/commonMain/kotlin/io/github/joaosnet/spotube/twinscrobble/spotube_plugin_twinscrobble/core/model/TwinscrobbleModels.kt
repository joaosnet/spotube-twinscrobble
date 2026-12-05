package io.github.joaosnet.spotube.twinscrobble.spotube_plugin_twinscrobble.core.model

import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** ListenBrainz `listen_type` values accepted by `POST /1/submit-listens`. */
@Serializable
enum class LbListenType {
    @SerialName("single") SINGLE,
    @SerialName("playing_now") PLAYING_NOW,
    @SerialName("import") IMPORT,
}

@OptIn(ExperimentalSerializationApi::class)
@Serializable
data class LbSubmitListens(
    @SerialName("listen_type") @EncodeDefault val listenType: LbListenType,
    val payload: List<LbListen>,
)

@Serializable
data class LbListen(
    /** Unix seconds. Must be omitted for `playing_now`. */
    @SerialName("listened_at") val listenedAt: Long? = null,
    @SerialName("track_metadata") val trackMetadata: LbTrackMetadata,
)

@Serializable
data class LbTrackMetadata(
    @SerialName("artist_name") val artistName: String,
    @SerialName("track_name") val trackName: String,
    @SerialName("release_name") val releaseName: String? = null,
    @SerialName("additional_info") val additionalInfo: LbAdditionalInfo? = null,
)

@Serializable
data class LbAdditionalInfo(
    @SerialName("submission_client") val submissionClient: String? = null,
    @SerialName("submission_client_version") val submissionClientVersion: String? = null,
    @SerialName("media_player") val mediaPlayer: String? = null,
    @SerialName("music_service_name") val musicServiceName: String? = null,
    @SerialName("duration_ms") val durationMs: Long? = null,
)

@Serializable
data class LbValidateTokenResponse(
    val code: Int? = null,
    val message: String? = null,
    val valid: Boolean = false,
    @SerialName("user_name") val userName: String? = null,
)

/** A play stored for a later retry, independent of either provider's wire format. */
@Serializable
data class PendingScrobble(
    val timestamp: Long,
    val artist: String,
    val track: String,
    val album: String? = null,
    val durationMs: Long? = null,
    val provider: String? = null,
) {
    /**
     * Spotube calls the plugin only when a play qualifies (half the track or 4 minutes), so "now playing"
     * is sent late. The services keep it for the duration we report; reporting the time left makes it
     * disappear when the track really ends instead of lingering over the next one.
     */
    fun nowPlayingRemainingMs(): Long? {
        val total = durationMs?.takeIf { it > 0 } ?: return null
        val elapsed = minOf(total / 2, 240_000L)
        return (total - elapsed).coerceAtLeast(30_000L)
    }
}
