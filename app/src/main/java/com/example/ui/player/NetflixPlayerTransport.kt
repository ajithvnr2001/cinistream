package com.example.ui.player

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.FastForward
import androidx.compose.material.icons.rounded.FastRewind
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.HighQuality
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.ui.components.tvFocusHighlight
import com.example.ui.theme.CinemaAmber
import com.example.ui.theme.JetBrainsMonoFamily
import kotlinx.coroutines.launch
import kotlin.math.cos
import kotlin.math.sin

/**
 * Netflix-inspired cinema center transport cluster:
 * - Crisp pure-white iconography with subtle translucent circular press/hover rings (no heavy solid blobs).
 * - Dynamic seek interval arrows reflecting [seekIntervalSeconds] (5s, 10s, 15s, 30s) with directional kick.
 * - Stays mounted & interactive during [isBuffering], displaying an orbiting progress ring on Play/Pause.
 * - Context-aware Previous/Next flanking buttons for Series, Movie Collections, and M3U playlists.
 */
@Composable
internal fun NetflixCenterTransport(
    isPlaying: Boolean,
    isBuffering: Boolean,
    isTv: Boolean,
    seekIntervalSeconds: Int,
    playlistNav: PlaylistTransportNavState,
    playPauseFocusRequester: FocusRequester,
    onRewind: () -> Unit,
    onTogglePlayPause: () -> Unit,
    onForward: () -> Unit,
    onPreviousItem: () -> Unit,
    onNextItem: () -> Unit,
    modifier: Modifier = Modifier
) {
    val safeInterval = seekIntervalSeconds.coerceIn(5, 60)

    BoxWithConstraints(
        modifier = modifier,
        contentAlignment = Alignment.Center
    ) {
        val compactFiveButton = !isTv && playlistNav.showPrevNext && maxWidth < 430.dp
        val buttonSpacing = when {
            isTv && playlistNav.showPrevNext -> 28.dp
            isTv -> 44.dp
            compactFiveButton -> 6.dp
            playlistNav.showPrevNext -> 16.dp
            else -> 32.dp
        }
        val playSize = when {
            isTv -> 88.dp
            compactFiveButton -> 66.dp
            else -> 80.dp
        }
        val playIconSize = when {
            isTv -> 54.dp
            compactFiveButton -> 40.dp
            else -> 48.dp
        }
        val seekSize = when {
            isTv -> 72.dp
            compactFiveButton -> 54.dp
            else -> 64.dp
        }
        val seekIconSize = when {
            isTv -> 44.dp
            compactFiveButton -> 34.dp
            else -> 40.dp
        }
        val skipSize = when {
            isTv -> 60.dp
            compactFiveButton -> 48.dp
            else -> 52.dp
        }
        val skipIconSize = when {
            isTv -> 34.dp
            compactFiveButton -> 26.dp
            else -> 30.dp
        }
        val horizontalPad = when {
            isTv -> 28.dp
            compactFiveButton -> 8.dp
            else -> 18.dp
        }

        // Subtle radial scrim behind the transport cluster so crisp white icons stay readable
        // over sunlit/snow video frames without painting opaque dark circles behind every button.
        Box(
            modifier = Modifier
                .background(
                    brush = Brush.radialGradient(
                        colors = listOf(
                            Color.Black.copy(alpha = 0.44f),
                            Color.Black.copy(alpha = 0.18f),
                            Color.Transparent
                        )
                    ),
                    shape = RoundedCornerShape(96.dp)
                )
                .padding(horizontal = horizontalPad, vertical = 14.dp),
            contentAlignment = Alignment.Center
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(buttonSpacing)
            ) {
                if (playlistNav.showPrevNext) {
                    val prevCd = when {
                        playlistNav.isM3uQueue -> stringResource(R.string.cd_channel_prev)
                        playlistNav.isCollection -> stringResource(R.string.cd_prev_film)
                        else -> stringResource(R.string.cd_prev_episode)
                    }
                    NetflixSkipButton(
                        icon = Icons.Rounded.SkipPrevious,
                        contentDescription = prevCd,
                        enabled = playlistNav.hasPrevious,
                        buttonSize = skipSize,
                        iconSize = skipIconSize,
                        testTag = "player_prev_item_button",
                        onClick = onPreviousItem
                    )
                }

                NetflixSeekIntervalButton(
                    isForward = false,
                    intervalSeconds = safeInterval,
                    buttonSize = seekSize,
                    iconSize = seekIconSize,
                    testTag = "player_rewind_button",
                    onClick = onRewind
                )

                NetflixPlayPauseButton(
                    isPlaying = isPlaying,
                    isBuffering = isBuffering,
                    buttonSize = playSize,
                    iconSize = playIconSize,
                    focusRequester = playPauseFocusRequester,
                    onClick = onTogglePlayPause
                )

                NetflixSeekIntervalButton(
                    isForward = true,
                    intervalSeconds = safeInterval,
                    buttonSize = seekSize,
                    iconSize = seekIconSize,
                    testTag = "player_forward_button",
                    onClick = onForward
                )

                if (playlistNav.showPrevNext) {
                    val nextCd = when {
                        playlistNav.isM3uQueue -> stringResource(R.string.cd_channel_next)
                        playlistNav.isCollection -> stringResource(R.string.cd_next_film)
                        else -> stringResource(R.string.cd_next_episode)
                    }
                    NetflixSkipButton(
                        icon = Icons.Rounded.SkipNext,
                        contentDescription = nextCd,
                        enabled = playlistNav.hasNext,
                        buttonSize = skipSize,
                        iconSize = skipIconSize,
                        testTag = "player_next_item_button",
                        onClick = onNextItem
                    )
                }
            }
        }
    }
}

