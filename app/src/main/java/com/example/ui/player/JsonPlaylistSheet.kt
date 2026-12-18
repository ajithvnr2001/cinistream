package com.example.ui.player

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.model.CatalogFacet
import com.example.model.CatalogFilter
import com.example.model.CatalogHit
import com.example.model.CatalogIndex
import com.example.model.CatalogKind
import com.example.model.CatalogOrder
import com.example.model.JsonPlaylistItem
import com.example.ui.components.PosterImageThumbnail
import com.example.ui.components.tvFocusHighlight
import com.example.ui.home.JsonPlaylistSwitcherBar
import com.example.ui.home.JsonPlaylistUrlInputDialog
import com.example.ui.theme.CinemaAmber
import com.example.ui.theme.ObsidianOutline
import com.example.ui.theme.ObsidianSurfaceHigh
import com.example.ui.theme.StreamCyan
import com.example.ui.theme.SubtitleEmerald
import com.example.viewmodel.LoadedJsonPlaylist

/** Browser position lives above the sheet so Back from a title restores the filtered row. */
class CatalogBrowserState {
    var filter by mutableStateOf(CatalogFilter())
    var anchor: String? = null
        private set
    private var child: String? = null
    private var detail: String? = null
    private var fromCatalog = false

    fun open(hit: CatalogHit) {
        anchor = hit.item.id
        child = hit.childId
        detail = hit.item.id.takeIf { hit.item.isSeries || hit.item.isCollection }
        if (detail == null) fromCatalog = true
    }

    fun initialChild(parentId: String) = child.takeIf { detail == parentId }

    fun play(parentId: String) {
        if (detail == parentId) {
            detail = null
            fromCatalog = true
        }
    }

    fun closeDetail(parentId: String): Boolean {
        val restore = detail == parentId
        detail = null
        return restore
    }

    fun exitPlayer(): Boolean = fromCatalog.also { fromCatalog = false }
}

