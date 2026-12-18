package com.example.ui.player

import android.os.Build
import android.view.WindowManager
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.ui.components.rememberIsAndroidTv
import com.example.ui.components.tvFocusHighlight
import com.example.ui.components.tvSheetScrollBoundary
import com.example.ui.theme.CinemaAmber
import com.example.ui.theme.ObsidianSurface
import com.example.ui.theme.ObsidianSurfaceHigh

/** Material 3's bottom sheet registers Back above the IME on Android 13+. A full-height
 * dialog gives the keyboard first refusal, keeping both the search and its results intact. */
@Composable
internal fun BrowsePanel(onDismiss: () -> Unit, content: @Composable () -> Unit) {
    // Compose 1.7 measures custom-width dialogs using screenHeightDp. On Android 15+
    // that includes the system bars, but the floating window still excludes them.
    // Constrain the list to the actual frame or its last row can never scroll into view.
    val context = LocalContext.current
    val density = LocalDensity.current
    val panel = remember(context, density, LocalConfiguration.current) {
        var bounds = Modifier.widthIn(max = 920.dp)
        if (Build.VERSION.SDK_INT >= 35) {
            val metrics = context.getSystemService(WindowManager::class.java)?.currentWindowMetrics
            if (metrics != null) with(density) {
                val bars = metrics.windowInsets.getInsetsIgnoringVisibility(
                    android.view.WindowInsets.Type.systemBars() or android.view.WindowInsets.Type.displayCutout()
                )
                val width = metrics.bounds.width() - bars.left - bars.right
                val height = metrics.bounds.height() - bars.top - bars.bottom
                if (width > 0 && height > 0) bounds = bounds.widthIn(max = width.toDp()).heightIn(max = height.toDp())
            }
        }
        bounds.fillMaxSize()
    }
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(panel, color = ObsidianSurface,
            contentColor = MaterialTheme.colorScheme.onSurface, content = content)
    }
}

@Composable
internal fun Modifier.browseSheetPadding(): Modifier = windowInsetsPadding(WindowInsets.safeDrawing)
    .tvSheetScrollBoundary().padding(horizontal = 16.dp, vertical = if (rememberIsAndroidTv()) 16.dp else 8.dp)

@Composable
internal fun BrowseHint(count: Int) {
    if (rememberIsAndroidTv() && count > 1) {
        Text("← Filters    → Jump", color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.labelSmall, modifier = Modifier.padding(horizontal = 14.dp))
    }
}

/** Scroll before requesting focus: off-screen LazyColumn children do not exist yet. */
internal class BrowseNavigation(val state: LazyListState) {
    private val target = FocusRequester()
    private var desired by mutableIntStateOf(0)
    private var request by mutableIntStateOf(0)
    private var focused = 0
    var choosing by mutableStateOf(false)

    fun jump(index: Int) {
        if (index < 0) return
        desired = index
        request++
    }

    @OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
    @Composable
    fun Bind(count: Int, initial: Int, resetKey: Any) {
        val isTv = rememberIsAndroidTv()
        val input = LocalInputModeManager.current
        // Typing must scroll results to the top without stealing focus from the IME.
        var previous by remember { mutableStateOf(resetKey) }
        LaunchedEffect(resetKey) {
            if (resetKey != previous) {
                previous = resetKey
                state.scrollToItem(0)
            }
        }
        LaunchedEffect(Unit) {
            if (count > 0) jump(initial.coerceIn(0, count - 1))
        }
        LaunchedEffect(request) {
            if (request == 0 || desired !in 0 until count) return@LaunchedEffect
            if (isTv && input.inputMode != InputMode.Keyboard) input.requestInputMode(InputMode.Keyboard)
            withFrameNanos { }
            val layout = state.layoutInfo
            if (layout.visibleItemsInfo.none { it.index == desired && it.offset >= layout.viewportStartOffset &&
                    it.offset + it.size <= layout.viewportEndOffset }) state.scrollToItem(desired)
            withFrameNanos { }
            if (input.inputMode == InputMode.Keyboard) runCatching { target.requestFocus() }
        }
    }

    fun row(index: Int): Modifier = Modifier.onFocusChanged { if (it.isFocused) focused = index }
        .then(if (index == desired) Modifier.focusRequester(target) else Modifier)

    fun keys(count: Int, toolbar: FocusRequester? = null): Modifier = Modifier.onPreviewKeyEvent { event ->
        if (event.type != KeyEventType.KeyDown || count == 0) return@onPreviewKeyEvent false
        val page = (state.layoutInfo.visibleItemsInfo.size - 1).coerceAtLeast(1)
        when (event.key) {
            Key.MoveHome -> jump(0)
            Key.MoveEnd -> jump(count - 1)
            Key.PageUp, Key.ChannelUp -> jump((focused - page).coerceAtLeast(0))
            Key.PageDown, Key.ChannelDown -> jump((focused + page).coerceAtMost(count - 1))
            Key.DirectionLeft -> if (toolbar != null) toolbar.requestFocus() else return@onPreviewKeyEvent false
            Key.DirectionRight -> if (toolbar != null && count > 1) choosing = true else return@onPreviewKeyEvent false
            else -> return@onPreviewKeyEvent false
        }
        true
    }
}