@Composable
private fun NetflixPlayPauseButton(
    isPlaying: Boolean,
    isBuffering: Boolean,
    buttonSize: Dp,
    iconSize: Dp,
    focusRequester: FocusRequester,
    onClick: () -> Unit
) {
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()
    val isHovered by interactionSource.collectIsHoveredAsState()
    var isFocused by remember { mutableStateOf(false) }

    val scale by animateFloatAsState(
        targetValue = if (isPressed) 0.89f else 1f,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioMediumBouncy,
            stiffness = Spring.StiffnessMedium
        ),
        label = "netflixPlayPauseScale"
    )
    val ringAlpha by animateFloatAsState(
        targetValue = when {
            isPressed -> 0.24f
            isHovered || isFocused -> 0.14f
            else -> 0.0f
        },
        animationSpec = tween(durationMillis = 150),
        label = "netflixPlayPauseRingAlpha"
    )
    val borderAlpha by animateFloatAsState(
        targetValue = when {
            isPressed -> 0.50f
            isHovered -> 0.30f
            else -> 0.0f
        },
        animationSpec = tween(durationMillis = 150),
        label = "netflixPlayPauseBorderAlpha"
    )

    val cdPlayPause = stringResource(R.string.cd_play_pause)

    Box(
        modifier = Modifier
            .size(buttonSize)
            .scale(scale)
            .focusRequester(focusRequester)
            .tvFocusHighlight(
                shape = CircleShape,
                borderColor = CinemaAmber,
                borderWidth = 2.5.dp,
                focusedScale = 1.08f,
                onFocusStateChanged = { isFocused = it }
            )
            .clip(CircleShape)
            .background(Color.White.copy(alpha = ringAlpha))
            .then(
                if (borderAlpha > 0.01f && !isFocused) {
                    Modifier.border(1.25.dp, Color.White.copy(alpha = borderAlpha), CircleShape)
                } else {
                    Modifier
                }
            )
            .clickable(
                interactionSource = interactionSource,
                indication = ripple(bounded = true, color = Color.White),
                role = Role.Button,
                onClick = onClick
            )
            .semantics { contentDescription = cdPlayPause }
            .testTag("player_play_pause_button"),
        contentAlignment = Alignment.Center
    ) {
        if (isBuffering) {
            CircularProgressIndicator(
                modifier = Modifier
                    .size(buttonSize - 10.dp)
                    .testTag("player_transport_buffering_ring"),
                color = Color.White,
                trackColor = Color.White.copy(alpha = 0.20f),
                strokeWidth = 3.dp
            )
        }

        AnimatedContent(
            targetState = isPlaying,
            transitionSpec = {
                (fadeIn(tween(150)) + scaleIn(initialScale = 0.82f, animationSpec = tween(150)))
                    .togetherWith(fadeOut(tween(120)) + scaleOut(targetScale = 0.82f, animationSpec = tween(120)))
            },
            label = "netflixPlayPauseMorph"
        ) { playing ->
            Icon(
                imageVector = if (playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                contentDescription = null,
                tint = Color.White.copy(alpha = if (isBuffering) 0.72f else 1f),
                modifier = Modifier.size(if (isBuffering) iconSize * 0.78f else iconSize)
            )
        }
    }
}

