package com.example.player

import java.io.File
import java.io.RandomAccessFile
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToLong

enum class MkvTrackKind {
    VIDEO,
    AUDIO,
    SUBTITLE,
    OTHER
}

data class MkvTrackTimingInfo(
    val trackNumber: Int,
    val trackUid: Long,
    val kind: MkvTrackKind,
    val codecId: String = "",
    val language: String = "",
    val name: String = "",
    val defaultDurationNs: Long = 0L,
    val codecDelayNs: Long = 0L,
    val tagDurationMs: Long = 0L,
    val numberOfFrames: Long = 0L
) {
    val fps: Double
        get() = if (defaultDurationNs > 0L) 1_000_000_000.0 / defaultDurationNs.toDouble() else 0.0

    val displayLabel: String
        get() {
            val lang = language.takeIf { it.isNotBlank() }?.uppercase(Locale.US)
            val title = name.takeIf { it.isNotBlank() }
            return when {
                title != null && lang != null && !title.contains(lang, ignoreCase = true) -> "$lang · $title"
                title != null -> title
                lang != null -> "$lang Track #$trackNumber"
                else -> "${kind.name.lowercase(Locale.US).replaceFirstChar { it.uppercase() }} #$trackNumber"
            }
        }
}

enum class FpsDriftKind(
    val label: String,
    val driftRatioPerSecond: Double,
    val speedCorrectionFactor: Float
) {
    NONE("None", 0.0, 1.0f),
    FILM_24_VS_23976(
        label = "24.000 vs 23.976 fps (+0.1% drift)",
        driftRatioPerSecond = 0.001, // audio drifts ~1.0 ms/sec late relative to 24.000 fps video
        speedCorrectionFactor = 0.999f
    ),
    FILM_23976_VS_24(
        label = "23.976 vs 24.000 fps (-0.1% drift)",
        driftRatioPerSecond = -0.001,
        speedCorrectionFactor = 1.001f
    ),
    PAL_25_VS_23976(
        label = "25.000 PAL vs 23.976 fps (+4.27% drift)",
        driftRatioPerSecond = (25.0 / (24000.0 / 1001.0)) - 1.0,
        speedCorrectionFactor = ((24000.0 / 1001.0) / 25.0).toFloat()
    )
}

data class TrackDurationDelta(
    val track: MkvTrackTimingInfo,
    val deltaVsVideoMs: Long,
    val ratioVsVideo: Double
)

data class MkvSyncAuditResult(
    val inspected: Boolean = false,
    val isMatroska: Boolean = false,
    val containerDurationMs: Long = 0L,
    val videoTrack: MkvTrackTimingInfo? = null,
    val audioTracks: List<MkvTrackTimingInfo> = emptyList(),
    val subtitleTracks: List<MkvTrackTimingInfo> = emptyList(),
    val audioDeltas: List<TrackDurationDelta> = emptyList(),
    val maxAudioVideoDurationDeltaMs: Long = 0L,
    val fpsDriftKind: FpsDriftKind = FpsDriftKind.NONE,
    val summary: String = "",
    val hasSyncWarning: Boolean = false
) {
    /**
     * Computes estimated progressive drift at [positionMs] if [fpsDriftKind] != [FpsDriftKind.NONE].
     * Negative means audio is falling behind video (needs negative audio delay to pull audio earlier).
     */
    fun estimatedProgressiveDriftMsAt(positionMs: Long): Long {
        if (fpsDriftKind == FpsDriftKind.NONE || positionMs <= 0L) return 0L
        return -(positionMs.toDouble() * fpsDriftKind.driftRatioPerSecond).roundToLong()
    }
}

/**
 * Lightweight, pure-Kotlin Matroska (MKV/WebM) EBML header & tail-tag sync auditor.
 *
 * Reads ONLY the first 64 KB (`Info` + `Tracks`) and final 64 KB (`Tags` with `DURATION` /
 * `NUMBER_OF_FRAMES` statistics written by `mkvmerge`) via two tiny HTTP Range requests (128 KB
 * total even on a 5+ GB movie) or local file seeks — completing in <250 ms without touching playback.
 */
object MkvSyncInspector {

    private const val PEEK_BYTES = 65_536
    private const val CONNECT_TIMEOUT_MS = 4_000
    private const val READ_TIMEOUT_MS = 5_000

