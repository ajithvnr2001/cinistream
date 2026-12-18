package com.example

import android.net.Uri
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.example.player.AudioBoostMath
import com.example.player.StreamingPrefetchEntry
import com.example.ui.player.TracksSheet
import com.example.ui.player.VerticalVolumeBoostHud
import com.example.ui.player.VolumeBoostDialog
import com.example.ui.theme.CineStreamTheme
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class AudioBoostAndOptimizationTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun audioBoostMathMapsZeroToTwoHundredPercentAccurately() {
        assertEquals(0, AudioBoostMath.clampPercent(-25))
        assertEquals(200, AudioBoostMath.clampPercent(320))

        assertEquals(0.0f, AudioBoostMath.computePlayerVolume(0), 0.001f)
        assertEquals(0.5f, AudioBoostMath.computePlayerVolume(50), 0.001f)
        assertEquals(1.0f, AudioBoostMath.computePlayerVolume(100), 0.001f)
        assertEquals(1.0f, AudioBoostMath.computePlayerVolume(150), 0.001f)
        assertEquals(1.0f, AudioBoostMath.computePlayerVolume(200), 0.001f)

        assertEquals(0, AudioBoostMath.computeTargetGainMb(0))
        assertEquals(0, AudioBoostMath.computeTargetGainMb(100))
        assertEquals(500, AudioBoostMath.computeTargetGainMb(125))
        assertEquals(1000, AudioBoostMath.computeTargetGainMb(150))
        assertEquals(2000, AudioBoostMath.computeTargetGainMb(200))

        assertEquals("Muted", AudioBoostMath.formatShortLabel(0))
        assertEquals("100%", AudioBoostMath.formatShortLabel(100))
        assertEquals("Boost 200%", AudioBoostMath.formatShortLabel(200))
        assertEquals("+20.0 dB", AudioBoostMath.formatGainDb(200))
    }

    @Test
    fun memorySafeTargetBufferBytesClampsCorrectlyForTvAndLargeHeap() {
        // 80 MB constrained TV heap -> 16 MB buffer cap (20%), 0 ms back-buffer
        assertEquals(
            16 * 1024 * 1024,
            com.example.player.CinePlayerManager.computeSafeTargetBufferBytes(80L * 1024L * 1024L)
        )
        assertEquals(
            0,
            com.example.player.CinePlayerManager.computeSafeBackBufferMs(80L * 1024L * 1024L)
        )
        // Tiny 48 MB heap -> clamped to 12 MB minimum
        assertEquals(
            com.example.player.CinePlayerManager.MIN_TARGET_BUFFER_BYTES,
            com.example.player.CinePlayerManager.computeSafeTargetBufferBytes(48L * 1024L * 1024L)
        )
        // 384 MB largeHeap TV -> clamped to 40 MB maximum, 5s back-buffer
        assertEquals(
            com.example.player.CinePlayerManager.MAX_TARGET_BUFFER_BYTES,
            com.example.player.CinePlayerManager.computeSafeTargetBufferBytes(384L * 1024L * 1024L)
        )
        assertEquals(
            com.example.player.CinePlayerManager.SAFE_LARGE_HEAP_BACK_BUFFER_MS,
            com.example.player.CinePlayerManager.computeSafeBackBufferMs(384L * 1024L * 1024L)
        )
        assertTrue(com.example.player.CinePlayerManager.MIN_BUFFER_MS >= 20_000)
        assertTrue(com.example.player.CinePlayerManager.MAX_BUFFER_MS >= 45_000)
        assertEquals(1_250, com.example.player.CinePlayerManager.BUFFER_FOR_PLAYBACK_MS)
        assertEquals(3_500, com.example.player.CinePlayerManager.BUFFER_FOR_PLAYBACK_AFTER_REBUFFER_MS)

        val ctx = androidx.test.core.app.ApplicationProvider
            .getApplicationContext<android.content.Context>()
        val appInfo = ctx.applicationInfo
        assertTrue(
            "AndroidManifest must declare android:largeHeap=\"true\"",
            (appInfo.flags and android.content.pm.ApplicationInfo.FLAG_LARGE_HEAP) != 0
        )

        val app = ctx as? CineStreamApplication
        if (app != null) {
            assertTrue(
                "Shared OkHttpClient must enable HTTP/2 multiplexing for Android TV HLS streaming",
                app.sharedOkHttpClient.protocols.contains(okhttp3.Protocol.HTTP_2)
            )
        }
    }

    @Test
    fun tracksSheetSoundBoosterPresetsAndStatsToggleWorkProperly() {
        val currentVolumeState = androidx.compose.runtime.mutableIntStateOf(100)
        val statsEnabledState = androidx.compose.runtime.mutableStateOf(false)

        composeRule.setContent {
            CineStreamTheme {
                TracksSheet(
                    videoTracks = emptyList(),
                    audioTracks = emptyList(),
                    volumePercent = currentVolumeState.intValue,
                    onSetVolumePercent = { currentVolumeState.intValue = it },
                    statsForNerdsEnabled = statsEnabledState.value,
                    onToggleStatsForNerds = { statsEnabledState.value = !statsEnabledState.value },
                    onDismiss = {},
                    onSelectVideoTrack = {},
                    onSelectAudioTrack = {}
                )
            }
        }

        composeRule.mainClock.advanceTimeBy(180L)
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("tracks_stats_for_nerds_toggle").performClick()
        composeRule.waitForIdle()
        assertTrue("Clicking Stats for Nerds toggle should enable telemetry HUD", statsEnabledState.value)

        composeRule.onNodeWithTag("volume_preset_200").performClick()
        composeRule.waitForIdle()
        assertEquals(200, currentVolumeState.intValue)

        composeRule.onNodeWithTag("volume_boost_minus_button").performClick()
        composeRule.waitForIdle()
        assertEquals(190, currentVolumeState.intValue)

        composeRule.onNodeWithTag("volume_boost_plus_button").performClick()
        composeRule.waitForIdle()
        assertEquals(200, currentVolumeState.intValue)

        composeRule.onNodeWithTag("volume_preset_0").performClick()
        composeRule.waitForIdle()
        assertEquals(0, currentVolumeState.intValue)
    }

    @Test
    fun verticalVolumeHudAndDialogRenderBoostAndDismissCleanly() {
        var dismissed = false
        var volume = 180

        composeRule.setContent {
            CineStreamTheme {
                androidx.compose.foundation.layout.Column {
                    VerticalVolumeBoostHud(volumePercent = volume)
                    VolumeBoostDialog(
                        volumePercent = volume,
                        onSetVolumePercent = { volume = it },
                        onDismiss = { dismissed = true }
                    )
                }
            }
        }

        composeRule.waitForIdle()
        composeRule.onNodeWithText("BOOST").assertIsDisplayed()
        composeRule.onNodeWithTag("volume_preset_200").performClick()
        assertEquals(200, volume)
        composeRule.onNodeWithTag("volume_dialog_done_button").performClick()
        assertTrue(dismissed)
    }

    @Test
    fun fastDnsResolverCachesOrdersIpv4FirstAndPreservesIpv6Fallback() {
        var nowMs = 1_000L
        var delegateCalls = 0
        val ipv6 = java.net.InetAddress.getByName("2606:4700::1")
        val ipv4 = java.net.InetAddress.getByName("104.21.10.2")

        val fakeDelegate = object : okhttp3.Dns {
            override fun lookup(hostname: String): List<java.net.InetAddress> {
                delegateCalls++
                return when (hostname) {
                    "dual.workers.dev" -> listOf(ipv6, ipv4)
                    "v6only.workers.dev" -> listOf(ipv6)
                    else -> throw java.net.UnknownHostException("Unknown $hostname")
                }
            }
        }

        val resolver = com.example.player.FastDnsResolver(
            delegate = fakeDelegate,
            ttlMs = 60_000L,
            clockMs = { nowMs }
        )

        val first = resolver.lookup("dual.workers.dev")
        assertEquals(2, first.size)
        assertTrue("IPv4 must be sorted first on dual-stack", first[0] is java.net.Inet4Address)
        assertTrue("IPv6 must remain available as fallback", first[1] is java.net.Inet6Address)
        assertEquals(1, delegateCalls)

        // Second lookup within TTL hits cache
        nowMs += 30_000L
        val second = resolver.lookup("dual.workers.dev")
        assertEquals(first, second)
        assertEquals(1, delegateCalls)

        // After TTL expires, delegate is called again
        nowMs += 40_000L
        resolver.lookup("dual.workers.dev")
        assertEquals(2, delegateCalls)

        // IPv6-only hosts continue to resolve cleanly
        val v6Result = resolver.lookup("v6only.workers.dev")
        assertEquals(listOf(ipv6), v6Result)

        // Failed lookup throws and is never cached
        var threw = false
        try {
            resolver.lookup("missing.invalid")
        } catch (_: java.net.UnknownHostException) {
            threw = true
        }
        assertTrue(threw)

        resolver.clear()
        assertEquals(0, resolver.cachedHostCount())
    }

    @Test
    @androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
    fun fastStreamingLoadErrorPolicyRetriesTransientDropsQuicklyAndFailsFastOn404() {
        val policy = com.example.player.FastStreamingLoadErrorHandlingPolicy()
        val dataSpec = androidx.media3.datasource.DataSpec(android.net.Uri.parse("https://cdn.example.com/seg1.m4s"))
        val loadEvent = androidx.media3.exoplayer.source.LoadEventInfo(1L, dataSpec, dataSpec.uri, emptyMap(), 0L, 0L, 0L)
        val mediaLoad = androidx.media3.exoplayer.source.MediaLoadData(androidx.media3.common.C.DATA_TYPE_MEDIA)

        val ioError1 = androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy.LoadErrorInfo(
            loadEvent, mediaLoad, java.io.IOException("Wi-Fi drop"), 1
        )
        val ioError2 = androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy.LoadErrorInfo(
            loadEvent, mediaLoad, java.io.IOException("Wi-Fi drop"), 2
        )
        assertEquals(500L, policy.getRetryDelayMsFor(ioError1))
        assertEquals(1_200L, policy.getRetryDelayMsFor(ioError2))

        val http404 = androidx.media3.datasource.HttpDataSource.InvalidResponseCodeException(
            404, "Not Found", null, emptyMap(), dataSpec, ByteArray(0)
        )
        val fatal404Info = androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy.LoadErrorInfo(
            loadEvent, mediaLoad, http404, 1
        )
        assertEquals(
            "HTTP 404 must fail fast so Multi-CDN failover triggers immediately",
            androidx.media3.common.C.TIME_UNSET,
            policy.getRetryDelayMsFor(fatal404Info)
        )

        val http503 = androidx.media3.datasource.HttpDataSource.InvalidResponseCodeException(
            503, "Service Unavailable", null, emptyMap(), dataSpec, ByteArray(0)
        )
        val transient503Info = androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy.LoadErrorInfo(
            loadEvent, mediaLoad, http503, 1
        )
        assertEquals(500L, policy.getRetryDelayMsFor(transient503Info))
    }

    @Test
    @androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
    fun tvRamDirectEmmcBypassOriginExtractionAndAdaptiveTransportWorkSafely() {
        // Android TV & 384 MB constrained heaps bypass slow eMMC disk writes completely
        assertTrue(com.example.player.MediaEdgeCache.shouldBypassDiskCacheForDevice(isTv = true, isLowRam = false, maxHeapBytes = 512L * 1024L * 1024L))
        assertTrue(com.example.player.MediaEdgeCache.shouldBypassDiskCacheForDevice(isTv = false, isLowRam = true, maxHeapBytes = 512L * 1024L * 1024L))
        assertTrue(com.example.player.MediaEdgeCache.shouldBypassDiskCacheForDevice(isTv = false, isLowRam = false, maxHeapBytes = 384L * 1024L * 1024L))
        // Modern 64-bit phones keep buffered UFS edge disk cache enabled
        assertTrue(!com.example.player.MediaEdgeCache.shouldBypassDiskCacheForDevice(isTv = false, isLowRam = false, maxHeapBytes = 512L * 1024L * 1024L))

        // Smart initial Wi-Fi bitrate estimates start frame 1 cleanly in HD
        assertEquals(6_000_000L, com.example.player.CinePlayerManager.computeInitialWifiBitrateEstimate(true))
        assertEquals(10_000_000L, com.example.player.CinePlayerManager.computeInitialWifiBitrateEstimate(false))

        // Origin root extraction strips tokenized paths & ignores local URIs
        assertEquals(
            "https://multicloud-s3-index.ajithvnr2001.workers.dev/",
            com.example.player.StreamingNetworkEngine.extractOriginRootUrl(
                "https://multicloud-s3-index.ajithvnr2001.workers.dev/pub/movie/master.m3u8?token=abc"
            )
        )
        assertEquals(
            null,
            com.example.player.StreamingNetworkEngine.extractOriginRootUrl("content://media/external/video/42")
        )

        // A client preference is not the negotiated protocol of a response.
        val okHttpFactory = androidx.media3.datasource.okhttp.OkHttpDataSource.Factory(okhttp3.OkHttpClient())
        val adaptive = com.example.player.AdaptiveHttpDataSourceFactory(
            okHttpFactory = okHttpFactory,
            transferListener = null,
            cronetEngineProvider = { null }
        )
        adaptive.setDefaultRequestProperties(mapOf("Referer" to "https://example.com"))
        assertEquals(
            "OkHttp",
            adaptive.activeTransportLabel()
        )
        assertTrue(adaptive.createDataSource() is androidx.media3.datasource.okhttp.OkHttpDataSource)
    }

    @Test
    fun hlsSegmentIndexParsesRelativeSegmentsSkipsMasterAndByteRangeAndDetectsWindow() {
        val mediaPlaylist = """
            #EXTM3U
            #EXT-X-VERSION:7
            #EXT-X-TARGETDURATION:6
            #EXTINF:6.000,
            seg_000.m4s
            #EXTINF:6.000,
            seg_001.m4s?token=abc
            #EXTINF:6.000,
            ../audio/seg_002.m4s
            #EXTINF:6.000,
            https://cdn.example.com/abs/seg_003.m4s
            #EXT-X-ENDLIST
        """.trimIndent()

        val index = com.example.player.HlsSegmentIndex()
        val initial = index.indexPlaylist(
            playlistUrl = "https://workers.dev/pub/movie/v1080/index.m3u8",
            content = mediaPlaylist,
            initialPrefetchCount = 3
        )
        assertEquals(
            listOf(
                "https://workers.dev/pub/movie/v1080/seg_000.m4s",
                "https://workers.dev/pub/movie/v1080/seg_001.m4s?token=abc",
                "https://workers.dev/pub/movie/audio/seg_002.m4s"
            ),
            initial
        )
        assertTrue(index.isIndexedSegment("https://workers.dev/pub/movie/v1080/seg_000.m4s"))
        assertEquals(
            listOf(
                "https://workers.dev/pub/movie/v1080/seg_001.m4s?token=abc",
                "https://workers.dev/pub/movie/audio/seg_002.m4s",
                "https://cdn.example.com/abs/seg_003.m4s"
            ),
            index.getNextSegments("https://workers.dev/pub/movie/v1080/seg_000.m4s", 4)
        )
        assertTrue(
            index.isOutsideActiveWindow(
                currentUrl = "https://workers.dev/pub/movie/audio/seg_002.m4s",
                candidateUrl = "https://workers.dev/pub/movie/v1080/seg_000.m4s",
                windowSize = 3
            )
        )

        // Master playlist and #EXT-X-BYTERANGE playlists must be safely skipped
        val masterPlaylist = """
            #EXTM3U
            #EXT-X-STREAM-INF:BANDWIDTH=5000000,RESOLUTION=1920x1080
            v1080/index.m3u8
        """.trimIndent()
        assertTrue(
            com.example.player.HlsSegmentIndex.parseMediaPlaylist(
                "https://workers.dev/master.m3u8",
                masterPlaylist
            ).isEmpty()
        )

        val byteRangePlaylist = """
            #EXTM3U
            #EXT-X-BYTERANGE:1000@0
            single.mp4
        """.trimIndent()
        assertTrue(
            com.example.player.HlsSegmentIndex.parseMediaPlaylist(
                "https://workers.dev/br.m3u8",
                byteRangePlaylist
            ).isEmpty()
        )
    }

    @Test
    @androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
    fun parallelHlsPrefetchManagerWarmsSegmentsInParallelServesFromRamAndBoundsMemory() {
        val baseUrl = "https://cdn.workers.dev/hls/"
        val playlistUrl = "${baseUrl}index.m3u8"
        val playlistBody = """
            #EXTM3U
            #EXTINF:4.0,
            seg0.m4s
            #EXTINF:4.0,
            seg1.m4s
            #EXTINF:4.0,
            seg2.m4s
            #EXTINF:4.0,
            seg3.m4s
        """.trimIndent().toByteArray()

        val seg0 = ByteArray(1024) { 1 }
        val seg1 = ByteArray(1024) { 2 }
        val seg2 = ByteArray(1024) { 3 }
        val seg3 = ByteArray(1024) { 4 }

        val resources = mapOf(
            playlistUrl to playlistBody,
            "${baseUrl}seg0.m4s" to seg0,
            "${baseUrl}seg1.m4s" to seg1,
            "${baseUrl}seg2.m4s" to seg2,
            "${baseUrl}seg3.m4s" to seg3
        )
        // The two-entry cache evicts in completion order, not playlist order. Block seg1 until
        // seg0 and seg2 have filled it; a successful seg1 read must now be a real cache hit.
        val neighborsCached = java.util.concurrent.CountDownLatch(2)
        val middleCached = java.util.concurrent.CountDownLatch(1)
        val nextCached = java.util.concurrent.CountDownLatch(1)

        val fakeUpstreamFactory = androidx.media3.datasource.DataSource.Factory {
            object : androidx.media3.datasource.DataSource {
                private var data: ByteArray = ByteArray(0)
                private var offset = 0
                private var remaining = 0
                private var currentUri: android.net.Uri? = null

                override fun addTransferListener(transferListener: androidx.media3.datasource.TransferListener) {}

                override fun open(dataSpec: androidx.media3.datasource.DataSpec): Long {
                    val key = dataSpec.uri.toString()
                    if (key == "${baseUrl}seg1.m4s" && !neighborsCached.await(5, java.util.concurrent.TimeUnit.SECONDS)) {
                        throw java.io.IOException("Adjacent segments were not fetched in parallel")
                    }
                    data = resources[key] ?: throw java.io.IOException("404 $key")
                    offset = dataSpec.position.toInt().coerceAtMost(data.size)
                    remaining = (data.size - offset).coerceAtLeast(0)
                    currentUri = dataSpec.uri
                    return remaining.toLong()
                }

                override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
                    if (remaining <= 0) return androidx.media3.common.C.RESULT_END_OF_INPUT
                    val n = minOf(length, remaining)
                    System.arraycopy(data, this.offset, buffer, offset, n)
                    this.offset += n
                    remaining -= n
                    return n
                }

                override fun getUri(): android.net.Uri? = currentUri
                override fun close() {
                    when (currentUri?.lastPathSegment) {
                        "seg0.m4s", "seg2.m4s" -> neighborsCached.countDown()
                        "seg1.m4s" -> middleCached.countDown()
                        "seg3.m4s" -> nextCached.countDown()
                    }
                }
            }
        }

        val config = com.example.player.ParallelPrefetchConfig(
            hlsPrefetchAheadCount = 3,
            hlsMaxCacheBytes = 2560, // fits at most 2 segments (2048 B) -> enforces strict RAM cap
            hlsMaxSingleSegmentBytes = 4096,
            progressiveChunkBytes = 4096,
            progressiveLookaheadChunks = 2,
            workerThreads = 3
        )
        val manager = com.example.player.ParallelHlsPrefetchManager(config, fakeUpstreamFactory)
        try {
            val prefetchFactory = manager.createDataSourceFactory()

            // 1. Reading the .m3u8 manifest tees it and warms seg0..seg2 in parallel
            val manifestDs = prefetchFactory.createDataSource()
            manifestDs.open(androidx.media3.datasource.DataSpec(android.net.Uri.parse(playlistUrl)))
            val manifestBuf = ByteArray(4096)
            while (manifestDs.read(manifestBuf, 0, manifestBuf.size) != androidx.media3.common.C.RESULT_END_OF_INPUT) {
                // drain
            }
            manifestDs.close()

            assertTrue("Initial prefetch did not complete", middleCached.await(6, java.util.concurrent.TimeUnit.SECONDS))
            assertEquals(2048L, manager.snapshotStats().cachedBytes)

            // Cache must never exceed hlsMaxCacheBytes
            assertTrue(
                "Prefetch RAM must stay <= hlsMaxCacheBytes",
                manager.snapshotStats().cachedBytes <= config.hlsMaxCacheBytes.toLong()
            )

            // 2. Reading seg1 via DataSource hits RAM cache and triggers seg3 prefetch
            val segDs = prefetchFactory.createDataSource()
            val len = segDs.open(androidx.media3.datasource.DataSpec(android.net.Uri.parse("${baseUrl}seg1.m4s")))
            assertEquals(1024L, len)
            val out = ByteArray(1024)
            var totalRead = 0
            while (totalRead < out.size) {
                val n = segDs.read(out, totalRead, out.size - totalRead)
                if (n == androidx.media3.common.C.RESULT_END_OF_INPUT) break
                if (n > 0) totalRead += n
            }
            segDs.close()
            assertEquals(1024, totalRead)
            assertEquals(2.toByte(), out[0])

            assertTrue("seg3 must be prefetched after reading seg1", nextCached.await(5, java.util.concurrent.TimeUnit.SECONDS))
            assertTrue("Prefetch hits should be recorded", manager.snapshotStats().cacheHits >= 1L)

            manager.resetSession()
            assertEquals(0L, manager.snapshotStats().cachedBytes)
            assertEquals(0L, manager.snapshotStats().cacheHits)
        } finally {
            manager.release()
        }
    }

    @Test
    @androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
    fun quicThroughputWatchdogDemotesAfterThreeSlowSegmentsAndTransportSelectorWorks() {
        val watchdog = com.example.player.QuicThroughputWatchdog()

        // Tiny < 256 KB manifests/init chunks never trip watchdog
        assertTrue(!watchdog.recordCompletedSegment(bytesLoaded = 32_000L, loadDurationMs = 5_000L))
        assertTrue(!watchdog.isDemoted)

        // Two slow 512 KB chunks (~800 kbps) followed by a fast chunk (~16 Mbps) resets streak
        assertTrue(!watchdog.recordCompletedSegment(bytesLoaded = 512_000L, loadDurationMs = 5_000L))
        assertTrue(!watchdog.recordCompletedSegment(bytesLoaded = 512_000L, loadDurationMs = 5_000L))
        assertTrue(!watchdog.recordCompletedSegment(bytesLoaded = 1_000_000L, loadDurationMs = 500L))
        assertTrue(!watchdog.isDemoted)

        // Three consecutive slow chunks (~819 kbps < 2 Mbps) trip automatic demotion to HTTP/2 TCP
        assertTrue(!watchdog.recordCompletedSegment(bytesLoaded = 512_000L, loadDurationMs = 5_000L))
        assertTrue(!watchdog.recordCompletedSegment(bytesLoaded = 512_000L, loadDurationMs = 5_000L))
        assertTrue(watchdog.recordCompletedSegment(bytesLoaded = 512_000L, loadDurationMs = 5_000L))
        assertTrue(watchdog.isDemoted)

        // Reset restores AUTO HTTP/3 eligibility
        watchdog.reset()
        assertTrue(!watchdog.isDemoted)

        // v1.18: 1 ms RAM prefetch hit between slow network chunks must NOT reset slow streak!
        assertTrue(!watchdog.recordCompletedSegment(bytesLoaded = 512_000L, loadDurationMs = 5_000L))
        assertTrue(!watchdog.recordCompletedSegment(bytesLoaded = 512_000L, loadDurationMs = 1L)) // RAM hit ignored
        assertTrue(!watchdog.recordCompletedSegment(bytesLoaded = 512_000L, loadDurationMs = 5_000L))
        assertTrue(watchdog.recordCompletedSegment(bytesLoaded = 512_000L, loadDurationMs = 5_000L))
        assertTrue(watchdog.isDemoted)

        // v1.18: Pure BandwidthMeter network samples & rebuffer stalls trip fast demotion
        watchdog.reset()
        assertTrue(!watchdog.recordNetworkSample(measuredBps = 507_000L, totalBytesLoaded = 128_000L))
        assertTrue(!watchdog.recordNetworkSample(measuredBps = 620_000L, totalBytesLoaded = 128_000L))
        assertTrue(watchdog.recordNetworkSample(measuredBps = 550_000L, totalBytesLoaded = 128_000L))
        assertTrue(watchdog.isDemoted)

        watchdog.reset()
        assertTrue(!watchdog.recordRebufferStall(currentNetworkBps = 507_000L))
        assertTrue(watchdog.recordRebufferStall(currentNetworkBps = 507_000L))
        assertTrue(watchdog.isDemoted)

        // Verify TracksSheet Network Engine selector updates transport mode
        var selectedMode = com.example.player.NetworkTransportMode.AUTO
        composeRule.setContent {
            CineStreamTheme {
                TracksSheet(
                    videoTracks = emptyList(),
                    audioTracks = emptyList(),
                    preferredTransportMode = selectedMode,
                    activeTransportLabel = "HTTP/2 (OkHttp)",
                    onSelectTransportMode = { selectedMode = it },
                    onDismiss = {},
                    onSelectVideoTrack = {},
                    onSelectAudioTrack = {}
                )
            }
        }
        composeRule.mainClock.advanceTimeBy(180L)
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("tracks_transport_mode_http2_tcp")
            .performScrollTo()
            .performClick()
        composeRule.waitForIdle()
        assertEquals(com.example.player.NetworkTransportMode.HTTP2_TCP, selectedMode)
    }

    @Test
    fun completedHlsSegmentCannotBeClaimedThroughAStaleInFlightReference() {
        val uri = Uri.parse("https://cdn.example.com/video/segment10.ts")
        val bytes = ByteArray(2 * 188) { (it % 251).toByte() }
        fun completed() = StreamingPrefetchEntry(uri.toString()).apply {
            markStarted()
            setHeaders(uri, emptyMap(), bytes.size.toLong())
            appendChunk(bytes.copyOfRange(0, 188), 188)
            appendChunk(bytes.copyOfRange(188, bytes.size), 188)
            markCompleted()
        }

        // The reader missed the RAM cache and retained a reference before the worker
        // moved the bytes. It must retry rather than open a stream that immediately ends.
        val workerFirst = completed()
        val cached = checkNotNull(workerFirst.toCompletedSegment())
        assertArrayEquals(bytes, cached.bytes)
        assertNull("Moved chunks cannot be read as a live HLS hit", workerFirst.tryClaimAndAwaitHeaders())
        assertNull("A segment can only be moved once", workerFirst.toCompletedSegment())

        // If the reader won the same race instead, the worker must leave all bytes for it.
        val readerFirst = completed()
        assertEquals(bytes.size.toLong(), readerFirst.tryClaimAndAwaitHeaders()?.contentLength)
        assertNull(readerFirst.toCompletedSegment())
        val out = ByteArray(bytes.size)
        assertEquals(bytes.size, readerFirst.readNext(out, 0, out.size))
        assertArrayEquals(bytes, out)
    }

    @Test
    fun streamingPrefetchEntryHandsOffLiveBytesWithoutBlockingAndTvConfigSupports12MbVbrSegments() {
        val tvConfig = com.example.player.ParallelPrefetchConfig.forDevice(isConstrainedOrTv = true)
        assertEquals(2, tvConfig.hlsPrefetchAheadCount)
        assertEquals(12 * 1024 * 1024, tvConfig.hlsMaxSingleSegmentBytes)
        assertEquals(14 * 1024 * 1024, tvConfig.hlsMaxCacheBytes)
        assertTrue(com.example.player.HlsSegmentIndex.isLikelyAudioUrl("https://cdn.example.com/audio/seg_01.m4s"))
        assertTrue(!com.example.player.HlsSegmentIndex.isLikelyAudioUrl("https://cdn.example.com/v1080/seg_01.m4s"))

        val entry = com.example.player.StreamingPrefetchEntry("https://cdn.example.com/v1080/seg_01.m4s")
        val producer = Thread {
            entry.markStarted()
            entry.setHeaders(
                uri = android.net.Uri.parse("https://cdn.example.com/v1080/seg_01.m4s"),
                headers = emptyMap(),
                contentLength = 4096L
            )
            for (i in 0 until 4) {
                entry.appendChunk(ByteArray(1024) { (i + 10).toByte() }, 1024)
                Thread.sleep(25L)
            }
            entry.markCompleted()
        }
        producer.start()

        // Wait briefly until started, then claim live while producer is still streaming
        Thread.sleep(20L)
        val headers = entry.tryClaimAndAwaitHeaders(headersTimeoutMs = 1_500L)
        assertTrue("Consumer should attach live before producer completes", headers != null)
        assertEquals(4096L, headers!!.contentLength)

        val out = java.io.ByteArrayOutputStream()
        val buf = ByteArray(512)
        while (true) {
            val r = entry.readNext(buf, 0, buf.size, chunkTimeoutMs = 2_000L)
            if (r == androidx.media3.common.C.RESULT_END_OF_INPUT) break
            out.write(buf, 0, r)
        }
        producer.join(2_000L)
        val bytes = out.toByteArray()
        assertEquals(4096, bytes.size)
        assertEquals(10.toByte(), bytes[0])
        assertEquals(11.toByte(), bytes[1024])
        assertEquals(12.toByte(), bytes[2048])
        assertEquals(13.toByte(), bytes[3072])
        entry.releaseAfterConsumerClose()
    }

    @Test
    fun v140ResumeAwareHlsPrefetchJumpsToTargetAndPrependsMapAndKey() {
        val mediaPlaylist = """
            #EXTM3U
            #EXT-X-VERSION:7
            #EXT-X-TARGETDURATION:6
            #EXT-X-MAP:URI="init.mp4"
            #EXT-X-KEY:METHOD=AES-128,URI="keys/stream.key"
            #EXTINF:6.0,
            seg_000.m4s
            #EXTINF:6.0,
            seg_001.m4s
            #EXTINF:6.0,
            seg_002.m4s
            #EXTINF:6.0,
            seg_003.m4s
            #EXTINF:6.0,
            seg_004.m4s
            #EXTINF:6.0,
            seg_005.m4s
            #EXT-X-ENDLIST
        """.trimIndent()

        val index = com.example.player.HlsSegmentIndex()
        // Resuming at 19.5s should skip seg_000..seg_002 (0..18s) and start directly at seg_003,
        // while always prepending init.mp4 (#EXT-X-MAP) and stream.key (#EXT-X-KEY) for 0ms start!
        val initial = index.indexPlaylist(
            playlistUrl = "https://cdn.example.com/hls/v1080/index.m3u8",
            content = mediaPlaylist,
            initialPrefetchCount = 2,
            targetStartPositionMs = 19_500L
        )
        assertEquals(
            listOf(
                "https://cdn.example.com/hls/v1080/init.mp4",
                "https://cdn.example.com/hls/v1080/keys/stream.key",
                "https://cdn.example.com/hls/v1080/seg_003.m4s",
                "https://cdn.example.com/hls/v1080/seg_004.m4s"
            ),
            initial
        )
        assertTrue(index.isIndexedSegment("https://cdn.example.com/hls/v1080/init.mp4"))
        assertTrue(index.isIndexedSegment("https://cdn.example.com/hls/v1080/keys/stream.key"))
        assertTrue(
            "Auxiliary init/key entries must never be evicted as stale during playback",
            !index.isOutsideActiveWindow(
                currentUrl = "https://cdn.example.com/hls/v1080/seg_005.m4s",
                candidateUrl = "https://cdn.example.com/hls/v1080/init.mp4",
                windowSize = 2
            )
        )
        assertEquals(
            "METHOD=NONE keys must be ignored",
            emptyList<String>(),
            com.example.player.HlsSegmentIndex.parseMediaPlaylistDetailed(
                "https://cdn.example.com/hls/index.m3u8",
                "#EXTM3U\n#EXT-X-KEY:METHOD=NONE,URI=\"ignored.key\"\n#EXTINF:4.0,\nseg0.ts"
            ).keyUrls
        )
    }

    @Test
    @androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
    fun v140ZeroWaitProgressiveStreamingAvoidsProbeOverheadAndTriggersLazyLookahead() {
        val totalSize = 600 * 1024 // 600 KB progressive file
        val fileBytes = ByteArray(totalSize) { idx -> (idx % 251).toByte() }
        val videoUrl = "https://cdn.example.com/movies/sample.mp4"
        val rangeOpenOffsets = java.util.Collections.synchronizedList(mutableListOf<Long>())

        val fakeRangeUpstreamFactory = androidx.media3.datasource.DataSource.Factory {
            object : androidx.media3.datasource.DataSource {
                private var offset = 0
                private var remaining = 0
                private var uri: android.net.Uri? = null
                private var headers: Map<String, List<String>> = emptyMap()

                override fun addTransferListener(transferListener: androidx.media3.datasource.TransferListener) {}

                override fun open(dataSpec: androidx.media3.datasource.DataSpec): Long {
                    rangeOpenOffsets.add(dataSpec.position)
                    uri = dataSpec.uri
                    offset = dataSpec.position.toInt().coerceIn(0, totalSize)
                    val avail = (totalSize - offset).coerceAtLeast(0)
                    remaining = if (dataSpec.length != androidx.media3.common.C.LENGTH_UNSET.toLong()) {
                        minOf(avail, dataSpec.length.toInt())
                    } else {
                        avail
                    }
                    val end = (offset + remaining - 1).coerceAtLeast(offset)
                    headers = mapOf(
                        "Accept-Ranges" to listOf("bytes"),
                        "Content-Type" to listOf("video/mp4"),
                        "Content-Range" to listOf("bytes $offset-$end/$totalSize")
                    )
                    return remaining.toLong()
                }

                override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
                    if (remaining <= 0) return androidx.media3.common.C.RESULT_END_OF_INPUT
                    val n = minOf(length, remaining)
                    System.arraycopy(fileBytes, this.offset, buffer, offset, n)
                    this.offset += n
                    remaining -= n
                    return n
                }

                override fun getResponseHeaders(): Map<String, List<String>> = headers
                override fun getUri(): android.net.Uri? = uri
                override fun close() {}
            }
        }

        val config = com.example.player.ParallelPrefetchConfig(
            hlsPrefetchAheadCount = 2,
            hlsMaxCacheBytes = 4 * 1024 * 1024,
            hlsMaxSingleSegmentBytes = 2 * 1024 * 1024,
            progressiveChunkBytes = 300 * 1024, // 300 KB chunks -> 2 chunks total
            progressiveLookaheadChunks = 2,
            workerThreads = 2
        )
        val manager = com.example.player.ParallelHlsPrefetchManager(config, fakeRangeUpstreamFactory)
        try {
            val factory = manager.createDataSourceFactory()

            // 1. Short 32 KB moov/Cues probe at offset 0 must stream live with ZERO background lookahead chunks!
            val probeDs = factory.createDataSource()
            probeDs.open(androidx.media3.datasource.DataSpec(android.net.Uri.parse(videoUrl), 0L, androidx.media3.common.C.LENGTH_UNSET.toLong()))
            val probeBuf = ByteArray(32 * 1024)
            var probeRead = 0
            while (probeRead < probeBuf.size) {
                val n = probeDs.read(probeBuf, probeRead, probeBuf.size - probeRead)
                if (n <= 0) break
                probeRead += n
            }
            probeDs.close()
            Thread.sleep(80L)
            assertEquals(32 * 1024, probeRead)
            assertEquals("Short moov probe must only open chunk 0 and spawn zero background lookahead", listOf(0L), rangeOpenOffsets.toList())

            // 2. Sustained sequential read past 256 KB triggers lazy parallel lookahead for chunk 1 (300 KB)
            //    and seamlessly delivers all 600 KB byte-for-byte across the chunk boundary.
            rangeOpenOffsets.clear()
            val playDs = factory.createDataSource()
            playDs.open(androidx.media3.datasource.DataSpec(android.net.Uri.parse(videoUrl), 0L, androidx.media3.common.C.LENGTH_UNSET.toLong()))
            val output = java.io.ByteArrayOutputStream(totalSize)
            val readBuf = ByteArray(16 * 1024)
            while (true) {
                val n = playDs.read(readBuf, 0, readBuf.size)
                if (n == androidx.media3.common.C.RESULT_END_OF_INPUT) break
                if (n > 0) output.write(readBuf, 0, n)
            }
            playDs.close()

            val streamed = output.toByteArray()
            assertEquals(totalSize, streamed.size)
            assertTrue("Streamed progressive bytes must match source byte-for-byte", fileBytes.contentEquals(streamed))
            assertTrue(
                "Sequential read > 256 KB must trigger range lookahead for chunk 1 at offset 307200",
                rangeOpenOffsets.contains(300L * 1024L)
            )
        } finally {
            manager.release()
        }
    }

    @Test
    fun v140ExtensionlessSignedCdnAndQueryParamProgressiveDetectionWorkSafely() {
        // Query-param extension hints (e.g. signed R2/S3/TorBox URLs)
        assertTrue(
            com.example.player.HlsSegmentIndex.isProgressiveVideoUrl(
                android.net.Uri.parse("https://cdn.torbox.app/dl/abc123?filename=interstellar.mkv&sig=xyz")
            )
        )
        assertTrue(
            com.example.player.HlsSegmentIndex.isProgressiveVideoUrl(
                android.net.Uri.parse("https://files.example.com/stream/movie.m4v?token=1")
            )
        )
        assertTrue(
            !com.example.player.HlsSegmentIndex.isProgressiveVideoUrl(
                android.net.Uri.parse("https://cdn.example.com/dl/987654?sig=opaque")
            )
        )

        // Response-header detection for extensionless video/* and large octet-stream responses
        assertTrue(
            com.example.player.HlsSegmentIndex.isLikelyProgressiveVideoResponse(
                headers = mapOf(
                    "Accept-Ranges" to listOf("bytes"),
                    "Content-Type" to listOf("video/x-matroska")
                ),
                contentLength = 50L * 1024L * 1024L,
                minChunkBytes = 2L * 1024L * 1024L
            )
        )
        assertTrue(
            com.example.player.HlsSegmentIndex.isLikelyProgressiveVideoResponse(
                headers = mapOf(
                    "Accept-Ranges" to listOf("bytes"),
                    "Content-Type" to listOf("application/octet-stream")
                ),
                contentLength = 12L * 1024L * 1024L,
                minChunkBytes = 2L * 1024L * 1024L
            )
        )
        // Small octet-stream or HLS playlist or non-range response must NEVER be promoted
        assertTrue(
            !com.example.player.HlsSegmentIndex.isLikelyProgressiveVideoResponse(
                headers = mapOf(
                    "Accept-Ranges" to listOf("bytes"),
                    "Content-Type" to listOf("application/octet-stream")
                ),
                contentLength = 3L * 1024L * 1024L,
                minChunkBytes = 2L * 1024L * 1024L
            )
        )
        assertTrue(
            !com.example.player.HlsSegmentIndex.isLikelyProgressiveVideoResponse(
                headers = mapOf(
                    "Accept-Ranges" to listOf("bytes"),
                    "Content-Type" to listOf("application/vnd.apple.mpegurl")
                ),
                contentLength = 50L * 1024L * 1024L,
                minChunkBytes = 2L * 1024L * 1024L
            )
        )
    }

    @Test
    fun v140ExternalAudioPrefetchConfigAndManifestPrewarmWithDebounceWork() {
        val extCfg = com.example.player.ParallelPrefetchConfig.forExternalAudio()
        assertEquals(2, extCfg.hlsPrefetchAheadCount)
        assertEquals(4 * 1024 * 1024, extCfg.hlsMaxCacheBytes)
        assertEquals(2 * 1024 * 1024, extCfg.hlsMaxSingleSegmentBytes)
        assertEquals(1, extCfg.workerThreads)

        // Live local HttpServer verification of prewarmMediaManifest() + custom headers + 60s debounce
        val manifestGetHits = java.util.concurrent.atomic.AtomicInteger(0)
        val receivedToken = java.util.concurrent.atomic.AtomicReference<String?>(null)
        val server = com.sun.net.httpserver.HttpServer.create(java.net.InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/") { ex ->
            val body = "#EXTM3U\n#EXTINF:6.0,\nseg0.m4s\n".toByteArray()
            if (ex.requestMethod.equals("GET", ignoreCase = true) && ex.requestURI.path.endsWith(".m3u8")) {
                manifestGetHits.incrementAndGet()
                receivedToken.set(ex.requestHeaders.getFirst("X-Prewarm-Token"))
                ex.sendResponseHeaders(200, body.size.toLong())
                ex.responseBody.use { it.write(body) }
            } else {
                ex.sendResponseHeaders(200, -1L)
                ex.close()
            }
        }
        server.start()
        try {
            val port = server.address.port
            val manifestUrl = "http://127.0.0.1:$port/ep2/master.m3u8?v=40"
            val client = okhttp3.OkHttpClient()
            var fakeNowMs = 100_000L

            com.example.player.StreamingNetworkEngine.prewarmMediaManifest(
                mediaUrl = manifestUrl,
                okHttpClient = client,
                headers = mapOf("X-Prewarm-Token" to "cine-v140"),
                clockMs = { fakeNowMs }
            )
            val deadline = System.currentTimeMillis() + 3_000L
            while (manifestGetHits.get() < 1 && System.currentTimeMillis() < deadline) {
                Thread.sleep(25L)
            }
            assertEquals("Manifest prewarm must execute bounded GET for .m3u8", 1, manifestGetHits.get())
            assertEquals("cine-v140", receivedToken.get())

            // Calling again within 60s cooldown must be debounced (still 1 hit)
            fakeNowMs += 10_000L
            com.example.player.StreamingNetworkEngine.prewarmMediaManifest(
                mediaUrl = manifestUrl,
                okHttpClient = client,
                headers = mapOf("X-Prewarm-Token" to "cine-v140"),
                clockMs = { fakeNowMs }
            )
            Thread.sleep(150L)
            assertEquals("Repeat manifest prewarm within 60s must be debounced", 1, manifestGetHits.get())
        } finally {
            server.stop(0)
        }

        assertReleaseMetadata()
    }
}
