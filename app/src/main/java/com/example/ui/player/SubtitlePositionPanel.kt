package com.example.ui.player

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.FormatAlignLeft
import androidx.compose.material.icons.automirrored.rounded.FormatAlignRight
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.FormatAlignCenter
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.OpenWith
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.model.SubtitleAppearance
import com.example.model.SubtitleHorizontalAlign
import com.example.model.SubtitlePositionPreset
import com.example.player.SubtitlePlacementEngine
import com.example.ui.components.tvFocusHighlight
import com.example.ui.theme.CinemaAmber
import com.example.ui.theme.JetBrainsMonoFamily
import com.example.ui.theme.ObsidianCanvas
import com.example.ui.theme.ObsidianOutline
import com.example.ui.theme.ObsidianSurfaceHigh
import com.example.ui.theme.StreamCyan
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

/**
 * Reusable 3×3 screen-zone selector (`Top-Left` .. `Bottom-Right`) shared between the non-dimming
 * live placement bar and the Subtitle Settings sheet.
 */
@Composable
fun SubtitleNineZoneGrid(
    selectedPreset: SubtitlePositionPreset,
    onSelectPreset: (SubtitlePositionPreset) -> Unit,
    modifier: Modifier = Modifier,
    activeFocusRequester: FocusRequester? = null,
    tagPrefix: String = "subtitle_pos_preset"
) {
    val rows = remember {
        listOf(
            listOf(
                SubtitlePositionPreset.TOP_LEFT,
                SubtitlePositionPreset.TOP_CENTER,
                SubtitlePositionPreset.TOP_RIGHT
            ),
            listOf(
                SubtitlePositionPreset.MIDDLE_LEFT,
                SubtitlePositionPreset.MIDDLE_CENTER,
                SubtitlePositionPreset.MIDDLE_RIGHT
            ),
            listOf(
                SubtitlePositionPreset.BOTTOM_LEFT,
                SubtitlePositionPreset.BOTTOM_CENTER,
                SubtitlePositionPreset.BOTTOM_RIGHT
            )
        )
    }
    val focusPresetTarget = if (selectedPreset == SubtitlePositionPreset.CUSTOM) {
        SubtitlePositionPreset.BOTTOM_CENTER
    } else {
        selectedPreset
    }

    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(12.dp),
        color = ObsidianCanvas.copy(alpha = 0.85f),
        border = BorderStroke(1.dp, ObsidianOutline.copy(alpha = 0.65f))
    ) {
        Column(
            modifier = Modifier.padding(6.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            rows.forEach { rowPresets ->
                Row(
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    rowPresets.forEach { preset ->
                        val isSelected = selectedPreset == preset
                        val attachFocus = activeFocusRequester != null && preset == focusPresetTarget
                        Surface(
                            onClick = { onSelectPreset(preset) },
                            shape = RoundedCornerShape(8.dp),
                            color = if (isSelected) {
                                CinemaAmber.copy(alpha = 0.28f)
                            } else {
                                Color.White.copy(alpha = 0.07f)
                            },
                            border = BorderStroke(
                                width = if (isSelected) 1.25.dp else 0.75.dp,
                                color = if (isSelected) {
                                    CinemaAmber.copy(alpha = 0.90f)
                                } else {
                                    ObsidianOutline.copy(alpha = 0.50f)
                                }
                            ),
                            modifier = Modifier
                                .size(width = 48.dp, height = 34.dp)
                                .then(
                                    if (attachFocus) Modifier.focusRequester(activeFocusRequester) else Modifier
                                )
                                .tvFocusHighlight(shape = RoundedCornerShape(8.dp), focusedScale = 1.06f)
                                .testTag("${tagPrefix}_${preset.name.lowercase()}")
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Text(
                                    text = preset.shortLabel,
                                    fontFamily = JetBrainsMonoFamily,
                                    style = MaterialTheme.typography.labelSmall.copy(
                                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium
                                    ),
                                    color = if (isSelected) CinemaAmber else Color.White.copy(alpha = 0.86f),
                                    maxLines = 1
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * Non-dimming floating Subtitle Placement & Opacity bar over full-brightness video (Android TV & Mobile).
 *
 * Automatically flips between top and bottom screen edges in [PlayerScreen] based on subtitle `yPercent`
 * so the bar never obscures the live captions being positioned.
 */
@Composable
fun SubtitlePositionPanel(
    appearance: SubtitleAppearance,
    isTv: Boolean,
    onSelectPreset: (SubtitlePositionPreset) -> Unit,
    onUpdateXY: (Int, Int) -> Unit,
    onSelectAlign: (SubtitleHorizontalAlign) -> Unit,
    onUpdateTextOpacity: (Int) -> Unit,
    onUpdateBgOpacity: (Int) -> Unit,
    onReset: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    val activeZoneFocusRequester = remember { FocusRequester() }
    val telemetryBadge = remember(appearance) {
        SubtitlePlacementEngine.formatTelemetryBadge(appearance)
    }

    LaunchedEffect(Unit) {
        delay(60L)
        runCatching { activeZoneFocusRequester.requestFocus() }
    }

    Surface(
        modifier = modifier
            .widthIn(max = 840.dp)
            .testTag("subtitle_position_panel"),
        shape = RoundedCornerShape(20.dp),
        color = Color(0xE0101014),
        border = BorderStroke(1.25.dp, CinemaAmber.copy(alpha = 0.65f))
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            // Header: Icon + Title + Live Telemetry Badge + Reset / Done
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.OpenWith,
                        contentDescription = null,
                        tint = CinemaAmber,
                        modifier = Modifier.size(19.dp)
                    )
                    Text(
                        text = stringResource(R.string.subtitle_live_panel_title),
                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                        color = Color.White,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = StreamCyan.copy(alpha = 0.14f),
                        border = BorderStroke(0.75.dp, StreamCyan.copy(alpha = 0.45f))
                    ) {
                        Text(
                            text = telemetryBadge,
                            fontFamily = JetBrainsMonoFamily,
                            style = MaterialTheme.typography.labelSmall,
                            color = StreamCyan,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier
                                .padding(horizontal = 8.dp, vertical = 3.dp)
                                .testTag("subtitle_position_telemetry_badge")
                        )
                    }
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    if (!appearance.isDefaultPlacementAndOpacity) {
                        TextButton(
                            onClick = onReset,
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .tvFocusHighlight(shape = RoundedCornerShape(10.dp))
                                .testTag("subtitle_position_reset_button")
                        ) {
                            Text(
                                text = stringResource(R.string.subtitle_reset_placement),
                                color = StreamCyan
                            )
                        }
                    }
                    TextButton(
                        onClick = onDismiss,
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .tvFocusHighlight(shape = RoundedCornerShape(10.dp))
                            .testTag("subtitle_position_done_button")
                    ) {
                        Text(
                            text = stringResource(R.string.tv_resize_done),
                            color = CinemaAmber,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
            }

            // Row 1: 9-Zone Matrix + Fine X/Y Nudgers + Text Alignment
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                SubtitleNineZoneGrid(
                    selectedPreset = appearance.positionPreset,
                    onSelectPreset = onSelectPreset,
                    activeFocusRequester = activeZoneFocusRequester
                )

                // Fine X & Y Nudging Cluster
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        FilledTonalIconButton(
                            onClick = {
                                val (nx, ny) = SubtitlePlacementEngine.nudgeXY(
                                    appearance,
                                    -SubtitlePlacementEngine.NUDGE_STEP_PERCENT,
                                    0
                                )
                                onUpdateXY(nx, ny)
                            },
                            enabled = appearance.xPercent > SubtitleAppearance.MIN_X_PERCENT,
                            colors = IconButtonDefaults.filledTonalIconButtonColors(
                                containerColor = ObsidianSurfaceHigh,
                                contentColor = Color.White,
                                disabledContainerColor = ObsidianSurfaceHigh.copy(alpha = 0.4f),
                                disabledContentColor = Color.White.copy(alpha = 0.3f)
                            ),
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .tvFocusHighlight(shape = CircleShape)
                                .testTag("subtitle_nudge_left")
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowLeft,
                                contentDescription = stringResource(R.string.cd_subtitle_move_left)
                            )
                        }

                        CoordinatePill(
                            label = "X ${appearance.xPercent}%",
                            testTag = "subtitle_x_value"
                        )

                        FilledTonalIconButton(
                            onClick = {
                                val (nx, ny) = SubtitlePlacementEngine.nudgeXY(
                                    appearance,
                                    SubtitlePlacementEngine.NUDGE_STEP_PERCENT,
                                    0
                                )
                                onUpdateXY(nx, ny)
                            },
                            enabled = appearance.xPercent < SubtitleAppearance.MAX_X_PERCENT,
                            colors = IconButtonDefaults.filledTonalIconButtonColors(
                                containerColor = ObsidianSurfaceHigh,
                                contentColor = Color.White,
                                disabledContainerColor = ObsidianSurfaceHigh.copy(alpha = 0.4f),
                                disabledContentColor = Color.White.copy(alpha = 0.3f)
                            ),
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .tvFocusHighlight(shape = CircleShape)
                                .testTag("subtitle_nudge_right")
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                                contentDescription = stringResource(R.string.cd_subtitle_move_right)
                            )
                        }
                    }

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        FilledTonalIconButton(
                            onClick = {
                                val (nx, ny) = SubtitlePlacementEngine.nudgeXY(
                                    appearance,
                                    0,
                                    -SubtitlePlacementEngine.NUDGE_STEP_PERCENT
                                )
                                onUpdateXY(nx, ny)
                            },
                            enabled = appearance.yPercent > SubtitleAppearance.MIN_Y_PERCENT,
                            colors = IconButtonDefaults.filledTonalIconButtonColors(
                                containerColor = ObsidianSurfaceHigh,
                                contentColor = Color.White,
                                disabledContainerColor = ObsidianSurfaceHigh.copy(alpha = 0.4f),
                                disabledContentColor = Color.White.copy(alpha = 0.3f)
                            ),
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .tvFocusHighlight(shape = CircleShape)
                                .testTag("subtitle_nudge_up")
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.KeyboardArrowUp,
                                contentDescription = stringResource(R.string.cd_subtitle_move_up)
                            )
                        }

                        CoordinatePill(
                            label = "Y ${appearance.yPercent}%",
                            testTag = "subtitle_y_value"
                        )

                        FilledTonalIconButton(
                            onClick = {
                                val (nx, ny) = SubtitlePlacementEngine.nudgeXY(
                                    appearance,
                                    0,
                                    SubtitlePlacementEngine.NUDGE_STEP_PERCENT
                                )
                                onUpdateXY(nx, ny)
                            },
                            enabled = appearance.yPercent < SubtitleAppearance.MAX_Y_PERCENT,
                            colors = IconButtonDefaults.filledTonalIconButtonColors(
                                containerColor = ObsidianSurfaceHigh,
                                contentColor = Color.White,
                                disabledContainerColor = ObsidianSurfaceHigh.copy(alpha = 0.4f),
                                disabledContentColor = Color.White.copy(alpha = 0.3f)
                            ),
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .tvFocusHighlight(shape = CircleShape)
                                .testTag("subtitle_nudge_down")
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.KeyboardArrowDown,
                                contentDescription = stringResource(R.string.cd_subtitle_move_down)
                            )
                        }
                    }
                }

                // Horizontal Alignment Cluster (Left / Center / Right)
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        text = stringResource(R.string.subtitle_align_label),
                        style = MaterialTheme.typography.labelSmall,
                        color = Color.White.copy(alpha = 0.72f)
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
                                onClick = { onSelectAlign(align) },
                                leadingIcon = {
                                    Icon(
                                        imageVector = icon,
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp)
                                    )
                                },
                                label = { Text(align.label, maxLines = 1) },
                                modifier = Modifier
                                    .minimumInteractiveComponentSize()
                                    .tvFocusHighlight(shape = RoundedCornerShape(10.dp))
                                    .testTag("subtitle_align_${align.name.lowercase()}"),
                                colors = FilterChipDefaults.filterChipColors(
                                    containerColor = Color.White.copy(alpha = 0.08f),
                                    labelColor = Color.White.copy(alpha = 0.90f),
                                    iconColor = Color.White.copy(alpha = 0.75f),
                                    selectedContainerColor = CinemaAmber.copy(alpha = 0.24f),
                                    selectedLabelColor = CinemaAmber,
                                    selectedLeadingIconColor = CinemaAmber
                                ),
                                border = FilterChipDefaults.filterChipBorder(
                                    enabled = true,
                                    selected = selected,
                                    borderColor = ObsidianOutline.copy(alpha = 0.55f),
                                    selectedBorderColor = CinemaAmber.copy(alpha = 0.85f)
                                )
                            )
                        }
                    }
                }
            }

            // Row 2: Independent Text Opacity (20%-100%) and Box Opacity (0%-100%)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(14.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                OpacityStepperControl(
                    title = stringResource(R.string.subtitle_text_opacity_label),
                    percent = appearance.textOpacityPercent,
                    minPercent = SubtitleAppearance.MIN_TEXT_OPACITY_PERCENT,
                    maxPercent = SubtitleAppearance.MAX_TEXT_OPACITY_PERCENT,
                    accent = CinemaAmber,
                    showSlider = !isTv,
                    minusDescription = stringResource(R.string.cd_subtitle_text_opacity_minus),
                    plusDescription = stringResource(R.string.cd_subtitle_text_opacity_plus),
                    tagPrefix = "subtitle_text_opacity",
                    onChange = onUpdateTextOpacity
                )

                OpacityStepperControl(
                    title = stringResource(R.string.subtitle_bg_opacity_label),
                    percent = appearance.bgOpacityPercent,
                    minPercent = SubtitleAppearance.MIN_BG_OPACITY_PERCENT,
                    maxPercent = SubtitleAppearance.MAX_BG_OPACITY_PERCENT,
                    accent = StreamCyan,
                    showSlider = !isTv,
                    minusDescription = stringResource(R.string.cd_subtitle_bg_opacity_minus),
                    plusDescription = stringResource(R.string.cd_subtitle_bg_opacity_plus),
                    tagPrefix = "subtitle_bg_opacity",
                    onChange = onUpdateBgOpacity
                )
            }

            if (!isTv) {
                Text(
                    text = stringResource(R.string.subtitle_drag_hint),
                    style = MaterialTheme.typography.labelSmall,
                    color = Color.White.copy(alpha = 0.62f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
private fun CoordinatePill(
    label: String,
    testTag: String
) {
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = Color.White.copy(alpha = 0.10f),
        border = BorderStroke(1.dp, ObsidianOutline.copy(alpha = 0.55f))
    ) {
        Text(
            text = label,
            fontFamily = JetBrainsMonoFamily,
            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
            color = Color.White,
            modifier = Modifier
                .widthIn(min = 58.dp)
                .padding(horizontal = 10.dp, vertical = 6.dp)
                .testTag(testTag)
        )
    }
}

@Composable
private fun OpacityStepperControl(
    title: String,
    percent: Int,
    minPercent: Int,
    maxPercent: Int,
    accent: Color,
    showSlider: Boolean,
    minusDescription: String,
    plusDescription: String,
    tagPrefix: String,
    onChange: (Int) -> Unit
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.labelMedium,
            color = Color.White.copy(alpha = 0.82f),
            maxLines = 1
        )
        FilledTonalIconButton(
            onClick = {
                val next = (percent - SubtitlePlacementEngine.OPACITY_STEP_PERCENT)
                    .coerceIn(minPercent, maxPercent)
                onChange(next)
            },
            enabled = percent > minPercent,
            colors = IconButtonDefaults.filledTonalIconButtonColors(
                containerColor = ObsidianSurfaceHigh,
                contentColor = Color.White,
                disabledContainerColor = ObsidianSurfaceHigh.copy(alpha = 0.45f),
                disabledContentColor = Color.White.copy(alpha = 0.35f)
            ),
            modifier = Modifier
                .minimumInteractiveComponentSize()
                .tvFocusHighlight(shape = CircleShape)
                .testTag("${tagPrefix}_minus")
        ) {
            Icon(imageVector = Icons.Rounded.Remove, contentDescription = minusDescription)
        }

        Surface(
            shape = RoundedCornerShape(10.dp),
            color = accent.copy(alpha = 0.16f),
            border = BorderStroke(1.dp, accent.copy(alpha = 0.65f))
        ) {
            Text(
                text = "${percent}%",
                fontFamily = JetBrainsMonoFamily,
                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                color = accent,
                modifier = Modifier
                    .padding(horizontal = 10.dp, vertical = 6.dp)
                    .testTag("${tagPrefix}_value")
            )
        }

        FilledTonalIconButton(
            onClick = {
                val next = (percent + SubtitlePlacementEngine.OPACITY_STEP_PERCENT)
                    .coerceIn(minPercent, maxPercent)
                onChange(next)
            },
            enabled = percent < maxPercent,
            colors = IconButtonDefaults.filledTonalIconButtonColors(
                containerColor = ObsidianSurfaceHigh,
                contentColor = Color.White,
                disabledContainerColor = ObsidianSurfaceHigh.copy(alpha = 0.45f),
                disabledContentColor = Color.White.copy(alpha = 0.35f)
            ),
            modifier = Modifier
                .minimumInteractiveComponentSize()
                .tvFocusHighlight(shape = CircleShape)
                .testTag("${tagPrefix}_plus")
        ) {
            Icon(imageVector = Icons.Rounded.Add, contentDescription = plusDescription)
        }

        if (showSlider) {
            Slider(
                value = percent.toFloat(),
                onValueChange = { onChange(it.roundToInt().coerceIn(minPercent, maxPercent)) },
                valueRange = minPercent.toFloat()..maxPercent.toFloat(),
                modifier = Modifier
                    .width(96.dp)
                    .height(28.dp)
                    .testTag("${tagPrefix}_slider"),
                colors = SliderDefaults.colors(
                    thumbColor = accent,
                    activeTrackColor = accent,
                    inactiveTrackColor = Color.White.copy(alpha = 0.18f)
                )
            )
        }
    }
}
