package com.example.ui.player

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Tv
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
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
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.ContinueWatchingHelper
import com.example.model.EpisodeSortOrder
import com.example.model.JsonPlaylistItem
import com.example.model.SeriesEpisode
import com.example.player.EpisodeSortEngine
import com.example.player.YouTubeUrlParser
import com.example.ui.components.FormatBadge
import com.example.ui.components.ImdbBadgePill
import com.example.ui.components.PosterImageThumbnail
import com.example.ui.components.SubtitlePillBadge
import com.example.ui.components.tvFocusHighlight
import com.example.ui.theme.CinemaAmber
import com.example.ui.theme.ObsidianOutline
import com.example.ui.theme.ObsidianSurface
import com.example.ui.theme.ObsidianSurfaceHigh
import com.example.ui.theme.SignalRose
import com.example.ui.theme.StreamCyan
import com.example.ui.theme.SubtitleEmerald
import kotlinx.coroutines.delay

/**
 * TV D-Pad & Mobile friendly Seasons + Episodes picker sheet for Series items and YouTube /
 * YouTube Music playlists inside JSON catalogs.
 * Can be opened from HomeScreen, JsonPlaylistSheet, or directly inside PlayerScreen while watching.
 */
@OptIn(ExperimentalMaterial3Api::class)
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
    onSaveYouTubeApiKey: ((String) -> Unit)? = null
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var showYouTubeApiKeyDialog by rememberSaveable { mutableStateOf(false) }
    var apiKeyDraft by rememberSaveable { mutableStateOf("") }
    val sortedSeasons = remember(series.seasons) { series.seasons.sortedBy { it.seasonNumber } }
    val initialSeasonNum = remember(series.id, activeEpisodeId, sortedSeasons) {
        val activeSeason = sortedSeasons.firstOrNull { season ->
            season.episodes.any { it.id == activeEpisodeId }
        }
        activeSeason?.seasonNumber ?: sortedSeasons.firstOrNull()?.seasonNumber ?: 1
    }

    var selectedSeasonNumber by rememberSaveable(series.id, initialSeasonNum) {
        mutableIntStateOf(initialSeasonNum)
    }
    val selectedSeason = sortedSeasons.firstOrNull { it.seasonNumber == selectedSeasonNumber }
        ?: sortedSeasons.firstOrNull()

    // When a custom sort order (Oldest / Newest / A-Z / Z-A) is active, sort across all items so
    // the visible list always matches the automatic playback queue order.
    val episodes = remember(series.seasons, selectedSeason, series.sortOrder) {
        if (series.sortOrder == EpisodeSortOrder.ORIGINAL) {
            val base = selectedSeason?.episodes.orEmpty()
            if (base.any { it.playlistPosition != null }) {
                EpisodeSortEngine.sortEpisodes(base, EpisodeSortOrder.ORIGINAL)
            } else {
                base.sortedBy { it.episodeNumber }
            }
        } else {
            series.allEpisodesOrdered(series.sortOrder)
        }
    }

    val initialEpisodeFocusRequester = remember { FocusRequester() }

    LaunchedEffect(selectedSeasonNumber, series.sortOrder) {
        delay(120L)
        runCatching { initialEpisodeFocusRequester.requestFocus() }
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
                .padding(horizontal = 20.dp)
                .padding(bottom = 26.dp)
                .testTag("series_detail_sheet"),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // Series / Playlist Hero Header: Poster + Title + IMDb/YouTube badge + Counts
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(14.dp),
                verticalAlignment = Alignment.Top
            ) {
                PosterImageThumbnail(
                    imageUrl = series.imageUrl,
                    contentDescription = "${series.title} poster",
                    modifier = Modifier
                        .width(74.dp)
                        .height(106.dp)
                        .clip(RoundedCornerShape(12.dp))
                )

                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        val badgeAccent = when {
                            series.isYouTubeMusic -> StreamCyan
                            series.isYouTube -> SignalRose
                            else -> CinemaAmber
                        }
                        val badgeLabel = when {
                            series.isYouTubePlaylist -> {
                                val kind = if (series.isYouTubeMusic) "YT MUSIC PLAYLIST" else "YOUTUBE PLAYLIST"
                                "$kind · ${series.totalEpisodes}"
                            }
                            series.isYouTube -> {
                                val kind = if (series.isYouTubeMusic) "YT MUSIC" else "YT SERIES"
                                "$kind · ${series.totalEpisodes} ITEMS"
                            }
                            else -> "SERIES · ${sortedSeasons.size}S · ${series.totalEpisodes} EP"
                        }
                        Surface(
                            shape = RoundedCornerShape(6.dp),
                            color = badgeAccent.copy(alpha = 0.2f),
                            border = BorderStroke(1.dp, badgeAccent.copy(alpha = 0.6f))
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Tv,
                                    contentDescription = null,
                                    tint = badgeAccent,
                                    modifier = Modifier.size(12.dp)
                                )
                                Text(
                                    text = badgeLabel,
                                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                                    color = badgeAccent
                                )
                            }
                        }
                        if (!series.imdbRating.isNullOrBlank() || !series.imdbId.isNullOrBlank()) {
                            ImdbBadgePill(rating = series.imdbRating, imdbId = series.imdbId)
                        }
                    }

                    Text(
                        text = series.title,
                        style = MaterialTheme.typography.headlineSmall,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )

                    val meta = listOfNotNull(
                        series.channelOrArtist?.takeIf { it.isNotBlank() },
                        series.releaseYear?.takeIf { it.isNotBlank() },
                        series.groupTitle.takeIf { it.isNotBlank() }
                    ).joinToString(" · ")
                    if (meta.isNotBlank()) {
                        Text(
                            text = meta,
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }

                    if (!series.description.isNullOrBlank()) {
                        Text(
                            text = series.description,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 3,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }

            // Season Tabs Row (only in Original order when multiple seasons exist)
            if (sortedSeasons.size > 1 && series.sortOrder == EpisodeSortOrder.ORIGINAL) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    sortedSeasons.forEach { season ->
                        val isSelected = season.seasonNumber == selectedSeason?.seasonNumber
                        FilterChip(
                            selected = isSelected,
                            onClick = { selectedSeasonNumber = season.seasonNumber },
                            label = { Text("${season.title} (${season.episodes.size})") },
                            modifier = Modifier
                                .tvFocusHighlight(shape = RoundedCornerShape(8.dp), focusedScale = 1.04f)
                                .testTag("series_season_chip_${season.seasonNumber}"),
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = CinemaAmber.copy(alpha = 0.22f),
                                selectedLabelColor = CinemaAmber
                            )
                        )
                    }
                }
            }

            // Always-visible YouTube Playlist Action Row (never clipped off-screen behind sort chips)
            val showYouTubeControls = series.isYouTubePlaylist &&
                (onRefreshYouTubePlaylist != null || onSaveYouTubeApiKey != null)
            if (showYouTubeControls) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("series_youtube_actions_row"),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (onSaveYouTubeApiKey != null) {
                        FilterChip(
                            selected = hasYouTubeApiKey,
                            onClick = {
                                apiKeyDraft = ""
                                showYouTubeApiKeyDialog = true
                            },
                            label = { Text(if (hasYouTubeApiKey) "YouTube API Key ✓" else "Enter API Key") },
                            leadingIcon = {
                                Icon(
                                    imageVector = Icons.Rounded.Key,
                                    contentDescription = "Configure YouTube Data API key",
                                    modifier = Modifier.size(15.dp)
                                )
                            },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = SubtitleEmerald.copy(alpha = 0.20f),
                                selectedLabelColor = SubtitleEmerald,
                                containerColor = CinemaAmber.copy(alpha = 0.14f),
                                labelColor = CinemaAmber
                            ),
                            modifier = Modifier
                                .tvFocusHighlight(shape = RoundedCornerShape(8.dp), focusedScale = 1.04f)
                                .testTag("series_youtube_api_key_button")
                        )
                    }
                    if (onRefreshYouTubePlaylist != null) {
                        FilterChip(
                            selected = false,
                            onClick = onRefreshYouTubePlaylist,
                            enabled = !series.isRemotePlaylistLoading,
                            label = { Text(if (series.isRemotePlaylistLoading) "Syncing…" else "Refresh") },
                            leadingIcon = {
                                Icon(
                                    imageVector = Icons.Rounded.Refresh,
                                    contentDescription = "Refresh YouTube playlist",
                                    modifier = Modifier.size(15.dp)
                                )
                            },
                            modifier = Modifier
                                .tvFocusHighlight(shape = RoundedCornerShape(8.dp), focusedScale = 1.04f)
                                .testTag("series_refresh_youtube_button")
                        )
                    }
                }
            }

            // Non-destructive Sort Order Row (governs both list display and automatic Up Next queue)
            val showSortChips = series.totalEpisodes > 1 && onSelectSortOrder != null
            if (showSortChips) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .testTag("series_sort_row"),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Sort:",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    EpisodeSortOrder.entries.forEach { order ->
                        val selected = series.sortOrder == order
                        FilterChip(
                            selected = selected,
                            onClick = { onSelectSortOrder?.invoke(order) },
                            label = { Text(order.shortLabel) },
                            modifier = Modifier
                                .tvFocusHighlight(shape = RoundedCornerShape(8.dp), focusedScale = 1.04f)
                                .testTag("series_sort_chip_${order.key}"),
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = CinemaAmber.copy(alpha = 0.22f),
                                selectedLabelColor = CinemaAmber
                            )
                        )
                    }
                }
            }

            if (showYouTubeApiKeyDialog && onSaveYouTubeApiKey != null) {
                YouTubeApiKeyDialog(
                    hasExistingKey = hasYouTubeApiKey,
                    initialValue = apiKeyDraft,
                    onDismiss = { showYouTubeApiKeyDialog = false },
                    onSaveKey = { key ->
                        onSaveYouTubeApiKey(key)
                        showYouTubeApiKeyDialog = false
                    }
                )
            }

            // Optional YouTube playlist info note (e.g. RSS feed limit / API quota fallback notice)
            if (!series.remotePlaylistNote.isNullOrBlank()) {
                Text(
                    text = series.remotePlaylistNote,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.testTag("series_remote_note")
                )
            }

            HorizontalDivider(color = ObsidianOutline.copy(alpha = 0.55f))

            when {
                series.isRemotePlaylistLoading && episodes.isEmpty() -> {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 24.dp)
                            .testTag("series_youtube_loading"),
                        horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterHorizontally),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        CircularProgressIndicator(
                            color = CinemaAmber,
                            strokeWidth = 2.5.dp,
                            modifier = Modifier.size(22.dp)
                        )
                        Text(
                            text = "Loading YouTube playlist items…",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                !series.remotePlaylistError.isNullOrBlank() && episodes.isEmpty() -> {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 16.dp)
                            .testTag("series_youtube_error"),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text(
                            text = series.remotePlaylistError,
                            style = MaterialTheme.typography.bodyMedium,
                            color = SignalRose
                        )
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            if (onRefreshYouTubePlaylist != null) {
                                OutlinedButton(
                                    onClick = onRefreshYouTubePlaylist,
                                    modifier = Modifier.testTag("series_youtube_retry_button")
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Refresh,
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Spacer(Modifier.width(6.dp))
                                    Text("Retry")
                                }
                            }
                            if (onSaveYouTubeApiKey != null) {
                                OutlinedButton(
                                    onClick = {
                                        apiKeyDraft = ""
                                        showYouTubeApiKeyDialog = true
                                    },
                                    modifier = Modifier.testTag("series_youtube_error_api_key_button")
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Key,
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Spacer(Modifier.width(6.dp))
                                    Text(if (hasYouTubeApiKey) "Update API Key" else "Enter API Key")
                                }
                            }
                        }
                    }
                }
                episodes.isEmpty() -> {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 20.dp)
                            .testTag("series_youtube_empty"),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text(
                            text = if (series.isYouTubePlaylist) {
                                "No YouTube playlist items loaded yet. Tap Refresh or add your YouTube API key to load all episodes."
                            } else {
                                "No episodes available in this series."
                            },
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        if (series.isYouTubePlaylist) {
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                if (onRefreshYouTubePlaylist != null) {
                                    OutlinedButton(
                                        onClick = onRefreshYouTubePlaylist,
                                        modifier = Modifier.testTag("series_youtube_empty_refresh_button")
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.Refresh,
                                            contentDescription = null,
                                            modifier = Modifier.size(16.dp)
                                        )
                                        Spacer(Modifier.width(6.dp))
                                        Text("Refresh Playlist")
                                    }
                                }
                                if (onSaveYouTubeApiKey != null) {
                                    OutlinedButton(
                                        onClick = {
                                            apiKeyDraft = ""
                                            showYouTubeApiKeyDialog = true
                                        },
                                        modifier = Modifier.testTag("series_youtube_empty_api_key_button")
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.Key,
                                            contentDescription = null,
                                            modifier = Modifier.size(16.dp)
                                        )
                                        Spacer(Modifier.width(6.dp))
                                        Text(if (hasYouTubeApiKey) "Update API Key" else "Enter API Key")
                                    }
                                }
                            }
                        }
                    }
                }
                else -> {
                    // Episodes / Tracks List
                    val focusIdx = episodes.indexOfFirst { it.id == activeEpisodeId }.takeIf { it >= 0 } ?: 0
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 420.dp),
                        contentPadding = PaddingValues(vertical = 2.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        itemsIndexed(episodes, key = { _, ep -> ep.id }) { idx, ep ->
                            val isActive = ep.id == activeEpisodeId
                            val progressFraction = episodeProgressMap[ep.id] ?: episodeProgressMap[ep.url] ?: 0f
                            EpisodeSelectionCard(
                                episode = ep,
                                isActive = isActive,
                                progressFraction = progressFraction,
                                onClick = {
                                    if (ep.isAvailable) {
                                        onSelectEpisode(series, ep)
                                        onDismiss()
                                    }
                                },
                                modifier = if (idx == focusIdx) {
                                    Modifier.focusRequester(initialEpisodeFocusRequester)
                                } else {
                                    Modifier
                                }
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun EpisodeSelectionCard(
    episode: SeriesEpisode,
    isActive: Boolean,
    progressFraction: Float = 0f,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val isWatched = progressFraction >= ContinueWatchingHelper.COMPLETED_FRACTION
    val showProgressBar = progressFraction >= ContinueWatchingHelper.MIN_RESUME_FRACTION && !isWatched
    val shortDate = remember(episode.publishedAtIso) {
        YouTubeUrlParser.formatPublishedDateShort(episode.publishedAtIso)
    }

    Surface(
        onClick = onClick,
        enabled = episode.isAvailable,
        modifier = modifier
            .fillMaxWidth()
            .alpha(if (episode.isAvailable) 1f else 0.55f)
            .tvFocusHighlight(shape = RoundedCornerShape(14.dp), focusedScale = 1.02f)
            .testTag("series_episode_${episode.id}"),
        shape = RoundedCornerShape(14.dp),
        color = if (isActive) CinemaAmber.copy(alpha = 0.14f) else ObsidianSurfaceHigh,
        border = BorderStroke(
            width = 1.dp,
            color = if (isActive) CinemaAmber.copy(alpha = 0.65f) else ObsidianOutline.copy(alpha = 0.65f)
        )
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 11.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                // Episode / Playlist Position badge
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = if (isActive) CinemaAmber else Color.White.copy(alpha = 0.08f)
                ) {
                    Box(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = episode.codeLabel,
                            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                            color = if (isActive) Color.Black else CinemaAmber
                        )
                    }
                }

                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Text(
                        text = episode.title,
                        style = MaterialTheme.typography.titleSmall,
                        color = if (isActive) CinemaAmber else MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        FormatBadge(format = episode.format)
                        if (!episode.isAvailable) {
                            SubtitlePillBadge(
                                text = episode.unavailableReason ?: "Unavailable",
                                accent = SignalRose
                            )
                        }
                        if (isWatched) {
                            SubtitlePillBadge(
                                text = "Watched",
                                accent = SubtitleEmerald
                            )
                        }
                        if (!episode.durationLabel.isNullOrBlank()) {
                            Text(
                                text = episode.durationLabel,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        if (!shortDate.isNullOrBlank()) {
                            Text(
                                text = shortDate,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        if (!episode.subtitleUrl.isNullOrBlank()) {
                            SubtitlePillBadge(text = "CC")
                        }
                        if (episode.externalAudios.isNotEmpty()) {
                            SubtitlePillBadge(
                                text = if (episode.externalAudios.size == 1) "AUDIO" else "${episode.externalAudios.size} AUDIO",
                                accent = StreamCyan
                            )
                        }
                        if (episode.mirrors.isNotEmpty()) {
                            SubtitlePillBadge(
                                text = "${episode.mirrors.size + 1} CDN",
                                accent = SubtitleEmerald
                            )
                        }
                    }

                    val secondaryLine = episode.channelOrArtist?.takeIf { it.isNotBlank() }
                        ?: episode.description?.takeIf { it.isNotBlank() }
                    if (!secondaryLine.isNullOrBlank()) {
                        Text(
                            text = secondaryLine,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                Spacer(Modifier.width(2.dp))
                Surface(
                    shape = CircleShape,
                    color = if (isActive) CinemaAmber else CinemaAmber.copy(alpha = 0.16f)
                ) {
                    Box(
                        modifier = Modifier.size(36.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.PlayArrow,
                            contentDescription = "Play ${episode.codeLabel} ${episode.title}",
                            tint = if (isActive) MaterialTheme.colorScheme.onPrimary else CinemaAmber,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
            }

            if (showProgressBar) {
                LinearProgressIndicator(
                    progress = { progressFraction },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(3.dp)
                        .testTag("series_episode_progress_${episode.id}"),
                    color = CinemaAmber,
                    trackColor = Color.White.copy(alpha = 0.12f)
                )
            }
        }
    }
}

@Composable
fun YouTubeApiKeyDialog(
    hasExistingKey: Boolean,
    initialValue: String = "",
    onDismiss: () -> Unit,
    onSaveKey: (String) -> Unit
) {
    var apiKeyDraft by rememberSaveable(initialValue) { mutableStateOf(initialValue) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("YouTube Data API v3 Key") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = "Optional. Without a key, public playlists load up to 15 recent items via YouTube RSS. Adding your key unlocks full playlists (up to 1,000 items), durations, and availability checks. Stored encrypted on this device.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                OutlinedTextField(
                    value = apiKeyDraft,
                    onValueChange = { apiKeyDraft = it },
                    label = { Text("Paste YouTube API key") },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("youtube_api_key_input")
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onSaveKey(apiKeyDraft.trim()) },
                enabled = apiKeyDraft.trim().isNotBlank(),
                modifier = Modifier.testTag("youtube_api_key_save_button")
            ) {
                Text("Save & Refresh")
            }
        },
        dismissButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                if (hasExistingKey) {
                    TextButton(
                        onClick = { onSaveKey("") },
                        modifier = Modifier.testTag("youtube_api_key_clear_button")
                    ) {
                        Text("Clear Key")
                    }
                }
                TextButton(onClick = onDismiss) {
                    Text("Cancel")
                }
            }
        }
    )
}


