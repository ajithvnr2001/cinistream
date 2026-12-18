package com.example.player

import com.example.model.EpisodeSortOrder
import com.example.model.ParsedYouTubeUrl
import com.example.model.SeriesEpisode
import com.example.model.YouTubeContentType
import java.net.URI
import java.net.URLDecoder
import java.time.Instant
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.util.Locale

/**
 * Pure, JVM-safe parser, validator, and normalizer for YouTube and YouTube Music URLs,
 * ISO-8601 timestamps/durations, non-destructive episode sorting, and playback queue navigation.
 */
object YouTubeUrlParser {

    // Standard YouTube 11-character base64url video ID.
    private val VIDEO_ID_REGEX = Regex("^[A-Za-z0-9_-]{11}$")

    // Standard YouTube / YouTube Music playlist IDs (PL..., OLAK5uy_..., RD..., UU..., LL..., FL..., WL).
    private val PLAYLIST_ID_REGEX = Regex("^(WL|LL|[A-Za-z0-9_-]{10,64})$")

    private val ISO_DURATION_REGEX = Regex("^PT(?:(\\d+)H)?(?:(\\d+)M)?(?:(\\d+)S)?$", RegexOption.IGNORE_CASE)

    private val YOUTUBE_HOSTS = setOf(
        "youtube.com",
        "www.youtube.com",
        "m.youtube.com",
        "youtube-nocookie.com",
        "www.youtube-nocookie.com"
    )

    private val YOUTUBE_MUSIC_HOSTS = setOf(
        "music.youtube.com"
    )

    private val SHORT_HOSTS = setOf(
        "youtu.be",
        "www.youtu.be"
    )

    fun isValidVideoId(videoId: String?): Boolean =
        !videoId.isNullOrBlank() && VIDEO_ID_REGEX.matches(videoId.trim())

    fun isValidPlaylistId(playlistId: String?): Boolean =
        !playlistId.isNullOrBlank() && PLAYLIST_ID_REGEX.matches(playlistId.trim())

    fun isYouTubeUrl(rawUrl: String?): Boolean = parse(rawUrl) != null

    /**
     * Parses and validates any supported YouTube or YouTube Music URL.
     * Returns null for non-YouTube URLs, unsupported schemes, or malformed/invalid IDs.
     */
    fun parse(rawUrl: String?): ParsedYouTubeUrl? {
        val trimmed = rawUrl?.trim().orEmpty()
        if (trimmed.isBlank()) return null

        val uri = runCatching { URI(trimmed) }.getOrNull() ?: return null
        val scheme = uri.scheme?.lowercase(Locale.ROOT) ?: return null
        if (scheme != "http" && scheme != "https") return null

        val host = uri.host?.lowercase(Locale.ROOT) ?: return null
        val isMusicHost = host in YOUTUBE_MUSIC_HOSTS
        val isMainHost = host in YOUTUBE_HOSTS
        val isShortHost = host in SHORT_HOSTS
        if (!isMusicHost && !isMainHost && !isShortHost) return null

        val pathSegments = (uri.rawPath ?: "")
            .split('/')
            .map { decodeQueryPart(it).trim() }
            .filter { it.isNotEmpty() }
        val queryParams = parseQueryParams(uri.rawQuery)

        var videoId: String? = null
        var playlistId: String? = null

        val rawListParam = queryParams["list"]?.trim()
        if (!rawListParam.isNullOrBlank()) {
            if (!isValidPlaylistId(rawListParam)) return null
            playlistId = rawListParam
        }

        when {
            isShortHost -> {
                // https://youtu.be/VIDEO_ID or https://youtu.be/VIDEO_ID?list=PLAYLIST_ID
                val candidateVideo = pathSegments.firstOrNull()
                if (!isValidVideoId(candidateVideo)) return null
                videoId = candidateVideo
            }
            else -> {
                val firstSeg = pathSegments.firstOrNull()?.lowercase(Locale.ROOT)
                when (firstSeg) {
                    "watch" -> {
                        val candidateVideo = queryParams["v"]?.trim()
                        if (!candidateVideo.isNullOrBlank()) {
                            if (!isValidVideoId(candidateVideo)) return null
                            videoId = candidateVideo
                        }
                    }
                    "playlist" -> {
                        if (playlistId == null) return null
                    }
                    "embed", "shorts", "live", "v" -> {
                        val candidateVideo = pathSegments.getOrNull(1)
                        if (!isValidVideoId(candidateVideo)) return null
                        videoId = candidateVideo
                    }
                    else -> {
                        // Accept bare watch query on root only if valid v= or list= exists
                        val candidateVideo = queryParams["v"]?.trim()
                        if (!candidateVideo.isNullOrBlank()) {
                            if (!isValidVideoId(candidateVideo)) return null
                            videoId = candidateVideo
                        } else if (playlistId == null) {
                            return null
                        }
                    }
                }
            }
        }

        if (videoId == null && playlistId == null) return null

        val contentType = when {
            isMusicHost && videoId != null && playlistId != null -> YouTubeContentType.MUSIC_TRACK_IN_PLAYLIST
            isMusicHost && playlistId != null -> YouTubeContentType.MUSIC_PLAYLIST
            isMusicHost -> YouTubeContentType.MUSIC_TRACK
            videoId != null && playlistId != null -> YouTubeContentType.VIDEO_IN_PLAYLIST
            playlistId != null -> YouTubeContentType.PLAYLIST
            else -> YouTubeContentType.VIDEO
        }

        val normalizedUrl = buildNormalizedUrl(
            videoId = videoId,
            playlistId = playlistId,
            isYouTubeMusic = isMusicHost
        )

        return ParsedYouTubeUrl(
            rawUrl = trimmed,
            normalizedUrl = normalizedUrl,
            contentType = contentType,
            videoId = videoId,
            playlistId = playlistId,
            isYouTubeMusic = isMusicHost
        )
    }

