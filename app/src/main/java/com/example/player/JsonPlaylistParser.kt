package com.example.player

import android.content.Context
import android.net.Uri
import com.example.model.CatalogLabels
import com.example.model.CollectionMovie
import com.example.model.EpisodeSortOrder
import com.example.model.JsonPlaylistItem
import com.example.model.MediaContentType
import com.example.model.PlaylistAudioSpec
import com.example.model.SeriesEpisode
import com.example.model.SeriesSeason
import com.example.model.StreamFormat
import com.example.model.YouTubeImportMode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import java.util.Locale
import java.util.UUID

sealed class JsonPlaylistLoadResult {
    data class Success(
        val items: List<JsonPlaylistItem>,
        val sourceTitle: String?,
        val playlistCdnMirrors: List<String> = emptyList()
    ) : JsonPlaylistLoadResult()

    data class Error(val message: String) : JsonPlaylistLoadResult()
}

/**
 * Parses JSON playlists from HTTP/HTTPS URLs or local content:// / file:// files.
 *
 * Supports unified Movie + Series catalogs and CDN failover fields:
 *  - Top-level array: `[ { "title": "...", "url": "..." }, { "type": "series", "seasons": [...] } ]`
 *  - Wrapped object: `{ "title": "...", "cdnMirrors": [...], "headers": {...}, "items": [...], "movies": [...], "series": [...] }`
 *  - Categorized object: `{ "categories": [ { "name": "Action", "videos": [...] } ] }`
 *  - Series shapes: nested `"seasons": [ { "season": 1, "episodes": [...] } ]` OR flat `"episodes": [...]`
 */
