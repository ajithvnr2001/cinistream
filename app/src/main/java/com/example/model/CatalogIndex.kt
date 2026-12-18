package com.example.model

import com.example.data.ContinueWatchingHelper.COMPLETED_FRACTION
import com.example.data.ContinueWatchingHelper.MIN_RESUME_FRACTION
import com.example.data.ContinueWatchingHelper.childProgress
import java.util.Locale

enum class CatalogKind(val label: String) {
    ALL("All types"), MOVIES("Movies"), SERIES("Series"), COLLECTIONS("Collections"), YOUTUBE("YouTube"), MUSIC("YT Music");

    companion object {
        fun of(item: JsonPlaylistItem): CatalogKind = when {
            item.isYouTubeMusic -> MUSIC
            item.isYouTube -> YOUTUBE
            item.isCollection -> COLLECTIONS
            item.isSeries -> SERIES
            else -> MOVIES
        }
    }
}

enum class CatalogFacet(val label: String) {
    GROUP("Group"), YEAR("Year"), GENRE("Genre"), LANGUAGE("Language"), TAG("Tag"),
    QUALITY("Resolution label"), LENGTH("Runtime"), EXTRAS("Features"), FORMAT("Format")
}

enum class CatalogOrder(val label: String) {
    ORIGINAL("Playlist order"), AZ("Title A–Z"), ZA("Title Z–A"), NEWEST("Newest year"), OLDEST("Oldest year")
}

data class CatalogFilter(
    val query: String = "",
    val kind: CatalogKind = CatalogKind.ALL,
    val facets: Map<CatalogFacet, String> = emptyMap(),
    val order: CatalogOrder = CatalogOrder.ORIGINAL
)

data class CatalogHit(val item: JsonPlaylistItem, val childId: String? = null, val childTitle: String? = null)

private val yearPattern = Regex("""\b(?:19|20)\d\d\b""")
private val durationPattern = Regex("""^(?:(\d{1,3})h)?\s*(?:(\d{1,3})m)?(?:\s*\d+s)?$""", RegexOption.IGNORE_CASE)
private val timePattern = Regex("""^(?:(\d{1,3}):)?(\d{1,3}):[0-5]\d$""")
private val spaces = Regex("""\s+""")

internal fun runtimeBucket(raw: String?): String? {
    val value = raw?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    val parts = (durationPattern.matchEntire(value) ?: timePattern.matchEntire(value))?.groupValues ?: return null
    val minutes = (parts[1].toIntOrNull() ?: 0) * 60 + (parts[2].toIntOrNull() ?: 0)
    return when {
        minutes < 30 -> "Under 30 min"
        minutes < 60 -> "30–59 min"
        minutes < 120 -> "1–2 hours"
        else -> "2 hours or more"
    }
}

private val episodeSearch = Regex("""\bep(?:isode)?\s*[.\-:#]?\s*(\d{1,6})\b""")
private val seasonSearch = Regex("""\bs(\d{1,3})\s*e\s*(\d{1,6})\b""")
private fun terms(query: String): List<String> {
    // Exact numbered searches: 'Ep 4' must not return Ep 40, Ep 14 or a video from 2024.
    val normalized = episodeSearch.replace(query.lowercase(Locale.ROOT)) { " ep:${it.groupValues[1].toInt()} " }
    return seasonSearch.replace(normalized) { " s:${it.groupValues[1].toInt()} ep:${it.groupValues[2].toInt()} " }
        .trim().split(spaces).filter(String::isNotBlank)
}
private fun words(vararg text: String?) = text.filterNotNull().joinToString(" ").lowercase(Locale.ROOT)

private fun SeriesEpisode.keywords() = words(
    title, channelOrArtist, publishedAtIso, codeLabel, "S${seasonNumber} E$episodeNumber".takeUnless { isYouTube },
    titledEpisode?.let { "episode $it ep $it" }, durationLabel, youtubeVideoId,
    labels.run { (genres + languages + tags + qualities).joinToString(" ") }
)

