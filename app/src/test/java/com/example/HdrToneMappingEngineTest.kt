package com.example

import androidx.media3.common.C
import androidx.media3.common.ColorInfo
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import com.example.player.DisplayHdrProfile
import com.example.player.FrameDropDiagnosis
import com.example.player.FrameDropSnapshot
import com.example.player.GpuShaderQualityTier
import com.example.player.HdrColorMathReference
import com.example.player.HdrFormatClassifier
import com.example.player.HdrToneMapGlEffect
import com.example.player.HdrToneMapShaders
import com.example.player.HdrToneMappingMode
import com.example.player.HdrToneMappingPipeline
import com.example.player.HdrToneMappingPolicy
import com.example.player.HdrToneMappingState
import com.example.player.HevcBitstreamHdrInspector
import com.example.player.VideoDynamicRange
import com.example.player.WeakGpuToneMapGuard
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class HdrToneMappingEngineTest {

    private val sdrDisplayApi28 = DisplayHdrProfile(
        supportsDolbyVision = false,
        supportsHdr10 = false,
        supportsHlg = false,
        hasDolbyVisionHardwareDecoder = false,
        supportsCodecSdrToneMapping = false,
        apiLevel = 28
    )

    private val sdrDisplayApi33 = DisplayHdrProfile(
        supportsDolbyVision = false,
        supportsHdr10 = false,
        supportsHlg = false,
        hasDolbyVisionHardwareDecoder = false,
        supportsCodecSdrToneMapping = true,
        apiLevel = 33
    )

    private val hdr10OnlyDisplayApi33 = DisplayHdrProfile(
        supportsDolbyVision = false,
        supportsHdr10 = true,
        supportsHlg = true,
        hasDolbyVisionHardwareDecoder = false,
        supportsCodecSdrToneMapping = true,
        apiLevel = 33
    )

    private val fullDvDisplayApi34 = DisplayHdrProfile(
        supportsDolbyVision = true,
        supportsHdr10 = true,
        supportsHlg = true,
        hasDolbyVisionHardwareDecoder = true,
        supportsCodecSdrToneMapping = true,
        apiLevel = 34
    )

    @Test
    fun classifierDistinguishesDolbyVisionProfile5FromProfile7And8() {
        assertEquals(
            VideoDynamicRange.DOLBY_VISION_P5,
            HdrFormatClassifier.classify(MimeTypes.VIDEO_DOLBY_VISION, "dvhe.05.06")
        )
        assertEquals(
            VideoDynamicRange.DOLBY_VISION_P5,
            HdrFormatClassifier.classify(MimeTypes.VIDEO_DOLBY_VISION, "dvh1.05.09")
        )
        assertEquals(
            VideoDynamicRange.DOLBY_VISION_COMPAT,
            HdrFormatClassifier.classify(MimeTypes.VIDEO_DOLBY_VISION, "dvhe.08.06", C.COLOR_TRANSFER_ST2084)
        )
        assertEquals(
            VideoDynamicRange.DOLBY_VISION_COMPAT,
            HdrFormatClassifier.classify(MimeTypes.VIDEO_DOLBY_VISION, "dvhe.07.06", C.COLOR_TRANSFER_ST2084)
        )
        assertEquals(
            VideoDynamicRange.HDR10,
            HdrFormatClassifier.classify(MimeTypes.VIDEO_H265, "hev1.2.4.L150.B0", C.COLOR_TRANSFER_ST2084, C.COLOR_SPACE_BT2020, 10)
        )
        assertEquals(
            VideoDynamicRange.HLG,
            HdrFormatClassifier.classify(MimeTypes.VIDEO_H265, "hvc1.2.4.L150.B0", C.COLOR_TRANSFER_HLG, C.COLOR_SPACE_BT2020, 10)
        )
        assertEquals(
            VideoDynamicRange.SDR,
            HdrFormatClassifier.classify(MimeTypes.VIDEO_H264, "avc1.640028", C.COLOR_TRANSFER_SDR, C.COLOR_SPACE_BT709, 8)
        )
    }

    @Test
    fun classifierDetectsStrippedDvP5FingerprintContainerPriorityHevcRpuAndMediaHints() {
        // 1. Container Format preserves video/dolby-vision even when fallback decoder Format says plain video/hevc
        val containerDvFmt = Format.Builder()
            .setSampleMimeType(MimeTypes.VIDEO_DOLBY_VISION)
            .setCodecs("dvhe.05.06")
            .build()
        val strippedDecoderFmt = Format.Builder()
            .setSampleMimeType(MimeTypes.VIDEO_H265)
            .build()
        val det1 = HdrFormatClassifier.classifyDetailed(format = containerDvFmt, fallbackFormat = strippedDecoderFmt)
        assertEquals(VideoDynamicRange.DOLBY_VISION_P5, det1.range)
        assertEquals("Container DV P5", det1.source)

        // 2. Stripped MKV DV Profile 5 fingerprint: HEVC 10-bit + Full Range + Unspecified transfer
        val strippedDvP5Fmt = Format.Builder()
            .setSampleMimeType(MimeTypes.VIDEO_H265)
            .setColorInfo(
                ColorInfo.Builder()
                    .setColorRange(C.COLOR_RANGE_FULL)
                    .setLumaBitdepth(10)
                    .build()
            )
            .build()
        val det2 = HdrFormatClassifier.classifyDetailed(format = strippedDvP5Fmt)
        assertEquals(VideoDynamicRange.DOLBY_VISION_P5, det2.range)
        assertEquals("HEVC 10b Full-Range DV", det2.source)

        // 3. HEVC hvcC with Dolby Vision RPU NAL unit (type 62)
        val hvccWithDvRpu = ByteArray(28).apply {
            this[0] = 1 // configurationVersion
            this[1] = 2 // general_profile_idc = Main 10
            this[22] = 1 // numOfArrays = 1
            this[23] = 62 // NAL unit type 62 = Dolby Vision RPU
            this[24] = 0; this[25] = 1 // numNalus = 1
            this[26] = 0; this[27] = 0 // nalLen = 0
        }
        val signals = HevcBitstreamHdrInspector.inspect(listOf(hvccWithDvRpu))
        assertTrue(signals.isMain10)
        assertTrue(signals.hasDolbyVisionRpuNal)
        val rpuFmt = Format.Builder()
            .setSampleMimeType(MimeTypes.VIDEO_H265)
            .setInitializationData(listOf(hvccWithDvRpu))
            .build()
        val det3 = HdrFormatClassifier.classifyDetailed(format = rpuFmt)
        assertEquals(VideoDynamicRange.DOLBY_VISION_P5, det3.range)

        // 4. Safe filename / URL / title heuristics (zero false positives on normal words)
        assertEquals(
            VideoDynamicRange.DOLBY_VISION_P5,
            HdrFormatClassifier.classifyFromMediaHint("Dune.Part.Two.2024.2160p.WEB-DL.DV.DDP5.1.H.265.mkv")
        )
        assertEquals(
            VideoDynamicRange.DOLBY_VISION_P5,
            HdrFormatClassifier.classifyFromMediaHint("Severance S02E01 Dolby Vision 4K")
        )
        assertEquals(
            VideoDynamicRange.DOLBY_VISION_COMPAT,
            HdrFormatClassifier.classifyFromMediaHint("Avatar.2022.2160p.UHD.BluRay.DV.HDR10.Remux.mkv")
        )
        assertEquals(
            VideoDynamicRange.HDR10,
            HdrFormatClassifier.classifyFromMediaHint("Oppenheimer.2023.2160p.HDR10.HEVC.mkv")
        )
        assertEquals(
            VideoDynamicRange.HLG,
            HdrFormatClassifier.classifyFromMediaHint("Planet.Earth.2160p.HLG.HEVC.mp4")
        )
        assertEquals(
            VideoDynamicRange.SDR,
            HdrFormatClassifier.classifyFromMediaHint("The.Grand.Adventure.DVD.Rip.1080p.mp4")
        )
    }

    @Test
    fun autoModeEngagesDvProfile5GpuFixOnNonDvDisplaysAndPassthroughOnNativeDv() {
        assertEquals(
            HdrToneMappingPipeline.GL_SHADER_DV_P5_FULL,
            HdrToneMappingPolicy.resolvePipeline(
                mode = HdrToneMappingMode.AUTO,
                streamRange = VideoDynamicRange.DOLBY_VISION_P5,
                display = sdrDisplayApi28
            )
        )
        assertEquals(
            HdrToneMappingPipeline.GL_SHADER_DV_P5_FULL,
            HdrToneMappingPolicy.resolvePipeline(
                mode = HdrToneMappingMode.AUTO,
                streamRange = VideoDynamicRange.DOLBY_VISION_P5,
                display = hdr10OnlyDisplayApi33
            )
        )
        assertEquals(
            HdrToneMappingPipeline.ADAPTIVE_SDR_TRACK,
            HdrToneMappingPolicy.resolvePipeline(
                mode = HdrToneMappingMode.AUTO,
                streamRange = VideoDynamicRange.DOLBY_VISION_P5,
                display = sdrDisplayApi28,
                hasAdaptiveSdrAlternative = true
            )
        )
        assertEquals(
            HdrToneMappingPipeline.PASSTHROUGH,
            HdrToneMappingPolicy.resolvePipeline(
                mode = HdrToneMappingMode.AUTO,
                streamRange = VideoDynamicRange.DOLBY_VISION_P5,
                display = fullDvDisplayApi34
            )
        )
    }

    @Test
    fun autoModeUsesHardwareCodecToneMapOnApi31PlusAndFallsBackToGpuWhenSoCIgnoresIt() {
        assertEquals(
            HdrToneMappingPipeline.GL_SHADER_HDR10_FULL,
            HdrToneMappingPolicy.resolvePipeline(
                mode = HdrToneMappingMode.AUTO,
                streamRange = VideoDynamicRange.HDR10,
                display = sdrDisplayApi28
            )
        )
        assertEquals(
            HdrToneMappingPipeline.GL_SHADER_HLG_FULL,
            HdrToneMappingPolicy.resolvePipeline(
                mode = HdrToneMappingMode.AUTO,
                streamRange = VideoDynamicRange.HLG,
                display = sdrDisplayApi28
            )
        )
        assertEquals(
            HdrToneMappingPipeline.MEDIACODEC_HW_TONEMAP,
            HdrToneMappingPolicy.resolvePipeline(
                mode = HdrToneMappingMode.AUTO,
                streamRange = VideoDynamicRange.HDR10,
                display = sdrDisplayApi33
            )
        )
        // If Android 12+ SoC silently ignored KEY_COLOR_TRANSFER_REQUEST, auto-fallback to GPU shader!
        assertEquals(
            HdrToneMappingPipeline.GL_SHADER_HDR10_FULL,
            HdrToneMappingPolicy.resolvePipeline(
                mode = HdrToneMappingMode.AUTO,
                streamRange = VideoDynamicRange.HDR10,
                display = sdrDisplayApi33,
                hardwareCodecToneMapFailed = true
            )
        )
        assertEquals(
            HdrToneMappingPipeline.MEDIACODEC_HW_TONEMAP,
            HdrToneMappingPolicy.resolvePipeline(
                mode = HdrToneMappingMode.AUTO,
                streamRange = VideoDynamicRange.DOLBY_VISION_COMPAT,
                display = sdrDisplayApi33
            )
        )
        assertEquals(
            HdrToneMappingPipeline.PASSTHROUGH,
            HdrToneMappingPolicy.resolvePipeline(
                mode = HdrToneMappingMode.AUTO,
                streamRange = VideoDynamicRange.DOLBY_VISION_COMPAT,
                display = hdr10OnlyDisplayApi33
            )
        )
    }

    @Test
    fun manualOverrideModesForceGpuShadersEvenWhenStreamMetadataSaysSdrOrDisplayLies() {
        // Manual DV Fix ALWAYS forces GPU DV Profile 5 purple/green shader even on untagged SDR metadata!
        assertEquals(
            HdrToneMappingPipeline.GL_SHADER_DV_P5_FULL,
            HdrToneMappingPolicy.resolvePipeline(
                mode = HdrToneMappingMode.DV_FIX_ONLY,
                streamRange = VideoDynamicRange.SDR,
                display = fullDvDisplayApi34
            )
        )
        assertEquals(
            HdrToneMappingPipeline.GL_SHADER_DV_P5_FULL,
            HdrToneMappingPolicy.resolvePipeline(
                mode = HdrToneMappingMode.DV_FIX_ONLY,
                streamRange = VideoDynamicRange.HDR10,
                display = sdrDisplayApi28
            )
        )
        // Manual Force SDR ALWAYS uses guaranteed GPU shaders (never optional OEM HW tone-map)
        assertEquals(
            HdrToneMappingPipeline.GL_SHADER_DV_P5_FULL,
            HdrToneMappingPolicy.resolvePipeline(
                mode = HdrToneMappingMode.FORCE_SDR,
                streamRange = VideoDynamicRange.DOLBY_VISION_P5,
                display = fullDvDisplayApi34
            )
        )
        assertEquals(
            HdrToneMappingPipeline.GL_SHADER_HDR10_FULL,
            HdrToneMappingPolicy.resolvePipeline(
                mode = HdrToneMappingMode.FORCE_SDR,
                streamRange = VideoDynamicRange.HDR10,
                display = fullDvDisplayApi34
            )
        )
        assertEquals(
            HdrToneMappingPipeline.GL_SHADER_HDR10_FULL,
            HdrToneMappingPolicy.resolvePipeline(
                mode = HdrToneMappingMode.FORCE_SDR,
                streamRange = VideoDynamicRange.SDR,
                display = fullDvDisplayApi34
            )
        )
        assertEquals(
            HdrToneMappingPipeline.GL_SHADER_HLG_FULL,
            HdrToneMappingPolicy.resolvePipeline(
                mode = HdrToneMappingMode.FORCE_SDR,
                streamRange = VideoDynamicRange.HLG,
                display = fullDvDisplayApi34
            )
        )
        // OFF always passes through
        assertEquals(
            HdrToneMappingPipeline.PASSTHROUGH,
            HdrToneMappingPolicy.resolvePipeline(
                mode = HdrToneMappingMode.OFF,
                streamRange = VideoDynamicRange.DOLBY_VISION_P5,
                display = sdrDisplayApi28
            )
        )
    }

    @Test
    fun weakGpuGuardStepsDownFullToFastToDisabledAndIgnoresSeekBursts() {
        val guard = WeakGpuToneMapGuard(highDropThresholdPerSec = 8.0f, consecutiveWindowsToStepDown = 3)
        assertEquals(GpuShaderQualityTier.FULL, guard.currentTier)

        val seekBurst = FrameDropSnapshot(liveDropsPerSec = 15.0f, diagnosis = FrameDropDiagnosis.SEEK_BURST)
        repeat(5) {
            assertNull(guard.evaluateFrameDrops(seekBurst, isPlayingSteady = true, isGpuShaderActive = true))
        }
        assertEquals(GpuShaderQualityTier.FULL, guard.currentTier)

        val highDrop = FrameDropSnapshot(liveDropsPerSec = 10.5f, diagnosis = FrameDropDiagnosis.STREAM_PTS_OR_RESYNC)
        assertNull(guard.evaluateFrameDrops(highDrop, isPlayingSteady = true, isGpuShaderActive = true))
        assertNull(guard.evaluateFrameDrops(highDrop, isPlayingSteady = true, isGpuShaderActive = true))
        val step1 = guard.evaluateFrameDrops(highDrop, isPlayingSteady = true, isGpuShaderActive = true)
        assertNotNull(step1)
        assertEquals(GpuShaderQualityTier.FAST, step1!!.newTier)
        assertEquals(GpuShaderQualityTier.FAST, guard.currentTier)

        assertEquals(
            HdrToneMappingPipeline.GL_SHADER_DV_P5_FAST,
            HdrToneMappingPolicy.resolvePipeline(
                mode = HdrToneMappingMode.AUTO,
                streamRange = VideoDynamicRange.DOLBY_VISION_P5,
                display = sdrDisplayApi28,
                gpuTier = guard.currentTier
            )
        )

        assertNull(guard.evaluateFrameDrops(highDrop, isPlayingSteady = true, isGpuShaderActive = true))
        assertNull(guard.evaluateFrameDrops(highDrop, isPlayingSteady = true, isGpuShaderActive = true))
        val step2 = guard.evaluateFrameDrops(highDrop, isPlayingSteady = true, isGpuShaderActive = true)
        assertNotNull(step2)
        assertEquals(GpuShaderQualityTier.DISABLED, step2!!.newTier)

        guard.reset()
        assertEquals(GpuShaderQualityTier.FULL, guard.currentTier)

        val glErr = guard.recordGlFailure()
        assertNotNull(glErr)
        assertEquals(GpuShaderQualityTier.DISABLED, guard.currentTier)
    }

    @Test
    fun dvProfile5MathEliminatesPurpleGreenInversionOnRedBlueSkinAndWhite() {
        val brokenWhite = HdrColorMathReference.simulateBrokenDvProfile5SurfaceRgb(0.05, 0.05, 0.05)
        val fixedWhite = HdrColorMathReference.dvProfile5BrokenRgbToSdr(brokenWhite)
        assertTrue("White should be bright SDR", fixedWhite.r > 0.5)
        assertTrue("White R≈G", abs(fixedWhite.r - fixedWhite.g) < 0.02)
        assertTrue("White G≈B", abs(fixedWhite.g - fixedWhite.b) < 0.02)

        val brokenRed = HdrColorMathReference.simulateBrokenDvProfile5SurfaceRgb(0.05, 0.002, 0.002)
        assertTrue("Confirm simulated raw DV P5 red looks magenta/blue-heavy", brokenRed.b > brokenRed.r)
        val fixedRed = HdrColorMathReference.dvProfile5BrokenRgbToSdr(brokenRed)
        assertTrue("Fixed red must have R >> G and R >> B: $fixedRed", fixedRed.r > fixedRed.g + 0.3 && fixedRed.r > fixedRed.b + 0.3)

        val brokenBlue = HdrColorMathReference.simulateBrokenDvProfile5SurfaceRgb(0.002, 0.002, 0.05)
        assertTrue("Confirm simulated raw DV P5 blue looks green-heavy", brokenBlue.g > brokenBlue.b)
        val fixedBlue = HdrColorMathReference.dvProfile5BrokenRgbToSdr(brokenBlue)
        assertTrue("Fixed blue must have B >> R and B >> G: $fixedBlue", fixedBlue.b > fixedBlue.r + 0.3 && fixedBlue.b > fixedBlue.g + 0.3)

        val brokenSkin = HdrColorMathReference.simulateBrokenDvProfile5SurfaceRgb(0.04, 0.018, 0.010)
        assertTrue("Confirm simulated raw DV P5 skin looks purple", brokenSkin.b > brokenSkin.r)
        val fixedSkin = HdrColorMathReference.dvProfile5BrokenRgbToSdr(brokenSkin)
        assertTrue("Fixed skin must be warm R > G > B: $fixedSkin", fixedSkin.r > fixedSkin.g && fixedSkin.g > fixedSkin.b)
    }

    @Test
    fun hdr10PqAndHlgToneMappingStayWithinValidSdrBoundsAndPreserveHueOrder() {
        val hdr10Warm = HdrColorMathReference.hdr10PqToSdr(HdrColorMathReference.Rgb(0.62, 0.45, 0.35))
        assertTrue(hdr10Warm.r in 0.0..1.0 && hdr10Warm.g in 0.0..1.0 && hdr10Warm.b in 0.0..1.0)
        assertTrue("HDR10 warm hue preserved: $hdr10Warm", hdr10Warm.r > hdr10Warm.g && hdr10Warm.g > hdr10Warm.b)

        val hlgGreen = HdrColorMathReference.hlgToSdr(HdrColorMathReference.Rgb(0.25, 0.72, 0.25))
        assertTrue(hlgGreen.r in 0.0..1.0 && hlgGreen.g in 0.0..1.0 && hlgGreen.b in 0.0..1.0)
        assertTrue("HLG green hue preserved: $hlgGreen", hlgGreen.g > hlgGreen.r && hlgGreen.g > hlgGreen.b)
    }

    @Test
    fun liveUberShaderSupportsAllModesAtomicSwitchingAndGlStatusBadge() {
        val gpuPipelines = listOf(
            HdrToneMappingPipeline.GL_SHADER_DV_P5_FULL,
            HdrToneMappingPipeline.GL_SHADER_DV_P5_FAST,
            HdrToneMappingPipeline.GL_SHADER_HDR10_FULL,
            HdrToneMappingPipeline.GL_SHADER_HDR10_FAST,
            HdrToneMappingPipeline.GL_SHADER_HLG_FULL,
            HdrToneMappingPipeline.GL_SHADER_HLG_FAST
        )
        assertTrue(HdrToneMapShaders.VERTEX_SHADER.contains("aFramePosition"))
        assertTrue(HdrToneMapShaders.FRAGMENT_LIVE_UBER.contains("uniform int uMode"))
        assertTrue(HdrToneMapShaders.FRAGMENT_LIVE_UBER.contains("uniform int uMatrixMode"))
        assertTrue(HdrToneMapShaders.FRAGMENT_LIVE_UBER.contains("uTexSampler"))
        assertTrue(HdrToneMapShaders.FRAGMENT_LIVE_UBER.contains("gl_FragColor"))

        val effect = HdrToneMapGlEffect(HdrToneMappingPipeline.PASSTHROUGH)
        assertFalse("Live uber effect stays attached for instant uniform switching", effect.isNoOp(1920, 1080))
        assertEquals(HdrToneMapShaders.MODE_PASSTHROUGH, HdrToneMapShaders.modeIdFor(effect.pipeline))

        for ((idx, p) in gpuPipelines.withIndex()) {
            assertTrue(p.usesGpuShader)
            effect.setPipeline(p)
            assertEquals(p, effect.pipeline)
            assertEquals(idx + 1, HdrToneMapShaders.modeIdFor(p))
        }

        val activeState = HdrToneMappingState(
            mode = HdrToneMappingMode.AUTO,
            detectedDynamicRange = VideoDynamicRange.DOLBY_VISION_P5,
            displayProfile = sdrDisplayApi28,
            activePipeline = HdrToneMappingPipeline.GL_SHADER_DV_P5_FULL,
            isVideoSinkActive = true
        )
        assertTrue(activeState.isColorFixActive)
        assertEquals("DV P5 (IPTPQc2) → GPU SDR [GL ON]", activeState.statsSummary())
        assertFalse(HdrToneMappingState().isColorFixActive)
    }
}
