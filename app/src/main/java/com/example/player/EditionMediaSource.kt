package com.example.player

import android.content.Context
import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.Timeline
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.TransferListener
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.hls.HlsMediaSource
import androidx.media3.exoplayer.source.ClippingMediaSource
import androidx.media3.exoplayer.source.CompositeSequenceableLoader
import androidx.media3.exoplayer.source.CompositeSequenceableLoaderFactory
import androidx.media3.exoplayer.source.DefaultCompositeSequenceableLoaderFactory
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.source.FilteringMediaSource
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.MergingMediaSource
import androidx.media3.exoplayer.source.SequenceableLoader
import androidx.media3.exoplayer.source.WrappingMediaSource
import com.example.model.EditionSource
import com.example.model.ExternalSubtitle
import com.example.model.StreamFormat
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient

internal object EditionCompatibility {
    const val VOD_ONLY = "Choose two seekable, on-demand movies. Live streams cannot be mixed."
    const val UNAVAILABLE = "Could not play both editions. Returned to A."

    fun validate(source: EditionSource, primary: String): String? = when {
        source.uri == primary -> "Choose a different file or link for edition B."
        source.format.isYouTubeFormat || source.format == StreamFormat.M3U ||
            YouTubeUrlParser.parse(source.uri) != null -> "Use a direct movie link or video file."
        source.uri.toHttpUrlOrNull() == null && !source.uri.startsWith("content://") ->
            "Enter an HTTP or HTTPS movie link."
        else -> null
    }

    fun timingError(durationMs: Long, seekable: Boolean, live: Boolean): String? =
        if (live || !seekable || durationMs <= 0) VOD_ONLY else null
}

/** Progressive containers report their true durations only after the first period is prepared. */
@OptIn(UnstableApi::class)
private class CheckedEditionSource(
    child: MediaSource,
    private val onDurationB: (Long) -> Unit,
    private val onInvalid: (String) -> Unit
) : WrappingMediaSource(child) {
    override fun onChildSourceInfoRefreshed(newTimeline: Timeline) {
        if (newTimeline.windowCount != 1 || newTimeline.periodCount != 1) {
            onInvalid(EditionCompatibility.VOD_ONLY)
            return
        }
        val window = newTimeline.getWindow(0, Timeline.Window())
        if (!window.isPlaceholder) {
            val problem = EditionCompatibility.timingError(
                window.durationMs, window.isSeekable, window.isLive || window.isDynamic
            )
            if (problem != null) {
                onInvalid(problem)
                return
            }
            onDurationB(window.durationMs)
        }
        super.onChildSourceInfoRefreshed(newTimeline)
    }
}

/**
 * Media3 normally reports just A/V buffer progress. At A's clip point that makes
 * ClippingMediaPeriod convert a new subtitle stream's first NOTHING_READ into a permanent
 * end-of-stream, even while WebVTT or a sidecar is loading. For composites inside B only,
 * count every enabled loader towards clip completion. Keep Media3's scheduling and A's clock.
 */
@OptIn(UnstableApi::class)
private object ClippedEditionLoaders : CompositeSequenceableLoaderFactory by DefaultCompositeSequenceableLoaderFactory() {
    override fun create(loaders: List<SequenceableLoader>, loaderTrackTypes: List<List<Int>>): SequenceableLoader {
        val active = loaders.toList()
        return object : SequenceableLoader by CompositeSequenceableLoader(active, loaderTrackTypes) {
            override fun getBufferedPositionUs(): Long {
                var earliest = C.TIME_END_OF_SOURCE
                for (loader in active) {
                    val position = loader.bufferedPositionUs
                    if (position != C.TIME_END_OF_SOURCE && (earliest == C.TIME_END_OF_SOURCE || position < earliest)) {
                        earliest = position
                    }
                }
                return earliest
            }
        }
    }
}

