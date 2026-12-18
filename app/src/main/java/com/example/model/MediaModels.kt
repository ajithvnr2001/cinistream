package com.example.model

enum class StreamFormat(val label: String, val badge: String) {
    AUTO("Auto Detect", "AUTO"),
    HLS("HLS / M3U8", "HLS"),
    M3U8("M3U8 Stream", "M3U8"),
    M3U("M3U Playlist", "M3U"),
    MKV("Matroska MKV", "MKV"),
    MP4("MP4 Video", "MP4"),
    DASH("MPEG-DASH", "DASH"),
    WEBM("WebM Video", "WEBM"),
    YOUTUBE("YouTube", "YT"),
    YOUTUBE_MUSIC("YouTube Music", "YTM");

    val isYouTubeFormat: Boolean
        get() = this == YOUTUBE || this == YOUTUBE_MUSIC
}

data class ExternalSubtitle(
    val id: String,
    val uri: String,
    val label: String,
    val mimeType: String,
    val formatBadge: String,
    val isLocalFile: Boolean = false
) {
    val trackId: String get() = "ext_sub_$id"

    companion object {
        // A label (e.g. "English [SDH]") is not evidence of a sidecar. Media3 prefixes
        // the ID once for each merge, including the outer edition and any audio sidecars.
        private val taggedId = Regex("(?:[0-9]+:)*ext_sub_([^:]+)")
        fun extractId(trackId: String?): String? = trackId?.let { taggedId.matchEntire(it)?.groupValues?.get(1) }
    }
}

data class ExternalAudioTrack(
    val id: String,
    val url: String,
    val label: String,
    val formatBadge: String = "HLS",
    val isHls: Boolean = true,
    val isDash: Boolean = false,
    val language: String? = null
) {
    companion object {
        const val TRACK_ID_PREFIX = "ext_audio_"

        fun taggedTrackId(audioId: String, groupIndex: Int, trackIndex: Int): String =
            "$TRACK_ID_PREFIX$audioId:$groupIndex:$trackIndex"

        // Media3's MergingMediaPeriod prefixes every Format.id with the child index and ':'.
        // Match only an actual sidecar tag, including after nested numeric merge prefixes.
        private val taggedId = Regex("(?:[0-9]+:)*${TRACK_ID_PREFIX}([^:]+):[0-9]+:[0-9]+")

        fun extractAudioId(trackId: String?): String? {
            return trackId?.let { taggedId.matchEntire(it)?.groupValues?.get(1) }?.takeIf { it.isNotBlank() }
        }
    }
}

/**
 * External audio track specification authored inside a JSON playlist item (movie, collection film,
 * or series episode). Auto-loaded and merged when playback starts.
 */
data class PlaylistAudioSpec(
    val url: String,
    val label: String? = null,
    val language: String? = null,
    val isDefault: Boolean? = null,
    val delayMs: Long? = null
)


data class M3uEntry(
    val id: String,
    val title: String,
    val url: String,
    val groupTitle: String = "Playlist",
    val format: StreamFormat = StreamFormat.AUTO,
    val tvgId: String? = null,
    val tvgLogo: String? = null
)

enum class MediaContentType {
    MOVIE,
    SERIES,
    COLLECTION
}

/** Optional v5 discovery metadata. Descriptive only: never used for track selection. */
data class CatalogLabels(
    val genres: List<String> = emptyList(),
    val languages: List<String> = emptyList(),
    val tags: List<String> = emptyList(),
    val qualities: List<String> = emptyList()
)

