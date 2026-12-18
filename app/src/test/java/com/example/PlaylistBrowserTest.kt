package com.example

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.pressKey
import com.example.model.JsonPlaylistItem
import com.example.model.MediaContentType
import com.example.model.SeriesEpisode
import com.example.model.SeriesSeason
import com.example.ui.player.CatalogBrowserState
import com.example.ui.player.JsonPlaylistSheet
import com.example.ui.theme.CineStreamTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w960dp-h540dp-land")
class PlaylistBrowserTest {
    @get:Rule val rule = createComposeRule()

    private val series = JsonPlaylistItem("show", "Studio", "", contentType = MediaContentType.SERIES,
        seasons = listOf(SeriesSeason(1, "First season", listOf(
            SeriesEpisode("e1", 1, 1, "Episode 1", "https://example.org/demo.mp4")
        ))))

    private fun open(state: CatalogBrowserState) {
        rule.setContent {
            CineStreamTheme {
                JsonPlaylistSheet("Catalog", listOf(series), null, false, false, {}, {}, {}, browser = state)
            }
        }
    }

    @Test fun matchedChildAndFilteredReturnAreConsumedOnce() {
        val state = CatalogBrowserState()
        open(state)
        rule.onNodeWithTag("json_search_input").performTextReplacement("Ep 1")
        val row = rule.onNodeWithTag("json_entry_show")
        row.assertIsDisplayed().performClick()
        rule.runOnIdle {
            assertEquals("e1", state.initialChild(series.id))
            assertTrue(state.closeDetail(series.id))
            assertNull(state.initialChild(series.id))
        }
        row.performClick()
        rule.runOnIdle {
            state.play(series.id)
            assertFalse(state.closeDetail(series.id))
            assertTrue(state.exitPlayer())
            assertFalse(state.exitPlayer())
            assertEquals(series.id, state.anchor)
            assertEquals("Ep 1", state.filter.query)
        }
    }

    @OptIn(ExperimentalTestApi::class)
    @Test fun physicalEnterOnEmptySearchFocusesResetButDoesNotActivateIt() {
        val state = CatalogBrowserState()
        open(state)
        val input = rule.onNodeWithTag("json_search_input")
        input.performClick().performTextReplacement("MissingClip")
        input.performKeyInput { pressKey(Key.Enter) }
        rule.onNodeWithTag("json_clear_all").assertIsFocused()
        rule.onNodeWithText("No matches").assertIsDisplayed()
        assertEquals("MissingClip", state.filter.query)
        rule.onNodeWithTag("json_clear_all").performKeyInput { pressKey(Key.DirectionCenter) }
        rule.onNodeWithTag("json_entry_show").assertIsDisplayed()
        assertEquals("", state.filter.query)
    }
}
