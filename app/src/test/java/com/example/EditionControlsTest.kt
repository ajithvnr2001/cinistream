package com.example

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import com.example.model.Edition
import com.example.model.EditionSource
import com.example.model.StreamFormat
import com.example.model.TrackOption
import com.example.player.EditionCompatibility
import com.example.player.EditionMixState
import com.example.player.EditionPicks
import com.example.player.editionVideoOptions
import com.example.ui.player.AudioQualitySheetContent
import com.example.ui.player.EditionCandidate
import com.example.ui.player.EditionPickerContent
import com.example.ui.theme.CineStreamTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h820dp-port")
class EditionControlsTest {
    @get:Rule val ui = createComposeRule()

    @Test fun duplicateLanguagesAndQualitiesDispatchTheChosenEditionAndMode() {
        val audio = Edition.entries.map { edition ->
            TrackOption("$edition-en", edition.ordinal, 0, "$edition · English", "AAC", "en",
                isSelected = edition == Edition.A, edition = edition)
        }
        val video = Edition.entries.flatMap { edition ->
            listOf(1080, 720).mapIndexed { index, height ->
                TrackOption("$edition-$height", 2 + edition.ordinal, index, "$edition · ${height}p", "AVC", null,
                    isSelected = edition == Edition.B, edition = edition)
            }
        }
        val rows = editionVideoOptions(video, EditionPicks(videoEdition = Edition.B))
        val sounds = mutableListOf<TrackOption>()
        val pictures = mutableListOf<TrackOption?>()
        var removed = false
        ui.setContent {
            CineStreamTheme {
                AudioQualitySheetContent(
                    audioTracks = audio, videoTracks = rows, videoHeight = 720,
                    editionMix = EditionMixState(titleB = "Ocean"), onMixEditions = { removed = true },
                    onSelectAudioTrack = { sounds.add(it) }, onSelectVideoTrack = { pictures.add(it) },
                    onOpenMoreSettings = {}, onDismiss = {}
                )
            }
        }
        ui.onNodeWithText("A:EN · B:720p").assertIsDisplayed()
        ui.onNodeWithText("A · English").assertIsSelected()
        ui.onNodeWithText("B · English").assertIsNotSelected().performClick()
        ui.onNodeWithText("B · Auto").assertIsSelected()
        ui.onNodeWithTag("audio_quality_video_auto").assertDoesNotExist()
        ui.onNodeWithText("A · Auto").performClick()
        ui.onNodeWithText("A · 1080p").performClick()
        ui.onNodeWithText("B · 1080p").performScrollTo().performClick()
        ui.onNodeWithText("B · Auto").performScrollTo().performClick()
        ui.onNodeWithText("Remove B").performClick()
        assertEquals(listOf(audio.last()), sounds)
        assertEquals(listOf("auto-A", "A-1080", "B-1080", "auto-B"), pictures.map { it?.id })
        assertTrue(removed)
    }

    private val primary = "https://a.example/ocean.mp4"

    @Test fun sameLanguageCaptionsSwitchIndependentlyAndOffClearsTheSelectedRow() {
        val selected = androidx.compose.runtime.mutableStateOf<Edition?>(Edition.A)
        var openedSubtitles = false
        val captions = Edition.entries.map { edition ->
            TrackOption("caption-$edition", 3 + edition.ordinal, 0, "$edition · English", "Embedded · SRT", "en",
                isSelected = false, edition = edition)
        }
        val tamil = TrackOption("ta", 1, 0, "B · Tamil", "AAC", "ta", true, edition = Edition.B)
        val hd = TrackOption("hd", 0, 0, "A · 1080p", "AVC", null, true, edition = Edition.A)
        ui.setContent {
            CineStreamTheme {
                AudioQualitySheetContent(
                    audioTracks = listOf(tamil), videoTracks = listOf(hd), videoHeight = 1080,
                    editionMix = EditionMixState(titleB = "Ocean"),
                    subtitleTracks = captions.map { it.copy(isSelected = it.edition == selected.value) },
                    subtitlesDisabled = selected.value == null,
                    onSelectSubtitleTrack = { selected.value = it.edition }, onDisableSubtitles = { selected.value = null },
                    onMixEditions = {}, onOpenSubtitleSettings = { openedSubtitles = true },
                    onSelectAudioTrack = { error("audio changed") }, onSelectVideoTrack = { error("video changed") },
                    onOpenMoreSettings = {}, onDismiss = {}
                )
            }
        }
        ui.onNodeWithText("B:TA · A:CC · A:1080p").assertIsDisplayed()
        ui.onNodeWithTag("mix_subtitles").assertIsDisplayed().performClick()
        ui.runOnIdle { assertTrue(openedSubtitles) }
        ui.onNodeWithText("B · English").assertIsNotSelected().performScrollTo().performClick()
        ui.onNodeWithText("B · English").assertIsSelected()
        ui.onNodeWithText("A · English").assertIsNotSelected()
        ui.onNodeWithText("B:TA · B:CC · A:1080p").assertIsDisplayed()
        ui.onNodeWithTag("audio_quality_subtitle_off").performScrollTo().performClick().assertIsSelected()
        ui.onNodeWithText("B · English").assertIsNotSelected()
        ui.onNodeWithText("B:TA · A:1080p").assertIsDisplayed()
        ui.onNodeWithText("A · English").performScrollTo().performClick().assertIsSelected()
        assertEquals(Edition.A, selected.value)
    }
    private val attached = mutableListOf<EditionSource>()
    private var fileRequested = false