    // Standard Matroska / EBML Element IDs
    private const val ID_EBML = 0x1A45DFA3L
    private const val ID_SEGMENT = 0x18538067L
    private const val ID_INFO = 0x1549A966L
    private const val ID_TIMECODE_SCALE = 0x2AD7B1L
    private const val ID_DURATION = 0x4489L

    private const val ID_TRACKS = 0x1654AE6BL
    private const val ID_TRACK_ENTRY = 0xAEL
    private const val ID_TRACK_NUMBER = 0xD7L
    private const val ID_TRACK_UID = 0x73C5L
    private const val ID_TRACK_TYPE = 0x83L
    private const val ID_DEFAULT_DURATION = 0x23E383L
    private const val ID_CODEC_ID = 0x86L
    private const val ID_CODEC_DELAY = 0x56AAL
    private const val ID_LANGUAGE = 0x22B59CL
    private const val ID_LANGUAGE_BCP47 = 0x22B59DL
    private const val ID_NAME = 0x536EL

    private const val ID_TAGS = 0x1254C367L
    private const val ID_TAG = 0x7373L
    private const val ID_TARGETS = 0x63C0L
    private const val ID_TARGET_TRACK_UID = 0x63C5L
    private const val ID_SIMPLE_TAG = 0x67C8L
    private const val ID_TAG_NAME = 0x45A3L
    private const val ID_TAG_STRING = 0x4487L

    private val EBML_MAGIC = byteArrayOf(0x1A, 0x45, 0xDF.toByte(), 0xA3.toByte())
    private val TAGS_SIG = byteArrayOf(0x12, 0x54, 0xC3.toByte(), 0x67)

    fun isCandidateMkvUri(uri: String): Boolean {
        val clean = uri.substringBefore('?').substringBefore('#').lowercase(Locale.US)
        return clean.endsWith(".mkv") || clean.endsWith(".webm") || clean.endsWith(".mka")
    }

    /**
     * Inspects an HTTP(S) or local `file://` MKV stream by peeking head + tail 64 KB chunks.
     * Safe to invoke on `Dispatchers.IO`; never throws.
     */
    fun inspectUri(
        uri: String,
        headers: Map<String, String> = emptyMap()
    ): MkvSyncAuditResult {
        if (uri.isBlank()) return MkvSyncAuditResult()
        return runCatching {
            when {
                uri.startsWith("http://", ignoreCase = true) ||
                    uri.startsWith("https://", ignoreCase = true) -> inspectHttpUrl(uri, headers)
                uri.startsWith("file://", ignoreCase = true) -> inspectLocalFile(File(uri.removePrefix("file://")))
                uri.startsWith("/") -> inspectLocalFile(File(uri))
                else -> MkvSyncAuditResult()
            }
        }.getOrDefault(MkvSyncAuditResult())
    }

    private fun inspectLocalFile(file: File): MkvSyncAuditResult {
        if (!file.exists() || !file.isFile || file.length() < 64L) return MkvSyncAuditResult()
        val totalSize = file.length()
        val headLen = minOf(totalSize, PEEK_BYTES.toLong()).toInt()
        val head = ByteArray(headLen)
        val tail: ByteArray?
        RandomAccessFile(file, "r").use { raf ->
            raf.seek(0L)
            raf.readFully(head)
            tail = if (totalSize > PEEK_BYTES.toLong()) {
                val tailLen = minOf(totalSize - headLen, PEEK_BYTES.toLong()).toInt()
                val buf = ByteArray(tailLen)
                raf.seek(totalSize - tailLen)
                raf.readFully(buf)
                buf
            } else {
                null
            }
        }
        return parseFromChunks(headBytes = head, tailBytes = tail)
    }

    private fun inspectHttpUrl(url: String, headers: Map<String, String>): MkvSyncAuditResult {
        val (headBytes, totalLength) = fetchHttpRange(url, 0L, PEEK_BYTES - 1L, headers)
            ?: return MkvSyncAuditResult()
        if (!startsWithEbmlMagic(headBytes)) {
            return MkvSyncAuditResult(inspected = true, isMatroska = false)
        }
        val tailBytes = if (totalLength != null && totalLength > PEEK_BYTES.toLong()) {
            val tailStart = (totalLength - PEEK_BYTES.toLong()).coerceAtLeast(PEEK_BYTES.toLong())
            fetchHttpRange(url, tailStart, totalLength - 1L, headers)?.first
        } else {
            null
        }
        return parseFromChunks(headBytes = headBytes, tailBytes = tailBytes)
    }

