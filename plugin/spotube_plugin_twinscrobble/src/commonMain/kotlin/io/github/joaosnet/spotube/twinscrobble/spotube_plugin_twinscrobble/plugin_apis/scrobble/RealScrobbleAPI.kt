package io.github.joaosnet.spotube.twinscrobble.spotube_plugin_twinscrobble.plugin_apis.scrobble

import io.github.joaosnet.spotube.twinscrobble.spotube_plugin_twinscrobble.core.DualScrobbler
import io.github.joaosnet.spotube.twinscrobble.spotube_plugin_twinscrobble.core.model.PendingScrobble
import kotlinx.coroutines.CancellationException
import org.spotube.plugin_interfaces.plugin_apis.scrobble.ScrobbleAPI
import org.spotube.plugin_interfaces.plugin_apis.scrobble.ScrobbleTrack

/**
 * Spotube calls [scrobble] once per qualifying play (half the track or four minutes). The call
 * always returns normally: delivery problems are handled per provider by [DualScrobbler].
 */
class RealScrobbleAPI(
    private val scrobbler: DualScrobbler,
    private val log: (String) -> Unit = {},
) : ScrobbleAPI {
    override suspend fun scrobble(track: ScrobbleTrack) {
        val play = track.toPendingScrobble() ?: run {
            log("Skipped a play without title or artist")
            return
        }
        try {
            val reports = scrobbler.submit(play)
            log("Play handled: " + reports.entries.joinToString { "${it.key}=${it.value}" })
        } catch (error: CancellationException) {
            throw error
        } catch (error: Throwable) {
            log("Scrobble failed: ${error.message ?: error::class.simpleName}")
        }
    }
}

fun ScrobbleTrack.toPendingScrobble(): PendingScrobble? {
    val title = trackName.trim()
    val artist = artistName.trim()
    if (title.isEmpty() || artist.isEmpty()) return null
    return PendingScrobble(
        timestamp = normalizeEpochSeconds(timestamp),
        artist = artist,
        track = title,
        album = albumName?.trim()?.takeIf(String::isNotEmpty),
        durationMs = durationMs?.takeIf { it > 0 },
        provider = streamingProvider.takeIf(String::isNotBlank),
    )
}

/** Spotube sends seconds; accept milliseconds too in case a host build sends them. */
fun normalizeEpochSeconds(value: Long): Long = if (value > 100_000_000_000L) value / 1000 else value