/** B has its own request properties and extractors. Do not reuse A's headers, cache or manifest queue. */
@OptIn(UnstableApi::class)
internal fun mergeMovieEditions(
    context: Context,
    primary: MediaSource,
    secondary: EditionSource,
    subtitleB: ExternalSubtitle?,
    durationA: Long,
    client: OkHttpClient,
    bandwidthMeter: TransferListener,
    audioDelayUs: () -> Long,
    subtitleDelayUs: () -> Long,
    onFirstTrackPts: (Int, Long) -> Unit,
    onDurationB: (Long) -> Unit,
    onInvalid: (String) -> Unit
): MediaSource {
    val http = OkHttpDataSource.Factory(client)
        .setUserAgent(CinePlayerManager.DEFAULT_USER_AGENT)
        .setTransferListener(bandwidthMeter)
        .setDefaultRequestProperties(secondary.headers)
    val data = DefaultDataSource.Factory(context, http)
    val mime = MediaFormatDetector.resolveExoPlayerMimeType(secondary.format)
    val item = MediaItem.Builder().setUri(secondary.uri).setMimeType(mime).build()
    val policy = FastStreamingLoadErrorHandlingPolicy()
    val movie = if (mime == MimeTypes.APPLICATION_M3U8) {
        val hls = HlsMediaSource.Factory(data)
            .setExtractorFactory(StreamHlsExtractors().experimentalParseSubtitlesDuringExtraction(true))
            .setCompositeSequenceableLoaderFactory(ClippedEditionLoaders)
            .setLoadErrorHandlingPolicy(policy)
            .setAllowChunklessPreparation(true)
            .createMediaSource(item)
        EditionHlsMediaSource(hls)
    } else {
        DefaultMediaSourceFactory(data, StreamExtractorsFactory())
            .setLoadErrorHandlingPolicy(policy)
            .createMediaSource(item)
    }
    val tracks = FilteringMediaSource(movie, setOf(C.TRACK_TYPE_VIDEO, C.TRACK_TYPE_AUDIO, C.TRACK_TYPE_TEXT))
    // A playlist subtitle is part of B, not an import on A. Keep it inside B's time limit
    // and shift the decoded cues exactly once. Do not send movie headers to another origin.
    val withText = if (subtitleB == null) tracks else {
        val movieUrl = secondary.uri.toHttpUrlOrNull()
        val subUrl = subtitleB.uri.toHttpUrlOrNull()
        val sameOrigin = movieUrl != null && subUrl != null && movieUrl.scheme == subUrl.scheme &&
            movieUrl.host == subUrl.host && movieUrl.port == subUrl.port
        val captionData = if (sameOrigin) http else OkHttpDataSource.Factory(client)
            .setUserAgent(CinePlayerManager.DEFAULT_USER_AGENT)
        mergePlaybackSidecars(
            tracks, emptyList(), listOf(subtitleB.configuration(Uri.parse(subtitleB.uri), default = false)),
            captionData, policy, ClippedEditionLoaders
        )
    }
    val synced = AudioSyncMediaSource(withText, audioDelayUs, subtitleDelayUs, onFirstTrackPts)
    return mergeEditionTimelines(primary, synced, durationA, onDurationB, onInvalid)
}

/** A owns the timeline. Limit B's samples to A's end even if both renderers select B.
 * Never clip the entire merge to the shorter source: A must still play beyond B. */
@OptIn(UnstableApi::class)
internal fun mergeEditionTimelines(
    primary: MediaSource,
    secondary: MediaSource,
    durationA: Long,
    onDurationB: (Long) -> Unit,
    onInvalid: (String) -> Unit
): MediaSource {
    val checked = CheckedEditionSource(secondary, onDurationB, onInvalid)
    val bounded = ClippingMediaSource.Builder(checked).setEndPositionMs(durationA).build()
    return MergingMediaSource(
        /* adjustPeriodTimeOffsets = */ true, /* clipDurations = */ false,
        primary, bounded
    )
}