data class SeriesEpisode(
    val id: String,
    val seasonNumber: Int,
    val episodeNumber: Int,
    val title: String,
    val url: String,
    val mirrors: List<String> = emptyList(),
    val headers: Map<String, String> = emptyMap(),
    val format: StreamFormat = StreamFormat.AUTO,
    val description: String? = null,
    val durationLabel: String? = null,
    val imageUrl: String? = null,
    val subtitleUrl: String? = null,
    val subtitleLabel: String? = null,
    val externalAudios: List<PlaylistAudioSpec> = emptyList(),
    val youtubeVideoId: String? = null,
    val publishedAtIso: String? = null,
    val publishedAtEpochMs: Long? = null,
    val channelOrArtist: String? = null,
    val playlistPosition: Int? = null,
    val isAvailable: Boolean = true,
    val unavailableReason: String? = null,
    val isYouTubeMusic: Boolean = false,
    val labels: CatalogLabels = CatalogLabels()
) {
    val isYouTube: Boolean
        get() = !youtubeVideoId.isNullOrBlank() || format.isYouTubeFormat

    // YouTube's position is the order in the source playlist, NOT an episode number.
    val titledEpisode: Int? = if (isYouTube) episodeInTitle(title) else null

    val codeLabel: String
        get() = when {
            !isYouTube -> "S${seasonNumber} E${episodeNumber}"
            titledEpisode != null -> "Ep $titledEpisode"
            playlistPosition != null -> "List ${playlistPosition + 1}"
            isYouTubeMusic -> "Track $episodeNumber"
            else -> "Video $episodeNumber"
        }

    fun playbackTitle(seriesTitle: String): String =
        if (isYouTube) title else "$seriesTitle · $codeLabel — $title"
}

data class SeriesSeason(
    val seasonNumber: Int,
    val title: String,
    val episodes: List<SeriesEpisode>
)

/**
 * Individual film inside a Movie Collection / Franchise (e.g. Resident Evil, Final Destination, Evil Dead).
 * Each film carries its own IMDb ID, poster, rating, release year, mirrors, and headers—never TV S/E codes.
 */
data class CollectionMovie(
    val id: String,
    val order: Int,
    val title: String,
    val url: String,
    val mirrors: List<String> = emptyList(),
    val headers: Map<String, String> = emptyMap(),
    val format: StreamFormat = StreamFormat.AUTO,
    val imageUrl: String? = null,
    val imdbId: String? = null,
    val imdbRating: String? = null,
    val releaseYear: String? = null,
    val durationLabel: String? = null,
    val description: String? = null,
    val subtitleUrl: String? = null,
    val subtitleLabel: String? = null,
    val externalAudios: List<PlaylistAudioSpec> = emptyList(),
    val labels: CatalogLabels = CatalogLabels()
)

