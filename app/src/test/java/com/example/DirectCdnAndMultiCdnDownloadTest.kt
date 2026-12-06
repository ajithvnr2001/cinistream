package com.example

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.AppDatabase
import com.example.model.StreamFormat
import com.example.player.CdnMirrorResolver
import com.example.player.DownloadDiagnostics
import com.example.player.OfflineDownloadManager
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.net.InetSocketAddress
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class DirectCdnAndMultiCdnDownloadTest {

    @Test
    fun contentDispositionAndMimeSniffing_resolvesTrueContainerForExtensionlessSignedLinks() {
        val torboxUrl = "https://nexus-080.indi.tb-cdn.pw/dld/859b39a4-8ee8-49fb-aff7-93c2bb227df2?token=eyJhbGciOiJIUzI1NiJ9.payload.sig"

        assertEquals(
            "mkv",
            DownloadDiagnostics.resolveContainerExtension(
                format = StreamFormat.AUTO,
                sourceUrl = torboxUrl,
                finalUrl = torboxUrl,
                contentType = "application/octet-stream",
                contentDisposition = "attachment; filename=\"Dune.Part.Two.2024.2160p.REMUX.mkv\""
            )
        )
        assertEquals(
            "mkv",
            DownloadDiagnostics.resolveContainerExtension(
                format = StreamFormat.AUTO,
                sourceUrl = torboxUrl,
                finalUrl = torboxUrl,
                contentType = "application/octet-stream",
                contentDisposition = "attachment; filename*=UTF-8''Movie%204K%20HDR.mkv"
            )
        )
        assertEquals(
            "webm",
            DownloadDiagnostics.resolveContainerExtension(
                format = StreamFormat.AUTO,
                sourceUrl = torboxUrl,
                finalUrl = torboxUrl,
                contentType = "video/webm; charset=binary",
                contentDisposition = null
            )
        )
        assertEquals(
            "mp4",
            DownloadDiagnostics.resolveContainerExtension(
                format = StreamFormat.AUTO,
                sourceUrl = torboxUrl,
                finalUrl = torboxUrl,
                contentType = "application/octet-stream",
                contentDisposition = null
            )
        )
    }

    @Test
    fun dynamicStorageValidation_allowsFilesOver8GbWhenSpaceAvailable_andRejectsWhenLow() {
        val gb = 1024L * 1024L * 1024L

        // 14 GB 4K remux succeeds when 32 GB is free (old hard 8 GB cap would have failed!)
        assertNull(
            DownloadDiagnostics.validateFreeStorage(
                requiredBytes = 14L * gb,
                availableBytes = 32L * gb
            )
        )

        // 14 GB file fails cleanly when only 6 GB is free
        val lowSpaceError = DownloadDiagnostics.validateFreeStorage(
            requiredBytes = 14L * gb,
            availableBytes = 6L * gb
        )
        assertTrue(
            "Expected clear storage error, got: $lowSpaceError",
            lowSpaceError != null && lowSpaceError.contains("Not enough free storage") && lowSpaceError.contains("14.0 GB")
        )

        // > 64 GB sanity ceiling rejected cleanly
        val hugeError = DownloadDiagnostics.validateFreeStorage(
            requiredBytes = 80L * gb,
            availableBytes = 200L * gb
        )
        assertTrue(hugeError != null && hugeError.contains("64.0 GB"))
    }

    @Test
    fun errorClassification_mapsHttpCodesAndMultiMirrorExhaustionToPlainEnglish() {
        assertEquals(
            "Link token expired or blocked (HTTP 403)",
            DownloadDiagnostics.classifyDownloadError(IllegalStateException("HTTP 403"), attemptedMirrors = 1)
        )
        assertEquals(
            "CDN rate-limited (HTTP 429) · pause playback or retry",
            DownloadDiagnostics.classifyDownloadError(IllegalStateException("HTTP 429"), attemptedMirrors = 1)
        )
        assertEquals(
            "All 3 CDN mirrors failed · Link token expired or blocked (HTTP 403)",
            DownloadDiagnostics.classifyDownloadError(IllegalStateException("HTTP 403"), attemptedMirrors = 3)
        )
        assertEquals(
            "File removed or expired on CDN (HTTP 404)",
            DownloadDiagnostics.classifyDownloadError(IllegalStateException("Segment HTTP 404"), attemptedMirrors = 1)
        )
    }

    @Test
    fun activeMirrorFirstAndMixedFormatResolution_preventsHlsFormatLeakOntoDirectMirror() {
        val ordered = CdnMirrorResolver.orderActiveMirrorFirst(
            primaryUrl = "https://cdn1.example.com/movie/master.m3u8",
            activeUrl = "https://nexus-080.indi.tb-cdn.pw/dld/uuid?token=abc",
            itemMirrors = listOf(
                "https://nexus-080.indi.tb-cdn.pw/dld/uuid?token=abc",
                "https://cdn3.example.com/movie/backup.mkv"
            )
        )
        assertEquals(
            listOf(
                "https://nexus-080.indi.tb-cdn.pw/dld/uuid?token=abc",
                "https://cdn1.example.com/movie/master.m3u8",
                "https://cdn3.example.com/movie/backup.mkv"
            ),
            ordered
        )

        // Switching from HLS Node 1 to an extensionless TorBox mirror must NOT inherit StreamFormat.M3U8
        assertEquals(
            StreamFormat.AUTO,
            CdnMirrorResolver.resolveMirrorStreamFormat(
                targetUrl = "https://nexus-080.indi.tb-cdn.pw/dld/uuid?token=abc",
                fallbackFormat = StreamFormat.M3U8,
                isFailoverSwitch = true
            )
        )
        assertEquals(
            StreamFormat.MKV,
            CdnMirrorResolver.resolveMirrorStreamFormat(
                targetUrl = "https://cdn3.example.com/movie/backup.mkv",
                fallbackFormat = StreamFormat.M3U8,
                isFailoverSwitch = true
            )
        )
    }

    @Test
    fun extensionlessSignedCdnLink_uses64KbRangeProbeAndSavesTrueMkvExtension() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        val payload = ByteArray(128 * 1024) { idx -> ((idx * 31) and 0xFF).toByte() }
        val recordedInspectRangeHeader = AtomicReference<String?>()

        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.executor = Executors.newCachedThreadPool()
        server.createContext("/dld/859b39a4-8ee8-49fb-aff7-93c2bb227df2") { exchange ->
            val range = exchange.requestHeaders.getFirst("Range")
            if (recordedInspectRangeHeader.get() == null) {
                recordedInspectRangeHeader.set(range)
            }
            exchange.responseHeaders.add("Content-Type", "application/octet-stream")
            exchange.responseHeaders.add("Content-Disposition", "attachment; filename=\"Sample.4K.HDR.mkv\"")
            exchange.responseHeaders.add("Accept-Ranges", "bytes")
            if (range != null && range.startsWith("bytes=")) {
                val parts = range.removePrefix("bytes=").split("-")
                val start = parts[0].toLong()
                val end = parts.getOrNull(1)?.toLongOrNull()?.coerceAtMost(payload.lastIndex.toLong())
                    ?: payload.lastIndex.toLong()
                val slice = payload.copyOfRange(start.toInt(), end.toInt() + 1)
                exchange.responseHeaders.add("Content-Range", "bytes $start-$end/${payload.size}")
                exchange.sendResponseHeaders(206, slice.size.toLong())
                exchange.responseBody.use { it.write(slice) }
            } else {
                exchange.sendResponseHeaders(200, payload.size.toLong())
                exchange.responseBody.use { it.write(payload) }
            }
        }
        server.start()

        try {
            val manager = OfflineDownloadManager(context, db.offlineDownloadDao(), OkHttpClient())
            val signedUrl = "http://127.0.0.1:${server.address.port}/dld/859b39a4-8ee8-49fb-aff7-93c2bb227df2?token=eyJhbGciOiJIUzI1NiJ9.abc.def"

            // 1. Inspection must send bounded 64 KB Range header and return emptyList() immediately
            val options = manager.inspectDownloadOptions(sourceUrl = signedUrl, format = StreamFormat.AUTO)
            assertTrue(options.isEmpty())
            assertEquals("bytes=0-65535", recordedInspectRangeHeader.get())

            // 2. Download must save as .mkv (from Content-Disposition) with byte-for-byte integrity
            manager.enqueueDownload(title = "Signed TorBox Movie", sourceUrl = signedUrl, format = StreamFormat.AUTO)
            val completed = awaitTerminalDownload(db, signedUrl)
            assertEquals(OfflineDownloadManager.STATUS_COMPLETED, completed.status)
            assertTrue("Expected .mkv extension, got ${completed.localFilePath}", completed.localFilePath.endsWith(".mkv"))
            assertArrayEquals(payload, File(completed.localFilePath).readBytes())
        } finally {
            server.stop(0)
            db.close()
        }
    }

    @Test
    fun parallel4xMultiChunk_rateLimited429AndIgnoredRange200_autoFallbackTo1xWithoutCorruption() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()

        // 4.5 MB payload (> 4 MB MIN_MULTICHUNK_BYTES threshold to trigger 4x chunk engine)
        val payloadSize = (4 * 1024 * 1024) + (512 * 1024)
        val payload = ByteArray(payloadSize) { idx -> ((idx * 17 + (idx ushr 8)) and 0xFF).toByte() }
        val rateLimitHits = AtomicInteger(0)
        val ignoredRangeHits = AtomicInteger(0)

        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.executor = Executors.newCachedThreadPool()

        // Endpoint A: Probe (bytes=0-0) returns 206, parallel chunk ranges get 429, plain GET returns 200
        server.createContext("/torbox-429") { exchange ->
            val range = exchange.requestHeaders.getFirst("Range")
            exchange.responseHeaders.add("Content-Type", "video/x-matroska")
            when {
                range == "bytes=0-0" -> {
                    exchange.responseHeaders.add("Content-Range", "bytes 0-0/${payload.size}")
                    exchange.sendResponseHeaders(206, 1L)
                    exchange.responseBody.use { it.write(byteArrayOf(payload[0])) }
                }
                range != null -> {
                    rateLimitHits.incrementAndGet()
                    exchange.responseHeaders.add("Retry-After", "1")
                    exchange.sendResponseHeaders(429, -1L)
                    exchange.responseBody.close()
                }
                else -> {
                    exchange.sendResponseHeaders(200, payload.size.toLong())
                    exchange.responseBody.use { it.write(payload) }
                }
            }
        }

        // Endpoint B: Probe (bytes=0-0) returns 206, chunk ranges ignore Range and return 200 OK
        server.createContext("/ignore-range-200") { exchange ->
            val range = exchange.requestHeaders.getFirst("Range")
            exchange.responseHeaders.add("Content-Type", "video/mp4")
            when {
                range == "bytes=0-0" -> {
                    exchange.responseHeaders.add("Content-Range", "bytes 0-0/${payload.size}")
                    exchange.sendResponseHeaders(206, 1L)
                    exchange.responseBody.use { it.write(byteArrayOf(payload[0])) }
                }
                range != null -> {
                    ignoredRangeHits.incrementAndGet()
                    exchange.sendResponseHeaders(200, payload.size.toLong())
                    exchange.responseBody.use { it.write(payload) }
                }
                else -> {
                    exchange.sendResponseHeaders(200, payload.size.toLong())
                    exchange.responseBody.use { it.write(payload) }
                }
            }
        }
        server.start()

        try {
            val manager = OfflineDownloadManager(context, db.offlineDownloadDao(), OkHttpClient())
            val url429 = "http://127.0.0.1:${server.address.port}/torbox-429?token=jwt"
            manager.enqueueDownload("Rate Limited 4K", url429, StreamFormat.AUTO)
            val done429 = awaitTerminalDownload(db, url429)
            assertEquals("Expected COMPLETED after 4x->1x fallback, error=${done429.errorMessage}", OfflineDownloadManager.STATUS_COMPLETED, done429.status)
            assertTrue("Should have attempted parallel chunks and hit 429", rateLimitHits.get() > 0)
            assertArrayEquals(payload, File(done429.localFilePath).readBytes())

            val url200 = "http://127.0.0.1:${server.address.port}/ignore-range-200?token=jwt"
            manager.enqueueDownload("Strict 206 Fallback", url200, StreamFormat.AUTO)
            val done200 = awaitTerminalDownload(db, url200)
            assertEquals("Expected COMPLETED after strict 206 fallback, error=${done200.errorMessage}", OfflineDownloadManager.STATUS_COMPLETED, done200.status)
            assertTrue("Should have detected HTTP 200 on range chunk", ignoredRangeHits.get() > 0)
            assertArrayEquals(payload, File(done200.localFilePath).readBytes())
        } finally {
            server.stop(0)
            db.close()
        }
    }

    @Test
    fun multiCdnDownloadAndInspection_failOverAcrossMirrorsAndShowClearAggregatedErrorWhenAllFail() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        val backupPayload = ByteArray(96 * 1024) { idx -> ((idx * 13) and 0xFF).toByte() }
        val mirror1Hits = AtomicInteger(0)
        val mirror2Hits = AtomicInteger(0)

        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.executor = Executors.newCachedThreadPool()

        // Dead HLS primary (403 expired token)
        server.createContext("/dead-primary/master.m3u8") { exchange ->
            mirror1Hits.incrementAndGet()
            exchange.sendResponseHeaders(403, -1L)
            exchange.responseBody.close()
        }

        // Healthy direct progressive backup mirror (mixed HLS -> MKV failover)
        server.createContext("/working-backup/dld/video") { exchange ->
            mirror2Hits.incrementAndGet()
            val range = exchange.requestHeaders.getFirst("Range")
            exchange.responseHeaders.add("Content-Type", "video/x-matroska")
            if (range == "bytes=0-0") {
                exchange.responseHeaders.add("Content-Range", "bytes 0-0/${backupPayload.size}")
                exchange.sendResponseHeaders(206, 1L)
                exchange.responseBody.use { it.write(byteArrayOf(backupPayload[0])) }
            } else {
                exchange.sendResponseHeaders(200, backupPayload.size.toLong())
                exchange.responseBody.use { it.write(backupPayload) }
            }
        }

        // Dead backup mirror (403) for all-mirrors-failed error verification
        server.createContext("/dead-backup-2/stream.mp4") { exchange ->
            exchange.sendResponseHeaders(403, -1L)
            exchange.responseBody.close()
        }

        // Healthy HLS backup mirror for inspection failover test
        server.createContext("/working-hls/master.m3u8") { exchange ->
            val master = """
                #EXTM3U
                #EXT-X-STREAM-INF:BANDWIDTH=5000000,RESOLUTION=1920x1080
                1080p.m3u8
                #EXT-X-STREAM-INF:BANDWIDTH=2000000,RESOLUTION=1280x720
                720p.m3u8
            """.trimIndent().toByteArray()
            exchange.responseHeaders.add("Content-Type", "application/vnd.apple.mpegurl")
            exchange.sendResponseHeaders(200, master.size.toLong())
            exchange.responseBody.use { it.write(master) }
        }
        server.createContext("/working-hls/1080p.m3u8") { exchange ->
            val variant = "#EXTM3U\n#EXTINF:10.0,\nseg0.ts\n#EXT-X-ENDLIST\n".toByteArray()
            exchange.responseHeaders.add("Content-Type", "application/vnd.apple.mpegurl")
            exchange.sendResponseHeaders(200, variant.size.toLong())
            exchange.responseBody.use { it.write(variant) }
        }
        server.start()

        try {
            val manager = OfflineDownloadManager(context, db.offlineDownloadDao(), OkHttpClient())
            val port = server.address.port
            val deadPrimary = "http://127.0.0.1:$port/dead-primary/master.m3u8"
            val workingBackup = "http://127.0.0.1:$port/working-backup/dld/video?token=fresh"
            val workingHlsBackup = "http://127.0.0.1:$port/working-hls/master.m3u8"
            val deadBackup2 = "http://127.0.0.1:$port/dead-backup-2/stream.mp4"

            // 1. HLS quality inspection fails over from dead 403 primary to working HLS backup mirror
            val inspected = manager.inspectDownloadOptions(
                sourceUrl = deadPrimary,
                format = StreamFormat.M3U8,
                mirrorUrls = listOf(workingHlsBackup)
            )
            assertEquals(2, inspected.size)
            assertTrue(inspected.any { it.height == 1080 })
            assertTrue(inspected.any { it.height == 720 })

            // 2. Mixed-format download fails over from dead HLS primary to direct MKV backup mirror
            manager.enqueueDownload(
                title = "Multi-CDN Film",
                sourceUrl = deadPrimary,
                format = StreamFormat.M3U8,
                mirrorUrls = listOf(workingBackup)
            )
            val completed = awaitTerminalDownload(db, deadPrimary)
            assertEquals("Expected mirror failover completion, error=${completed.errorMessage}", OfflineDownloadManager.STATUS_COMPLETED, completed.status)
            assertTrue(mirror1Hits.get() > 0)
            assertTrue(mirror2Hits.get() > 0)
            assertTrue(completed.localFilePath.endsWith(".mkv"))
            assertArrayEquals(backupPayload, File(completed.localFilePath).readBytes())

            // 3. When all mirrors fail, surface clear plain-English error naming mirror count + cause
            val allDeadPrimary = "http://127.0.0.1:$port/dead-primary/master.m3u8?case=all_fail"
            manager.enqueueDownload(
                title = "Expired Multi-CDN Film",
                sourceUrl = allDeadPrimary,
                format = StreamFormat.M3U8,
                mirrorUrls = listOf(deadBackup2)
            )
            val failed = awaitTerminalDownload(db, allDeadPrimary)
            assertEquals(OfflineDownloadManager.STATUS_FAILED, failed.status)
            val msg = failed.errorMessage.orEmpty()
            assertTrue("Expected multi-mirror expired error, got: $msg", msg.contains("All 2 CDN mirrors failed"))
            assertTrue("Expected HTTP 403 reason, got: $msg", msg.contains("Link token expired or blocked (HTTP 403)"))
        } finally {
            server.stop(0)
            db.close()
        }
    }

    @Test
    fun insufficientStorage_failsImmediatelyWithoutRetryingOtherMirrors() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        val mirror2Hits = AtomicInteger(0)

        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.executor = Executors.newCachedThreadPool()
        server.createContext("/huge-primary") { exchange ->
            exchange.responseHeaders.add("Content-Type", "video/x-matroska")
            // Report 12 GB file via Content-Range
            exchange.responseHeaders.add("Content-Range", "bytes 0-0/12884901888")
            exchange.sendResponseHeaders(206, 1L)
            exchange.responseBody.use { it.write(byteArrayOf(0x1A)) }
        }
        server.createContext("/huge-backup") { exchange ->
            mirror2Hits.incrementAndGet()
            exchange.sendResponseHeaders(404, -1L)
            exchange.responseBody.close()
        }
        server.start()

        try {
            val manager = OfflineDownloadManager(context, db.offlineDownloadDao(), OkHttpClient())
            // Simulate only 2 GB free storage on device
            manager.availableStorageBytesProvider = { 2L * 1024L * 1024L * 1024L }

            val primary = "http://127.0.0.1:${server.address.port}/huge-primary"
            val backup = "http://127.0.0.1:${server.address.port}/huge-backup"
            manager.enqueueDownload(
                title = "Huge 4K Remux",
                sourceUrl = primary,
                format = StreamFormat.AUTO,
                mirrorUrls = listOf(backup)
            )
            val failed = awaitTerminalDownload(db, primary)
            assertEquals(OfflineDownloadManager.STATUS_FAILED, failed.status)
            assertTrue(
                "Expected clear free storage message, got: ${failed.errorMessage}",
                failed.errorMessage.orEmpty().contains("Not enough free storage")
            )
            assertFalse("Should not waste bandwidth retrying mirror 2 when disk is full", mirror2Hits.get() > 0)
        } finally {
            server.stop(0)
            db.close()
        }
    }

    private suspend fun awaitTerminalDownload(
        db: AppDatabase,
        sourceUrl: String,
        timeoutMs: Long = 15_000L
    ): com.example.data.OfflineDownloadEntity {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            val entity = db.offlineDownloadDao().getBySourceUrl(sourceUrl)
            if (entity != null &&
                (entity.status == OfflineDownloadManager.STATUS_COMPLETED ||
                    entity.status == OfflineDownloadManager.STATUS_FAILED ||
                    entity.status == OfflineDownloadManager.STATUS_CANCELLED)
            ) {
                return entity
            }
            delay(50L)
        }
        return requireNotNull(db.offlineDownloadDao().getBySourceUrl(sourceUrl)) {
            "Download did not reach terminal state within ${timeoutMs}ms"
        }
    }
}
