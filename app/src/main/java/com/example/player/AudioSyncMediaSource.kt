package com.example.player

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.MimeTypes
import androidx.media3.common.StreamKey
import androidx.media3.common.util.UnstableApi
import androidx.media3.decoder.DecoderInputBuffer
import androidx.media3.exoplayer.FormatHolder
import androidx.media3.exoplayer.LoadingInfo
import androidx.media3.exoplayer.SeekParameters
import androidx.media3.exoplayer.source.MediaPeriod
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.SampleStream
import androidx.media3.exoplayer.source.TrackGroupArray
import androidx.media3.exoplayer.source.WrappingMediaSource
import androidx.media3.exoplayer.trackselection.ExoTrackSelection
import androidx.media3.exoplayer.upstream.Allocator

/**
 * Container- and codec-agnostic bidirectional audio-sync [WrappingMediaSource].
 *
 * Shifts `C.TRACK_TYPE_AUDIO` sample timestamps (`buffer.timeUs`) directly at the [SampleStream]
 * boundary before samples enter `MediaCodecAudioRenderer`, `FfmpegAudioRenderer`, or
 * `DefaultAudioSink`:
 *
 * - Works identically on **HLS muxed `.ts` segments**, **HLS demuxed `#EXT-X-MEDIA:TYPE=AUDIO`
 *   separate audio segments (`.ts`, `.aac`, `.m4s`)**, DASH, MKV, MP4, and local files.
 * - Works identically across PCM, AAC, Opus, AC-3, E-AC-3, DTS, TrueHD, HDMI/Bluetooth
 *   passthrough, hardware MediaCodec, and NextLib FFmpeg audio decoders.
 * - Supports full bidirectional offsets (`-10 s` to `+10 s`) with zero PCM ring-buffer RAM
 *   overhead and zero silence injection while keeping video, subtitles, and seekbar locked.
 */
@OptIn(UnstableApi::class)
class AudioSyncMediaSource(
    mediaSource: MediaSource,
    private val audioDelayUsProvider: () -> Long,
    private val subtitleDelayUsProvider: (() -> Long)? = null,
    private val onFirstTrackPts: ((trackType: Int, rawPtsUs: Long) -> Unit)? = null
) : WrappingMediaSource(mediaSource) {

    override fun createPeriod(
        id: MediaSource.MediaPeriodId,
        allocator: Allocator,
        startPositionUs: Long
    ): MediaPeriod {
        val delegatePeriod = mediaSource.createPeriod(id, allocator, startPositionUs)
        return AudioSyncMediaPeriod(
            delegate = delegatePeriod,
            audioDelayUsProvider = audioDelayUsProvider,
            subtitleDelayUsProvider = subtitleDelayUsProvider,
            onFirstTrackPts = onFirstTrackPts
        )
    }

    override fun releasePeriod(mediaPeriod: MediaPeriod) {
        val unwrapped = (mediaPeriod as? AudioSyncMediaPeriod)?.delegate ?: mediaPeriod
        mediaSource.releasePeriod(unwrapped)
    }
}

/**
 * [MediaPeriod] wrapper that intercepts `C.TRACK_TYPE_AUDIO` and (when configured) `C.TRACK_TYPE_TEXT`
 * [SampleStream]s returned by `HlsMediaPeriod`, `DashMediaPeriod`, `ProgressiveMediaPeriod`, or
 * `MergingMediaPeriod` while preserving exact unwrap/rewrap semantics.
 */
