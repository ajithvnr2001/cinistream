package com.example.ui.player

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.focusable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.ContinueWatchingHelper
import com.example.model.EpisodeFilter
import com.example.model.EpisodeIndex
import com.example.model.EpisodeSortOrder
import com.example.model.JsonPlaylistItem
import com.example.model.SeriesEpisode
import com.example.player.YouTubeUrlParser
import com.example.ui.components.PosterImageThumbnail
import com.example.ui.components.tvFocusHighlight
import com.example.ui.theme.CinemaAmber
import com.example.ui.theme.ObsidianOutline
import com.example.ui.theme.ObsidianSurfaceHigh
import com.example.ui.theme.SignalRose
import com.example.ui.theme.StreamCyan
import com.example.ui.theme.SubtitleEmerald

@Composable
fun SeriesDetailSheet(
    series: JsonPlaylistItem,
    activeEpisodeId: String?,
    episodeProgressMap: Map<String, Float> = emptyMap(),
    onDismiss: () -> Unit,
    onSelectEpisode: (JsonPlaylistItem, SeriesEpisode) -> Unit,
    onSelectSortOrder: ((EpisodeSortOrder) -> Unit)? = null,
    onRefreshYouTubePlaylist: (() -> Unit)? = null,
    hasYouTubeApiKey: Boolean = false,
    onSaveYouTubeApiKey: ((String) -> Unit)? = null,
    initialChildId: String? = null
) {
    val toolbar = remember { FocusRequester() }
    val clear = remember { FocusRequester() }
    var showKey by remember { mutableStateOf(false) }
    var choosing by remember { mutableStateOf(false) }
    var query by rememberSaveable(series.id) { mutableStateOf("") }
    var filter by rememberSaveable(series.id) { mutableStateOf(EpisodeFilter.ALL) }
    val navigation = rememberBrowseNavigation()
    val sorted = remember(series.seasons, series.sortOrder) { series.allEpisodesOrdered() }
    val focusId = initialChildId ?: activeEpisodeId
    val seasons = remember(series.seasons) { series.seasons.sortedBy { it.seasonNumber } }
    var season by rememberSaveable(series.id, focusId) {
        mutableIntStateOf(sorted.firstOrNull { it.id == focusId }?.seasonNumber ?: seasons.firstOrNull()?.seasonNumber ?: 1)
    }
    val seasonTabs = seasons.size > 1 && series.sortOrder == EpisodeSortOrder.ORIGINAL
    val acrossSeasons = query.isNotBlank() || filter != EpisodeFilter.ALL || !seasonTabs
    val index = remember(sorted, acrossSeasons, season, series.id) {
        EpisodeIndex(if (acrossSeasons) sorted else sorted.filter { it.seasonNumber == season }, series.id)
    }
    val episodes = remember(index, query, filter, episodeProgressMap) { index.find(query, filter, episodeProgressMap) }
    val initial = episodes.indexOfFirst { it.id == focusId }.takeIf { it >= 0 }
        ?: episodes.indexOfFirst { it.isAvailable }.coerceAtLeast(0)
    val active = episodes.indexOfFirst { it.id == activeEpisodeId }
    val filtered = query.isNotBlank() || filter != EpisodeFilter.ALL
    val hasTitleNumbers = remember(sorted) { sorted.any { it.titledEpisode != null || !it.isYouTube } }
    val isRemote = series.isYouTubePlaylist
    val status = listOfNotNull(
        "${episodes.size} of ${series.totalEpisodes}",
        series.channelOrArtist ?: series.releaseYear,
        series.imdbRating?.let { "IMDb $it" },
        if (series.isRemotePlaylistLoading) "Syncing…" else if (filtered) "Next follows ${series.sortOrder.shortLabel}" else series.sortOrder.label
    ).joinToString(" · ")

    BrowsePanel(onDismiss) {
        Column(Modifier.fillMaxSize().browseSheetPadding()
            .testTag("series_detail_sheet")) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(series.title, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(status, style = MaterialTheme.typography.labelSmall, color = CinemaAmber,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                BrowseHint(episodes.size)
                if (isRemote) Row(Modifier.testTag("series_youtube_actions_row")) {
                    if (onSaveYouTubeApiKey != null) IconButton(onClick = { showKey = true },
                        modifier = Modifier.tvFocusHighlight().testTag("series_youtube_api_key_button")) {
                        Icon(Icons.Rounded.Key, if (hasYouTubeApiKey) "Update API key" else "Enter API key",
                            tint = if (hasYouTubeApiKey) SubtitleEmerald else MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    if (onRefreshYouTubePlaylist != null) IconButton(onClick = onRefreshYouTubePlaylist,
                        enabled = !series.isRemotePlaylistLoading,
                        modifier = Modifier.tvFocusHighlight().testTag("series_refresh_youtube_button")) {
                        Icon(Icons.Rounded.Refresh, "Refresh playlist")
                    }
                }
                IconButton(onClick = onDismiss, modifier = Modifier.tvFocusHighlight()) { Icon(Icons.Rounded.Close, "Close playlist") }
            }
            if (sorted.isEmpty()) {
                RemoteQueueStatus(series, onRefreshYouTubePlaylist, if (onSaveYouTubeApiKey != null) ({ showKey = true }) else null)
            } else {
                navigation.Bind(episodes.size, initial, listOf(query, filter, season, series.sortOrder))
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    BrowseQuery(query, if (series.isYouTube) "Title, Ep 4, #12…" else "All seasons…", "series_search_input",
                        Modifier.weight(1f), { query = it }, { if (episodes.isEmpty()) clear.requestFocus() else navigation.jump(0) })
                    BrowseChip(if (filter == EpisodeFilter.ALL) "Filter" else filter.label, "series_filter",
                        filter != EpisodeFilter.ALL, Modifier.focusRequester(toolbar)) { choosing = true }
                    JumpChip("series_jump", navigation, episodes.size, active)
                }
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).testTag("series_sort_row"),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                    if (filtered) BrowseChip("Reset", "series_reset") { query = ""; filter = EpisodeFilter.ALL }
                    if (seasonTabs && !acrossSeasons) for (s in seasons) {
                        BrowseChip("${s.title} (${s.episodes.size})", "series_season_chip_${s.seasonNumber}", s.seasonNumber == season) {
                            season = s.seasonNumber
                        }
                    }
                    if (series.totalEpisodes > 1 && onSelectSortOrder != null) {
                        Text("Order", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        for (order in EpisodeSortOrder.entries) {
                            if (order == EpisodeSortOrder.EPISODE_ASC || order == EpisodeSortOrder.EPISODE_DESC) {
                                if (!hasTitleNumbers && order != series.sortOrder) continue
                            }
                            BrowseChip(order.shortLabel, "series_sort_chip_${order.key}", order == series.sortOrder) {
                                onSelectSortOrder(order)
                            }
                        }
                    }
                }
                (series.remotePlaylistError ?: series.remotePlaylistNote)?.let {
                    Text(it, style = MaterialTheme.typography.labelSmall, maxLines = 2, overflow = TextOverflow.Ellipsis,
                        color = if (series.remotePlaylistError != null) SignalRose else StreamCyan,
                        modifier = Modifier.testTag("series_remote_note"))
                }
                if (episodes.isEmpty()) {
                    TextButton(onClick = { query = ""; filter = EpisodeFilter.ALL; navigation.jump(0) },
                        modifier = Modifier.focusRequester(clear).tvFocusHighlight()) {
                        Text("No matches · Clear filters")
                    }
                } else {
                    LazyColumn(Modifier.fillMaxWidth().weight(1f).then(navigation.keys(episodes.size, toolbar)),
                        state = navigation.state, contentPadding = PaddingValues(vertical = 5.dp),
                        verticalArrangement = Arrangement.spacedBy(7.dp)) {
                        itemsIndexed(episodes, key = { i, ep -> "$i:${ep.id}" }) { i, episode ->
                            EpisodeSelectionCard(episode, i == active, index.progressFor(episode, episodeProgressMap),
                                navigation.row(i)) {
                                if (episode.isAvailable) {
                                    onSelectEpisode(series, episode)
                                    onDismiss()
                                }
                            }
                        }
                    }
                }
            }
        }
    }
    if (choosing) BrowseChoices("Filter playlist", EpisodeFilter.entries.map { it.label }, filter.ordinal,
        "series_filter", { choosing = false }) { filter = EpisodeFilter.entries[it]; choosing = false }
    if (showKey && onSaveYouTubeApiKey != null) YouTubeApiKeyDialog(hasYouTubeApiKey, onDismiss = { showKey = false },
        onSaveKey = { onSaveYouTubeApiKey(it); showKey = false })
}

