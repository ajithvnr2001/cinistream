package com.example

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color as AndroidColor
import android.text.Layout
import androidx.annotation.OptIn
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.media3.common.text.Cue
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.SubtitleView
import androidx.test.core.app.ApplicationProvider
import com.example.data.SubtitlePrefsRepository
import com.example.model.SubtitleAppearance
import com.example.model.SubtitleBgPreset
import com.example.model.SubtitleColorPreset
import com.example.model.SubtitleHorizontalAlign
import com.example.model.SubtitlePositionPreset
import com.example.player.SubtitlePlacementEngine
import com.example.ui.player.AudioQualitySheetContent
import com.example.ui.player.SubtitlePositionPanel
import com.example.ui.theme.CineStreamTheme
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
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
class SubtitlePlacementOpacityTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    @Test
    fun allNineZonePresets_resolveExactAnchorsAlignmentAndSafeWidth() {
        SubtitlePositionPreset.GRID_PRESETS.forEach { preset ->
            val appearance = SubtitleAppearance(
                positionPreset = preset,
                horizontalAlign = preset.align,
                xPercent = preset.xPercent,
                yPercent = preset.yPercent
            )
            val spec = SubtitlePlacementEngine.resolveCuePlacement(appearance)

            assertEquals("X fraction for $preset", preset.xPercent / 100f, spec.positionFraction, 0.0001f)
            assertEquals("Y fraction for $preset", preset.yPercent / 100f, spec.lineFraction, 0.0001f)
            assertTrue("Width must stay within safe bounds for $preset", spec.maxWidthFraction in 0.24f..0.92f)

            when (preset.align) {
                SubtitleHorizontalAlign.LEFT -> {
                    assertEquals(Cue.ANCHOR_TYPE_START, spec.positionAnchor)
                    assertEquals(Layout.Alignment.ALIGN_NORMAL, spec.textAlignment)
                }
                SubtitleHorizontalAlign.CENTER -> {
                    assertEquals(Cue.ANCHOR_TYPE_MIDDLE, spec.positionAnchor)
                    assertEquals(Layout.Alignment.ALIGN_CENTER, spec.textAlignment)
                }
                SubtitleHorizontalAlign.RIGHT -> {
                    assertEquals(Cue.ANCHOR_TYPE_END, spec.positionAnchor)
                    assertEquals(Layout.Alignment.ALIGN_OPPOSITE, spec.textAlignment)
                }
            }

            val expectedLineAnchor = when {
                preset.yPercent <= 33 -> Cue.ANCHOR_TYPE_START
                preset.yPercent <= 66 -> Cue.ANCHOR_TYPE_MIDDLE
                else -> Cue.ANCHOR_TYPE_END
            }
            assertEquals("Line anchor for $preset", expectedLineAnchor, spec.lineAnchor)
        }
    }

    @Test
    fun customXYAndNudge_clampsWithinSafeBoundsAndDetectsCustomPreset() {
        val nearTopLeft = SubtitleAppearance(xPercent = 4, yPercent = 6)
        val clampedLow = SubtitlePlacementEngine.nudgeXY(nearTopLeft, deltaX = -10, deltaY = -10)
        assertEquals(SubtitleAppearance.MIN_X_PERCENT to SubtitleAppearance.MIN_Y_PERCENT, clampedLow)

        val nearBottomRight = SubtitleAppearance(xPercent = 95, yPercent = 93)
        val clampedHigh = SubtitlePlacementEngine.nudgeXY(nearBottomRight, deltaX = 10, deltaY = 10)
        assertEquals(SubtitleAppearance.MAX_X_PERCENT to SubtitleAppearance.MAX_Y_PERCENT, clampedHigh)

        assertEquals(
            SubtitlePositionPreset.TOP_RIGHT,
            SubtitlePositionPreset.matchPresetOrCustom(92, 10, SubtitleHorizontalAlign.RIGHT)
        )
        assertEquals(
            SubtitlePositionPreset.CUSTOM,
            SubtitlePositionPreset.matchPresetOrCustom(74, 38, SubtitleHorizontalAlign.RIGHT)
        )
    }

    @Test
    fun independentTextAndBackgroundOpacity_blendsForegroundShadowAndBoxCleanly() {
        // 1. Default (White 100%, Cinema Dim 70%)
        val defaultColors = SubtitlePlacementEngine.resolveColors(SubtitleAppearance())
        assertEquals(255, AndroidColor.alpha(defaultColors.foregroundArgb))
        assertEquals(179, AndroidColor.alpha(defaultColors.backgroundArgb)) // round(70% * 255) = 179
        assertEquals(204, AndroidColor.alpha(defaultColors.edgeArgb))       // round(80% * 255) = 204

        // 2. Low text opacity (40%) with solid opaque box (100%)
        val lowTextHighBox = SubtitlePlacementEngine.resolveColors(
            SubtitleAppearance(
                colorPreset = SubtitleColorPreset.AMBER,
                bgPreset = SubtitleBgPreset.SOLID,
                textOpacityPercent = 40,
                bgOpacityPercent = 100
            )
        )
        assertEquals(102, AndroidColor.alpha(lowTextHighBox.foregroundArgb)) // 40% of 255
        assertEquals(255, AndroidColor.alpha(lowTextHighBox.backgroundArgb))
        // Shadow scales proportionally (32% of 255 = 82), never stays 100% opaque
        assertEquals(82, AndroidColor.alpha(lowTextHighBox.edgeArgb))

        // 3. Raising box opacity above 0% while bgPreset was TRANSPARENT automatically uses Cinema Dim tint
        val upgradedFromShadowOnly = SubtitlePlacementEngine.resolveColors(
            SubtitleAppearance(
                bgPreset = SubtitleBgPreset.TRANSPARENT,
                textOpacityPercent = 90,
                bgOpacityPercent = 50
            )
        )
        assertEquals(128, AndroidColor.alpha(upgradedFromShadowOnly.backgroundArgb))
        assertEquals(0x08, AndroidColor.red(upgradedFromShadowOnly.backgroundArgb))

        // 4. Zero box opacity renders fully transparent background regardless of preset
        val zeroBox = SubtitlePlacementEngine.resolveColors(
            SubtitleAppearance(
                bgPreset = SubtitleBgPreset.SOLID,
                bgOpacityPercent = 0
            )
        )
        assertEquals(AndroidColor.TRANSPARENT, zeroBox.backgroundArgb)

        // 5. Text opacity enforces 20% visibility floor
        val clampedTextFloor = SubtitlePlacementEngine.resolveColors(
            SubtitleAppearance(textOpacityPercent = 0)
        )
        assertEquals(51, AndroidColor.alpha(clampedTextFloor.foregroundArgb)) // 20% of 255
    }

    @Test
    fun transformCuesAndSubtitleView_handlesTextBitmapAndLivePreviewFallback() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val subtitleView = SubtitleView(context)
        val appearance = SubtitleAppearance(
            positionPreset = SubtitlePositionPreset.TOP_RIGHT,
            horizontalAlign = SubtitleHorizontalAlign.RIGHT,
            xPercent = 92,
            yPercent = 10,
            textOpacityPercent = 60,
            bgOpacityPercent = 40
        )

        // 1. Live preview fallback when raw cues are empty while live position bar is open
        val previewCues = SubtitlePlacementEngine.transformCues(
            rawCues = emptyList(),
            appearance = appearance,
            previewTextWhenEmpty = SubtitlePlacementEngine.DEFAULT_LIVE_PREVIEW_TEXT
        )
        assertEquals(1, previewCues.size)
        assertEquals(0.92f, previewCues[0].position, 0.001f)
        assertEquals(0.10f, previewCues[0].line, 0.001f)
        assertEquals(Cue.ANCHOR_TYPE_END, previewCues[0].positionAnchor)
        assertEquals(Cue.ANCHOR_TYPE_START, previewCues[0].lineAnchor)
        assertEquals(Layout.Alignment.ALIGN_OPPOSITE, previewCues[0].textAlignment)

        // 2. Text cue preserves alpha via CaptionStyleCompat (SubtitleView alpha remains 1.0f)
        val rawTextCue = Cue.Builder().setText("Hello CineStream").build()
        SubtitlePlacementEngine.applyToSubtitleView(
            subtitleView = subtitleView,
            rawCues = listOf(rawTextCue),
            appearance = appearance,
            isTv = true
        )
        assertEquals(1.0f, subtitleView.alpha, 0.001f)

        // 3. Bitmap cue (PGS/VobSub) preserves bitmap and applies textOpacityPercent to SubtitleView.alpha
        val bitmap = Bitmap.createBitmap(16, 8, Bitmap.Config.ARGB_8888)
        val rawBitmapCue = Cue.Builder().setBitmap(bitmap).setSize(0.5f).build()
        val transformedBitmap = SubtitlePlacementEngine.transformCues(listOf(rawBitmapCue), appearance)
        assertNotNull(transformedBitmap[0].bitmap)
        assertEquals(0.5f, transformedBitmap[0].size, 0.001f)
        assertEquals(0.92f, transformedBitmap[0].position, 0.001f)

        SubtitlePlacementEngine.applyToSubtitleView(
            subtitleView = subtitleView,
            rawCues = listOf(rawBitmapCue),
            appearance = appearance,
            isTv = false
        )
        assertEquals(0.60f, subtitleView.alpha, 0.001f)
    }

    @Test
    fun autoFlipHelpers_keepFloatingBarAndDualSubtitlesCollisionFree() {
        // Bottom subtitles (Y=90) -> floating bar docks at TOP; secondary dual sub stays at TOP
        val bottomDefault = SubtitleAppearance(yPercent = 90)
        assertTrue(SubtitlePlacementEngine.shouldDockBarAtTop(bottomDefault))
        assertFalse(SubtitlePlacementEngine.shouldDockSecondaryAtBottom(bottomDefault))

        // Top subtitles (Y=10) -> floating bar flips to BOTTOM; secondary dual sub flips to BOTTOM
        val topZone = SubtitleAppearance(positionPreset = SubtitlePositionPreset.TOP_CENTER, yPercent = 10)
        assertFalse(SubtitlePlacementEngine.shouldDockBarAtTop(topZone))
        assertTrue(SubtitlePlacementEngine.shouldDockSecondaryAtBottom(topZone))
    }

    @Test
    fun subtitlePrefsRepository_persistsPlacementAlignmentOpacityAndReset() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val repo = SubtitlePrefsRepository(context)

        repo.resetSubtitlePlacementAndOpacity()
        val baseline = repo.appearance.first()
        assertTrue(baseline.isDefaultPlacementAndOpacity)
        assertEquals(SubtitlePositionPreset.BOTTOM_CENTER, baseline.positionPreset)
        assertEquals(100, baseline.textOpacityPercent)
        assertEquals(70, baseline.bgOpacityPercent)

        repo.updateSubtitlePositionPreset(SubtitlePositionPreset.TOP_LEFT)
        val topLeft = repo.appearance.first()
        assertEquals(SubtitlePositionPreset.TOP_LEFT, topLeft.positionPreset)
        assertEquals(SubtitleHorizontalAlign.LEFT, topLeft.horizontalAlign)
        assertEquals(8, topLeft.xPercent)
        assertEquals(10, topLeft.yPercent)

        repo.updateSubtitlePositionXY(34, 62)
        val customXY = repo.appearance.first()
        assertEquals(SubtitlePositionPreset.CUSTOM, customXY.positionPreset)
        assertEquals(34, customXY.xPercent)
        assertEquals(62, customXY.yPercent)

        repo.updateSubtitleHorizontalAlign(SubtitleHorizontalAlign.RIGHT)
        assertEquals(SubtitleHorizontalAlign.RIGHT, repo.appearance.first().horizontalAlign)

        repo.updateSubtitleTextOpacity(65)
        repo.updateSubtitleBgOpacity(0)
        val faded = repo.appearance.first()
        assertEquals(65, faded.textOpacityPercent)
        assertEquals(0, faded.bgOpacityPercent)
        assertEquals(SubtitleBgPreset.TRANSPARENT, faded.bgPreset)

        // Raising box opacity from 0% upgrades TRANSPARENT back to TRANSLUCENT automatically
        repo.updateSubtitleBgOpacity(45)
        val restoredBox = repo.appearance.first()
        assertEquals(45, restoredBox.bgOpacityPercent)
        assertEquals(SubtitleBgPreset.TRANSLUCENT, restoredBox.bgPreset)

        // Reset restores defaults cleanly
        repo.resetSubtitlePlacementAndOpacity()
        val resetState = repo.appearance.first()
        assertTrue(resetState.isDefaultPlacementAndOpacity)
    }

    @Test
    fun subtitlePositionPanelUi_supportsNineZonesNudgingAlignDualOpacityAndReset() {
        var dismissed = false

        composeTestRule.setContent {
            CineStreamTheme {
                var appearance by remember { mutableStateOf(SubtitleAppearance()) }
                SubtitlePositionPanel(
                    appearance = appearance,
                    isTv = true,
                    onSelectPreset = { preset ->
                        appearance = appearance.copy(
                            positionPreset = preset,
                            horizontalAlign = preset.align,
                            xPercent = preset.xPercent,
                            yPercent = preset.yPercent
                        )
                    },
                    onUpdateXY = { x, y ->
                        appearance = appearance.copy(
                            xPercent = x,
                            yPercent = y,
                            positionPreset = SubtitlePositionPreset.matchPresetOrCustom(
                                x,
                                y,
                                appearance.horizontalAlign
                            )
                        )
                    },
                    onSelectAlign = { align ->
                        appearance = appearance.copy(
                            horizontalAlign = align,
                            positionPreset = SubtitlePositionPreset.matchPresetOrCustom(
                                appearance.xPercent,
                                appearance.yPercent,
                                align
                            )
                        )
                    },
                    onUpdateTextOpacity = { pct ->
                        appearance = appearance.copy(textOpacityPercent = pct)
                    },
                    onUpdateBgOpacity = { pct ->
                        appearance = appearance.copy(bgOpacityPercent = pct)
                    },
                    onReset = { appearance = SubtitleAppearance() },
                    onDismiss = { dismissed = true }
                )
            }
        }

        composeTestRule.onNodeWithTag("subtitle_position_panel").assertIsDisplayed()
        composeTestRule.onNodeWithTag("subtitle_position_telemetry_badge")
            .assertTextContains("Bottom-Center", substring = true)

        // Select Top-Left zone
        composeTestRule.onNodeWithTag("subtitle_pos_preset_top_left").performClick()
        composeTestRule.onNodeWithTag("subtitle_x_value").assertTextContains("X 8%")
        composeTestRule.onNodeWithTag("subtitle_y_value").assertTextContains("Y 10%")

        // Nudge right (+2%) and down (+2%) -> Custom (10%, 12%)
        composeTestRule.onNodeWithTag("subtitle_nudge_right").performScrollTo().performClick()
        composeTestRule.onNodeWithTag("subtitle_nudge_down").performScrollTo().performClick()
        composeTestRule.onNodeWithTag("subtitle_x_value").assertTextContains("X 10%")
        composeTestRule.onNodeWithTag("subtitle_y_value").assertTextContains("Y 12%")

        // Toggle Right alignment
        composeTestRule.onNodeWithTag("subtitle_align_right").performScrollTo().performClick()
        composeTestRule.onNodeWithTag("subtitle_position_telemetry_badge")
            .assertTextContains("Custom (Right)", substring = true)

        // Adjust Text Opacity (-10% -> 90%) and Box Opacity (-10% -> 60%) independently
        composeTestRule.onNodeWithTag("subtitle_text_opacity_minus").performScrollTo().performClick()
        composeTestRule.onNodeWithTag("subtitle_text_opacity_value").assertTextContains("90%")

        composeTestRule.onNodeWithTag("subtitle_bg_opacity_minus").performScrollTo().performClick()
        composeTestRule.onNodeWithTag("subtitle_bg_opacity_value").assertTextContains("60%")

        // Reset returns to Bottom-Center 100% / 70%
        composeTestRule.onNodeWithTag("subtitle_position_reset_button").performClick()
        composeTestRule.onNodeWithTag("subtitle_x_value").assertTextContains("X 50%")
        composeTestRule.onNodeWithTag("subtitle_y_value").assertTextContains("Y 90%")
        composeTestRule.onNodeWithTag("subtitle_text_opacity_value").assertTextContains("100%")
        composeTestRule.onNodeWithTag("subtitle_bg_opacity_value").assertTextContains("70%")

        // Done dismisses cleanly
        composeTestRule.onNodeWithTag("subtitle_position_done_button").performClick()
        assertTrue(dismissed)
    }

    @Test
    fun audioQualitySheet_exposesPositionOpacityShortcutAndVersionV46() {
        var openedLiveBar = false
        composeTestRule.setContent {
            CineStreamTheme {
                AudioQualitySheetContent(
                    audioTracks = emptyList(),
                    videoTracks = emptyList(),
                    videoHeight = 1080,
                    hasCustomSubtitlePlacement = true,
                    onSelectAudioTrack = {},
                    onSelectVideoTrack = {},
                    onOpenSubtitlePositionBar = { openedLiveBar = true },
                    onOpenMoreSettings = {},
                    onDismiss = {}
                )
            }
        }

        composeTestRule.onNodeWithTag("audio_quality_subtitle_position_button")
            .performScrollTo()
            .assertIsDisplayed()
            .performClick()
        assertTrue(openedLiveBar)

        assertEquals(57, BuildConfig.VERSION_CODE)
        assertEquals("1.57", BuildConfig.VERSION_NAME)
    }
}