@OptIn(UnstableApi::class)
class AudioSyncMediaPeriod(
    val delegate: MediaPeriod,
    private val audioDelayUsProvider: () -> Long,
    private val subtitleDelayUsProvider: (() -> Long)? = null,
    private val onFirstTrackPts: ((trackType: Int, rawPtsUs: Long) -> Unit)? = null
) : MediaPeriod, MediaPeriod.Callback {

    constructor(
        delegate: MediaPeriod,
        audioDelayUsProvider: () -> Long
    ) : this(delegate, audioDelayUsProvider, null, null)

    private var callback: MediaPeriod.Callback? = null

    override fun prepare(callback: MediaPeriod.Callback, positionUs: Long) {
        this.callback = callback
        delegate.prepare(this, positionUs)
    }

    override fun maybeThrowPrepareError() {
        delegate.maybeThrowPrepareError()
    }

    override fun getTrackGroups(): TrackGroupArray = delegate.trackGroups

    override fun getStreamKeys(trackSelections: MutableList<ExoTrackSelection>): MutableList<StreamKey> =
        delegate.getStreamKeys(trackSelections)

    override fun selectTracks(
        selections: Array<out ExoTrackSelection?>,
        mayRetainStreamFlags: BooleanArray,
        streams: Array<SampleStream?>,
        streamResetFlags: BooleanArray,
        positionUs: Long
    ): Long {
        val childStreams = arrayOfNulls<SampleStream>(streams.size)
        for (i in streams.indices) {
            childStreams[i] = unwrapStream(streams[i])
        }

        val resultPositionUs = delegate.selectTracks(
            selections,
            mayRetainStreamFlags,
            childStreams,
            streamResetFlags,
            positionUs
        )

        for (i in streams.indices) {
            val childStream = childStreams[i]
            val selection = selections.getOrNull(i)
            val prevStream = streams[i]
            streams[i] = when {
                childStream == null -> null
                isAudioSelection(selection) -> {
                    val existing = prevStream as? AudioOffsetSampleStream
                    if (existing != null && existing.delegate === childStream) {
                        existing
                    } else {
                        AudioOffsetSampleStream(
                            delegate = childStream,
                            audioDelayUsProvider = audioDelayUsProvider,
                            onFirstRawPtsUs = onFirstTrackPts?.let { cb -> { pts -> cb(1, pts) } }
                        )
                    }
                }
                isTextSelection(selection) && subtitleDelayUsProvider != null -> {
                    val existing = prevStream as? SubtitleOffsetSampleStream
                    if (existing != null && existing.delegate === childStream) {
                        existing
                    } else {
                        SubtitleOffsetSampleStream(
                            delegate = childStream,
                            subtitleDelayUsProvider = subtitleDelayUsProvider,
                            onFirstRawPtsUs = onFirstTrackPts?.let { cb -> { pts -> cb(2, pts) } }
                        )
                    }
                }
                isVideoSelection(selection) && onFirstTrackPts != null -> {
                    val existing = prevStream as? FirstPtsObserverSampleStream
                    if (existing != null && existing.delegate === childStream) {
                        existing
                    } else {
                        FirstPtsObserverSampleStream(
                            delegate = childStream,
                            onFirstRawPtsUs = { pts -> onFirstTrackPts.invoke(0, pts) }
                        )
                    }
                }
                else -> childStream
            }
        }
        return resultPositionUs
    }

    override fun discardBuffer(positionUs: Long, toKeyframe: Boolean) {
        val delayUs = audioDelayUsProvider()
        val subDelayUs = subtitleDelayUsProvider?.invoke() ?: 0L
        val maxPosDelay = maxOf(delayUs, subDelayUs, 0L)
        val safePositionUs = if (maxPosDelay > 0L) {
            (positionUs - maxPosDelay).coerceAtLeast(0L)
        } else {
            positionUs
        }
        delegate.discardBuffer(safePositionUs, toKeyframe)
    }

    override fun readDiscontinuity(): Long = delegate.readDiscontinuity()

    override fun seekToUs(positionUs: Long): Long = delegate.seekToUs(positionUs)

    override fun getAdjustedSeekPositionUs(positionUs: Long, seekParameters: SeekParameters): Long =
        delegate.getAdjustedSeekPositionUs(positionUs, seekParameters)

    override fun getBufferedPositionUs(): Long {
        val raw = delegate.bufferedPositionUs
        if (raw == C.TIME_END_OF_SOURCE || raw == C.TIME_UNSET) return raw
        val delayUs = audioDelayUsProvider()
        return if (delayUs < 0L) {
            (raw + delayUs).coerceAtLeast(0L)
        } else {
            raw
        }
    }

    override fun getNextLoadPositionUs(): Long = delegate.nextLoadPositionUs

    override fun continueLoading(loadingInfo: LoadingInfo): Boolean =
        delegate.continueLoading(loadingInfo)

    override fun isLoading(): Boolean = delegate.isLoading

    override fun reevaluateBuffer(positionUs: Long) {
        delegate.reevaluateBuffer(positionUs)
    }

    override fun onPrepared(mediaPeriod: MediaPeriod) {
        callback?.onPrepared(this)
    }

    override fun onContinueLoadingRequested(source: MediaPeriod) {
        callback?.onContinueLoadingRequested(this)
    }

    private fun unwrapStream(stream: SampleStream?): SampleStream? = when (stream) {
        is AudioOffsetSampleStream -> stream.delegate
        is SubtitleOffsetSampleStream -> stream.delegate
        is FirstPtsObserverSampleStream -> stream.delegate
        else -> stream
    }

    companion object {
        internal fun isAudioSelection(selection: ExoTrackSelection?): Boolean {
            if (selection == null) return false
            val group = selection.trackGroup
            if (group.type == C.TRACK_TYPE_AUDIO) return true
            if (group.length <= 0) return false
            val format = runCatching { selection.selectedFormat }.getOrNull() ?: group.getFormat(0)
            return MimeTypes.isAudio(format.sampleMimeType) ||
                MimeTypes.isAudio(format.containerMimeType)
        }

        internal fun isTextSelection(selection: ExoTrackSelection?): Boolean {
            if (selection == null) return false
            val group = selection.trackGroup
            if (group.type == C.TRACK_TYPE_TEXT) return true
            if (group.length <= 0) return false
            val format = runCatching { selection.selectedFormat }.getOrNull() ?: group.getFormat(0)
            return MimeTypes.isText(format.sampleMimeType) ||
                format.sampleMimeType == MimeTypes.APPLICATION_VOBSUB ||
                format.sampleMimeType == MimeTypes.APPLICATION_PGS ||
                format.sampleMimeType == MimeTypes.APPLICATION_SUBRIP ||
                format.sampleMimeType == MimeTypes.APPLICATION_TTML ||
                format.sampleMimeType == MimeTypes.APPLICATION_DVBSUBS
        }

        internal fun isVideoSelection(selection: ExoTrackSelection?): Boolean {
            if (selection == null) return false
            val group = selection.trackGroup
            if (group.type == C.TRACK_TYPE_VIDEO) return true
            if (group.length <= 0) return false
            val format = runCatching { selection.selectedFormat }.getOrNull() ?: group.getFormat(0)
            return MimeTypes.isVideo(format.sampleMimeType)
        }
    }
}

