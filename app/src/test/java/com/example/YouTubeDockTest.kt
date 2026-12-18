package com.example

import android.view.View
import android.webkit.WebView
import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.core.view.allViews
import com.example.model.StreamFormat
import com.example.player.PlaybackProgressState
import com.example.ui.player.YouTubePlayback
import com.example.ui.player.YouTubePlayerController
import com.example.ui.player.buildYouTubeIframeHtml
import com.example.ui.player.youTubeHandoffUrl
import com.example.ui.player.youTubeQualityLabel
import com.example.ui.theme.CineStreamTheme
import com.example.viewmodel.ActiveMediaSession
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class YouTubeDockTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private val video = "aqz-KE-bpKQ"

    @Test fun iframeShowsNativeControlsAndReportsOnlyKnownQualityChanges() {
        for (id in listOf(video, "")) {
            val html = buildYouTubeIframeHtml(id, 0L)
            assertTrue(html.contains("controls=1") || html.contains("controls: 1"))
            assertTrue(html.contains("onPlaybackQualityChange: handleQualityChange"))
            assertTrue(html.contains("onQualityChange(String(event.data))"))
            assertFalse(html.contains("suggestedQuality"))
            assertFalse(html.contains("setPlaybackQuality"))
            assertFalse(html.contains("getAvailableQualityLevels"))
        }
        assertEquals("360p", youTubeQualityLabel("medium"))
        assertEquals("2160p", youTubeQualityLabel("hd2160"))
        assertNull(youTubeQualityLabel("auto"))
        assertNull(youTubeQualityLabel(null))
        assertNull(youTubeQualityLabel("8K"))
    }

    @Test fun handoffUsesOnlyCanonicalVideoAndWholeSecondsOnBothRoutes() {
        assertEquals("https://www.youtube.com/watch?v=$video&t=95s", youTubeHandoffUrl(video, 95_999))
        assertEquals("https://youtu.be/$video?t=95s", youTubeHandoffUrl(video, 95_999, short = true))
        assertEquals("https://youtu.be/$video", youTubeHandoffUrl(video, -1, short = true))
        assertTrue(runCatching { youTubeHandoffUrl("$video&list=ignored", 0) }.isFailure)
    }

    /** Drive the app's real WebView bridge with synthetic events. No live playback is required. */
    @Test fun qualityAndFocusAreBelowTheWebViewAndAnOldBridgeCannotOverwriteRecovery() {
        val session = ActiveMediaSession("Film | Episode 04", "https://youtu.be/$video", StreamFormat.YOUTUBE,
            youtubeVideoId = video, sessionGeneration = 9)
        val controller = YouTubePlayerController()
        val progress = MutableStateFlow(PlaybackProgressState())
        var browsing by mutableStateOf(false)
        var error by mutableStateOf<String?>(null)
        var retries = 0
        var updates = 0
        rule.setContent {
            CineStreamTheme {
                YouTubePlayback(session, video, controller, progress, error, null, false, false, false,
                    browsing, 10, false, null, {}, { browsing = true }, {}, {}, { retries++ }, {},
                    { _, _, _, _ -> updates++ }, { _, _ -> }, { _, _, message, _ -> error = message })
            }
        }
        val web = rule.runOnIdle { rule.activity.window.decorView.allViews.filterIsInstance<WebView>().single() }
        val bridge = rule.runOnIdle { shadowOf(web).getJavascriptInterface("CineYtBridge") }
        fun event(name: String, value: Any) {
            rule.runOnIdle {
                bridge.javaClass.declaredMethods.single { it.name == name }.apply { isAccessible = true }.invoke(bridge, value)
            }
            rule.waitForIdle()
        }
        val webBounds = rule.onNodeWithTag("youtube_iframe_webview").fetchSemanticsNode().boundsInRoot
        val dockBounds = rule.onNodeWithTag("youtube_dock").fetchSemanticsNode().boundsInRoot
        assertTrue(webBounds.height > 0 && webBounds.bottom <= dockBounds.top)
        rule.onNodeWithText(session.title).assertDoesNotExist()
        event("onQualityChange", "hd1080")
        rule.onNodeWithText("Quality · 1080p").assertIsDisplayed().performClick()
        rule.onNodeWithTag("youtube_done").assertIsDisplayed().performClick()
        event("onQualityChange", "unknown")
        rule.onNodeWithText("Quality").assertIsDisplayed()
        rule.onNodeWithTag("youtube_full").performClick()
        rule.onNodeWithTag("youtube_dock").assertDoesNotExist()
        rule.runOnIdle { rule.activity.onBackPressedDispatcher.onBackPressed() }
        rule.onNodeWithTag("youtube_catalog").performClick()
        rule.runOnIdle { assertEquals(View.INVISIBLE, web.visibility); browsing = false }
        rule.runOnIdle { assertEquals(View.VISIBLE, web.visibility) }
        event("onError", 150)
        rule.onNodeWithTag("youtube_iframe_webview").assertDoesNotExist()
        rule.onNodeWithText(session.title).assertIsDisplayed()
        rule.onNodeWithText("code 150", substring = true).assertIsDisplayed()
        event("onStateChange", 1)
        assertEquals(0, updates)
        rule.onNodeWithTag("youtube_retry").performClick()
        assertEquals(1, retries)
    }
}
