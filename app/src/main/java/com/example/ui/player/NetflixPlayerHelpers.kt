package com.example.ui.player

import com.example.model.Edition
import com.example.model.JsonPlaylistItem
import com.example.model.TrackOption
import java.util.Locale
import kotlin.math.abs

/**
 * Pure immutable accumulator for Netflix/YouTube-style cumulative seek feedback pulses.
 * Consecutive taps in the same direction stack (e.g., +10s -> +20s -> +30s); tapping the
 * opposite direction immediately flips and starts a fresh counter.
 */
data class SeekAccumulationState(
    val direction: Int = 0, // -1 = rewind, +1 = forward, 0 = idle
    val accumulatedSeconds: Int = 0,
    val pulseNonce: Int = 0
) {
    val isActive: Boolean
        get() = direction != 0 && accumulatedSeconds > 0

    fun formattedLabel(): String = when {
        direction < 0 && accumulatedSeconds > 0 -> "-${accumulatedSeconds}s"
        direction > 0 && accumulatedSeconds > 0 -> "+${accumulatedSeconds}s"
        else -> ""
    }

    fun accumulate(deltaSeconds: Int): SeekAccumulationState {
        if (deltaSeconds == 0) return this
        val nextDirection = if (deltaSeconds < 0) -1 else 1
        val step = abs(deltaSeconds)
        val nextAccumulated = if (direction == nextDirection) {
            (accumulatedSeconds + step).coerceAtMost(999)
        } else {
            step
        }
        return SeekAccumulationState(
            direction = nextDirection,
            accumulatedSeconds = nextAccumulated,
            pulseNonce = pulseNonce + 1
        )
    }

    companion object {
        val IDLE = SeekAccumulationState()
    }
}

/**
 * Concise summary rendered inside the combined Audio, Subtitles & Resolution bottom-bar pill.
 */
data class AudioQualitySummary(
    val audioShortLabel: String,
    val qualityShortLabel: String,
    val combinedLabel: String,
    val isQualityLocked: Boolean,
    val hasActiveOverride: Boolean,
    val hasActiveSubtitles: Boolean = false
)

/**
 * Pure formatter deriving concise, high-signal labels for the combined Audio, Subtitles &
 * Resolution player button and sheet header.
 */
object AudioQualityBadgeFormatter {
    private val HEIGHT_REGEX = Regex("""(\d{3,4})\s*p""", RegexOption.IGNORE_CASE)

    fun format(
        audioTracks: List<TrackOption>,
        videoTracks: List<TrackOption>,
        videoHeight: Int,
        isExternalAudioActive: Boolean = false,
        audioDelayMs: Long = 0L,
        nightModeAudioEnabled: Boolean = false,
        hasActiveSubtitles: Boolean = false,
        subtitleEdition: Edition? = null
    ): AudioQualitySummary {
        val selectedAudio = audioTracks.firstOrNull { it.isSelected }
        val audioCode = resolveShortAudioCode(selectedAudio, isExternalAudioActive)
        val audioShort = selectedAudio?.edition?.let { "$it:$audioCode" } ?: audioCode

        val selectedVideoTracks = videoTracks.filter { it.isSelected }
        val selectedVideo = selectedVideoTracks.singleOrNull()
        val isQualityLocked = selectedVideo != null && !selectedVideo.isAuto && videoTracks.size > 1
        val lockedTrack = selectedVideo.takeIf { isQualityLocked }

        val qualityCode = when {
            lockedTrack != null -> resolveShortQualityCode(lockedTrack, videoHeight)
            videoHeight >= 2160 -> "4K"
            videoHeight > 0 -> "${videoHeight}p"
            videoTracks.isNotEmpty() -> "Auto"
            else -> "HD"
        }
        val qualityShort = selectedVideo?.edition?.let { "$it:$qualityCode" } ?: qualityCode
        val cc = subtitleEdition?.let { "$it:CC" } ?: "CC"

        val isMinimalFallback = audioTracks.isEmpty() && videoTracks.isEmpty() && videoHeight <= 0 && !isExternalAudioActive
        val combined = when {
            isMinimalFallback && hasActiveSubtitles -> "Audio · CC · HD"
            isMinimalFallback -> "Audio · HD"
            hasActiveSubtitles -> "$audioShort · $cc · $qualityShort"
            else -> "$audioShort · $qualityShort"
        }

        val hasOverride = isQualityLocked ||
            isExternalAudioActive ||
            audioDelayMs != 0L ||
            nightModeAudioEnabled

        return AudioQualitySummary(
            audioShortLabel = audioShort,
            qualityShortLabel = qualityShort,
            combinedLabel = combined,
            isQualityLocked = isQualityLocked,
            hasActiveOverride = hasOverride,
            hasActiveSubtitles = hasActiveSubtitles
        )
    }

