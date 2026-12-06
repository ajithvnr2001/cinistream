package com.example.player

import android.net.Uri
import com.example.model.StreamFormat
import java.io.IOException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.Locale
import javax.net.ssl.SSLException

/**
 * Live runtime metadata for an active download card (mirror node progress + 1× fallback indicator)
 * kept in RAM alongside live throughput speeds (zero Room schema changes).
 */
data class DownloadRuntimeMeta(
    val activeMirrorIndex: Int = 0,
    val totalMirrors: Int = 1,
    val activeHost: String = "",
    val singleStreamFallback: Boolean = false
)

/**
 * Pure, testable helpers for CineStream's direct signed-CDN & Multi-CDN download engine:
 *  - Accurate container extension detection from `Content-Disposition`, `Content-Type`, and final URL
 *  - Fast binary stream short-circuiting for bounded 64 KB HLS probes
 *  - Dynamic free-space validation with OS headroom reserve
 *  - Strict HTTP 206 → 1× single-stream fallback classification
 *  - Plain-English download failure messaging for DownloadsSheet cards
 */
object DownloadDiagnostics {

    const val STORAGE_RESERVE_BYTES: Long = 512L * 1024L * 1024L // 512 MB OS safety headroom
    const val MAX_SANITY_FILE_BYTES: Long = 64L * 1024L * 1024L * 1024L // 64 GB single-file sanity ceiling
    const val HLS_PROBE_RANGE_BYTES: Long = 64L * 1024L // 64 KB bounded probe for extensionless URLs
    const val MAX_PLAYLIST_PROBE_LENGTH_BYTES: Long = 8L * 1024L * 1024L // Playlists are never > 8 MB

    private val KNOWN_VIDEO_AUDIO_EXTENSIONS = setOf(
        "mkv", "mp4", "m4v", "webm", "mov", "avi", "ts", "m2ts",
        "mp3", "ac3", "eac3", "ec3", "flac", "wav", "m4a", "aac", "ogg", "opus"
    )

    private val HTTP_CODE_REGEX = Regex("""\bHTTP\s+(\d{3})\b""", RegexOption.IGNORE_CASE)
    private val RFC5987_FILENAME_REGEX = Regex(
        """filename\*\s*=\s*(?:[A-Za-z0-9_-]*'')([^;\r\n]+)""",
        RegexOption.IGNORE_CASE
    )
    private val QUOTED_FILENAME_REGEX = Regex(
        """filename\s*=\s*"([^"\r\n]+)"""",
        RegexOption.IGNORE_CASE
    )
    private val UNQUOTED_FILENAME_REGEX = Regex(
        """filename\s*=\s*([^;\r\n]+)""",
        RegexOption.IGNORE_CASE
    )

    /**
     * Parses a filename from an HTTP `Content-Disposition` header, supporting both RFC 5987
     * (`filename*=UTF-8''Movie%202025.mkv`) and standard (`filename="Movie.mkv"`) forms.
     */
    fun parseContentDispositionFilename(contentDisposition: String?): String? {
        if (contentDisposition.isNullOrBlank()) return null
        val rfc5987 = RFC5987_FILENAME_REGEX.find(contentDisposition)?.groupValues?.getOrNull(1)?.trim()
        if (!rfc5987.isNullOrBlank()) {
            return decodePercentEncoding(rfc5987).substringAfterLast('/').substringAfterLast('\\').trim()
                .takeIf { it.isNotBlank() }
        }
        val quoted = QUOTED_FILENAME_REGEX.find(contentDisposition)?.groupValues?.getOrNull(1)?.trim()
        if (!quoted.isNullOrBlank()) {
            return quoted.substringAfterLast('/').substringAfterLast('\\').trim().takeIf { it.isNotBlank() }
        }
        val unquoted = UNQUOTED_FILENAME_REGEX.find(contentDisposition)?.groupValues?.getOrNull(1)
            ?.trim()?.trim('"', '\'')
        if (!unquoted.isNullOrBlank()) {
            return unquoted.substringAfterLast('/').substringAfterLast('\\').trim().takeIf { it.isNotBlank() }
        }
        return null
    }

    /**
     * Resolves the best local container file extension for a progressive download by checking:
     * 1. `Content-Disposition` filename extension (highest authority for signed/extensionless links)
     * 2. `Content-Type` MIME mapping
     * 3. Post-redirect `finalUrl` path extension
     * 4. Original `sourceUrl` path extension
     * 5. Explicit [StreamFormat] hint (e.g., MKV, WEBM)
     * 6. Fallback `"mp4"`
     */
    fun resolveContainerExtension(
        format: StreamFormat,
        sourceUrl: String,
        finalUrl: String? = null,
        contentType: String? = null,
        contentDisposition: String? = null
    ): String {
        val dispositionName = parseContentDispositionFilename(contentDisposition)
        extractMediaExtension(dispositionName)?.let { return it }

        mapMimeTypeToExtension(contentType)?.let { return it }

        extractMediaExtension(finalUrl)?.let { return it }
        extractMediaExtension(sourceUrl)?.let { return it }

        return when (format) {
            StreamFormat.MKV -> "mkv"
            StreamFormat.WEBM -> "webm"
            else -> "mp4"
        }
    }

