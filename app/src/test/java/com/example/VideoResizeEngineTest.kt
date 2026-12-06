package com.example

import android.content.Context
import android.graphics.Matrix
import android.view.Gravity
import android.view.LayoutInflater
import android.view.TextureView
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.annotation.OptIn
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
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
import androidx.compose.ui.test.performScrollTo
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import androidx.test.core.app.ApplicationProvider
import com.example.model.AspectRatioMode
import com.example.player.VideoResizeEngine
import com.example.player.VideoSurfaceBackend
import com.example.ui.player.AspectRatioHudBadge
import com.example.ui.player.TvResizeControlPanel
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
    fun resolveSurfaceBackend_switchesAutomaticallyForModesZoomFfmpegAndPip() {
        // Default HW Fit at 100% stays on zero-copy SurfaceView
        assertEquals(
            VideoSurfaceBackend.SURFACE_VIEW,
            VideoResizeEngine.resolveSurfaceBackend(
                mode = AspectRatioMode.FIT,
                customZoomScale = 1.0f,
                isSoftwareDecoder = false,
                isInPipMode = false
            )
        )

        // Any active resize mode switches to GPU-matrix TextureView
        listOf(
            AspectRatioMode.ZOOM,
            AspectRatioMode.CINEMA_ZOOM,
            AspectRatioMode.FILL,
            AspectRatioMode.RATIO_16_9,
            AspectRatioMode.RATIO_4_3
        ).forEach { activeMode ->
            assertEquals(
                "Expected TEXTURE_VIEW for $activeMode",
                VideoSurfaceBackend.TEXTURE_VIEW,
                VideoResizeEngine.resolveSurfaceBackend(mode = activeMode)
            )
        }

        // Custom zoom > 1.01x switches to TextureView even in Fit
        assertEquals(
            VideoSurfaceBackend.TEXTURE_VIEW,
            VideoResizeEngine.resolveSurfaceBackend(
                mode = AspectRatioMode.FIT,
                customZoomScale = 1.35f
            )
        )

        // Software FFmpeg decoder always uses TextureView even in Fit
        assertEquals(
            VideoSurfaceBackend.TEXTURE_VIEW,
            VideoResizeEngine.resolveSurfaceBackend(
                mode = AspectRatioMode.FIT,
                customZoomScale = 1.0f,
                isSoftwareDecoder = true
            )
        )

        // Picture-in-Picture always forces zero-copy SurfaceView
        assertEquals(
            VideoSurfaceBackend.SURFACE_VIEW,
            VideoResizeEngine.resolveSurfaceBackend(
                mode = AspectRatioMode.CINEMA_ZOOM,
                customZoomScale = 1.50f,
                isSoftwareDecoder = true,
                isInPipMode = true
            )
        )
    }

    @Test
    fun textureTransformSpec_handlesTrueUltrawideBakedLetterbox4by3SarAndRotation() {
        // 1. 1920x1080 TV playing native 2.40:1 (1920x800) movie
        val fitUltrawide = VideoResizeEngine.computeTextureTransformSpec(
            mode = AspectRatioMode.FIT,
            viewWidthPx = 1920,
            viewHeightPx = 1080,
            videoWidthPx = 1920,
            videoHeightPx = 800
        )
        assertEquals(1.0f, fitUltrawide.scaleX, 0.002f)
        assertEquals(800f / 1080f, fitUltrawide.scaleY, 0.002f)

        val cropUltrawide = VideoResizeEngine.computeTextureTransformSpec(
            mode = AspectRatioMode.ZOOM,
            viewWidthPx = 1920,
            viewHeightPx = 1080,
            videoWidthPx = 1920,
            videoHeightPx = 800
        )
        assertEquals(1.35f, cropUltrawide.scaleX, 0.002f)
        assertEquals(1.0f, cropUltrawide.scaleY, 0.002f)

        // Smart Cinema on native 2.40:1 fills height cleanly without double-zooming to 1.80x
        val cinemaNativeUltrawide = VideoResizeEngine.computeTextureTransformSpec(
            mode = AspectRatioMode.CINEMA_ZOOM,
            viewWidthPx = 1920,
            viewHeightPx = 1080,
            videoWidthPx = 1920,
            videoHeightPx = 800
        )
        assertEquals(1.35f, cinemaNativeUltrawide.scaleX, 0.002f)
        assertEquals(1.0f, cinemaNativeUltrawide.scaleY, 0.002f)

        // 2. 1920x1080 TV playing 1920x1080 stream with baked-in 2.39:1 letterbox bars
        val cinemaBakedBars = VideoResizeEngine.computeTextureTransformSpec(
            mode = AspectRatioMode.CINEMA_ZOOM,
            viewWidthPx = 1920,
            viewHeightPx = 1080,
            videoWidthPx = 1920,
            videoHeightPx = 1080
        )
        assertEquals(1.34f, cinemaBakedBars.scaleX, 0.002f)
        assertEquals(1.34f, cinemaBakedBars.scaleY, 0.002f)

        // 3. 1920x1080 TV playing 4:3 classic (1440x1080) with Fit, Crop, Stretch, and Forced 4:3
        val fit43 = VideoResizeEngine.computeTextureTransformSpec(
            mode = AspectRatioMode.FIT,
            viewWidthPx = 1920,
            viewHeightPx = 1080,
            videoWidthPx = 1440,
            videoHeightPx = 1080
        )
        assertEquals(0.75f, fit43.scaleX, 0.002f)
        assertEquals(1.0f, fit43.scaleY, 0.002f)

        val stretch43 = VideoResizeEngine.computeTextureTransformSpec(
            mode = AspectRatioMode.FILL,
            viewWidthPx = 1920,
            viewHeightPx = 1080,
            videoWidthPx = 1440,
            videoHeightPx = 1080
        )
        assertEquals(1.0f, stretch43.scaleX, 0.002f)
        assertEquals(1.0f, stretch43.scaleY, 0.002f)

        // 4. Non-square pixel aspect ratio (anamorphic DVD 720x480 with PAR 32/27 -> 16:9)
        val anamorphicFit = VideoResizeEngine.computeTextureTransformSpec(
            mode = AspectRatioMode.FIT,
            viewWidthPx = 1920,
            viewHeightPx = 1080,
            videoWidthPx = 720,
            videoHeightPx = 480,
            pixelWidthHeightRatio = 32f / 27f
        )
        assertEquals(1.0f, anamorphicFit.scaleX, 0.005f)
        assertEquals(1.0f, anamorphicFit.scaleY, 0.005f)

        // 5. Custom TV 145% zoom multiplies cleanly around center pivot
        val tvZoom145 = VideoResizeEngine.computeTextureTransformSpec(
            mode = AspectRatioMode.FIT,
            viewWidthPx = 1920,
            viewHeightPx = 1080,
            videoWidthPx = 1920,
            videoHeightPx = 1080,
            customZoomScale = 1.45f
        )
        assertEquals(1.45f, tvZoom145.scaleX, 0.002f)
        assertEquals(1.45f, tvZoom145.scaleY, 0.002f)
        assertEquals(960f, tvZoom145.pivotX, 0.1f)
        assertEquals(540f, tvZoom145.pivotY, 0.1f)

        // 6. Metadata badge and bottom-bar pill formatting
        assertEquals(
            "1920×800 · 2.40:1 · GPU Matrix",
            VideoResizeEngine.formatAspectMetadataBadge(1920, 800, 1.0f, 0, VideoSurfaceBackend.TEXTURE_VIEW)
        )
        assertEquals(
            "1920×1080 · 16:9 · Surface",
            VideoResizeEngine.formatAspectMetadataBadge(1920, 1080, 1.0f, 0, VideoSurfaceBackend.SURFACE_VIEW)
        )
        assertEquals("Fit", VideoResizeEngine.formatAspectPillLabel(AspectRatioMode.FIT, 1.0f))
        assertEquals("145%", VideoResizeEngine.formatAspectPillLabel(AspectRatioMode.FIT, 1.45f))
        assertEquals("Cinema 135%", VideoResizeEngine.formatAspectPillLabel(AspectRatioMode.CINEMA_ZOOM, 1.35f))
    }

    @Test
    fun textureViewPlayerView_appliesGpuMatrixInsideMatchParentAndKeepsSubtitlesUnclipped() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val playerView = LayoutInflater.from(context)
            .inflate(R.layout.player_view_texture, null) as PlayerView
        val widthSpec = View.MeasureSpec.makeMeasureSpec(1920, View.MeasureSpec.EXACTLY)
        val heightSpec = View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.EXACTLY)
        playerView.measure(widthSpec, heightSpec)
        playerView.layout(0, 0, 1920, 1080)

        val textureView = playerView.videoSurfaceView as? TextureView
        assertNotNull("Expected TextureView surface from player_view_texture.xml", textureView)
        val contentFrame = playerView.findViewById<AspectRatioFrameLayout>(
            androidx.media3.ui.R.id.exo_content_frame
        )
        assertNotNull(contentFrame)
        val subtitleView = playerView.subtitleView
        assertNotNull(subtitleView)
        val initialSubWidth = subtitleView!!.layoutParams.width
        val initialSubHeight = subtitleView.layoutParams.height

        // Apply Cinema zoom on a baked-bar 1920x1080 movie -> contentFrame stays strictly MATCH_PARENT
        // (zero negative coordinates!) while TextureView receives exact 1.34x GPU Matrix.
        val appliedSpec = VideoResizeEngine.applyToPlayerView(
            playerView = playerView,
            player = null,
            mode = AspectRatioMode.CINEMA_ZOOM,
            pinchZoomScale = 1.0f,
            videoWidthHint = 1920,
            videoHeightHint = 1080
        )
        assertEquals(VideoSurfaceBackend.TEXTURE_VIEW, appliedSpec.surfaceBackend)
        assertTrue(appliedSpec.useMatchParent)
        val lp = contentFrame!!.layoutParams as FrameLayout.LayoutParams
        assertEquals(ViewGroup.LayoutParams.MATCH_PARENT, lp.width)
        assertEquals(ViewGroup.LayoutParams.MATCH_PARENT, lp.height)
        assertEquals(AspectRatioFrameLayout.RESIZE_MODE_FILL, contentFrame.resizeMode)

        val matrix = Matrix()
        textureView!!.getTransform(matrix)
        val values = FloatArray(9)
        matrix.getValues(values)
        assertEquals(1.34f, values[Matrix.MSCALE_X], 0.005f)
        assertEquals(1.34f, values[Matrix.MSCALE_Y], 0.005f)

        // Subtitles remain completely unscaled inside PlayerView safe area
        assertEquals(initialSubWidth, subtitleView.layoutParams.width)
        assertEquals(initialSubHeight, subtitleView.layoutParams.height)
    }

    @Test
    fun tvResizeControlPanel_selectsModesStepsZoomPresetsAndResets() {
        var dismissed = false
        composeTestRule.setContent {
            CineStreamTheme {
                var mode by remember { mutableStateOf(AspectRatioMode.FIT) }
                var zoom by remember { mutableFloatStateOf(1.0f) }
                val backend = VideoResizeEngine.resolveSurfaceBackend(mode = mode, customZoomScale = zoom)
                val badge = VideoResizeEngine.formatAspectMetadataBadge(
                    videoWidthPx = 1920,
                    videoHeightPx = 800,
                    backend = backend
                )
                TvResizeControlPanel(
                    aspectRatioMode = mode,
                    zoomScale = zoom,
                    surfaceBackend = backend,
                    metadataBadge = badge,
                    onSelectMode = {
                        mode = it
                        zoom = 1.0f
                    },
                    onSetZoomScale = { zoom = it },
                    onReset = {
                        mode = AspectRatioMode.FIT
                        zoom = 1.0f
                    },
                    onDismiss = { dismissed = true }
                )
            }
        }

        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("tv_resize_panel").assertIsDisplayed()
        composeTestRule.onNodeWithTag("tv_resize_metadata_badge").assertTextContains("1920×800 · 2.40:1 · Surface")
        composeTestRule.onNodeWithTag("tv_resize_zoom_percent").assertTextContains("100%")

        // Select Crop -> switches backend badge live to GPU Matrix
        composeTestRule.onNodeWithTag("tv_resize_mode_ZOOM").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("tv_resize_metadata_badge").assertTextContains("GPU Matrix", substring = true)

        // Tap +5% zoom twice -> 110%
        composeTestRule.onNodeWithTag("tv_resize_zoom_plus").performClick()
        composeTestRule.onNodeWithTag("tv_resize_zoom_plus").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("tv_resize_zoom_percent").assertTextContains("110%")

        // Tap 145% quick preset
        composeTestRule.onNodeWithTag("tv_resize_zoom_preset_145").performScrollTo().performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("tv_resize_zoom_percent").assertTextContains("145%")

        // Tap Reset -> restores Fit + 100% + Surface
        composeTestRule.onNodeWithTag("tv_resize_reset_button").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("tv_resize_zoom_percent").assertTextContains("100%")
        composeTestRule.onNodeWithTag("tv_resize_metadata_badge").assertTextContains("Surface", substring = true)

        // Tap Done -> invokes dismiss
        composeTestRule.onNodeWithTag("tv_resize_done_button").performClick()
        composeTestRule.waitForIdle()
        assertTrue(dismissed)
    }

    @Test
    fun tv16by9_allSixModesProduceExpectedLayoutSpecs() {
        // 1920x1080 Android TV screen (SurfaceView layout spec)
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

        // Apply Cinema 1.33x Zoom on 1920x1080 TV PlayerView (SurfaceView fallback)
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

        // Verify v1.46 build metadata
        assertEquals(51, BuildConfig.VERSION_CODE)
        assertEquals("1.51", BuildConfig.VERSION_NAME)
    }
}
