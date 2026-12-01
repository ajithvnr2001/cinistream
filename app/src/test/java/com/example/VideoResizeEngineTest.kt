package com.example

import android.content.Context
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.annotation.OptIn
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import androidx.test.core.app.ApplicationProvider
import com.example.model.AspectRatioMode
import com.example.player.VideoResizeEngine
import com.example.ui.player.AspectRatioHudBadge
import com.example.ui.theme.CineStreamTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@OptIn(UnstableApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class VideoResizeEngineTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    @Test
    fun tv16by9_allSixModesProduceExpectedLayoutSpecs() {
        // 1920x1080 Android TV screen
        val fit = VideoResizeEngine.computeSurfaceLayoutSpec(AspectRatioMode.FIT, 1920, 1080)
        assertEquals(AspectRatioFrameLayout.RESIZE_MODE_FIT, fit.resizeMode)
        assertEquals(C.VIDEO_SCALING_MODE_SCALE_TO_FIT, fit.videoScalingMode)
        assertTrue(fit.useMatchParent)
        assertEquals(1.0f, fit.effectiveZoomScale, 0.001f)

        val crop = VideoResizeEngine.computeSurfaceLayoutSpec(AspectRatioMode.ZOOM, 1920, 1080)
        assertEquals(AspectRatioFrameLayout.RESIZE_MODE_ZOOM, crop.resizeMode)
        assertEquals(C.VIDEO_SCALING_MODE_SCALE_TO_FIT_WITH_CROPPING, crop.videoScalingMode)
        assertTrue(crop.useMatchParent)

        // Cinema 1.33x zoom eliminates baked-in 2.39:1 letterbox bars on 16:9 TVs
        val cinema = VideoResizeEngine.computeSurfaceLayoutSpec(AspectRatioMode.CINEMA_ZOOM, 1920, 1080)
        assertEquals(AspectRatioFrameLayout.RESIZE_MODE_ZOOM, cinema.resizeMode)
        assertEquals(C.VIDEO_SCALING_MODE_SCALE_TO_FIT_WITH_CROPPING, cinema.videoScalingMode)
        assertFalse(cinema.useMatchParent)
        assertEquals(2554, cinema.targetWidthPx)
        assertEquals(1436, cinema.targetHeightPx)
        assertEquals(1.33f, cinema.effectiveZoomScale, 0.001f)

        val stretch = VideoResizeEngine.computeSurfaceLayoutSpec(AspectRatioMode.FILL, 1920, 1080)
        assertEquals(AspectRatioFrameLayout.RESIZE_MODE_FILL, stretch.resizeMode)
        assertEquals(C.VIDEO_SCALING_MODE_SCALE_TO_FIT, stretch.videoScalingMode)
        assertTrue(stretch.useMatchParent)

        val ratio169 = VideoResizeEngine.computeSurfaceLayoutSpec(AspectRatioMode.RATIO_16_9, 1920, 1080)
        assertEquals(AspectRatioFrameLayout.RESIZE_MODE_FILL, ratio169.resizeMode)
        assertFalse(ratio169.useMatchParent)
        assertEquals(1920, ratio169.targetWidthPx)
        assertEquals(1080, ratio169.targetHeightPx)

        val ratio43 = VideoResizeEngine.computeSurfaceLayoutSpec(AspectRatioMode.RATIO_4_3, 1920, 1080)
        assertEquals(AspectRatioFrameLayout.RESIZE_MODE_FILL, ratio43.resizeMode)
        assertFalse(ratio43.useMatchParent)
        assertEquals(1440, ratio43.targetWidthPx)
        assertEquals(1080, ratio43.targetHeightPx)
    }

    @Test
    fun mobile20by9_forced16by9AndPinchZoomScaleProperly() {
        // 2400x1080 modern 20:9 phone in landscape
        val ratio169 = VideoResizeEngine.computeSurfaceLayoutSpec(AspectRatioMode.RATIO_16_9, 2400, 1080)
        assertEquals(AspectRatioFrameLayout.RESIZE_MODE_FILL, ratio169.resizeMode)
        assertFalse(ratio169.useMatchParent)
        assertEquals(1920, ratio169.targetWidthPx)
        assertEquals(1080, ratio169.targetHeightPx)

        // Pinch-to-zoom 1.5x in Fit mode scales exo_content_frame directly (SurfaceView-safe)
        val pinched = VideoResizeEngine.computeSurfaceLayoutSpec(
            mode = AspectRatioMode.FIT,
            containerWidthPx = 2400,
            containerHeightPx = 1080,
            pinchZoomScale = 1.5f
        )
        assertFalse(pinched.useMatchParent)
        assertEquals(3600, pinched.targetWidthPx)
        assertEquals(1620, pinched.targetHeightPx)
        assertEquals(1.5f, pinched.effectiveZoomScale, 0.001f)
    }

    @Test
    fun pipModeAlwaysOverridesToFitMatchParent() {
        val spec = VideoResizeEngine.computeSurfaceLayoutSpec(
            mode = AspectRatioMode.CINEMA_ZOOM,
            containerWidthPx = 640,
            containerHeightPx = 360,
            pinchZoomScale = 2.0f,
            isInPipMode = true
        )
        assertEquals(AspectRatioFrameLayout.RESIZE_MODE_FIT, spec.resizeMode)
        assertEquals(C.VIDEO_SCALING_MODE_SCALE_TO_FIT, spec.videoScalingMode)
        assertTrue(spec.useMatchParent)
        assertEquals(1.0f, spec.effectiveZoomScale, 0.001f)
    }

    @Test
    fun smartHudSubtitleGuidesTvUsersWhenStreamAlreadyMatches16by9Screen() {
        val sameRatioHint = VideoResizeEngine.buildHudFeedbackSubtitle(
            mode = AspectRatioMode.ZOOM,
            videoWidth = 1920,
            videoHeight = 1080,
            containerWidth = 1920,
            containerHeight = 1080
        )
        assertTrue(sameRatioHint.contains("Cinema 1.33×"))

        val ultrawideStream = VideoResizeEngine.buildHudFeedbackSubtitle(
            mode = AspectRatioMode.ZOOM,
            videoWidth = 1920,
            videoHeight = 800,
            containerWidth = 1920,
            containerHeight = 1080
        )
        assertEquals(AspectRatioMode.ZOOM.hudSubtitle, ultrawideStream)

        val cinemaSubtitle = VideoResizeEngine.buildHudFeedbackSubtitle(
            mode = AspectRatioMode.CINEMA_ZOOM,
            videoWidth = 1920,
            videoHeight = 1080,
            containerWidth = 1920,
            containerHeight = 1080
        )
        assertEquals(AspectRatioMode.CINEMA_ZOOM.hudSubtitle, cinemaSubtitle)
    }

    @Test
    fun applyToPlayerViewResizesOnlyContentFrameAndKeepsSubtitlesUnclipped() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val playerView = PlayerView(context)
        val widthSpec = View.MeasureSpec.makeMeasureSpec(1920, View.MeasureSpec.EXACTLY)
        val heightSpec = View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.EXACTLY)
        playerView.measure(widthSpec, heightSpec)
        playerView.layout(0, 0, 1920, 1080)

        val contentFrame = playerView.findViewById<AspectRatioFrameLayout>(
            androidx.media3.ui.R.id.exo_content_frame
        )
        assertNotNull(contentFrame)
        val subtitleView = playerView.subtitleView
        assertNotNull(subtitleView)
        val initialSubWidth = subtitleView!!.layoutParams.width
        val initialSubHeight = subtitleView.layoutParams.height

        // Apply Cinema 1.33x Zoom on 1920x1080 TV PlayerView
        VideoResizeEngine.applyToPlayerView(
            playerView = playerView,
            player = null,
            mode = AspectRatioMode.CINEMA_ZOOM
        )
        val cinemaLp = contentFrame!!.layoutParams as FrameLayout.LayoutParams
        assertEquals(2554, cinemaLp.width)
        assertEquals(1436, cinemaLp.height)
        assertEquals(Gravity.CENTER, cinemaLp.gravity)
        assertEquals(AspectRatioFrameLayout.RESIZE_MODE_ZOOM, contentFrame.resizeMode)
        assertTrue(playerView.clipChildren)
        // Subtitles remain completely unscaled and pinned inside PlayerView safe area
        assertEquals(initialSubWidth, subtitleView.layoutParams.width)
        assertEquals(initialSubHeight, subtitleView.layoutParams.height)

        // Apply Forced 4:3 on 1920x1080 TV PlayerView
        VideoResizeEngine.applyToPlayerView(
            playerView = playerView,
            player = null,
            mode = AspectRatioMode.RATIO_4_3
        )
        val ratio43Lp = contentFrame.layoutParams as FrameLayout.LayoutParams
        assertEquals(1440, ratio43Lp.width)
        assertEquals(1080, ratio43Lp.height)
        assertEquals(Gravity.CENTER, ratio43Lp.gravity)
        assertEquals(AspectRatioFrameLayout.RESIZE_MODE_FILL, contentFrame.resizeMode)

        // Restore Fit -> MATCH_PARENT
        VideoResizeEngine.applyToPlayerView(
            playerView = playerView,
            player = null,
            mode = AspectRatioMode.FIT
        )
        val fitLp = contentFrame.layoutParams as FrameLayout.LayoutParams
        assertEquals(ViewGroup.LayoutParams.MATCH_PARENT, fitLp.width)
        assertEquals(ViewGroup.LayoutParams.MATCH_PARENT, fitLp.height)
        assertEquals(AspectRatioFrameLayout.RESIZE_MODE_FIT, contentFrame.resizeMode)
    }

    @Test
    fun aspectRatioModesCycleOrderAndHudBadgeRenderCorrectly() {
        val expectedLabels = listOf("Fit", "Crop", "Cinema", "Stretch", "16:9", "4:3")
        assertEquals(expectedLabels, AspectRatioMode.entries.map { it.label })

        composeTestRule.setContent {
            CineStreamTheme {
                var mode by remember { mutableStateOf(AspectRatioMode.FIT) }
                Column {
                    Button(
                        onClick = {
                            val modes = AspectRatioMode.entries
                            mode = modes[(modes.indexOf(mode) + 1) % modes.size]
                        },
                        modifier = Modifier.testTag("cycle_aspect_test_btn")
                    ) {
                        Text(mode.label)
                    }
                    AspectRatioHudBadge(
                        modeLabel = mode.label,
                        subtitle = VideoResizeEngine.buildHudFeedbackSubtitle(
                            mode = mode,
                            videoWidth = 1920,
                            videoHeight = 1080,
                            containerWidth = 1920,
                            containerHeight = 1080
                        )
                    )
                }
            }
        }

        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("aspect_ratio_hud_badge").assertIsDisplayed()
        composeTestRule.onNodeWithText("Original aspect ratio").assertIsDisplayed()

        // Press once -> Crop (with smart 16:9 TV hint)
        composeTestRule.onNodeWithTag("cycle_aspect_test_btn").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("cycle_aspect_test_btn").assertTextContains("Crop")
        composeTestRule.onNodeWithText("Matches screen · press again for Cinema 1.33×").assertIsDisplayed()

        // Press again -> Cinema 1.33x
        composeTestRule.onNodeWithTag("cycle_aspect_test_btn").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("cycle_aspect_test_btn").assertTextContains("Cinema")
        composeTestRule.onNodeWithText("1.33× zoom · removes letterbox bars").assertIsDisplayed()

        // Verify v1.41 build metadata
        assertEquals(41, BuildConfig.VERSION_CODE)
        assertEquals("1.41", BuildConfig.VERSION_NAME)
    }
}