class JsonPlaylistParser(
    private val context: Context,
    private val okHttpClient: OkHttpClient
) {
    suspend fun loadFromUrl(url: String): JsonPlaylistLoadResult = withContext(Dispatchers.IO) {
        val trimmed = url.trim()
        if (!trimmed.startsWith("http://", ignoreCase = true) &&
            !trimmed.startsWith("https://", ignoreCase = true)
        ) {
            return@withContext JsonPlaylistLoadResult.Error("JSON playlist URL must start with http:// or https://")
        }

        val raw = try {
            val request = Request.Builder()
                .url(trimmed)
                .header("User-Agent", CinePlayerManager.DEFAULT_USER_AGENT)
                .header("Accept", "application/json, text/plain, */*")
                .build()
            okHttpClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    return@withContext JsonPlaylistLoadResult.Error(
                        "Failed to load JSON playlist (HTTP ${response.code})"
                    )
                }
                val body = response.body ?: return@withContext JsonPlaylistLoadResult.Error(
                    "Empty response from JSON playlist URL"
                )
                val source = body.source()
                // Cap at 4 MB and read directly without cloning the okio buffer
                source.request(4_194_304L)
                val toRead = minOf(source.buffer.size, 4_194_304L)
                source.readByteArray(toRead).toString(Charsets.UTF_8)
            }
        } catch (e: Exception) {
            return@withContext JsonPlaylistLoadResult.Error(
                e.localizedMessage ?: "Network error while loading JSON playlist"
            )
        }

        parseJson(raw, fallbackSourceTitle = MediaFormatDetector.inferTitle(trimmed))
    }

    suspend fun loadFromLocalUri(uri: Uri): JsonPlaylistLoadResult = withContext(Dispatchers.IO) {
        val raw = runCatching {
            val stream = when (uri.scheme) {
                "file" -> uri.path?.let { File(it) }?.takeIf { it.exists() }?.inputStream()
                else -> context.contentResolver.openInputStream(uri)
            }
            stream?.use { input ->
                BufferedReader(InputStreamReader(input, Charsets.UTF_8)).use { reader ->
                    val maxChars = 4_194_304
                    val sb = StringBuilder()
                    val buf = CharArray(8_192)
                    var total = 0
                    while (total < maxChars) {
                        val n = reader.read(buf, 0, minOf(buf.size, maxChars - total))
                        if (n <= 0) break
                        sb.append(buf, 0, n)
                        total += n
                    }
                    sb.toString()
                }
            }
        }.getOrNull()

        if (raw.isNullOrBlank()) {
            return@withContext JsonPlaylistLoadResult.Error("Could not read JSON playlist file.")
        }

        parseJson(raw, fallbackSourceTitle = "Local JSON Playlist")
    }

    fun parseJson(raw: String, fallbackSourceTitle: String? = null): JsonPlaylistLoadResult {
        val clean = raw.trimStart('\uFEFF', ' ', '\r', '\n', '\t')
        if (clean.isBlank()) {
            return JsonPlaylistLoadResult.Error("JSON playlist is empty.")
        }

        val root = runCatching { JSONTokener(clean).nextValue() }.getOrElse { err ->
            return JsonPlaylistLoadResult.Error("Invalid JSON format: ${err.localizedMessage ?: "parse error"}")
        }

        val collected = mutableListOf<JsonPlaylistItem>()
        var playlistTitle: String? = fallbackSourceTitle
        var playlistCdnMirrors: List<String> = emptyList()

        when (root) {
            is JSONArray -> {
                collectArrayItems(
                    array = root,
                    defaultGroup = "Movies",
                    defaultTypeHint = null,
                    playlistMirrors = emptyList(),
                    playlistHeaders = emptyMap(),
                    target = collected
                )
            }
            is JSONObject -> {
                playlistTitle = root.optFirstString("name", "title", "playlistName", "playlist_title")
                    ?: fallbackSourceTitle
                playlistCdnMirrors = extractStringList(
                    root,
                    "cdnMirrors", "cdn_mirrors", "mirrorHosts", "fallbackHosts", "cdnBases"
                )
                val playlistHeaders = extractHeaders(root)

                val categories = root.optJSONArray("categories")
                if (categories != null) {
                    for (i in 0 until categories.length()) {
                        val cat = categories.optJSONObject(i) ?: continue
                        val groupName = cat.optFirstString("name", "title", "category", "genre") ?: "Movies"
                        val catArrays = findCatalogArrays(cat)
                        for ((arr, hint) in catArrays) {
                            collectArrayItems(
                                array = arr,
                                defaultGroup = groupName,
                                defaultTypeHint = hint,
                                playlistMirrors = playlistCdnMirrors,
                                playlistHeaders = playlistHeaders,
                                target = collected
                            )
                        }
                    }
                }

                // Collect ALL catalog arrays (supports combined "movies" + "series" + "collections" + "items" in one JSON!)
                val rootArrays = findCatalogArrays(root)
                for ((arr, hint) in rootArrays) {
                    val defaultGroup = when (hint) {
                        MediaContentType.SERIES -> "Series"
                        MediaContentType.COLLECTION -> "Collections"
                        else -> "Movies"
                    }
                    collectArrayItems(
                        array = arr,
                        defaultGroup = defaultGroup,
                        defaultTypeHint = hint,
                        playlistMirrors = playlistCdnMirrors,
                        playlistHeaders = playlistHeaders,
                        target = collected
                    )
                }

                // Fallback: single-item JSON object directly describing a playable movie, series, or collection
                if (collected.isEmpty()) {
                    parseItemObject(
                        obj = root,
                        defaultGroup = "Movies",
                        defaultTypeHint = null,
                        playlistMirrors = playlistCdnMirrors,
                        playlistHeaders = playlistHeaders
                    )?.let { collected.add(it) }
                }
            }
            else -> {
                return JsonPlaylistLoadResult.Error("JSON root must be an array or playlist object.")
            }
        }

        if (collected.isEmpty()) {
            return JsonPlaylistLoadResult.Error("No playable movies, collections, or series found in JSON playlist.")
        }

        val deduped = collected.distinctBy { item ->
            when {
                item.isYouTubePlaylist -> "ytpl::${if (item.isYouTubeMusic) "ytm" else "yt"}::${item.youtubePlaylistId}"
                item.isSeries -> "series::${item.id}"
                item.isCollection -> "collection::${item.id}"
                !item.youtubeVideoId.isNullOrBlank() -> "ytv::${if (item.isYouTubeMusic) "ytm" else "yt"}::${item.youtubeVideoId}"
                else -> "movie::${item.url}"
            }
        }
        return JsonPlaylistLoadResult.Success(
            items = deduped,
            sourceTitle = playlistTitle,
            playlistCdnMirrors = playlistCdnMirrors
        )
    }

    private fun findCatalogArrays(obj: JSONObject): List<Pair<JSONArray, MediaContentType?>> {
        val result = mutableListOf<Pair<JSONArray, MediaContentType?>>()
        val consumedKeys = mutableSetOf("categories", "cdnMirrors", "cdn_mirrors", "mirrorHosts", "fallbackHosts", "cdnBases")

        val preferredKeys = listOf(
            "items" to null,
            "movies" to MediaContentType.MOVIE,
            "collections" to MediaContentType.COLLECTION,
            "franchises" to MediaContentType.COLLECTION,
            "movieSeries" to MediaContentType.COLLECTION,
            "movie_series" to MediaContentType.COLLECTION,
            "series" to MediaContentType.SERIES,
            "shows" to MediaContentType.SERIES,
            "tvShows" to MediaContentType.SERIES,
            "tv_shows" to MediaContentType.SERIES,
            "videos" to null,
            "playlist" to null,
            "playlists" to null,
            "channels" to null,
            "streams" to null,
            "media" to null,
            "entries" to null,
            "results" to null,
            "data" to null,
            "catalog" to null,
            "tracks" to null,
            "youtube" to null,
            "youtubePlaylists" to MediaContentType.SERIES,
            "youtube_playlists" to MediaContentType.SERIES,
            "music" to null
        )

        for ((key, hint) in preferredKeys) {
            obj.optJSONArray(key)?.let { arr ->
                result.add(arr to hint)
                consumedKeys.add(key)
            }
        }

        if (result.isEmpty()) {
            val keys = obj.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                if (k in consumedKeys) continue
                obj.optJSONArray(k)?.let { arr ->
                    if (arr.length() > 0 && arr.optJSONObject(0) != null) {
                        val hint = if (k.contains("series", ignoreCase = true) || k.contains("show", ignoreCase = true)) {
                            MediaContentType.SERIES
                        } else {
                            null
                        }
                        result.add(arr to hint)
                    }
                }
            }
        }
        return result
    }

    private fun collectArrayItems(
        array: JSONArray,
        defaultGroup: String,
        defaultTypeHint: MediaContentType?,
        playlistMirrors: List<String>,
        playlistHeaders: Map<String, String>,
        target: MutableList<JsonPlaylistItem>
    ) {
        data class GroupedMovieDraft(
            val collectionTitle: String,
            val groupTitle: String,
            val movie: CollectionMovie
        )

        val groupedByCollection = LinkedHashMap<String, MutableList<GroupedMovieDraft>>()
        val insertionOrder = mutableListOf<Any>() // Either JsonPlaylistItem or collectionKey String

        for (i in 0 until array.length()) {
            val obj = array.optJSONObject(i) ?: continue
            val flatCollectionName = extractFlatCollectionName(obj)
            val isExplicitContainer = obj.optJSONArray("seasons") != null ||
                obj.optJSONArray("episodes") != null ||
                obj.optJSONArray("movies") != null ||
                obj.optJSONArray("films") != null ||
                obj.optJSONArray("parts") != null ||
                obj.optJSONArray("videos") != null ||
                obj.optJSONArray("tracks") != null ||
                obj.optJSONArray("urls") != null

            if (flatCollectionName != null && !isExplicitContainer) {
                val itemHeaders = mergeHeaders(playlistHeaders, extractHeaders(obj))
                val movie = parseCollectionMovieObject(
                    movieObj = obj,
                    collectionId = buildCollectionSlugId(flatCollectionName),
                    defaultOrder = i + 1,
                    playlistMirrors = playlistMirrors,
                    inheritedHeaders = itemHeaders
                )
                if (movie != null) {
                    val key = flatCollectionName.trim().lowercase(Locale.ROOT)
                    val bucket = groupedByCollection.getOrPut(key) {
                        insertionOrder.add(key)
                        mutableListOf()
                    }
                    val itemGroup = extractGroup(obj) ?: defaultGroup
                    bucket.add(
                        GroupedMovieDraft(
                            collectionTitle = flatCollectionName.trim(),
                            groupTitle = itemGroup,
                            movie = movie
                        )
                    )
                    continue
                }
            }

            parseItemObject(
                obj = obj,
                defaultGroup = defaultGroup,
                defaultTypeHint = defaultTypeHint,
                playlistMirrors = playlistMirrors,
                playlistHeaders = playlistHeaders
            )?.let { insertionOrder.add(it) }
        }

        for (entry in insertionOrder) {
            when (entry) {
                is JsonPlaylistItem -> target.add(entry)
                is String -> {
                    val drafts = groupedByCollection[entry].orEmpty()
                    if (drafts.isEmpty()) continue
                    val sortedMovies = drafts
                        .map { it.movie }
                        .distinctBy { it.url }
                        .sortedWith(
                            compareBy<CollectionMovie> { it.order }
                                .thenBy { it.releaseYear?.toIntOrNull() ?: Int.MAX_VALUE }
                        )
                        .mapIndexed { idx, m -> m.copy(order = idx + 1) }
                    val first = sortedMovies.first()
                    val title = drafts.first().collectionTitle
                    val group = drafts.first().groupTitle.ifBlank { "Collections" }
                    val yearSpan = computeCollectionYearSpan(sortedMovies)
                    target.add(
                        JsonPlaylistItem(
                            id = buildCollectionSlugId(title),
                            title = title,
                            url = first.url,
                            groupTitle = group,
                            format = first.format,
                            imageUrl = sortedMovies.firstNotNullOfOrNull { it.imageUrl },
                            imdbId = null,
                            imdbRating = sortedMovies.firstNotNullOfOrNull { it.imdbRating },
                            releaseYear = yearSpan,
                            description = "${sortedMovies.size} films in the $title",
                            subtitleUrl = first.subtitleUrl,
                            subtitleLabel = first.subtitleLabel,
                            contentType = MediaContentType.COLLECTION,
                            mirrors = first.mirrors,
                            headers = first.headers,
                            collectionMovies = sortedMovies,
                            externalAudios = first.externalAudios
                        )
                    )
                }
            }
        }
    }

    private fun parseItemObject(
        obj: JSONObject,
        defaultGroup: String,
        defaultTypeHint: MediaContentType?,
        playlistMirrors: List<String>,
        playlistHeaders: Map<String, String>
    ): JsonPlaylistItem? {
        val rawContentType = obj.optFirstString("contentType", "content_type", "mediaType", "media_type", "kind", "type")
            ?.lowercase(Locale.ROOT)
        val sortOrder = EpisodeSortOrder.fromKey(
            obj.optFirstString("sortOrder", "sort_order", "sort", "defaultSort", "default_sort")
        )
        val importMode = YouTubeImportMode.fromKey(
            obj.optFirstString("importMode", "import_mode", "youtubeImportMode", "playlistImportMode")
        )
        val rawUrlCandidate = extractStreamUrl(obj)
            ?: obj.optFirstString("playlistUrl", "playlist_url", "youtubeUrl", "youtube_url")
        val explicitPlaylistId = obj.optFirstString("playlistId", "playlist_id", "youtubePlaylistId", "youtube_playlist_id")
            ?.takeIf { YouTubeUrlParser.isValidPlaylistId(it) }
        val explicitVideoId = obj.optFirstString("videoId", "video_id", "youtubeVideoId", "youtube_video_id")
            ?.takeIf { YouTubeUrlParser.isValidVideoId(it) }
        val parsedYtUrl = rawUrlCandidate?.let { YouTubeUrlParser.parse(it) }

        val resolvedPlaylistId = explicitPlaylistId ?: parsedYtUrl?.playlistId
        val resolvedVideoId = explicitVideoId ?: parsedYtUrl?.videoId
        val isYtMusicFlag = obj.optBooleanOrNull("isYouTubeMusic", "is_youtube_music", "youtubeMusic")
            ?: (parsedYtUrl?.isYouTubeMusic == true ||
                rawContentType?.contains("youtube_music") == true ||
                rawContentType == "ytm" ||
                rawContentType == "music_track" ||
                rawContentType == "music_playlist")

        val hasGroupedYouTubeArray = obj.optJSONArray("videos") != null ||
            obj.optJSONArray("tracks") != null ||
            obj.optJSONArray("urls") != null

        val hasCollectionMovies = obj.optJSONArray("movies") != null ||
            obj.optJSONArray("films") != null ||
            obj.optJSONArray("parts") != null
        val isCollectionObject = hasCollectionMovies ||
            rawContentType == "collection" ||
            rawContentType == "franchise" ||
            rawContentType == "saga" ||
            rawContentType == "movie_series" ||
            rawContentType == "movieseries" ||
            rawContentType == "boxset" ||
            rawContentType == "box_set" ||
            (defaultTypeHint == MediaContentType.COLLECTION &&
                (hasCollectionMovies || obj.optJSONArray("items") != null || obj.optJSONArray("videos") != null))

        // Older exporters flatten /playlist?list=… into type:movie. There is no single
        // video to play in that case. A /watch?v=…&list=… still respects video-only.
        val isExplicitYouTubePlaylist = !resolvedPlaylistId.isNullOrBlank() && when {
            resolvedVideoId == null -> true
            importMode == YouTubeImportMode.VIDEO_ONLY -> false
            importMode == YouTubeImportMode.PLAYLIST -> true
            rawContentType in setOf("youtube_video", "youtube_music_track", "video", "track", "movie") -> false
            rawContentType in setOf("youtube_playlist", "youtube_music_playlist", "playlist", "youtube_series", "series") -> true
            parsedYtUrl?.isCombinedVideoAndPlaylist == true -> true
            else -> explicitPlaylistId != null && resolvedVideoId == null
        }

        val hasSeasonsOrEpisodes = obj.optJSONArray("seasons") != null ||
            obj.optJSONArray("episodes") != null ||
            (!isCollectionObject && hasGroupedYouTubeArray)
        val isSeriesObject = !isCollectionObject && (
            hasSeasonsOrEpisodes ||
                isExplicitYouTubePlaylist ||
                rawContentType == "series" ||
                rawContentType == "youtube_series" ||
                rawContentType == "youtube_playlist" ||
                rawContentType == "youtube_music_playlist" ||
                rawContentType == "show" ||
                rawContentType == "tv" ||
                rawContentType == "tvshow" ||
                (defaultTypeHint == MediaContentType.SERIES && hasSeasonsOrEpisodes)
            )

        val itemId = obj.optFirstString("id") ?: when {
            isExplicitYouTubePlaylist && !resolvedPlaylistId.isNullOrBlank() ->
                YouTubeMetadataClient.buildPlaylistItemId(resolvedPlaylistId, isYtMusicFlag)
            else -> UUID.randomUUID().toString()
        }
        val itemHeaders = mergeHeaders(playlistHeaders, extractHeaders(obj))

        if (isCollectionObject) {
            val movies = parseCollectionMovies(
                collectionObj = obj,
                collectionId = itemId,
                playlistMirrors = playlistMirrors,
                inheritedHeaders = itemHeaders
            )
            if (movies.isEmpty()) return null

            val firstMovie = movies.first()
            val title = obj.optFirstString("title", "name", "collectionTitle", "collection_title", "franchise")
                ?.takeIf { it.isNotBlank() } ?: "Untitled Collection"
            val group = extractGroup(obj) ?: if (defaultGroup == "Movies") "Collections" else defaultGroup
            val imageUrl = extractImageUrl(obj) ?: movies.firstNotNullOfOrNull { it.imageUrl }
            val imdbRaw = obj.optFirstString(
                "imdbId", "imdb_id", "imdb", "imdbUrl", "imdb_url", "imdbLink", "imdb_link", "tconst", "tt"
            )
            val imdbId = ImdbMetadataClient.extractImdbId(imdbRaw)
            val rating = extractRating(obj) ?: movies.firstNotNullOfOrNull { it.imdbRating }
            val year = obj.optFirstString("year", "releaseYear", "release_year", "years")
                ?.takeIf { it.isNotBlank() }
                ?: computeCollectionYearSpan(movies)
            val description = obj.optFirstString("description", "plot", "overview", "synopsis", "summary")
                ?: "${movies.size} films in the $title"

            return JsonPlaylistItem(
                id = itemId,
                title = title,
                url = firstMovie.url,
                groupTitle = group,
                format = firstMovie.format,
                imageUrl = imageUrl,
                imdbId = imdbId,
                imdbRating = rating,
                releaseYear = year,
                description = description,
                subtitleUrl = firstMovie.subtitleUrl,
                subtitleLabel = firstMovie.subtitleLabel,
                contentType = MediaContentType.COLLECTION,
                mirrors = firstMovie.mirrors,
                headers = itemHeaders,
                collectionMovies = movies,
                externalAudios = firstMovie.externalAudios,
                labels = extractLabels(obj)
            )
        }

        if (isSeriesObject) {
            val seasons = parseSeasons(
                seriesObj = obj,
                seriesId = itemId,
                playlistMirrors = playlistMirrors,
                inheritedHeaders = itemHeaders,
                defaultIsYouTubeMusic = isYtMusicFlag
            )
            if (seasons.isEmpty() && !isExplicitYouTubePlaylist) return null

            val firstEp = seasons.firstOrNull()?.episodes?.firstOrNull()
            val isYtSeries = isExplicitYouTubePlaylist ||
                isYtMusicFlag ||
                rawContentType?.startsWith("youtube") == true ||
                seasons.any { s -> s.episodes.any { it.isYouTube } }

            val defaultSeriesTitle = when {
                isExplicitYouTubePlaylist && isYtMusicFlag -> "YouTube Music Playlist"
                isExplicitYouTubePlaylist -> "YouTube Playlist"
                else -> "Untitled Series"
            }
            val title = obj.optFirstString("title", "name", "seriesTitle", "series_title", "showName")
                ?.takeIf { it.isNotBlank() } ?: defaultSeriesTitle
            val defaultSeriesGroup = when {
                isYtMusicFlag -> "YouTube Music"
                isYtSeries -> "YouTube"
                defaultGroup == "Movies" -> "Series"
                else -> defaultGroup
            }
            val group = extractGroup(obj) ?: defaultSeriesGroup
            val imageUrl = extractImageUrl(obj)
                ?: firstEp?.imageUrl
                ?: resolvedVideoId?.let { YouTubeUrlParser.buildThumbnailUrl(it) }
            val imdbRaw = obj.optFirstString(
                "imdbId", "imdb_id", "imdb", "imdbUrl", "imdb_url", "imdbLink", "imdb_link", "tconst", "tt"
            )
            val imdbId = ImdbMetadataClient.extractImdbId(imdbRaw)
                ?: ImdbMetadataClient.extractImdbId(obj.optFirstString("id"))
            val rating = extractRating(obj)
            val year = obj.optFirstString("year", "releaseYear", "release_year", "datePublished")
                ?.let { Regex("""\b(19|20)\d{2}\b""").find(it)?.value ?: it }
            val description = obj.optFirstString("description", "plot", "overview", "synopsis", "summary")
            val channelOrArtist = obj.optFirstString("channel", "channelTitle", "channel_title", "artist", "author")
            val publishedAtIso = obj.optFirstString("publishedAt", "published_at", "publishedDate", "published_date")
            val seriesUrl = when {
                !resolvedPlaylistId.isNullOrBlank() ->
                    YouTubeUrlParser.buildCanonicalPlaylistUrl(resolvedPlaylistId, isYtMusicFlag)
                firstEp != null -> firstEp.url
                !rawUrlCandidate.isNullOrBlank() -> rawUrlCandidate
                else -> ""
            }
            val seriesFormat = when {
                isYtMusicFlag -> StreamFormat.YOUTUBE_MUSIC
                isYtSeries -> firstEp?.format?.takeIf { it.isYouTubeFormat } ?: StreamFormat.YOUTUBE
                else -> firstEp?.format ?: StreamFormat.AUTO
            }

            return JsonPlaylistItem(
                id = itemId,
                title = title,
                url = seriesUrl,
                groupTitle = group,
                format = seriesFormat,
                imageUrl = imageUrl,
                imdbId = imdbId,
                imdbRating = rating,
                releaseYear = year,
                description = description,
                subtitleUrl = firstEp?.subtitleUrl,
                subtitleLabel = firstEp?.subtitleLabel,
                contentType = MediaContentType.SERIES,
                mirrors = firstEp?.mirrors.orEmpty(),
                headers = itemHeaders,
                seasons = seasons,
                externalAudios = firstEp?.externalAudios.orEmpty(),
                youtubeVideoId = resolvedVideoId,
                youtubePlaylistId = if (isExplicitYouTubePlaylist) resolvedPlaylistId else null,
                youtubeImportMode = if (isExplicitYouTubePlaylist) YouTubeImportMode.PLAYLIST else importMode,
                isYouTubeMusic = isYtMusicFlag,
                channelOrArtist = channelOrArtist,
                publishedAtIso = publishedAtIso,
                publishedAtEpochMs = YouTubeUrlParser.parseIso8601ToEpochMs(publishedAtIso),
                sortOrder = sortOrder,
                labels = extractLabels(obj)
            )
        }

        // Standard Movie / Single Stream / Individual YouTube Video or YouTube Music Track
        val streamUrl = rawUrlCandidate
            ?: resolvedVideoId?.let { YouTubeUrlParser.buildCanonicalWatchUrl(it, isYtMusicFlag) }
            ?: return null
        if (!MediaFormatDetector.isValidMediaLink(streamUrl)) return null

        val canonicalUrl = if (!resolvedVideoId.isNullOrBlank() && parsedYtUrl != null) {
            if (importMode == YouTubeImportMode.VIDEO_ONLY) {
                YouTubeUrlParser.buildCanonicalWatchUrl(resolvedVideoId, isYtMusicFlag)
            } else {
                parsedYtUrl.normalizedUrl
            }
        } else {
            streamUrl
        }

        val rawTitle = obj.optFirstString("title", "name", "label", "movieName", "movie_name", "channel")
        val title = rawTitle?.takeIf { it.isNotBlank() } ?: MediaFormatDetector.inferTitle(canonicalUrl)

        val formatHint = obj.optFirstString("format", "mimeType", "mime_type", "type")
        val format = when {
            isYtMusicFlag -> StreamFormat.YOUTUBE_MUSIC
            !resolvedVideoId.isNullOrBlank() || parsedYtUrl != null -> StreamFormat.YOUTUBE
            else -> resolveFormat(formatHint, canonicalUrl)
        }

        val group = extractGroup(obj) ?: when {
            isYtMusicFlag -> "YouTube Music"
            format == StreamFormat.YOUTUBE -> "YouTube"
            else -> defaultGroup
        }
        val imageUrl = extractImageUrl(obj)
            ?: resolvedVideoId?.let { YouTubeUrlParser.buildThumbnailUrl(it) }
        val imdbRaw = obj.optFirstString(
            "imdbId", "imdb_id", "imdb", "imdbUrl", "imdb_url", "imdbLink", "imdb_link", "tconst", "tt"
        )
        val imdbId = ImdbMetadataClient.extractImdbId(imdbRaw)
            ?: ImdbMetadataClient.extractImdbId(obj.optFirstString("id"))

        val rating = extractRating(obj)
        val publishedAtIso = obj.optFirstString("publishedAt", "published_at", "publishedDate", "published_date")
        val year = obj.optFirstString("year", "releaseYear", "release_year", "datePublished")
            ?.let { Regex("""\b(19|20)\d{2}\b""").find(it)?.value ?: it }
            ?: publishedAtIso?.let { Regex("""\b(19|20)\d{2}\b""").find(it)?.value }
        val description = obj.optFirstString("description", "plot", "overview", "synopsis", "summary")
        val channelOrArtist = obj.optFirstString("channel", "channelTitle", "channel_title", "artist", "author")
        val subtitlePair = extractSubtitle(obj)
        val externalAudios = extractExternalAudios(obj)

        val explicitMirrors = extractItemMirrors(obj, primaryUrl = canonicalUrl)
        val resolvedCandidates = if (format.isYouTubeFormat) {
            listOf(canonicalUrl)
        } else {
            CdnMirrorResolver.buildCandidateUrls(
                primaryUrl = canonicalUrl,
                itemMirrors = explicitMirrors,
                playlistCdnMirrors = playlistMirrors
            )
        }
        val backupMirrors = resolvedCandidates.drop(1)

        return JsonPlaylistItem(
            id = itemId,
            title = title,
            url = canonicalUrl,
            groupTitle = group,
            format = format,
            imageUrl = imageUrl,
            imdbId = imdbId,
            imdbRating = rating,
            releaseYear = year,
            description = description,
            subtitleUrl = subtitlePair?.first,
            subtitleLabel = subtitlePair?.second,
            contentType = MediaContentType.MOVIE,
            mirrors = backupMirrors,
            headers = itemHeaders,
            seasons = emptyList(),
            externalAudios = externalAudios,
            youtubeVideoId = resolvedVideoId,
            youtubePlaylistId = null,
            youtubeImportMode = importMode,
            isYouTubeMusic = isYtMusicFlag,
            channelOrArtist = channelOrArtist,
            publishedAtIso = publishedAtIso,
            publishedAtEpochMs = YouTubeUrlParser.parseIso8601ToEpochMs(publishedAtIso),
            sortOrder = sortOrder,
            labels = extractLabels(obj),
            durationLabel = obj.optFirstString("duration", "runtime", "length")
        )
    }

    private fun parseSeasons(
        seriesObj: JSONObject,
        seriesId: String,
        playlistMirrors: List<String>,
        inheritedHeaders: Map<String, String>,
        defaultIsYouTubeMusic: Boolean = false
    ): List<SeriesSeason> {
        val seasonsArray = seriesObj.optJSONArray("seasons")
        if (seasonsArray != null && seasonsArray.length() > 0) {
            val parsedSeasons = mutableListOf<SeriesSeason>()
            for (sIdx in 0 until seasonsArray.length()) {
                val seasonObj = seasonsArray.optJSONObject(sIdx) ?: continue
                val seasonNum = seasonObj.optIntOrNull("season", "seasonNumber", "season_number", "number")
                    ?: (sIdx + 1)
                val seasonTitle = seasonObj.optFirstString("title", "name") ?: "Season $seasonNum"
                val seasonHeaders = mergeHeaders(inheritedHeaders, extractHeaders(seasonObj))
                val episodesArr = seasonObj.optJSONArray("episodes")
                    ?: seasonObj.optJSONArray("items")
                    ?: seasonObj.optJSONArray("videos")
                    ?: seasonObj.optJSONArray("tracks")
                    ?: seasonObj.optJSONArray("urls")
                    ?: continue

                val episodes = mutableListOf<SeriesEpisode>()
                for (eIdx in 0 until episodesArr.length()) {
                    parseEpisodeEntry(
                        rawEntry = episodesArr.opt(eIdx),
                        seriesId = seriesId,
                        defaultSeasonNum = seasonNum,
                        defaultEpisodeNum = eIdx + 1,
                        defaultPlaylistPos = eIdx,
                        playlistMirrors = playlistMirrors,
                        inheritedHeaders = seasonHeaders,
                        defaultIsYouTubeMusic = defaultIsYouTubeMusic
                    )?.let { episodes.add(it) }
                }

                if (episodes.isNotEmpty()) {
                    parsedSeasons.add(
                        SeriesSeason(
                            seasonNumber = seasonNum,
                            title = seasonTitle,
                            episodes = episodes.sortedBy { it.episodeNumber }
                        )
                    )
                }
            }
            if (parsedSeasons.isNotEmpty()) {
                return parsedSeasons.sortedBy { it.seasonNumber }
            }
        }

        // Flat "episodes" / "videos" / "tracks" / "urls" fallback (grouped automatically by seasonNumber, defaulting to Season 1)
        val flatEpisodesArr = seriesObj.optJSONArray("episodes")
            ?: seriesObj.optJSONArray("videos")
            ?: seriesObj.optJSONArray("tracks")
            ?: seriesObj.optJSONArray("urls")
            ?: return emptyList()
        val flatEpisodes = mutableListOf<SeriesEpisode>()
        for (eIdx in 0 until flatEpisodesArr.length()) {
            val rawEntry = flatEpisodesArr.opt(eIdx)
            val seasonNum = (rawEntry as? JSONObject)
                ?.optIntOrNull("season", "seasonNumber", "season_number") ?: 1
            parseEpisodeEntry(
                rawEntry = rawEntry,
                seriesId = seriesId,
                defaultSeasonNum = seasonNum,
                defaultEpisodeNum = eIdx + 1,
                defaultPlaylistPos = eIdx,
                playlistMirrors = playlistMirrors,
                inheritedHeaders = inheritedHeaders,
                defaultIsYouTubeMusic = defaultIsYouTubeMusic
            )?.let { flatEpisodes.add(it) }
        }
        if (flatEpisodes.isEmpty()) return emptyList()

        val defaultSeasonLabel = if (defaultIsYouTubeMusic) "Tracks" else null
        return flatEpisodes
            .groupBy { it.seasonNumber }
            .toSortedMap()
            .map { (seasonNum, eps) ->
                SeriesSeason(
                    seasonNumber = seasonNum,
                    title = if (seasonNum == 1 && defaultSeasonLabel != null) defaultSeasonLabel else "Season $seasonNum",
                    episodes = eps.sortedBy { it.episodeNumber }
                )
            }
    }

    private fun parseEpisodeEntry(
        rawEntry: Any?,
        seriesId: String,
        defaultSeasonNum: Int,
        defaultEpisodeNum: Int,
        defaultPlaylistPos: Int,
        playlistMirrors: List<String>,
        inheritedHeaders: Map<String, String>,
        defaultIsYouTubeMusic: Boolean
    ): SeriesEpisode? {
        return when (rawEntry) {
            is String -> {
                val url = rawEntry.trim()
                if (!MediaFormatDetector.isValidMediaLink(url)) return null
                val parsedYt = YouTubeUrlParser.parse(url)
                val isYtMusic = parsedYt?.isYouTubeMusic == true || defaultIsYouTubeMusic
                val format = when {
                    parsedYt != null && isYtMusic -> StreamFormat.YOUTUBE_MUSIC
                    parsedYt != null -> StreamFormat.YOUTUBE
                    else -> MediaFormatDetector.detectFormat(url)
                }
                val videoId = parsedYt?.videoId
                SeriesEpisode(
                    id = "${seriesId}_s${defaultSeasonNum}_e${defaultEpisodeNum}",
                    seasonNumber = defaultSeasonNum,
                    episodeNumber = defaultEpisodeNum,
                    title = MediaFormatDetector.inferTitle(url),
                    url = parsedYt?.normalizedUrl ?: url,
                    headers = inheritedHeaders,
                    format = format,
                    imageUrl = videoId?.let { YouTubeUrlParser.buildThumbnailUrl(it) },
                    youtubeVideoId = videoId,
                    playlistPosition = defaultPlaylistPos,
                    isAvailable = true,
                    isYouTubeMusic = isYtMusic
                )
            }
            is JSONObject -> parseEpisodeObject(
                epObj = rawEntry,
                seriesId = seriesId,
                defaultSeasonNum = defaultSeasonNum,
                defaultEpisodeNum = defaultEpisodeNum,
                defaultPlaylistPos = defaultPlaylistPos,
                playlistMirrors = playlistMirrors,
                inheritedHeaders = inheritedHeaders,
                defaultIsYouTubeMusic = defaultIsYouTubeMusic
            )
            else -> null
        }
    }

    private fun parseEpisodeObject(
        epObj: JSONObject,
        seriesId: String,
        defaultSeasonNum: Int,
        defaultEpisodeNum: Int,
        defaultPlaylistPos: Int,
        playlistMirrors: List<String>,
        inheritedHeaders: Map<String, String>,
        defaultIsYouTubeMusic: Boolean = false
    ): SeriesEpisode? {
        val explicitVideoId = epObj.optFirstString("videoId", "video_id", "youtubeVideoId", "youtube_video_id")
            ?.takeIf { YouTubeUrlParser.isValidVideoId(it) }
        val rawStreamUrl = extractStreamUrl(epObj)
            ?: explicitVideoId?.let { YouTubeUrlParser.buildCanonicalWatchUrl(it, defaultIsYouTubeMusic) }
            ?: return null
        if (!MediaFormatDetector.isValidMediaLink(rawStreamUrl)) return null

        val parsedYt = YouTubeUrlParser.parse(rawStreamUrl)
        val videoId = explicitVideoId ?: parsedYt?.videoId
        val isYtMusic = epObj.optBooleanOrNull("isYouTubeMusic", "is_youtube_music")
            ?: (parsedYt?.isYouTubeMusic == true || defaultIsYouTubeMusic)
        val streamUrl = if (parsedYt != null && !videoId.isNullOrBlank()) {
            YouTubeUrlParser.buildCanonicalWatchUrl(videoId, isYtMusic)
        } else {
            rawStreamUrl
        }

        val seasonNum = epObj.optIntOrNull("season", "seasonNumber", "season_number") ?: defaultSeasonNum
        val episodeNum = epObj.optIntOrNull("episode", "episodeNumber", "episode_number", "number") ?: defaultEpisodeNum
        val playlistPosition = epObj.optIntOrNull("playlistPosition", "playlist_position", "position")
            ?: if (!videoId.isNullOrBlank()) defaultPlaylistPos else null
        val epId = epObj.optFirstString("id") ?: "${seriesId}_s${seasonNum}_e${episodeNum}"
        val title = epObj.optFirstString("title", "name", "episodeTitle", "episode_title")
            ?.takeIf { it.isNotBlank() } ?: if (!videoId.isNullOrBlank()) MediaFormatDetector.inferTitle(streamUrl) else "Episode $episodeNum"

        val formatHint = epObj.optFirstString("format", "mimeType", "mime_type", "type")
        val format = when {
            !videoId.isNullOrBlank() && isYtMusic -> StreamFormat.YOUTUBE_MUSIC
            !videoId.isNullOrBlank() -> StreamFormat.YOUTUBE
            else -> resolveFormat(formatHint, streamUrl)
        }
        val subtitlePair = extractSubtitle(epObj)
        val externalAudios = extractExternalAudios(epObj)
        val explicitMirrors = extractItemMirrors(epObj, primaryUrl = streamUrl)
        val backupMirrors = if (format.isYouTubeFormat) {
            emptyList()
        } else {
            CdnMirrorResolver.buildCandidateUrls(
                primaryUrl = streamUrl,
                itemMirrors = explicitMirrors,
                playlistCdnMirrors = playlistMirrors
            ).drop(1)
        }
        val epHeaders = mergeHeaders(inheritedHeaders, extractHeaders(epObj))
        val publishedAtIso = epObj.optFirstString("publishedAt", "published_at", "publishedDate", "published_date")
        val isAvailable = epObj.optBooleanOrNull("isAvailable", "available", "playable") ?: true

        return SeriesEpisode(
            id = epId,
            seasonNumber = seasonNum,
            episodeNumber = episodeNum,
            title = title,
            url = streamUrl,
            mirrors = backupMirrors,
            headers = epHeaders,
            format = format,
            description = epObj.optFirstString("description", "plot", "overview", "synopsis", "summary"),
            durationLabel = epObj.optFirstString("duration", "runtime", "length"),
            imageUrl = extractImageUrl(epObj) ?: videoId?.let { YouTubeUrlParser.buildThumbnailUrl(it) },
            subtitleUrl = subtitlePair?.first,
            subtitleLabel = subtitlePair?.second,
            externalAudios = externalAudios,
            youtubeVideoId = videoId,
            publishedAtIso = publishedAtIso,
            publishedAtEpochMs = YouTubeUrlParser.parseIso8601ToEpochMs(publishedAtIso),
            channelOrArtist = epObj.optFirstString("channel", "channelTitle", "channel_title", "artist", "author"),
            playlistPosition = playlistPosition,
            isAvailable = isAvailable,
            unavailableReason = epObj.optFirstString("unavailableReason", "unavailable_reason"),
            isYouTubeMusic = isYtMusic,
            labels = extractLabels(epObj)
        )
    }

    private fun parseCollectionMovies(
        collectionObj: JSONObject,
        collectionId: String,
        playlistMirrors: List<String>,
        inheritedHeaders: Map<String, String>
    ): List<CollectionMovie> {
        val moviesArr = collectionObj.optJSONArray("movies")
            ?: collectionObj.optJSONArray("films")
            ?: collectionObj.optJSONArray("parts")
            ?: collectionObj.optJSONArray("items")
            ?: collectionObj.optJSONArray("videos")
            ?: return emptyList()

        val parsed = mutableListOf<CollectionMovie>()
        for (i in 0 until moviesArr.length()) {
            val movieObj = moviesArr.optJSONObject(i) ?: continue
            parseCollectionMovieObject(
                movieObj = movieObj,
                collectionId = collectionId,
                defaultOrder = i + 1,
                playlistMirrors = playlistMirrors,
                inheritedHeaders = inheritedHeaders
            )?.let { parsed.add(it) }
        }
        return parsed
            .distinctBy { it.url }
            .sortedWith(
                compareBy<CollectionMovie> { it.order }
                    .thenBy { it.releaseYear?.toIntOrNull() ?: Int.MAX_VALUE }
            )
            .mapIndexed { idx, m -> m.copy(order = idx + 1) }
    }

    private fun parseCollectionMovieObject(
        movieObj: JSONObject,
        collectionId: String,
        defaultOrder: Int,
        playlistMirrors: List<String>,
        inheritedHeaders: Map<String, String>
    ): CollectionMovie? {
        val streamUrl = extractStreamUrl(movieObj) ?: return null
        if (!MediaFormatDetector.isValidMediaLink(streamUrl)) return null

        val order = movieObj.optIntOrNull("part", "order", "collectionOrder", "collection_order", "number", "index")
            ?: defaultOrder
        val movieId = movieObj.optFirstString("id") ?: "${collectionId}_part_$order"
        val title = movieObj.optFirstString("title", "name", "movieName", "movie_name", "label")
            ?.takeIf { it.isNotBlank() } ?: MediaFormatDetector.inferTitle(streamUrl)

        val formatHint = movieObj.optFirstString("format", "mimeType", "mime_type", "type")
        val format = resolveFormat(formatHint, streamUrl)
        val subtitlePair = extractSubtitle(movieObj)
        val externalAudios = extractExternalAudios(movieObj)
        val explicitMirrors = extractItemMirrors(movieObj, primaryUrl = streamUrl)
        val backupMirrors = CdnMirrorResolver.buildCandidateUrls(
            primaryUrl = streamUrl,
            itemMirrors = explicitMirrors,
            playlistCdnMirrors = playlistMirrors
        ).drop(1)
        val movieHeaders = mergeHeaders(inheritedHeaders, extractHeaders(movieObj))
        val imdbRaw = movieObj.optFirstString(
            "imdbId", "imdb_id", "imdb", "imdbUrl", "imdb_url", "imdbLink", "imdb_link", "tconst", "tt"
        )
        val imdbId = ImdbMetadataClient.extractImdbId(imdbRaw)
            ?: ImdbMetadataClient.extractImdbId(movieObj.optFirstString("id"))
        val rating = extractRating(movieObj)
        val year = movieObj.optFirstString("year", "releaseYear", "release_year", "datePublished")
            ?.let { Regex("""\b(19|20)\d{2}\b""").find(it)?.value ?: it }

        return CollectionMovie(
            id = movieId,
            order = order,
            title = title,
            url = streamUrl,
            mirrors = backupMirrors,
            headers = movieHeaders,
            format = format,
            imageUrl = extractImageUrl(movieObj),
            imdbId = imdbId,
            imdbRating = rating,
            releaseYear = year,
            durationLabel = movieObj.optFirstString("duration", "runtime", "length"),
            description = movieObj.optFirstString("description", "plot", "overview", "synopsis", "summary"),
            subtitleUrl = subtitlePair?.first,
            subtitleLabel = subtitlePair?.second,
            externalAudios = externalAudios,
            labels = extractLabels(movieObj)
        )
    }

    private fun extractLabels(obj: JSONObject): CatalogLabels {
        fun strings(vararg keys: String): List<String> = buildList {
            for (key in keys) {
                when (val value = obj.opt(key)) {
                    is String -> addAll(value.split(','))
                    is JSONArray -> for (i in 0 until value.length()) {
                        (value.opt(i) as? String)?.let { add(it) }
                    }
                }
            }
        }.map { it.trim() }.filter { it.isNotBlank() }.distinctBy { it.lowercase(Locale.ROOT) }

        return CatalogLabels(
            genres = strings("genres", "genre"),
            languages = strings("languages", "language", "audioLanguages"),
            tags = strings("tags", "tag"),
            qualities = strings("qualities", "quality", "resolution")
        )
    }

    private fun extractFlatCollectionName(obj: JSONObject): String? {
        return obj.optFirstString(
            "collection", "collectionName", "collection_name", "franchise", "saga", "movieSeries", "movie_series"
        )?.takeIf { it.isNotBlank() }
    }

    private fun buildCollectionSlugId(title: String): String {
        val slug = title.trim()
            .lowercase(Locale.ROOT)
            .replace(Regex("""[^a-z0-9]+"""), "-")
            .trim('-')
            .ifBlank { "collection" }
        return "col_$slug"
    }

    private fun computeCollectionYearSpan(movies: List<CollectionMovie>): String? {
        val years = movies.mapNotNull { it.releaseYear?.toIntOrNull() }.sorted()
        if (years.isEmpty()) return null
        return if (years.first() == years.last()) {
            years.first().toString()
        } else {
            "${years.first()}–${years.last()}"
        }
    }

    private fun extractItemMirrors(obj: JSONObject, primaryUrl: String): List<String> {
        val mirrors = LinkedHashSet<String>()
        mirrors.addAll(extractStringList(obj, "mirrors", "cdnUrls", "cdn_urls", "backupUrls", "fallbackUrls"))

        // Secondary entries inside "sources" or "streams" arrays also act as automatic CDN mirrors
        val sourcesArray = obj.optJSONArray("sources") ?: obj.optJSONArray("streams")
        if (sourcesArray != null) {
            for (i in 0 until sourcesArray.length()) {
                val candidate = when (val entry = sourcesArray.opt(i)) {
                    is String -> entry.trim()
                    is JSONObject -> entry.optFirstString("url", "src", "file", "streamUrl", "source")?.trim()
                    else -> null
                }
                if (!candidate.isNullOrBlank() &&
                    candidate != primaryUrl &&
                    MediaFormatDetector.isValidMediaLink(candidate)
                ) {
                    mirrors.add(candidate)
                }
            }
        }
        return mirrors.toList()
    }

    private fun extractStringList(obj: JSONObject, vararg keys: String): List<String> {
        val list = mutableListOf<String>()
        for (key in keys) {
            val arr = obj.optJSONArray(key) ?: continue
            for (i in 0 until arr.length()) {
                when (val item = arr.opt(i)) {
                    is String -> if (item.isNotBlank()) list.add(item.trim())
                    is JSONObject -> item.optFirstString("url", "host", "baseUrl", "src")?.let { list.add(it) }
                }
            }
        }
        return list.distinct()
    }

    private fun extractHeaders(obj: JSONObject): Map<String, String> {
        val headersObj = obj.optJSONObject("headers")
            ?: obj.optJSONObject("httpHeaders")
            ?: obj.optJSONObject("http_headers")
            ?: return emptyMap()
        val result = LinkedHashMap<String, String>()
        val keys = headersObj.keys()
        while (keys.hasNext()) {
            val k = keys.next().trim()
            val v = headersObj.optString(k, "").trim()
            if (k.isNotBlank() && v.isNotBlank()) {
                result[k] = v
            }
        }
        return result
    }

    private fun mergeHeaders(parent: Map<String, String>, child: Map<String, String>): Map<String, String> {
        if (parent.isEmpty()) return child
        if (child.isEmpty()) return parent
        return LinkedHashMap<String, String>(parent.size + child.size).apply {
            putAll(parent)
            putAll(child)
        }
    }

    private fun extractStreamUrl(obj: JSONObject): String? {
        val direct = obj.optFirstString(
            "url", "streamUrl", "stream_url", "videoUrl", "video_url",
            "src", "source", "link", "hls", "stream", "file", "playUrl", "play_url"
        )
        if (!direct.isNullOrBlank()) return direct.trim()

        val sourcesArray = obj.optJSONArray("sources") ?: obj.optJSONArray("streams")
        if (sourcesArray != null) {
            for (i in 0 until sourcesArray.length()) {
                when (val entry = sourcesArray.opt(i)) {
                    is String -> if (entry.isNotBlank()) return entry.trim()
                    is JSONObject -> {
                        val candidate = entry.optFirstString("url", "src", "file", "streamUrl", "source")
                        if (!candidate.isNullOrBlank()) return candidate.trim()
                    }
                }
            }
        }
        return null
    }

    private fun extractImageUrl(obj: JSONObject): String? {
        val direct = obj.optFirstString(
            "image", "poster", "posterUrl", "poster_url", "imageUrl", "image_url",
            "thumbnail", "thumb", "cover", "artwork", "banner", "logo",
            "tvgLogo", "tvg_logo", "tvg-logo", "backdrop", "img"
        )
        val nestedImdbImage = obj.optJSONObject("i")?.optFirstString("imageUrl")
            ?: obj.optJSONObject("poster")?.optFirstString("url", "imageUrl")
            ?: obj.optJSONObject("image")?.optFirstString("url")

        val chosen = direct ?: nestedImdbImage ?: return null
        val trimmed = chosen.trim()
        return when {
            trimmed.startsWith("//") -> "https:$trimmed"
            trimmed.startsWith("http://", ignoreCase = true) ||
                trimmed.startsWith("https://", ignoreCase = true) -> trimmed
            else -> null
        }
    }

    private fun extractSubtitle(obj: JSONObject): Pair<String, String?>? {
        val directUrl = obj.optFirstString(
            "subtitle", "subtitleUrl", "subtitle_url", "captions", "captionUrl", "srt", "vtt"
        )
        if (!directUrl.isNullOrBlank() && MediaFormatDetector.isValidMediaLink(directUrl)) {
            return directUrl.trim() to obj.optFirstString("subtitleLabel", "subtitleLang", "lang")
        }

        val subsArray = obj.optJSONArray("subtitles") ?: obj.optJSONArray("captions") ?: obj.optJSONArray("tracks")
        if (subsArray != null) {
            for (i in 0 until subsArray.length()) {
                when (val entry = subsArray.opt(i)) {
                    is String -> if (MediaFormatDetector.isValidMediaLink(entry)) return entry.trim() to null
                    is JSONObject -> {
                        val subUrl = entry.optFirstString("url", "src", "file", "subtitleUrl")
                        if (!subUrl.isNullOrBlank() && MediaFormatDetector.isValidMediaLink(subUrl)) {
                            val label = entry.optFirstString("label", "name", "lang", "language")
                            return subUrl.trim() to label
                        }
                    }
                }
            }
        }

        val subObj = obj.optJSONObject("subtitle") ?: obj.optJSONObject("subtitles")
        if (subObj != null) {
            val subUrl = subObj.optFirstString("url", "src", "file", "en", "english")
            if (!subUrl.isNullOrBlank() && MediaFormatDetector.isValidMediaLink(subUrl)) {
                return subUrl.trim() to subObj.optFirstString("label", "lang")
            }
        }
        return null
    }

    private fun extractExternalAudios(obj: JSONObject): List<PlaylistAudioSpec> {
        val seenUrls = LinkedHashSet<String>()
        val result = mutableListOf<PlaylistAudioSpec>()

        fun addIfValid(
            rawUrl: String?,
            label: String? = null,
            language: String? = null,
            isDefault: Boolean? = null,
            delayMs: Long? = null
        ) {
            val trimmed = rawUrl?.trim() ?: return
            if (!ExternalAudioUrlInspector.isValidAudioUrl(trimmed)) return
            val key = trimmed.lowercase(Locale.ROOT)
            if (!seenUrls.add(key)) return
            val clampedDelay = delayMs?.let { AudioDelayMath.clampDelayMs(it) }
            result.add(
                PlaylistAudioSpec(
                    url = trimmed,
                    label = label?.trim()?.takeIf { it.isNotBlank() },
                    language = language?.trim()?.takeIf { it.isNotBlank() },
                    isDefault = isDefault,
                    delayMs = clampedDelay
                )
            )
        }

        val itemDelayFallback = obj.optLongOrNull(
            "audioDelayMs", "audio_delay_ms", "audioDelay", "audio_delay"
        )

        // 1. Direct string shorthand ("audioUrl", "audio", "dubUrl", etc.)
        val directUrl = obj.optFirstString(
            "audioUrl", "audio_url", "audio", "audioStream", "audio_stream",
            "dubUrl", "dub_url", "externalAudioUrl", "external_audio_url"
        )
        if (!directUrl.isNullOrBlank()) {
            addIfValid(
                rawUrl = directUrl,
                label = obj.optFirstString("audioLabel", "audio_label", "dubLabel", "dub_label"),
                language = obj.optFirstString("audioLang", "audio_lang", "audioLanguage", "audio_language"),
                isDefault = obj.optBooleanOrNull("audioDefault", "audio_default"),
                delayMs = itemDelayFallback
            )
        }

        // 2. Single object shorthand ("audio": { "url": "...", ... }, "externalAudio": { ... })
        val singleAudioObj = obj.optJSONObject("audio")
            ?: obj.optJSONObject("externalAudio")
            ?: obj.optJSONObject("external_audio")
        if (singleAudioObj != null) {
            val url = singleAudioObj.optFirstString(
                "url", "src", "file", "audioUrl", "audio_url", "streamUrl", "stream_url", "hls", "link"
            )
            addIfValid(
                rawUrl = url,
                label = singleAudioObj.optFirstString("label", "name", "title"),
                language = singleAudioObj.optFirstString("language", "lang"),
                isDefault = singleAudioObj.optBooleanOrNull("default", "selected", "autoSelect", "auto_select"),
                delayMs = singleAudioObj.optLongOrNull(
                    "delayMs", "delay_ms", "audioDelayMs", "audio_delay_ms", "offsetMs", "offset_ms"
                ) ?: itemDelayFallback
            )
        }

        // 3. Array of audio tracks ("audios", "audioTracks", "externalAudios", "audioUrls", etc.)
        val arrayKeys = listOf(
            "audios", "audioTracks", "audio_tracks",
            "externalAudios", "external_audios",
            "externalAudio", "external_audio",
            "audioUrls", "audio_urls"
        )
        for (key in arrayKeys) {
            val arr = obj.optJSONArray(key) ?: continue
            for (i in 0 until arr.length()) {
                when (val entry = arr.opt(i)) {
                    is String -> addIfValid(rawUrl = entry, delayMs = itemDelayFallback)
                    is JSONObject -> {
                        val url = entry.optFirstString(
                            "url", "src", "file", "audioUrl", "audio_url", "streamUrl", "stream_url", "hls", "link"
                        )
                        addIfValid(
                            rawUrl = url,
                            label = entry.optFirstString("label", "name", "title"),
                            language = entry.optFirstString("language", "lang"),
                            isDefault = entry.optBooleanOrNull("default", "selected", "autoSelect", "auto_select"),
                            delayMs = entry.optLongOrNull(
                                "delayMs", "delay_ms", "audioDelayMs", "audio_delay_ms", "offsetMs", "offset_ms"
                            ) ?: itemDelayFallback
                        )
                    }
                }
            }
        }

        return result
    }

    private fun extractGroup(obj: JSONObject): String? {
        obj.optFirstString("group", "groupTitle", "group_title", "group-title", "category", "genre")
            ?.takeIf { it.isNotBlank() }
            ?.let { return it }

        val genres = obj.optJSONArray("genres") ?: obj.optJSONArray("genre")
        if (genres != null && genres.length() > 0) {
            val list = (0 until minOf(2, genres.length()))
                .mapNotNull { genres.optString(it).takeIf { g -> g.isNotBlank() } }
            if (list.isNotEmpty()) return list.joinToString(" · ")
        }
        return null
    }

    private fun extractRating(obj: JSONObject): String? {
        val rawNum = obj.optFirstString("imdbRating", "imdb_rating", "rating", "score")
        if (!rawNum.isNullOrBlank()) {
            val cleaned = rawNum.trim()
            if (cleaned.equals("N/A", ignoreCase = true) || cleaned == "0" || cleaned == "0.0") {
                return null
            }
            return cleaned
        }
        val nested = obj.optJSONObject("imdb")?.optFirstString("rating", "ratingValue")
            ?: obj.optJSONObject("aggregateRating")?.optFirstString("ratingValue")
        return nested?.takeIf { it.isNotBlank() }
    }

    private fun resolveFormat(hint: String?, url: String): StreamFormat {
        val normalized = hint?.trim()?.lowercase(Locale.ROOT).orEmpty()
        return when {
            normalized.contains("youtube_music") || normalized == "ytm" -> StreamFormat.YOUTUBE_MUSIC
            normalized.contains("youtube") || normalized == "yt" -> StreamFormat.YOUTUBE
            normalized.contains("m3u8") -> StreamFormat.M3U8
            normalized.contains("hls") || normalized.contains("mpegurl") -> StreamFormat.HLS
            normalized.contains("mkv") || normalized.contains("matroska") -> StreamFormat.MKV
            normalized.contains("mp4") -> StreamFormat.MP4
            normalized.contains("dash") || normalized.contains("mpd") -> StreamFormat.DASH
            normalized.contains("webm") -> StreamFormat.WEBM
            normalized == "m3u" -> StreamFormat.M3U
            else -> MediaFormatDetector.detectFormat(url)
        }
    }

    private fun JSONObject.optFirstString(vararg keys: String): String? {
        for (key in keys) {
            if (!has(key) || isNull(key)) continue
            val value = opt(key)
            if (value is String && value.isNotBlank()) return value.trim()
            if (value is Number) return value.toString()
        }
        return null
    }

    private fun JSONObject.optIntOrNull(vararg keys: String): Int? {
        for (key in keys) {
            if (!has(key) || isNull(key)) continue
            val value = opt(key)
            when (value) {
                is Number -> return value.toInt()
                is String -> value.trim().toIntOrNull()?.let { return it }
            }
        }
        return null
    }

    private fun JSONObject.optLongOrNull(vararg keys: String): Long? {
        for (key in keys) {
            if (!has(key) || isNull(key)) continue
            val value = opt(key)
            when (value) {
                is Number -> return value.toLong()
                is String -> value.trim().toLongOrNull()?.let { return it }
            }
        }
        return null
    }

    private fun JSONObject.optBooleanOrNull(vararg keys: String): Boolean? {
        for (key in keys) {
            if (!has(key) || isNull(key)) continue
            val value = opt(key)
            when (value) {
                is Boolean -> return value
                is String -> when (value.trim().lowercase(Locale.ROOT)) {
                    "true", "1", "yes" -> return true
                    "false", "0", "no" -> return false
                }
                is Number -> return value.toInt() != 0
            }
        }
        return null
    }
}