data class JsonPlaylistItem(
    val id: String,
    val title: String,
    val url: String,
    val groupTitle: String = "Movies",
    val format: StreamFormat = StreamFormat.AUTO,
    val imageUrl: String? = null,
    val imdbId: String? = null,
    val imdbRating: String? = null,
    val releaseYear: String? = null,
    val description: String? = null,
    val subtitleUrl: String? = null,
    val subtitleLabel: String? = null,
    val contentType: MediaContentType = MediaContentType.MOVIE,
    val mirrors: List<String> = emptyList(),
    val headers: Map<String, String> = emptyMap(),
    val seasons: List<SeriesSeason> = emptyList(),
    val collectionMovies: List<CollectionMovie> = emptyList(),
    val externalAudios: List<PlaylistAudioSpec> = emptyList(),
    val youtubeVideoId: String? = null,
    val youtubePlaylistId: String? = null,
    val youtubeImportMode: YouTubeImportMode = YouTubeImportMode.AUTO,
    val isYouTubeMusic: Boolean = false,
    val channelOrArtist: String? = null,
    val publishedAtIso: String? = null,
    val publishedAtEpochMs: Long? = null,
    val sortOrder: EpisodeSortOrder = EpisodeSortOrder.ORIGINAL,
    val isRemotePlaylistLoading: Boolean = false,
    val remotePlaylistError: String? = null,
    val remotePlaylistNote: String? = null,
    val labels: CatalogLabels = CatalogLabels(),
    val durationLabel: String? = null
) {
    val isYouTube: Boolean
        get() = format.isYouTubeFormat ||
            !youtubeVideoId.isNullOrBlank() ||
            !youtubePlaylistId.isNullOrBlank() ||
            seasons.any { s -> s.episodes.any { it.isYouTube } }

    val isYouTubePlaylist: Boolean
        get() = !youtubePlaylistId.isNullOrBlank() &&
            youtubeImportMode != YouTubeImportMode.VIDEO_ONLY

    val isSeries: Boolean
        get() = contentType == MediaContentType.SERIES && (seasons.isNotEmpty() || isYouTubePlaylist)

    val isCollection: Boolean
        get() = contentType == MediaContentType.COLLECTION && collectionMovies.isNotEmpty()

    val totalEpisodes: Int
        get() = seasons.sumOf { it.episodes.size }

    val totalCollectionMovies: Int
        get() = collectionMovies.size

    val seriesBadgeLabel: String?
        get() = when {
            isYouTubePlaylist -> {
                val prefix = if (isYouTubeMusic) "YT MUSIC" else "YT PLAYLIST"
                val count = totalEpisodes
                if (count > 0) "$prefix · $count" else prefix
            }
            isSeries && isYouTube -> {
                val prefix = if (isYouTubeMusic) "YT MUSIC" else "YT SERIES"
                val count = totalEpisodes
                if (count > 0) "$prefix · $count" else "$prefix · ${seasons.size}S"
            }
            isSeries -> "SERIES · ${seasons.size}S"
            isCollection -> {
                val count = collectionMovies.size
                if (count == 1) "COLLECTION · 1 FILM" else "COLLECTION · $count FILMS"
            }
            else -> null
        }

    fun allEpisodesOrdered(overrideSortOrder: EpisodeSortOrder = sortOrder): List<SeriesEpisode> {
        val base = seasons.sortedBy { it.seasonNumber }
            .flatMap { season -> season.episodes.sortedBy { it.episodeNumber } }
        return if (overrideSortOrder == EpisodeSortOrder.ORIGINAL) {
            // Preserve exact v3 behavior for standard series; respect playlistPosition when present
            if (base.any { it.playlistPosition != null }) {
                com.example.player.EpisodeSortEngine.sortEpisodes(base, EpisodeSortOrder.ORIGINAL)
            } else {
                base
            }
        } else {
            com.example.player.EpisodeSortEngine.sortEpisodes(base, overrideSortOrder)
        }
    }

    fun orderedCollectionMovies(): List<CollectionMovie> =
        collectionMovies.sortedWith(
            compareBy<CollectionMovie> { it.order }
                .thenBy { it.releaseYear?.toIntOrNull() ?: Int.MAX_VALUE }
        )

    fun findPreviousEpisode(
        currentEpisodeId: String?,
        overrideSortOrder: EpisodeSortOrder = sortOrder,
        skippedOrFailedIds: Set<String> = emptySet()
    ): SeriesEpisode? {
        if (currentEpisodeId.isNullOrBlank()) return null
        val ordered = allEpisodesOrdered(overrideSortOrder)
        return com.example.player.YouTubePlaybackQueueEngine.resolvePreviousPlayable(
            orderedEpisodes = ordered,
            currentEpisodeId = currentEpisodeId,
            skippedOrFailedIds = skippedOrFailedIds
        )
    }

    fun findNextEpisode(
        currentEpisodeId: String?,
        overrideSortOrder: EpisodeSortOrder = sortOrder,
        skippedOrFailedIds: Set<String> = emptySet()
    ): SeriesEpisode? {
        if (currentEpisodeId.isNullOrBlank()) return null
        val ordered = allEpisodesOrdered(overrideSortOrder)
        return com.example.player.YouTubePlaybackQueueEngine.resolveNextPlayable(
            orderedEpisodes = ordered,
            currentEpisodeId = currentEpisodeId,
            skippedOrFailedIds = skippedOrFailedIds
        )
    }

    fun findPreviousCollectionMovie(currentMovieId: String?): CollectionMovie? {
        if (currentMovieId.isNullOrBlank()) return null
        val ordered = orderedCollectionMovies()
        val idx = ordered.indexOfFirst { it.id == currentMovieId }
        return if (idx > 0) ordered[idx - 1] else null
    }

    fun findNextCollectionMovie(currentMovieId: String?): CollectionMovie? {
        if (currentMovieId.isNullOrBlank()) return null
        val ordered = orderedCollectionMovies()
        val idx = ordered.indexOfFirst { it.id == currentMovieId }
        return if (idx in 0 until ordered.lastIndex) ordered[idx + 1] else null
    }
}

enum class Edition { A, B }

