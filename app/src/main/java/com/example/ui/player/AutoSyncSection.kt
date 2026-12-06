package com.example.ui.player

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Headphones
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Subtitles
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.player.AudioDelayMath
import com.example.player.AudioOutputRoute
import com.example.player.AutoSyncSnapshot
import com.example.player.AutoSyncStatus
import com.example.player.FpsDriftKind
import com.example.ui.components.tvFocusHighlight
import com.example.ui.theme.CinemaAmber
import com.example.ui.theme.JetBrainsMonoFamily
import com.example.ui.theme.ObsidianCanvas
import com.example.ui.theme.ObsidianOutline
import com.example.ui.theme.SignalRose
import com.example.ui.theme.StreamCyan
import com.example.ui.theme.SubtitleEmerald
import kotlin.math.abs

/**
 * Smart Auto-Sync Detection & One-Tap Correction panel embedded inside the Audio Sync section
 * of [TracksSheet]. Displays MKV container track-duration / FPS drift audits, real-time
 * Speech-to-Subtitle cross-correlation status, Bluetooth A2DP output latency detection, and
 * one-tap actions for both touch and TV D-pad remote control.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AutoSyncAnalyzerPanel(
    snapshot: AutoSyncSnapshot,
    currentAudioDelayMs: Long,
    autoSyncEnabled: Boolean = true,
    onToggleAutoSyncEnabled: (Boolean) -> Unit = {},
    onScanNow: () -> Unit,
    onApplyToAudio: (Long) -> Unit,
    onApplyToSubtitles: (Long) -> Unit,
    onToggleProgressiveFpsDrift: () -> Unit,
    onApplyBluetoothPreset: () -> Unit,
    modifier: Modifier = Modifier
) {
    val effectiveStatus = if (!autoSyncEnabled) AutoSyncStatus.DISABLED else snapshot.status
    val accentColor = when (effectiveStatus) {
        AutoSyncStatus.DISABLED -> ObsidianOutline
        AutoSyncStatus.IN_SYNC -> SubtitleEmerald
        AutoSyncStatus.DRIFT_DETECTED -> CinemaAmber
        AutoSyncStatus.CONTAINER_WARNING -> SignalRose
        AutoSyncStatus.LISTENING -> StreamCyan
        AutoSyncStatus.IDLE -> StreamCyan
    }

    val statusIcon = when (effectiveStatus) {
        AutoSyncStatus.IN_SYNC -> Icons.Rounded.CheckCircle
        AutoSyncStatus.DRIFT_DETECTED, AutoSyncStatus.CONTAINER_WARNING -> Icons.Rounded.Warning
        else -> Icons.Rounded.AutoAwesome
    }

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .testTag("auto_sync_analyzer_panel"),
        shape = RoundedCornerShape(12.dp),
        color = ObsidianCanvas.copy(alpha = 0.72f),
        border = BorderStroke(1.dp, accentColor.copy(alpha = if (autoSyncEnabled) 0.45f else 0.35f))
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            // Header + Status Badge + ON/OFF Switch
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(
                        imageVector = statusIcon,
                        contentDescription = null,
                        tint = if (autoSyncEnabled) accentColor else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(16.dp)
                    )
                    Text(
                        text = stringResource(R.string.auto_sync_detector_title),
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Surface(
                        shape = RoundedCornerShape(6.dp),
                        color = accentColor.copy(alpha = 0.18f),
                        border = BorderStroke(0.75.dp, accentColor.copy(alpha = 0.55f))
                    ) {
                        Text(
                            text = effectiveStatus.label,
                            fontFamily = JetBrainsMonoFamily,
                            style = MaterialTheme.typography.labelSmall,
                            color = if (autoSyncEnabled) accentColor else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier
                                .padding(horizontal = 6.dp, vertical = 2.dp)
                                .testTag("auto_sync_status_badge")
                        )
                    }
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    if (autoSyncEnabled) {
                        OutlinedButton(
                            onClick = onScanNow,
                            shape = RoundedCornerShape(8.dp),
                            border = BorderStroke(1.dp, ObsidianOutline),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .tvFocusHighlight(shape = RoundedCornerShape(8.dp))
                                .testTag("auto_sync_scan_button")
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Refresh,
                                contentDescription = "Scan audio and subtitle sync",
                                tint = StreamCyan,
                                modifier = Modifier.size(14.dp)
                            )
                            Spacer(Modifier.width(4.dp))
                            Text("Scan", style = MaterialTheme.typography.labelSmall)
                        }
                    }

                    Switch(
                        checked = autoSyncEnabled,
                        onCheckedChange = onToggleAutoSyncEnabled,
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = Color(0xFF061610),
                            checkedTrackColor = StreamCyan
                        ),
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .tvFocusHighlight(shape = RoundedCornerShape(16.dp))
                            .testTag("auto_sync_enabled_switch")
                    )
                }
            }

            if (!autoSyncEnabled) {
                Text(
                    text = stringResource(R.string.auto_sync_disabled_subtitle),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.testTag("auto_sync_disabled_hint")
                )
                return@Column
            }

            // Primary headline finding
            Text(
                text = snapshot.headline,
                style = MaterialTheme.typography.bodySmall,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.testTag("auto_sync_headline")
            )

            // Progress bar while collecting initial dialogue window
            if (snapshot.status == AutoSyncStatus.LISTENING &&
                snapshot.requiredDialogueSeconds > 0 &&
                snapshot.collectedDialogueSeconds < snapshot.requiredDialogueSeconds
            ) {
                val frac = (snapshot.collectedDialogueSeconds.toFloat() /
                    snapshot.requiredDialogueSeconds.toFloat()).coerceIn(0.05f, 1f)
                LinearProgressIndicator(
                    progress = { frac },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(4.dp),
                    color = StreamCyan,
                    trackColor = ObsidianOutline.copy(alpha = 0.4f)
                )
            }

            // Container / PTS / Route detail line
            if (snapshot.detail.isNotBlank()) {
                Text(
                    text = snapshot.detail,
                    fontFamily = JetBrainsMonoFamily,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.testTag("auto_sync_detail")
                )
            }

            // One-tap Action Chips
            val suggestedAudio = snapshot.suggestedAudioDelayMs
            val suggestedSub = snapshot.suggestedSubtitleShiftMs
            val hasFpsDrift = snapshot.mkvAudit.fpsDriftKind != FpsDriftKind.NONE
            val showBtPreset = snapshot.audioOutputRoute == AudioOutputRoute.BLUETOOTH_A2DP &&
                abs(currentAudioDelayMs) < 50L

            if (suggestedAudio != null || suggestedSub != null || hasFpsDrift || showBtPreset) {
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    if (suggestedAudio != null) {
                        Button(
                            onClick = { onApplyToAudio(suggestedAudio) },
                            shape = RoundedCornerShape(10.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = CinemaAmber,
                                contentColor = Color(0xFF0A0A0D)
                            ),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .tvFocusHighlight(shape = RoundedCornerShape(10.dp))
                                .testTag("auto_sync_apply_audio_button")
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.GraphicEq,
                                contentDescription = null,
                                modifier = Modifier.size(15.dp)
                            )
                            Spacer(Modifier.width(5.dp))
                            Text(
                                text = "Fix Audio (${AudioDelayMath.formatDelayLabel(suggestedAudio)})",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1
                            )
                        }
                    }

                    if (suggestedSub != null) {
                        OutlinedButton(
                            onClick = { onApplyToSubtitles(suggestedSub) },
                            shape = RoundedCornerShape(10.dp),
                            border = BorderStroke(1.dp, SubtitleEmerald.copy(alpha = 0.75f)),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .tvFocusHighlight(shape = RoundedCornerShape(10.dp))
                                .testTag("auto_sync_apply_subtitle_button")
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Subtitles,
                                contentDescription = null,
                                tint = SubtitleEmerald,
                                modifier = Modifier.size(15.dp)
                            )
                            Spacer(Modifier.width(5.dp))
                            Text(
                                text = "Fix Subtitles (${AudioDelayMath.formatDelayLabel(suggestedSub)})",
                                style = MaterialTheme.typography.labelMedium,
                                color = SubtitleEmerald,
                                maxLines = 1
                            )
                        }
                    }

                    if (hasFpsDrift) {
                        val active = snapshot.progressiveFpsDriftActive
                        OutlinedButton(
                            onClick = onToggleProgressiveFpsDrift,
                            shape = RoundedCornerShape(10.dp),
                            border = BorderStroke(
                                1.dp,
                                if (active) SubtitleEmerald else CinemaAmber.copy(alpha = 0.75f)
                            ),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .tvFocusHighlight(shape = RoundedCornerShape(10.dp))
                                .testTag("auto_sync_fps_drift_toggle")
                        ) {
                            Text(
                                text = if (active) "24→23.976 Drift Fix: ON" else "Track 24→23.976 Drift",
                                style = MaterialTheme.typography.labelMedium,
                                color = if (active) SubtitleEmerald else CinemaAmber,
                                maxLines = 1
                            )
                        }
                    }

                    if (showBtPreset) {
                        OutlinedButton(
                            onClick = onApplyBluetoothPreset,
                            shape = RoundedCornerShape(10.dp),
                            border = BorderStroke(1.dp, StreamCyan.copy(alpha = 0.75f)),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .tvFocusHighlight(shape = RoundedCornerShape(10.dp))
                                .testTag("auto_sync_bluetooth_preset_button")
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Headphones,
                                contentDescription = null,
                                tint = StreamCyan,
                                modifier = Modifier.size(15.dp)
                            )
                            Spacer(Modifier.width(5.dp))
                            Text(
                                text = "BT Lip-Sync (-${snapshot.audioOutputRoute.typicalLatencyMs}ms)",
                                style = MaterialTheme.typography.labelMedium,
                                color = StreamCyan,
                                maxLines = 1
                            )
                        }
                    }
                }
            }
        }
    }
}

/**
 * Compact Auto-Sync pill shown inside [SubtitleSheet]'s Subtitle Sync section so users can
 * detect and one-tap align embedded or external captions directly from Subtitle settings.
 */