    /**
     * Parses the total byte length from an HTTP `Content-Range` header (e.g., `bytes 0-65535/15432109876`).
     * Returns `0L` if missing, unknown (`*`), or malformed.
     */
    fun parseContentRangeTotalBytes(contentRange: String?): Long {
        if (contentRange.isNullOrBlank()) return 0L
        val totalPart = contentRange.substringAfter('/', "").trim()
        if (totalPart.isBlank() || totalPart == "*") return 0L
        return totalPart.toLongOrNull()?.takeIf { it > 0L } ?: 0L
    }

    /**
     * Parses a numeric `Retry-After` header (in seconds) into bounded milliseconds (`1s..10s`).
     */
    fun parseRetryAfterMs(retryAfterHeader: String?): Long? {
        val seconds = retryAfterHeader?.trim()?.toLongOrNull() ?: return null
        if (seconds <= 0L) return 1_000L
        return (seconds * 1_000L).coerceIn(1_000L, 10_000L)
    }

    /**
     * Returns true when HTTP probe headers prove the target is a binary media file rather than an
     * HLS playlist, allowing extensionless URL inspection to short-circuit without buffering megabytes.
     */
    fun isBinaryNonPlaylistResponse(
        sourceUrl: String,
        finalUrl: String,
        contentType: String?,
        contentDisposition: String?,
        totalLengthBytes: Long
    ): Boolean {
        val ct = contentType.orEmpty().lowercase(Locale.US)
        val urlLooksHls = finalUrl.contains(".m3u8", ignoreCase = true) ||
            sourceUrl.contains(".m3u8", ignoreCase = true)
        val ctLooksHls = ct.contains("mpegurl") || ct.contains("m3u")
        if (urlLooksHls || ctLooksHls) return false

        val isBinaryMime = ct.startsWith("video/") ||
            ct.startsWith("audio/") ||
            ct.startsWith("image/") ||
            ct.startsWith("application/octet-stream") ||
            ct.contains("matroska")
        if (isBinaryMime) return true

        val dispFilename = parseContentDispositionFilename(contentDisposition)
        if (extractMediaExtension(dispFilename) != null) return true

        if (totalLengthBytes > MAX_PLAYLIST_PROBE_LENGTH_BYTES) return true

        return false
    }

    /**
     * Returns true when a server response during 4× parallel chunking should automatically trigger
     * a clean fallback to 1× resumable sequential download instead of failing or corrupting the file.
     *
     * - `200`: Server ignored `Range` and returned the full file from byte 0 (writing it at chunk 1..3 would corrupt!).
     * - `416`: Server rejected range bounds.
     * - `429` / `403` / `503`: Debrid / CDN edge rate-limited or rejected concurrent range sockets.
     */
    fun shouldFallbackToSingleStream(httpCode: Int): Boolean {
        return httpCode == 200 ||
            httpCode == 416 ||
            httpCode == 429 ||
            httpCode == 403 ||
            httpCode == 503
    }

    /**
     * Validates that [requiredBytes] fits within available device storage plus [reserveBytes] headroom
     * and within the [maxSanityBytes] ceiling. Returns `null` when valid, or a clear user-facing error.
     */
    fun validateFreeStorage(
        requiredBytes: Long,
        availableBytes: Long,
        reserveBytes: Long = STORAGE_RESERVE_BYTES,
        maxSanityBytes: Long = MAX_SANITY_FILE_BYTES
    ): String? {
        if (requiredBytes <= 0L) return null
        if (requiredBytes > maxSanityBytes) {
            return "File exceeds ${formatGigabytes(maxSanityBytes)} safety limit"
        }
        if (availableBytes >= 0L && requiredBytes + reserveBytes > availableBytes) {
            return "Not enough free storage (need ${formatGigabytes(requiredBytes)}, ${formatGigabytes(availableBytes)} free)"
        }
        return null
    }