    fun resolveShortAudioCode(selectedAudio: TrackOption?, isExternalAudioActive: Boolean): String {
        if (isExternalAudioActive || selectedAudio?.isExternal == true) {
            val code = selectedAudio?.language?.substringBefore('-')?.uppercase(Locale.US)
                ?.takeIf { it.length in 2..3 && it != "UND" && it.all(Char::isLetter) }
            return if (code != null) "EXT $code" else "EXT"
        }
        if (selectedAudio == null) return "Audio"

        val lang = selectedAudio.language?.trim()?.lowercase(Locale.US).orEmpty()
        if (lang.isNotBlank() && lang != "und" && lang != "unknown") {
            val base = lang.substringBefore('-').substringBefore('_')
            if (base.length in 2..3 && base.all { it.isLetter() }) {
                return base.uppercase(Locale.US)
            }
        }

        val labelWords = selectedAudio.label.removePrefix("${selectedAudio.edition} · ")
            .trim()
            .split(Regex("""[\s·•\-/()]+"""))
            .filter { it.isNotBlank() }
        val firstWord = labelWords.firstOrNull().orEmpty()
        return when {
            firstWord.equals("english", ignoreCase = true) -> "EN"
            firstWord.equals("hindi", ignoreCase = true) -> "HI"
            firstWord.equals("tamil", ignoreCase = true) -> "TA"
            firstWord.equals("telugu", ignoreCase = true) -> "TE"
            firstWord.equals("malayalam", ignoreCase = true) -> "ML"
            firstWord.equals("kannada", ignoreCase = true) -> "KN"
            firstWord.equals("japanese", ignoreCase = true) -> "JA"
            firstWord.equals("korean", ignoreCase = true) -> "KO"
            firstWord.equals("spanish", ignoreCase = true) -> "ES"
            firstWord.equals("french", ignoreCase = true) -> "FR"
            firstWord.equals("german", ignoreCase = true) -> "DE"
            firstWord.length in 2..3 && firstWord.all { it.isLetter() } -> firstWord.uppercase(Locale.US)
            firstWord.length > 3 && firstWord.all { it.isLetter() } -> firstWord.take(2).uppercase(Locale.US)
            else -> "AUD"
        }
    }

    fun resolveShortQualityCode(track: TrackOption, fallbackHeight: Int): String {
        val text = "${track.label} ${track.detail}"
        if (text.contains("2160", ignoreCase = true) || text.contains("4K", ignoreCase = true)) {
            return "4K"
        }
        val match = HEIGHT_REGEX.find(text)
        if (match != null) {
            val h = match.groupValues[1].toIntOrNull() ?: 0
            if (h >= 2160) return "4K"
            if (h > 0) return "${h}p"
        }
        return when {
            fallbackHeight >= 2160 -> "4K"
            fallbackHeight > 0 -> "${fallbackHeight}p"
            else -> track.label.take(6).ifBlank { "HD" }
        }
    }

    fun formatResolutionHeadline(videoHeight: Int, videoTracks: List<TrackOption>): String {
        val selected = videoTracks.filter { it.isSelected }
        val active = selected.singleOrNull()
        // In a mix, the summary and the checked row already identify the edition and
        // the requested mode. Show just the current output size in the narrow column.
        if (active?.edition != null) return when {
            videoHeight >= 2160 -> "4K"
            videoHeight > 0 -> "${videoHeight}p"
            active.isAuto -> "Auto"
            else -> resolveShortQualityCode(active, videoHeight)
        }
        val isAuto = active == null || videoTracks.size <= 1
        val heightLabel = when {
            videoHeight >= 2160 -> "4K (2160p)"
            videoHeight > 0 -> "${videoHeight}p"
            else -> ""
        }
        return if (isAuto) {
            if (heightLabel.isNotBlank()) "Auto · $heightLabel" else "Auto (Adaptive)"
        } else {
            selected.first().label
        }
    }
}

/**
 * Context-aware Previous/Next navigation state for the Netflix center transport bar.
 * Shown only for Series, Movie Collections, or multi-channel M3U playlists.
 */
data class PlaylistTransportNavState(
    val showPrevNext: Boolean = false,
    val hasPrevious: Boolean = false,
    val hasNext: Boolean = false,
    val isM3uQueue: Boolean = false,
    val isCollection: Boolean = false
)

object PlaylistTransportResolver {
    fun resolve(
        activeSeries: JsonPlaylistItem?,
        currentEpisodeId: String?,
        m3uEntryCount: Int
    ): PlaylistTransportNavState {
        if (activeSeries != null) {
            return if (activeSeries.isCollection) {
                val movies = activeSeries.orderedCollectionMovies()
                val show = movies.size >= 2
                PlaylistTransportNavState(
                    showPrevNext = show,
                    hasPrevious = activeSeries.findPreviousCollectionMovie(currentEpisodeId) != null,
                    hasNext = activeSeries.findNextCollectionMovie(currentEpisodeId) != null,
                    isM3uQueue = false,
                    isCollection = true
                )
            } else {
                val episodes = activeSeries.allEpisodesOrdered()
                val show = episodes.size >= 2
                PlaylistTransportNavState(
                    showPrevNext = show,
                    hasPrevious = activeSeries.findPreviousEpisode(currentEpisodeId) != null,
                    hasNext = activeSeries.findNextEpisode(currentEpisodeId) != null,
                    isM3uQueue = false,
                    isCollection = false
                )
            }
        }
        if (m3uEntryCount >= 2) {
            return PlaylistTransportNavState(
                showPrevNext = true,
                hasPrevious = true,
                hasNext = true,
                isM3uQueue = true,
                isCollection = false
            )
        }
        return PlaylistTransportNavState()
    }
}
