package com.example.player

import android.content.Context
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
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.source.FilteringMediaSource
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.MergingMediaSource
import androidx.media3.exoplayer.source.WrappingMediaSource
import com.example.model.EditionSource
import com.example.model.StreamFormat
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import kotlin.math.abs

internal object EditionCompatibility {
    const val SAME_CUT = "Choose the same cut. The two running times differ."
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

    fun timingError(durationA: Long, durationB: Long, seekable: Boolean, live: Boolean): String? = when {
        live || !seekable || durationA <= 0 || durationB <= 0 -> VOD_ONLY
        // Allow container padding, but don't silently truncate a movie or pair different cuts.
        abs(durationA - durationB) > (durationA / 100).coerceIn(500L, 2_000L) -> SAME_CUT
        else -> null
    }
}

/** Progressive containers report their true durations only after the first period is prepared. */
@OptIn(UnstableApi::class)
private class CheckedEditionSource(
    child: MediaSource,
    private val durationA: Long,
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
                durationA, window.durationMs, window.isSeekable, window.isLive || window.isDynamic
            )
            if (problem != null) {
                onInvalid(problem)
                return
            }
        }
        super.onChildSourceInfoRefreshed(newTimeline)
    }
}

/** B has its own request properties and extractors. Do not reuse A's headers, cache or manifest queue. */
@OptIn(UnstableApi::class)
internal fun mergeMovieEditions(
    context: Context,
    primary: MediaSource,
    secondary: EditionSource,
    durationA: Long,
    client: OkHttpClient,
    bandwidthMeter: TransferListener,
    audioDelayUs: () -> Long,
    onFirstTrackPts: (Int, Long) -> Unit,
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
        HlsMediaSource.Factory(data)
            .setExtractorFactory(StreamHlsExtractors())
            .setLoadErrorHandlingPolicy(policy)
            .setAllowChunklessPreparation(true)
            .createMediaSource(item)
    } else {
        DefaultMediaSourceFactory(data, StreamExtractorsFactory())
            .setLoadErrorHandlingPolicy(policy)
            .createMediaSource(item)
    }
    val tracks = FilteringMediaSource(movie, setOf(C.TRACK_TYPE_VIDEO, C.TRACK_TYPE_AUDIO))
    val synced = AudioSyncMediaSource(tracks, audioDelayUs, onFirstTrackPts = onFirstTrackPts)
    // A owns the seek bar, subtitle streams and resume history. Keep both on one player clock.
    return MergingMediaSource(
        /* adjustPeriodTimeOffsets = */ true, /* clipDurations = */ false,
        primary, CheckedEditionSource(synced, durationA, onInvalid)
    )
}