private fun SeriesEpisode.matches(token: String, text: String): Boolean {
    if (token.startsWith("ep:")) token.drop(3).toIntOrNull()?.let {
        return (if (isYouTube) titledEpisode else episodeNumber) == it
    }
    if (token.startsWith("s:")) token.drop(2).toIntOrNull()?.let { return seasonNumber == it }
    if (token.startsWith('#')) token.drop(1).toIntOrNull()?.let { return (playlistPosition?.plus(1) ?: episodeNumber) == it }
    return token in text
}

enum class EpisodeFilter(val label: String) {
    ALL("All"), PLAYABLE("Playable"), NEW("Unwatched"), STARTED("In progress"), WATCHED("Watched"), UNAVAILABLE("Unavailable")
}

/** Search is a view over the ordered queue. Clearing it never loses unavailable rows or changes Next. */
class EpisodeIndex(episodes: List<SeriesEpisode>, private val seriesId: String? = null) {
    private val rows = episodes.map { it to it.keywords() }

    fun progressFor(episode: SeriesEpisode, progress: Map<String, Float>) =
        childProgress(progress, seriesId, episode.id, episode.url)

    fun find(query: String, filter: EpisodeFilter, progress: Map<String, Float>): List<SeriesEpisode> {
        val tokens = terms(query)
        return rows.mapNotNull { (episode, text) ->
            val fraction = progressFor(episode, progress)
            val included = when (filter) {
                EpisodeFilter.ALL -> true
                EpisodeFilter.PLAYABLE -> episode.isAvailable
                EpisodeFilter.NEW -> episode.isAvailable && fraction < MIN_RESUME_FRACTION
                EpisodeFilter.STARTED -> episode.isAvailable && fraction >= MIN_RESUME_FRACTION && fraction < COMPLETED_FRACTION
                EpisodeFilter.WATCHED -> fraction >= COMPLETED_FRACTION
                EpisodeFilter.UNAVAILABLE -> !episode.isAvailable
            }
            episode.takeIf { included && tokens.all { token -> episode.matches(token, text) } }
        }
    }
}

/** Index the parsed catalog once, not network URLs. All child-only predicates must hold on
 * the same film/episode, so e.g. a 2025 film and a different Tamil film cannot fake a hit. */
class CatalogIndex(items: List<JsonPlaylistItem>) {
    private class Entry(
        val text: String, val fields: Map<CatalogFacet, List<String>>,
        val id: String? = null, val title: String? = null, val episode: SeriesEpisode? = null
    ) {
        fun matches(token: String): Boolean = episode?.matches(token, text) ?: (token in text)

        fun has(facet: CatalogFacet, value: String) = fields[facet].orEmpty().any { it.equals(value, true) }
    }

    private fun entry(
        labels: CatalogLabels, text: String, year: String?, duration: String?, format: StreamFormat?,
        audios: List<PlaylistAudioSpec>, subtitle: String?, backups: Boolean, group: String? = null,
        id: String? = null, title: String? = null, ep: SeriesEpisode? = null
    ): Entry {
        val fields = buildMap {
            if (group != null) put(CatalogFacet.GROUP, listOf(group))
            yearPattern.find(year.orEmpty())?.let { put(CatalogFacet.YEAR, listOf(it.value)) }
            put(CatalogFacet.GENRE, labels.genres)
            put(CatalogFacet.LANGUAGE, labels.languages + audios.mapNotNull { it.language })
            put(CatalogFacet.TAG, labels.tags)
            put(CatalogFacet.QUALITY, labels.qualities)
            runtimeBucket(duration)?.let { put(CatalogFacet.LENGTH, listOf(it)) }
            format?.let { put(CatalogFacet.FORMAT, listOf(it.badge)) }
            put(CatalogFacet.EXTRAS, buildList {
                if (audios.isNotEmpty()) add("Extra audio")
                if (!subtitle.isNullOrBlank()) add("Subtitle file")
                if (backups) add("Backup streams")
            })
        }
        return Entry(words(text, fields.values.flatten().joinToString(" "), duration,
            audios.mapNotNull { it.label }.joinToString(" ")), fields, id, title, ep)
    }

