package com.example.model

import java.util.Locale

/**
 * Non-destructive episode/track sort order for series and YouTube / YouTube Music playlists.
 * The active sort order governs both UI listing order and automatic Next/Previous playback order.
 */
enum class EpisodeSortOrder(
    val key: String,
    val label: String,
    val shortLabel: String
) {
    ORIGINAL("original", "Original Order", "Original"),
    OLDEST_FIRST("oldest", "Oldest First", "Oldest"),
    NEWEST_FIRST("newest", "Newest First", "Newest"),
    TITLE_ASC("title_asc", "Title A–Z", "A–Z"),
    TITLE_DESC("title_desc", "Title Z–A", "Z–A");

    companion object {
        fun fromKey(raw: String?): EpisodeSortOrder {
            val normalized = raw?.trim()?.lowercase(Locale.ROOT)?.replace('-', '_') ?: return ORIGINAL
            return when (normalized) {
                "original", "default", "playlist", "position", "playlist_order" -> ORIGINAL
                "oldest", "oldest_first", "date_asc", "published_asc", "chronological" -> OLDEST_FIRST
                "newest", "newest_first", "date_desc", "published_desc", "latest" -> NEWEST_FIRST
                "title_asc", "az", "a_z", "alpha", "alphabetical", "name_asc" -> TITLE_ASC
                "title_desc", "za", "z_a", "reverse_alpha", "name_desc" -> TITLE_DESC
                else -> entries.firstOrNull { it.key == normalized } ?: ORIGINAL
            }
        }
    }
}

/**
 * Classified YouTube / YouTube Music URL target type.
 */
enum class YouTubeContentType {
    VIDEO,
    PLAYLIST,
    VIDEO_IN_PLAYLIST,
    MUSIC_TRACK,
    MUSIC_PLAYLIST,
    MUSIC_TRACK_IN_PLAYLIST
}

/**
 * Controls how combined watch?v=VIDEO_ID&list=PLAYLIST_ID URLs are imported when authored in JSON
 * or chosen by the user.
 */
enum class YouTubeImportMode(val key: String) {
    AUTO("auto"),
    VIDEO_ONLY("video"),
    PLAYLIST("playlist");

    companion object {
        fun fromKey(raw: String?): YouTubeImportMode {
            return when (raw?.trim()?.lowercase(Locale.ROOT)?.replace('-', '_')) {
                "video", "video_only", "single", "track", "track_only" -> VIDEO_ONLY
                "playlist", "list", "series", "all" -> PLAYLIST
                else -> AUTO
            }
        }
    }
}

/**
 * Validated, normalized result from parsing any supported YouTube or YouTube Music URL.
 */
data class ParsedYouTubeUrl(
    val rawUrl: String,
    val normalizedUrl: String,
    val contentType: YouTubeContentType,
    val videoId: String? = null,
    val playlistId: String? = null,
    val isYouTubeMusic: Boolean = false
) {
    val hasVideo: Boolean get() = !videoId.isNullOrBlank()
    val hasPlaylist: Boolean get() = !playlistId.isNullOrBlank()
    val isCombinedVideoAndPlaylist: Boolean get() = hasVideo && hasPlaylist
    val isPlaylistOnly: Boolean get() = hasPlaylist && !hasVideo

    val streamFormat: StreamFormat
        get() = if (isYouTubeMusic) StreamFormat.YOUTUBE_MUSIC else StreamFormat.YOUTUBE

    /**
     * Canonical deduplication key matching equivalent YouTube URLs
     * (e.g. youtu.be/ID and www.youtube.com/watch?v=ID share the same canonical video key).
     */
    val canonicalKey: String
        get() = when {
            isPlaylistOnly -> "${if (isYouTubeMusic) "ytm" else "yt"}:pl:$playlistId"
            hasVideo && hasPlaylist -> "${if (isYouTubeMusic) "ytm" else "yt"}:v:$videoId:pl:$playlistId"
            hasVideo -> "${if (isYouTubeMusic) "ytm" else "yt"}:v:$videoId"
            else -> normalizedUrl.lowercase(Locale.ROOT)
        }
}
