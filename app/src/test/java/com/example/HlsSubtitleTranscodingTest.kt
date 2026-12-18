package com.example

import android.content.Context
import android.net.Uri
import android.os.Looper
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.Player
import androidx.media3.common.Timeline
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.decoder.DecoderInputBuffer
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.FormatHolder
import androidx.media3.exoplayer.LoadingInfo
import androidx.media3.exoplayer.analytics.PlayerId
import androidx.media3.exoplayer.hls.HlsMediaSource
import androidx.media3.exoplayer.source.MediaPeriod
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.media3.exoplayer.source.SampleStream
import androidx.media3.exoplayer.source.SilenceMediaSource
import androidx.media3.exoplayer.source.SingleSampleMediaSource
import androidx.media3.exoplayer.trackselection.FixedTrackSelection
import androidx.media3.exoplayer.upstream.DefaultAllocator
import androidx.media3.exoplayer.upstream.DefaultBandwidthMeter
import androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy
import androidx.media3.extractor.Extractor
import androidx.media3.extractor.ExtractorInput
import androidx.media3.extractor.ExtractorOutput
import androidx.media3.extractor.PositionHolder
import androidx.media3.extractor.SeekMap
import androidx.media3.extractor.TrackOutput
import androidx.media3.extractor.text.CueDecoder
import androidx.media3.extractor.text.DefaultSubtitleParserFactory
import androidx.media3.extractor.text.SubtitleExtractor
import androidx.test.core.app.ApplicationProvider
import com.example.model.EditionSource
import com.example.model.StreamFormat
import com.example.player.CineRenderersFactory
import com.example.player.EditionHlsMediaSource
import com.example.player.StreamHlsExtractors
import com.example.player.SubtitleMediaSourceBuilder
import com.example.player.mergeEditionTimelines
import com.example.player.mergeMovieEditions
import com.example.player.mergePlaybackSidecars
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import kotlin.io.path.createTempDirectory

