package com.example.ui.player

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.model.JsonPlaylistItem
import com.example.player.PlaybackProgressState
import com.example.player.YouTubeUrlParser
import com.example.ui.components.tvFocusHighlight
import com.example.ui.theme.CinemaAmber
import com.example.ui.theme.ObsidianSurface
import com.example.ui.theme.ObsidianSurfaceHigh
import com.example.viewmodel.ActiveMediaSession
import kotlinx.coroutines.flow.StateFlow

/** One player and one set of on-video controls. The dock has its own layout space. */
@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
@Composable
internal fun YouTubePlayback(
    session: ActiveMediaSession,
    videoId: String,
    controller: YouTubePlayerController,
    progress: StateFlow<PlaybackProgressState>,
    error: String?,
    series: JsonPlaylistItem?,
    hasNext: Boolean,
    isTv: Boolean,
    isInPip: Boolean,
    browsing: Boolean,
    seekStepSeconds: Int,
    isFavorited: Boolean,
    onFavorite: (() -> Unit)?,
    onOpenQueue: () -> Unit,
    onOpenCatalog: (() -> Unit)?,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    onRetry: () -> Unit,
    onExit: () -> Unit,
    onUpdate: (Boolean, Boolean, Long, Long) -> Unit,
    onEnded: (String, Long) -> Unit,
    onError: (String, Int, String, Boolean) -> Unit
) {
    val context = LocalContext.current
    val input = LocalInputModeManager.current
    val primary = remember { FocusRequester() }
    var full by remember { mutableStateOf(false) }
    var exploring by remember { mutableStateOf(false) }
    var quality by remember { mutableStateOf<String?>(null) }
    var sharePosition by remember { mutableStateOf<Long?>(null) }
    val hidden = browsing || sharePosition != null
    val previous = remember(series, session.episodeId) {
        if (series?.isCollection == true) series.findPreviousCollectionMovie(session.episodeId) != null
        else series?.findPreviousEpisode(session.episodeId) != null
    }
    val open: () -> Unit = {
        if (YouTubeUrlParser.isValidVideoId(videoId)) {
            controller.pause()
            val position = progress.value.currentPositionMs
            if (!openYouTube(context, videoId, position)) sharePosition = position
        }
    }
    BackHandler(enabled = !hidden) {
        when {
            exploring -> exploring = false
            full -> full = false
            else -> onExit()
        }
    }
    LaunchedEffect(error, hidden, full, exploring, isInPip) {
        if (hidden || isInPip) return@LaunchedEffect
        if (error != null) {
            full = false
            exploring = false
            return@LaunchedEffect
        }
        if (isTv) input.requestInputMode(InputMode.Keyboard)
        withFrameNanos { }
        if (exploring || full) controller.focusControls()
        else if (isTv || input.inputMode == InputMode.Keyboard) runCatching { primary.requestFocus() }
    }
    BoxWithConstraints(
        Modifier.fillMaxSize().background(Color.Black).windowInsetsPadding(WindowInsets.displayCutout)
            .onPreviewKeyEvent { event ->
                if (hidden || event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                when (event.key) {
                    Key.MediaNext -> if (hasNext) onNext() else return@onPreviewKeyEvent false
                    Key.MediaPrevious -> if (previous) onPrevious() else return@onPreviewKeyEvent false
                    Key.MediaPlayPause -> controller.togglePlayPause()
                    Key.MediaPlay -> controller.play()
                    Key.MediaPause -> controller.pause()
                    Key.MediaRewind, Key.MediaSkipBackward -> controller.seekBy(-seekStepSeconds * 1_000L)
                    Key.MediaFastForward, Key.MediaSkipForward -> controller.seekBy(seekStepSeconds * 1_000L)
                    Key.DirectionLeft, Key.DirectionRight -> {
                        if (!exploring) return@onPreviewKeyEvent false
                        controller.traverseControls(event.key == Key.DirectionLeft)
                    }
                    else -> return@onPreviewKeyEvent false
                }
                true
            }
    ) {
        val expanded = (full || isInPip) && error == null
        val portrait = !expanded && maxHeight > maxWidth && maxHeight >= 500.dp
        val portraitHeight = (maxWidth * 9 / 16).coerceAtLeast(200.dp)
        val failure = when {
            error != null -> error
            maxWidth < 200.dp || maxHeight < (if (expanded) 200.dp else 264.dp) ->
                "Make this window larger to use the YouTube player, or open the video in YouTube."
            else -> null
        }
        Column(Modifier.fillMaxSize().background(ObsidianSurface)) {
            if (failure != null) {
                // Dispose the failed WebView so it cannot steal focus or emit late playback events.
                Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
                    YouTubeRecovery(session.title, failure, onRetry, open)
                }
            } else {
                val viewport = if (portrait) Modifier.height(portraitHeight)
                    else Modifier.weight(1f)
                YouTubePlayerSurfaceHost(
                    videoId, session.startPositionMs, session.sessionGeneration, controller,
                    browsing = hidden, onQuality = { quality = it }, onPlaybackUpdate = onUpdate,
                    onPlaybackEnded = onEnded, onPlaybackError = onError, modifier = viewport.fillMaxWidth()
                )
            }
            if (!expanded) {
                Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())) {
                    Row(
                        modifier = Modifier.fillMaxWidth().background(ObsidianSurfaceHigh)
                            .horizontalScroll(rememberScrollState()).padding(horizontal = if (isTv) 22.dp else 8.dp)
                            .heightIn(min = 60.dp).testTag("youtube_dock"),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        if (failure == null && exploring) {
                            DockAction("Done", "done") { exploring = false }
                            Text(if (isTv) "← / → Move  ·  OK Select  ·  Back Done     Settings  ›  Quality"
                                else "YouTube settings  ›  Quality", style = MaterialTheme.typography.labelLarge, color = CinemaAmber)
                            DockAction("Open in YouTube", "open", onClick = open)
                        } else {
                            if (failure == null) {
                                DockAction(quality?.let { "Quality · $it" } ?: "Quality", "quality", Modifier.focusRequester(primary)) {
                                    exploring = true
                                }
                            }
                            if (series != null) {
                                DockAction("Queue", "queue", onClick = onOpenQueue)
                                if (previous) DockAction("Previous", "previous", onClick = onPrevious)
                                if (hasNext) DockAction("Next", "next", onClick = onNext)
                            }
                            if (onOpenCatalog != null) DockAction("Catalog", "catalog", onClick = onOpenCatalog)
                            if (failure == null) {
                                DockAction("Full screen", "full") { full = true }
                                DockAction("Open in YouTube", "open", onClick = open)
                            }
                            if (onFavorite != null) DockAction(if (isFavorited) "Saved" else "Watchlist", "save", onClick = onFavorite)
                            DockAction("Back", "exit", onClick = onExit)
                        }
                    }
                    if (portrait && failure == null) {
                        Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(if (session.isYouTubeMusic) "YouTube Music" else "YouTube",
                                color = CinemaAmber, style = MaterialTheme.typography.titleMedium)
                            Text("Tap the video, then Settings › Quality. Options depend on the video and device. Swipe the toolbar for more actions.",
                                color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
                            if (series != null) Text("Queue order · ${series.sortOrder.label}",
                                color = Color.White, style = MaterialTheme.typography.labelLarge)
                        }
                    }
                }
            }
        }
    }
    sharePosition?.let { YouTubeLinkDialog(videoId, it) { sharePosition = null } }
}

