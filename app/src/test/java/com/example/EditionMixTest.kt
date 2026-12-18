package com.example

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.Timeline
import androidx.media3.common.TrackGroup
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.RendererCapabilities
import androidx.media3.exoplayer.source.MediaSource.MediaPeriodId
import androidx.media3.exoplayer.source.TrackGroupArray
import androidx.media3.exoplayer.trackselection.AdaptiveTrackSelection
import androidx.media3.exoplayer.upstream.DefaultBandwidthMeter
import com.example.model.CollectionMovie
import com.example.model.Edition
import com.example.model.EditionSource
import com.example.model.JsonPlaylistItem
import com.example.model.M3uEntry
import com.example.model.MediaContentType
import com.example.model.StreamFormat
import com.example.model.TrackOption
import com.example.player.EditionCompatibility
import com.example.player.EditionPicks
import com.example.player.EditionSession
import com.example.player.EditionTrack
import com.example.player.EditionTrackSelector
import com.example.player.editionVideoOptions
import com.example.ui.player.AudioQualityBadgeFormatter
import com.example.ui.player.editionCatalog
import com.example.viewmodel.LoadedJsonPlaylist
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@OptIn(UnstableApi::class)
class EditionMixTest {
    private val primary = "https://a.example/first.mp4"

    @Test fun onlySeekableVodWithAKnownDurationCanContributeTracks() {
        for (duration in listOf(1L, 10_000L, 125_000L, 7_197_999L, 7_200_000L, 12_000_000L)) {
            assertNull(EditionCompatibility.timingError(duration, true, false))
        }
        assertEquals(EditionCompatibility.VOD_ONLY, EditionCompatibility.timingError(C.TIME_UNSET, true, false))
        assertEquals(EditionCompatibility.VOD_ONLY, EditionCompatibility.timingError(0L, true, false))
        assertNotNull(EditionCompatibility.timingError(125_000L, false, false))
        assertNotNull(EditionCompatibility.timingError(125_000L, true, true))
    }

    @Test fun acceptsDocumentsAndDirectMoviesButNotDuplicateOrProviderLinks() {
        fun validate(uri: String, type: StreamFormat = StreamFormat.AUTO) =
            EditionCompatibility.validate(EditionSource("B", uri, type), primary)
        assertNull(validate("content://media/external/video/18"))
        assertNull(validate("https://b.example/movie.m3u8", StreamFormat.M3U8))
        assertNotNull(validate(primary))
        assertNotNull(validate("https://youtu.be/aqz-KE-bpKQ"))
        assertNotNull(validate("https://b.example/movies.m3u", StreamFormat.M3U))
        assertNotNull(validate("bad URL"))
    }

    @Test fun catalogKeepsSameNamedMoviesAndPerMovieHeadersWithoutReofferingA() {
        val header = mapOf("X-Edition-Test" to "B")
        val b = "https://b.example/movie.mp4"
        val c = "https://c.example/movie.mkv"
        val a = JsonPlaylistItem("a", "Ocean", primary)
        val films = listOf(
            a, a.copy(id = "b", url = b, headers = header),
            JsonPlaylistItem("f", "Films", "", contentType = MediaContentType.COLLECTION,
                collectionMovies = listOf(CollectionMovie("c", 1, "Ocean", c))),
            a.copy(id = "youtube", url = "https://youtu.be/aqz-KE-bpKQ", format = StreamFormat.YOUTUBE)
        )
        val library = LoadedJsonPlaylist("1", "Favorites", "", false, films)
        val choices = editionCatalog(primary, listOf(library), emptyList(), listOf(M3uEntry("2", "Same", b)))
        assertEquals(listOf(b, c), choices.map { it.source.uri })
        assertEquals(header, choices.first().source.headers)
        assertTrue(choices.last().source.headers.isEmpty())
        assertEquals(StreamFormat.MKV, choices.last().source.format)
    }

    private fun video(id: String) = TrackGroup("$id:video", *listOf(720, 1080, 2160).map { height ->
        Format.Builder().setId("$id:$height").setSampleMimeType(MimeTypes.VIDEO_H264)
            .setWidth(height * 16 / 9).setHeight(height).setAverageBitrate(height * 1800).build()
    }.toTypedArray())