    fun buildNormalizedUrl(
        videoId: String? = null,
        playlistId: String? = null,
        isYouTubeMusic: Boolean = false
    ): String {
        val baseHost = if (isYouTubeMusic) "https://music.youtube.com" else "https://www.youtube.com"
        return when {
            !videoId.isNullOrBlank() && !playlistId.isNullOrBlank() ->
                "$baseHost/watch?v=$videoId&list=$playlistId"
            !playlistId.isNullOrBlank() ->
                "$baseHost/playlist?list=$playlistId"
            !videoId.isNullOrBlank() ->
                "$baseHost/watch?v=$videoId"
            else -> baseHost
        }
    }

    fun buildCanonicalWatchUrl(videoId: String, isYouTubeMusic: Boolean = false): String =
        buildNormalizedUrl(videoId = videoId.trim(), playlistId = null, isYouTubeMusic = isYouTubeMusic)

    fun buildCanonicalPlaylistUrl(playlistId: String, isYouTubeMusic: Boolean = false): String =
        buildNormalizedUrl(videoId = null, playlistId = playlistId.trim(), isYouTubeMusic = isYouTubeMusic)

    fun buildThumbnailUrl(videoId: String): String =
        "https://i.ytimg.com/vi/${videoId.trim()}/hqdefault.jpg"

    /**
     * Parses ISO-8601 publication timestamps (e.g. "2024-03-15T10:30:00Z", "2024-03-15T10:30:00+00:00",
     * or "2024-03-15") into UTC epoch milliseconds for accurate chronological sorting.
     */
    fun parseIso8601ToEpochMs(raw: String?): Long? {
        val text = raw?.trim().orEmpty()
        if (text.isBlank()) return null
        return runCatching { Instant.parse(text).toEpochMilli() }.getOrNull()
            ?: runCatching { OffsetDateTime.parse(text).toInstant().toEpochMilli() }.getOrNull()
            ?: runCatching { LocalDate.parse(text).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli() }.getOrNull()
    }