@Composable
private fun DockAction(label: String, tag: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val shape = RoundedCornerShape(12.dp)
    val setting = tag == "quality"
    Surface(onClick = onClick, modifier = modifier.tvFocusHighlight(shape).testTag("youtube_$tag"),
        shape = shape, color = if (setting) CinemaAmber.copy(alpha = .16f) else ObsidianSurface,
        contentColor = if (setting) CinemaAmber else Color.White) {
        Row(Modifier.heightIn(min = 46.dp).padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            if (setting) Icon(Icons.Rounded.Settings, null)
            Text(label, style = MaterialTheme.typography.labelLarge, maxLines = 1)
        }
    }
}

@Composable
internal fun YouTubeRecovery(title: String, message: String, onRetry: () -> Unit, onOpen: () -> Unit) {
    val retry = rememberRecoveryFocus(message)
    Column(Modifier.verticalScroll(rememberScrollState()).padding(20.dp).testTag("youtube_recovery"),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(title, style = MaterialTheme.typography.titleLarge, color = Color.White, maxLines = 2, overflow = TextOverflow.Ellipsis)
        Text(message, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Button(onClick = onRetry, modifier = Modifier.focusRequester(retry).tvFocusHighlight().testTag("youtube_retry")) {
                Text("Retry")
            }
            OutlinedButton(onClick = onOpen, modifier = Modifier.tvFocusHighlight().testTag("youtube_open")) {
                Text("Open in YouTube")
            }
        }
    }
}