@Composable
fun JsonPlaylistSheet(
    sourceLabel: String?,
    items: List<JsonPlaylistItem>,
    activeItemId: String?,
    isEnrichingImdb: Boolean,
    canRefreshUrl: Boolean,
    onRefresh: () -> Unit,
    onDismiss: () -> Unit,
    onSelectItem: (JsonPlaylistItem) -> Unit,
    playlists: List<LoadedJsonPlaylist> = emptyList(),
    selectedPlaylistId: String? = null,
    onSelectPlaylist: (String?) -> Unit = {},
    onRemovePlaylist: ((String) -> Unit)? = null,
    onAddPlaylistUrl: ((String) -> Unit)? = null,
    hasYouTubeApiKey: Boolean = false,
    onSaveYouTubeApiKey: ((String) -> Unit)? = null,
    browser: CatalogBrowserState = remember(selectedPlaylistId) { CatalogBrowserState() }
) {
    val toolbar = remember { FocusRequester() }
    val clear = remember { FocusRequester() }
    val navigation = rememberBrowseNavigation()
    var filter by browser::filter
    var add by remember { mutableStateOf(false) }
    var key by remember { mutableStateOf(false) }
    var sort by remember { mutableStateOf(false) }
    var filtering by remember { mutableStateOf(false) }
    val labels = remember(playlists, selectedPlaylistId) {
        if (selectedPlaylistId == null && playlists.size > 1) buildMap {
            for (pl in playlists) for (item in pl.items) put(item.id, pl.label)
        } else emptyMap()
    }
    val index = remember(items) { CatalogIndex(items) }
    val hits = remember(index, filter) { index.find(filter) }
    val active = hits.indexOfFirst { it.item.id == activeItemId }
    val initial = hits.indexOfFirst { it.item.id == browser.anchor }.takeIf { it >= 0 } ?: active
    val hasFilters = filter != CatalogFilter()
    val summary = buildList {
        add("${hits.size} of ${items.size}")
        addAll(filter.facets.values)
        if (filter.order != CatalogOrder.ORIGINAL) add(filter.order.label)
        if (isEnrichingImdb) add("Updating posters…")
    }.joinToString(" · ")

    BrowsePanel(onDismiss) {
        navigation.Bind(hits.size, initial, selectedPlaylistId to filter)
        Column(Modifier.fillMaxSize().browseSheetPadding()) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(sourceLabel?.takeIf { it.isNotBlank() } ?: "Catalog", style = MaterialTheme.typography.titleMedium,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(summary, style = MaterialTheme.typography.labelSmall, color = CinemaAmber,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                BrowseHint(hits.size)
                if (onSaveYouTubeApiKey != null) {
                    IconButton(onClick = { key = true }, modifier = Modifier.tvFocusHighlight().testTag("json_sheet_youtube_api_key_button")) {
                        Icon(Icons.Rounded.Key, if (hasYouTubeApiKey) "Update YouTube API key" else "Enter YouTube API key",
                            tint = if (hasYouTubeApiKey) SubtitleEmerald else MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                if (onAddPlaylistUrl != null) {
                    IconButton(onClick = { add = true }, modifier = Modifier.tvFocusHighlight().testTag("json_sheet_add_url_button")) {
                        Icon(Icons.Rounded.Add, "Add another JSON playlist URL")
                    }
                }
                if (canRefreshUrl) {
                    IconButton(onClick = onRefresh, modifier = Modifier.tvFocusHighlight().testTag("json_sheet_refresh_button")) {
                        Icon(Icons.Rounded.Refresh, "Refresh JSON playlist")
                    }
                }
                IconButton(onClick = onDismiss, modifier = Modifier.tvFocusHighlight()) { Icon(Icons.Rounded.Close, "Close catalog") }
            }
            if (playlists.size > 1) {
                JsonPlaylistSwitcherBar(playlists, selectedPlaylistId, onSelectPlaylist, onRemovePlaylist, "json_sheet_playlist_chip")
            }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                BrowseQuery(filter.query, "Titles, episodes, tags…", "json_search_input", Modifier.weight(1f),
                    { filter = filter.copy(query = it) }, { if (hits.isEmpty()) clear.requestFocus() else navigation.jump(0) })
                TextButton(onClick = { filtering = true }, modifier = Modifier.focusRequester(toolbar).tvFocusHighlight().testTag("json_filters")) {
                    Icon(Icons.Rounded.Tune, null, Modifier.size(18.dp))
                    Text(if (filter.facets.isEmpty()) "Filters" else "Filters · ${filter.facets.size}", Modifier.padding(start = 4.dp))
                }
                TextButton(onClick = { sort = true }, modifier = Modifier.tvFocusHighlight().testTag("json_sort")) {
                    Text("Sort")
                }
            }
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                if (hasFilters) BrowseChip("Reset", "json_reset") { filter = CatalogFilter() }
                for (kind in CatalogKind.entries) {
                    val count = if (kind == CatalogKind.ALL) items.size else index.kinds[kind] ?: continue
                    BrowseChip("${kind.label} ($count)", "json_type_filter_${kind.name.lowercase()}", filter.kind == kind) {
                        filter = filter.copy(kind = kind)
                    }
                }
                JumpChip("json_jump", navigation, hits.size, active)
            }
            if (hits.isEmpty()) {
                Text("No matches", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 16.dp))
                TextButton(onClick = { filter = CatalogFilter(); navigation.jump(0) },
                    modifier = Modifier.focusRequester(clear).tvFocusHighlight().testTag("json_clear_all")) {
                    Text("Clear search and filters")
                }
            } else {
                LazyColumn(Modifier.fillMaxWidth().weight(1f).then(navigation.keys(hits.size, toolbar)),
                    state = navigation.state, contentPadding = PaddingValues(vertical = 5.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    itemsIndexed(hits, key = { _, hit -> hit.item.id }) { i, hit ->
                        CatalogCard(hit, i == active, labels[hit.item.id], navigation.row(i)) {
                            browser.open(hit)
                            onSelectItem(hit.item)
                            onDismiss()
                        }
                    }
                }
            }
        }
    }
    if (filtering) FacetMenu(index, filter, onDismiss = { filtering = false }) { filter = it }
    if (sort) BrowseChoices("Sort titles", CatalogOrder.entries.map { it.label }, filter.order.ordinal,
        "json_sort", { sort = false }) {
        filter = filter.copy(order = CatalogOrder.entries[it]); sort = false
    }
    if (add && onAddPlaylistUrl != null) JsonPlaylistUrlInputDialog(existingPlaylistCount = playlists.size,
        onDismiss = { add = false }, onConfirm = { onAddPlaylistUrl(it); add = false })
    if (key && onSaveYouTubeApiKey != null) YouTubeApiKeyDialog(hasYouTubeApiKey, onDismiss = { key = false },
        onSaveKey = { onSaveYouTubeApiKey(it); key = false })
}

@Composable
private fun FacetMenu(index: CatalogIndex, filter: CatalogFilter, onDismiss: () -> Unit, apply: (CatalogFilter) -> Unit) {
    var field by remember { mutableStateOf<CatalogFacet?>(null) }
    var draft by remember { mutableStateOf(filter) }
    val facet = field
    if (facet != null) {
        val options = index.options[facet].orEmpty()
        BrowseChoices(facet.label, listOf("Any") + options, options.indexOf(draft.facets[facet]) + 1,
            "json_facet_${facet.name.lowercase()}", { field = null }) { choice ->
            val changed = if (choice == 0) draft.facets - facet else draft.facets + (facet to options[choice - 1])
            draft = draft.copy(facets = changed)
            field = null
        }
    } else {
        val keys = index.options.keys.toList()
        val count = remember(draft, index) { index.find(draft).size }
        val rows = listOf("Show $count results") + keys.map { "${it.label}  ·  ${draft.facets[it] ?: "Any"}" } + "Reset filters"
        BrowseChoices("Filters", rows, -1, "json_facets", onDismiss) { choice ->
            when (choice) {
                0 -> { apply(draft); onDismiss() }
                rows.lastIndex -> draft = draft.copy(facets = emptyMap())
                else -> field = keys[choice - 1]
            }
        }
    }
}

@Composable
private fun CatalogCard(hit: CatalogHit, active: Boolean, source: String?, modifier: Modifier, onClick: () -> Unit) {
    val item = hit.item
    val container = item.isSeries || item.isCollection
    val shape = RoundedCornerShape(14.dp)
    val meta = buildList {
        item.releaseYear?.let(::add)
        item.imdbRating?.let { add("IMDb $it") }
        item.durationLabel?.let(::add)
        if (!container && item.externalAudios.isNotEmpty()) add("+${item.externalAudios.size} audio")
        if (!container && !item.subtitleUrl.isNullOrBlank()) add("CC")
        if (!container && item.mirrors.isNotEmpty()) add("${item.mirrors.size + 1} CDN")
        addAll(item.labels.qualities)
        addAll(item.labels.languages)
        addAll(item.labels.genres)
        source?.let(::add)
    }.joinToString(" · ")
    val line = when {
        hit.childTitle != null -> "Match: ${hit.childTitle}"
        item.isRemotePlaylistLoading -> "Loading playlist…"
        item.remotePlaylistError != null -> item.remotePlaylistError
        item.channelOrArtist != null -> item.channelOrArtist
        else -> item.description?.takeIf(String::isNotBlank) ?: item.groupTitle
    }
    Surface(onClick = onClick, shape = shape, color = if (active) CinemaAmber.copy(alpha = .12f) else ObsidianSurfaceHigh,
        border = BorderStroke(1.dp, if (active) CinemaAmber else ObsidianOutline),
        modifier = modifier.fillMaxWidth().tvFocusHighlight(shape = shape, focusedScale = 1.01f).testTag("json_entry_${item.id}")) {
        Row(Modifier.fillMaxWidth().padding(10.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            PosterImageThumbnail(imageUrl = item.imageUrl, contentDescription = "${item.title} poster",
                modifier = Modifier.width(54.dp).height(76.dp).clip(RoundedCornerShape(8.dp)))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(item.title, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(item.seriesBadgeLabel ?: item.format.badge, color = if (item.isCollection) StreamCyan else CinemaAmber,
                        style = MaterialTheme.typography.labelSmall, maxLines = 1)
                    Text(meta, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Text(line, style = MaterialTheme.typography.bodySmall, color = if (hit.childTitle != null) StreamCyan else MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            Icon(if (container) Icons.AutoMirrored.Rounded.KeyboardArrowRight else Icons.Rounded.PlayArrow,
                if (container) "Browse ${item.title}" else "Play ${item.title}", tint = CinemaAmber)
        }
    }
}
