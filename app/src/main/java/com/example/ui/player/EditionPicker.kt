package com.example.ui.player

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import com.example.model.EditionSource
import com.example.model.JsonPlaylistItem
import com.example.model.M3uEntry
import com.example.model.MediaContentType
import com.example.model.StreamFormat
import com.example.player.EditionCompatibility
import com.example.player.MediaFormatDetector
import com.example.ui.components.rememberIsAndroidTv
import com.example.ui.components.tvFocusHighlight
import com.example.ui.theme.ObsidianOutline
import com.example.ui.theme.ObsidianSurface
import com.example.ui.theme.ObsidianSurfaceHigh
import com.example.ui.theme.StreamCyan
import com.example.viewmodel.LoadedJsonPlaylist

class EditionActions(
    val attach: (EditionSource) -> Unit,
    val remove: () -> Unit,
    val pickFile: () -> Unit
)

internal data class EditionCandidate(val source: EditionSource, val collection: String)

/** List individual movies, including films in a collection. Keep like-named editions separate. */
internal fun editionCatalog(
    primaryUri: String,
    playlists: List<LoadedJsonPlaylist>,
    items: List<JsonPlaylistItem>,
    m3uEntries: List<M3uEntry>
): List<EditionCandidate> {
    val choices = linkedMapOf<String, EditionCandidate>()
    fun add(
        title: String, uri: String, format: StreamFormat, headers: Map<String, String>, group: String,
        subtitleUrl: String? = null, subtitleLabel: String? = null
    ) {
        if (uri == primaryUri || uri in choices || format.isYouTubeFormat || format == StreamFormat.M3U) return
        if (!uri.startsWith("https://", true) && !uri.startsWith("http://", true)) return
        val detected = if (format == StreamFormat.AUTO) MediaFormatDetector.detectFormat(uri) else format
        if (!detected.isYouTubeFormat && detected != StreamFormat.M3U) {
            choices[uri] = EditionCandidate(EditionSource(title, uri, detected, headers, subtitleUrl, subtitleLabel), group)
        }
    }
    fun collect(item: JsonPlaylistItem, label: String) {
        when (item.contentType) {
            MediaContentType.MOVIE -> if (!item.isYouTube) add(
                item.title, item.url, item.format, item.headers, label, item.subtitleUrl, item.subtitleLabel
            )
            MediaContentType.COLLECTION -> item.collectionMovies.forEach { movie ->
                add(movie.title, movie.url, movie.format, movie.headers, "$label · ${item.title}",
                    movie.subtitleUrl, movie.subtitleLabel)
            }
            MediaContentType.SERIES -> Unit
        }
    }
    if (playlists.isEmpty()) items.forEach { collect(it, it.groupTitle) }
    else playlists.forEach { p -> p.items.forEach { collect(it, p.label) } }
    m3uEntries.forEach { add(it.title, it.url, it.format, emptyMap(), it.groupTitle) }
    return choices.values.toList()
}

@Composable
internal fun EditionPicker(
    primaryTitle: String,
    primaryUri: String,
    live: Boolean,
    catalog: List<EditionCandidate>,
    onAttach: (EditionSource) -> Unit,
    onPickFile: () -> Unit,
    onDismiss: () -> Unit
) {
    Dialog(onDismissRequest = onDismiss) {
        Surface(
            color = ObsidianSurface,
            shape = RoundedCornerShape(22.dp),
            modifier = Modifier.widthIn(max = 520.dp).fillMaxWidth().imePadding()
        ) {
            EditionPickerContent(primaryTitle, primaryUri, live, catalog, onAttach, onPickFile, onDismiss)
        }
    }
}

