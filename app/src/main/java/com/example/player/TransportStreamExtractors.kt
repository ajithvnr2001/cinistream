package com.example.player

import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.ExperimentalApi
import androidx.media3.common.util.ParsableByteArray
import androidx.media3.common.util.TimestampAdjuster
import androidx.media3.common.util.UnstableApi
import androidx.media3.container.NalUnitUtil
import androidx.media3.exoplayer.analytics.PlayerId
import androidx.media3.exoplayer.hls.DefaultHlsExtractorFactory
import androidx.media3.exoplayer.hls.HlsExtractorFactory
import androidx.media3.exoplayer.hls.HlsMediaChunkExtractor
import androidx.media3.extractor.DefaultExtractorsFactory
import androidx.media3.extractor.Extractor
import androidx.media3.extractor.ExtractorInput
import androidx.media3.extractor.ExtractorOutput
import androidx.media3.extractor.ExtractorsFactory
import androidx.media3.extractor.ForwardingExtractorOutput
import androidx.media3.extractor.ForwardingTrackOutput
import androidx.media3.extractor.PositionHolder
import androidx.media3.extractor.TrackOutput
import androidx.media3.extractor.text.SubtitleParser
import androidx.media3.extractor.ts.DefaultTsPayloadReaderFactory
import androidx.media3.extractor.ts.TsExtractor
import java.io.EOFException

/** Media3 can split a picture twice if slice detection runs alongside AVC access unit delimiters. */
@OptIn(UnstableApi::class)
internal object TsAccessUnits {
    const val NORMAL = DefaultTsPayloadReaderFactory.FLAG_ALLOW_NON_IDR_KEYFRAMES
    const val WITHOUT_AUD = NORMAL or DefaultTsPayloadReaderFactory.FLAG_DETECT_ACCESS_UNITS
    private const val PACKET_SIZE = 188

    // Inspect only the first video PES, never download the segment a second time. A truncated,
    // encrypted, audio-only or non-TS input must still be sniffed normally by Media3.
    fun needsSliceDetection(input: ExtractorInput): Boolean {
        val packet = ByteArray(PACKET_SIZE)
        input.resetPeekPosition()
        try {
            var videoPid = -1
            var prefix = -1
            var sawSps = false
            repeat(128) {
                if (!input.peekFully(packet, 0, packet.size, true) || packet[0] != 0x47.toByte()) return false
                val flags = packet[3].toInt()
                if (flags and 0xd0 != 0x10) return@repeat // No clear payload.
                var offset = if (flags and 0x20 != 0) 5 + (packet[4].toInt() and 0xff) else 4
                val pid = ((packet[1].toInt() and 31) shl 8) or (packet[2].toInt() and 0xff)
                if (packet[1].toInt() and 0x40 != 0) {
                    if (offset + 9 > packet.size || packet[offset].toInt() != 0 ||
                        packet[offset + 1].toInt() != 0 || packet[offset + 2].toInt() != 1 ||
                        packet[offset + 3].toInt() and 0xf0 != 0xe0
                    ) return@repeat
                    if (videoPid == -1) videoPid = pid
                    offset += 9 + (packet[offset + 8].toInt() and 0xff)
                }
                if (pid != videoPid) return@repeat
                for (i in offset until packet.size) {
                    val b = packet[i].toInt() and 0xff
                    if (prefix == 1) { // Annex B 00 00 01, including a split across TS packets.
                        when (b and 0x1f) {
                            9 -> return false
                            7 -> sawSps = true
                            1, 5 -> if (sawSps) return true
                        }
                    }
                    prefix = ((prefix shl 8) or b) and 0xffffff
                }
            }
            return false
        } catch (_: EOFException) {
            return false
        } finally {
            input.resetPeekPosition()
        }
    }
}

/**
 * Media3 1.11.1's H264Reader can emit a filler, SEI or parameter set as a separate sample
 * when detecting pictures by slice headers. Some codecs stop producing frames when queued
 * a non-picture. Keep these bytes with the next picture; don't buffer or rewrite the video.
 * The offset in sampleMetadata accounts for bytes already read from the following picture.
 */
@OptIn(UnstableApi::class)
internal class AvcPictureOutput(output: TrackOutput) : ForwardingTrackOutput(output) {
    private val prefix = BooleanArray(3)
    private val slices = ArrayDeque<Long>()
    private var written = 0L
    private var prefixBytes = 0
    private var avc = false

    fun reset() {
        prefix.fill(false)
        slices.clear()
        written = 0L
        prefixBytes = 0
    }

    override fun format(format: Format) {
        avc = format.sampleMimeType == MimeTypes.VIDEO_H264
        super.format(format)
    }

    override fun sampleData(data: ParsableByteArray, length: Int) {
        val start = data.position
        val end = start + length
        var cursor = start
        while (cursor < end) {
            val nal = NalUnitUtil.findNalUnit(data.data, cursor, end, prefix)
            if (nal == end) break
            // A prefix can start up to three bytes before this TS packet. The header cannot.
            if (NalUnitUtil.getNalUnitType(data.data, nal) in 1..5) {
                if (slices.size == 64) slices.removeFirst()
                slices.addLast(written + nal + 3 - start)
            }
            cursor = nal + 4
        }
        written += length
        super.sampleData(data, length)
    }