@Composable
private fun RemoteQueueStatus(series: JsonPlaylistItem, refresh: (() -> Unit)?, enterKey: (() -> Unit)?) {
    val error = series.remotePlaylistError
    val loading = series.isRemotePlaylistLoading
    val tag = when {
        loading -> "series_youtube_loading"
        error != null -> "series_youtube_error"
        else -> "series_youtube_empty"
    }
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(vertical = 20.dp).testTag(tag),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (loading) {
            CircularProgressIndicator(Modifier.size(24.dp), color = CinemaAmber)
            Text("Loading playlist…")
        } else {
            Text(error ?: if (series.isYouTubePlaylist) "No items loaded. Refresh or add a YouTube API key to load the full playlist."
                else "No episodes available.")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (refresh != null) TextButton(onClick = refresh,
                    modifier = Modifier.tvFocusHighlight().testTag(if (error == null) "series_youtube_empty_refresh_button" else "series_youtube_retry_button")) {
                    Text(if (error == null) "Refresh" else "Retry")
                }
                if (enterKey != null) TextButton(onClick = enterKey, modifier = Modifier.tvFocusHighlight().testTag("${tag}_api_key_button")) {
                    Text("API key")
                }
            }
        }
    }
}

@Composable
private fun EpisodeSelectionCard(episode: SeriesEpisode, active: Boolean, progress: Float, modifier: Modifier, onClick: () -> Unit) {
    val watched = progress >= ContinueWatchingHelper.COMPLETED_FRACTION
    val shape = RoundedCornerShape(12.dp)
    val detail = remember(episode) {
        buildList {
            if (!episode.isAvailable) add(episode.unavailableReason ?: "Unavailable")
            if (episode.isYouTube) episode.playlistPosition?.let { add("List ${it + 1}") }
            episode.durationLabel?.let(::add)
            YouTubeUrlParser.formatPublishedDateShort(episode.publishedAtIso)?.let(::add)
            episode.channelOrArtist?.let(::add)
            if (episode.subtitleUrl != null) add("CC")
            if (episode.externalAudios.isNotEmpty()) add("+${episode.externalAudios.size} audio")
            if (episode.mirrors.isNotEmpty()) add("${episode.mirrors.size + 1} CDN")
            if (!episode.isYouTube) add(episode.format.badge)
        }.joinToString(" · ")
    }
    Surface(onClick = onClick, enabled = episode.isAvailable, shape = shape,
        border = BorderStroke(1.dp, if (active) CinemaAmber else ObsidianOutline),
        color = if (active) CinemaAmber.copy(alpha = .12f) else ObsidianSurfaceHigh,
        // Unavailable rows must remain reachable for remote users to read the reason.
        modifier = modifier.fillMaxWidth().tvFocusHighlight(shape = shape, focusedScale = 1.01f)
            .then(if (!episode.isAvailable) Modifier.focusable() else Modifier).testTag("series_episode_${episode.id}")) {
        Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            if (episode.isYouTube && episode.imageUrl != null) {
                PosterImageThumbnail(episode.imageUrl, null, Modifier.size(68.dp, 46.dp).clip(RoundedCornerShape(6.dp)))
            } else if (!episode.isYouTube) {
                Text(episode.codeLabel, style = MaterialTheme.typography.labelMedium, color = CinemaAmber)
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(episode.title, style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                if (detail.isNotBlank()) Text(detail, style = MaterialTheme.typography.labelSmall,
                    color = if (episode.isAvailable) MaterialTheme.colorScheme.onSurfaceVariant else SignalRose,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (progress >= ContinueWatchingHelper.MIN_RESUME_FRACTION && !watched) {
                    LinearProgressIndicator(progress = { progress }, color = CinemaAmber,
                        modifier = Modifier.fillMaxWidth().testTag("series_episode_progress_${episode.id}"))
                }
            }
            if (episode.isAvailable) Icon(if (watched) Icons.Rounded.Check else Icons.Rounded.PlayArrow,
                if (watched) "Watched" else "Play ${episode.title}", tint = if (watched) SubtitleEmerald else CinemaAmber)
        }
    }
}

@Composable
fun YouTubeApiKeyDialog(hasExistingKey: Boolean, initialValue: String = "", onDismiss: () -> Unit, onSaveKey: (String) -> Unit) {
    var draft by remember(initialValue) { mutableStateOf(initialValue) }
    AlertDialog(onDismissRequest = onDismiss, title = { Text("YouTube Data API v3 Key") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Optional. Public feeds can return up to 15 recent items. A key loads up to 1,000 items and is stored encrypted on this device. Video quality is set in YouTube.",
                    style = MaterialTheme.typography.bodySmall)
                OutlinedTextField(value = draft, onValueChange = { draft = it }, label = { Text("Paste YouTube API key") },
                    visualTransformation = PasswordVisualTransformation(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    singleLine = true, modifier = Modifier.fillMaxWidth().testTag("youtube_api_key_input"))
            }
        }, confirmButton = {
            TextButton(onClick = { onSaveKey(draft.trim()) }, enabled = draft.isNotBlank(),
                modifier = Modifier.tvFocusHighlight().testTag("youtube_api_key_save_button")) { Text("Save & Refresh") }
        }, dismissButton = {
            Row {
                if (hasExistingKey) TextButton(onClick = { onSaveKey("") },
                    modifier = Modifier.tvFocusHighlight().testTag("youtube_api_key_clear_button")) { Text("Clear Key") }
                TextButton(onClick = onDismiss, modifier = Modifier.tvFocusHighlight()) { Text("Cancel") }
            }
        })
}