    /**
     * Converts ISO-8601 duration strings returned by YouTube Data API v3 (e.g. "PT1H02M05S", "PT4M12S")
     * into readable media labels ("1:02:05", "4:12", "0:45").
     */
    fun formatIso8601Duration(raw: String?): String? {
        val text = raw?.trim().orEmpty()
        if (text.isBlank()) return null
        val match = ISO_DURATION_REGEX.matchEntire(text) ?: return null
        val hours = match.groupValues[1].toIntOrNull() ?: 0
        val minutes = match.groupValues[2].toIntOrNull() ?: 0
        val seconds = match.groupValues[3].toIntOrNull() ?: 0
        if (hours == 0 && minutes == 0 && seconds == 0) return null
        return if (hours > 0) {
            String.format(Locale.US, "%d:%02d:%02d", hours, minutes, seconds)
        } else {
            String.format(Locale.US, "%d:%02d", minutes, seconds)
        }
    }

    /**
     * Formats an ISO-8601 publication date into a compact display label (e.g. "2024-03-15").
     */
    fun formatPublishedDateShort(raw: String?): String? {
        val text = raw?.trim().orEmpty()
        if (text.length >= 10 && text[4] == '-' && text[7] == '-') {
            return text.substring(0, 10)
        }
        return null
    }

    private fun parseQueryParams(rawQuery: String?): Map<String, String> {
        if (rawQuery.isNullOrBlank()) return emptyMap()
        val map = LinkedHashMap<String, String>()
        for (pair in rawQuery.split('&')) {
            if (pair.isBlank()) continue
            val eqIdx = pair.indexOf('=')
            val key = if (eqIdx >= 0) decodeQueryPart(pair.substring(0, eqIdx)) else decodeQueryPart(pair)
            val value = if (eqIdx >= 0) decodeQueryPart(pair.substring(eqIdx + 1)) else ""
            if (key.isNotBlank() && key !in map) {
                map[key] = value
            }
        }
        return map
    }

    private fun decodeQueryPart(part: String): String =
        runCatching { URLDecoder.decode(part, "UTF-8") }.getOrDefault(part)
}

/**
 * Pure non-destructive sorting engine shared by both SeriesDetailSheet display and playback queue order.
 */
object EpisodeSortEngine {

    fun sortEpisodes(
        episodes: List<SeriesEpisode>,
        sortOrder: EpisodeSortOrder
    ): List<SeriesEpisode> {
        if (episodes.size <= 1) return episodes

        val indexed = episodes.withIndex().toList()
        val sorted = when (sortOrder) {
            EpisodeSortOrder.EPISODE_ASC, EpisodeSortOrder.EPISODE_DESC -> {
                val direction = if (sortOrder == EpisodeSortOrder.EPISODE_ASC) 1 else -1
                indexed.sortedWith(compareBy(
                    { it.value.titledEpisode == null && it.value.isYouTube },
                    { direction * it.value.seasonNumber },
                    { direction * (it.value.titledEpisode ?: if (it.value.isYouTube) 0 else it.value.episodeNumber) },
                    { it.value.playlistPosition ?: Int.MAX_VALUE },
                    { it.index }
                ))
            }
            EpisodeSortOrder.ORIGINAL -> indexed.sortedWith(
                compareBy<IndexedValue<SeriesEpisode>>(
                    { it.value.seasonNumber },
                    { it.value.playlistPosition ?: Int.MAX_VALUE },
                    { it.value.episodeNumber },
                    { it.index }
                )
            )
            EpisodeSortOrder.OLDEST_FIRST -> indexed.sortedWith(
                compareBy<IndexedValue<SeriesEpisode>>(
                    { it.value.effectivePublishedEpochMs() == null }, // Missing dates placed predictably at end
                    { it.value.effectivePublishedEpochMs() ?: Long.MAX_VALUE },
                    { it.value.playlistPosition ?: Int.MAX_VALUE },
                    { it.value.seasonNumber },
                    { it.value.episodeNumber },
                    { it.index }
                )
            )
            EpisodeSortOrder.NEWEST_FIRST -> indexed.sortedWith(
                compareBy<IndexedValue<SeriesEpisode>>(
                    { it.value.effectivePublishedEpochMs() == null }, // Missing dates placed predictably at end
                    { -(it.value.effectivePublishedEpochMs() ?: Long.MIN_VALUE) },
                    { it.value.playlistPosition ?: Int.MAX_VALUE },
                    { it.value.seasonNumber },
                    { it.value.episodeNumber },
                    { it.index }
                )
            )
            EpisodeSortOrder.TITLE_ASC -> indexed.sortedWith(
                compareBy<IndexedValue<SeriesEpisode>>(
                    { it.value.title.trim().lowercase(Locale.ROOT) },
                    { it.value.playlistPosition ?: Int.MAX_VALUE },
                    { it.value.episodeNumber },
                    { it.index }
                )
            )
            EpisodeSortOrder.TITLE_DESC -> indexed.sortedWith(
                compareByDescending<IndexedValue<SeriesEpisode>>(
                    { it.value.title.trim().lowercase(Locale.ROOT) }
                ).thenBy { it.value.playlistPosition ?: Int.MAX_VALUE }
                    .thenBy { it.value.episodeNumber }
                    .thenBy { it.index }
            )
        }
        return sorted.map { it.value }
    }

