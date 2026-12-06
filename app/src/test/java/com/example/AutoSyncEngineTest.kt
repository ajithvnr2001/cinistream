package com.example

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor.AudioFormat
import androidx.media3.common.util.UnstableApi
import androidx.media3.decoder.DecoderInputBuffer
import androidx.media3.exoplayer.FormatHolder
import androidx.media3.exoplayer.source.SampleStream
import com.example.player.AudioOutputRoute
import com.example.player.AutoSyncAlertPolicy
import com.example.player.AutoSyncEngine
import com.example.player.AutoSyncSnapshot
import com.example.player.AutoSyncStatus
import com.example.player.FpsDriftKind
import com.example.player.MkvSyncAuditResult
import com.example.player.MkvSyncInspector
import com.example.player.MkvTrackKind
import com.example.player.MkvTrackTimingInfo
import com.example.player.SpeechSubtitleCorrelationResult
import com.example.player.SpeechVadAudioProcessor
import com.example.player.SubtitleOffsetSampleStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AutoSyncEngineTest {

    @Test
    fun mkvSyncInspectorDetectsGoneBabyGone24Vs23976AndTrackDurationMismatch() {
        // Exact track profile observed from Gone.Baby.Gone.2007.mkv via ffprobe
        val videoDurMs = MkvSyncInspector.parseTagDurationMs("01:53:45.709000000")
        val hindiDurMs = MkvSyncInspector.parseTagDurationMs("01:53:57.728000000")
        val engDurMs = MkvSyncInspector.parseTagDurationMs("01:53:51.467000000")

        val audit = MkvSyncInspector.evaluateTrackTimings(
            containerDurationMs = hindiDurMs,
            tracks = listOf(
                MkvTrackTimingInfo(
                    trackNumber = 1,
                    trackUid = 1001L,
                    kind = MkvTrackKind.VIDEO,
                    codecId = "V_MPEGH/ISO/HEVC",
                    defaultDurationNs = 41_666_667L, // Exact 24.000 fps
                    tagDurationMs = videoDurMs,
                    numberOfFrames = 163_817L
                ),
                MkvTrackTimingInfo(
                    trackNumber = 2,
                    trackUid = 1002L,
                    kind = MkvTrackKind.AUDIO,
                    codecId = "A_EAC3",
                    language = "hin",
                    name = "Org NF Hindi DDP 5.1 ~640Kbps",
                    tagDurationMs = hindiDurMs
                ),
                MkvTrackTimingInfo(
                    trackNumber = 3,
                    trackUid = 1003L,
                    kind = MkvTrackKind.AUDIO,
                    codecId = "A_AAC",
                    language = "eng",
                    name = "English AAC 5.1",
                    tagDurationMs = engDurMs
                )
            )
        )

        assertTrue(audit.isMatroska)
        assertTrue(audit.hasSyncWarning)
        assertEquals(FpsDriftKind.FILM_24_VS_23976, audit.fpsDriftKind)
        assertEquals(2, audit.audioDeltas.size)
        assertTrue("Hindi delta should be ~+12s", abs(audit.maxAudioVideoDurationDeltaMs - 12_019L) < 50L)
        // At 30 minutes (1,800,000 ms), 24.000 vs 23.976 drift is -1,800 ms
        assertEquals(-1_800L, audit.estimatedProgressiveDriftMsAt(1_800_000L))
        assertTrue(audit.summary.contains("24.00 fps"))
        assertTrue(audit.summary.contains("HIN +12.0s"))
        assertTrue(audit.summary.contains("ENG +5.8s"))
    }

    @Test
    fun mkvSyncInspectorParsesRawBinaryEbmlHeadAndTailTags() {
        val head = buildSyntheticMkvHead(
            videoUid = 111L,
            audioUid = 222L,
            videoDefaultDurationNs = 41_666_667L, // 24.000 fps
            audioLanguage = "eng"
        )
        val tail = buildSyntheticMkvTailTags(
            mapOf(
                111L to ("01:53:45.709000000" to "163817"),
                222L to ("01:53:51.467000000" to "320225")
            )
        )

        val audit = MkvSyncInspector.parseFromChunks(headBytes = head, tailBytes = tail)
        assertTrue("Should identify EBML Matroska header", audit.isMatroska)
        assertNotNull("Should parse video track", audit.videoTrack)
        assertEquals(1, audit.audioTracks.size)
        assertEquals("eng", audit.audioTracks.first().language)
        assertEquals(FpsDriftKind.FILM_24_VS_23976, audit.fpsDriftKind)
        assertTrue(audit.hasSyncWarning)
    }

    @Test
    fun speechToSubtitleCrossCorrelationDetectsZeroPositiveAndNegativeOffsetsAccurately() {
        // Build a 40-second dialogue track (800 bins @ 50ms) with 8 distinct speech bursts
        val n = 800
        val speechBursts = listOf(
            40..85, 115..150, 195..245, 290..330,
            385..430, 480..520, 580..630, 680..725
        )
        val speechEnergy = FloatArray(n) { 0.005f }
        for (range in speechBursts) {
            for (i in range) {
                speechEnergy[i] = 0.28f + 0.05f * sin(i.toDouble()).toFloat()
            }
        }

        fun buildShiftedSubtitles(shiftBins: Int): FloatArray {
            val sub = FloatArray(n) { 0f }
            for (range in speechBursts) {
                for (i in range) {
                    val idx = i + shiftBins
                    if (idx in 0 until n) sub[idx] = 1f
                }
            }
            return sub
        }

        // Case 1: Perfectly in sync (0 ms)
        val resZero = AutoSyncEngine.computeSpeechToSubtitleCorrelation(
            speechEnergyBins = speechEnergy,
            subtitleActivityBins = buildShiftedSubtitles(0),
            cueTransitions = speechBursts.size
        )
        assertTrue("Zero-offset dialogue must be reliable", resZero.isReliable)
        assertTrue("Expected ~0ms lag, got ${resZero.detectedLagMs}", abs(resZero.detectedLagMs) <= 100L)
        assertTrue("Expected high confidence >= 70, got ${resZero.confidencePercent}", resZero.confidencePercent >= 70)

        // Case 2: Subtitles LATE by +1,850 ms (+37 bins)
        val resLate = AutoSyncEngine.computeSpeechToSubtitleCorrelation(
            speechEnergyBins = speechEnergy,
            subtitleActivityBins = buildShiftedSubtitles(37),
            cueTransitions = speechBursts.size
        )
        assertTrue("Late subtitles must be detected reliably", resLate.isReliable)
        assertTrue(
            "Expected ~+1850ms lag, got ${resLate.detectedLagMs}",
            abs(resLate.detectedLagMs - 1_850L) <= 100L
        )

        // Case 3: Subtitles EARLY by -2,400 ms (-48 bins)
        val resEarly = AutoSyncEngine.computeSpeechToSubtitleCorrelation(
            speechEnergyBins = speechEnergy,
            subtitleActivityBins = buildShiftedSubtitles(-48),
            cueTransitions = speechBursts.size
        )
        assertTrue("Early subtitles must be detected reliably", resEarly.isReliable)
        assertTrue(
            "Expected ~-2400ms lag, got ${resEarly.detectedLagMs}",
            abs(resEarly.detectedLagMs - (-2_400L)) <= 100L
        )

        // Case 4: Silence never triggers false positive
        val resSilent = AutoSyncEngine.computeSpeechToSubtitleCorrelation(
            speechEnergyBins = FloatArray(n) { 0f },
            subtitleActivityBins = buildShiftedSubtitles(20),
            cueTransitions = speechBursts.size
        )
        assertFalse("Silent audio must never report a reliable offset", resSilent.isReliable)
    }

    @Test
    fun autoSyncEngineSynthesizesDriftSuggestionsForAudioAndSubtitles() {
        val engine = AutoSyncEngine()
        engine.setAudioOutputRoute(AudioOutputRoute.BLUETOOTH_A2DP)

        // Feed 32 seconds of dialogue where subtitles arrive +1,200 ms LATE relative to speech
        val bursts = listOf(2_000L..4_200L, 6_000L..8_000L, 10_500L..12_800L, 15_000L..17_200L, 19_500L..21_800L, 24_000L..26_500L)
        for (tMs in 0L until 32_000L step 50L) {
            val isSpeaking = bursts.any { tMs in it }
            val isSubShowing = bursts.any { (tMs - 1_200L) in it }
            engine.recordSubtitleCueState(tMs, isSubShowing)
            engine.recordSpeechEnergy(tMs, if (isSpeaking) 0.30f else 0.004f)
        }

        val snap = engine.analyzeAndSnapshot(
            isPcmObserving = true,
            currentAudioDelayMs = 0L,
            currentSubtitleOffsetMs = 0L,
            currentPositionMs = 32_000L,
            nowMs = 1_000L
        )

        assertEquals(AutoSyncStatus.DRIFT_DETECTED, snap.status)
        assertNotNull(snap.suggestedSubtitleShiftMs)
        assertNotNull(snap.suggestedAudioDelayMs)
        // Subtitles late by +1200ms -> fix subtitles by -1200ms OR delay audio by +1200ms
        assertTrue(
            "Suggested subtitle shift should be ~-1200ms, got ${snap.suggestedSubtitleShiftMs}",
            abs((snap.suggestedSubtitleShiftMs ?: 0L) - (-1_200L)) <= 150L
        )
        assertTrue(
            "Suggested audio delay should be ~+1200ms, got ${snap.suggestedAudioDelayMs}",
            abs((snap.suggestedAudioDelayMs ?: 0L) - 1_200L) <= 150L
        )
        assertEquals(AudioOutputRoute.BLUETOOTH_A2DP, snap.audioOutputRoute)
    }

    @Test
    @OptIn(UnstableApi::class)
    fun speechVadAudioProcessorMeasuresPcmWithoutModifyingSamplesAndBypassesBitstream() {
        val observedEnergies = mutableListOf<Pair<Long, Float>>()
        var fakePosMs = 5_000L
        val processor = SpeechVadAudioProcessor(
            playbackPositionMsProvider = { fakePosMs },
            onSpeechFrameEnergy = { pos, e -> observedEnergies.add(pos to e) }
        )

        // 1. Bitstream passthrough (E-AC-3) must be cleanly bypassed
        val passthroughFormat = processor.configure(AudioFormat(48_000, 6, C.ENCODING_E_AC3))
        assertEquals(AudioFormat.NOT_SET, passthroughFormat)
        assertFalse(processor.isObservingPcm)

        // 2. Stereo 16-bit PCM must pass through bit-for-bit identical while emitting 50ms energy
        val pcmFormat = processor.configure(AudioFormat(48_000, 2, C.ENCODING_PCM_16BIT))
        assertEquals(C.ENCODING_PCM_16BIT, pcmFormat.encoding)
        assertTrue(processor.isObservingPcm)
        processor.flush()
        processor.captureEnabled = true

        // 100 ms of 1 kHz stereo 16-bit PCM sine wave (4,800 frames = 19,200 bytes)
        val frames = 4_800
        val inputBytes = ByteArray(frames * 4)
        val inBuf = ByteBuffer.wrap(inputBytes).order(ByteOrder.nativeOrder())
        for (i in 0 until frames) {
            val sample = (sin(2.0 * PI * 1000.0 * i / 48_000.0) * 16_000.0).toInt().toShort()
            inBuf.putShort(sample)
            inBuf.putShort(sample)
        }
        inBuf.flip()

        processor.queueInput(inBuf)
        val outBuf = processor.output
        assertEquals("Output PCM byte count must match input", inputBytes.size, outBuf.remaining())
        val outBytes = ByteArray(outBuf.remaining())
        outBuf.get(outBytes)
        assertTrue("PCM samples must remain bit-for-bit unmodified", inputBytes.contentEquals(outBytes))
        assertTrue("Should emit at least 2 50ms speech energy frames", observedEnergies.size >= 2)
        assertTrue("1 kHz tone energy must be > 0", observedEnergies.all { it.second > 0.01f })
    }

    @Test
    @OptIn(UnstableApi::class)
    fun subtitleOffsetSampleStreamShiftsEmbeddedCuesBidirectionally() {
        val rawPtsQueue = ArrayDeque(listOf(500_000L, 2_000_000L, 4_500_000L))
        val fakeDelegate = object : SampleStream {
            override fun isReady(): Boolean = true
            override fun maybeThrowError() = Unit
            override fun readData(
                formatHolder: FormatHolder,
                buffer: DecoderInputBuffer,
                readFlags: Int
            ): Int {
                val nextPts = rawPtsQueue.removeFirstOrNull() ?: return C.RESULT_NOTHING_READ
                buffer.timeUs = nextPts
                return C.RESULT_BUFFER_READ
            }
            override fun skipData(positionUs: Long): Int = 0
        }

        var delayUs = 1_200_000L // +1.2s
        var firstObservedPts = -1L
        val stream = SubtitleOffsetSampleStream(
            delegate = fakeDelegate,
            subtitleDelayUsProvider = { delayUs },
            onFirstRawPtsUs = { firstObservedPts = it }
        )

        val holder = FormatHolder()
        val buf = DecoderInputBuffer(DecoderInputBuffer.BUFFER_REPLACEMENT_MODE_DISABLED)

        // First cue (500ms) shifted +1200ms -> 1700ms; raw first PTS recorded as 500ms
        assertEquals(C.RESULT_BUFFER_READ, stream.readData(holder, buf, 0))
        assertEquals(1_700_000L, buf.timeUs)
        assertEquals(500_000L, firstObservedPts)

        // Switch to negative shift -2,500ms: cue at 2,000ms (< 0 after shift) is dropped cleanly,
        // and cue at 4,500ms is returned at 2,000ms!
        delayUs = -2_500_000L
        assertEquals(C.RESULT_BUFFER_READ, stream.readData(holder, buf, 0))
        assertEquals(2_000_000L, buf.timeUs)
    }

    @Test
    fun autoSyncAlertPolicySuppressesFalsePositivesUsesStableKeysAndRespectsDisabledToggle() {
        // 1. Normal MKV with 2.2s trailing credits silence (no FPS drift) must NOT warn or show a banner
        val normalMkvAudit = MkvSyncInspector.evaluateTrackTimings(
            containerDurationMs = 6_002_200L,
            tracks = listOf(
                MkvTrackTimingInfo(
                    trackNumber = 1,
                    trackUid = 10L,
                    kind = MkvTrackKind.VIDEO,
                    defaultDurationNs = 41_708_333L, // 23.976 fps
                    tagDurationMs = 6_000_000L
                ),
                MkvTrackTimingInfo(
                    trackNumber = 2,
                    trackUid = 20L,
                    kind = MkvTrackKind.AUDIO,
                    language = "eng",
                    tagDurationMs = 6_002_200L // +2.2s credits tail
                )
            )
        )
        assertFalse("Normal MKV with 2.2s credits tail must not trigger sync warning", normalMkvAudit.hasSyncWarning)
        assertNull(
            AutoSyncAlertPolicy.computeBannerKey(
                snapshot = AutoSyncSnapshot(status = AutoSyncStatus.CONTAINER_WARNING, mkvAudit = normalMkvAudit),
                autoSyncEnabled = true
            )
        )

        // 2. Small subtitle timing jitter (350ms) or moderate confidence (72%) must NOT trigger a floating banner
        val smallJitterSnap = AutoSyncSnapshot(
            status = AutoSyncStatus.DRIFT_DETECTED,
            speechSubtitleResult = SpeechSubtitleCorrelationResult(
                detectedLagMs = 350L,
                confidencePercent = 88,
                correlationR = 0.55f,
                cueCount = 10,
                isReliable = true
            ),
            headline = "Subtitles late by +0.35s (88% conf)"
        )
        assertNull("Small 350ms subtitle lead/trail must not pop up banner", AutoSyncAlertPolicy.computeBannerKey(smallJitterSnap, true))

        val moderateConfSnap = AutoSyncSnapshot(
            status = AutoSyncStatus.DRIFT_DETECTED,
            speechSubtitleResult = SpeechSubtitleCorrelationResult(
                detectedLagMs = 1_200L,
                confidencePercent = 72,
                correlationR = 0.30f,
                cueCount = 6,
                isReliable = true
            ),
            headline = "Subtitles late by +1.20s (72% conf)"
        )
        assertNull("Low/moderate confidence drift must not pop up banner", AutoSyncAlertPolicy.computeBannerKey(moderateConfSnap, true))

        // 3. Real severe drift produces a STABLE key independent of fluctuating confidence% or lag jitter
        val severeTick1 = AutoSyncSnapshot(
            status = AutoSyncStatus.DRIFT_DETECTED,
            speechSubtitleResult = SpeechSubtitleCorrelationResult(
                detectedLagMs = 1_200L,
                confidencePercent = 82,
                correlationR = 0.48f,
                cueCount = 8,
                isReliable = true
            ),
            headline = "Subtitles late by +1.20s (82% conf)"
        )
        val severeTick2 = severeTick1.copy(
            speechSubtitleResult = severeTick1.speechSubtitleResult!!.copy(
                detectedLagMs = 1_250L,
                confidencePercent = 85
            ),
            headline = "Subtitles late by +1.25s (85% conf)"
        )
        val key1 = AutoSyncAlertPolicy.computeBannerKey(severeTick1, autoSyncEnabled = true)
        val key2 = AutoSyncAlertPolicy.computeBannerKey(severeTick2, autoSyncEnabled = true)
        assertEquals("DRIFT_DETECTED", key1)
        assertEquals("Banner key must stay identical across 3s ticks so 6s auto-dismiss never resets", key1, key2)

        // 4. Severe MKV FPS mismatch produces stable CONTAINER_WARNING key when enabled, null when disabled
        val severeMkvSnap = AutoSyncSnapshot(
            status = AutoSyncStatus.CONTAINER_WARNING,
            mkvAudit = MkvSyncAuditResult(
                inspected = true,
                isMatroska = true,
                maxAudioVideoDurationDeltaMs = 12_019L,
                fpsDriftKind = FpsDriftKind.FILM_24_VS_23976,
                hasSyncWarning = true
            )
        )
        assertEquals("CONTAINER_WARNING", AutoSyncAlertPolicy.computeBannerKey(severeMkvSnap, autoSyncEnabled = true))

        // 5. Turning Auto-Sync OFF suppresses ALL banners immediately & AutoSyncSnapshot.disabled() is clean
        assertNull(AutoSyncAlertPolicy.computeBannerKey(severeTick1, autoSyncEnabled = false))
        assertNull(AutoSyncAlertPolicy.computeBannerKey(severeMkvSnap, autoSyncEnabled = false))
        val disabledSnap = AutoSyncSnapshot.disabled()
        assertEquals(AutoSyncStatus.DISABLED, disabledSnap.status)
        assertNull(AutoSyncAlertPolicy.computeBannerKey(disabledSnap, autoSyncEnabled = true))

        // 6. Verify v50 version bump
        assertEquals(51, BuildConfig.VERSION_CODE)
        assertEquals("1.51", BuildConfig.VERSION_NAME)
    }

    // --- Minimal Matroska EBML encoder helpers for deterministic binary parser tests ---

    private fun ebmlElement(id: Long, payload: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        writeId(out, id)
        writeVintSize(out, payload.size.toLong())
        out.write(payload)
        return out.toByteArray()
    }

    private fun uintBytes(value: Long): ByteArray {
        var len = 1
        var v = value ushr 8
        while (v > 0L) {
            len++
            v = v ushr 8
        }
        return ByteArray(len) { idx -> ((value ushr ((len - 1 - idx) * 8)) and 0xFFL).toByte() }
    }

    private fun writeId(out: ByteArrayOutputStream, id: Long) {
        var len = 1
        var v = id ushr 8
        while (v > 0L) {
            len++
            v = v ushr 8
        }
        for (i in len - 1 downTo 0) {
            out.write(((id ushr (i * 8)) and 0xFFL).toInt())
        }
    }

    private fun writeVintSize(out: ByteArrayOutputStream, size: Long) {
        when {
            size < 0x7F -> out.write((0x80L or size).toInt())
            size < 0x3FFF -> {
                out.write((0x40L or (size ushr 8)).toInt())
                out.write((size and 0xFFL).toInt())
            }
            else -> {
                out.write((0x20L or (size ushr 16)).toInt())
                out.write(((size ushr 8) and 0xFFL).toInt())
                out.write((size and 0xFFL).toInt())
            }
        }
    }

    private fun concat(vararg parts: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        parts.forEach { out.write(it) }
        return out.toByteArray()
    }

    private fun buildSyntheticMkvHead(
        videoUid: Long,
        audioUid: Long,
        videoDefaultDurationNs: Long,
        audioLanguage: String
    ): ByteArray {
        val ebmlHeader = ebmlElement(0x1A45DFA3L, byteArrayOf(0x42, 0x86.toByte(), 0x81.toByte(), 0x01))
        val info = ebmlElement(
            0x1549A966L,
            ebmlElement(0x2AD7B1L, uintBytes(1_000_000L))
        )
        val videoTrack = ebmlElement(
            0xAEL,
            concat(
                ebmlElement(0xD7L, uintBytes(1L)),
                ebmlElement(0x73C5L, uintBytes(videoUid)),
                ebmlElement(0x83L, uintBytes(1L)),
                ebmlElement(0x23E383L, uintBytes(videoDefaultDurationNs)),
                ebmlElement(0x86L, "V_MPEGH/ISO/HEVC".toByteArray(Charsets.UTF_8))
            )
        )
        val audioTrack = ebmlElement(
            0xAEL,
            concat(
                ebmlElement(0xD7L, uintBytes(2L)),
                ebmlElement(0x73C5L, uintBytes(audioUid)),
                ebmlElement(0x83L, uintBytes(2L)),
                ebmlElement(0x22B59CL, audioLanguage.toByteArray(Charsets.UTF_8)),
                ebmlElement(0x86L, "A_AAC".toByteArray(Charsets.UTF_8))
            )
        )
        val tracks = ebmlElement(0x1654AE6BL, concat(videoTrack, audioTrack))
        val segment = ebmlElement(0x18538067L, concat(info, tracks))
        return concat(ebmlHeader, segment)
    }

    private fun buildSyntheticMkvTailTags(statsByUid: Map<Long, Pair<String, String>>): ByteArray {
        val tagBlocks = statsByUid.map { (uid, pair) ->
            val targets = ebmlElement(0x63C0L, ebmlElement(0x63C5L, uintBytes(uid)))
            val durTag = ebmlElement(
                0x67C8L,
                concat(
                    ebmlElement(0x45A3L, "DURATION".toByteArray(Charsets.UTF_8)),
                    ebmlElement(0x4487L, pair.first.toByteArray(Charsets.UTF_8))
                )
            )
            val framesTag = ebmlElement(
                0x67C8L,
                concat(
                    ebmlElement(0x45A3L, "NUMBER_OF_FRAMES".toByteArray(Charsets.UTF_8)),
                    ebmlElement(0x4487L, pair.second.toByteArray(Charsets.UTF_8))
                )
            )
            ebmlElement(0x7373L, concat(targets, durTag, framesTag))
        }.toTypedArray()
        return concat(ByteArray(32), ebmlElement(0x1254C367L, concat(*tagBlocks)))
    }
}
