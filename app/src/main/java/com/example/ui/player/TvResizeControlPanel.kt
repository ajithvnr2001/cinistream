package com.example.ui.player

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AspectRatio
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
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
import com.example.model.AspectRatioMode
import com.example.player.VideoResizeEngine
import com.example.player.VideoSurfaceBackend
import com.example.ui.components.tvFocusHighlight
import com.example.ui.theme.CinemaAmber
import com.example.ui.theme.JetBrainsMonoFamily
import com.example.ui.theme.ObsidianOutline
import com.example.ui.theme.ObsidianSurfaceHigh
import com.example.ui.theme.StreamCyan
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

/**
 * Non-dimming Android TV floating Resize & Zoom control bar.
 *
 * Floats near the bottom edge with zero full-screen scrim so viewers watch the live picture fill
 * the TV edge-to-edge while picking among all 6 aspect modes (`Fit`, `Crop`, `Cinema`, `Stretch`,
 * `16:9`, `4:3`) or dialing fine zoom (`100%–160%` in `5%` increments + quick presets).
 */
@Composable
fun TvResizeControlPanel(
    aspectRatioMode: AspectRatioMode,
    zoomScale: Float,
    surfaceBackend: VideoSurfaceBackend,
    metadataBadge: String,
    onSelectMode: (AspectRatioMode) -> Unit,
    onSetZoomScale: (Float) -> Unit,
    onReset: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    val zoomPercent = (zoomScale.coerceIn(
        VideoResizeEngine.MIN_ZOOM_SCALE,
        VideoResizeEngine.TV_MAX_ZOOM_SCALE
    ) * 100f).roundToInt()
    val isCustomActive = aspectRatioMode != AspectRatioMode.FIT || zoomPercent > 100
    val activeModeFocusRequester = remember { FocusRequester() }

    LaunchedEffect(Unit) {
        delay(60L)
        runCatching { activeModeFocusRequester.requestFocus() }
    }

    val backendAccent = if (surfaceBackend == VideoSurfaceBackend.TEXTURE_VIEW) {
        StreamCyan
    } else {
        Color.White.copy(alpha = 0.85f)
    }

    Surface(
        modifier = modifier
            .widthIn(max = 780.dp)
            .testTag("tv_resize_panel"),
        shape = RoundedCornerShape(20.dp),
        color = Color(0xE0101014),
        border = BorderStroke(1.25.dp, CinemaAmber.copy(alpha = 0.65f))
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 18.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            // Header: Title + Live Video & Surface Engine Badge + Reset / Done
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
                        imageVector = Icons.Rounded.AspectRatio,
                        contentDescription = null,
                        tint = CinemaAmber,
                        modifier = Modifier.size(20.dp)
                    )
                    Text(
                        text = stringResource(R.string.tv_resize_panel_title),
                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                        color = Color.White,
                        maxLines = 1
                    )
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = backendAccent.copy(alpha = 0.14f),
                        border = BorderStroke(0.75.dp, backendAccent.copy(alpha = 0.45f))
                    ) {
                        Text(
                            text = metadataBadge,
                            fontFamily = JetBrainsMonoFamily,
                            style = MaterialTheme.typography.labelSmall,
                            color = backendAccent,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier
                                .padding(horizontal = 8.dp, vertical = 3.dp)
                                .testTag("tv_resize_metadata_badge")
                        )
                    }
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    if (isCustomActive) {
                        TextButton(
                            onClick = onReset,
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .tvFocusHighlight(shape = RoundedCornerShape(10.dp))
                                .testTag("tv_resize_reset_button")
                        ) {
                            Text(
                                text = stringResource(R.string.tv_resize_reset),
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
                            .testTag("tv_resize_done_button")
                    ) {
                        Text(
                            text = stringResource(R.string.tv_resize_done),
                            color = CinemaAmber,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
            }

            // Row 1: All 6 Aspect Ratio Modes
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                AspectRatioMode.entries.forEach { mode ->
                    val selected = mode == aspectRatioMode
                    FilterChip(
                        selected = selected,
                        onClick = { onSelectMode(mode) },
                        label = {
                            Text(
                                text = mode.label,
                                style = MaterialTheme.typography.labelMedium.copy(
                                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium
                                ),
                                maxLines = 1
                            )
                        },
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .then(
                                if (selected) Modifier.focusRequester(activeModeFocusRequester) else Modifier
                            )
                            .tvFocusHighlight(shape = RoundedCornerShape(10.dp))
                            .testTag("tv_resize_mode_${mode.name}"),
                        colors = FilterChipDefaults.filterChipColors(
                            containerColor = Color.White.copy(alpha = 0.08f),
                            labelColor = Color.White.copy(alpha = 0.90f),
                            selectedContainerColor = CinemaAmber.copy(alpha = 0.26f),
                            selectedLabelColor = CinemaAmber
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

            // Row 2: Fine Zoom (-5% / live % / +5%) + Quick TV Zoom Presets (100%, 135%, 145%, 155%)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = stringResource(R.string.tv_resize_zoom_label),
                    style = MaterialTheme.typography.labelMedium,
                    color = Color.White.copy(alpha = 0.78f)
                )

                FilledTonalIconButton(
                    onClick = {
                        val nextPct = (zoomPercent - 5).coerceIn(100, 160)
                        onSetZoomScale(nextPct / 100f)
                    },
                    enabled = zoomPercent > 100,
                    colors = IconButtonDefaults.filledTonalIconButtonColors(
                        containerColor = ObsidianSurfaceHigh,
                        contentColor = Color.White,
                        disabledContainerColor = ObsidianSurfaceHigh.copy(alpha = 0.45f),
                        disabledContentColor = Color.White.copy(alpha = 0.35f)
                    ),
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .tvFocusHighlight(shape = CircleShape)
                        .testTag("tv_resize_zoom_minus")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Remove,
                        contentDescription = stringResource(R.string.cd_zoom_decrease)
                    )
                }

                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = if (zoomPercent > 100) CinemaAmber.copy(alpha = 0.22f) else Color.White.copy(alpha = 0.10f),
                    border = BorderStroke(
                        1.dp,
                        if (zoomPercent > 100) CinemaAmber.copy(alpha = 0.7f) else ObsidianOutline.copy(alpha = 0.55f)
                    )
                ) {
                    Text(
                        text = "${zoomPercent}%",
                        fontFamily = JetBrainsMonoFamily,
                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                        color = if (zoomPercent > 100) CinemaAmber else Color.White,
                        modifier = Modifier
                            .padding(horizontal = 12.dp, vertical = 6.dp)
                            .testTag("tv_resize_zoom_percent")
                    )
                }

                FilledTonalIconButton(
                    onClick = {
                        val nextPct = (zoomPercent + 5).coerceIn(100, 160)
                        onSetZoomScale(nextPct / 100f)
                    },
                    enabled = zoomPercent < 160,
                    colors = IconButtonDefaults.filledTonalIconButtonColors(
                        containerColor = ObsidianSurfaceHigh,
                        contentColor = Color.White,
                        disabledContainerColor = ObsidianSurfaceHigh.copy(alpha = 0.45f),
                        disabledContentColor = Color.White.copy(alpha = 0.35f)
                    ),
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .tvFocusHighlight(shape = CircleShape)
                        .testTag("tv_resize_zoom_plus")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Add,
                        contentDescription = stringResource(R.string.cd_zoom_increase)
                    )
                }

                Spacer(Modifier.width(4.dp))

                val presets = remember { listOf(100, 135, 145, 155) }
                presets.forEach { presetPct ->
                    val selected = zoomPercent == presetPct
                    FilterChip(
                        selected = selected,
                        onClick = { onSetZoomScale(presetPct / 100f) },
                        label = {
                            Text(
                                text = "${presetPct}%",
                                fontFamily = JetBrainsMonoFamily,
                                style = MaterialTheme.typography.labelSmall.copy(
                                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium
                                ),
                                maxLines = 1
                            )
                        },
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .tvFocusHighlight(shape = RoundedCornerShape(10.dp))
                            .testTag("tv_resize_zoom_preset_$presetPct"),
                        colors = FilterChipDefaults.filterChipColors(
                            containerColor = Color.White.copy(alpha = 0.08f),
                            labelColor = Color.White.copy(alpha = 0.88f),
                            selectedContainerColor = StreamCyan.copy(alpha = 0.24f),
                            selectedLabelColor = StreamCyan
                        ),
                        border = FilterChipDefaults.filterChipBorder(
                            enabled = true,
                            selected = selected,
                            borderColor = ObsidianOutline.copy(alpha = 0.5f),
                            selectedBorderColor = StreamCyan.copy(alpha = 0.8f)
                        )
                    )
                }
            }
        }
    }
}