/**
 * [SampleStream] wrapper for `C.TRACK_TYPE_AUDIO` that shifts incoming sample presentation
 * timestamps by `audioDelayUsProvider()`:
 *
 * - Positive delay (`+D`): stamps original sample `t` as `t + D` so audio plays `D` later
 *   relative to video and subtitles.
 * - Negative delay (`-D`): stamps original sample `t` as `t - D` so audio plays `D` earlier
 *   relative to video and subtitles, cleanly dropping any leading samples with `t - D < 0`
 *   so hardware MediaCodec decoders never receive negative `presentationTimeUs`.
 */
@OptIn(UnstableApi::class)
class AudioOffsetSampleStream(
    val delegate: SampleStream,
    private val audioDelayUsProvider: () -> Long,
    private val onFirstRawPtsUs: ((Long) -> Unit)? = null
) : SampleStream {

    constructor(
        delegate: SampleStream,
        audioDelayUsProvider: () -> Long
    ) : this(delegate, audioDelayUsProvider, null)

    private var observedFirstPts = false

    override fun isReady(): Boolean = delegate.isReady()

    override fun maybeThrowError() {
        delegate.maybeThrowError()
    }

    override fun readData(
        formatHolder: FormatHolder,
        buffer: DecoderInputBuffer,
        readFlags: Int
    ): Int {
        val delayUs = audioDelayUsProvider()
        val isPeek = (readFlags and SampleStream.FLAG_PEEK) != 0
        while (true) {
            val result = delegate.readData(formatHolder, buffer, readFlags)
            if (result != C.RESULT_BUFFER_READ || buffer.isEndOfStream) {
                return result
            }
            if (!observedFirstPts && !isPeek && buffer.timeUs >= 0L) {
                observedFirstPts = true
                onFirstRawPtsUs?.invoke(buffer.timeUs)
            }
            if (delayUs == 0L) {
                return result
            }
            val shiftedTimeUs = buffer.timeUs + delayUs
            if (shiftedTimeUs < 0L && !isPeek) {
                buffer.clear()
                continue
            }
            buffer.timeUs = shiftedTimeUs.coerceAtLeast(0L)
            return result
        }
    }

    override fun skipData(positionUs: Long): Int {
        val delayUs = audioDelayUsProvider()
        val adjustedPositionUs = (positionUs - delayUs).coerceAtLeast(0L)
        return delegate.skipData(adjustedPositionUs)
    }
}