    override fun sampleMetadata(timeUs: Long, flags: Int, size: Int, offset: Int, cryptoData: TrackOutput.CryptoData?) {
        if (!avc || cryptoData != null) {
            super.sampleMetadata(timeUs, flags, size, offset, cryptoData)
            return
        }
        val end = written - offset
        var picture = false
        while (slices.isNotEmpty() && slices.first() < end) {
            if (slices.removeFirst() >= end - size) picture = true
        }
        if (!picture) {
            // Bound the prefix even if the input never delivers another decodable slice.
            prefixBytes = (prefixBytes + size).takeIf { it in 0..262_144 } ?: 0
            return
        }
        super.sampleMetadata(timeUs, flags, size + prefixBytes, offset, null)
        prefixBytes = 0
    }
}

@OptIn(UnstableApi::class)
private class SliceOutputs(output: ExtractorOutput) : ForwardingExtractorOutput(output) {
    private val videos = mutableMapOf<Int, AvcPictureOutput>()

    override fun track(id: Int, type: Int): TrackOutput {
        if (type != C.TRACK_TYPE_VIDEO) return super.track(id, type)
        return videos.getOrPut(id) { AvcPictureOutput(super.track(id, type)) }
    }

    fun reset() = videos.values.forEach { it.reset() }
}

@OptIn(UnstableApi::class)
internal class StreamExtractorsFactory(
    private val defaults: DefaultExtractorsFactory = DefaultExtractorsFactory()
        .setConstantBitrateSeekingEnabled(true).setTsExtractorFlags(TsAccessUnits.NORMAL)
) : ExtractorsFactory by defaults {
    override fun createExtractors() = createExtractors(Uri.EMPTY, emptyMap())

    override fun createExtractors(uri: Uri, responseHeaders: Map<String, List<String>>): Array<Extractor> =
        defaults.createExtractors(uri, responseHeaders).apply {
            val index = indexOfFirst { it is TsExtractor }
            if (index >= 0) this[index] = SniffingTsExtractor(this[index])
        }

    private class SniffingTsExtractor(private var delegate: Extractor) : Extractor {
        private var detectSlices = false
        private var outputs: SliceOutputs? = null

        override fun sniff(input: ExtractorInput): Boolean {
            if (!delegate.sniff(input)) return false
            detectSlices = TsAccessUnits.needsSliceDetection(input)
            if (detectSlices) {
                delegate.release()
                delegate = DefaultExtractorsFactory().setTsExtractorFlags(TsAccessUnits.WITHOUT_AUD)
                    .createExtractors().first { it is TsExtractor }
            }
            return true
        }

        override fun init(output: ExtractorOutput) {
            if (detectSlices) outputs = SliceOutputs(output)
            delegate.init(outputs ?: output)
        }
        override fun seek(position: Long, timeUs: Long) {
            outputs?.reset()
            delegate.seek(position, timeUs)
        }
        override fun read(input: ExtractorInput, seekPosition: PositionHolder) = delegate.read(input, seekPosition)
        override fun release() = delegate.release()
        override fun getUnderlyingImplementation() = delegate
    }
}

@OptIn(UnstableApi::class)
internal class StreamHlsExtractors : HlsExtractorFactory {
    private val normal = DefaultHlsExtractorFactory(TsAccessUnits.NORMAL, true)
    private val noAud = DefaultHlsExtractorFactory(TsAccessUnits.WITHOUT_AUD, true)

    override fun createExtractor(
        uri: Uri, format: Format, captions: List<Format>?, timestampAdjuster: TimestampAdjuster,
        headers: Map<String, List<String>>, input: ExtractorInput, playerId: PlayerId
    ): HlsMediaChunkExtractor {
        val detectSlices = TsAccessUnits.needsSliceDetection(input)
        val delegate = (if (detectSlices) noAud else normal)
            .createExtractor(uri, format, captions, timestampAdjuster, headers, input, playerId)
        if (!detectSlices) return delegate
        return object : HlsMediaChunkExtractor by delegate {
            private var outputs: SliceOutputs? = null
            override fun init(output: ExtractorOutput) {
                delegate.init(SliceOutputs(output).also { outputs = it })
            }
            override fun onTruncatedSegmentParsed() {
                outputs?.reset()
                delegate.onTruncatedSegmentParsed()
            }
        }
    }

    override fun setSubtitleParserFactory(factory: SubtitleParser.Factory) = apply {
        normal.setSubtitleParserFactory(factory)
        noAud.setSubtitleParserFactory(factory)
    }

    @OptIn(ExperimentalApi::class)
    override fun experimentalParseSubtitlesDuringExtraction(enabled: Boolean) = apply {
        normal.experimentalParseSubtitlesDuringExtraction(enabled)
        noAud.experimentalParseSubtitlesDuringExtraction(enabled)
    }

    @OptIn(ExperimentalApi::class)
    override fun experimentalSetCodecsToParseWithinGopSampleDependencies(flags: Int) = apply {
        normal.experimentalSetCodecsToParseWithinGopSampleDependencies(flags)
        noAud.experimentalSetCodecsToParseWithinGopSampleDependencies(flags)
    }

    override fun getOutputTextFormat(sourceFormat: Format) = normal.getOutputTextFormat(sourceFormat)
}
