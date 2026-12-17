package com.example

import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.ParsableByteArray
import androidx.media3.datasource.ByteArrayDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.HttpDataSource
import androidx.media3.exoplayer.source.LoadEventInfo
import androidx.media3.exoplayer.source.MediaLoadData
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy.LoadErrorInfo
import androidx.media3.extractor.DefaultExtractorInput
import androidx.media3.extractor.DiscardingTrackOutput
import androidx.media3.extractor.ForwardingTrackOutput
import androidx.media3.extractor.TrackOutput
import com.example.player.AvcPictureOutput
import com.example.player.FastStreamingLoadErrorHandlingPolicy
import com.example.player.ParallelHlsPrefetchManager
import com.example.player.ParallelPrefetchConfig
import com.example.player.TransportObservations
import com.example.player.TsAccessUnits
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
@OptIn(androidx.media3.common.util.UnstableApi::class)
class StreamRecoveryTest {
    private fun input(bytes: ByteArray): DefaultExtractorInput {
        val source = bytes.inputStream()
        return DefaultExtractorInput(source::read, 0L, bytes.size.toLong())
    }

    private fun packet(withAud: Boolean, streamId: Int = 0xe0): ByteArray {
        val header = byteArrayOf(0x47, 0x41, 0, 0x10, 0, 0, 1, streamId.toByte(), 0, 0, 0x80.toByte(), 0, 0)
        val delimiter = if (withAud) byteArrayOf(0, 0, 0, 1, 9, 0xf0.toByte()) else byteArrayOf()
        val video = byteArrayOf(0, 0, 1, 0x67, 0x42, 0, 0, 1, 0x68, 0, 0, 1, 0x65)
        return (header + delimiter + video).copyOf(188)
    }

    @Test fun onlyUndelimitedAvcOptsIntoSliceParsingAndSniffNeverConsumesPayload() {
        for (bytes in listOf(packet(true), packet(false, 0xc0), byteArrayOf(0x47), ByteArray(400))) {
            val source = input(bytes)
            assertFalse(TsAccessUnits.needsSliceDetection(source))
            assertEquals(0L, source.position)
            assertEquals(0L, source.peekPosition)
        }
        val source = input(packet(false))
        assertTrue(TsAccessUnits.needsSliceDetection(source))
        assertEquals(0L, source.peekPosition)
        val replay = ByteArray(188)
        source.readFully(replay, 0, replay.size)
        assertTrue(packet(false).contentEquals(replay))
    }

    @Test fun delimiterAcrossPacketBoundaryStillUsesNativeDetection() {
        val first = packet(false)
        first.fill(0x55, 13)
        first[186] = 0
        first[187] = 0
        val second = byteArrayOf(0x47, 1, 0, 0x11, 1, 9, 0xf0.toByte()) + packet(false).drop(13).toByteArray()
        assertFalse(TsAccessUnits.needsSliceDetection(input(first + second.copyOf(188))))
    }

    private data class Sample(val pts: Long, val flags: Int, val size: Int, val offset: Int)

    private fun pictureOutput(samples: MutableList<Sample>): AvcPictureOutput {
        val track = object : ForwardingTrackOutput(DiscardingTrackOutput()) {
            override fun sampleMetadata(
                timeUs: Long, flags: Int, size: Int, offset: Int, cryptoData: TrackOutput.CryptoData?
            ) {
                samples.add(Sample(timeUs, flags, size, offset))
            }
        }
        return AvcPictureOutput(track).apply {
            format(Format.Builder().setSampleMimeType(MimeTypes.VIDEO_H264).build())
        }
    }

    @Test fun nonPicturePrefixesBelongToTheNextPictureEvenWithSplitStartCodesAndReadAhead() {
        val samples = mutableListOf<Sample>()
        val output = pictureOutput(samples)
        val prefix = byteArrayOf(0, 0, 1, 12, 42, 0, 0, 1, 6, 3)
        val picture = byteArrayOf(0, 0, 1, 0x65, 42)
        val next = byteArrayOf(0, 0, 1, 0x41, 42)
        val payload = prefix + picture + next
        output.sampleData(ParsableByteArray(payload), 12)
        val remainder = payload.copyOfRange(12, payload.size)
        output.sampleData(ParsableByteArray(remainder), remainder.size)
        output.sampleMetadata(0, 0, prefix.size, 10, null)
        assertTrue(samples.isEmpty())
        output.sampleMetadata(25, C.BUFFER_FLAG_KEY_FRAME, picture.size, next.size, null)
        output.sampleMetadata(50, 0, next.size, 0, null)
        assertEquals(listOf(Sample(25, C.BUFFER_FLAG_KEY_FRAME, 15, 5), Sample(50, 0, 5, 0)), samples)
    }