@Composable
internal fun rememberBrowseNavigation(): BrowseNavigation {
    val list = rememberLazyListState()
    return remember(list) { BrowseNavigation(list) }
}

@Composable
internal fun BrowseChip(text: String, tag: String, selected: Boolean = false, modifier: Modifier = Modifier, onClick: () -> Unit) {
    FilterChip(
        selected = selected, onClick = onClick,
        label = { Text(text, maxLines = 1, style = MaterialTheme.typography.labelMedium) },
        modifier = modifier.tvFocusHighlight(shape = RoundedCornerShape(9.dp)).testTag(tag)
    )
}

@Composable
internal fun BrowseQuery(
    query: String, hint: String, tag: String, modifier: Modifier, onChange: (String) -> Unit, onSubmit: () -> Unit
) {
    val keyboard = LocalSoftwareKeyboardController.current
    val submit = { keyboard?.hide(); onSubmit() }
    var editing by remember { mutableStateOf(false) }
    OutlinedTextField(
        value = query, onValueChange = onChange,
        placeholder = { Text(hint, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium) },
        leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null) },
        trailingIcon = if (query.isNotEmpty()) {{
            IconButton(onClick = { onChange("") }, modifier = Modifier.tvFocusHighlight()) {
                Icon(Icons.Rounded.Close, contentDescription = "Clear search")
            }
        }} else null,
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        keyboardActions = KeyboardActions(onSearch = { submit() }),
        // After Back closes a TV keyboard the single-line field still owns focus. Handle
        // Down before cursor movement. Keep D-pad center available for reopening the IME.
        singleLine = true, modifier = modifier.onFocusChanged { editing = it.isFocused }.onPreviewKeyEvent { event ->
            if (!editing) return@onPreviewKeyEvent false
            when (event.key) {
                Key.DirectionDown -> {
                    if (event.type == KeyEventType.KeyDown) submit()
                    true
                }
                // A clickable can consume an orphan Enter-up. Move focus only on release,
                // so one physical key can't both submit a query and activate its result.
                Key.Enter, Key.NumPadEnter -> {
                    if (event.type == KeyEventType.KeyUp) submit()
                    true
                }
                else -> false
            }
        }.testTag(tag), shape = RoundedCornerShape(14.dp)
    )
}

@Composable
internal fun BrowseChoices(
    title: String, values: List<String>, selected: Int, tag: String,
    onDismiss: () -> Unit, onSelect: (Int) -> Unit
) {
    val start = selected.coerceAtLeast(0)
    val state = rememberLazyListState(start)
    AlertDialog(
        onDismissRequest = onDismiss, containerColor = ObsidianSurface,
        title = { Text(title) },
        text = {
            val focus = rememberRecoveryFocus(start)
            LazyColumn(state = state, modifier = Modifier.heightIn(max = 400.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                itemsIndexed(values) { index, label ->
                    Surface(
                        onClick = { onSelect(index) }, shape = RoundedCornerShape(10.dp),
                        color = if (selected == index) CinemaAmber.copy(alpha = .18f) else ObsidianSurfaceHigh,
                        modifier = Modifier.fillMaxWidth().then(if (index == start) Modifier.focusRequester(focus) else Modifier)
                            .tvFocusHighlight().testTag("${tag}_$index")
                    ) {
                        Row(Modifier.padding(horizontal = 14.dp, vertical = 13.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(label, Modifier.weight(1f), maxLines = 2, overflow = TextOverflow.Ellipsis)
                            if (selected == index) Icon(Icons.Rounded.Check, contentDescription = "Selected", tint = CinemaAmber)
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss, modifier = Modifier.tvFocusHighlight()) { Text("Cancel") } }
    )
}

@Composable
internal fun JumpChip(tag: String, navigation: BrowseNavigation, count: Int, current: Int) {
    if (count < 2) return
    var choosing by navigation::choosing
    BrowseChip("Jump", tag) { choosing = true }
    if (choosing) {
        val targets = buildList {
            add("First" to 0)
            if (current in 0 until count) add("Now playing" to current)
            if (count >= 20) {
                for (n in 1..4) add("Row ${count * n / 5 + 1}" to count * n / 5)
            }
            add("Last · $count" to count - 1)
        }
        BrowseChoices("Jump to", targets.map { it.first }, -1, "${tag}_target", { choosing = false }) {
            choosing = false
            navigation.jump(targets[it].second)
        }
    }
}
