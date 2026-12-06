package com.example.player

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor.AudioFormat
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import java.nio.ByteBuffer
import kotlin.math.sqrt

/**
 * Zero-allocation, read-only Media3 [BaseAudioProcessor] that observes decoded PCM audio frames
 * without modifying audio samples or introducing latency.
 *
 * Computes 50 ms speech-band pre-emphasized RMS energy (`x[n] - x[n-1]`, which naturally emphasizes
 * 300–3400 Hz human voice formants while suppressing low-frequency movie rumble/LFE) and publishes
 * each completed 50 ms frame to [onSpeechFrameEnergy].
 *
 * Safety guarantees:
 * - Bypasses bitstream passthrough formats (AC-3 / E-AC-3 / DTS / TrueHD) automatically by
 *   returning [AudioFormat.NOT_SET] when encoding is not `PCM_16BIT` or `PCM_FLOAT`.
 * - Inactive until [captureEnabled] is turned on after `loadMedia()` — zero cold-launch cost.
 */
@OptIn(UnstableApi::class)
class SpeechVadAudioProcessor(
    private val playbackPositionMsProvider: () -> Long,
    private val onSpeechFrameEnergy: (mediaPositionMs: Long, speechEnergy: Float) -> Unit
) : BaseAudioProcessor() {

    companion object {
        const val FRAME_DURATION_MS = 50
    }

    @Volatile
    var captureEnabled: Boolean = false

    @Volatile
    var isObservingPcm: Boolean = false
        private set

    private var sampleRateHz: Int = 48_000
    private var channelCount: Int = 2
    private var encoding: Int = C.ENCODING_INVALID
    private var framesPerBucket: Int = 2_400 // 50 ms at 48 kHz
    private var accumulatedFrames: Int = 0
    private var diffEnergySum: Double = 0.0
    private var prevMonoSample: Float = 0f

    override fun onConfigure(inputAudioFormat: AudioFormat): AudioFormat {
        val supported = inputAudioFormat.encoding == C.ENCODING_PCM_16BIT ||
            inputAudioFormat.encoding == C.ENCODING_PCM_FLOAT
        if (!supported || inputAudioFormat.sampleRate <= 0 || inputAudioFormat.channelCount <= 0) {
            isObservingPcm = false
            return AudioFormat.NOT_SET
        }
        sampleRateHz = inputAudioFormat.sampleRate
        channelCount = inputAudioFormat.channelCount
        encoding = inputAudioFormat.encoding
        framesPerBucket = ((sampleRateHz * FRAME_DURATION_MS) / 1_000).coerceAtLeast(1)
        accumulatedFrames = 0
        diffEnergySum = 0.0
        prevMonoSample = 0f
        isObservingPcm = true
        return inputAudioFormat
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val remaining = inputBuffer.remaining()
        if (remaining <= 0) return

        if (captureEnabled && isObservingPcm) {
            analyzePcmInPlace(inputBuffer)
        }

        // Pass unmodified PCM through with zero distortion or added buffering latency
        val out = replaceOutputBuffer(remaining)
        out.put(inputBuffer)
        out.flip()
    }

    private fun analyzePcmInPlace(buffer: ByteBuffer) {
        val startPos = buffer.position()
        val limit = buffer.limit()
        val ch = channelCount.coerceAtLeast(1)
        val bytesPerSample = if (encoding == C.ENCODING_PCM_FLOAT) 4 else 2
        val bytesPerFrame = ch * bytesPerSample
        if (bytesPerFrame <= 0) return

        // Stride by 2 frames (~24 kHz effective analysis rate) for ultra-low CPU on 32-bit Android 9 TV
        val frameStride = if (sampleRateHz >= 32_000) 2 else 1
        val byteStep = bytesPerFrame * frameStride
        var pos = startPos
        val invCh = 1f / ch.toFloat()

        while (pos + bytesPerFrame <= limit) {
            var mono = 0f
            if (encoding == C.ENCODING_PCM_16BIT) {
                var c = 0
                var cPos = pos
                while (c < ch) {
                    mono += buffer.getShort(cPos).toFloat() / 32768f
                    cPos += 2
                    c++
                }
            } else {
                var c = 0
                var cPos = pos
                while (c < ch) {
                    mono += buffer.getFloat(cPos)
                    cPos += 4
                    c++
                }
            }
            mono *= invCh
            val diff = mono - prevMonoSample
            prevMonoSample = mono
            diffEnergySum += (diff * diff).toDouble()
            accumulatedFrames += frameStride

            if (accumulatedFrames >= framesPerBucket) {
                val sampleCount = (accumulatedFrames / frameStride).coerceAtLeast(1)
                val rms = sqrt(diffEnergySum / sampleCount.toDouble()).toFloat()
                val mediaPosMs = playbackPositionMsProvider()
                if (mediaPosMs >= 0L) {
                    onSpeechFrameEnergy(mediaPosMs, rms)
                }
                accumulatedFrames = 0
                diffEnergySum = 0.0
            }
            pos += byteStep
        }
    }

    override fun onFlush() {
        accumulatedFrames = 0
        diffEnergySum = 0.0
        prevMonoSample = 0f
    }

    override fun onReset() {
        onFlush()
        isObservingPcm = false
    }
}