    private inner class Row(val item: JsonPlaylistItem) {
        val kind = CatalogKind.of(item)
        val children = buildList {
            item.collectionMovies.forEach { m ->
                add(entry(m.labels, words(m.title, m.imdbId, "Part ${m.order}"), m.releaseYear, m.durationLabel,
                    m.format, m.externalAudios, m.subtitleUrl, m.mirrors.isNotEmpty(), id = m.id, title = m.title))
            }
            item.seasons.forEach { season ->
                season.episodes.forEach { ep ->
                    add(entry(ep.labels, words(season.title, ep.keywords()), ep.publishedAtIso, ep.durationLabel,
                        ep.format, ep.externalAudios, ep.subtitleUrl, ep.mirrors.isNotEmpty(),
                        id = ep.id, title = ep.title, ep = ep))
                }
            }
        }
        // A container's legacy format, mirrors and sidecars describe its FIRST child only.
        // A collection's generated year span is not a year shared by every film.
        private val parentYear = (item.releaseYear ?: item.publishedAtIso).takeUnless {
            item.isCollection && children.any { it.fields.containsKey(CatalogFacet.YEAR) }
        }
        val parent = entry(item.labels, words(item.title, item.imdbId, item.channelOrArtist, kind.label),
            parentYear, item.durationLabel, item.format.takeIf { children.isEmpty() },
            if (children.isEmpty()) item.externalAudios else emptyList(), item.subtitleUrl.takeIf { children.isEmpty() },
            children.isEmpty() && item.mirrors.isNotEmpty(), group = item.groupTitle)
        val years = (children.ifEmpty { listOf(parent) }).flatMap { it.fields[CatalogFacet.YEAR].orEmpty() }
            .ifEmpty { parent.fields[CatalogFacet.YEAR].orEmpty() }
        val newest = years.maxOrNull()
        val oldest = years.minOrNull()
        val title = item.title.lowercase(Locale.ROOT)

        fun hit(tokens: List<String>, facets: Map<CatalogFacet, String>): CatalogHit? {
            if (tokens.all(parent::matches) && facets.all { (k, v) -> parent.has(k, v) }) return CatalogHit(item)
            val match = children.firstOrNull { child ->
                tokens.all { parent.matches(it) || child.matches(it) } &&
                    facets.all { (k, v) -> parent.has(k, v) || child.has(k, v) }
            } ?: return null
            return CatalogHit(item, match.id, match.title)
        }
    }

    private val rows = items.map { Row(it) }
    val kinds = rows.groupingBy { it.kind }.eachCount()
    val options = CatalogFacet.entries.associateWith { field ->
        val values = rows.flatMap { row ->
            row.parent.fields[field].orEmpty() + row.children.flatMap { it.fields[field].orEmpty() }
        }.filter { it.isNotBlank() }.distinctBy { it.lowercase(Locale.ROOT) }.sortedWith(String.CASE_INSENSITIVE_ORDER)
        if (field == CatalogFacet.YEAR) values.reversed() else values
    }.filterValues { it.isNotEmpty() }

    fun find(filter: CatalogFilter): List<CatalogHit> {
        val tokens = terms(filter.query)
        val filtered = rows.asSequence().filter { filter.kind == CatalogKind.ALL || it.kind == filter.kind }
        val sorted = when (filter.order) {
            CatalogOrder.ORIGINAL -> filtered
            CatalogOrder.AZ -> filtered.sortedBy { it.title }
            CatalogOrder.ZA -> filtered.sortedByDescending { it.title }
            CatalogOrder.NEWEST -> filtered.sortedWith(compareBy<Row> { it.newest == null }.thenByDescending { it.newest })
            CatalogOrder.OLDEST -> filtered.sortedWith(compareBy<Row> { it.oldest == null }.thenBy { it.oldest })
        }
        return sorted.mapNotNull { it.hit(tokens, filter.facets) }.toList()
    }
}