@Composable
private fun NetflixSeekIntervalButton(
    isForward: Boolean,
    intervalSeconds: Int,
    buttonSize: Dp,
    iconSize: Dp,
    testTag: String,
    onClick: () -> Unit
) {
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()
    val isHovered by interactionSource.collectIsHoveredAsState()
    var isFocused by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val kickAngle = remember { Animatable(0f) }

    val scale by animateFloatAsState(
        targetValue = if (isPressed) 0.90f else 1f,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioMediumBouncy,
            stiffness = Spring.StiffnessMedium
        ),
        label = "netflixSeekScale"
    )
    val ringAlpha by animateFloatAsState(
        targetValue = when {
            isPressed -> 0.22f
            isHovered || isFocused -> 0.13f
            else -> 0.0f
        },
        animationSpec = tween(durationMillis = 140),
        label = "netflixSeekRingAlpha"
    )
    val borderAlpha by animateFloatAsState(
        targetValue = when {
            isPressed -> 0.44f
            isHovered -> 0.28f
            else -> 0.0f
        },
        animationSpec = tween(durationMillis = 140),
        label = "netflixSeekBorderAlpha"
    )

    val cd = pluralStringResource(
        if (isForward) R.plurals.cd_forward_seconds else R.plurals.cd_rewind_seconds,
        intervalSeconds,
        intervalSeconds
    )

    Box(
        modifier = Modifier
            .size(buttonSize)
            .scale(scale)
            .tvFocusHighlight(
                shape = CircleShape,
                borderColor = CinemaAmber,
                borderWidth = 2.dp,
                focusedScale = 1.08f,
                onFocusStateChanged = { isFocused = it }
            )
            .clip(CircleShape)
            .background(Color.White.copy(alpha = ringAlpha))
            .then(
                if (borderAlpha > 0.01f && !isFocused) {
                    Modifier.border(1.dp, Color.White.copy(alpha = borderAlpha), CircleShape)
                } else {
                    Modifier
                }
            )
            .clickable(
                interactionSource = interactionSource,
                indication = ripple(bounded = true, color = Color.White),
                role = Role.Button,
                onClick = {
                    scope.launch {
                        kickAngle.snapTo(if (isForward) 20f else -20f)
                        kickAngle.animateTo(
                            targetValue = 0f,
                            animationSpec = spring(
                                dampingRatio = Spring.DampingRatioMediumBouncy,
                                stiffness = Spring.StiffnessMediumLow
                            )
                        )
                    }
                    onClick()
                }
            )
            .semantics { contentDescription = cd }
            .testTag(testTag),
        contentAlignment = Alignment.Center
    ) {
        NetflixCurvedSeekIcon(
            isForward = isForward,
            intervalSeconds = intervalSeconds,
            iconSize = iconSize,
            rotationDegrees = kickAngle.value
        )
    }
}

/**
 * Crisp Netflix-style curved seek arrow with dynamically rendered tabular numeral
 * so 5s, 10s, 15s, and 30s intervals all share identical stroke precision.
 */
@Composable
internal fun NetflixCurvedSeekIcon(
    isForward: Boolean,
    intervalSeconds: Int,
    iconSize: Dp,
    rotationDegrees: Float = 0f,
    tint: Color = Color.White
) {
    Box(
        modifier = Modifier.size(iconSize),
        contentAlignment = Alignment.Center
    ) {
        Canvas(
            modifier = Modifier
                .size(iconSize)
                .graphicsLayer { rotationZ = rotationDegrees }
        ) {
            val strokePx = size.minDimension * 0.072f
            val inset = strokePx * 1.9f
            val arcDiameter = size.minDimension - inset * 2f
            val topLeft = Offset(inset, inset)
            val arcSize = Size(arcDiameter, arcDiameter)

            // Open circular arc leaving a crisp ~78° gap near the top where the arrowhead sits
            val startAngle = if (isForward) -64f else -116f
            val sweepAngle = if (isForward) 284f else -284f

            drawArc(
                color = tint,
                startAngle = startAngle,
                sweepAngle = sweepAngle,
                useCenter = false,
                topLeft = topLeft,
                size = arcSize,
                style = Stroke(width = strokePx, cap = StrokeCap.Round)
            )

            // Crisp arrowhead at the top tip of the arc
            val radius = arcDiameter / 2f
            val center = Offset(size.width / 2f, size.height / 2f)
            val tipAngleRad = Math.toRadians(startAngle.toDouble())
            val tip = Offset(
                x = center.x + radius * cos(tipAngleRad).toFloat(),
                y = center.y + radius * sin(tipAngleRad).toFloat()
            )
            // Tangent direction at the arrow tip pointing into the gap
            val headSize = size.minDimension * 0.21f
            val dirSign = if (isForward) 1f else -1f
            val arrowPath = Path().apply {
                moveTo(tip.x + dirSign * headSize * 0.30f, tip.y - headSize * 0.10f)
                lineTo(tip.x - dirSign * headSize * 0.62f, tip.y - headSize * 0.56f)
                lineTo(tip.x - dirSign * headSize * 0.34f, tip.y + headSize * 0.50f)
                close()
            }
            drawPath(path = arrowPath, color = tint)
        }

        Text(
            text = intervalSeconds.toString(),
            fontFamily = JetBrainsMonoFamily,
            fontWeight = FontWeight.Bold,
            fontSize = if (intervalSeconds >= 10) 12.sp else 13.sp,
            color = tint,
            maxLines = 1,
            modifier = Modifier
                .padding(top = 2.dp)
                .testTag(if (isForward) "player_forward_interval_label" else "player_rewind_interval_label")
        )
    }
}