    @Test fun seekAndOversizedNonPictureRunsDoNotPolluteTheNextSample() {
        val samples = mutableListOf<Sample>()
        val output = pictureOutput(samples)
        val frame = byteArrayOf(0, 0, 1, 0x65, 8)
        fun emit(bytes: ByteArray) {
            output.sampleData(ParsableByteArray(bytes), bytes.size)
            output.sampleMetadata(100, 0, bytes.size, 0, null)
        }
        emit(byteArrayOf(0, 0, 1, 0x67, 7))
        output.reset()
        emit(frame)
        emit(ByteArray(262_145))
        emit(frame)
        assertEquals(listOf(5, 5), samples.map { it.size })
    }

    @Test fun failedRangeProbeCannotSpendTheRetryBudgetTwice() {
        val spec = DataSpec(Uri.parse("https://media.example/video.mp4"))
        val attempts = mutableListOf<DataSpec>()
        val headers = mapOf("Retry-After" to listOf("9"))
        val factory = DataSource.Factory {
            object : DataSource by ByteArrayDataSource(byteArrayOf(1)) {
                override fun open(dataSpec: DataSpec): Long {
                    attempts += dataSpec
                    throw HttpDataSource.InvalidResponseCodeException(503, "Busy", null, headers, dataSpec, byteArrayOf())
                }
            }
        }
        val manager = ParallelHlsPrefetchManager(ParallelPrefetchConfig.forDevice(false), factory)
        val source = manager.createDataSourceFactory().createDataSource()
        try {
            val error = runCatching { source.open(spec) }.exceptionOrNull()
            assertEquals(headers, (error as HttpDataSource.InvalidResponseCodeException).headerFields)
            assertEquals(1, attempts.size)
            assertEquals(manager.config.progressiveChunkBytes.toLong(), attempts.single().length)
        } finally {
            source.close()
            manager.release()
        }
    }

    @Test fun mirrorGetsControlAfterTwo503sAndRetryAfterIsNotShortened() {
        val policy = FastStreamingLoadErrorHandlingPolicy()
        val spec = DataSpec(Uri.parse("https://media.example/playlist.m3u8"))
        fun delay(attempt: Int, headers: Map<String, List<String>> = emptyMap()): Long {
            val response = HttpDataSource.InvalidResponseCodeException(503, "Busy", null, headers, spec, byteArrayOf())
            val info = LoadErrorInfo(
                LoadEventInfo(1L, spec, spec.uri, headers, 0L, 0L, 0L),
                MediaLoadData(C.DATA_TYPE_MANIFEST), response, attempt
            )
            return policy.getRetryDelayMsFor(info)
        }
        val retryAfter = mapOf("retry-after" to listOf("9"))
        assertEquals(9_000L, delay(1, retryAfter))
        assertEquals(1_200L, delay(2))
        assertEquals(C.TIME_UNSET, delay(5))
        policy.hasNextMirror = true
        assertEquals(500L, delay(1))
        assertEquals(C.TIME_UNSET, delay(2))
        assertEquals(C.TIME_UNSET, delay(1, retryAfter))
    }

    @Test fun transportUsesActualResponsesAndClearsStaleLabelsOnSourceChange() {
        val observed = TransportObservations()
        val plain = "http://10.0.2.2:18763/clip.mp4"
        observed.reset(plain)
        assertNull(observed.label)
        observed.record(plain, "http/1.1", "OkHttp")
        assertEquals("HTTP/1.1 (OkHttp)", observed.label)
        val secure = "https://cdn.example/master.m3u8"
        observed.reset(secure)
        observed.record(plain, "http/1.1", "OkHttp")
        assertNull(observed.label)
        observed.record(secure, "h2", "Cronet")
        assertEquals("HTTP/2 (Cronet)", observed.label)
        observed.record("https://cdn.example/segment.ts", "h3", "Cronet")
        assertEquals("HTTP/3 (Cronet)", observed.label)
        observed.record(secure, "", "Cronet")
        assertEquals("Cronet", observed.label)
    }
}