    /**
     * Produces a concise, plain-English error message for a failed download card, optionally
     * prefixing multi-CDN exhaustion context when multiple mirrors were tried.
     */
    fun classifyDownloadError(
        error: Throwable,
        attemptedMirrors: Int = 1,
        explicitHttpCode: Int? = null
    ): String {
        val rawMessage = error.message.orEmpty().trim()
        if (rawMessage.startsWith("Not enough free storage", ignoreCase = true) ||
            rawMessage.startsWith("File exceeds", ignoreCase = true)
        ) {
            return rawMessage
        }

        val httpCode = explicitHttpCode ?: extractHttpCode(rawMessage)
        val baseReason = when {
            httpCode == 401 || httpCode == 403 -> "Link token expired or blocked (HTTP $httpCode)"
            httpCode == 429 -> "CDN rate-limited (HTTP 429) · pause playback or retry"
            httpCode == 404 || httpCode == 410 -> "File removed or expired on CDN (HTTP $httpCode)"
            httpCode == 416 -> "Server rejected byte range (HTTP 416)"
            httpCode != null && httpCode in 500..599 -> "CDN server error (HTTP $httpCode)"
            httpCode != null -> "CDN returned HTTP $httpCode"
            rawMessage.contains("No space left", ignoreCase = true) ||
                rawMessage.contains("ENOSPC", ignoreCase = true) -> "Not enough free storage on device"
            isTimeoutOrConnectionFailure(error, rawMessage) -> "CDN connection timed out or unreachable"
            rawMessage.contains("HLS", ignoreCase = true) ||
                rawMessage.contains("playlist", ignoreCase = true) -> rawMessage.take(110)
            rawMessage.isNotBlank() -> rawMessage.take(110)
            else -> "Download failed"
        }

        return if (attemptedMirrors > 1 && !baseReason.startsWith("All ", ignoreCase = true)) {
            "All $attemptedMirrors CDN mirrors failed · $baseReason"
        } else {
            baseReason
        }
    }

    fun extractHostLabel(url: String): String {
        return runCatching { Uri.parse(url).host.orEmpty() }
            .getOrDefault("")
            .ifBlank { url.substringAfter("://").substringBefore('/').substringBefore('?') }
    }

    private fun extractHttpCode(message: String): Int? {
        return HTTP_CODE_REGEX.find(message)?.groupValues?.getOrNull(1)?.toIntOrNull()
    }

    private fun isTimeoutOrConnectionFailure(error: Throwable, message: String): Boolean {
        var cur: Throwable? = error
        while (cur != null) {
            if (cur is SocketTimeoutException || cur is UnknownHostException || cur is SSLException) {
                return true
            }
            cur = cur.cause
        }
        val lower = message.lowercase(Locale.US)
        return lower.contains("timeout") ||
            lower.contains("timed out") ||
            lower.contains("unable to resolve host") ||
            lower.contains("failed to connect") ||
            lower.contains("connection reset")
    }

    private fun extractMediaExtension(pathOrUrl: String?): String? {
        if (pathOrUrl.isNullOrBlank()) return null
        val cleaned = pathOrUrl.substringBefore('?').substringBefore('#').trim()
        val lastSegment = cleaned.substringAfterLast('/').substringAfterLast('\\')
        if (!lastSegment.contains('.')) return null
        val ext = lastSegment.substringAfterLast('.').lowercase(Locale.US)
        return when {
            ext == "m2ts" -> "ts"
            ext == "ec3" -> "eac3"
            ext in KNOWN_VIDEO_AUDIO_EXTENSIONS -> ext
            else -> null
        }
    }

    private fun mapMimeTypeToExtension(contentType: String?): String? {
        if (contentType.isNullOrBlank()) return null
        val mime = contentType.substringBefore(';').trim().lowercase(Locale.US)
        return when (mime) {
            "video/x-matroska", "audio/x-matroska", "application/x-matroska" -> "mkv"
            "video/webm", "audio/webm" -> "webm"
            "video/mp2t" -> "ts"
            "video/quicktime" -> "mov"
            "video/x-msvideo", "video/avi" -> "avi"
            "video/mp4", "video/x-m4v" -> "mp4"
            "audio/mpeg", "audio/mp3" -> "mp3"
            "audio/ac3" -> "ac3"
            "audio/eac3" -> "eac3"
            "audio/flac", "audio/x-flac" -> "flac"
            "audio/wav", "audio/x-wav", "audio/wave" -> "wav"
            "audio/mp4", "audio/x-m4a", "audio/aac" -> "m4a"
            "audio/ogg", "audio/opus" -> "ogg"
            else -> null
        }
    }

    private fun decodePercentEncoding(value: String): String {
        val sb = StringBuilder(value.length)
        var i = 0
        while (i < value.length) {
            if (value[i] == '%' && i + 2 < value.length) {
                val hex = value.substring(i + 1, i + 3)
                val code = hex.toIntOrNull(16)
                if (code != null) {
                    sb.append(code.toChar())
                    i += 3
                    continue
                }
            }
            sb.append(value[i])
            i++
        }
        return sb.toString()
    }

    private fun formatGigabytes(bytes: Long): String {
        val gb = bytes / (1024.0 * 1024.0 * 1024.0)
        return if (gb >= 1.0) {
            String.format(Locale.US, "%.1f GB", gb)
        } else {
            val mb = (bytes / (1024.0 * 1024.0)).coerceAtLeast(1.0)
            String.format(Locale.US, "%.0f MB", mb)
        }
    }
}
