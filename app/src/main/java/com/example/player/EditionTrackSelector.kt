package com.example.player

import android.content.Context
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.TrackGroup
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.RendererCapabilities
import androidx.media3.exoplayer.trackselection.DefaultTrackSelector
import androidx.media3.exoplayer.trackselection.ExoTrackSelection
import com.example.model.Edition
import com.example.model.EditionSource
import com.example.model.ExternalAudioTrack
import com.example.model.TrackOption

/** Only inspect the outer merge. A may itself contain external audio or subtitles. */
internal fun editionOf(mergedGroupId: String): Edition =
    if (mergedGroupId.startsWith("1:")) Edition.B else Edition.A

/** Group order changes with renderer capabilities. A language alone is not a track ID. */
internal data class EditionTrack(
    val edition: Edition,
    val groupId: String,
    val formatId: String,
    val index: Int,
    val language: String?,
    val label: String?,
    val mime: String?,
    val height: Int
) {
    val externalAudioId: String? get() = ExternalAudioTrack.extractAudioId(formatId)

    companion object {
        @OptIn(UnstableApi::class)
        fun from(group: TrackGroup, index: Int, mixed: Boolean): EditionTrack {
            val format = group.getFormat(index)
            // A may gain or lose an inner sidecar merge during a session. Its original
            // embedded tracks are always child 0 and must still match after that change.
            val edition = if (mixed) editionOf(group.id) else Edition.A
            fun childId(id: String): String {
                val child = if (mixed) id.substringAfter(':') else id
                return if (edition == Edition.A) child.removePrefix("0:") else child
            }
            return EditionTrack(
                edition,
                childId(group.id), childId(format.id.orEmpty()), index,
                format.language, format.label, format.sampleMimeType, format.height
            )
        }
    }
}

/** A null video means Auto *within* [videoEdition]. A null audio follows A's normal defaults. */
internal data class EditionPicks(
    val videoEdition: Edition = Edition.A,
    val video: EditionTrack? = null,
    val audio: EditionTrack? = null,
    val text: EditionTrack? = null,
    val mixed: Boolean = true,
    val pastB: Boolean = false
) {
    fun primaryOnly(previous: EditionPicks) = EditionPicks(
        video = if (videoEdition == Edition.A) video else previous.video,
        audio = if (audio?.edition == Edition.B) previous.audio else audio,
        text = text,
        mixed = false
    )
}

/** Preserve the user's mix across B's end, including independent changes to A's tracks.
 * In A's tail the merge is still attached, so track IDs retain the outer 0: prefix. */
internal data class EditionSession(
    val secondary: EditionSource,
    val durationA: Long,
    val requested: EditionPicks,
    val primary: EditionPicks = requested.copy(mixed = false),
    val durationB: Long? = null
) {
    val tailStartMs: Long? get() = durationB?.takeIf { it > 0 && it < durationA }

    fun isPastB(positionMs: Long) = tailStartMs?.let { positionMs >= it } == true

    fun picksAt(positionMs: Long) = if (isPastB(positionMs)) {
        primary.copy(mixed = true, pastB = true)
    } else requested

    fun select(picks: EditionPicks) = copy(requested = picks, primary = picks.primaryOnly(primary))
}

/**
 * Keep all playable tracks visible to Media3. Scope only the selector's scoring pass, so
 * Auto uses the existing HDR, bandwidth, codec and TV limits and cannot jump editions.
 * Resolve explicit picks before the first buffer, including after re-preparation.
 */
@OptIn(UnstableApi::class)
internal class EditionTrackSelector(context: Context, factory: ExoTrackSelection.Factory) :
    DefaultTrackSelector(context, factory) {

    @Volatile var picks: EditionPicks? = null
        private set

    fun updatePicks(value: EditionPicks?, reselect: Boolean = true) {
        if (picks == value) return
        picks = value
        if (reselect) invalidate(null)
    }

    override fun selectAllTracks(
        definitions: Array<ExoTrackSelection.Definition?>,
        mappedTrackInfo: MappedTrackInfo,
        rendererFormatSupports: Array<Array<IntArray>>,
        rendererMixedMimeTypeAdaptationSupports: IntArray,
        params: Parameters
    ) {
        val requested = picks
        val supports = if (requested == null) rendererFormatSupports else {
            val scoped = Array(rendererFormatSupports.size) { rendererFormatSupports[it].clone() }
            fun select(type: Int, source: Edition, fixed: EditionTrack?) {
                if (!requested.mixed && fixed == null) return
                val renderers = definitions.indices.filter { mappedTrackInfo.getRendererType(it) == type }
                if (renderers.any { definitions[it] != null }) return
                var playable = false
                for (r in renderers) {
                    val groups = mappedTrackInfo.getTrackGroups(r)
                    for (g in 0 until groups.length) {
                        val group = groups[g]
                        if (requested.mixed && editionOf(group.id) != source) continue
                        for (i in 0 until group.length) {
                            if (RendererCapabilities.getFormatSupport(scoped[r][g][i]) != C.FORMAT_HANDLED) continue
                            playable = true
                            if (fixed != null && fixed == EditionTrack.from(group, i, requested.mixed)) {
                                definitions[r] = ExoTrackSelection.Definition(group, i)
                                return
                            }
                        }
                    }
                }
                // A silent movie can borrow B's audio only while B still has samples.
                if (!requested.mixed || (!playable && !requested.pastB)) return
                for (r in renderers) {
                    val groups = mappedTrackInfo.getTrackGroups(r)
                    for (g in 0 until groups.length) {
                        if (editionOf(groups[g].id) != source) scoped[r][g] = IntArray(groups[g].length)
                    }
                }
            }
            select(C.TRACK_TYPE_AUDIO, requested.audio?.edition ?: Edition.A, requested.audio)
            select(C.TRACK_TYPE_VIDEO, requested.videoEdition, requested.video)
            requested.text?.let { select(C.TRACK_TYPE_TEXT, Edition.A, it) }
            scoped
        }
        super.selectAllTracks(definitions, mappedTrackInfo, supports, rendererMixedMimeTypeAdaptationSupports, params)
    }
}

/** One Auto choice per ladder. Keep actual qualities individually selectable, even at equal heights. */
internal fun editionVideoOptions(tracks: List<TrackOption>, picks: EditionPicks): List<TrackOption> =
    Edition.entries.flatMap { edition ->
        val variants = tracks.filter { it.edition == edition }
        if (variants.size < 2) return@flatMap variants
        val auto = picks.video == null && picks.videoEdition == edition && variants.any { it.isSelected }
        val adaptive = TrackOption(
            id = "auto-$edition", groupIndex = -1, trackIndex = -1, label = "$edition · Auto",
            detail = "Adaptive quality", language = null, isSelected = auto, edition = edition, isAuto = true
        )
        listOf(adaptive) + if (auto) variants.map { it.copy(isSelected = false) } else variants
    }