    private fun fetchHttpRange(
        urlStr: String,
        startByte: Long,
        endByte: Long,
        headers: Map<String, String>
    ): Pair<ByteArray, Long?>? {
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                instanceFollowRedirects = true
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = READ_TIMEOUT_MS
                setRequestProperty("Range", "bytes=$startByte-$endByte")
                setRequestProperty("User-Agent", CinePlayerManager.DEFAULT_USER_AGENT)
                headers.forEach { (k, v) ->
                    if (!k.equals("Range", ignoreCase = true)) {
                        setRequestProperty(k, v)
                    }
                }
            }
            val code = conn.responseCode
            if (code != HttpURLConnection.HTTP_PARTIAL && code != HttpURLConnection.HTTP_OK) {
                return null
            }
            val contentRange = conn.getHeaderField("Content-Range")
            val totalLen = parseTotalLengthFromContentRange(contentRange)
                ?: conn.contentLengthLong.takeIf { code == HttpURLConnection.HTTP_OK && it > 0L }
            val maxRead = (endByte - startByte + 1L).coerceAtMost(PEEK_BYTES.toLong()).toInt()
            val out = ByteArray(maxRead)
            var offset = 0
            conn.inputStream.use { stream ->
                while (offset < maxRead) {
                    val read = stream.read(out, offset, maxRead - offset)
                    if (read <= 0) break
                    offset += read
                }
            }
            val trimmed = if (offset == out.size) out else out.copyOf(offset)
            trimmed to totalLen
        } catch (_: Throwable) {
            null
        } finally {
            conn?.disconnect()
        }
    }

    internal fun parseTotalLengthFromContentRange(header: String?): Long? {
        if (header.isNullOrBlank()) return null
        val slash = header.indexOf('/')
        if (slash < 0 || slash >= header.lastIndex) return null
        return header.substring(slash + 1).trim().toLongOrNull()?.takeIf { it > 0L }
    }

    fun startsWithEbmlMagic(bytes: ByteArray): Boolean {
        if (bytes.size < 4) return false
        return bytes[0] == EBML_MAGIC[0] &&
            bytes[1] == EBML_MAGIC[1] &&
            bytes[2] == EBML_MAGIC[2] &&
            bytes[3] == EBML_MAGIC[3]
    }

    /**
     * Pure deterministic EBML parser operating on head + optional tail byte chunks.
     * Directly unit-testable without network I/O.
     */
    fun parseFromChunks(headBytes: ByteArray, tailBytes: ByteArray? = null): MkvSyncAuditResult {
        if (!startsWithEbmlMagic(headBytes)) {
            return MkvSyncAuditResult(inspected = true, isMatroska = false)
        }

        var timecodeScaleNs = 1_000_000L
        var rawDurationTicks = 0.0
        val parsedTracks = mutableListOf<MutableTrack>()
        val tagDurationsByUid = LinkedHashMap<Long, Long>()
        val tagFramesByUid = LinkedHashMap<Long, Long>()

        // Walk top-level EBML -> Segment -> Info / Tracks / Tags in headBytes
        val headReader = EbmlReader(headBytes, 0, headBytes.size)
        while (headReader.hasRemaining()) {
            val elem = headReader.readElementHeader() ?: break
            when (elem.id) {
                ID_EBML -> headReader.skipElement(elem)
                ID_SEGMENT -> {
                    val segEnd = minOf(headBytes.size, elem.contentEnd(headBytes.size))
                    val segReader = EbmlReader(headBytes, elem.dataStart, segEnd)
                    while (segReader.hasRemaining()) {
                        val child = segReader.readElementHeader() ?: break
                        val childEnd = minOf(segEnd, child.contentEnd(segEnd))
                        when (child.id) {
                            ID_INFO -> {
                                val (scale, dur) = parseInfo(headBytes, child.dataStart, childEnd)
                                if (scale > 0L) timecodeScaleNs = scale
                                if (dur > 0.0) rawDurationTicks = dur
                            }
                            ID_TRACKS -> {
                                parseTracks(headBytes, child.dataStart, childEnd, parsedTracks)
                            }
                            ID_TAGS -> {
                                parseTags(headBytes, child.dataStart, childEnd, tagDurationsByUid, tagFramesByUid)
                            }
                        }
                        segReader.position = childEnd
                    }
                    break
                }
                else -> headReader.skipElement(elem)
            }
        }

        // Scan tailBytes for the `Tags` master element (0x1254C367) where mkvmerge writes _STATISTICS_TAGS
        if (tailBytes != null && tailBytes.size >= 8) {
            var searchIdx = 0
            while (searchIdx <= tailBytes.size - 4) {
                val found = indexOfSignature(tailBytes, TAGS_SIG, searchIdx)
                if (found < 0) break
                val r = EbmlReader(tailBytes, found, tailBytes.size)
                val elem = r.readElementHeader()
                if (elem != null && elem.id == ID_TAGS && elem.size in 4L..tailBytes.size.toLong()) {
                    val end = minOf(tailBytes.size, elem.contentEnd(tailBytes.size))
                    parseTags(tailBytes, elem.dataStart, end, tagDurationsByUid, tagFramesByUid)
                }
                searchIdx = found + 4
            }
        }

        val containerDurationMs = if (rawDurationTicks > 0.0) {
            ((rawDurationTicks * timecodeScaleNs.toDouble()) / 1_000_000.0).roundToLong()
        } else {
            0L
        }

        val tracks = parsedTracks.map { t ->
            MkvTrackTimingInfo(
                trackNumber = t.trackNumber,
                trackUid = t.trackUid,
                kind = when (t.trackType) {
                    1 -> MkvTrackKind.VIDEO
                    2 -> MkvTrackKind.AUDIO
                    17 -> MkvTrackKind.SUBTITLE
                    else -> MkvTrackKind.OTHER
                },
                codecId = t.codecId,
                language = t.language,
                name = t.name,
                defaultDurationNs = t.defaultDurationNs,
                codecDelayNs = t.codecDelayNs,
                tagDurationMs = tagDurationsByUid[t.trackUid] ?: 0L,
                numberOfFrames = tagFramesByUid[t.trackUid] ?: 0L
            )
        }

        return evaluateTrackTimings(
            containerDurationMs = containerDurationMs,
            tracks = tracks
        )
    }

    /**
     * Pure analysis function classifying MKV track timing discrepancies & FPS pulldown drift.
     * Directly unit-testable with synthetic or real-world track profiles.
     */
    fun evaluateTrackTimings(
        containerDurationMs: Long,
        tracks: List<MkvTrackTimingInfo>
    ): MkvSyncAuditResult {
        val videoTrack = tracks.firstOrNull { it.kind == MkvTrackKind.VIDEO }
        val audioTracks = tracks.filter { it.kind == MkvTrackKind.AUDIO }
        val subtitleTracks = tracks.filter { it.kind == MkvTrackKind.SUBTITLE }

        // Effective video duration: prefer video _STATISTICS_TAGS DURATION, else frameCount/fps, else containerDurationMs
        val videoDurationMs = when {
            videoTrack != null && videoTrack.tagDurationMs > 0L -> videoTrack.tagDurationMs
            videoTrack != null && videoTrack.numberOfFrames > 0L && videoTrack.fps > 1.0 ->
                ((videoTrack.numberOfFrames.toDouble() / videoTrack.fps) * 1000.0).roundToLong()
            else -> containerDurationMs
        }

        val deltas = if (videoDurationMs > 60_000L) {
            audioTracks.mapNotNull { audio ->
                val audioDur = audio.tagDurationMs
                if (audioDur <= 0L) return@mapNotNull null
                TrackDurationDelta(
                    track = audio,
                    deltaVsVideoMs = audioDur - videoDurationMs,
                    ratioVsVideo = audioDur.toDouble() / videoDurationMs.toDouble()
                )
            }
        } else {
            emptyList()
        }

        val maxDeltaMs = deltas.maxByOrNull { abs(it.deltaVsVideoMs) }?.deltaVsVideoMs ?: 0L

        // Detect 24.000 vs 23.976 fps (0.1% speed/duration drift) or 25.000 PAL vs 23.976 fps (4.27% drift)
        val videoFps = videoTrack?.fps ?: 0.0
        val detectedFpsDrift = detectFpsDriftKind(videoFps = videoFps, deltas = deltas)

        val hasSignificantDurationMismatch = abs(maxDeltaMs) >= 4_000L
        val hasSyncWarning = hasSignificantDurationMismatch || detectedFpsDrift != FpsDriftKind.NONE

        val summary = buildString {
            if (videoTrack != null && videoDurationMs > 0L) {
                val fpsLabel = if (videoFps > 1.0) String.format(Locale.US, " (%.2f fps)", videoFps) else ""
                append("Video ${formatHms(videoDurationMs)}$fpsLabel")
                if (deltas.isNotEmpty()) {
                    val parts = deltas.map { d ->
                        val sign = if (d.deltaVsVideoMs >= 0L) "+" else "-"
                        val sec = abs(d.deltaVsVideoMs) / 1000.0
                        val shortName = d.track.language.takeIf { it.isNotBlank() }?.uppercase(Locale.US)
                            ?: "A${d.track.trackNumber}"
                        String.format(Locale.US, "%s %s%.1fs", shortName, sign, sec)
                    }
                    append(" vs ")
                    append(parts.joinToString(" · "))
                }
            }
            if (detectedFpsDrift != FpsDriftKind.NONE) {
                if (isNotEmpty()) append(" — ")
                append(detectedFpsDrift.label)
            }
        }

        return MkvSyncAuditResult(
            inspected = true,
            isMatroska = true,
            containerDurationMs = containerDurationMs,
            videoTrack = videoTrack,
            audioTracks = audioTracks,
            subtitleTracks = subtitleTracks,
            audioDeltas = deltas,
            maxAudioVideoDurationDeltaMs = maxDeltaMs,
            fpsDriftKind = detectedFpsDrift,
            summary = summary,
            hasSyncWarning = hasSyncWarning
        )
    }

    private fun detectFpsDriftKind(
        videoFps: Double,
        deltas: List<TrackDurationDelta>
    ): FpsDriftKind {
        if (videoFps <= 1.0 || deltas.isEmpty()) return FpsDriftKind.NONE
        val isExact24 = abs(videoFps - 24.0) < 0.005
        val is23976 = abs(videoFps - (24000.0 / 1001.0)) < 0.005
        val isExact25 = abs(videoFps - 25.0) < 0.01

        // 24.000 fps video paired with ~23.976-length audio (ratio ~1.00075..1.00145, e.g. +5.8s..+6.8s on a 2h movie)
        if (isExact24 && deltas.any { it.ratioVsVideo in 1.0007..1.0015 }) {
            return FpsDriftKind.FILM_24_VS_23976
        }
        // 23.976 fps video paired with ~24.000-length audio (ratio ~0.9985..0.9993)
        if (is23976 && deltas.any { it.ratioVsVideo in 0.9985..0.9993 }) {
            return FpsDriftKind.FILM_23976_VS_24
        }
        // 25.000 fps PAL video paired with 23.976 fps audio (ratio ~1.040..1.046)
        if (isExact25 && deltas.any { it.ratioVsVideo in 1.038..1.048 }) {
            return FpsDriftKind.PAL_25_VS_23976
        }
        return FpsDriftKind.NONE
    }

    /**
     * Parses Matroska tag duration strings like `"01:53:45.709000000"` into milliseconds.
     */
    internal fun parseTagDurationMs(raw: String): Long {
        val trimmed = raw.trim()
        val parts = trimmed.split(':')
        if (parts.size != 3) return 0L
        val hours = parts[0].toLongOrNull() ?: return 0L
        val minutes = parts[1].toLongOrNull() ?: return 0L
        val seconds = parts[2].toDoubleOrNull() ?: return 0L
        if (hours < 0L || minutes < 0L || !seconds.isFinite() || seconds < 0.0) return 0L
        return ((hours * 3600L + minutes * 60L) * 1000L) + (seconds * 1000.0).roundToLong()
    }

    private fun formatHms(ms: Long): String {
        val totalSec = (ms / 1000L).coerceAtLeast(0L)
        val h = totalSec / 3600L
        val m = (totalSec % 3600L) / 60L
        val s = totalSec % 60L
        return if (h > 0L) String.format(Locale.US, "%d:%02d:%02d", h, m, s)
        else String.format(Locale.US, "%02d:%02d", m, s)
    }

    private data class MutableTrack(
        var trackNumber: Int = 0,
        var trackUid: Long = 0L,
        var trackType: Int = 0,
        var codecId: String = "",
        var language: String = "",
        var name: String = "",
        var defaultDurationNs: Long = 0L,
        var codecDelayNs: Long = 0L
    )

    private fun parseInfo(data: ByteArray, start: Int, end: Int): Pair<Long, Double> {
        var scale = 1_000_000L
        var duration = 0.0
        val r = EbmlReader(data, start, end)
        while (r.hasRemaining()) {
            val elem = r.readElementHeader() ?: break
            val elemEnd = minOf(end, elem.contentEnd(end))
            when (elem.id) {
                ID_TIMECODE_SCALE -> scale = r.readUInt(elem.dataStart, elemEnd)
                ID_DURATION -> duration = r.readFloat(elem.dataStart, elemEnd)
            }
            r.position = elemEnd
        }
        return scale to duration
    }

    private fun parseTracks(data: ByteArray, start: Int, end: Int, out: MutableList<MutableTrack>) {
        val r = EbmlReader(data, start, end)
        while (r.hasRemaining()) {
            val elem = r.readElementHeader() ?: break
            val elemEnd = minOf(end, elem.contentEnd(end))
            if (elem.id == ID_TRACK_ENTRY) {
                val tr = MutableTrack()
                val trReader = EbmlReader(data, elem.dataStart, elemEnd)
                while (trReader.hasRemaining()) {
                    val f = trReader.readElementHeader() ?: break
                    val fEnd = minOf(elemEnd, f.contentEnd(elemEnd))
                    when (f.id) {
                        ID_TRACK_NUMBER -> tr.trackNumber = trReader.readUInt(f.dataStart, fEnd).toInt()
                        ID_TRACK_UID -> tr.trackUid = trReader.readUInt(f.dataStart, fEnd)
                        ID_TRACK_TYPE -> tr.trackType = trReader.readUInt(f.dataStart, fEnd).toInt()
                        ID_DEFAULT_DURATION -> tr.defaultDurationNs = trReader.readUInt(f.dataStart, fEnd)
                        ID_CODEC_DELAY -> tr.codecDelayNs = trReader.readUInt(f.dataStart, fEnd)
                        ID_CODEC_ID -> tr.codecId = trReader.readString(f.dataStart, fEnd)
                        ID_LANGUAGE -> if (tr.language.isBlank()) tr.language = trReader.readString(f.dataStart, fEnd)
                        ID_LANGUAGE_BCP47 -> tr.language = trReader.readString(f.dataStart, fEnd)
                        ID_NAME -> tr.name = trReader.readString(f.dataStart, fEnd)
                    }
                    trReader.position = fEnd
                }
                if (tr.trackNumber > 0 || tr.trackUid != 0L) {
                    out.add(tr)
                }
            }
            r.position = elemEnd
        }
    }

    private fun parseTags(
        data: ByteArray,
        start: Int,
        end: Int,
        durationsByUid: MutableMap<Long, Long>,
        framesByUid: MutableMap<Long, Long>
    ) {
        val r = EbmlReader(data, start, end)
        while (r.hasRemaining()) {
            val tagElem = r.readElementHeader() ?: break
            val tagEnd = minOf(end, tagElem.contentEnd(end))
            if (tagElem.id == ID_TAG) {
                var targetUid = 0L
                val simpleTags = mutableListOf<Pair<String, String>>()
                val tr = EbmlReader(data, tagElem.dataStart, tagEnd)
                while (tr.hasRemaining()) {
                    val child = tr.readElementHeader() ?: break
                    val childEnd = minOf(tagEnd, child.contentEnd(tagEnd))
                    when (child.id) {
                        ID_TARGETS -> {
                            val tgtR = EbmlReader(data, child.dataStart, childEnd)
                            while (tgtR.hasRemaining()) {
                                val f = tgtR.readElementHeader() ?: break
                                val fEnd = minOf(childEnd, f.contentEnd(childEnd))
                                if (f.id == ID_TARGET_TRACK_UID) {
                                    targetUid = tgtR.readUInt(f.dataStart, fEnd)
                                }
                                tgtR.position = fEnd
                            }
                        }
                        ID_SIMPLE_TAG -> {
                            var tagName = ""
                            var tagStr = ""
                            val stR = EbmlReader(data, child.dataStart, childEnd)
                            while (stR.hasRemaining()) {
                                val f = stR.readElementHeader() ?: break
                                val fEnd = minOf(childEnd, f.contentEnd(childEnd))
                                when (f.id) {
                                    ID_TAG_NAME -> tagName = stR.readString(f.dataStart, fEnd)
                                    ID_TAG_STRING -> tagStr = stR.readString(f.dataStart, fEnd)
                                }
                                stR.position = fEnd
                            }
                            if (tagName.isNotBlank() && tagStr.isNotBlank()) {
                                simpleTags.add(tagName to tagStr)
                            }
                        }
                    }
                    tr.position = childEnd
                }
                if (targetUid != 0L) {
                    for ((k, v) in simpleTags) {
                        when {
                            k.equals("DURATION", ignoreCase = true) || k.startsWith("DURATION-", ignoreCase = true) -> {
                                val ms = parseTagDurationMs(v)
                                if (ms > 0L && !durationsByUid.containsKey(targetUid)) {
                                    durationsByUid[targetUid] = ms
                                }
                            }
                            k.equals("NUMBER_OF_FRAMES", ignoreCase = true) || k.startsWith("NUMBER_OF_FRAMES-", ignoreCase = true) -> {
                                val frames = v.trim().toLongOrNull()
                                if (frames != null && frames > 0L && !framesByUid.containsKey(targetUid)) {
                                    framesByUid[targetUid] = frames
                                }
                            }
                        }
                    }
                }
            }
            r.position = tagEnd
        }
    }

    private fun indexOfSignature(data: ByteArray, sig: ByteArray, fromIndex: Int): Int {
        val limit = data.size - sig.size
        var i = fromIndex.coerceAtLeast(0)
        while (i <= limit) {
            var matched = true
            for (j in sig.indices) {
                if (data[i + j] != sig[j]) {
                    matched = false
                    break
                }
            }
            if (matched) return i
            i++
        }
        return -1
    }

    private data class EbmlElement(
        val id: Long,
        val dataStart: Int,
        val size: Long // -1 = unknown / unbounded
    ) {
        fun contentEnd(limit: Int): Int {
            if (size < 0L) return limit
            val end = dataStart.toLong() + size
            return if (end > limit.toLong() || end < dataStart.toLong()) limit else end.toInt()
        }
    }

    private class EbmlReader(
        private val buf: ByteArray,
        start: Int,
        private val end: Int
    ) {
        var position: Int = start

        fun hasRemaining(): Boolean = position < end

        fun readElementHeader(): EbmlElement? {
            if (position >= end) return null
            val id = readElementId() ?: return null
            val size = readDataSize() ?: return null
            return EbmlElement(id = id, dataStart = position, size = size)
        }

        fun skipElement(elem: EbmlElement) {
            position = elem.contentEnd(end)
        }

        private fun readElementId(): Long? {
            if (position >= end) return null
            val first = buf[position].toInt() and 0xFF
            if (first == 0) return null
            var length = 1
            var mask = 0x80
            while (length <= 4 && (first and mask) == 0) {
                mask = mask ushr 1
                length++
            }
            if (length > 4 || position + length > end) return null
            var value = 0L
            for (i in 0 until length) {
                value = (value shl 8) or (buf[position + i].toLong() and 0xFFL)
            }
            position += length
            return value
        }

        private fun readDataSize(): Long? {
            if (position >= end) return null
            val first = buf[position].toInt() and 0xFF
            if (first == 0) return null
            var length = 1
            var mask = 0x80
            while (length <= 8 && (first and mask) == 0) {
                mask = mask ushr 1
                length++
            }
            if (length > 8 || position + length > end) return null
            var value = (first and (mask - 1)).toLong()
            val allOnesMask = ((1L shl (7 * length)) - 1L)
            for (i in 1 until length) {
                value = (value shl 8) or (buf[position + i].toLong() and 0xFFL)
            }
            position += length
            return if (value == allOnesMask) -1L else value
        }

        fun readUInt(start: Int, finish: Int): Long {
            val len = (finish - start).coerceIn(0, 8)
            var value = 0L
            for (i in 0 until len) {
                value = (value shl 8) or (buf[start + i].toLong() and 0xFFL)
            }
            return value
        }

        fun readFloat(start: Int, finish: Int): Double {
            val len = finish - start
            return when (len) {
                4 -> {
                    val bits = readUInt(start, finish).toInt()
                    Float.fromBits(bits).toDouble()
                }
                8 -> {
                    val bits = readUInt(start, finish)
                    Double.fromBits(bits)
                }
                else -> 0.0
            }
        }

        fun readString(start: Int, finish: Int): String {
            var endIdx = finish
            while (endIdx > start && buf[endIdx - 1] == 0.toByte()) {
                endIdx--
            }
            if (endIdx <= start) return ""
            return String(buf, start, endIdx - start, Charsets.UTF_8)
        }
    }
}