    private fun audio(id: String, language: String) = TrackGroup("$id:$language", Format.Builder()
        .setId("$id:$language").setSampleMimeType(MimeTypes.AUDIO_AAC).setLanguage(language).setChannelCount(2).build())

    private fun renderer(type: Int) = object : RendererCapabilities {
        override fun getTrackType() = type
        override fun getName() = "Test $type"
        override fun supportsMixedMimeTypeAdaptation() = RendererCapabilities.ADAPTIVE_NOT_SUPPORTED
        override fun supportsFormat(format: Format) = if (MimeTypes.getTrackType(format.sampleMimeType) == type) {
            RendererCapabilities.create(C.FORMAT_HANDLED, RendererCapabilities.ADAPTIVE_SEAMLESS,
                RendererCapabilities.TUNNELING_NOT_SUPPORTED)
        } else RendererCapabilities.create(C.FORMAT_UNSUPPORTED_TYPE)
    }

    private fun select(picks: EditionPicks, vararg groups: TrackGroup): List<List<String?>> {
        val app = RuntimeEnvironment.getApplication()
        val selector = EditionTrackSelector(app, AdaptiveTrackSelection.Factory())
        // As in CinePlayerManager, set the limits before init snapshots player parameters.
        // Use a 4K viewport so only the TV cap rules out the 2160p variant.
        selector.setParameters(selector.buildUponParameters()
            .setViewportSize(3840, 2160, false).setMaxVideoSize(1920, 1080))
        selector.init({}, DefaultBandwidthMeter.Builder(app).build())
        return try {
            selector.updatePicks(picks)
            val result = selector.selectTracks(
                arrayOf(renderer(C.TRACK_TYPE_VIDEO), renderer(C.TRACK_TYPE_AUDIO)),
                TrackGroupArray(*groups), MediaPeriodId("movie"), Timeline.EMPTY
            )
            // Constraining Auto must not hide or mark the other edition unsupported.
            assertEquals(groups.size, result.tracks.groups.count { it.isSupported })
            result.selections.map { selection ->
                if (selection == null) emptyList() else List(selection.length()) { selection.getFormat(it).id }
            }
        } finally {
            selector.release()
        }
    }

    @Test fun media3IndependentlySelectsAllVideoAndLanguageCombinationsAfterGroupReordering() {
        val videos = listOf(video("0"), video("1"))
        val sounds = listOf(audio("0", "en"), audio("1", "en"), audio("1", "ta"), audio("1", "hi"))
        val groups = (sounds + videos).reversed().toTypedArray()
        for (v in videos) for (a in sounds) {
            val fixed = EditionTrack.from(v, 1, mixed = true)
            val picks = EditionPicks(fixed.edition, fixed, EditionTrack.from(a, 0, mixed = true))
            val (video, sound) = select(picks, *groups)
            assertEquals(listOf(v.getFormat(1).id), video)
            assertEquals(listOf(a.getFormat(0).id), sound)
        }
    }

    @Test fun autoStaysInsideTheSelectedLadderAndRespectsTheTvCapEvenWithAudioFromA() {
        val (video, sound) = select(EditionPicks(videoEdition = Edition.B),
            video("0"), video("1"), audio("1", "en"), audio("0", "en"))
        assertEquals(setOf("1:720", "1:1080"), video.toSet())
        assertEquals(listOf("0:en"), sound)
    }

    @Test fun silentMovieCanStillSupplyVideoAndGetAudioFromTheOtherEdition() {
        val (video, sound) = select(EditionPicks(), video("0"), video("1"), audio("1", "ta"))
        assertTrue(video.all { it?.startsWith("0:") == true })
        assertEquals(listOf("1:ta"), sound)
        val (_, tailAudio) = select(EditionPicks(pastB = true), video("0"), video("1"), audio("1", "ta"))
        assertTrue(tailAudio.isEmpty())
    }

    private val secondary = EditionSource("B", "https://b.example/second.mp4", StreamFormat.MP4)