@UnstableApi
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class HlsSubtitleTranscodingTest {

    @Test fun reselectingLastCueRestoresCaptionAndPreservesTheMovieTail() = checkReselection(null)

    @Test fun reselectingLastCueAlsoWorksInsideAnEditionMerge() = checkReselection(125_000L)

    @Test fun canRewindAndReselectCaptionsAcrossShorterEditionEnd() = checkReselection(32_000L)

    @Test fun attachingAfterBEndsStillAllowsTracksToBeReselectedAndRewound() = checkReselection(10_000L)

    @Test fun longerEditionReportsItsRealDurationWithoutChangingAsTimeline() = checkReselection(250_000L)

    private fun until(stage: String, done: () -> Boolean) {
        val main = shadowOf(Looper.getMainLooper())
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
        while (!done()) {
            check(System.nanoTime() < deadline) { "Timed out loading $stage" }
            main.idleFor(10, TimeUnit.MILLISECONDS)
            Thread.yield()
        }
    }

    private fun withHlsPeriod(clippedB: Boolean, checkPeriod: (MediaPeriod) -> Unit) {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val dir = createTempDirectory("edition-hls").toFile()
        // One second of generated black H.264 and silent AAC, in separate TS renditions.
        for (name in listOf("black.ts", "silence.ts")) {
            javaClass.getResourceAsStream("/hls-cc/$name")!!.use { dir.resolve(name).writeBytes(it.readBytes()) }
        }
        val word = if (clippedB) "BRAVO" else "ALPHA"
        dir.resolve("captions.vtt").writeText("WEBVTT\n\n00:00:00.000 --> 00:00:01.000\n$word\n")
        for (file in listOf("black.ts", "silence.ts", "captions.vtt")) {
            dir.resolve("$file.m3u8").writeText(
                "#EXTM3U\n#EXT-X-TARGETDURATION:1\n#EXT-X-PLAYLIST-TYPE:VOD\n#EXTINF:1,\n$file\n#EXT-X-ENDLIST\n"
            )
        }
        val master = dir.resolve("master.m3u8")
        master.writeText("""
            #EXTM3U
            #EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID="au",NAME="English",URI="silence.ts.m3u8"
            #EXT-X-MEDIA:TYPE=SUBTITLES,GROUP-ID="cc",NAME="English",URI="captions.vtt.m3u8"
            #EXT-X-STREAM-INF:BANDWIDTH=200000,CODECS="avc1.42001e,mp4a.40.2",RESOLUTION=32x32,AUDIO="au",SUBTITLES="cc"
            black.ts.m3u8
        """.trimIndent())
        val source = if (clippedB) {
            mergeMovieEditions(
                context, SilenceMediaSource(500_000),
                EditionSource("B", Uri.fromFile(master).toString(), StreamFormat.M3U8),
                subtitleB = null, durationA = 500L, client = OkHttpClient(),
                bandwidthMeter = DefaultBandwidthMeter.Builder(context).build(),
                audioDelayUs = { 0L }, subtitleDelayUs = { 0L }, onFirstTrackPts = { _, _ -> },
                onDurationB = { assertEquals(1_000L, it) }, onInvalid = { error(it) }
            )
        } else {
            val hls = HlsMediaSource.Factory(DefaultDataSource.Factory(context))
                .setExtractorFactory(StreamHlsExtractors()).setAllowChunklessPreparation(true)
                .createMediaSource(MediaItem.fromUri(Uri.fromFile(master)))
            EditionHlsMediaSource(hls)
        }
        var timeline: Timeline? = null
        val caller = MediaSource.MediaSourceCaller { _, value -> timeline = value }
        source.prepareSource(caller, PlayerId.UNSET, DefaultBandwidthMeter.Builder(context).build())
        var created: MediaPeriod? = null
        try {
            until("manifest") { source.maybeThrowSourceInfoRefreshError(); timeline != null }
            val id = MediaSource.MediaPeriodId(timeline!!.getUidOfPeriod(0))
            val period = source.createPeriod(id, DefaultAllocator(true, C.DEFAULT_BUFFER_SEGMENT_SIZE), 0)
            created = period
            var ready = false
            period.prepare(object : MediaPeriod.Callback {
                override fun onPrepared(mediaPeriod: MediaPeriod) { ready = true }
                override fun onContinueLoadingRequested(source: MediaPeriod) = Unit
            }, 0)
            until("tracks") { period.maybeThrowPrepareError(); ready }
            checkPeriod(period)
        } finally {
            created?.let(source::releasePeriod)
            source.releaseSource(caller)
            dir.deleteRecursively()
        }
    }

    @Test fun enablingBCaptionsAfterSoundHasBufferedPastAsEndStillDeliversTheCue() {
        withHlsPeriod(clippedB = true) { period ->
            val groups = period.trackGroups
            fun pick(type: Int) = FixedTrackSelection((0 until groups.length).map(groups::get).single {
                it.id.startsWith("1:") && it.type == type
            }, 0)
            val audio = pick(C.TRACK_TYPE_AUDIO)
            val text = pick(C.TRACK_TYPE_TEXT)
            val streams = arrayOfNulls<SampleStream>(2)
            val load = LoadingInfo.Builder().setPlaybackPositionUs(0).build()
            period.selectTracks(arrayOf(audio, null), BooleanArray(2), streams, BooleanArray(2), 0)
            until("B sound to the clip point") {
                period.continueLoading(load)
                streams[0]!!.maybeThrowError()
                period.bufferedPositionUs == C.TIME_END_OF_SOURCE
            }
            val retainedSound = streams[0]
            period.selectTracks(arrayOf(audio, text), booleanArrayOf(true, false), streams, BooleanArray(2), 0)
            assertTrue(retainedSound === streams[0])
            val stream = checkNotNull(streams[1])
            val holder = FormatHolder()
            val buffer = DecoderInputBuffer(DecoderInputBuffer.BUFFER_REPLACEMENT_MODE_NORMAL)
            // The renderer reads immediately, before WebVTT can finish loading. A temporary
            // NOTHING_READ must not become a permanent end-of-stream for this new selection.
            until("B cue after buffering") {
                stream.maybeThrowError()
                val result = stream.readData(holder, buffer, 0)
                assertFalse("B captions ended before loading WebVTT", buffer.isEndOfStream)
                if (result != C.RESULT_BUFFER_READ) period.continueLoading(load)
                result == C.RESULT_BUFFER_READ
            }
            val bytes = checkNotNull(buffer.data)
            val cue = CueDecoder().decode(buffer.timeUs, bytes.array(), 0, bytes.position()).cues.single()
            assertEquals("BRAVO", cue.text.toString())
            assertTrue(buffer.timeUs in 0L until 500_000L)
        }
    }

    @Test fun hlsCaptionsStillLoadAfterMovingPictureAndThenSoundToTheOtherMovie() {
        withHlsPeriod(clippedB = false) { period ->
            val groups = period.trackGroups
            fun pick(type: Int) = FixedTrackSelection((0 until groups.length).map(groups::get).single { it.type == type }, 0)
            val video = pick(C.TRACK_TYPE_VIDEO)
            val audio = pick(C.TRACK_TYPE_AUDIO)
            val text = pick(C.TRACK_TYPE_TEXT)
            val streams = arrayOfNulls<SampleStream>(3)
            val load = LoadingInfo.Builder().setPlaybackPositionUs(0).build()
            fun select(stage: String, picture: Boolean, sound: Boolean, captions: Boolean) {
                val tracks = arrayOf(video.takeIf { picture }, audio.takeIf { sound }, text.takeIf { captions })
                val retain = BooleanArray(3) { tracks[it] != null && streams[it] != null }
                assertEquals(0L, period.selectTracks(tracks, retain, streams, BooleanArray(3), 0))
                until(stage) {
                    period.continueLoading(load)
                    streams.forEach { it?.maybeThrowError() }
                    period.nextLoadPositionUs == C.TIME_END_OF_SOURCE
                }
                if (captions) {
                    val holder = FormatHolder()
                    val buffer = DecoderInputBuffer(DecoderInputBuffer.BUFFER_REPLACEMENT_MODE_NORMAL)
                    val stream = checkNotNull(streams[2])
                    assertEquals(C.RESULT_FORMAT_READ, stream.readData(holder, buffer, 0))
                    assertEquals(C.RESULT_BUFFER_READ, stream.readData(holder, buffer, 0))
                    assertFalse(buffer.isEndOfStream)
                    val data = checkNotNull(buffer.data)
                    val cue = CueDecoder().decode(buffer.timeUs, data.array(), 0, data.position()).cues.single()
                    assertEquals("ALPHA", cue.text.toString())
                }
            }
            select("A", picture = true, sound = true, captions = true)
            select("B picture, A sound and captions", picture = false, sound = true, captions = true)
            select("A captions only", picture = false, sound = false, captions = true)
            select("A without captions", picture = true, sound = true, captions = false)
            select("B picture, A sound", picture = false, sound = true, captions = false)
            select("enable A captions later", picture = false, sound = true, captions = true)
        }
    }

    @Test fun cueFromBSpanningAsEndDoesNotKeepThePlaybackClockRunning() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val file = File.createTempFile("overlap", ".srt", context.cacheDir)
        val player = ExoPlayer.Builder(context, CineRenderersFactory(context)).build()
        try {
            // The sample starts inside A, so clipping samples by timestamp alone cannot end it.
            file.writeText("1\n00:00:01,000 --> 00:00:20,000\nOverlapping cue from B\n")
            val config = MediaItem.SubtitleConfiguration.Builder(Uri.fromFile(file))
                .setMimeType(MimeTypes.APPLICATION_SUBRIP).setSelectionFlags(C.SELECTION_FLAG_DEFAULT).build()
            val b = mergePlaybackSidecars(
                SilenceMediaSource(30_000_000), emptyList(), listOf(config),
                DefaultDataSource.Factory(context), DefaultLoadErrorHandlingPolicy()
            )
            val source = mergeEditionTimelines(SilenceMediaSource(4_000_000), b, 4_000L, {}, { error(it) })
            // Run the real text renderer against the playback clock without a simulated audio sink.
            player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
                .setTrackTypeDisabled(C.TRACK_TYPE_AUDIO, true).build()
            player.setMediaSource(source, 2_000L)
            player.prepare()
            fun showingB() = player.currentCues.cues.singleOrNull()?.text?.toString() == "Overlapping cue from B"
            player.await("B cue") { player.playbackState == Player.STATE_READY && showingB() }
            player.play()
            player.await("end of A") { player.playbackState == Player.STATE_ENDED }
            assertEquals(4_000L, player.duration)
            assertTrue("Ended at ${player.currentPosition}", player.currentPosition in 4_000L..5_000L)
            player.pause()
            player.seekTo(2_000L)
            player.await("replay B cue") { player.playbackState == Player.STATE_READY && showingB() }
        } finally {
            player.release()
            file.delete()
        }
    }

    // Let the playback thread and the test main looper exchange actual Media3 events.
    private fun ExoPlayer.await(stage: String, condition: () -> Boolean) {
        val main = shadowOf(Looper.getMainLooper())
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(8)
        while (!condition()) {
            playerError?.let { throw it }
            check(System.nanoTime() < deadline) { "Timed out at $stage: ${currentCues.cues}" }
            main.idleFor(10, TimeUnit.MILLISECONDS)
            Thread.yield()
        }
    }

    private fun checkReselection(durationB: Long?) {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val file = File.createTempFile("captions", ".srt", context.cacheDir)
        val player = ExoPlayer.Builder(context).build()
        fun caption() = player.currentCues.cues.singleOrNull()?.text?.toString()
        fun disableText(disabled: Boolean) {
            player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
                .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, disabled).build()
        }
        try {
            file.writeText("1\n00:00:00,001 --> 00:00:40,000\nCaption from A\n")
            val config = MediaItem.SubtitleConfiguration.Builder(Uri.fromFile(file))
                .setMimeType(MimeTypes.APPLICATION_SUBRIP).setSelectionFlags(C.SELECTION_FLAG_DEFAULT).build()
            val movie = mergePlaybackSidecars(
                SilenceMediaSource(125_000_000), emptyList(), listOf(config),
                DefaultDataSource.Factory(context), DefaultLoadErrorHandlingPolicy()
            )
            val durationSeen = AtomicLong()
            val source = if (durationB == null) movie else mergeEditionTimelines(
                movie, SilenceMediaSource(durationB * 1_000L), 125_000L,
                onDurationB = durationSeen::set, onInvalid = { error(it) }
            )
            player.setMediaSource(source, 25_000L)
            player.prepare()
            player.await("initial caption") { player.playbackState == Player.STATE_READY && caption() == "Caption from A" }
            disableText(true)
            player.await("captions off") { !player.currentTracks.isTypeSelected(C.TRACK_TYPE_TEXT) && caption() == null }
            disableText(false)
            player.await("restored caption") { caption() == "Caption from A" }
            assertEquals(25_000L, player.currentPosition)
            assertEquals(125_000L, player.duration)
            if (durationB != null) assertEquals(durationB, durationSeen.get())
            player.seekTo(80_000L)
            player.await("beyond final cue") { player.playbackState == Player.STATE_READY && caption() == null }
            assertEquals(80_000L, player.currentPosition)
            disableText(true)
            player.await("disabled in tail") { !player.currentTracks.isTypeSelected(C.TRACK_TYPE_TEXT) }
            disableText(false)
            player.await("restored in tail") { player.currentTracks.isTypeSelected(C.TRACK_TYPE_TEXT) }
            player.seekTo(5_000L)
            player.await("rewound") { player.playbackState == Player.STATE_READY && caption() == "Caption from A" }
            assertEquals(5_000L, player.currentPosition)
            assertFalse(player.playWhenReady)
        } finally {
            player.release()
            file.delete()
        }
    }

    @Test
    fun subtitleMediaSourceBuilder_usesProgressiveSubtitleExtractorForSrtVttAssAndTtml() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val dsFactory = DefaultDataSource.Factory(ctx)

        listOf(
            MimeTypes.APPLICATION_SUBRIP to "sub.srt",
            MimeTypes.TEXT_VTT to "sub.vtt",
            MimeTypes.TEXT_SSA to "sub.ass",
            MimeTypes.APPLICATION_TTML to "sub.ttml"
        ).forEach { (mime, filename) ->
            assertTrue(SubtitleMediaSourceBuilder.supportsExtractionTranscoding(mime))
            val subConfig = MediaItem.SubtitleConfiguration.Builder(Uri.parse("https://cdn.example/$filename"))
                .setId("id_$filename")
                .setMimeType(mime)
                .setLanguage("en")
                .setLabel("English [$filename]")
                .setSelectionFlags(C.SELECTION_FLAG_DEFAULT)
                .build()

            val source = SubtitleMediaSourceBuilder.buildMediaSource(subConfig, dsFactory)
            assertTrue(
                "Expected ProgressiveMediaSource for $mime so Media3 1.11.1 transcodes to x-media3-cues",
                source is ProgressiveMediaSource
            )
        }
    }

    @Test
    fun subtitleMediaSourceBuilder_fallsBackToSingleSampleForUnsupportedMime() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val dsFactory = DefaultDataSource.Factory(ctx)
        assertFalse(SubtitleMediaSourceBuilder.supportsExtractionTranscoding(MimeTypes.APPLICATION_CEA608))

        val subConfig = MediaItem.SubtitleConfiguration.Builder(Uri.parse("https://cdn.example/cc.bin"))
            .setMimeType(MimeTypes.APPLICATION_CEA608)
            .build()

        val source = SubtitleMediaSourceBuilder.buildMediaSource(subConfig, dsFactory)
        assertTrue(source is SingleSampleMediaSource)
    }

    @Test
    fun subtitleExtractor_transcodesSrtAndVttToApplicationMedia3Cues() {
        val parserFactory = DefaultSubtitleParserFactory()

        val srtBytes = """
            1
            00:00:01,000 --> 00:00:03,500
            Welcome to CineStream v1.28

        """.trimIndent().toByteArray(Charsets.UTF_8)

        val srtFormat = Format.Builder()
            .setId("sub_srt_1")
            .setSampleMimeType(MimeTypes.APPLICATION_SUBRIP)
            .setLabel("English [SRT]")
            .setLanguage("en")
            .build()

        val srtResult = runSubtitleExtractor(parserFactory, srtFormat, srtBytes)
        val emittedSrtFormat = srtResult.emittedFormat
        assertNotNull(emittedSrtFormat)
        assertEquals(MimeTypes.APPLICATION_MEDIA3_CUES, emittedSrtFormat!!.sampleMimeType)
        assertEquals(MimeTypes.APPLICATION_SUBRIP, emittedSrtFormat.codecs)
        assertEquals("English [SRT]", emittedSrtFormat.label)
        assertTrue("Expected non-empty cue sample bytes", srtResult.sampleByteCount > 0)

        val vttBytes = """
            WEBVTT

            00:02.000 --> 00:04.500
            Streaming HLS external VTT captions

        """.trimIndent().toByteArray(Charsets.UTF_8)

        val vttFormat = Format.Builder()
            .setId("sub_vtt_1")
            .setSampleMimeType(MimeTypes.TEXT_VTT)
            .setLabel("English [VTT]")
            .setLanguage("en")
            .build()

        val vttResult = runSubtitleExtractor(parserFactory, vttFormat, vttBytes)
        val emittedVttFormat = vttResult.emittedFormat
        assertNotNull(emittedVttFormat)
        assertEquals(MimeTypes.APPLICATION_MEDIA3_CUES, emittedVttFormat!!.sampleMimeType)
        assertEquals(MimeTypes.TEXT_VTT, emittedVttFormat.codecs)
        assertTrue("Expected non-empty VTT cue sample bytes", vttResult.sampleByteCount > 0)
    }

    @Test
    fun subtitleMediaSourceBuilder_parsesLocalFileViaProgressiveMediaSourceForHlsMerging() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val subFile = File(ctx.cacheDir, "hls_test_external.srt").apply {
            writeText(
                """
                1
                00:00:00,500 --> 00:00:02,500
                HLS external caption test
                """.trimIndent()
            )
        }
        try {
            val subConfig = MediaItem.SubtitleConfiguration.Builder(Uri.fromFile(subFile))
                .setId("hls_ext_1")
                .setMimeType(MimeTypes.APPLICATION_SUBRIP)
                .setLabel("hls_test_external.srt [SRT]")
                .setLanguage("und")
                .setSelectionFlags(C.SELECTION_FLAG_DEFAULT)
                .build()
            val dsFactory = DefaultDataSource.Factory(ctx)
            val source = SubtitleMediaSourceBuilder.buildMediaSource(subConfig, dsFactory)
            assertTrue(source is ProgressiveMediaSource)
            assertEquals(Uri.fromFile(subFile), source.mediaItem.localConfiguration?.uri)
        } finally {
            subFile.delete()
        }
    }

    @Test
    fun subtitleMediaSourceBuilder_formatsTranscodedAndRawCodecLabels() {
        assertEquals(
            "SRT",
            SubtitleMediaSourceBuilder.formatSubtitleCodecLabel(
                MimeTypes.APPLICATION_MEDIA3_CUES,
                MimeTypes.APPLICATION_SUBRIP
            )
        )
        assertEquals(
            "VTT",
            SubtitleMediaSourceBuilder.formatSubtitleCodecLabel(
                MimeTypes.APPLICATION_MEDIA3_CUES,
                MimeTypes.TEXT_VTT
            )
        )
        assertEquals(
            "ASS",
            SubtitleMediaSourceBuilder.formatSubtitleCodecLabel(MimeTypes.TEXT_SSA, null)
        )
        assertEquals(
            "TTML",
            SubtitleMediaSourceBuilder.formatSubtitleCodecLabel(MimeTypes.APPLICATION_TTML, null)
        )
        assertEquals(
            "CEA-608",
            SubtitleMediaSourceBuilder.formatSubtitleCodecLabel(MimeTypes.APPLICATION_CEA608, null)
        )
        assertEquals(
            "TEXT",
            SubtitleMediaSourceBuilder.formatSubtitleCodecLabel(null, null)
        )
    }

    @Test
    fun appVersionConfig_matchesRelease() = assertReleaseMetadata()

    private data class ExtractedSubResult(
        val emittedFormat: Format?,
        val sampleByteCount: Int
    )

    private fun runSubtitleExtractor(
        parserFactory: DefaultSubtitleParserFactory,
        format: Format,
        data: ByteArray
    ): ExtractedSubResult {
        val extractor = SubtitleExtractor(parserFactory.create(format), format)
        var capturedFormat: Format? = null
        var bytesWritten = 0

        val trackOutput = object : TrackOutput {
            override fun format(format: Format) {
                capturedFormat = format
            }

            override fun sampleData(
                input: androidx.media3.common.DataReader,
                length: Int,
                allowEndOfInput: Boolean,
                sampleDataPart: Int
            ): Int {
                val buf = ByteArray(length)
                val read = input.read(buf, 0, length)
                if (read > 0) bytesWritten += read
                return read
            }

            override fun sampleData(
                data: androidx.media3.common.util.ParsableByteArray,
                length: Int,
                sampleDataPart: Int
            ) {
                bytesWritten += length
                data.skipBytes(length)
            }

            override fun sampleMetadata(
                timeUs: Long,
                flags: Int,
                size: Int,
                offset: Int,
                cryptoData: TrackOutput.CryptoData?
            ) = Unit
        }

        val extractorOutput = object : ExtractorOutput {
            override fun track(id: Int, type: Int): TrackOutput = trackOutput
            override fun endTracks() = Unit
            override fun seekMap(seekMap: SeekMap) = Unit
        }

        val input = ByteArrayExtractorInput(data)
        assertTrue(extractor.sniff(input))
        input.resetPeekPosition()
        extractor.init(extractorOutput)

        val positionHolder = PositionHolder()
        var iterations = 0
        while (iterations < 32) {
            val res = extractor.read(input, positionHolder)
            if (res == Extractor.RESULT_END_OF_INPUT) break
            iterations++
        }
        extractor.release()
        return ExtractedSubResult(capturedFormat, bytesWritten)
    }

    private class ByteArrayExtractorInput(private val bytes: ByteArray) : ExtractorInput {
        private var pos = 0
        private var peekPos = 0

        override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
            val available = bytes.size - pos
            if (available <= 0) return androidx.media3.common.C.RESULT_END_OF_INPUT
            val toRead = minOf(length, available)
            System.arraycopy(bytes, pos, buffer, offset, toRead)
            pos += toRead
            peekPos = pos
            return toRead
        }

        override fun readFully(buffer: ByteArray, offset: Int, length: Int, allowEndOfInput: Boolean): Boolean {
            if (bytes.size - pos < length) {
                if (allowEndOfInput) return false
                throw java.io.EOFException()
            }
            System.arraycopy(bytes, pos, buffer, offset, length)
            pos += length
            peekPos = pos
            return true
        }

        override fun readFully(buffer: ByteArray, offset: Int, length: Int) {
            readFully(buffer, offset, length, false)
        }

        override fun skip(length: Int): Int {
            val available = bytes.size - pos
            if (available <= 0) return androidx.media3.common.C.RESULT_END_OF_INPUT
            val skipped = minOf(length, available)
            pos += skipped
            peekPos = pos
            return skipped
        }

        override fun skipFully(length: Int, allowEndOfInput: Boolean): Boolean {
            if (bytes.size - pos < length) {
                if (allowEndOfInput) return false
                throw java.io.EOFException()
            }
            pos += length
            peekPos = pos
            return true
        }

        override fun skipFully(length: Int) {
            skipFully(length, false)
        }

        override fun peek(buffer: ByteArray, offset: Int, length: Int): Int {
            val available = bytes.size - peekPos
            if (available <= 0) return androidx.media3.common.C.RESULT_END_OF_INPUT
            val toRead = minOf(length, available)
            System.arraycopy(bytes, peekPos, buffer, offset, toRead)
            peekPos += toRead
            return toRead
        }

        override fun peekFully(buffer: ByteArray, offset: Int, length: Int, allowEndOfInput: Boolean): Boolean {
            if (bytes.size - peekPos < length) {
                if (allowEndOfInput) return false
                throw java.io.EOFException()
            }
            System.arraycopy(bytes, peekPos, buffer, offset, length)
            peekPos += length
            return true
        }

        override fun peekFully(buffer: ByteArray, offset: Int, length: Int) {
            peekFully(buffer, offset, length, false)
        }

        override fun advancePeekPosition(length: Int, allowEndOfInput: Boolean): Boolean {
            if (bytes.size - peekPos < length) {
                if (allowEndOfInput) return false
                throw java.io.EOFException()
            }
            peekPos += length
            return true
        }

        override fun advancePeekPosition(length: Int) {
            advancePeekPosition(length, false)
        }

        override fun resetPeekPosition() {
            peekPos = pos
        }

        override fun getPeekPosition(): Long = peekPos.toLong()
        override fun getPosition(): Long = pos.toLong()
        override fun getLength(): Long = bytes.size.toLong()

        override fun <E : Throwable> setRetryPosition(position: Long, e: E) {
            pos = position.toInt()
            peekPos = pos
            throw e
        }
    }
}
