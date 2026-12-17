package com.example

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import com.example.model.EpisodeSortOrder
import com.example.model.JsonPlaylistItem
import com.example.model.MediaContentType
import com.example.model.SeriesEpisode
import com.example.model.SeriesSeason
import com.example.model.StreamFormat
import com.example.model.YouTubeContentType
import com.example.model.YouTubeImportMode
import com.example.player.EpisodeSortEngine
import com.example.player.JsonPlaylistLoadResult
import com.example.player.JsonPlaylistParser
import com.example.player.MediaFormatDetector
import com.example.player.YouTubeFetchResult
import com.example.player.YouTubeMetadataClient
import com.example.player.YouTubePlaybackQueueEngine
import com.example.player.YouTubeUrlParser
import com.example.ui.home.HomeQuickToolsBar
import com.example.ui.player.DEFAULT_YOUTUBE_APP_ORIGIN
import com.example.ui.player.SeriesDetailSheet
import com.example.ui.player.YOUTUBE_NOCOOKIE_EMBED_HOST
import com.example.ui.player.buildYouTubeAppOrigin
import com.example.ui.player.buildYouTubeIframeHtml
import com.example.ui.player.mapYouTubeIframeError
import com.example.ui.player.sanitizeWebViewUserAgent
import com.example.ui.theme.CineStreamTheme
import com.example.viewmodel.JsonPlaylistUiState
import com.example.viewmodel.LoadedJsonPlaylist
import com.example.viewmodel.MultiJsonPlaylistReducer
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File
import java.net.InetSocketAddress
import java.nio.charset.StandardCharsets
import java.util.concurrent.atomic.AtomicInteger

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class YouTubePlaylistIntegrationTest {

    @get:Rule
    val composeRule = createComposeRule()

    // ==================== 1. ALL 7 URL FORMATS & VALIDATION ====================

    @Test
    fun urlParser_recognizesAllSevenRequiredYouTubeAndMusicFormats() {
        val watch = YouTubeUrlParser.parse("https://www.youtube.com/watch?v=aqz-KE-bpKQ")
        assertNotNull(watch)
        assertEquals(YouTubeContentType.VIDEO, watch!!.contentType)
        assertEquals("aqz-KE-bpKQ", watch.videoId)
        assertNull(watch.playlistId)
        assertFalse(watch.isYouTubeMusic)
        assertEquals("https://www.youtube.com/watch?v=aqz-KE-bpKQ", watch.normalizedUrl)
        assertEquals(StreamFormat.YOUTUBE, MediaFormatDetector.detectFormat("https://www.youtube.com/watch?v=aqz-KE-bpKQ"))

        val shortUrl = YouTubeUrlParser.parse("https://youtu.be/aqz-KE-bpKQ")
        assertNotNull(shortUrl)
        assertEquals(YouTubeContentType.VIDEO, shortUrl!!.contentType)
        assertEquals("aqz-KE-bpKQ", shortUrl.videoId)
        assertEquals(watch.normalizedUrl, shortUrl.normalizedUrl)
        assertEquals(watch.canonicalKey, shortUrl.canonicalKey)

        val playlist = YouTubeUrlParser.parse("https://www.youtube.com/playlist?list=PL6B3937A5D230E335")
        assertNotNull(playlist)
        assertEquals(YouTubeContentType.PLAYLIST, playlist!!.contentType)
        assertNull(playlist.videoId)
        assertEquals("PL6B3937A5D230E335", playlist.playlistId)
        assertFalse(playlist.isYouTubeMusic)
        assertTrue(playlist.hasPlaylist)
        assertTrue(playlist.isPlaylistOnly)

        val watchInList = YouTubeUrlParser.parse("https://www.youtube.com/watch?v=eRsGyueVLvQ&list=PL6B3937A5D230E335")
        assertNotNull(watchInList)
        assertEquals(YouTubeContentType.VIDEO_IN_PLAYLIST, watchInList!!.contentType)
        assertEquals("eRsGyueVLvQ", watchInList.videoId)
        assertEquals("PL6B3937A5D230E335", watchInList.playlistId)
        assertTrue(watchInList.isCombinedVideoAndPlaylist)
        assertFalse(watchInList.isYouTubeMusic)

        val musicTrack = YouTubeUrlParser.parse("https://music.youtube.com/watch?v=WhWc3b3KhnY")
        assertNotNull(musicTrack)
        assertEquals(YouTubeContentType.MUSIC_TRACK, musicTrack!!.contentType)
        assertEquals("WhWc3b3KhnY", musicTrack.videoId)
        assertNull(musicTrack.playlistId)
        assertTrue(musicTrack.isYouTubeMusic)
        assertEquals(StreamFormat.YOUTUBE_MUSIC, MediaFormatDetector.detectFormat("https://music.youtube.com/watch?v=WhWc3b3KhnY"))

        val musicPlaylist = YouTubeUrlParser.parse("https://music.youtube.com/playlist?list=PL6B3937A5D230E335")
        assertNotNull(musicPlaylist)
        assertEquals(YouTubeContentType.MUSIC_PLAYLIST, musicPlaylist!!.contentType)
        assertEquals("PL6B3937A5D230E335", musicPlaylist.playlistId)
        assertTrue(musicPlaylist.isYouTubeMusic)
        assertTrue(musicPlaylist.hasPlaylist)

        val musicCombined = YouTubeUrlParser.parse("https://music.youtube.com/watch?v=WhWc3b3KhnY&list=PL6B3937A5D230E335")
        assertNotNull(musicCombined)
        assertEquals(YouTubeContentType.MUSIC_TRACK_IN_PLAYLIST, musicCombined!!.contentType)
        assertEquals("WhWc3b3KhnY", musicCombined.videoId)
        assertEquals("PL6B3937A5D230E335", musicCombined.playlistId)
        assertTrue(musicCombined.isCombinedVideoAndPlaylist)
        assertTrue(musicCombined.isYouTubeMusic)
    }

    @Test
    fun urlParser_rejectsInvalidMaliciousOrNonYouTubeUrls() {
        assertNull(YouTubeUrlParser.parse(""))
        assertNull(YouTubeUrlParser.parse("https://example.com/watch?v=aqz-KE-bpKQ"))
        assertNull(YouTubeUrlParser.parse("javascript:alert(1)"))
        assertNull(YouTubeUrlParser.parse("file:///etc/passwd"))
        assertNull(YouTubeUrlParser.parse("https://www.youtube.com/watch?v=short"))
        assertNull(YouTubeUrlParser.parse("https://www.youtube.com/watch?v=abc'def\"123"))
        assertNull(YouTubeUrlParser.parse("https://www.youtube.com/playlist?list=bad"))
        assertNull(YouTubeUrlParser.parse("https://demo.unified-streaming.com/video/master.m3u8"))
    }

    // ==================== 2. EG-PLAYLIST-V4 & V3 BACKWARD COMPATIBILITY ====================

    @Test
    fun egPlaylistV4Json_parsesAllNineContentTypesCleanly() {
        val v4File = resolveWorkspaceFile("eg-playlist-v4.json")
        assertTrue("eg-playlist-v4.json must exist at workspace root", v4File.exists())

        val parser = JsonPlaylistParser(RuntimeEnvironment.getApplication(), OkHttpClient())
        val parsed = parser.parseJson(v4File.readText(StandardCharsets.UTF_8))
        assertTrue(parsed is JsonPlaylistLoadResult.Success)
        val catalog = parsed as JsonPlaylistLoadResult.Success
        val byId = catalog.items.associateBy { it.id }

        // 1. YouTube individual video
        val ytVideo = byId["yt-individual-video-blender"]
        assertNotNull(ytVideo)
        assertEquals(MediaContentType.MOVIE, ytVideo!!.contentType)
        assertEquals(StreamFormat.YOUTUBE, ytVideo.format)
        assertEquals("aqz-KE-bpKQ", ytVideo.youtubeVideoId)
        assertFalse(ytVideo.isYouTubeMusic)
        assertNotNull(ytVideo.publishedAtEpochMs)

        // 2. Combined watch?v=&list= configured with importMode=video
        val ytSingleCombined = byId["yt-short-url-single-import"]
        assertNotNull(ytSingleCombined)
        assertEquals(MediaContentType.MOVIE, ytSingleCombined!!.contentType)
        assertEquals("eRsGyueVLvQ", ytSingleCombined.youtubeVideoId)
        assertEquals(YouTubeImportMode.VIDEO_ONLY, ytSingleCombined.youtubeImportMode)

        // 3. YouTube video playlists (remote lazy-hydrated series, including user's Kolangal playlist)
        val kolangal = byId["yt-playlist-kolangal-vikatan"]
        assertNotNull(kolangal)
        assertEquals(MediaContentType.SERIES, kolangal!!.contentType)
        assertEquals(StreamFormat.YOUTUBE, kolangal.format)
        assertEquals("PLKcGe9BTHkro47VkRPBnY9iixe9YRMrjX", kolangal.youtubePlaylistId)
        assertEquals(EpisodeSortOrder.OLDEST_FIRST, kolangal.sortOrder)
        assertTrue(kolangal.isYouTubePlaylist)

        val tamilMusic = byId["ytm-playlist-tamil-love-songs-2026"]
        assertNotNull(tamilMusic)
        assertEquals(MediaContentType.SERIES, tamilMusic!!.contentType)
        assertEquals(StreamFormat.YOUTUBE_MUSIC, tamilMusic.format)
        assertEquals("PL4DBJO4oXOF06bm7ntRQgXioxhMCSFOW-", tamilMusic.youtubePlaylistId)
        assertTrue(tamilMusic.isYouTubeMusic)
        assertTrue(tamilMusic.isYouTubePlaylist)

        val ytPlaylist = byId["yt-video-playlist-blender-open-movies"]
        assertNotNull(ytPlaylist)
        assertEquals(MediaContentType.SERIES, ytPlaylist!!.contentType)
        assertEquals(StreamFormat.YOUTUBE, ytPlaylist.format)
        assertEquals("PL6B3937A5D230E335", ytPlaylist.youtubePlaylistId)
        assertTrue(ytPlaylist.isYouTubePlaylist)
        assertTrue(ytPlaylist.seasons.isEmpty())
        assertEquals(EpisodeSortOrder.ORIGINAL, ytPlaylist.sortOrder)

        // 4. YouTube Music individual track
        val ytmTrack = byId["ytm-individual-track"]
        assertNotNull(ytmTrack)
        assertEquals(MediaContentType.MOVIE, ytmTrack!!.contentType)
        assertEquals(StreamFormat.YOUTUBE_MUSIC, ytmTrack.format)
        assertEquals("WhWc3b3KhnY", ytmTrack.youtubeVideoId)
        assertTrue(ytmTrack.isYouTubeMusic)

        // 5. YouTube Music playlist with sortOrder=newest
        val ytmPlaylist = byId["ytm-playlist-ambient-sessions"]
        assertNotNull(ytmPlaylist)
        assertEquals(MediaContentType.SERIES, ytmPlaylist!!.contentType)
        assertEquals(StreamFormat.YOUTUBE_MUSIC, ytmPlaylist.format)
        assertEquals("PL6B3937A5D230E335", ytmPlaylist.youtubePlaylistId)
        assertTrue(ytmPlaylist.isYouTubeMusic)
        assertEquals(EpisodeSortOrder.NEWEST_FIRST, ytmPlaylist.sortOrder)

        // 6. YouTube-based multi-season series & YouTube episodes
        val ytSeries = byId["yt-series-open-movies-multi-season"]
        assertNotNull(ytSeries)
        assertEquals(MediaContentType.SERIES, ytSeries!!.contentType)
        assertEquals(2, ytSeries.seasons.size)
        assertEquals(5, ytSeries.totalEpisodes)
        assertEquals(EpisodeSortOrder.OLDEST_FIRST, ytSeries.sortOrder)
        assertEquals("eRsGyueVLvQ", ytSeries.allEpisodesOrdered().first().youtubeVideoId) // Sintel (2010) is oldest

        // 7. Manually grouped YouTube URLs
        val ytManual = byId["yt-manual-grouped-urls"]
        assertNotNull(ytManual)
        assertEquals(MediaContentType.SERIES, ytManual!!.contentType)
        assertEquals(3, ytManual.totalEpisodes)
        assertEquals("UXqq0ZvbOnk", ytManual.seasons.first().episodes[0].youtubeVideoId)
        assertTrue(ytManual.seasons.first().episodes[2].isYouTubeMusic)

        // 8 & 9. Mixed existing v3 HLS movie + direct MP4/HLS series
        val v3Movie = byId["mixed-v3-hls-movie"]
        assertNotNull(v3Movie)
        assertEquals(MediaContentType.MOVIE, v3Movie!!.contentType)
        assertEquals(StreamFormat.HLS, v3Movie.format)
        assertFalse(v3Movie.isYouTube)

        val v3Series = byId["mixed-v3-mp4-series"]
        assertNotNull(v3Series)
        assertEquals(MediaContentType.SERIES, v3Series!!.contentType)
        assertEquals(2, v3Series.totalEpisodes)
        assertFalse(v3Series.isYouTube)
    }

    @Test
    fun egPlaylistV3Json_remains100PercentBackwardCompatible() {
        val v3File = resolveWorkspaceFile("eg-playlist-v3.json")
        assertTrue("eg-playlist-v3.json must remain intact", v3File.exists())

        val parser = JsonPlaylistParser(RuntimeEnvironment.getApplication(), OkHttpClient())
        val parsed = parser.parseJson(v3File.readText(StandardCharsets.UTF_8))
        assertTrue(parsed is JsonPlaylistLoadResult.Success)
        val catalog = parsed as JsonPlaylistLoadResult.Success
        assertTrue(catalog.items.isNotEmpty())
        assertTrue(catalog.items.any { it.isCollection })
        assertTrue(catalog.items.any { it.isSeries })
        assertTrue(catalog.items.any { it.externalAudios.isNotEmpty() })
        assertTrue(catalog.items.none { it.isYouTube })
    }

    // ==================== 3. AUTOMATIC PLAYLIST LOADING, PAGINATION & FALLBACKS ====================

    @Test
    fun metadataClient_paginatesDataApiV3EnrichesAvailabilityAndCaches() = runBlocking {
        val pageCalls = AtomicInteger(0)
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)

        server.createContext("/v3/playlists") { exchange ->
            val body = """
                {
                  "items": [{
                    "snippet": {
                      "title": "API Paginated Playlist",
                      "description": "Loaded across 2 pages",
                      "channelTitle": "Cinema Channel",
                      "thumbnails": { "high": { "url": "https://i.ytimg.com/vi/aqz-KE-bpKQ/hqdefault.jpg" } }
                    }
                  }]
                }
            """.trimIndent().toByteArray(StandardCharsets.UTF_8)
            exchange.sendResponseHeaders(200, body.size.toLong())
            exchange.responseBody.use { it.write(body) }
        }

        server.createContext("/v3/playlistItems") { exchange ->
            val query = exchange.requestURI.rawQuery.orEmpty()
            pageCalls.incrementAndGet()
            val body = if (!query.contains("pageToken=PAGE2")) {
                """
                    {
                      "nextPageToken": "PAGE2",
                      "items": [
                        {
                          "snippet": { "title": "First Video", "position": 0, "channelTitle": "Cinema Channel" },
                          "contentDetails": { "videoId": "aqz-KE-bpKQ", "videoPublishedAt": "2022-05-01T10:00:00Z" },
                          "status": { "privacyStatus": "public" }
                        },
                        {
                          "snippet": { "title": "Private video", "position": 1 },
                          "contentDetails": { "videoId": "eRsGyueVLvQ" },
                          "status": { "privacyStatus": "private" }
                        }
                      ]
                    }
                """.trimIndent()
            } else {
                """
                    {
                      "items": [
                        {
                          "snippet": { "title": "Third Video (Non-Embeddable)", "position": 2 },
                          "contentDetails": { "videoId": "R6MlUcmOul8", "videoPublishedAt": "2020-01-10T08:00:00Z" },
                          "status": { "privacyStatus": "public" }
                        },
                        {
                          "snippet": { "title": "Fourth Video", "position": 3 },
                          "contentDetails": { "videoId": "WhWc3b3KhnY", "videoPublishedAt": "2024-08-15T12:30:00Z" },
                          "status": { "privacyStatus": "public" }
                        }
                      ]
                    }
                """.trimIndent()
            }.toByteArray(StandardCharsets.UTF_8)
            exchange.sendResponseHeaders(200, body.size.toLong())
            exchange.responseBody.use { it.write(body) }
        }

        server.createContext("/v3/videos") { exchange ->
            val body = """
                {
                  "items": [
                    {
                      "id": "aqz-KE-bpKQ",
                      "snippet": { "title": "First Video", "channelTitle": "Blender", "publishedAt": "2022-05-01T10:00:00Z" },
                      "contentDetails": { "duration": "PT1H02M05S" },
                      "status": { "embeddable": true, "privacyStatus": "public", "uploadStatus": "processed" }
                    },
                    {
                      "id": "R6MlUcmOul8",
                      "snippet": { "title": "Third Video (Non-Embeddable)", "channelTitle": "Blender", "publishedAt": "2020-01-10T08:00:00Z" },
                      "contentDetails": { "duration": "PT12M14S" },
                      "status": { "embeddable": false, "privacyStatus": "public", "uploadStatus": "processed" }
                    },
                    {
                      "id": "WhWc3b3KhnY",
                      "snippet": { "title": "Fourth Video", "channelTitle": "Blender Studio", "publishedAt": "2024-08-15T12:30:00Z" },
                      "contentDetails": { "duration": "PT7M44S" },
                      "status": { "embeddable": true, "privacyStatus": "public", "uploadStatus": "processed" }
                    }
                  ]
                }
            """.trimIndent().toByteArray(StandardCharsets.UTF_8)
            exchange.sendResponseHeaders(200, body.size.toLong())
            exchange.responseBody.use { it.write(body) }
        }

        server.start()
        try {
            val base = "http://127.0.0.1:${server.address.port}"
            val client = YouTubeMetadataClient(
                okHttpClient = OkHttpClient(),
                apiKeyProvider = { "TEST_VALID_KEY_12345" },
                dataApiBaseUrl = "$base/v3",
                oembedBaseUrl = "$base/oembed",
                rssFeedBaseUrl = "$base/feeds/videos.xml"
            )

            val result = client.fetchPlaylist("PL6B3937A5D230E335")
            assertTrue(result is YouTubeFetchResult.Success)
            val data = (result as YouTubeFetchResult.Success).data
            assertEquals("API Paginated Playlist", data.title)
            assertEquals(4, data.episodes.size)
            assertEquals(2, pageCalls.get())
            assertFalse(data.isPartialFeed)
            assertNull(data.note)

            // Duration formatting & availability
            assertEquals("1:02:05", data.episodes[0].durationLabel)
            assertTrue(data.episodes[0].isAvailable)
            assertFalse(data.episodes[1].isAvailable) // Private video
            assertFalse(data.episodes[2].isAvailable) // embeddable=false
            assertEquals("Embedding disabled by uploader", data.episodes[2].unavailableReason)
            assertTrue(data.episodes[3].isAvailable)
            assertEquals("7:44", data.episodes[3].durationLabel)

            // Cache hit does not re-hit server & cache freshness tracks clearCache()
            assertTrue(client.isPlaylistCacheFresh("PL6B3937A5D230E335"))
            val cached = client.fetchPlaylist("PL6B3937A5D230E335")
            assertTrue(cached is YouTubeFetchResult.Success)
            assertEquals(2, pageCalls.get())
            client.clearCache()
            assertFalse(client.isPlaylistCacheFresh("PL6B3937A5D230E335"))
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun metadataClient_handlesQuotaFallbackToRssOembedAnd500Retry() = runBlocking {
        val oembedAttempts = AtomicInteger(0)
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)

        server.createContext("/v3/playlists") { exchange ->
            val body = """{"error":{"code":403,"errors":[{"reason":"quotaExceeded"}]}}"""
                .toByteArray(StandardCharsets.UTF_8)
            exchange.sendResponseHeaders(403, body.size.toLong())
            exchange.responseBody.use { it.write(body) }
        }

        server.createContext("/feeds/videos.xml") { exchange ->
            val xml = """
                <?xml version="1.0" encoding="UTF-8"?>
                <feed xmlns:yt="http://www.youtube.com/xml/schemas/2015" xmlns:media="http://search.yahoo.com/mrss/">
                  <title>Public RSS Playlist</title>
                  <author><name>Blender Channel</name></author>
                  <entry>
                    <yt:videoId>aqz-KE-bpKQ</yt:videoId>
                    <title>Big Buck Bunny</title>
                    <author><name>Blender</name></author>
                    <published>2014-11-10T14:00:00+00:00</published>
                    <media:thumbnail url="https://i.ytimg.com/vi/aqz-KE-bpKQ/hqdefault.jpg"/>
                  </entry>
                  <entry>
                    <yt:videoId>WhWc3b3KhnY</yt:videoId>
                    <title>Spring</title>
                    <author><name>Blender Studio</name></author>
                    <published>2019-04-04T15:00:00+00:00</published>
                  </entry>
                </feed>
            """.trimIndent().toByteArray(StandardCharsets.UTF_8)
            exchange.sendResponseHeaders(200, xml.size.toLong())
            exchange.responseBody.use { it.write(xml) }
        }

        server.createContext("/oembed") { exchange ->
            val attempt = oembedAttempts.incrementAndGet()
            if (attempt == 1) {
                exchange.sendResponseHeaders(500, 0)
                exchange.responseBody.close()
            } else {
                val body = """{"title":"Recovered OEmbed Track","author_name":"Blender Studio","thumbnail_url":"https://i.ytimg.com/vi/WhWc3b3KhnY/hqdefault.jpg"}"""
                    .toByteArray(StandardCharsets.UTF_8)
                exchange.sendResponseHeaders(200, body.size.toLong())
                exchange.responseBody.use { it.write(body) }
            }
        }

        server.start()
        try {
            val base = "http://127.0.0.1:${server.address.port}"
            val client = YouTubeMetadataClient(
                okHttpClient = OkHttpClient(),
                apiKeyProvider = { "EXHAUSTED_KEY" },
                dataApiBaseUrl = "$base/v3",
                oembedBaseUrl = "$base/oembed",
                rssFeedBaseUrl = "$base/feeds/videos.xml"
            )

            // Quota 403 falls back cleanly to official Atom RSS feed with explanatory note
            val playlistResult = client.fetchPlaylist("PL6B3937A5D230E335", isYouTubeMusic = true)
            assertTrue(playlistResult is YouTubeFetchResult.Success)
            val pl = (playlistResult as YouTubeFetchResult.Success).data
            assertEquals("Public RSS Playlist", pl.title)
            assertEquals(2, pl.episodes.size)
            assertTrue(pl.note?.contains("quota", ignoreCase = true) == true)

            // Single video retries HTTP 500 on oEmbed and succeeds on attempt 2
            val keylessClient = YouTubeMetadataClient(
                okHttpClient = OkHttpClient(),
                apiKeyProvider = { "" },
                dataApiBaseUrl = "$base/v3",
                oembedBaseUrl = "$base/oembed",
                rssFeedBaseUrl = "$base/feeds/videos.xml"
            )
            val videoResult = keylessClient.fetchVideoMetadata("WhWc3b3KhnY", isYouTubeMusic = true)
            assertTrue(videoResult is YouTubeFetchResult.Success)
            assertEquals("Recovered OEmbed Track", (videoResult as YouTubeFetchResult.Success).data.title)
            assertEquals(2, oembedAttempts.get())
        } finally {
            server.stop(0)
        }
    }

    // ==================== 4. SORTING & QUEUE SYNCHRONIZATION ====================

    @Test
    fun sortEngine_handlesAllFiveModesAndMissingDatesPredictably() {
        val episodes = listOf(
            sampleEpisode("e1", 1, "Charlie", 0, "2022-03-10T00:00:00Z"),
            sampleEpisode("e2", 2, "Alpha", 1, "2018-01-01T00:00:00Z"),
            sampleEpisode("e3", 3, "Bravo (No Date)", 2, null),
            sampleEpisode("e4", 4, "Delta", 3, "2025-07-20T00:00:00Z")
        )

        assertEquals(
            listOf("e1", "e2", "e3", "e4"),
            EpisodeSortEngine.sortEpisodes(episodes, EpisodeSortOrder.ORIGINAL).map { it.id }
        )
        assertEquals(
            listOf("e2", "e1", "e4", "e3"), // Missing date always at end
            EpisodeSortEngine.sortEpisodes(episodes, EpisodeSortOrder.OLDEST_FIRST).map { it.id }
        )
        assertEquals(
            listOf("e4", "e1", "e2", "e3"), // Missing date always at end
            EpisodeSortEngine.sortEpisodes(episodes, EpisodeSortOrder.NEWEST_FIRST).map { it.id }
        )
        assertEquals(
            listOf("e2", "e3", "e1", "e4"),
            EpisodeSortEngine.sortEpisodes(episodes, EpisodeSortOrder.TITLE_ASC).map { it.id }
        )
        assertEquals(
            listOf("e4", "e1", "e3", "e2"),
            EpisodeSortEngine.sortEpisodes(episodes, EpisodeSortOrder.TITLE_DESC).map { it.id }
        )
    }

    @Test
    fun playbackQueue_followsSortOrderSkipsUnavailablePreventsDuplicatesAndStopsAtEnd() {
        val baseSeries = JsonPlaylistItem(
            id = "yt_series_test",
            title = "Sorted YouTube Queue",
            url = "https://www.youtube.com/playlist?list=PL6B3937A5D230E335",
            format = StreamFormat.YOUTUBE,
            contentType = MediaContentType.SERIES,
            youtubePlaylistId = "PL6B3937A5D230E335",
            sortOrder = EpisodeSortOrder.OLDEST_FIRST,
            seasons = listOf(
                SeriesSeason(
                    seasonNumber = 1,
                    title = "Playlist",
                    episodes = listOf(
                        sampleEpisode("e_new", 1, "Newest", 0, "2024-01-01T00:00:00Z", available = true),
                        sampleEpisode("e_mid_dead", 2, "Middle Deleted", 1, "2021-01-01T00:00:00Z", available = false),
                        sampleEpisode("e_old", 3, "Oldest", 2, "2019-01-01T00:00:00Z", available = true)
                    )
                )
            )
        )

        // Oldest First order: e_old -> (skips e_mid_dead) -> e_new -> null
        assertEquals("e_old", baseSeries.allEpisodesOrdered().first().id)
        assertEquals("e_new", baseSeries.findNextEpisode("e_old")?.id)
        assertNull(baseSeries.findNextEpisode("e_new")) // Clean stop at end, no infinite loop
        assertEquals("e_old", baseSeries.findPreviousEpisode("e_new")?.id)
        assertNull(baseSeries.findPreviousEpisode("e_old"))

        // Switch sort order dynamically to Newest First -> queue flips immediately!
        val newestSeries = baseSeries.copy(sortOrder = EpisodeSortOrder.NEWEST_FIRST)
        assertEquals("e_new", newestSeries.allEpisodesOrdered().first().id)
        assertEquals("e_old", newestSeries.findNextEpisode("e_new")?.id)
        assertNull(newestSeries.findNextEpisode("e_old"))

        // Duplicate ENDED trigger protection
        val guard = YouTubePlaybackQueueEngine.CompletionGuard()
        assertTrue(guard.tryConsume("e_old", 1L))
        assertFalse(guard.tryConsume("e_old", 1L)) // Duplicate blocked
        assertTrue(guard.tryConsume("e_old", 2L))  // Next generation allowed
        assertTrue(guard.tryConsume("e_new", 2L))  // Next episode allowed

        // All remaining unavailable -> returns null immediately (no loop)
        val allFailed = YouTubePlaybackQueueEngine.resolveNextPlayable(
            orderedEpisodes = baseSeries.allEpisodesOrdered(),
            currentEpisodeId = "e_old",
            skippedOrFailedIds = setOf("e_new")
        )
        assertNull(allFailed)
    }

    @Test
    fun iframePlayerHelpers_sanitizeVideoIdAndClassifyRestrictedErrors() {
        val appOrigin = buildYouTubeAppOrigin("com.aistudio.cinestream.vqxkpm")
        assertEquals("https://com.aistudio.cinestream.vqxkpm", appOrigin)
        assertEquals(DEFAULT_YOUTUBE_APP_ORIGIN, buildYouTubeAppOrigin(""))
        assertEquals(
            DEFAULT_YOUTUBE_APP_ORIGIN,
            buildYouTubeAppOrigin("Com.Example.App';alert(1)")
        )

        val cleanUa = sanitizeWebViewUserAgent(
            "Mozilla/5.0 (Linux; Android 14; Pixel 8 Build/UQ1A; wv) AppleWebKit/537.36 (KHTML, like Gecko) Version/4.0 Chrome/126.0.0.0 Mobile Safari/537.36"
        )
        assertNotNull(cleanUa)
        assertFalse(cleanUa!!.contains("; wv"))
        assertFalse(cleanUa.contains("Version/4.0"))
        assertTrue(cleanUa.contains("Chrome/126.0.0.0"))

        val cleanHtml = buildYouTubeIframeHtml("aqz-KE-bpKQ", 42L, appOrigin = appOrigin)
        assertTrue(cleanHtml.contains("https://www.youtube.com/iframe_api"))
        assertTrue(cleanHtml.contains("<meta name=\"referrer\" content=\"strict-origin-when-cross-origin\">"))
        assertTrue(cleanHtml.contains("referrerpolicy=\"strict-origin-when-cross-origin\""))
        assertTrue(cleanHtml.contains("https://www.youtube.com/embed/aqz-KE-bpKQ?enablejsapi=1"))
        assertTrue(cleanHtml.contains("origin=https%3A%2F%2Fcom.aistudio.cinestream.vqxkpm"))
        assertTrue(cleanHtml.contains("widget_referrer=https%3A%2F%2Fcom.aistudio.cinestream.vqxkpm"))
        assertFalse(cleanHtml.contains("origin=https%3A%2F%2Fwww.youtube.com"))
        assertTrue(cleanHtml.contains("var pendingVideo = 'aqz-KE-bpKQ';"))
        assertTrue(cleanHtml.contains("var pendingStart = 42;"))

        // Automatic fallback HTML uses youtube-nocookie.com with compliant referrer/origin
        val nocookieHtml = buildYouTubeIframeHtml(
            initialVideoId = "aqz-KE-bpKQ",
            initialStartSeconds = 10L,
            appOrigin = appOrigin,
            embedHost = YOUTUBE_NOCOOKIE_EMBED_HOST
        )
        assertTrue(nocookieHtml.contains("https://www.youtube-nocookie.com/embed/aqz-KE-bpKQ?enablejsapi=1"))
        assertTrue(nocookieHtml.contains("host: 'https://www.youtube-nocookie.com'"))

        // Malicious injection attempt must be stripped to empty string & untrusted embed host rejected
        val sanitizedHtml = buildYouTubeIframeHtml(
            initialVideoId = "';alert(1);//",
            initialStartSeconds = 0L,
            appOrigin = "https://evil.com/'\"onmouseover=",
            embedHost = "https://evil.example.com"
        )
        assertTrue(sanitizedHtml.contains("var pendingVideo = '';"))
        assertFalse(sanitizedHtml.contains("alert(1)"))
        assertFalse(sanitizedHtml.contains("evil.example.com"))
        assertTrue(sanitizedHtml.contains(DEFAULT_YOUTUBE_APP_ORIGIN))

        assertTrue(mapYouTubeIframeError(100).second)
        for (code in listOf(101, 150)) {
            val (message, restricted) = mapYouTubeIframeError(code)
            assertTrue(restricted)
            assertTrue(message.contains(code.toString()))
            assertFalse(message.contains("uploader", ignoreCase = true))
        }
        assertTrue(mapYouTubeIframeError(152).second)
        assertTrue(mapYouTubeIframeError(152).first.contains("152"))
        assertFalse(mapYouTubeIframeError(153).second)
        assertTrue(mapYouTubeIframeError(153).first.contains("153"))
        assertFalse(mapYouTubeIframeError(5).second)
    }

    // ==================== 5. COMPOSE UI TEST (SORTING + UNAVAILABLE ITEMS) ====================

    @Test
    fun seriesDetailSheet_rendersSortChipsReordersEpisodesAndDisablesUnavailableItems() {
        var currentSeries by mutableStateOf(
            JsonPlaylistItem(
                id = "yt_ui_pl",
                title = "Blender Music & Shorts",
                url = "https://music.youtube.com/playlist?list=PL6B3937A5D230E335",
                format = StreamFormat.YOUTUBE_MUSIC,
                contentType = MediaContentType.SERIES,
                youtubePlaylistId = "PL6B3937A5D230E335",
                isYouTubeMusic = true,
                sortOrder = EpisodeSortOrder.ORIGINAL,
                seasons = listOf(
                    SeriesSeason(
                        seasonNumber = 1,
                        title = "Tracks",
                        episodes = listOf(
                            sampleEpisode("ep_1", 1, "Zebra Track", 0, "2024-05-01T00:00:00Z", available = true),
                            sampleEpisode("ep_2", 2, "Alpha Track", 1, "2020-01-01T00:00:00Z", available = true),
                            sampleEpisode("ep_3", 3, "Private Track", 2, "2022-01-01T00:00:00Z", available = false)
                        )
                    )
                )
            )
        )
        var refreshClicked = false
        var savedKey: String? = null

        composeRule.setContent {
            CineStreamTheme {
                SeriesDetailSheet(
                    series = currentSeries,
                    activeEpisodeId = "ep_1",
                    onDismiss = {},
                    onSelectEpisode = { _, _ -> },
                    onSelectSortOrder = { newOrder ->
                        currentSeries = currentSeries.copy(sortOrder = newOrder)
                    },
                    onRefreshYouTubePlaylist = { refreshClicked = true },
                    hasYouTubeApiKey = false,
                    onSaveYouTubeApiKey = { savedKey = it }
                )
            }
        }

        composeRule.onNodeWithTag("series_sort_row").assertIsDisplayed()
        composeRule.onNodeWithTag("series_sort_chip_oldest").performScrollTo().assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        assertEquals(EpisodeSortOrder.OLDEST_FIRST, currentSeries.sortOrder)

        composeRule.onNodeWithTag("series_sort_chip_title_asc").performScrollTo().performClick()
        composeRule.waitForIdle()
        assertEquals(EpisodeSortOrder.TITLE_ASC, currentSeries.sortOrder)

        composeRule.onNodeWithTag("series_episode_ep_3").assertIsNotEnabled()
        composeRule.onNodeWithText("Private video", substring = true).assertIsDisplayed()

        composeRule.onNodeWithTag("series_youtube_actions_row").assertIsDisplayed()
        composeRule.onNodeWithTag("series_refresh_youtube_button").assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        assertTrue(refreshClicked)

        composeRule.onNodeWithTag("series_youtube_api_key_button").assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("youtube_api_key_input").performTextInput("TEST_USER_KEY_98765")
        composeRule.onNodeWithTag("youtube_api_key_save_button").performClick()
        composeRule.waitForIdle()
        assertEquals("TEST_USER_KEY_98765", savedKey)
    }

    @Test
    fun seriesDetailSheet_emptyYouTubePlaylistShowsRefreshAndApiKeyActions() {
        val emptyYtSeries = JsonPlaylistItem(
            id = "url_abc__yt_empty_pl",
            title = "Kolangal | கோலங்கள்",
            url = "https://www.youtube.com/playlist?list=PLKcGe9BTHkro47VkRPBnY9iixe9YRMrjX",
            format = StreamFormat.YOUTUBE,
            contentType = MediaContentType.SERIES,
            youtubePlaylistId = "PLKcGe9BTHkro47VkRPBnY9iixe9YRMrjX",
            seasons = emptyList()
        )
        var refreshed = false
        var savedKey: String? = null

        composeRule.setContent {
            CineStreamTheme {
                SeriesDetailSheet(
                    series = emptyYtSeries,
                    activeEpisodeId = null,
                    onDismiss = {},
                    onSelectEpisode = { _, _ -> },
                    onRefreshYouTubePlaylist = { refreshed = true },
                    hasYouTubeApiKey = false,
                    onSaveYouTubeApiKey = { savedKey = it }
                )
            }
        }

        composeRule.onNodeWithTag("series_youtube_empty").assertIsDisplayed()
        composeRule.onNodeWithTag("series_youtube_empty_refresh_button").assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        assertTrue(refreshed)

        composeRule.onNodeWithTag("series_youtube_empty_api_key_button").assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("youtube_api_key_input").performTextInput("TEST_EMPTY_STATE_KEY")
        composeRule.onNodeWithTag("youtube_api_key_save_button").performClick()
        composeRule.waitForIdle()
        assertEquals("TEST_EMPTY_STATE_KEY", savedKey)
    }

    @Test
    fun homeQuickToolsBar_displaysYouTubeKeyPill() {
        var clicked = false
        composeRule.setContent {
            CineStreamTheme {
                HomeQuickToolsBar(
                    isTvDevice = false,
                    downloadsCount = 0,
                    serversCount = 0,
                    onOpenWebRemote = {},
                    onOpenLocalNetwork = {},
                    onOpenDownloads = {},
                    hasYouTubeApiKey = false,
                    onOpenYouTubeApiKey = { clicked = true }
                )
            }
        }

        composeRule.onNodeWithTag("tool_youtube_api_key_button").assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        assertTrue(clicked)
    }

    @Test
    fun multiJsonPlaylistReducer_applyImdbUpdatesPreservesHydratedYouTubeSeasons() {
        val rawItem = JsonPlaylistItem(
            id = "ytm-playlist-tamil-love-songs-2026",
            title = "Love Songs 2026 Tamil",
            url = "https://music.youtube.com/playlist?list=PL4DBJO4oXOF06bm7ntRQgXioxhMCSFOW-",
            format = StreamFormat.YOUTUBE_MUSIC,
            contentType = MediaContentType.SERIES,
            youtubePlaylistId = "PL4DBJO4oXOF06bm7ntRQgXioxhMCSFOW-",
            isYouTubeMusic = true,
            seasons = emptyList()
        )
        val initialState = MultiJsonPlaylistReducer.upsertPlaylist(
            state = JsonPlaylistUiState(),
            playlist = LoadedJsonPlaylist(
                id = "url_test",
                label = "Test Catalog",
                sourceUrl = "https://example.com/playlist.json",
                items = listOf(rawItem)
            ),
            selectPlaylist = true
        )
        val namespacedItem = initialState.allItems.single()
        val hydratedItem = namespacedItem.copy(
            seasons = listOf(
                SeriesSeason(
                    seasonNumber = 1,
                    title = "Tracks",
                    episodes = listOf(sampleEpisode("ep_1", 1, "Track 1", 0, "2026-01-01T00:00:00Z"))
                )
            )
        )
        val hydratedState = initialState.copy(
            playlists = initialState.playlists.map { it.copy(items = listOf(hydratedItem)) },
            items = listOf(hydratedItem),
            selectedSeriesForSheet = hydratedItem
        )

        // Simulate a stale IMDb update captured before YouTube hydration completed
        val staleImdbPatch = namespacedItem.copy(imageUrl = "https://example.com/poster.jpg")
        val mergedState = MultiJsonPlaylistReducer.applyImdbUpdates(
            state = hydratedState,
            updatedMap = mapOf(namespacedItem.id to staleImdbPatch)
        )
        assertEquals(1, mergedState.allItems.single().totalEpisodes)
        assertEquals(1, mergedState.selectedSeriesForSheet?.totalEpisodes)
    }

    // ==================== 6. VERSION METADATA CHECK ====================

    @Test
    fun buildConfig_matchesRelease() = assertReleaseMetadata()

    @Test
    fun liveSmokeTest_whenEnvVarsProvided() = runBlocking {
        val videoPlaylistUrl = System.getenv("LIVE_YT_VIDEO_PLAYLIST")?.trim().orEmpty()
        val musicPlaylistUrl = System.getenv("LIVE_YT_MUSIC_PLAYLIST")?.trim().orEmpty()
        val apiKey = System.getenv("LIVE_YT_API_KEY")?.trim().orEmpty()
        org.junit.Assume.assumeTrue(
            "Skipping live YouTube smoke test (LIVE_YT_VIDEO_PLAYLIST not set)",
            videoPlaylistUrl.isNotBlank() && musicPlaylistUrl.isNotBlank()
        )

        val parsedVideo = YouTubeUrlParser.parse(videoPlaylistUrl)
        val parsedMusic = YouTubeUrlParser.parse(musicPlaylistUrl)
        assertNotNull("Video playlist URL failed to parse", parsedVideo)
        assertNotNull("Music playlist URL failed to parse", parsedMusic)
        assertNotNull(parsedVideo!!.playlistId)
        assertNotNull(parsedMusic!!.playlistId)
        assertFalse(parsedVideo.isYouTubeMusic)
        assertTrue(parsedMusic.isYouTubeMusic)

        val http = OkHttpClient()

        // A) Live YouTube Data API v3 test (with provided runtime env key)
        if (apiKey.isNotBlank()) {
            val apiClient = YouTubeMetadataClient(
                okHttpClient = http,
                apiKeyProvider = { apiKey }
            )
            val videoRes = apiClient.fetchPlaylist(parsedVideo.playlistId!!, isYouTubeMusic = false)
            val musicRes = apiClient.fetchPlaylist(parsedMusic.playlistId!!, isYouTubeMusic = true)

            println("=== LIVE DATA API v3: VIDEO PLAYLIST ===")
            when (videoRes) {
                is YouTubeFetchResult.Success -> {
                    val pl = videoRes.data
                    val avail = pl.episodes.count { it.isAvailable }
                    val unavail = pl.episodes.filter { !it.isAvailable }
                    val oldest = EpisodeSortEngine.sortEpisodes(pl.episodes, EpisodeSortOrder.OLDEST_FIRST)
                    val newest = EpisodeSortEngine.sortEpisodes(pl.episodes, EpisodeSortOrder.NEWEST_FIRST)
                    val az = EpisodeSortEngine.sortEpisodes(pl.episodes, EpisodeSortOrder.TITLE_ASC)
                    println("Title: ${pl.title} | Channel: ${pl.channelOrArtist} | Total: ${pl.episodes.size} | Playable: $avail | Unavailable: ${unavail.size} | Partial: ${pl.isPartialFeed} | Note: ${pl.note}")
                    pl.episodes.take(3).forEach { ep ->
                        println("  [Orig #${ep.episodeNumber}] ${ep.title} (${ep.youtubeVideoId}) dur=${ep.durationLabel} date=${ep.publishedAtIso} avail=${ep.isAvailable} reason=${ep.unavailableReason}")
                    }
                    unavail.take(3).forEach { ep ->
                        println("  [Unavail] ${ep.title} (${ep.youtubeVideoId}) reason=${ep.unavailableReason}")
                    }
                    println("  Oldest first: ${oldest.firstOrNull()?.title} (${oldest.firstOrNull()?.publishedAtIso})")
                    println("  Newest first: ${newest.firstOrNull()?.title} (${newest.firstOrNull()?.publishedAtIso})")
                    println("  Title A-Z first: ${az.firstOrNull()?.title}")
                    val item = apiClient.toJsonPlaylistItem(pl)
                    val firstPlayable = YouTubePlaybackQueueEngine.resolveFirstPlayable(item.allEpisodesOrdered())
                    val nextPlayable = item.findNextEpisode(firstPlayable?.id)
                    println("  Queue check: first=${firstPlayable?.youtubeVideoId} -> next=${nextPlayable?.youtubeVideoId}")
                    assertTrue(pl.episodes.isNotEmpty())
                }
                is YouTubeFetchResult.Error -> {
                    println("ERROR (quotaOrAuth=${videoRes.isQuotaOrAuthError}): ${videoRes.message}")
                    throw AssertionError("Live video playlist API fetch failed: ${videoRes.message}")
                }
            }

            println("=== LIVE DATA API v3: YOUTUBE MUSIC PLAYLIST ===")
            when (musicRes) {
                is YouTubeFetchResult.Success -> {
                    val pl = musicRes.data
                    val avail = pl.episodes.count { it.isAvailable }
                    val unavail = pl.episodes.filter { !it.isAvailable }
                    val oldest = EpisodeSortEngine.sortEpisodes(pl.episodes, EpisodeSortOrder.OLDEST_FIRST)
                    val newest = EpisodeSortEngine.sortEpisodes(pl.episodes, EpisodeSortOrder.NEWEST_FIRST)
                    println("Title: ${pl.title} | Channel: ${pl.channelOrArtist} | Total: ${pl.episodes.size} | Playable: $avail | Unavailable: ${unavail.size} | Partial: ${pl.isPartialFeed} | Note: ${pl.note}")
                    pl.episodes.take(3).forEach { ep ->
                        println("  [Orig #${ep.episodeNumber}] ${ep.title} (${ep.youtubeVideoId}) dur=${ep.durationLabel} date=${ep.publishedAtIso} avail=${ep.isAvailable} reason=${ep.unavailableReason}")
                    }
                    unavail.take(3).forEach { ep ->
                        println("  [Unavail] ${ep.title} (${ep.youtubeVideoId}) reason=${ep.unavailableReason}")
                    }
                    println("  Oldest first: ${oldest.firstOrNull()?.title} (${oldest.firstOrNull()?.publishedAtIso})")
                    println("  Newest first: ${newest.firstOrNull()?.title} (${newest.firstOrNull()?.publishedAtIso})")
                    val item = apiClient.toJsonPlaylistItem(pl)
                    val firstPlayable = YouTubePlaybackQueueEngine.resolveFirstPlayable(item.allEpisodesOrdered())
                    val nextPlayable = item.findNextEpisode(firstPlayable?.id)
                    println("  Queue check: first=${firstPlayable?.youtubeVideoId} -> next=${nextPlayable?.youtubeVideoId}")
                    assertTrue(pl.episodes.isNotEmpty())
                }
                is YouTubeFetchResult.Error -> {
                    println("ERROR (quotaOrAuth=${musicRes.isQuotaOrAuthError}): ${musicRes.message}")
                    throw AssertionError("Live music playlist API fetch failed: ${musicRes.message}")
                }
            }
        }

        // B) Keyless live RSS & oEmbed fallback test (no API key)
        val keylessClient = YouTubeMetadataClient(
            okHttpClient = http,
            apiKeyProvider = { "" }
        )
        println("=== LIVE KEYLESS RSS: VIDEO PLAYLIST ===")
        when (val rssVideo = keylessClient.fetchPlaylist(parsedVideo.playlistId!!, isYouTubeMusic = false)) {
            is YouTubeFetchResult.Success -> {
                println("RSS Video OK: Title=${rssVideo.data.title} | Count=${rssVideo.data.episodes.size} | Note=${rssVideo.data.note}")
                val firstVid = rssVideo.data.episodes.firstOrNull()?.youtubeVideoId
                if (firstVid != null) {
                    val oembed = keylessClient.fetchVideoMetadata(firstVid, isYouTubeMusic = false)
                    println("oEmbed check ($firstVid): $oembed")
                }
            }
            is YouTubeFetchResult.Error -> {
                println("RSS Video ERROR: ${rssVideo.message}")
            }
        }

        println("=== LIVE KEYLESS RSS: YOUTUBE MUSIC PLAYLIST ===")
        when (val rssMusic = keylessClient.fetchPlaylist(parsedMusic.playlistId!!, isYouTubeMusic = true)) {
            is YouTubeFetchResult.Success -> {
                println("RSS Music OK: Title=${rssMusic.data.title} | Count=${rssMusic.data.episodes.size} | Note=${rssMusic.data.note}")
                val firstVid = rssMusic.data.episodes.firstOrNull()?.youtubeVideoId
                if (firstVid != null) {
                    val oembed = keylessClient.fetchVideoMetadata(firstVid, isYouTubeMusic = true)
                    println("oEmbed check ($firstVid): $oembed")
                }
            }
            is YouTubeFetchResult.Error -> {
                println("RSS Music ERROR: ${rssMusic.message}")
            }
        }
    }

    private fun sampleEpisode(
        id: String,
        number: Int,
        title: String,
        position: Int,
        publishedIso: String?,
        available: Boolean = true
    ): SeriesEpisode = SeriesEpisode(
        id = id,
        seasonNumber = 1,
        episodeNumber = number,
        title = title,
        url = "https://www.youtube.com/watch?v=aqz-KE-bpKQ",
        format = StreamFormat.YOUTUBE,
        youtubeVideoId = "aqz-KE-bpKQ",
        publishedAtIso = publishedIso,
        publishedAtEpochMs = YouTubeUrlParser.parseIso8601ToEpochMs(publishedIso),
        playlistPosition = position,
        isAvailable = available,
        unavailableReason = if (available) null else "Private video"
    )

    private fun resolveWorkspaceFile(name: String): File {
        val candidates = listOf(
            File(name),
            File("..", name),
            File("../..", name)
        )
        return candidates.firstOrNull { it.exists() } ?: File(name)
    }
}