/**
 * [SampleStream] wrapper for embedded `C.TRACK_TYPE_TEXT` subtitles (MKV VobSub/PGS/SRT/ASS,
 * MP4 tx3g, HLS WebVTT) that shifts cue packet timestamps by `subtitleDelayUsProvider()` so
 * embedded subtitles can be synced in real time just like external `.srt`/`.vtt` files.
 */
@OptIn(UnstableApi::class)
class SubtitleOffsetSampleStream(
    val delegate: SampleStream,
    private val subtitleDelayUsProvider: () -> Long,
    private val onFirstRawPtsUs: ((Long) -> Unit)? = null
) : SampleStream {

    private var observedFirstPts = false

    override fun isReady(): Boolean = delegate.isReady()

    override fun maybeThrowError() {
        delegate.maybeThrowError()
    }

    override fun readData(
        formatHolder: FormatHolder,
        buffer: DecoderInputBuffer,
        readFlags: Int
    ): Int {
        val delayUs = subtitleDelayUsProvider()
        val isPeek = (readFlags and SampleStream.FLAG_PEEK) != 0
        while (true) {
            val result = delegate.readData(formatHolder, buffer, readFlags)
            if (result != C.RESULT_BUFFER_READ || buffer.isEndOfStream) {
                return result
            }
            if (!observedFirstPts && !isPeek && buffer.timeUs >= 0L) {
                observedFirstPts = true
                onFirstRawPtsUs?.invoke(buffer.timeUs)
            }
            if (delayUs == 0L) {
                return result
            }
            val shiftedTimeUs = buffer.timeUs + delayUs
            if (shiftedTimeUs < 0L && !isPeek) {
                buffer.clear()
                continue
            }
            buffer.timeUs = shiftedTimeUs.coerceAtLeast(0L)
            return result
        }
    }

    override fun skipData(positionUs: Long): Int {
        val delayUs = subtitleDelayUsProvider()
        val adjustedPositionUs = (positionUs - delayUs).coerceAtLeast(0L)
        return delegate.skipData(adjustedPositionUs)
    }
}

/**
 * Lightweight pass-through [SampleStream] observer that captures the very first video frame PTS
 * once per period without touching any buffer timestamps.
 */
@OptIn(UnstableApi::class)
private class FirstPtsObserverSampleStream(
    val delegate: SampleStream,
    private val onFirstRawPtsUs: (Long) -> Unit
) : SampleStream {

    private var observed = false

    override fun isReady(): Boolean = delegate.isReady()

    override fun maybeThrowError() {
        delegate.maybeThrowError()
    }

    override fun readData(
        formatHolder: FormatHolder,
        buffer: DecoderInputBuffer,
        readFlags: Int
    ): Int {
        val result = delegate.readData(formatHolder, buffer, readFlags)
        if (!observed && result == C.RESULT_BUFFER_READ && !buffer.isEndOfStream &&
            (readFlags and SampleStream.FLAG_PEEK) == 0 && buffer.timeUs >= 0L
        ) {
            observed = true
            onFirstRawPtsUs(buffer.timeUs)
        }
        return result
    }

    override fun skipData(positionUs: Long): Int = delegate.skipData(positionUs)
}