@Composable
private fun NetflixSkipButton(
    icon: ImageVector,
    contentDescription: String,
    enabled: Boolean,
    buttonSize: Dp,
    iconSize: Dp,
    testTag: String,
    onClick: () -> Unit
) {
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()
    val isHovered by interactionSource.collectIsHoveredAsState()
    var isFocused by remember { mutableStateOf(false) }

    val scale by animateFloatAsState(
        targetValue = if (isPressed && enabled) 0.90f else 1f,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioMediumBouncy,
            stiffness = Spring.StiffnessMedium
        ),
        label = "netflixSkipScale"
    )
    val ringAlpha by animateFloatAsState(
        targetValue = when {
            !enabled -> 0.0f
            isPressed -> 0.20f
            isHovered || isFocused -> 0.13f
            else -> 0.0f
        },
        animationSpec = tween(durationMillis = 140),
        label = "netflixSkipRingAlpha"
    )

    Box(
        modifier = Modifier
            .size(buttonSize)
            .minimumInteractiveComponentSize()
            .scale(scale)
            .then(
                if (enabled) {
                    Modifier.tvFocusHighlight(
                        shape = CircleShape,
                        borderColor = CinemaAmber,
                        borderWidth = 2.dp,
                        focusedScale = 1.08f,
                        onFocusStateChanged = { isFocused = it }
                    )
                } else {
                    Modifier
                }
            )
            .clip(CircleShape)
            .background(Color.White.copy(alpha = ringAlpha))
            .then(
                if (enabled) {
                    Modifier.clickable(
                        interactionSource = interactionSource,
                        indication = ripple(bounded = true, color = Color.White),
                        role = Role.Button,
                        onClick = onClick
                    )
                } else {
                    Modifier
                }
            )
            .semantics { this.contentDescription = contentDescription }
            .testTag(testTag),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = Color.White.copy(alpha = if (enabled) 0.96f else 0.30f),
            modifier = Modifier.size(iconSize)
        )
    }
}

/**
 * Side-anchored cumulative seek HUD pulse (left for rewind, right for forward)
 * so rapid taps stack cleanly (-10s -> -20s -> -30s) without colliding with Play/Pause.
 */
@Composable
internal fun NetflixSideSeekHud(
    seekState: SeekAccumulationState,
    isForward: Boolean,
    modifier: Modifier = Modifier
) {
    val visible = seekState.isActive && ((isForward && seekState.direction > 0) || (!isForward && seekState.direction < 0))
    AnimatedVisibility(
        visible = visible,
        enter = fadeIn(tween(120)) + scaleIn(initialScale = 0.88f, animationSpec = tween(140)),
        exit = fadeOut(tween(180)) + scaleOut(targetScale = 0.92f, animationSpec = tween(180)),
        modifier = modifier
    ) {
        Surface(
            shape = RoundedCornerShape(28.dp),
            color = Color.Black.copy(alpha = 0.68f),
            border = BorderStroke(1.dp, Color.White.copy(alpha = 0.24f)),
            modifier = Modifier.testTag(if (isForward) "player_seek_hud_right" else "player_seek_hud_left")
        ) {
            Column(
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 12.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Icon(
                    imageVector = if (isForward) Icons.Rounded.FastForward else Icons.Rounded.FastRewind,
                    contentDescription = null,
                    tint = Color.White,
                    modifier = Modifier.size(26.dp)
                )
                Text(
                    text = seekState.formattedLabel(),
                    fontFamily = JetBrainsMonoFamily,
                    fontWeight = FontWeight.Bold,
                    style = MaterialTheme.typography.titleMedium,
                    color = Color.White
                )
            }
        }
    }
}

/**
 * Combined Audio + Video Resolution icon lockup for the bottom bar pill and sheet header.
 */
@Composable
internal fun CombinedAudioQualityIcon(
    tint: Color,
    accentTint: Color = CinemaAmber,
    iconSize: Dp = 16.dp,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier.testTag("combined_audio_quality_icon"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        Icon(
            imageVector = Icons.Rounded.GraphicEq,
            contentDescription = null,
            tint = accentTint,
            modifier = Modifier.size(iconSize)
        )
        Icon(
            imageVector = Icons.Rounded.HighQuality,
            contentDescription = null,
            tint = tint,
            modifier = Modifier.size(iconSize)
        )
    }
}