    private fun openPicker(live: Boolean = false, catalog: List<EditionCandidate> = emptyList()) {
        ui.setContent {
            CineStreamTheme {
                EditionPickerContent("Ocean", primary, live, catalog,
                    onAttach = { attached.add(it) }, onPickFile = { fileRequested = true }, onDismiss = {})
            }
        }
    }

    @Test fun pickerAllowsCorrectionBeforeSubmittingAndPreservesTheWholeMediaLink() {
        openPicker()
        ui.onNodeWithText("Different lengths are OK", substring = true).assertIsDisplayed()
        val input = ui.onNodeWithTag("edition_url")
        val submit = ui.onNodeWithText("Combine")
        input.performTextReplacement("not a link")
        submit.performClick()
        ui.onNodeWithText("Enter an HTTP or HTTPS movie link.").assertIsDisplayed()
        input.performTextReplacement(primary)
        submit.performClick()
        ui.onNodeWithText("Choose a different file or link for edition B.").assertIsDisplayed()
        assertTrue(attached.isEmpty())
        val movie = "https://b.example/movie.m3u8?track=2&source=sub%20edition"
        input.performTextReplacement("  $movie  ")
        submit.performClick()
        assertEquals(movie, attached.single().uri)
        assertEquals(StreamFormat.M3U8, attached.single().format)
    }

    @Test fun sheetShowsTheEndOfBAndHowToRestoreItWithoutDetaching() {
        val state = androidx.compose.runtime.mutableStateOf(EditionMixState(titleB = "Ocean", tailStartMs = 90_000L))
        var removed = false
        ui.setContent {
            CineStreamTheme {
                AudioQualitySheetContent(
                    audioTracks = emptyList(), videoTracks = emptyList(), videoHeight = 720,
                    editionMix = state.value, onMixEditions = { removed = true },
                    onSelectAudioTrack = {}, onSelectVideoTrack = {}, onOpenMoreSettings = {}, onDismiss = {}
                )
            }
        }
        ui.onNodeWithText("B ends at 01:30", substring = true).assertIsDisplayed()
        ui.runOnIdle { state.value = state.value.copy(pastB = true) }
        ui.onNodeWithText("B ended. Rewind to use B again.").assertIsDisplayed()
        ui.onNodeWithText("Remove B").performClick()
        assertTrue(removed)
    }

    @Test @Config(qualifiers = "w960dp-h540dp-land")
    fun fileAndPlaylistActionsAreDistinctAndKeepTheSelectedMoviesHeaders() {
        val film = EditionSource("Ocean", "https://b.example/ocean.mkv", StreamFormat.MKV,
            headers = mapOf("X-Edition-Test" to "B"))
        openPicker(catalog = listOf(EditionCandidate(film, "Films")))
        ui.onNodeWithText("Open file").performClick()
        assertTrue(fileRequested)
        assertTrue(attached.isEmpty())
        ui.onNodeWithTag("edition_catalog_0").performScrollTo().performClick()
        assertEquals(film, attached.single())
    }

    @Test fun liveWindowExplainsWhyThePickerHasNoSources() {
        openPicker(live = true)
        ui.onNodeWithText(EditionCompatibility.VOD_ONLY).assertIsDisplayed()
        ui.onNodeWithTag("edition_url").assertDoesNotExist()
        ui.onNodeWithText("Open file").assertDoesNotExist()
        ui.onNodeWithText("Combine").assertDoesNotExist()
    }
}
