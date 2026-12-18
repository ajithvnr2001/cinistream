package com.example.ui.player

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ClosedCaptionDisabled
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.RadioButtonUnchecked
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.material.icons.automirrored.rounded.FormatAlignLeft
import androidx.compose.material.icons.automirrored.rounded.FormatAlignRight
import androidx.compose.material.icons.rounded.FormatAlignCenter
import androidx.compose.material.icons.rounded.OpenWith
import androidx.compose.material.icons.rounded.Translate
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import com.example.R
import com.example.model.SubtitleAppearance
import com.example.model.SubtitleBgPreset
import com.example.model.SubtitleColorPreset
import com.example.model.SubtitleHorizontalAlign
import com.example.model.SubtitlePositionPreset
import com.example.model.SubtitleTextSize
import com.example.model.TrackOption
import com.example.player.AudioDelayMath
import com.example.player.AutoSyncSnapshot
import com.example.player.SubtitlePlacementEngine
import com.example.player.SyncTimeUnit
import com.example.ui.components.SubtitlePillBadge
import com.example.ui.components.tvFocusHighlight
import com.example.ui.theme.CinemaAmber
import com.example.ui.theme.JetBrainsMonoFamily
import com.example.ui.theme.ObsidianCanvas
import com.example.ui.theme.ObsidianOutline
import com.example.ui.theme.ObsidianSurface
import com.example.ui.theme.ObsidianSurfaceHigh
import com.example.ui.theme.StreamCyan
import com.example.ui.theme.SubtitleEmerald
import com.example.viewmodel.SecondarySubtitleUiState
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SubtitleSheet(
    subtitleTracks: List<TrackOption>,
    subtitlesDisabled: Boolean,
    hasExternalSubtitles: Boolean,
    subtitleOffsetMs: Long,
    appearance: SubtitleAppearance,
    onDismiss: () -> Unit,
    onPickSubtitleFile: () -> Unit,
    onLoadSubtitleUrl: (String) -> Unit,
    onSelectTrack: (TrackOption) -> Unit,
    onDisableSubtitles: () -> Unit,
    onAdjustOffset: (Long) -> Unit,
    onSetOffset: ((Long) -> Unit)? = null,
    onResetOffset: () -> Unit,
    onUpdateTextSize: (SubtitleTextSize) -> Unit,
    onUpdateColor: (SubtitleColorPreset) -> Unit,
    onUpdateBg: (SubtitleBgPreset) -> Unit,
    onUpdatePositionPreset: (SubtitlePositionPreset) -> Unit = {},
    onUpdatePositionXY: (Int, Int) -> Unit = { _, _ -> },
    onUpdateHorizontalAlign: (SubtitleHorizontalAlign) -> Unit = {},
    onUpdateTextOpacity: (Int) -> Unit = {},
    onUpdateBgOpacity: (Int) -> Unit = {},
    onResetPlacementAndOpacity: () -> Unit = {},
    onOpenLivePositionBar: (() -> Unit)? = null,
    secondarySubtitleState: SecondarySubtitleUiState = SecondarySubtitleUiState(),
    onPickSecondarySubtitleFile: () -> Unit = {},
    onLoadSecondarySubtitleUrl: (String) -> Unit = {},
    onClearSecondarySubtitle: () -> Unit = {},
    autoSyncSnapshot: AutoSyncSnapshot = AutoSyncSnapshot(),
    autoSyncEnabled: Boolean = true,
    onToggleAutoSyncEnabled: (Boolean) -> Unit = {},
    onTriggerAutoSyncScan: () -> Unit = {},
    onApplyAutoSyncToSubtitles: ((Long) -> Unit)? = null
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val loadFileFocusRequester = remember { FocusRequester() }
    var showUrlField by rememberSaveable { mutableStateOf(false) }
    var subtitleUrl by rememberSaveable { mutableStateOf("") }

    LaunchedEffect(Unit) {
        delay(120L)
        runCatching { loadFileFocusRequester.requestFocus() }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = ObsidianSurface,
        contentColor = MaterialTheme.colorScheme.onSurface
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            // Sheet Header
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = stringResource(R.string.subtitle_sheet_title),
                    style = MaterialTheme.typography.headlineSmall
                )
                Text(
                    text = "Load .srt, .vtt, .ass, .ssa, or .ttml captions from device or URL",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            // Load External Subtitle Buttons
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Button(
                    onClick = onPickSubtitleFile,
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .focusRequester(loadFileFocusRequester)
                        .tvFocusHighlight(shape = RoundedCornerShape(14.dp))
                        .testTag("player_load_subtitle_file_button"),
                    shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.tertiary,
                        contentColor = MaterialTheme.colorScheme.onTertiary
                    )
                ) {
                    Icon(
                        imageVector = Icons.Rounded.FolderOpen,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.width(8.dp))
                    Text("Load File", maxLines = 1)
                }

                OutlinedButton(
                    onClick = { showUrlField = !showUrlField },
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .tvFocusHighlight(shape = RoundedCornerShape(14.dp))
                        .testTag("player_toggle_subtitle_url_button"),
                    shape = RoundedCornerShape(14.dp),
                    border = BorderStroke(1.dp, ObsidianOutline)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Link,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.secondary,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.width(8.dp))
                    Text("Subtitle URL", maxLines = 1)
                }
            }

            // Expandable Subtitle URL Field
            AnimatedVisibility(visible = showUrlField) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedTextField(
                        value = subtitleUrl,
                        onValueChange = { subtitleUrl = it },
                        placeholder = { Text(stringResource(R.string.subtitle_url_placeholder)) },
                        singleLine = true,
                        modifier = Modifier
                            .weight(1f)
                            .tvFocusHighlight(
                                shape = RoundedCornerShape(12.dp),
                                focusedScale = 1.01f,
                                glowAlpha = 0.12f,
                                includeChildFocus = true
                            )
                            .testTag("player_subtitle_url_input"),
                        shape = RoundedCornerShape(12.dp)
                    )
                    Button(
                        onClick = {
                            onLoadSubtitleUrl(subtitleUrl)
                            subtitleUrl = ""
                            showUrlField = false
                        },
                        enabled = subtitleUrl.isNotBlank(),
                        modifier = Modifier
                            .height(52.dp)
                            .tvFocusHighlight(shape = RoundedCornerShape(12.dp))
                            .testTag("player_subtitle_url_apply"),
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Text("Load")
                    }
                }
            }

            HorizontalDivider(color = ObsidianOutline.copy(alpha = 0.6f))

            // Subtitle Track Selector
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "Available Tracks (${subtitleTracks.size})",
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                SubtitleTrackRow(
                    label = stringResource(R.string.subtitle_off),
                    detail = if (secondarySubtitleState.activeTrack == null) "Hide captions" else "Keep dual overlay",
                    badge = null,
                    isSelected = subtitlesDisabled || subtitleTracks.none { it.isSelected },
                    isOffRow = true,
                    onClick = onDisableSubtitles,
                    testTag = "subtitle_track_off"
                )

                subtitleTracks.forEachIndexed { index, track ->
                    SubtitleTrackRow(
                        label = track.label,
                        detail = track.detail,
                        badge = if (track.isExternal) "EXT" else "EMB",
                        isSelected = !subtitlesDisabled && track.isSelected,
                        isOffRow = false,
                        onClick = { onSelectTrack(track) },
                        testTag = "subtitle_track_$index"
                    )
                }
            }

            // Subtitle Sync Offset (works for BOTH embedded MKV/MP4/HLS tracks and external SRT/VTT/ASS files)
            if (hasExternalSubtitles || subtitleTracks.isNotEmpty()) {
                HorizontalDivider(color = ObsidianOutline.copy(alpha = 0.6f))
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = stringResource(R.string.subtitle_sync_title),
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        if (subtitleOffsetMs != 0L) {
                            TextButton(
                                onClick = onResetOffset,
                                modifier = Modifier
                                    .tvFocusHighlight(shape = RoundedCornerShape(10.dp))
                                    .testTag("subtitle_offset_reset")
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Refresh,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(Modifier.width(4.dp))
                                Text("Reset")
                            }
                        }
                    }

                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = ObsidianSurfaceHigh,
                        border = BorderStroke(1.dp, ObsidianOutline)
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 10.dp, vertical = 10.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                Text(
                                    text = AudioDelayMath.formatSubtitleOffsetLabel(subtitleOffsetMs),
                                    style = MaterialTheme.typography.titleLarge,
                                    color = if (subtitleOffsetMs == 0L) {
                                        MaterialTheme.colorScheme.onSurface
                                    } else {
                                        CinemaAmber
                                    },
                                    modifier = Modifier.testTag("subtitle_offset_value")
                                )
                                Text(
                                    text = "±100ms / ±500ms (-10s..+10s) · Enter ms or s",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                OutlinedButton(
                                    onClick = { onAdjustOffset(-500L) },
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(48.dp)
                                        .tvFocusHighlight(shape = RoundedCornerShape(10.dp))
                                        .testTag("subtitle_offset_minus_500"),
                                    shape = RoundedCornerShape(10.dp),
                                    border = BorderStroke(1.dp, ObsidianOutline),
                                    contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 4.dp)
                                ) {
                                    Text("-0.5s", maxLines = 1, style = MaterialTheme.typography.labelMedium)
                                }
                                OutlinedButton(
                                    onClick = { onAdjustOffset(-100L) },
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(48.dp)
                                        .tvFocusHighlight(shape = RoundedCornerShape(10.dp))
                                        .testTag("subtitle_offset_minus"),
                                    shape = RoundedCornerShape(10.dp),
                                    border = BorderStroke(1.dp, ObsidianOutline),
                                    contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 4.dp)
                                ) {
                                    Text("-0.1s", maxLines = 1, style = MaterialTheme.typography.labelMedium)
                                }
                                OutlinedButton(
                                    onClick = { onAdjustOffset(100L) },
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(48.dp)
                                        .tvFocusHighlight(shape = RoundedCornerShape(10.dp))
                                        .testTag("subtitle_offset_plus"),
                                    shape = RoundedCornerShape(10.dp),
                                    border = BorderStroke(1.dp, ObsidianOutline),
                                    contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 4.dp)
                                ) {
                                    Text("+0.1s", maxLines = 1, style = MaterialTheme.typography.labelMedium)
                                }
                                OutlinedButton(
                                    onClick = { onAdjustOffset(500L) },
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(48.dp)
                                        .tvFocusHighlight(shape = RoundedCornerShape(10.dp))
                                        .testTag("subtitle_offset_plus_500"),
                                    shape = RoundedCornerShape(10.dp),
                                    border = BorderStroke(1.dp, ObsidianOutline),
                                    contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 4.dp)
                                ) {
                                    Text("+0.5s", maxLines = 1, style = MaterialTheme.typography.labelMedium)
                                }
                            }

                            SyncOffsetNumericInputRow(
                                currentOffsetMs = subtitleOffsetMs,
                                testTagPrefix = "subtitle_offset",
                                defaultUnit = SyncTimeUnit.SECONDS,
                                hintDirection = "− earlier · + later",
                                onApplyOffsetMs = { targetMs ->
                                    if (onSetOffset != null) {
                                        onSetOffset(targetMs)
                                    } else {
                                        onAdjustOffset(targetMs - subtitleOffsetMs)
                                    }
                                }
                            )

                            SubtitleAutoSyncCompactRow(
                                snapshot = autoSyncSnapshot,
                                autoSyncEnabled = autoSyncEnabled,
                                onToggleAutoSyncEnabled = onToggleAutoSyncEnabled,
                                onScanNow = onTriggerAutoSyncScan,
                                onApplyToSubtitles = { targetMs ->
                                    if (onApplyAutoSyncToSubtitles != null) {
                                        onApplyAutoSyncToSubtitles(targetMs)
                                    } else if (onSetOffset != null) {
                                        onSetOffset(targetMs)
                                    } else {
                                        onAdjustOffset(targetMs - subtitleOffsetMs)
                                    }
                                }
                            )
                        }
                    }
                }
            }

            HorizontalDivider(color = ObsidianOutline.copy(alpha = 0.6f))

            // Subtitle Appearance Customizer (with 16:9 Live Stage, Placement & Dual Opacity)
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = stringResource(R.string.subtitle_style_title),
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    if (onOpenLivePositionBar != null) {
                        OutlinedButton(
                            onClick = onOpenLivePositionBar,
                            shape = RoundedCornerShape(10.dp),
                            border = BorderStroke(1.dp, StreamCyan.copy(alpha = 0.65f)),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .tvFocusHighlight(shape = RoundedCornerShape(10.dp))
                                .testTag("subtitle_open_live_position_button")
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.OpenWith,
                                contentDescription = null,
                                tint = StreamCyan,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = stringResource(R.string.subtitle_adjust_live_over_video),
                                style = MaterialTheme.typography.labelMedium,
                                color = StreamCyan,
                                maxLines = 1
                            )
                        }
                    }
                }

                // 16:9 Live Screen Stage Preview showing proportional X/Y, Alignment, and Dual Opacity
                val resolvedColors = remember(appearance) {
                    SubtitlePlacementEngine.resolveColors(appearance)
                }
                val biasX = ((appearance.xPercent / 100f) * 2f - 1f).coerceIn(-0.92f, 0.92f)
                val biasY = ((appearance.yPercent / 100f) * 2f - 1f).coerceIn(-0.88f, 0.88f)
                val previewTextAlign = when (appearance.horizontalAlign) {
                    SubtitleHorizontalAlign.LEFT -> TextAlign.Start
                    SubtitleHorizontalAlign.CENTER -> TextAlign.Center
                    SubtitleHorizontalAlign.RIGHT -> TextAlign.End
                }
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(132.dp)
                        .testTag("subtitle_stage_preview"),
                    shape = RoundedCornerShape(14.dp),
                    color = ObsidianCanvas,
                    border = BorderStroke(1.dp, ObsidianOutline.copy(alpha = 0.7f))
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(10.dp),
                        contentAlignment = BiasAlignment(biasX, biasY)
                    ) {
                        Box(
                            modifier = Modifier
                                .background(
                                    Color(resolvedColors.backgroundArgb),
                                    RoundedCornerShape(6.dp)
                                )
                                .padding(horizontal = 10.dp, vertical = 4.dp)
                        ) {
                            Text(
                                text = stringResource(R.string.subtitle_preview_sample),
                                color = Color(resolvedColors.foregroundArgb),
                                fontSize = (appearance.textSize.sp * 0.78f).sp,
                                textAlign = previewTextAlign,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }

                // Size Chips
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    SubtitleTextSize.entries.forEach { size ->
                        val selected = appearance.textSize == size
                        FilterChip(
                            selected = selected,
                            onClick = { onUpdateTextSize(size) },
                            label = { Text(size.label) },
                            modifier = Modifier
                                .tvFocusHighlight(shape = RoundedCornerShape(8.dp), focusedScale = 1.05f)
                                .testTag("subtitle_size_chip_${size.name.lowercase()}"),
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = CinemaAmber.copy(alpha = 0.2f),
                                selectedLabelColor = CinemaAmber
                            )
                        )
                    }
                }

                // Color Chips
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    SubtitleColorPreset.entries.forEach { preset ->
                        val selected = appearance.colorPreset == preset
                        FilterChip(
                            selected = selected,
                            onClick = { onUpdateColor(preset) },
                            label = { Text(preset.label) },
                            modifier = Modifier
                                .tvFocusHighlight(shape = RoundedCornerShape(8.dp), focusedScale = 1.05f)
                                .testTag("subtitle_color_chip_${preset.name.lowercase()}"),
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = CinemaAmber.copy(alpha = 0.2f),
                                selectedLabelColor = CinemaAmber
                            )
                        )
                    }
                }

                // Background Style Chips
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    SubtitleBgPreset.entries.forEach { bg ->
                        val selected = appearance.bgPreset == bg
                        FilterChip(
                            selected = selected,
                            onClick = { onUpdateBg(bg) },
                            label = { Text(bg.label) },
                            modifier = Modifier
                                .tvFocusHighlight(shape = RoundedCornerShape(8.dp), focusedScale = 1.05f)
                                .testTag("subtitle_bg_chip_${bg.name.lowercase()}"),
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = CinemaAmber.copy(alpha = 0.2f),
                                selectedLabelColor = CinemaAmber
                            )
                        )
                    }
                }

                // Placement & Dual Opacity Card
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("subtitle_placement_section"),
                    shape = RoundedCornerShape(14.dp),
                    color = ObsidianSurfaceHigh,
                    border = BorderStroke(1.dp, ObsidianOutline.copy(alpha = 0.7f))
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = stringResource(R.string.subtitle_placement_title),
                                    style = MaterialTheme.typography.titleSmall
                                )
                                Text(
                                    text = SubtitlePlacementEngine.formatTelemetryBadge(appearance),
                                    fontFamily = JetBrainsMonoFamily,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = StreamCyan,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.testTag("subtitle_sheet_telemetry_badge")
                                )
                            }
                            if (!appearance.isDefaultPlacementAndOpacity) {
                                TextButton(
                                    onClick = onResetPlacementAndOpacity,
                                    modifier = Modifier
                                        .tvFocusHighlight(shape = RoundedCornerShape(10.dp))
                                        .testTag("subtitle_sheet_reset_placement")
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Refresh,
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Spacer(Modifier.width(4.dp))
                                    Text(stringResource(R.string.subtitle_reset_placement))
                                }
                            }
                        }

                        // 9-Zone Grid + Alignment Selector
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            SubtitleNineZoneGrid(
                                selectedPreset = appearance.positionPreset,
                                onSelectPreset = onUpdatePositionPreset,
                                tagPrefix = "subtitle_sheet_pos_preset"
                            )

                            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text(
                                    text = stringResource(R.string.subtitle_align_label),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    SubtitleHorizontalAlign.entries.forEach { align ->
                                        val selected = appearance.horizontalAlign == align
                                        val icon = when (align) {
                                            SubtitleHorizontalAlign.LEFT -> Icons.AutoMirrored.Rounded.FormatAlignLeft
                                            SubtitleHorizontalAlign.CENTER -> Icons.Rounded.FormatAlignCenter
                                            SubtitleHorizontalAlign.RIGHT -> Icons.AutoMirrored.Rounded.FormatAlignRight
                                        }
                                        FilterChip(
                                            selected = selected,
                                            onClick = { onUpdateHorizontalAlign(align) },
                                            leadingIcon = {
                                                Icon(
                                                    imageVector = icon,
                                                    contentDescription = null,
                                                    modifier = Modifier.size(16.dp)
                                                )
                                            },
                                            label = { Text(align.label) },
                                            modifier = Modifier
                                                .tvFocusHighlight(shape = RoundedCornerShape(8.dp), focusedScale = 1.05f)
                                                .testTag("subtitle_sheet_align_${align.name.lowercase()}"),
                                            colors = FilterChipDefaults.filterChipColors(
                                                selectedContainerColor = CinemaAmber.copy(alpha = 0.22f),
                                                selectedLabelColor = CinemaAmber,
                                                selectedLeadingIconColor = CinemaAmber
                                            )
                                        )
                                    }
                                }
                            }
                        }

                        // Fine Horizontal X Slider & Steppers
                        SubtitlePercentControlRow(
                            label = "Horizontal (X)",
                            valuePercent = appearance.xPercent,
                            minPercent = SubtitleAppearance.MIN_X_PERCENT,
                            maxPercent = SubtitleAppearance.MAX_X_PERCENT,
                            stepPercent = SubtitlePlacementEngine.NUDGE_STEP_PERCENT,
                            accent = StreamCyan,
                            minusDescription = stringResource(R.string.cd_subtitle_move_left),
                            plusDescription = stringResource(R.string.cd_subtitle_move_right),
                            tagPrefix = "subtitle_sheet_x",
                            onValueChange = { nextX -> onUpdatePositionXY(nextX, appearance.yPercent) }
                        )

                        // Fine Vertical Y Slider & Steppers
                        SubtitlePercentControlRow(
                            label = "Vertical (Y)",
                            valuePercent = appearance.yPercent,
                            minPercent = SubtitleAppearance.MIN_Y_PERCENT,
                            maxPercent = SubtitleAppearance.MAX_Y_PERCENT,
                            stepPercent = SubtitlePlacementEngine.NUDGE_STEP_PERCENT,
                            accent = StreamCyan,
                            minusDescription = stringResource(R.string.cd_subtitle_move_up),
                            plusDescription = stringResource(R.string.cd_subtitle_move_down),
                            tagPrefix = "subtitle_sheet_y",
                            onValueChange = { nextY -> onUpdatePositionXY(appearance.xPercent, nextY) }
                        )

                        // Independent Text Opacity (20% - 100%)
                        SubtitlePercentControlRow(
                            label = stringResource(R.string.subtitle_text_opacity_label),
                            valuePercent = appearance.textOpacityPercent,
                            minPercent = SubtitleAppearance.MIN_TEXT_OPACITY_PERCENT,
                            maxPercent = SubtitleAppearance.MAX_TEXT_OPACITY_PERCENT,
                            stepPercent = SubtitlePlacementEngine.OPACITY_STEP_PERCENT,
                            accent = CinemaAmber,
                            minusDescription = stringResource(R.string.cd_subtitle_text_opacity_minus),
                            plusDescription = stringResource(R.string.cd_subtitle_text_opacity_plus),
                            tagPrefix = "subtitle_sheet_text_opacity",
                            onValueChange = onUpdateTextOpacity
                        )

                        // Independent Box Opacity (0% - 100%)
                        SubtitlePercentControlRow(
                            label = stringResource(R.string.subtitle_bg_opacity_label),
                            valuePercent = appearance.bgOpacityPercent,
                            minPercent = SubtitleAppearance.MIN_BG_OPACITY_PERCENT,
                            maxPercent = SubtitleAppearance.MAX_BG_OPACITY_PERCENT,
                            stepPercent = SubtitlePlacementEngine.OPACITY_STEP_PERCENT,
                            accent = SubtitleEmerald,
                            minusDescription = stringResource(R.string.cd_subtitle_bg_opacity_minus),
                            plusDescription = stringResource(R.string.cd_subtitle_bg_opacity_plus),
                            tagPrefix = "subtitle_sheet_bg_opacity",
                            onValueChange = onUpdateBgOpacity
                        )
                    }
                }
            }

            HorizontalDivider(color = ObsidianOutline.copy(alpha = 0.6f))

            // Dual Subtitles (Secondary Top Overlay)
            var showDualUrl by rememberSaveable { mutableStateOf(false) }
            var dualUrl by rememberSaveable { mutableStateOf("") }
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("dual_subtitles_section"),
                shape = RoundedCornerShape(14.dp),
                color = ObsidianSurfaceHigh,
                border = BorderStroke(
                    1.dp,
                    if (secondarySubtitleState.activeTrack != null) SubtitleEmerald.copy(alpha = 0.6f)
                    else ObsidianOutline.copy(alpha = 0.6f)
                )
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Translate,
                                contentDescription = null,
                                tint = SubtitleEmerald,
                                modifier = Modifier.size(18.dp)
                            )
                            Text(
                                text = stringResource(R.string.dual_subtitles_title),
                                style = MaterialTheme.typography.titleSmall
                            )
                        }
                        if (secondarySubtitleState.activeTrack != null) {
                            TextButton(
                                onClick = onClearSecondarySubtitle,
                                modifier = Modifier.testTag("dual_subtitle_clear_button")
                            ) {
                                Text("Clear")
                            }
                        }
                    }

                    Text(
                        text = secondarySubtitleState.activeTrack?.let {
                            "Active Top Track: ${it.label} (${it.cues.size} cues)"
                        } ?: "Display a second .srt/.vtt language simultaneously at the top of the screen.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedButton(
                            onClick = onPickSecondarySubtitleFile,
                            modifier = Modifier
                                .weight(1f)
                                .testTag("dual_subtitle_file_button")
                        ) {
                            Text("Secondary File", maxLines = 1)
                        }
                        OutlinedButton(
                            onClick = { showDualUrl = !showDualUrl },
                            modifier = Modifier
                                .weight(1f)
                                .testTag("dual_subtitle_url_toggle")
                        ) {
                            Text("Secondary URL", maxLines = 1)
                        }
                    }

                    AnimatedVisibility(visible = showDualUrl) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            OutlinedTextField(
                                value = dualUrl,
                                onValueChange = { dualUrl = it },
                                placeholder = { Text("https://… (.srt / .vtt)") },
                                singleLine = true,
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("dual_subtitle_url_input")
                            )
                            Button(
                                onClick = {
                                    onLoadSecondarySubtitleUrl(dualUrl)
                                    dualUrl = ""
                                    showDualUrl = false
                                },
                                enabled = dualUrl.isNotBlank(),
                                modifier = Modifier.testTag("dual_subtitle_url_apply")
                            ) {
                                Text("Load")
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SubtitleTrackRow(
    label: String,
    detail: String,
    badge: String?,
    isSelected: Boolean,
    isOffRow: Boolean,
    onClick: () -> Unit,
    testTag: String
) {
    Surface(
        onClick = onClick,
        modifier = Modifier
            .fillMaxWidth()
            .tvFocusHighlight(shape = RoundedCornerShape(12.dp), focusedScale = 1.02f)
            .semantics { selected = isSelected }
            .testTag(testTag),
        shape = RoundedCornerShape(12.dp),
        color = if (isSelected) MaterialTheme.colorScheme.tertiaryContainer else ObsidianSurfaceHigh,
        border = BorderStroke(
            width = 1.dp,
            color = if (isSelected) MaterialTheme.colorScheme.tertiary.copy(alpha = 0.6f) else ObsidianOutline.copy(alpha = 0.6f)
        )
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Icon(
                imageVector = when {
                    isSelected -> Icons.Rounded.CheckCircle
                    isOffRow -> Icons.Rounded.ClosedCaptionDisabled
                    else -> Icons.Rounded.RadioButtonUnchecked
                },
                contentDescription = null,
                tint = if (isSelected) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(20.dp)
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = label,
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = detail,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            if (badge != null) {
                SubtitlePillBadge(
                    text = badge,
                    accent = if (badge == "EXT") MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.secondary
                )
            }
        }
    }
}

@Composable
private fun SubtitlePercentControlRow(
    label: String,
    valuePercent: Int,
    minPercent: Int,
    maxPercent: Int,
    stepPercent: Int,
    accent: Color,
    minusDescription: String,
    plusDescription: String,
    tagPrefix: String,
    onValueChange: (Int) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurface
            )
            Text(
                text = "${valuePercent}%",
                fontFamily = JetBrainsMonoFamily,
                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                color = accent,
                modifier = Modifier.testTag("${tagPrefix}_value")
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            FilledTonalIconButton(
                onClick = { onValueChange((valuePercent - stepPercent).coerceIn(minPercent, maxPercent)) },
                enabled = valuePercent > minPercent,
                colors = IconButtonDefaults.filledTonalIconButtonColors(
                    containerColor = ObsidianCanvas,
                    contentColor = Color.White,
                    disabledContainerColor = ObsidianCanvas.copy(alpha = 0.45f),
                    disabledContentColor = Color.White.copy(alpha = 0.35f)
                ),
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .tvFocusHighlight(shape = CircleShape)
                    .testTag("${tagPrefix}_minus")
            ) {
                Icon(imageVector = Icons.Rounded.Remove, contentDescription = minusDescription)
            }

            Slider(
                value = valuePercent.toFloat(),
                onValueChange = { onValueChange(it.roundToInt().coerceIn(minPercent, maxPercent)) },
                valueRange = minPercent.toFloat()..maxPercent.toFloat(),
                modifier = Modifier
                    .weight(1f)
                    .testTag("${tagPrefix}_slider"),
                colors = SliderDefaults.colors(
                    thumbColor = accent,
                    activeTrackColor = accent,
                    inactiveTrackColor = ObsidianOutline.copy(alpha = 0.55f)
                )
            )

            FilledTonalIconButton(
                onClick = { onValueChange((valuePercent + stepPercent).coerceIn(minPercent, maxPercent)) },
                enabled = valuePercent < maxPercent,
                colors = IconButtonDefaults.filledTonalIconButtonColors(
                    containerColor = ObsidianCanvas,
                    contentColor = Color.White,
                    disabledContainerColor = ObsidianCanvas.copy(alpha = 0.45f),
                    disabledContentColor = Color.White.copy(alpha = 0.35f)
                ),
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .tvFocusHighlight(shape = CircleShape)
                    .testTag("${tagPrefix}_plus")
            ) {
                Icon(imageVector = Icons.Rounded.Add, contentDescription = plusDescription)
            }
        }
    }
}

