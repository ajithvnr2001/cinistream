package com.example.player

import android.util.Xml
import com.example.BuildConfig
import com.example.model.EpisodeSortOrder
import com.example.model.JsonPlaylistItem
import com.example.model.MediaContentType
import com.example.model.SeriesEpisode
import com.example.model.SeriesSeason
import com.example.model.StreamFormat
import com.example.model.YouTubeImportMode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import org.xmlpull.v1.XmlPullParser
import java.io.StringReader
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

data class YouTubeVideoMetadata(
    val videoId: String,
    val title: String,
    val channelOrArtist: String? = null,
    val thumbnailUrl: String? = null,
    val durationLabel: String? = null,
    val publishedAtIso: String? = null,
    val publishedAtEpochMs: Long? = null,
    val description: String? = null,
    val isAvailable: Boolean = true,
    val unavailableReason: String? = null
)

data class YouTubePlaylistMetadata(
    val playlistId: String,
    val title: String,
    val description: String? = null,
    val thumbnailUrl: String? = null,
    val channelOrArtist: String? = null,
    val isYouTubeMusic: Boolean = false,
    val episodes: List<SeriesEpisode>,
    val isPartialFeed: Boolean = false,
    val note: String? = null
)

sealed class YouTubeFetchResult<out T> {
    data class Success<T>(val data: T) : YouTubeFetchResult<T>()
    data class Error(val message: String, val isQuotaOrAuthError: Boolean = false) : YouTubeFetchResult<Nothing>()
}

/**
 * Compliant YouTube & YouTube Music metadata and playlist loader.
 *
 * Strategy:
 * 1. Official YouTube Data API v3 when `YOUTUBE_API_KEY` is configured via AI Studio Secrets:
 *    - Full pagination (`nextPageToken`, up to 20 pages / 1,000 items)
 *    - Batched `/videos` enrichment (50 IDs/call) for ISO-8601 duration, exact `publishedAt`,
 *      channel/artist name, and `embeddable` / `privacyStatus` playback availability
 * 2. Official public keyless fallbacks when no API key is configured:
 *    - Single videos/tracks: Official YouTube oEmbed API (`https://www.youtube.com/oembed`)
 *    - Playlists: Official YouTube Atom RSS Feed (`https://www.youtube.com/feeds/videos.xml?playlist_id=...`)
 *      (Note: YouTube's public RSS feed exposes up to ~15 recent items; configuring `YOUTUBE_API_KEY`
 *      unlocks full pagination, exact duration, and embeddability status.)
 *
 * Includes in-memory TTL caching (15 min) and bounded exponential backoff retry on transient errors.
 */
