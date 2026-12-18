package com.example.ui.player

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Bedtime
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ClosedCaptionDisabled
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.HighQuality
import androidx.compose.material.icons.rounded.OpenWith
import androidx.compose.material.icons.rounded.RadioButtonUnchecked
import androidx.compose.material.icons.rounded.Subtitles
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.VerticalDivider
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.model.TrackOption
import com.example.player.AudioDelayMath
import com.example.player.EditionMixState
import com.example.ui.components.formatDuration
import com.example.ui.components.tvFocusHighlight
import com.example.ui.components.tvSheetScrollBoundary
import com.example.ui.theme.CinemaAmber
import com.example.ui.theme.JetBrainsMonoFamily
import com.example.ui.theme.ObsidianOutline
import com.example.ui.theme.ObsidianSurface
import com.example.ui.theme.ObsidianSurfaceHigh
import com.example.ui.theme.StreamCyan
import com.example.ui.theme.SubtitleEmerald
import kotlinx.coroutines.delay

/**
 * Dedicated Netflix-style side-by-side Audio, Subtitles & Video Resolution picker sheet.
 *
 * - Opens in one tap from the combined bottom-bar pill (`EN · CC · 1080p`).
 * - Left column stacks Audio (tracks + Night/Sync) above Subtitles (Off + tracks + Import & Style);
 *   right column hosts Video Resolution (Auto ABR + explicit qualities).
 * - Links cleanly to the full Subtitle Settings sheet (for .srt/URL import, dual subs, offset,
 *   and styling) and full Playback & Tracks sheet (for CDN, decoder, sleep timer, A-B loop).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AudioQualitySheet(
    audioTracks: List<TrackOption>,
    videoTracks: List<TrackOption>,
    videoHeight: Int,
    subtitleTracks: List<TrackOption> = emptyList(),
    subtitlesDisabled: Boolean = true,
    subtitleOffsetMs: Long = 0L,
    hasSecondarySubtitle: Boolean = false,
    hasCustomSubtitlePlacement: Boolean = false,
    isExternalAudioActive: Boolean = false,
    audioDelayMs: Long = 0L,
    nightModeAudioEnabled: Boolean = false,
    editionMix: EditionMixState = EditionMixState(),
    onMixEditions: (() -> Unit)? = null,
    onSelectAudioTrack: (TrackOption) -> Unit,
    onSelectSubtitleTrack: (TrackOption) -> Unit = {},
    onDisableSubtitles: () -> Unit = {},
    onOpenSubtitleSettings: () -> Unit = {},
    onOpenSubtitlePositionBar: (() -> Unit)? = null,
    onSelectVideoTrack: (TrackOption?) -> Unit,
    onToggleNightModeAudio: (Boolean) -> Unit = {},
    onOpenMoreSettings: () -> Unit,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val firstFocusRequester = remember { FocusRequester() }

    // After adding B, return the remote to the selected audio rather than leaving it
    // on the footer button, which has just changed from Mix editions to Remove B.
    LaunchedEffect(editionMix.titleB, editionMix.loading, editionMix.pastB, audioTracks.isEmpty()) {
        if (editionMix.loading || audioTracks.isEmpty()) return@LaunchedEffect
        delay(100L)
        runCatching { firstFocusRequester.requestFocus() }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        sheetMaxWidth = 760.dp,
        containerColor = ObsidianSurface,
        contentColor = MaterialTheme.colorScheme.onSurface
    ) {
        AudioQualitySheetContent(
            audioTracks = audioTracks,
            videoTracks = videoTracks,
            videoHeight = videoHeight,
            subtitleTracks = subtitleTracks,
            subtitlesDisabled = subtitlesDisabled,
            subtitleOffsetMs = subtitleOffsetMs,
            hasSecondarySubtitle = hasSecondarySubtitle,
            hasCustomSubtitlePlacement = hasCustomSubtitlePlacement,
            isExternalAudioActive = isExternalAudioActive,
            audioDelayMs = audioDelayMs,
            nightModeAudioEnabled = nightModeAudioEnabled,
            editionMix = editionMix,
            onMixEditions = onMixEditions,
            firstFocusRequester = firstFocusRequester,
            onSelectAudioTrack = onSelectAudioTrack,
            onSelectSubtitleTrack = onSelectSubtitleTrack,
            onDisableSubtitles = onDisableSubtitles,
            onOpenSubtitleSettings = onOpenSubtitleSettings,
            onOpenSubtitlePositionBar = onOpenSubtitlePositionBar,
            onSelectVideoTrack = onSelectVideoTrack,
            onToggleNightModeAudio = onToggleNightModeAudio,
            onOpenMoreSettings = onOpenMoreSettings,
            onDismiss = onDismiss
        )
    }
}

@Composable
internal fun AudioQualitySheetContent(
    audioTracks: List<TrackOption>,
    videoTracks: List<TrackOption>,
    videoHeight: Int,
    subtitleTracks: List<TrackOption> = emptyList(),
    subtitlesDisabled: Boolean = true,
    subtitleOffsetMs: Long = 0L,
    hasSecondarySubtitle: Boolean = false,
    hasCustomSubtitlePlacement: Boolean = false,
    isExternalAudioActive: Boolean = false,
    audioDelayMs: Long = 0L,
    nightModeAudioEnabled: Boolean = false,
    editionMix: EditionMixState = EditionMixState(),
    onMixEditions: (() -> Unit)? = null,
    firstFocusRequester: FocusRequester = remember { FocusRequester() },
    onSelectAudioTrack: (TrackOption) -> Unit,
    onSelectSubtitleTrack: (TrackOption) -> Unit = {},
    onDisableSubtitles: () -> Unit = {},
    onOpenSubtitleSettings: () -> Unit = {},
    onOpenSubtitlePositionBar: (() -> Unit)? = null,
    onSelectVideoTrack: (TrackOption?) -> Unit,
    onToggleNightModeAudio: (Boolean) -> Unit = {},
    onOpenMoreSettings: () -> Unit,
    onDismiss: () -> Unit
) {
    val activeSubtitle = subtitleTracks.firstOrNull { !subtitlesDisabled && it.isSelected }
    val hasActiveSubtitles = activeSubtitle != null || hasSecondarySubtitle
    val summary = remember(
        audioTracks,
        videoTracks,
        videoHeight,
        isExternalAudioActive,
        audioDelayMs,
        nightModeAudioEnabled,
        hasActiveSubtitles,
        activeSubtitle?.edition
    ) {
        AudioQualityBadgeFormatter.format(
            audioTracks = audioTracks,
            videoTracks = videoTracks,
            videoHeight = videoHeight,
            isExternalAudioActive = isExternalAudioActive,
            audioDelayMs = audioDelayMs,
            nightModeAudioEnabled = nightModeAudioEnabled,
            hasActiveSubtitles = hasActiveSubtitles,
            subtitleEdition = activeSubtitle?.edition
        )
    }
    val resolutionHeadline = remember(videoHeight, videoTracks) {
        AudioQualityBadgeFormatter.formatResolutionHeadline(videoHeight, videoTracks)
    }

    Column(
        modifier = Modifier
            .tvSheetScrollBoundary()
            .fillMaxWidth()
            .padding(horizontal = 20.dp)
            .padding(bottom = 22.dp)
            .testTag("audio_quality_sheet"),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        // Header row: Combined icon + title + live active summary pill + close button
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.weight(1f)
            ) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = CinemaAmber.copy(alpha = 0.16f),
                    border = BorderStroke(1.dp, CinemaAmber.copy(alpha = 0.45f))
                ) {
                    CombinedAudioQualityIcon(
                        tint = Color.White,
                        accentTint = CinemaAmber,
                        iconSize = 18.dp,
                        modifier = Modifier.padding(horizontal = 9.dp, vertical = 7.dp)
                    )
                }
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = stringResource(R.string.audio_quality_sheet_title),
                        style = MaterialTheme.typography.titleLarge,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = summary.combinedLabel,
                        fontFamily = JetBrainsMonoFamily,
                        style = MaterialTheme.typography.labelMedium,
                        color = when {
                            summary.hasActiveOverride -> CinemaAmber
                            summary.hasActiveSubtitles -> SubtitleEmerald
                            else -> StreamCyan
                        }
                    )
                }
            }

            IconButton(
                onClick = onDismiss,
                modifier = Modifier
                    .tvFocusHighlight(shape = CircleShape)
                    .testTag("audio_quality_close_button")
            ) {
                Icon(
                    imageVector = Icons.Rounded.Close,
                    contentDescription = "Close",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        HorizontalDivider(color = ObsidianOutline)

        val editionStatus = when {
            editionMix.error != null -> editionMix.error
            editionMix.loading -> "Checking edition B…"
            editionMix.pastB -> "B ended. Rewind to use B again."
            editionMix.tailStartMs != null -> "B ends at ${formatDuration(editionMix.tailStartMs)} · ${editionMix.titleB}"
            editionMix.titleB != null -> "B · ${editionMix.titleB}"
            else -> null
        }
        if (editionStatus != null) {
            Text(
                editionStatus,
                color = if (editionMix.error == null) StreamCyan else MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.bodySmall,
                maxLines = if (editionMix.error == null) 1 else 2,
                overflow = TextOverflow.Ellipsis
            )
        }

        // Responsive 2-column side-by-side layout (flexes cleanly within short landscape phones
        // so the header & footer stay pinned while Audio and Resolution columns scroll independently)
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f, fill = false)
        ) {
            val useSideBySide = maxWidth >= 340.dp || (editionMix.titleB != null && maxWidth >= 308.dp)
            val boundedColumnHeight = if (maxHeight < 340.dp) maxHeight else 340.dp

            if (useSideBySide) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = boundedColumnHeight),
                    horizontalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .verticalScroll(rememberScrollState())
                            .testTag("audio_quality_audio_column"),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        AudioTracksColumnContent(
                            audioTracks = audioTracks,
                            isExternalAudioActive = isExternalAudioActive,
                            audioDelayMs = audioDelayMs,
                            nightModeAudioEnabled = nightModeAudioEnabled,
                            firstFocusRequester = firstFocusRequester,
                            onSelectAudioTrack = onSelectAudioTrack,
                            onToggleNightModeAudio = onToggleNightModeAudio,
                            onOpenMoreSettings = onOpenMoreSettings
                        )

                        HorizontalDivider(
                            modifier = Modifier.padding(vertical = 4.dp),
                            color = ObsidianOutline.copy(alpha = 0.7f)
                        )

                        SubtitlesSectionContent(
                            subtitleTracks = subtitleTracks,
                            subtitlesDisabled = subtitlesDisabled,
                            subtitleOffsetMs = subtitleOffsetMs,
                            hasSecondarySubtitle = hasSecondarySubtitle,
                            hasCustomSubtitlePlacement = hasCustomSubtitlePlacement,
                            onSelectSubtitleTrack = onSelectSubtitleTrack,
                            onDisableSubtitles = onDisableSubtitles,
                            onOpenSubtitleSettings = onOpenSubtitleSettings,
                            onOpenSubtitlePositionBar = onOpenSubtitlePositionBar
                        )
                    }

                    VerticalDivider(
                        modifier = Modifier.heightIn(min = minOf(120.dp, boundedColumnHeight), max = boundedColumnHeight),
                        color = ObsidianOutline
                    )

                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .verticalScroll(rememberScrollState())
                            .testTag("audio_quality_resolution_column"),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        VideoResolutionColumnContent(
                            videoTracks = videoTracks,
                            videoHeight = videoHeight,
                            resolutionHeadline = resolutionHeadline,
                            onSelectVideoTrack = onSelectVideoTrack
                        )
                    }
                }
            } else {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = boundedColumnHeight)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    Column(
                        modifier = Modifier.testTag("audio_quality_audio_column"),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        AudioTracksColumnContent(
                            audioTracks = audioTracks,
                            isExternalAudioActive = isExternalAudioActive,
                            audioDelayMs = audioDelayMs,
                            nightModeAudioEnabled = nightModeAudioEnabled,
                            firstFocusRequester = firstFocusRequester,
                            onSelectAudioTrack = onSelectAudioTrack,
                            onToggleNightModeAudio = onToggleNightModeAudio,
                            onOpenMoreSettings = onOpenMoreSettings
                        )

                        HorizontalDivider(
                            modifier = Modifier.padding(vertical = 4.dp),
                            color = ObsidianOutline.copy(alpha = 0.7f)
                        )

                        SubtitlesSectionContent(
                            subtitleTracks = subtitleTracks,
                            subtitlesDisabled = subtitlesDisabled,
                            subtitleOffsetMs = subtitleOffsetMs,
                            hasSecondarySubtitle = hasSecondarySubtitle,
                            hasCustomSubtitlePlacement = hasCustomSubtitlePlacement,
                            onSelectSubtitleTrack = onSelectSubtitleTrack,
                            onDisableSubtitles = onDisableSubtitles,
                            onOpenSubtitleSettings = onOpenSubtitleSettings,
                            onOpenSubtitlePositionBar = onOpenSubtitlePositionBar
                        )
                    }
                    HorizontalDivider(color = ObsidianOutline)
                    Column(
                        modifier = Modifier.testTag("audio_quality_resolution_column"),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        VideoResolutionColumnContent(
                            videoTracks = videoTracks,
                            videoHeight = videoHeight,
                            resolutionHeadline = resolutionHeadline,
                            onSelectVideoTrack = onSelectVideoTrack
                        )
                    }
                }
            }
        }

        HorizontalDivider(color = ObsidianOutline)

        // Footer: Quick link to full Playback & Tracks settings (CDN, Decoder, Sleep Timer, A-B Loop, etc.)
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = if (onMixEditions == null) Arrangement.End else Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (onMixEditions != null) {
                OutlinedButton(
                    onClick = onMixEditions,
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, StreamCyan),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                    modifier = Modifier.tvFocusHighlight(RoundedCornerShape(12.dp)).testTag("mix_editions")
                ) {
                    Text(if (editionMix.titleB == null) "Mix editions" else "Remove B", color = StreamCyan, maxLines = 1)
                }
            }
            // Several dubs can push every caption row below the fold. Keep a direct
            // route to the same A/B tracks and Off visible on both touch and D-pad.
            if (editionMix.titleB != null) {
                OutlinedButton(
                    onClick = onOpenSubtitleSettings,
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, SubtitleEmerald),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                    modifier = Modifier.tvFocusHighlight(RoundedCornerShape(12.dp)).testTag("mix_subtitles")
                ) {
                    Icon(Icons.Rounded.Subtitles, contentDescription = null, tint = SubtitleEmerald, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(R.string.audio_quality_subtitles_section), color = SubtitleEmerald, maxLines = 1)
                }
            }
            OutlinedButton(
                onClick = onOpenMoreSettings,
                shape = RoundedCornerShape(12.dp),
                border = BorderStroke(1.dp, ObsidianOutline),
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .tvFocusHighlight(shape = RoundedCornerShape(12.dp))
                    .testTag("audio_quality_more_settings_button")
            ) {
                Icon(
                    imageVector = Icons.Rounded.Tune,
                    contentDescription = null,
                    tint = CinemaAmber,
                    modifier = Modifier.size(16.dp)
                )
                Spacer(Modifier.width(7.dp))
                Text(
                    text = when {
                        editionMix.titleB != null -> "More"
                        onMixEditions != null -> "More settings"
                        else -> stringResource(R.string.audio_quality_more_settings)
                    },
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurface
                )
            }
        }
    }
}

@Composable
private fun AudioTracksColumnContent(
    audioTracks: List<TrackOption>,
    isExternalAudioActive: Boolean,
    audioDelayMs: Long,
    nightModeAudioEnabled: Boolean,
    firstFocusRequester: FocusRequester,
    onSelectAudioTrack: (TrackOption) -> Unit,
    onToggleNightModeAudio: (Boolean) -> Unit,
    onOpenMoreSettings: () -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Icon(
                imageVector = Icons.Rounded.GraphicEq,
                contentDescription = null,
                tint = CinemaAmber,
                modifier = Modifier.size(16.dp)
            )
            Text(
                text = stringResource(R.string.audio_quality_audio_column),
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface
            )
        }
        if (audioTracks.isNotEmpty()) {
            Text(
                text = "${audioTracks.size}",
                fontFamily = JetBrainsMonoFamily,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }

    if (audioTracks.isEmpty()) {
        Surface(
            shape = RoundedCornerShape(12.dp),
            color = ObsidianSurfaceHigh,
            border = BorderStroke(1.dp, ObsidianOutline),
            modifier = Modifier.fillMaxWidth()
        ) {
            Text(
                text = "Default stream audio active",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 12.dp)
            )
        }
    } else {
        audioTracks.forEachIndexed { idx, track ->
            val requestFocusHere = track.isSelected || (idx == 0 && audioTracks.none { it.isSelected })
            AudioQualityPickerRow(
                title = track.label,
                subtitle = buildString {
                    if (track.detail.isNotBlank()) {
                        append(track.detail)
                    } else if (!track.language.isNullOrBlank()) {
                        append(track.language.uppercase())
                    }
                },
                isSelected = track.isSelected,
                badgeText = if (track.isExternal) "EXT" else null,
                accentColor = if (track.isExternal) SubtitleEmerald else CinemaAmber,
                focusRequester = if (requestFocusHere) firstFocusRequester else null,
                testTag = "audio_quality_audio_row_$idx",
                onClick = { onSelectAudioTrack(track) }
            )
        }
    }

    Spacer(Modifier.height(2.dp))

    // Quick audio utility chips (Night Mode & Sync status)
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        val nightAccent = if (nightModeAudioEnabled) StreamCyan else MaterialTheme.colorScheme.onSurfaceVariant
        Surface(
            onClick = { onToggleNightModeAudio(!nightModeAudioEnabled) },
            shape = RoundedCornerShape(10.dp),
            color = if (nightModeAudioEnabled) StreamCyan.copy(alpha = 0.18f) else ObsidianSurfaceHigh,
            border = BorderStroke(1.dp, if (nightModeAudioEnabled) StreamCyan else ObsidianOutline),
            modifier = Modifier
                .weight(1f)
                .minimumInteractiveComponentSize()
                .tvFocusHighlight(shape = RoundedCornerShape(10.dp))
                .testTag("audio_quality_night_mode_toggle")
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center
            ) {
                Icon(
                    imageVector = Icons.Rounded.Bedtime,
                    contentDescription = null,
                    tint = nightAccent,
                    modifier = Modifier.size(14.dp)
                )
                Spacer(Modifier.width(4.dp))
                Text(
                    text = if (nightModeAudioEnabled) "Night ON" else "Night",
                    style = MaterialTheme.typography.labelSmall,
                    color = if (nightModeAudioEnabled) StreamCyan else MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }

        val syncActive = audioDelayMs != 0L || isExternalAudioActive
        val syncLabel = if (audioDelayMs != 0L) {
            AudioDelayMath.formatDelayLabel(audioDelayMs)
        } else {
            "Sync"
        }
        Surface(
            onClick = onOpenMoreSettings,
            shape = RoundedCornerShape(10.dp),
            color = if (syncActive) CinemaAmber.copy(alpha = 0.16f) else ObsidianSurfaceHigh,
            border = BorderStroke(1.dp, if (syncActive) CinemaAmber.copy(alpha = 0.65f) else ObsidianOutline),
            modifier = Modifier
                .weight(1f)
                .minimumInteractiveComponentSize()
                .tvFocusHighlight(shape = RoundedCornerShape(10.dp))
                .testTag("audio_quality_sync_shortcut")
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center
            ) {
                Icon(
                    imageVector = Icons.Rounded.Sync,
                    contentDescription = null,
                    tint = if (syncActive) CinemaAmber else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(14.dp)
                )
                Spacer(Modifier.width(4.dp))
                Text(
                    text = syncLabel,
                    fontFamily = JetBrainsMonoFamily,
                    style = MaterialTheme.typography.labelSmall,
                    color = if (syncActive) CinemaAmber else MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
private fun SubtitlesSectionContent(
    subtitleTracks: List<TrackOption>,
    subtitlesDisabled: Boolean,
    subtitleOffsetMs: Long,
    hasSecondarySubtitle: Boolean,
    hasCustomSubtitlePlacement: Boolean,
    onSelectSubtitleTrack: (TrackOption) -> Unit,
    onDisableSubtitles: () -> Unit,
    onOpenSubtitleSettings: () -> Unit,
    onOpenSubtitlePositionBar: (() -> Unit)?
) {
    val isOffSelected = subtitlesDisabled || subtitleTracks.none { it.isSelected }
    val hasActiveSubtitles = !isOffSelected || hasSecondarySubtitle

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("audio_quality_subtitles_header"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Icon(
                imageVector = Icons.Rounded.Subtitles,
                contentDescription = null,
                tint = SubtitleEmerald,
                modifier = Modifier.size(16.dp)
            )
            Text(
                text = stringResource(R.string.audio_quality_subtitles_section),
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface
            )
        }
        Text(
            text = if (hasActiveSubtitles) "CC ON" else "OFF",
            fontFamily = JetBrainsMonoFamily,
            style = MaterialTheme.typography.labelSmall,
            color = if (hasActiveSubtitles) SubtitleEmerald else MaterialTheme.colorScheme.onSurfaceVariant
        )
    }

    AudioQualityPickerRow(
        title = stringResource(R.string.subtitle_off),
        subtitle = if (hasSecondarySubtitle) "Keep dual overlay" else "Hide captions",
        isSelected = isOffSelected,
        badgeText = null,
        accentColor = Color(0xFFD2D2DC),
        leadingOffIcon = true,
        focusRequester = null,
        testTag = "audio_quality_subtitle_off",
        onClick = onDisableSubtitles
    )

    if (subtitleTracks.isEmpty()) {
        Surface(
            shape = RoundedCornerShape(12.dp),
            color = ObsidianSurfaceHigh,
            border = BorderStroke(1.dp, ObsidianOutline),
            modifier = Modifier
                .fillMaxWidth()
                .testTag("audio_quality_subtitle_empty_hint")
        ) {
            Text(
                text = stringResource(R.string.audio_quality_subtitle_empty),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)
            )
        }
    } else {
        subtitleTracks.forEachIndexed { idx, track ->
            val trackSelected = !subtitlesDisabled && track.isSelected
            AudioQualityPickerRow(
                title = track.label,
                subtitle = buildString {
                    if (track.detail.isNotBlank()) {
                        append(track.detail)
                    } else if (!track.language.isNullOrBlank()) {
                        append(track.language.uppercase())
                    }
                },
                isSelected = trackSelected,
                badgeText = if (track.isExternal) "EXT" else "EMB",
                accentColor = SubtitleEmerald,
                focusRequester = null,
                testTag = "audio_quality_subtitle_row_$idx",
                onClick = { onSelectSubtitleTrack(track) }
            )
        }
    }

    val hasAdvancedSubState = subtitleOffsetMs != 0L || hasSecondarySubtitle
    val importStyleLabel = buildString {
        append(stringResource(R.string.audio_quality_subtitle_import_style))
        if (hasSecondarySubtitle) {
            append(" · Dual")
        }
        if (subtitleOffsetMs != 0L) {
            append(" · ")
            append(AudioDelayMath.formatDelayLabel(subtitleOffsetMs))
        }
    }
    Surface(
        onClick = onOpenSubtitleSettings,
        shape = RoundedCornerShape(10.dp),
        color = if (hasAdvancedSubState) SubtitleEmerald.copy(alpha = 0.16f) else ObsidianSurfaceHigh,
        border = BorderStroke(
            1.dp,
            if (hasAdvancedSubState) SubtitleEmerald.copy(alpha = 0.70f) else ObsidianOutline
        ),
        modifier = Modifier
            .fillMaxWidth()
            .minimumInteractiveComponentSize()
            .tvFocusHighlight(shape = RoundedCornerShape(10.dp))
            .testTag("audio_quality_subtitle_import_style_button")
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center
        ) {
            Icon(
                imageVector = Icons.Rounded.FolderOpen,
                contentDescription = null,
                tint = SubtitleEmerald,
                modifier = Modifier.size(15.dp)
            )
            Spacer(Modifier.width(6.dp))
            Text(
                text = importStyleLabel,
                style = MaterialTheme.typography.labelMedium,
                color = if (hasAdvancedSubState) SubtitleEmerald else MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }

    if (onOpenSubtitlePositionBar != null) {
        Surface(
            onClick = onOpenSubtitlePositionBar,
            shape = RoundedCornerShape(10.dp),
            color = if (hasCustomSubtitlePlacement) StreamCyan.copy(alpha = 0.16f) else ObsidianSurfaceHigh,
            border = BorderStroke(
                1.dp,
                if (hasCustomSubtitlePlacement) StreamCyan.copy(alpha = 0.72f) else ObsidianOutline
            ),
            modifier = Modifier
                .fillMaxWidth()
                .minimumInteractiveComponentSize()
                .tvFocusHighlight(shape = RoundedCornerShape(10.dp))
                .testTag("audio_quality_subtitle_position_button")
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center
            ) {
                Icon(
                    imageVector = Icons.Rounded.OpenWith,
                    contentDescription = null,
                    tint = StreamCyan,
                    modifier = Modifier.size(15.dp)
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    text = stringResource(R.string.subtitle_position_live_button),
                    style = MaterialTheme.typography.labelMedium,
                    color = if (hasCustomSubtitlePlacement) StreamCyan else MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
private fun VideoResolutionColumnContent(
    videoTracks: List<TrackOption>,
    videoHeight: Int,
    resolutionHeadline: String,
    onSelectVideoTrack: (TrackOption?) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Icon(
                imageVector = Icons.Rounded.HighQuality,
                contentDescription = null,
                tint = StreamCyan,
                modifier = Modifier.size(16.dp)
            )
            Text(
                text = stringResource(R.string.audio_quality_resolution_column),
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface
            )
        }
        Text(
            text = resolutionHeadline,
            fontFamily = JetBrainsMonoFamily,
            style = MaterialTheme.typography.labelSmall,
            color = StreamCyan,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }

    if (videoTracks.none { it.edition != null }) {
        AudioQualityPickerRow(
            title = "Auto (Adaptive)",
            subtitle = if (videoHeight > 0) "Currently ${videoHeight}p · Best for connection" else "Matches available bandwidth",
            isSelected = videoTracks.count { it.isSelected } != 1,
            badgeText = "ABR",
            accentColor = StreamCyan,
            leadingAutoIcon = true,
            focusRequester = null,
            testTag = "audio_quality_video_auto",
            onClick = { onSelectVideoTrack(null) }
        )
    }

    if (videoTracks.isEmpty()) {
        if (videoHeight > 0) {
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = ObsidianSurfaceHigh,
                border = BorderStroke(1.dp, ObsidianOutline),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = "Direct stream · Native ${videoHeight}p source",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)
                )
            }
        }
    } else {
        videoTracks.forEachIndexed { idx, track ->
            val isExplicitlySelected = track.isSelected && videoTracks.count { it.isSelected } == 1
            AudioQualityPickerRow(
                title = track.label,
                subtitle = track.detail,
                isSelected = isExplicitlySelected,
                badgeText = if (track.label.contains("2160") || track.label.contains("4K", ignoreCase = true)) "4K" else null,
                accentColor = if (track.isAuto) StreamCyan else CinemaAmber,
                leadingAutoIcon = track.isAuto,
                focusRequester = null,
                testTag = "audio_quality_video_row_$idx",
                onClick = { onSelectVideoTrack(track) }
            )
        }
    }
}

@Composable
private fun AudioQualityPickerRow(
    title: String,
    subtitle: String,
    isSelected: Boolean,
    badgeText: String?,
    accentColor: Color,
    leadingAutoIcon: Boolean = false,
    leadingOffIcon: Boolean = false,
    focusRequester: FocusRequester?,
    testTag: String,
    onClick: () -> Unit
) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(12.dp),
        color = if (isSelected) accentColor.copy(alpha = 0.15f) else ObsidianSurfaceHigh,
        border = BorderStroke(
            width = if (isSelected) 1.25.dp else 1.dp,
            color = if (isSelected) accentColor else ObsidianOutline
        ),
        modifier = Modifier
            .fillMaxWidth()
            .minimumInteractiveComponentSize()
            .then(if (focusRequester != null) Modifier.focusRequester(focusRequester) else Modifier)
            .tvFocusHighlight(shape = RoundedCornerShape(12.dp))
            .semantics { selected = isSelected }
            .testTag(testTag)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 11.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(9.dp)
        ) {
            Icon(
                imageVector = when {
                    isSelected -> Icons.Rounded.CheckCircle
                    leadingAutoIcon -> Icons.Rounded.AutoAwesome
                    leadingOffIcon -> Icons.Rounded.ClosedCaptionDisabled
                    else -> Icons.Rounded.RadioButtonUnchecked
                },
                contentDescription = null,
                tint = if (isSelected) accentColor else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(18.dp)
            )
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(1.dp)
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall.copy(
                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium
                    ),
                    color = if (isSelected) Color.White else MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (subtitle.isNotBlank()) {
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = if (isSelected) accentColor.copy(alpha = 0.92f) else MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            if (!badgeText.isNullOrBlank()) {
                Surface(
                    shape = RoundedCornerShape(6.dp),
                    color = accentColor.copy(alpha = 0.20f)
                ) {
                    Text(
                        text = badgeText,
                        fontFamily = JetBrainsMonoFamily,
                        style = MaterialTheme.typography.labelSmall,
                        color = accentColor,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                    )
                }
            }
        }
    }
}