/** A second playable movie, kept in memory for this playback session only. */
data class EditionSource(
    val title: String,
    val uri: String,
    val format: StreamFormat,
    val headers: Map<String, String> = emptyMap(),
    val subtitleUrl: String? = null,
    val subtitleLabel: String? = null
)

data class TrackOption(
    val id: String,
    val groupIndex: Int,
    val trackIndex: Int,
    val label: String,
    val detail: String,
    val language: String?,
    val isSelected: Boolean,
    val isExternal: Boolean = false,
    val externalAudioId: String? = null,
    val edition: Edition? = null,
    val isAuto: Boolean = false
)

enum class SubtitleTextSize(val label: String, val sp: Float) {
    SMALL("Small", 15f),
    MEDIUM("Medium", 19f),
    LARGE("Large", 24f),
    EXTRA_LARGE("XL", 30f)
}

enum class SubtitleColorPreset(val label: String, val argb: Int) {
    WHITE("White", 0xFFFFFFFF.toInt()),
    AMBER("Amber", 0xFFFBBF24.toInt()),
    YELLOW("Yellow", 0xFFFDE047.toInt()),
    CYAN("Cyan", 0xFF7DD3FC.toInt())
}

enum class SubtitleBgPreset(
    val label: String,
    val argb: Int,
    val defaultOpacityPercent: Int
) {
    TRANSLUCENT("Cinema Dim", 0xB3080A0F.toInt(), 70),
    SOLID("Solid Black", 0xFF000000.toInt(), 100),
    TRANSPARENT("Shadow Only", 0x00000000, 0)
}

enum class SubtitleHorizontalAlign(val label: String) {
    LEFT("Left"),
    CENTER("Center"),
    RIGHT("Right")
}

enum class SubtitlePositionPreset(
    val label: String,
    val shortLabel: String,
    val xPercent: Int,
    val yPercent: Int,
    val align: SubtitleHorizontalAlign
) {
    TOP_LEFT("Top-Left", "TL", 8, 10, SubtitleHorizontalAlign.LEFT),
    TOP_CENTER("Top-Center", "TC", 50, 10, SubtitleHorizontalAlign.CENTER),
    TOP_RIGHT("Top-Right", "TR", 92, 10, SubtitleHorizontalAlign.RIGHT),
    MIDDLE_LEFT("Middle-Left", "ML", 8, 50, SubtitleHorizontalAlign.LEFT),
    MIDDLE_CENTER("Middle-Center", "MC", 50, 50, SubtitleHorizontalAlign.CENTER),
    MIDDLE_RIGHT("Middle-Right", "MR", 92, 50, SubtitleHorizontalAlign.RIGHT),
    BOTTOM_LEFT("Bottom-Left", "BL", 8, 90, SubtitleHorizontalAlign.LEFT),
    BOTTOM_CENTER("Bottom-Center", "BC", 50, 90, SubtitleHorizontalAlign.CENTER),
    BOTTOM_RIGHT("Bottom-Right", "BR", 92, 90, SubtitleHorizontalAlign.RIGHT),
    CUSTOM("Custom", "XY", 50, 90, SubtitleHorizontalAlign.CENTER);

    companion object {
        val GRID_PRESETS: List<SubtitlePositionPreset> = listOf(
            TOP_LEFT, TOP_CENTER, TOP_RIGHT,
            MIDDLE_LEFT, MIDDLE_CENTER, MIDDLE_RIGHT,
            BOTTOM_LEFT, BOTTOM_CENTER, BOTTOM_RIGHT
        )

        fun matchPresetOrCustom(
            xPercent: Int,
            yPercent: Int,
            align: SubtitleHorizontalAlign
        ): SubtitlePositionPreset {
            return GRID_PRESETS.firstOrNull {
                it.xPercent == xPercent && it.yPercent == yPercent && it.align == align
            } ?: CUSTOM
        }
    }
}