@Composable
fun SubtitleAutoSyncCompactRow(
    snapshot: AutoSyncSnapshot,
    autoSyncEnabled: Boolean = true,
    onToggleAutoSyncEnabled: (Boolean) -> Unit = {},
    onScanNow: () -> Unit,
    onApplyToSubtitles: (Long) -> Unit,
    modifier: Modifier = Modifier
) {
    val suggestedSub = if (autoSyncEnabled) snapshot.suggestedSubtitleShiftMs else null
    val accent = when {
        !autoSyncEnabled -> ObsidianOutline
        suggestedSub != null -> CinemaAmber
        snapshot.status == AutoSyncStatus.IN_SYNC -> SubtitleEmerald
        else -> StreamCyan
    }

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .testTag("subtitle_auto_sync_row"),
        shape = RoundedCornerShape(10.dp),
        color = ObsidianCanvas.copy(alpha = 0.65f),
        border = BorderStroke(1.dp, accent.copy(alpha = 0.45f))
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Icon(
                imageVector = Icons.Rounded.AutoAwesome,
                contentDescription = null,
                tint = if (autoSyncEnabled) accent else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(16.dp)
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = if (autoSyncEnabled) "Auto Speech-Sync" else "Auto Speech-Sync · Off",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = if (autoSyncEnabled) {
                        snapshot.headline
                    } else {
                        "Turn on to auto-detect speech & caption drift"
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
            if (autoSyncEnabled) {
                if (suggestedSub != null) {
                    Button(
                        onClick = { onApplyToSubtitles(suggestedSub) },
                        shape = RoundedCornerShape(8.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = SubtitleEmerald,
                            contentColor = Color(0xFF0A0A0D)
                        ),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .tvFocusHighlight(shape = RoundedCornerShape(8.dp))
                            .testTag("subtitle_auto_sync_apply_button")
                    ) {
                        Text(
                            text = "Apply ${AudioDelayMath.formatDelayLabel(suggestedSub)}",
                            fontFamily = JetBrainsMonoFamily,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1
                        )
                    }
                } else {
                    OutlinedButton(
                        onClick = onScanNow,
                        shape = RoundedCornerShape(8.dp),
                        border = BorderStroke(1.dp, ObsidianOutline),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .tvFocusHighlight(shape = RoundedCornerShape(8.dp))
                            .testTag("subtitle_auto_sync_scan_button")
                    ) {
                        Text("Scan", style = MaterialTheme.typography.labelSmall)
                    }
                }
            }
            Switch(
                checked = autoSyncEnabled,
                onCheckedChange = onToggleAutoSyncEnabled,
                colors = SwitchDefaults.colors(
                    checkedThumbColor = Color(0xFF061610),
                    checkedTrackColor = StreamCyan
                ),
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .tvFocusHighlight(shape = RoundedCornerShape(16.dp))
                    .testTag("subtitle_auto_sync_enabled_switch")
            )
        }
    }
}
