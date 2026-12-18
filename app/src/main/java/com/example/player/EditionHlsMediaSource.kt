package com.example.player

import androidx.annotation.OptIn
import androidx.media3.common.TrackGroup
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.hls.HlsMediaSource
import androidx.media3.exoplayer.source.MediaPeriod
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.SampleStream
import androidx.media3.exoplayer.source.WrappingMediaSource
import androidx.media3.exoplayer.trackselection.ExoTrackSelection
import androidx.media3.exoplayer.upstream.Allocator

/** Apply the rendition handover only to an individual HLS movie, before any sidecar or A/B merge. */
@OptIn(UnstableApi::class)
internal class EditionHlsMediaSource(source: HlsMediaSource) : WrappingMediaSource(source) {
    override fun createPeriod(id: MediaSource.MediaPeriodId, allocator: Allocator, startPositionUs: Long): MediaPeriod =
        EditionHlsPeriod(super.createPeriod(id, allocator, startPositionUs))

    override fun releasePeriod(mediaPeriod: MediaPeriod) = super.releasePeriod((mediaPeriod as EditionHlsPeriod).child)
}

@OptIn(UnstableApi::class)
private class EditionHlsPeriod(val child: MediaPeriod) : MediaPeriod by child {
    private var enabled = emptyList<String>()

    // Media3 lists the main variant first, then audio renditions, then subtitle renditions.
    // A muxed track (including metadata) belongs to its primary group's existing extractor.
    private fun rendition(group: TrackGroup) = group.getFormat(0).primaryTrackGroupId ?: group.id

    override fun prepare(callback: MediaPeriod.Callback, positionUs: Long) {
        child.prepare(object : MediaPeriod.Callback {
            override fun onPrepared(mediaPeriod: MediaPeriod) {
                val groups = child.trackGroups
                // HlsMediaPeriod enables all wrappers during preparation, even before the first pick.
                enabled = List(groups.length) { rendition(groups[it]) }
                callback.onPrepared(this@EditionHlsPeriod)
            }

            override fun onContinueLoadingRequested(source: MediaPeriod) =
                callback.onContinueLoadingRequested(this@EditionHlsPeriod)
        }, positionUs)
    }

    override fun selectTracks(
        selections: Array<out ExoTrackSelection?>,
        mayRetainStreamFlags: BooleanArray,
        streams: Array<SampleStream?>,
        streamResetFlags: BooleanArray,
        positionUs: Long
    ): Long {
        val next = selections.mapNotNull { it?.trackGroup }.sortedBy(child.trackGroups::indexOf).map(::rendition)
        val first = next.firstOrNull()
        if (first != null && first != enabled.firstOrNull() && first in enabled) {
            // Media3 1.11.1 resets the shared timestamp adjuster when its first enabled wrapper
            // changes. A promoted wrapper can keep its old extractor or an in-flight WebVTT wait.
            // Release this child's streams once so the new clock owner starts at positionUs with
            // the new adjuster. Merely setting mayRetain=false doesn't clear HLS chunk queues.
            child.selectTracks(arrayOfNulls(streams.size), BooleanArray(streams.size), streams,
                BooleanArray(streams.size), positionUs)
        }
        enabled = next
        return child.selectTracks(selections, mayRetainStreamFlags, streams, streamResetFlags, positionUs)
    }
}