class YouTubeMetadataClient(
    private val okHttpClient: OkHttpClient,
    private val apiKeyProvider: () -> String = { resolveConfiguredApiKey() },
    private val dataApiBaseUrl: String = DEFAULT_DATA_API_BASE_URL,
    private val oembedBaseUrl: String = DEFAULT_OEMBED_URL,
    private val rssFeedBaseUrl: String = DEFAULT_RSS_FEED_URL,
    private val maxPlaylistPages: Int = DEFAULT_MAX_PAGES
) {
    private data class CacheEntry<T>(val value: T, val cachedAtMs: Long)

    private val playlistCache = ConcurrentHashMap<String, CacheEntry<YouTubePlaylistMetadata>>()
    private val videoCache = ConcurrentHashMap<String, CacheEntry<YouTubeVideoMetadata>>()

    fun clearCache() {
        playlistCache.clear()
        videoCache.clear()
    }

    fun isPlaylistCacheFresh(playlistId: String, isYouTubeMusic: Boolean = false): Boolean {
        val cleanId = playlistId.trim()
        val cacheKey = "${if (isYouTubeMusic) "ytm" else "yt"}:pl:$cleanId"
        val entry = playlistCache[cacheKey] ?: return false
        return (System.currentTimeMillis() - entry.cachedAtMs) < CACHE_TTL_MS
    }

    suspend fun fetchVideoMetadata(
        videoId: String,
        isYouTubeMusic: Boolean = false,
        forceRefresh: Boolean = false
    ): YouTubeFetchResult<YouTubeVideoMetadata> = withContext(Dispatchers.IO) {
        val cleanId = videoId.trim()
        if (!YouTubeUrlParser.isValidVideoId(cleanId)) {
            return@withContext YouTubeFetchResult.Error("Invalid YouTube video ID.")
        }

        val cacheKey = "${if (isYouTubeMusic) "ytm" else "yt"}:$cleanId"
        if (!forceRefresh) {
            videoCache[cacheKey]?.takeIf { System.currentTimeMillis() - it.cachedAtMs < CACHE_TTL_MS }?.let {
                return@withContext YouTubeFetchResult.Success(it.value)
            }
        }

        val apiKey = apiKeyProvider().trim()
        if (isUsableApiKey(apiKey)) {
            when (val apiResult = fetchVideosBatchViaDataApi(listOf(cleanId), apiKey)) {
                is YouTubeFetchResult.Success -> {
                    val meta = apiResult.data[cleanId]
                    if (meta != null) {
                        videoCache[cacheKey] = CacheEntry(meta, System.currentTimeMillis())
                        return@withContext YouTubeFetchResult.Success(meta)
                    }
                    return@withContext YouTubeFetchResult.Error("This YouTube video is private, deleted, or unavailable.")
                }
                is YouTubeFetchResult.Error -> {
                    // Fall back to official oEmbed if API quota is exhausted or key fails
                    val oembedFallback = fetchVideoViaOembed(cleanId, isYouTubeMusic)
                    if (oembedFallback is YouTubeFetchResult.Success) {
                        videoCache[cacheKey] = CacheEntry(oembedFallback.data, System.currentTimeMillis())
                        return@withContext oembedFallback
                    }
                    return@withContext apiResult
                }
            }
        }

        val oembedResult = fetchVideoViaOembed(cleanId, isYouTubeMusic)
        if (oembedResult is YouTubeFetchResult.Success) {
            videoCache[cacheKey] = CacheEntry(oembedResult.data, System.currentTimeMillis())
        }
        oembedResult
    }

    suspend fun fetchPlaylist(
        playlistId: String,
        isYouTubeMusic: Boolean = false,
        preferredTitle: String? = null,
        forceRefresh: Boolean = false
    ): YouTubeFetchResult<YouTubePlaylistMetadata> = withContext(Dispatchers.IO) {
        val cleanId = playlistId.trim()
        if (!YouTubeUrlParser.isValidPlaylistId(cleanId)) {
            return@withContext YouTubeFetchResult.Error("Invalid YouTube playlist ID.")
        }

        val cacheKey = "${if (isYouTubeMusic) "ytm" else "yt"}:pl:$cleanId"
        if (!forceRefresh) {
            playlistCache[cacheKey]?.takeIf { System.currentTimeMillis() - it.cachedAtMs < CACHE_TTL_MS }?.let {
                return@withContext YouTubeFetchResult.Success(it.value)
            }
        }

        val apiKey = apiKeyProvider().trim()
        if (isUsableApiKey(apiKey)) {
            when (val apiResult = fetchPlaylistViaDataApi(cleanId, isYouTubeMusic, preferredTitle, apiKey)) {
                is YouTubeFetchResult.Success -> {
                    playlistCache[cacheKey] = CacheEntry(apiResult.data, System.currentTimeMillis())
                    return@withContext apiResult
                }
                is YouTubeFetchResult.Error -> {
                    // Attempt official public Atom RSS feed fallback if API quota/key failed
                    if (apiResult.isQuotaOrAuthError) {
                        val rssFallback = fetchPlaylistViaRssFeed(
                            playlistId = cleanId,
                            isYouTubeMusic = isYouTubeMusic,
                            preferredTitle = preferredTitle,
                            extraNote = "${apiResult.message} Showing public feed items."
                        )
                        if (rssFallback is YouTubeFetchResult.Success) {
                            playlistCache[cacheKey] = CacheEntry(rssFallback.data, System.currentTimeMillis())
                            return@withContext rssFallback
                        }
                    }
                    return@withContext apiResult
                }
            }
        }

        val rssResult = fetchPlaylistViaRssFeed(
            playlistId = cleanId,
            isYouTubeMusic = isYouTubeMusic,
            preferredTitle = preferredTitle,
            extraNote = null
        )
        if (rssResult is YouTubeFetchResult.Success) {
            playlistCache[cacheKey] = CacheEntry(rssResult.data, System.currentTimeMillis())
        }
        rssResult
    }

    /**
     * Converts fetched playlist metadata into a standard `JsonPlaylistItem` (MediaContentType.SERIES)
     * so it renders natively inside existing `JsonPlaylistSheet` and `SeriesDetailSheet`.
     */
    fun toJsonPlaylistItem(
        playlist: YouTubePlaylistMetadata,
        itemId: String = buildPlaylistItemId(playlist.playlistId, playlist.isYouTubeMusic),
        groupTitle: String = if (playlist.isYouTubeMusic) "YouTube Music" else "YouTube Playlists",
        sortOrder: EpisodeSortOrder = EpisodeSortOrder.ORIGINAL
    ): JsonPlaylistItem {
        val format = if (playlist.isYouTubeMusic) StreamFormat.YOUTUBE_MUSIC else StreamFormat.YOUTUBE
        val playlistUrl = YouTubeUrlParser.buildCanonicalPlaylistUrl(
            playlistId = playlist.playlistId,
            isYouTubeMusic = playlist.isYouTubeMusic
        )
        val seasonTitle = if (playlist.isYouTubeMusic) "Tracks" else "Playlist"
        val seasons = if (playlist.episodes.isNotEmpty()) {
            listOf(
                SeriesSeason(
                    seasonNumber = 1,
                    title = seasonTitle,
                    episodes = playlist.episodes
                )
            )
        } else {
            emptyList()
        }
        return JsonPlaylistItem(
            id = itemId,
            title = playlist.title,
            url = playlistUrl,
            groupTitle = groupTitle,
            format = format,
            imageUrl = playlist.thumbnailUrl ?: playlist.episodes.firstNotNullOfOrNull { it.imageUrl },
            description = playlist.description,
            contentType = MediaContentType.SERIES,
            seasons = seasons,
            youtubePlaylistId = playlist.playlistId,
            youtubeImportMode = YouTubeImportMode.PLAYLIST,
            isYouTubeMusic = playlist.isYouTubeMusic,
            channelOrArtist = playlist.channelOrArtist,
            sortOrder = sortOrder,
            isRemotePlaylistLoading = false,
            remotePlaylistError = null,
            remotePlaylistNote = playlist.note
        )
    }

    /**
     * Merges freshly fetched playlist items onto an existing `JsonPlaylistItem` authored in JSON
     * while preserving its ID, group, custom title (if non-placeholder), and active sort order.
     */
    fun mergeHydratedPlaylist(
        existing: JsonPlaylistItem,
        fetched: YouTubePlaylistMetadata
    ): JsonPlaylistItem {
        val shouldKeepExistingTitle = existing.title.isNotBlank() &&
            !existing.title.equals("YouTube Playlist", ignoreCase = true) &&
            !existing.title.equals("YouTube Music Playlist", ignoreCase = true) &&
            !existing.title.startsWith("Untitled", ignoreCase = true)

        val seasonTitle = if (existing.isYouTubeMusic || fetched.isYouTubeMusic) "Tracks" else "Playlist"
        val updatedSeasons = if (fetched.episodes.isNotEmpty()) {
            listOf(
                SeriesSeason(
                    seasonNumber = 1,
                    title = seasonTitle,
                    episodes = fetched.episodes
                )
            )
        } else {
            existing.seasons
        }

        return existing.copy(
            title = if (shouldKeepExistingTitle) existing.title else fetched.title,
            description = existing.description?.takeIf { it.isNotBlank() } ?: fetched.description,
            imageUrl = existing.imageUrl?.takeIf { it.isNotBlank() }
                ?: fetched.thumbnailUrl
                ?: fetched.episodes.firstNotNullOfOrNull { it.imageUrl },
            channelOrArtist = existing.channelOrArtist ?: fetched.channelOrArtist,
            contentType = MediaContentType.SERIES,
            seasons = updatedSeasons,
            isRemotePlaylistLoading = false,
            remotePlaylistError = null,
            remotePlaylistNote = fetched.note
        )
    }

    // ==================== YOUTUBE DATA API V3 ====================

    private suspend fun fetchPlaylistViaDataApi(
        playlistId: String,
        isYouTubeMusic: Boolean,
        preferredTitle: String?,
        apiKey: String
    ): YouTubeFetchResult<YouTubePlaylistMetadata> {
        // 1. Fetch playlist header metadata
        val headerUrl = buildApiUrl(
            path = "playlists",
            params = mapOf(
                "part" to "snippet,contentDetails",
                "id" to playlistId,
                "key" to apiKey
            )
        ) ?: return YouTubeFetchResult.Error("Invalid YouTube API URL configuration.")

        val headerResponse = executeWithRetry(headerUrl)
            ?: return YouTubeFetchResult.Error("Network error while fetching YouTube playlist.")

        if (!headerResponse.isSuccessful) {
            return classifyApiError(headerResponse.code, headerResponse.body, "playlist")
        }

        val headerJson = runCatching { JSONObject(headerResponse.body) }.getOrNull()
            ?: return YouTubeFetchResult.Error("Malformed YouTube playlist response.")
        val headerItems = headerJson.optJSONArray("items")
        val playlistObj = headerItems?.optJSONObject(0)
        if (playlistObj == null) {
            return YouTubeFetchResult.Error("YouTube playlist not found or is private.")
        }

        val snippet = playlistObj.optJSONObject("snippet")
        val playlistTitle = preferredTitle?.takeIf { it.isNotBlank() }
            ?: snippet?.optString("title")?.takeIf { it.isNotBlank() }
            ?: if (isYouTubeMusic) "YouTube Music Playlist" else "YouTube Playlist"
        val playlistDescription = snippet?.optString("description")?.takeIf { it.isNotBlank() }
        val playlistThumb = extractBestThumbnail(snippet?.optJSONObject("thumbnails"))
        val playlistChannel = snippet?.optString("channelTitle")?.takeIf { it.isNotBlank() }

        // 2. Paginate playlistItems
        data class RawPlaylistItem(
            val videoId: String,
            val title: String,
            val description: String?,
            val thumbnailUrl: String?,
            val channelTitle: String?,
            val position: Int,
            val publishedAtIso: String?,
            val privacyStatus: String?
        )

        val rawEntries = mutableListOf<RawPlaylistItem>()
        val seenPositions = HashSet<String>()
        var pageToken: String? = null
        var pageCount = 0

        while (pageCount < maxPlaylistPages) {
            pageCount++
            val params = LinkedHashMap<String, String>().apply {
                put("part", "snippet,contentDetails,status")
                put("playlistId", playlistId)
                put("maxResults", "50")
                put("key", apiKey)
                if (!pageToken.isNullOrBlank()) {
                    put("pageToken", pageToken)
                }
            }
            val pageUrl = buildApiUrl("playlistItems", params)
                ?: return YouTubeFetchResult.Error("Invalid YouTube playlistItems URL.")
            val pageResp = executeWithRetry(pageUrl)
                ?: return YouTubeFetchResult.Error("Network error while loading YouTube playlist items (page $pageCount).")
            if (!pageResp.isSuccessful) {
                if (rawEntries.isNotEmpty()) break
                return classifyApiError(pageResp.code, pageResp.body, "playlist items")
            }

            val pageJson = runCatching { JSONObject(pageResp.body) }.getOrNull() ?: break
            val itemsArr = pageJson.optJSONArray("items") ?: break
            for (i in 0 until itemsArr.length()) {
                val entry = itemsArr.optJSONObject(i) ?: continue
                val itemSnippet = entry.optJSONObject("snippet")
                val contentDetails = entry.optJSONObject("contentDetails")
                val statusObj = entry.optJSONObject("status")

                val videoId = contentDetails?.optString("videoId")?.trim()
                    ?.takeIf { YouTubeUrlParser.isValidVideoId(it) }
                    ?: itemSnippet?.optJSONObject("resourceId")?.optString("videoId")?.trim()
                        ?.takeIf { YouTubeUrlParser.isValidVideoId(it) }
                    ?: continue

                val position = itemSnippet?.optInt("position", rawEntries.size) ?: rawEntries.size
                val dedupeKey = "$position:$videoId"
                if (!seenPositions.add(dedupeKey)) continue

                val rawTitle = itemSnippet?.optString("title")?.trim().orEmpty()
                val privacy = statusObj?.optString("privacyStatus")?.trim()?.lowercase(Locale.ROOT)
                val publishedAt = contentDetails?.optString("videoPublishedAt")?.takeIf { it.isNotBlank() }
                    ?: itemSnippet?.optString("publishedAt")?.takeIf { it.isNotBlank() }
                val channel = itemSnippet?.optString("videoOwnerChannelTitle")?.takeIf { it.isNotBlank() }
                    ?: itemSnippet?.optString("channelTitle")?.takeIf { it.isNotBlank() }

                rawEntries.add(
                    RawPlaylistItem(
                        videoId = videoId,
                        title = rawTitle.ifBlank { "Video #${position + 1}" },
                        description = itemSnippet?.optString("description")?.takeIf { it.isNotBlank() },
                        thumbnailUrl = extractBestThumbnail(itemSnippet?.optJSONObject("thumbnails"))
                            ?: YouTubeUrlParser.buildThumbnailUrl(videoId),
                        channelTitle = channel,
                        position = position,
                        publishedAtIso = publishedAt,
                        privacyStatus = privacy
                    )
                )
            }

            val nextToken = pageJson.optString("nextPageToken", "").trim()
            pageToken = nextToken.takeIf { it.isNotBlank() }
            if (pageToken == null) break
        }

        if (rawEntries.isEmpty()) {
            return YouTubeFetchResult.Error("This YouTube playlist has no accessible items.")
        }

        // 3. Batch enrich video details (duration, true publishedAt, embeddability, status) in chunks of 50
        val enrichedById = HashMap<String, YouTubeVideoMetadata>()
        val uniqueVideoIds = rawEntries.map { it.videoId }.distinct()
        for (chunk in uniqueVideoIds.chunked(50)) {
            val batch = fetchVideosBatchViaDataApi(chunk, apiKey)
            if (batch is YouTubeFetchResult.Success) {
                enrichedById.putAll(batch.data)
            }
        }

        val format = if (isYouTubeMusic) StreamFormat.YOUTUBE_MUSIC else StreamFormat.YOUTUBE
        val episodes = rawEntries
            .sortedBy { it.position }
            .mapIndexed { idx, raw ->
                val detail = enrichedById[raw.videoId]
                val isDeletedOrPrivate = raw.title.equals("Private video", ignoreCase = true) ||
                    raw.title.equals("Deleted video", ignoreCase = true) ||
                    raw.privacyStatus == "private" ||
                    raw.privacyStatus == "privacyStatusUnspecified"

                val available: Boolean
                val unavailableReason: String?
                when {
                    isDeletedOrPrivate -> {
                        available = false
                        unavailableReason = if (raw.title.equals("Deleted video", ignoreCase = true)) {
                            "Deleted video"
                        } else {
                            "Private or unavailable video"
                        }
                    }
                    detail != null && !detail.isAvailable -> {
                        available = false
                        unavailableReason = detail.unavailableReason ?: "Playback restricted"
                    }
                    detail == null && enrichedById.isNotEmpty() -> {
                        available = false
                        unavailableReason = "Unavailable video"
                    }
                    else -> {
                        available = true
                        unavailableReason = null
                    }
                }

                val publishedIso = detail?.publishedAtIso ?: raw.publishedAtIso
                val publishedEpoch = detail?.publishedAtEpochMs
                    ?: YouTubeUrlParser.parseIso8601ToEpochMs(publishedIso)

                SeriesEpisode(
                    id = "yt_${playlistId}_${raw.position}_${raw.videoId}",
                    seasonNumber = 1,
                    episodeNumber = idx + 1,
                    title = detail?.title?.takeIf { it.isNotBlank() } ?: raw.title,
                    url = YouTubeUrlParser.buildCanonicalWatchUrl(raw.videoId, isYouTubeMusic),
                    format = format,
                    description = detail?.description ?: raw.description,
                    durationLabel = detail?.durationLabel,
                    imageUrl = detail?.thumbnailUrl ?: raw.thumbnailUrl,
                    youtubeVideoId = raw.videoId,
                    publishedAtIso = publishedIso,
                    publishedAtEpochMs = publishedEpoch,
                    channelOrArtist = detail?.channelOrArtist ?: raw.channelTitle ?: playlistChannel,
                    playlistPosition = raw.position,
                    isAvailable = available,
                    unavailableReason = unavailableReason,
                    isYouTubeMusic = isYouTubeMusic
                )
            }

        val truncatedNote = if (!pageToken.isNullOrBlank()) {
            "Showing first ${episodes.size} items from large playlist."
        } else {
            null
        }

        return YouTubeFetchResult.Success(
            YouTubePlaylistMetadata(
                playlistId = playlistId,
                title = playlistTitle,
                description = playlistDescription,
                thumbnailUrl = playlistThumb,
                channelOrArtist = playlistChannel,
                isYouTubeMusic = isYouTubeMusic,
                episodes = episodes,
                isPartialFeed = !pageToken.isNullOrBlank(),
                note = truncatedNote
            )
        )
    }

    private suspend fun fetchVideosBatchViaDataApi(
        videoIds: List<String>,
        apiKey: String
    ): YouTubeFetchResult<Map<String, YouTubeVideoMetadata>> {
        if (videoIds.isEmpty()) return YouTubeFetchResult.Success(emptyMap())
        val url = buildApiUrl(
            path = "videos",
            params = mapOf(
                "part" to "snippet,contentDetails,status",
                "id" to videoIds.joinToString(","),
                "key" to apiKey
            )
        ) ?: return YouTubeFetchResult.Error("Invalid YouTube videos API URL.")

        val resp = executeWithRetry(url)
            ?: return YouTubeFetchResult.Error("Network error while fetching YouTube video details.")
        if (!resp.isSuccessful) {
            return classifyApiError(resp.code, resp.body, "video metadata")
        }

        val json = runCatching { JSONObject(resp.body) }.getOrNull()
            ?: return YouTubeFetchResult.Error("Malformed YouTube video details response.")
        val items = json.optJSONArray("items") ?: return YouTubeFetchResult.Success(emptyMap())

        val result = LinkedHashMap<String, YouTubeVideoMetadata>()
        for (i in 0 until items.length()) {
            val item = items.optJSONObject(i) ?: continue
            val vid = item.optString("id", "").trim()
            if (!YouTubeUrlParser.isValidVideoId(vid)) continue
            val snippet = item.optJSONObject("snippet")
            val contentDetails = item.optJSONObject("contentDetails")
            val status = item.optJSONObject("status")

            val embeddable = status?.optBoolean("embeddable", true) ?: true
            val privacyStatus = status?.optString("privacyStatus", "public")?.lowercase(Locale.ROOT)
            val uploadStatus = status?.optString("uploadStatus", "processed")?.lowercase(Locale.ROOT)

            val available = embeddable &&
                privacyStatus != "private" &&
                uploadStatus != "rejected" &&
                uploadStatus != "deleted"

            val reason = when {
                privacyStatus == "private" -> "Private video"
                uploadStatus == "deleted" || uploadStatus == "rejected" -> "Removed video"
                !embeddable -> "Embedding disabled by uploader"
                else -> null
            }

            val publishedIso = snippet?.optString("publishedAt")?.takeIf { it.isNotBlank() }
            val durationLabel = YouTubeUrlParser.formatIso8601Duration(
                contentDetails?.optString("duration")
            )

            result[vid] = YouTubeVideoMetadata(
                videoId = vid,
                title = snippet?.optString("title")?.takeIf { it.isNotBlank() } ?: "YouTube Video ($vid)",
                channelOrArtist = snippet?.optString("channelTitle")?.takeIf { it.isNotBlank() },
                thumbnailUrl = extractBestThumbnail(snippet?.optJSONObject("thumbnails"))
                    ?: YouTubeUrlParser.buildThumbnailUrl(vid),
                durationLabel = durationLabel,
                publishedAtIso = publishedIso,
                publishedAtEpochMs = YouTubeUrlParser.parseIso8601ToEpochMs(publishedIso),
                description = snippet?.optString("description")?.takeIf { it.isNotBlank() },
                isAvailable = available,
                unavailableReason = reason
            )
        }
        return YouTubeFetchResult.Success(result)
    }

    // ==================== KEYLESS OFFICIAL FALLBACKS (oEmbed & ATOM RSS) ====================

    private suspend fun fetchVideoViaOembed(
        videoId: String,
        isYouTubeMusic: Boolean
    ): YouTubeFetchResult<YouTubeVideoMetadata> {
        val watchUrl = YouTubeUrlParser.buildCanonicalWatchUrl(videoId, isYouTubeMusic = false)
        val parsedBase = oembedBaseUrl.toHttpUrlOrNull()
            ?: return YouTubeFetchResult.Error("Invalid oEmbed URL.")
        val requestUrl = parsedBase.newBuilder()
            .addQueryParameter("url", watchUrl)
            .addQueryParameter("format", "json")
            .build()
            .toString()

        val resp = executeWithRetry(requestUrl)
            ?: return YouTubeFetchResult.Error("Network error while loading YouTube video metadata.")

        if (!resp.isSuccessful) {
            return when (resp.code) {
                401, 403 -> YouTubeFetchResult.Error("This YouTube video does not allow embedded playback.")
                404 -> YouTubeFetchResult.Error("YouTube video not found, private, or deleted.")
                else -> YouTubeFetchResult.Error("Failed to load YouTube video metadata (HTTP ${resp.code}).")
            }
        }

        val json = runCatching { JSONObject(resp.body) }.getOrNull()
            ?: return YouTubeFetchResult.Error("Malformed YouTube oEmbed response.")
        val title = json.optString("title", "").trim().ifBlank {
            if (isYouTubeMusic) "YouTube Music Track ($videoId)" else "YouTube Video ($videoId)"
        }
        val author = json.optString("author_name", "").trim().takeIf { it.isNotBlank() }
        val thumb = json.optString("thumbnail_url", "").trim().takeIf { it.isNotBlank() }
            ?: YouTubeUrlParser.buildThumbnailUrl(videoId)

        return YouTubeFetchResult.Success(
            YouTubeVideoMetadata(
                videoId = videoId,
                title = title,
                channelOrArtist = author,
                thumbnailUrl = thumb,
                isAvailable = true
            )
        )
    }

    private suspend fun fetchPlaylistViaRssFeed(
        playlistId: String,
        isYouTubeMusic: Boolean,
        preferredTitle: String?,
        extraNote: String?
    ): YouTubeFetchResult<YouTubePlaylistMetadata> {
        val parsedBase = rssFeedBaseUrl.toHttpUrlOrNull()
            ?: return YouTubeFetchResult.Error("Invalid YouTube RSS feed URL.")
        val requestUrl = parsedBase.newBuilder()
            .addQueryParameter("playlist_id", playlistId)
            .build()
            .toString()

        val resp = executeWithRetry(requestUrl)
            ?: return YouTubeFetchResult.Error("Network error while loading YouTube playlist feed.")

        if (!resp.isSuccessful) {
            return when (resp.code) {
                404 -> YouTubeFetchResult.Error("YouTube public feed unavailable (HTTP 404). Tap Enter API Key to load this playlist via YouTube Data API v3.")
                else -> YouTubeFetchResult.Error("YouTube public feed failed (HTTP ${resp.code}). Tap Enter API Key to load via YouTube Data API v3.")
            }
        }

        return parseAtomPlaylistFeed(
            xml = resp.body,
            playlistId = playlistId,
            isYouTubeMusic = isYouTubeMusic,
            preferredTitle = preferredTitle,
            extraNote = extraNote
        )
    }

    internal fun parseAtomPlaylistFeed(
        xml: String,
        playlistId: String,
        isYouTubeMusic: Boolean,
        preferredTitle: String? = null,
        extraNote: String? = null
    ): YouTubeFetchResult<YouTubePlaylistMetadata> {
        return try {
            val parser = Xml.newPullParser()
            parser.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false)
            parser.setInput(StringReader(xml))

            var feedTitle: String? = null
            var feedAuthor: String? = null
            var inEntry = false
            var inAuthor = false

            var entryVideoId: String? = null
            var entryTitle: String? = null
            var entryPublished: String? = null
            var entryAuthor: String? = null
            var entryThumb: String? = null
            var entryDescription: String? = null

            val episodes = mutableListOf<SeriesEpisode>()
            val format = if (isYouTubeMusic) StreamFormat.YOUTUBE_MUSIC else StreamFormat.YOUTUBE

            var eventType = parser.eventType
            while (eventType != XmlPullParser.END_DOCUMENT) {
                when (eventType) {
                    XmlPullParser.START_TAG -> {
                        val tag = parser.name?.lowercase(Locale.ROOT).orEmpty()
                        when (tag) {
                            "entry" -> {
                                inEntry = true
                                entryVideoId = null
                                entryTitle = null
                                entryPublished = null
                                entryAuthor = null
                                entryThumb = null
                                entryDescription = null
                            }
                            "author" -> inAuthor = true
                            "title" -> {
                                val text = parser.nextText().trim()
                                if (inEntry) {
                                    if (entryTitle == null && text.isNotBlank()) entryTitle = text
                                } else if (feedTitle == null && text.isNotBlank()) {
                                    feedTitle = text
                                }
                            }
                            "name" -> {
                                if (inAuthor) {
                                    val text = parser.nextText().trim()
                                    if (inEntry) {
                                        if (text.isNotBlank()) entryAuthor = text
                                    } else if (feedAuthor == null && text.isNotBlank()) {
                                        feedAuthor = text
                                    }
                                }
                            }
                            "yt:videoid", "videoid" -> {
                                if (inEntry) {
                                    val text = parser.nextText().trim()
                                    if (YouTubeUrlParser.isValidVideoId(text)) {
                                        entryVideoId = text
                                    }
                                }
                            }
                            "published" -> {
                                if (inEntry) {
                                    val text = parser.nextText().trim()
                                    if (text.isNotBlank()) entryPublished = text
                                }
                            }
                            "media:thumbnail", "thumbnail" -> {
                                if (inEntry && entryThumb == null) {
                                    val urlAttr = parser.getAttributeValue(null, "url")?.trim()
                                    if (!urlAttr.isNullOrBlank()) entryThumb = urlAttr
                                }
                            }
                            "media:description" -> {
                                if (inEntry && entryDescription == null) {
                                    val text = parser.nextText().trim()
                                    if (text.isNotBlank()) entryDescription = text
                                }
                            }
                        }
                    }
                    XmlPullParser.END_TAG -> {
                        val tag = parser.name?.lowercase(Locale.ROOT).orEmpty()
                        when (tag) {
                            "author" -> inAuthor = false
                            "entry" -> {
                                val vid = entryVideoId
                                if (!vid.isNullOrBlank()) {
                                    val position = episodes.size
                                    val title = entryTitle?.takeIf { it.isNotBlank() } ?: "Video #${position + 1}"
                                    episodes.add(
                                        SeriesEpisode(
                                            id = "yt_${playlistId}_${position}_$vid",
                                            seasonNumber = 1,
                                            episodeNumber = position + 1,
                                            title = title,
                                            url = YouTubeUrlParser.buildCanonicalWatchUrl(vid, isYouTubeMusic),
                                            format = format,
                                            description = entryDescription,
                                            imageUrl = entryThumb ?: YouTubeUrlParser.buildThumbnailUrl(vid),
                                            youtubeVideoId = vid,
                                            publishedAtIso = entryPublished,
                                            publishedAtEpochMs = YouTubeUrlParser.parseIso8601ToEpochMs(entryPublished),
                                            channelOrArtist = entryAuthor ?: feedAuthor,
                                            playlistPosition = position,
                                            isAvailable = true,
                                            isYouTubeMusic = isYouTubeMusic
                                        )
                                    )
                                }
                                inEntry = false
                            }
                        }
                    }
                }
                eventType = parser.next()
            }

            if (episodes.isEmpty()) {
                return YouTubeFetchResult.Error("No playable items found in YouTube playlist feed.")
            }

            val finalTitle = preferredTitle?.takeIf { it.isNotBlank() }
                ?: feedTitle?.takeIf { it.isNotBlank() }
                ?: if (isYouTubeMusic) "YouTube Music Playlist" else "YouTube Playlist"
            val note = extraNote ?: if (episodes.size >= 15) {
                "Public YouTube feed shows up to 15 items. Tap API Key (or set YOUTUBE_API_KEY in Secrets) for full pagination & durations."
            } else {
                null
            }

            YouTubeFetchResult.Success(
                YouTubePlaylistMetadata(
                    playlistId = playlistId,
                    title = finalTitle,
                    thumbnailUrl = episodes.firstOrNull()?.imageUrl,
                    channelOrArtist = feedAuthor ?: episodes.firstOrNull()?.channelOrArtist,
                    isYouTubeMusic = isYouTubeMusic,
                    episodes = episodes,
                    isPartialFeed = true,
                    note = note
                )
            )
        } catch (e: Exception) {
            YouTubeFetchResult.Error(e.localizedMessage ?: "Failed to parse YouTube playlist feed.")
        }
    }

    // ==================== HTTP & HELPERS ====================

    private data class HttpResp(val code: Int, val body: String) {
        val isSuccessful: Boolean get() = code in 200..299
    }

    private suspend fun executeWithRetry(url: String): HttpResp? {
        var attempt = 0
        var backoffMs = 350L
        while (attempt <= MAX_RETRIES) {
            try {
                val request = Request.Builder()
                    .url(url)
                    .header("User-Agent", CinePlayerManager.DEFAULT_USER_AGENT)
                    .header("Accept", "application/json, application/xml, text/xml, */*")
                    .build()
                okHttpClient.newCall(request).execute().use { response ->
                    val bodyStr = response.body?.string().orEmpty()
                    if (response.code in 500..599 && attempt < MAX_RETRIES) {
                        attempt++
                        delay(backoffMs)
                        backoffMs *= 2
                        continue
                    }
                    return HttpResp(response.code, bodyStr)
                }
            } catch (_: Exception) {
                if (attempt >= MAX_RETRIES) return null
                attempt++
                delay(backoffMs)
                backoffMs *= 2
            }
        }
        return null
    }

    private fun buildApiUrl(path: String, params: Map<String, String>): String? {
        val base = dataApiBaseUrl.trimEnd('/') + "/" + path.trimStart('/')
        val builder = base.toHttpUrlOrNull()?.newBuilder() ?: return null
        for ((k, v) in params) {
            builder.addQueryParameter(k, v)
        }
        return builder.build().toString()
    }

    private fun classifyApiError(code: Int, body: String, resourceLabel: String): YouTubeFetchResult.Error {
        val lower = body.lowercase(Locale.ROOT)
        return when {
            code == 403 && (lower.contains("quotaexceeded") || lower.contains("dailylimitexceeded")) ->
                YouTubeFetchResult.Error(
                    "YouTube Data API quota exceeded for today.",
                    isQuotaOrAuthError = true
                )
            code == 400 && lower.contains("keyinvalid") || code == 401 || code == 403 ->
                YouTubeFetchResult.Error(
                    "YouTube Data API key is invalid or restricted (HTTP $code).",
                    isQuotaOrAuthError = true
                )
            code == 404 ->
                YouTubeFetchResult.Error("YouTube $resourceLabel not found or is private.")
            else ->
                YouTubeFetchResult.Error("YouTube API error loading $resourceLabel (HTTP $code).")
        }
    }

    private fun extractBestThumbnail(thumbnailsObj: JSONObject?): String? {
        if (thumbnailsObj == null) return null
        for (size in listOf("high", "medium", "standard", "maxres", "default")) {
            val url = thumbnailsObj.optJSONObject(size)?.optString("url")?.trim()
            if (!url.isNullOrBlank()) return url
        }
        return null
    }

    companion object {
        const val DEFAULT_DATA_API_BASE_URL = "https://www.googleapis.com/youtube/v3"
        const val DEFAULT_OEMBED_URL = "https://www.youtube.com/oembed"
        const val DEFAULT_RSS_FEED_URL = "https://www.youtube.com/feeds/videos.xml"
        const val DEFAULT_MAX_PAGES = 20
        private const val CACHE_TTL_MS = 15L * 60L * 1000L
        private const val MAX_RETRIES = 2

        fun buildPlaylistItemId(playlistId: String, isYouTubeMusic: Boolean): String {
            val prefix = if (isYouTubeMusic) "ytm_pl_" else "yt_pl_"
            return "$prefix${playlistId.trim()}"
        }

        fun isUsableApiKey(raw: String?): Boolean {
            val key = raw?.trim().orEmpty()
            return key.isNotBlank() &&
                !key.equals("YOUR_YOUTUBE_API_KEY", ignoreCase = true) &&
                !key.startsWith("YOUR_", ignoreCase = true)
        }

        fun resolveConfiguredApiKey(): String {
            return runCatching { BuildConfig.YOUTUBE_API_KEY }.getOrDefault("")
        }
    }
}