    private fun SeriesEpisode.effectivePublishedEpochMs(): Long? {
        return publishedAtEpochMs ?: YouTubeUrlParser.parseIso8601ToEpochMs(publishedAtIso)
    }
}

/**
 * Pure playback queue resolution & duplicate completion guard for YouTube / YouTube Music series/playlists.
 * Guarantees:
 * - Playback order always matches the active EpisodeSortOrder.
 * - Unavailable/private/deleted/errored videos are gracefully skipped without infinite loops.
 * - Playback stops cleanly at the end of the playlist (never loops infinitely).
 * - Repeated ENDED signals for the same episode+generation are deduplicated.
 */
object YouTubePlaybackQueueEngine {

    fun resolveNextPlayable(
        orderedEpisodes: List<SeriesEpisode>,
        currentEpisodeId: String?,
        skippedOrFailedIds: Set<String> = emptySet()
    ): SeriesEpisode? {
        if (orderedEpisodes.isEmpty() || currentEpisodeId.isNullOrBlank()) return null
        val currentIdx = orderedEpisodes.indexOfFirst { it.id == currentEpisodeId }
        if (currentIdx !in 0 until orderedEpisodes.lastIndex) return null
        for (idx in (currentIdx + 1) until orderedEpisodes.size) {
            val candidate = orderedEpisodes[idx]
            if (candidate.isAvailable && candidate.id !in skippedOrFailedIds) {
                return candidate
            }
        }
        return null
    }

    fun resolvePreviousPlayable(
        orderedEpisodes: List<SeriesEpisode>,
        currentEpisodeId: String?,
        skippedOrFailedIds: Set<String> = emptySet()
    ): SeriesEpisode? {
        if (orderedEpisodes.isEmpty() || currentEpisodeId.isNullOrBlank()) return null
        val currentIdx = orderedEpisodes.indexOfFirst { it.id == currentEpisodeId }
        if (currentIdx <= 0) return null
        for (idx in (currentIdx - 1) downTo 0) {
            val candidate = orderedEpisodes[idx]
            if (candidate.isAvailable && candidate.id !in skippedOrFailedIds) {
                return candidate
            }
        }
        return null
    }

    fun resolveFirstPlayable(
        orderedEpisodes: List<SeriesEpisode>,
        skippedOrFailedIds: Set<String> = emptySet()
    ): SeriesEpisode? {
        return orderedEpisodes.firstOrNull { it.isAvailable && it.id !in skippedOrFailedIds }
    }

    /**
     * Stateful duplicate-completion guard used by ViewModel / IFrame player bridge.
     * Ensures ENDED fires at most once per (episodeKey, sessionGeneration).
     */
    class CompletionGuard {
        private var lastHandledToken: String? = null

        fun tryConsume(episodeKey: String, generation: Long): Boolean {
            val token = "$episodeKey#$generation"
            if (token == lastHandledToken) return false
            lastHandledToken = token
            return true
        }

        fun reset() {
            lastHandledToken = null
        }
    }
}