data class SubtitleAppearance(
    val textSize: SubtitleTextSize = SubtitleTextSize.MEDIUM,
    val colorPreset: SubtitleColorPreset = SubtitleColorPreset.WHITE,
    val bgPreset: SubtitleBgPreset = SubtitleBgPreset.TRANSLUCENT,
    val positionPreset: SubtitlePositionPreset = SubtitlePositionPreset.BOTTOM_CENTER,
    val horizontalAlign: SubtitleHorizontalAlign = SubtitleHorizontalAlign.CENTER,
    val xPercent: Int = DEFAULT_X_PERCENT,
    val yPercent: Int = DEFAULT_Y_PERCENT,
    val textOpacityPercent: Int = DEFAULT_TEXT_OPACITY_PERCENT,
    val bgOpacityPercent: Int = DEFAULT_BG_OPACITY_PERCENT
) {
    val isDefaultPlacementAndOpacity: Boolean
        get() = positionPreset == SubtitlePositionPreset.BOTTOM_CENTER &&
            horizontalAlign == SubtitleHorizontalAlign.CENTER &&
            xPercent == DEFAULT_X_PERCENT &&
            yPercent == DEFAULT_Y_PERCENT &&
            textOpacityPercent == DEFAULT_TEXT_OPACITY_PERCENT &&
            bgOpacityPercent == DEFAULT_BG_OPACITY_PERCENT

    companion object {
        const val MIN_X_PERCENT = 4
        const val MAX_X_PERCENT = 96
        const val MIN_Y_PERCENT = 6
        const val MAX_Y_PERCENT = 94
        const val DEFAULT_X_PERCENT = 50
        const val DEFAULT_Y_PERCENT = 90
        const val MIN_TEXT_OPACITY_PERCENT = 20
        const val MAX_TEXT_OPACITY_PERCENT = 100
        const val DEFAULT_TEXT_OPACITY_PERCENT = 100
        const val MIN_BG_OPACITY_PERCENT = 0
        const val MAX_BG_OPACITY_PERCENT = 100
        const val DEFAULT_BG_OPACITY_PERCENT = 70
    }
}

enum class AspectRatioMode(
    val label: String,
    val hudSubtitle: String,
    val baseZoomScale: Float = 1.0f
) {
    FIT("Fit", "Original aspect ratio", 1.0f),
    ZOOM("Crop", "Crop to fill screen", 1.0f),
    CINEMA_ZOOM("Cinema", "1.33× zoom · removes letterbox bars", 1.33f),
    FILL("Stretch", "Stretch to screen edges", 1.0f),
    RATIO_16_9("16:9", "Forced 16:9 widescreen", 1.0f),
    RATIO_4_3("4:3", "Forced 4:3 classic", 1.0f)
}

data class SampleStream(
    val title: String,
    val subtitleHint: String,
    val url: String,
    val format: StreamFormat,
    val sampleSubtitleUrl: String? = null,
    val sampleSubtitleName: String? = null,
    val imdbId: String? = null,
    val posterUrl: String? = null,
    val imdbRating: String? = null,
    val releaseYear: String? = null
)

object SampleStreamsCatalog {
    val offlineDemo = SampleStream(
        title = "Offline demo",
        subtitleHint = "Frame counter · MP4 · 24 seconds",
        url = "file:///android_asset/offline-demo.mp4",
        format = StreamFormat.MP4
    )

    val items = listOf(
        offlineDemo,
        SampleStream(
            title = "Tears of Steel (HLS Adaptive)",
            subtitleHint = "Sci-Fi Short · Multi-bitrate HLS",
            url = "https://demo.unified-streaming.com/k8s/features/stable/video/tears-of-steel/tears-of-steel.ism/.m3u8",
            format = StreamFormat.HLS,
            imdbId = "tt2285752",
            releaseYear = "2012"
        ),
        SampleStream(
            title = "Big Buck Bunny (MP4)",
            subtitleHint = "Animated Short · Progressive MP4",
            url = "https://storage.googleapis.com/exoplayer-test-media-0/BigBuckBunny_320x180.mp4",
            format = StreamFormat.MP4,
            imdbId = "tt1254207",
            releaseYear = "2008"
        ),
        SampleStream(
            title = "Sintel Trailer (MP4)",
            subtitleHint = "Blender Open Movie · Trailer",
            url = "https://download.blender.org/durian/trailer/sintel_trailer-480p.mp4",
            format = StreamFormat.MP4,
            imdbId = "tt1727587",
            releaseYear = "2010"
        )
    )
}
