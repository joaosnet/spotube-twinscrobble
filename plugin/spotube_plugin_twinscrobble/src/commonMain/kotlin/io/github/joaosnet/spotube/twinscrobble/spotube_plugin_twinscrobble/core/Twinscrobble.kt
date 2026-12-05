package io.github.joaosnet.spotube.twinscrobble.spotube_plugin_twinscrobble.core

import kotlinx.serialization.json.Json
import org.spotube.plugin_interfaces.host_apis.HttpClientAPI
import kotlin.time.Clock
import kotlin.time.ExperimentalTime

/** MD5 digest, supplied by the host's CryptoAPI in the plugin and by the JDK in tests. */
typealias Md5 = suspend (ByteArray) -> ByteArray

/** Shared dependencies for both providers. */
class Twinscrobble(
    val httpClientAPI: HttpClientAPI,
    val md5: Md5,
    val nowMs: () -> Long = ::systemNowMs,
    val log: (String) -> Unit = {},
) {
    companion object {
        const val VERSION = "0.1.1"
        const val REPOSITORY = "https://github.com/joaosnet/spotube-twinscrobble"
        const val USER_AGENT = "SpotubeTwinScrobble/$VERSION ($REPOSITORY)"
        const val CLIENT_NAME = "SpotubeTwinScrobble"

        val json = Json {
            ignoreUnknownKeys = true
            explicitNulls = false
            encodeDefaults = false
        }
    }
}

@OptIn(ExperimentalTime::class)
fun systemNowMs(): Long = Clock.System.now().toEpochMilliseconds()

/** Header lookup that ignores case, as hosts differ in how they report header names. */
fun Map<String, String>.header(name: String): String? =
    entries.firstOrNull { it.key.equals(name, ignoreCase = true) }?.value

internal fun ByteArray.toLowerHex(): String {
    val digits = "0123456789abcdef"
    return buildString(size * 2) {
        for (byte in this@toLowerHex) {
            val value = byte.toInt() and 0xff
            append(digits[value shr 4])
            append(digits[value and 0x0f])
        }
    }
}

/** application/x-www-form-urlencoded encoding (UTF-8, space as '+'). */
internal fun String.formEncode(): String {
    val hex = "0123456789ABCDEF"
    return buildString {
        for (byte in encodeToByteArray()) {
            val value = byte.toInt() and 0xff
            when {
                value in 'a'.code..'z'.code || value in 'A'.code..'Z'.code ||
                    value in '0'.code..'9'.code || value == '-'.code || value == '_'.code ||
                    value == '.'.code || value == '*'.code -> append(value.toChar())
                value == ' '.code -> append('+')
                else -> {
                    append('%')
                    append(hex[value shr 4])
                    append(hex[value and 0x0f])
                }
            }
        }
    }
}

internal fun Map<String, String>.toFormBody(): String =
    entries.joinToString("&") { (key, value) -> "${key.formEncode()}=${value.formEncode()}" }