    @Test fun shorterBReturnsToLastASelectionsAtItsEndAndRestoresTheMixOnRewind() {
        val vA = video("0")
        val vB = video("1")
        val aA = audio("0", "en")
        val aB = audio("1", "ta")
        val original = EditionPicks(video = EditionTrack.from(vA, 0, true), audio = EditionTrack.from(aA, 0, true))
        val attached = EditionSession(secondary, 125_000L, original, durationB = 10_000L)
        for (v in listOf(vA, vB)) for (a in listOf(aA, aB)) {
            val video = EditionTrack.from(v, 1, true)
            val chosen = EditionPicks(video.edition, video, EditionTrack.from(a, 0, true))
            val session = attached.select(chosen)
            fun play(position: Long) = select(session.picksAt(position), vA, vB, aA, aB)
            val before = play(9_999L)
            assertEquals(listOf(listOf(v.getFormat(1).id), listOf(a.getFormat(0).id)), before)
            val tail = listOf(listOf(if (v == vB) "0:720" else "0:1080"), listOf("0:en"))
            assertEquals(tail, play(10_000L))
            assertEquals(tail, play(120_000L))
            assertEquals(before, play(2_000L))
            assertEquals(tail, play(35_000L))
            assertFalse(session.primary.mixed)
        }
    }

    @Test fun autoAndSidecarsSurviveAnAttachmentInTheTailAndIndependentChanges() {
        val external = EditionTrack.from(audio("0:1", "de"), 0, true)
        val initial = EditionPicks(audio = external)
        val attached = EditionSession(secondary, 7_200_000L, initial, durationB = 7_197_999L)
        assertTrue(attached.picksAt(7_199_000L).pastB)
        val mixed = attached.select(EditionPicks(Edition.B, audio = EditionTrack.from(audio("1", "ta"), 0, true)))
        val tail = mixed.picksAt(7_198_000L)
        assertEquals(Edition.A, tail.videoEdition)
        assertNull(tail.video)
        assertEquals(external, tail.audio)
        val edited = mixed.select(mixed.requested.copy(audio = external))
        assertEquals(Edition.B, edited.picksAt(0).videoEdition)
        assertNull(edited.picksAt(0).video)
        assertEquals(external, edited.picksAt(0).audio)
        assertEquals(initial.copy(mixed = false), edited.primary)
    }

    @Test fun longerOrEqualBStaysSelectableThroughTheEndOfA() {
        val requested = EditionPicks(videoEdition = Edition.B)
        for (duration in listOf(125_000L, 125_001L, 3_600_000L)) {
            val session = EditionSession(secondary, 125_000L, EditionPicks(), durationB = duration).select(requested)
            assertEquals(requested, session.picksAt(124_999L))
            assertNull(session.tailStartMs)
        }
    }

    @Test fun nestedSidecarAndPrimarySelectionsSurviveAttachmentAndRemoval() {
        val embedded = EditionTrack.from(video("0"), 0, mixed = false)
        val merged = EditionTrack.from(video("0:0"), 0, mixed = true)
        assertEquals(embedded, merged)
        val sidecar = EditionTrack.from(audio("0:1", "en"), 0, mixed = true)
        val original = EditionPicks(video = embedded, audio = sidecar)
        val b = EditionPicks(videoEdition = Edition.B, audio = EditionTrack.from(audio("1", "en"), 0, true))
        val restored = b.primaryOnly(original)
        assertFalse(restored.mixed)
        val (video, sound) = select(restored, video("0"), audio("0", "en"), audio("1", "en"))
        assertEquals(listOf("0:720"), video)
        assertEquals(listOf("1:en"), sound)
        assertNull(b.copy(videoEdition = Edition.A).primaryOnly(original).video)
    }

    @Test fun badgesAndAutoRowsIdentifyTheEditionEvenWhenResolutionsMatch() {
        fun video(edition: Edition, height: Int) = TrackOption("$edition$height", 0, 0, "$edition · ${height}p",
            "", null, edition == Edition.B, edition = edition)
        val audio = TrackOption("audio", 0, 0, "A · English", "", "en", true, edition = Edition.A)
        val rows = editionVideoOptions(Edition.entries.flatMap { listOf(video(it, 1080), video(it, 720)) },
            EditionPicks(videoEdition = Edition.B))
        assertEquals(2, rows.count { it.isAuto })
        assertEquals("B · Auto", rows.single { it.isSelected }.label)
        val badge = AudioQualityBadgeFormatter.format(listOf(audio), rows, 720)
        assertFalse(badge.isQualityLocked)
        assertEquals("A:EN · B:720p", badge.combinedLabel)
    }
}
