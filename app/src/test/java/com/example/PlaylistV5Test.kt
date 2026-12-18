package com.example

import com.example.data.ContinueWatchingHelper
import com.example.data.MediaHistoryEntity
import com.example.model.CatalogFacet
import com.example.model.CatalogFilter
import com.example.model.CatalogIndex
import com.example.model.CatalogKind
import com.example.model.CatalogOrder
import com.example.model.EpisodeFilter
import com.example.model.EpisodeIndex
import com.example.model.EpisodeSortOrder
import com.example.model.JsonPlaylistItem
import com.example.model.MediaContentType
import com.example.model.SeriesEpisode
import com.example.model.SeriesSeason
import com.example.model.StreamFormat
import com.example.model.episodeInTitle
import com.example.model.runtimeBucket
import com.example.model.youTubeHistoryTitle
import com.example.player.JsonPlaylistLoadResult
import com.example.player.JsonPlaylistParser
import com.example.viewmodel.ActiveMediaSession
import com.example.viewmodel.JsonPlaylistUiState
import com.example.viewmodel.MultiJsonPlaylistReducer
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class PlaylistV5Test {
    private fun parse(json: String): List<JsonPlaylistItem> {
        val parser = JsonPlaylistParser(RuntimeEnvironment.getApplication(), OkHttpClient())
        return (parser.parseJson(json) as JsonPlaylistLoadResult.Success).items
    }

    private fun example() = parse(sequenceOf(".", "..", "../..").map { File(it, "eg-playlist-v5.json") }
        .first { it.isFile }.readText())

    @Test fun publicExampleIsLoadableIncludingTheMixedCatalogAndExplicitSort() {
        val entries = example()
        assertEquals(10, entries.map { it.id }.distinct().size)
        val index = CatalogIndex(entries)
        assertEquals(mapOf(CatalogKind.YOUTUBE to 5, CatalogKind.MUSIC to 2, CatalogKind.COLLECTIONS to 1,
            CatalogKind.MOVIES to 1, CatalogKind.SERIES to 1), index.kinds)
        assertEquals(EpisodeSortOrder.EPISODE_ASC, entries.first().sortOrder)
        assertEquals(2, index.find(CatalogFilter("Tamil")).size)
        assertEquals("ytm-playlist-tamil-love-songs-2026", index.find(CatalogFilter("Tamil", CatalogKind.MUSIC)).single().item.id)
        assertEquals("aqz-KE-bpKQ", index.find(CatalogFilter(facets = mapOf(CatalogFacet.QUALITY to "4K"))).single().item.youtubeVideoId)
        assertEquals("12m", entries.single { it.id == "mixed-v3-hls-movie" }.durationLabel)
        assertEquals(listOf(1, 1, 2), entries.last().allEpisodesOrdered().map { it.seasonNumber })
    }

    @Test fun noVersionMovieExportRecognizesPlaylistOnlyLinksButHonorsCombinedVideoChoice() {
        val items = parse("""{"items":[
            {"id":"one","type":"movie","format":"HLS","url":"https://www.youtube.com/playlist?list=PL6B3937A5D230E335"},
            {"id":"two","type":"movie","url":"https://music.youtube.com/playlist?list=PL6B3937A5D230E335"},
            {"id":"three","type":"movie","url":"https://www.youtube.com/watch?v=eRsGyueVLvQ&list=PL6B3937A5D230E335"}
        ]}""")
        assertEquals(listOf("one", "two", "three"), items.map { it.id })
        assertTrue(items.take(2).all { it.isSeries && it.isYouTubePlaylist && it.totalEpisodes == 0 })
        assertTrue(items[1].isYouTubeMusic)
        assertFalse(items.last().isYouTubePlaylist)
        assertEquals("eRsGyueVLvQ", items.last().youtubeVideoId)
    }

    @Test fun optionalMetadataIsTrimmedDeduplicatedAndNeverIndexesTransportData() {
        val item = parse("""[{"title":"Film","url":"https://example.org/private/path.mp4","headers":{"X-Marker":"noise"},
            "genres":["Action"," Horror ","action",true,null,{}],"tags":"Movie, 1990s, ","language":"EN",
            "audios":[{"url":"https://example.org/abc.m4a","language":"fr","label":"Director"}],
            "subtitle":"https://example.org/sample.vtt","quality":"1080p","runtime":"1:32:05"}]""").single()
        assertEquals(listOf("Action", "Horror"), item.labels.genres)
        assertEquals(listOf("Movie", "1990s"), item.labels.tags)
        val index = CatalogIndex(listOf(item))
        assertEquals(listOf("EN", "fr"), index.options[CatalogFacet.LANGUAGE])
        assertEquals(listOf("Extra audio", "Subtitle file"), index.options[CatalogFacet.EXTRAS])
        assertEquals(1, index.find(CatalogFilter("HORROR fr director 1990s 1080p")).size)
        for (query in listOf("private", "noise", "abc.m4a", "sample.vtt")) assertTrue(index.find(CatalogFilter(query)).isEmpty())
    }

    @Test fun aCollectionCannotCombineTheYearOfOneFilmWithTheGenreOfAnother() {
        val index = CatalogIndex(example())
        fun find(year: String) = index.find(CatalogFilter("Blender", CatalogKind.COLLECTIONS,
            mapOf(CatalogFacet.YEAR to year, CatalogFacet.GENRE to "fantasy")))
        assertTrue(find("2008").isEmpty())
        assertEquals("open-sintel", find("2010").single().childId)
        val child = index.find(CatalogFilter("showcase english", CatalogKind.SERIES,
            mapOf(CatalogFacet.FORMAT to "HLS"))).single()
        assertEquals("v3-s1e2", child.childId)
        assertTrue(index.find(CatalogFilter("showcase english", CatalogKind.SERIES,
            mapOf(CatalogFacet.FORMAT to "MP4"))).isEmpty())
    }

    @Test fun supportedDurationsShareRuntimeBucketsAndUnknownValuesStayUnclassified() {
        for (time in listOf("29m", "29:59", "15s")) assertEquals("Under 30 min", runtimeBucket(time))
        assertEquals("30–59 min", runtimeBucket("30:00"))
        for (time in listOf("1h 59m", "1:00:00", "87m")) assertEquals("1–2 hours", runtimeBucket(time))
        assertEquals("2 hours or more", runtimeBucket("2h"))
        for (time in listOf(null, "", "unknown", "12:99", "Live")) assertNull(runtimeBucket(time))
    }

    @Test fun sortingKeepsTiesStableAndUnknownYearsLastInBothDirections() {
        val items = listOf(null, "2010", "2020", "2020").mapIndexed { i, year ->
            JsonPlaylistItem("$i", "Film $i", "https://example.org/$i.mp4", releaseYear = year)
        }
        val index = CatalogIndex(items)
        fun ids(order: CatalogOrder) = index.find(CatalogFilter(order = order)).map { it.item.id }
        assertEquals(listOf("2", "3", "1", "0"), ids(CatalogOrder.NEWEST))
        assertEquals(listOf("1", "2", "3", "0"), ids(CatalogOrder.OLDEST))
        assertEquals(listOf("3", "2", "1", "0"), ids(CatalogOrder.ZA))
        assertEquals(items.map { it.id }, ids(CatalogOrder.ORIGINAL))
    }

    private fun clip(n: Int, name: String, available: Boolean = true) = SeriesEpisode(
        "e$n", 1, n, name, "https://example.org/$n", format = StreamFormat.YOUTUBE,
        playlistPosition = n - 1, isAvailable = available
    )

    private fun queue(episodes: List<SeriesEpisode>) = JsonPlaylistItem("series", "Studio", "", contentType = MediaContentType.SERIES,
        seasons = listOf(SeriesSeason(1, "First season", episodes)))

    @Test fun explicitEpisodeDoesNotBecomeAListPositionInPlaybackOrOldHistory() {
        val title = "Studio | Episode 04 | 2024"
        val clip = clip(692, title)
        assertEquals("Ep 4", clip.codeLabel)
        assertEquals(title, clip.playbackTitle("Studio"))
        assertEquals(title, youTubeHistoryTitle("Studio · #692 — $title", "Studio"))
        assertEquals("Official #692 — Premiere", youTubeHistoryTitle("Official #692 — Premiere", "Official"))
        assertEquals("List 692", clip.copy(title = "2024 · 4K · #4").codeLabel)
        assertEquals(12, episodeInTitle("Show · EP.012"))
        assertEquals(2, episodeInTitle("S01E02"))
        assertNull(episodeInTitle("Step 4 | 2024-03-03"))
        assertEquals("Studio · S1 E2 — Pilot", SeriesEpisode("id", 1, 2, "Pilot", "").playbackTitle("Studio"))
    }

    @Test fun largeQueueSupportsExactEpisodeAndPositionSearchInBothViews() {
        val episodes = (1..1_000).map {
            clip(it, when (it) { 692 -> "Studio | Episode 04"; 4 -> "Ep 40"; 14 -> "Episode 14"; else -> "Clip $it" })
        }
        val series = queue(episodes)
        val index = CatalogIndex(listOf(series))
        val rows = EpisodeIndex(series.allEpisodesOrdered())
        for (term in listOf("Ep 4", "episode 04", "S01E04", "#692", "Ep.004")) {
            assertEquals("e692", index.find(CatalogFilter("studio $term")).single().childId)
            assertEquals("e692", rows.find(term, EpisodeFilter.ALL, emptyMap()).single().id)
        }
        assertEquals("e4", rows.find("#4", EpisodeFilter.ALL, emptyMap()).single().id)
        assertEquals(1_000, rows.find("", EpisodeFilter.ALL, emptyMap()).size)
    }

    @Test fun episodeSortControlsBothNavigationDirectionsAndKeepsUntitledLast() {
        val original = listOf(clip(1, "Trailer"), clip(2, "Ep 10"), clip(3, "Ep 3", false), clip(4, "Episode 02"))
        val series = queue(original).copy(sortOrder = EpisodeSortOrder.fromKey("episode_asc"))
        assertEquals(listOf("e4", "e3", "e2", "e1"), series.allEpisodesOrdered().map { it.id })
        assertEquals("e2", series.findNextEpisode("e4")?.id)
        assertEquals("e4", series.findPreviousEpisode("e2")?.id)
        assertEquals("e1", series.findNextEpisode("e4", skippedOrFailedIds = setOf("e2"))?.id)
        val descending = series.copy(sortOrder = EpisodeSortOrder.fromKey("episode_desc"))
        assertEquals(listOf("e2", "e3", "e4", "e1"), descending.allEpisodesOrdered().map { it.id })
        assertEquals(original, series.allEpisodesOrdered(EpisodeSortOrder.ORIGINAL))
    }

    @Test fun watchFiltersUseProgressThresholdsWithUrlFallbackAndPreserveUnavailableEntries() {
        val episodes = (1..5).map { clip(it, "Episode $it", it != 5) }
        val progress = mapOf("e1" to 0.019f, "e2" to 0.02f, episodes[2].url to 0.949f, "e4" to 0.95f)
        val index = EpisodeIndex(episodes)
        fun ids(filter: EpisodeFilter) = index.find("", filter, progress).map { it.id }
        assertEquals(listOf("e1"), ids(EpisodeFilter.NEW))
        assertEquals(listOf("e2", "e3"), ids(EpisodeFilter.STARTED))
        assertEquals(listOf("e4"), ids(EpisodeFilter.WATCHED))
        assertEquals(listOf("e5"), ids(EpisodeFilter.UNAVAILABLE))
        assertEquals(4, ids(EpisodeFilter.PLAYABLE).size)
        assertEquals(5, ids(EpisodeFilter.ALL).size)
    }

    @Test fun progressAndPlaybackLabelsStayWithTheirSeriesEvenWhenChildIdsRepeat() {
        val a = SeriesEpisode("pilot", 1, 1, "Opening", "https://example.org/a.mp4")
        val b = a.copy(url = "https://example.org/b.mp4")
        val record = MediaHistoryEntity(title = a.title, sourceUri = a.url, formatName = "MP4",
            durationMs = 120_000, lastPositionMs = 60_000, seriesId = "alpha", episodeId = a.id)
        val map = ContinueWatchingHelper.buildEpisodeProgressMap(listOf(record), scopeBySeries = true)
        assertEquals(listOf(a), EpisodeIndex(listOf(a), "alpha").find("", EpisodeFilter.STARTED, map))
        assertEquals(listOf(b), EpisodeIndex(listOf(b), "beta").find("", EpisodeFilter.NEW, map))
        assertEquals(0.5f, EpisodeIndex(listOf(a), "alpha").progressFor(a.copy(url = b.url), map))
        val legacy = ContinueWatchingHelper.buildEpisodeProgressMap(listOf(record.copy(seriesId = null)), scopeBySeries = true)
        assertEquals(0.5f, ContinueWatchingHelper.childProgress(legacy, "alpha", a.id, a.url))
        assertEquals(0f, ContinueWatchingHelper.childProgress(legacy, "beta", b.id, b.url))
        val session = ActiveMediaSession(a.playbackTitle("Series"), a.url, StreamFormat.MP4,
            seasonNumber = 1, episodeNumber = 1, episodeCodeLabel = a.codeLabel)
        assertNull(session.visibleEpisodeBadge)
        assertNull(session.copy(episodeCodeLabel = "S1 · E1").visibleEpisodeBadge)
        assertEquals(a.codeLabel, session.copy(title = "Opening").visibleEpisodeBadge)
    }

    @Test fun latePosterUpdatePreservesQueueOrder() {
        val source = queue(listOf(clip(1, "Episode 1")))
        val selected = source.copy(sortOrder = EpisodeSortOrder.EPISODE_DESC)
        val updated = MultiJsonPlaylistReducer.applyImdbUpdates(JsonPlaylistUiState(items = listOf(selected),
            selectedSeriesForSheet = selected), mapOf(source.id to source.copy(imdbRating = "7.8")))
        assertEquals("7.8", updated.items.single().imdbRating)
        assertEquals(EpisodeSortOrder.EPISODE_DESC, updated.selectedSeriesForSheet?.sortOrder)
    }
}