@Composable
internal fun EditionPickerContent(
    primaryTitle: String,
    primaryUri: String,
    live: Boolean,
    catalog: List<EditionCandidate>,
    onAttach: (EditionSource) -> Unit,
    onPickFile: () -> Unit,
    onDismiss: () -> Unit
) {
    // Links may be temporary. Do not put the text in saved instance state or history.
    var link by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var search by remember { mutableStateOf("") }
    val isTv = rememberIsAndroidTv()
    val focus = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    val fileFocus = remember { FocusRequester() }
    // Start between the URL and the catalog. An automatically opened TV keyboard
    // otherwise covers both buttons and steals the next remote key.
    if (isTv && !live) LaunchedEffect(Unit) {
        withFrameNanos { }
        runCatching { fileFocus.requestFocus() }
    }
    // Single-line editors consume vertical arrows on some remotes. Keep both the file
    // button and playlist reachable without requiring a touch event or a hardware Tab.
    val fieldModifier = Modifier.fillMaxWidth().onPreviewKeyEvent { event ->
        if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
        when (event.key) {
            Key.DirectionDown -> focus.moveFocus(FocusDirection.Down)
            Key.DirectionUp -> focus.moveFocus(FocusDirection.Up)
            Key.DirectionCenter -> {
                keyboard?.show()
                true
            }
            else -> false
        }
    }
    val choices = remember(catalog, search) {
        if (search.isBlank()) catalog else catalog.filter { it.source.title.contains(search.trim(), ignoreCase = true) }
    }
    fun submit() {
        val uri = link.trim()
        val source = EditionSource("Movie link", uri, MediaFormatDetector.detectFormat(uri))
        error = if (!uri.startsWith("https://", true) && !uri.startsWith("http://", true)) {
            "Enter an HTTP or HTTPS movie link."
        } else EditionCompatibility.validate(source, primaryUri)
        if (error == null) onAttach(source)
    }
    val shape = RoundedCornerShape(12.dp)
    LazyColumn(
        modifier = Modifier.heightIn(max = 520.dp).padding(horizontal = 20.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Mix editions", style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
                TextButton(onClick = onDismiss, modifier = Modifier.tvFocusHighlight(shape)) { Text("Close") }
            }
            Text("A · $primaryTitle", color = StreamCyan, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (live) {
            item { Text(EditionCompatibility.VOD_ONLY) }
            return@LazyColumn
        }
        item {
            Text(
                "Pick picture, audio and subtitles separately. Different lengths are OK. A continues when B ends. Different edits may drift.",
                style = MaterialTheme.typography.bodyMedium
            )
        }
        item {
            OutlinedTextField(
                value = link,
                onValueChange = { link = it; error = null },
                modifier = fieldModifier.testTag("edition_url"),
                label = { Text("Edition B · Movie URL") },
                isError = error != null,
                singleLine = true,
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.Uri, imeAction = ImeAction.Go, showKeyboardOnFocus = !isTv
                ),
                keyboardActions = KeyboardActions(onGo = { submit() })
            )
            error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
        }
        item {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                    onClick = onPickFile,
                    modifier = Modifier.weight(1f).focusRequester(fileFocus).tvFocusHighlight(shape)
                ) {
                    Text("Open file")
                }
                Button(onClick = { submit() }, modifier = Modifier.weight(1f).tvFocusHighlight(shape)) {
                    Text("Combine")
                }
            }
        }
        if (catalog.isNotEmpty()) {
            item { Text("From your playlists", style = MaterialTheme.typography.titleSmall, color = StreamCyan) }
            if (catalog.size > 6) item {
                OutlinedTextField(
                    value = search, onValueChange = { search = it }, label = { Text("Find a movie") },
                    modifier = fieldModifier, singleLine = true,
                    keyboardOptions = KeyboardOptions(showKeyboardOnFocus = !isTv)
                )
            }
            itemsIndexed(choices) { index, entry ->
                Surface(
                    onClick = { onAttach(entry.source) },
                    shape = shape,
                    color = ObsidianSurfaceHigh,
                    border = BorderStroke(1.dp, ObsidianOutline),
                    modifier = Modifier.fillMaxWidth().tvFocusHighlight(shape).testTag("edition_catalog_$index")
                ) {
                    Column(Modifier.padding(12.dp)) {
                        Text(entry.source.title, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Text(
                            "${entry.source.format.badge} · ${entry.collection}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1, overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }
    }
}
