package com.example.player

import android.content.Context
import android.hardware.display.DisplayManager
import android.media.MediaCodecList
import android.media.MediaFormat
import android.os.Build
import android.view.Display
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import java.util.Locale
import kotlin.math.max
import kotlin.math.pow

/**
 * User-selectable HDR-to-SDR color & tone-mapping preference persisted in DataStore.
 */
enum class HdrToneMappingMode(
    val label: String,
    val shortLabel: String,
    val description: String
) {
    AUTO(
        label = "Auto (Smart SDR)",
        shortLabel = "AUTO",
        description = "Auto-detects Dolby Vision & HDR10/HLG and fixes colors on non-HDR screens"
    ),
    FORCE_SDR(
        label = "Force SDR",
        shortLabel = "SDR",
        description = "Always run GPU HDR-to-SDR tone-mapping (uses DV fix if DV P5, else HDR10/HLG)"
    ),
    DV_FIX_ONLY(
        label = "DV Purple Fix",
        shortLabel = "DV FIX",
        description = "Force Dolby Vision Profile 5 (IPTPQc2) purple/green GPU fix even on untagged files"
    ),
    OFF(
        label = "Off (Native)",
        shortLabel = "OFF",
        description = "Raw color passthrough with zero shader or tone-mapping overhead"
    )
}

/**
 * Dynamic-range / color-space classification of the active video track.
 */
enum class VideoDynamicRange(
    val label: String,
    val shortLabel: String
) {
    SDR("SDR (Rec.709)", "SDR"),
    DOLBY_VISION_P5("Dolby Vision P5 (IPTPQc2)", "DV P5"),
    DOLBY_VISION_COMPAT("Dolby Vision P7/8 (HDR10 Base)", "DV P7/8"),
    HDR10("HDR10 / PQ (BT.2020)", "HDR10"),
    HLG("HLG (BT.2020)", "HLG");

    val isHdr: Boolean get() = this != SDR
}

/**
 * Quality/performance tier for the OpenGL ES tone-mapping shader, dynamically stepped down
 * by [WeakGpuToneMapGuard] when an older Android TV GPU drops frames under shader load.
 */
enum class GpuShaderQualityTier(val label: String) {
    FULL("Full"),
    FAST("Fast"),
    DISABLED("Off")
}

/**
 * Active HDR/SDR color pipeline selected by [HdrToneMappingPolicy].
 */
enum class HdrToneMappingPipeline(
    val label: String,
    val shortLabel: String,
    val usesGpuShader: Boolean = false,
    val usesHardwareCodecToneMap: Boolean = false
) {
    PASSTHROUGH("Native Passthrough", "Native"),
    ADAPTIVE_SDR_TRACK("Auto SDR Stream Track", "SDR Track"),
    MEDIACODEC_HW_TONEMAP("Hardware SDR Tone-Map", "HW SDR", usesHardwareCodecToneMap = true),
    GL_SHADER_DV_P5_FULL("GPU DV P5 → SDR (Full)", "GPU DV Full", usesGpuShader = true),
    GL_SHADER_DV_P5_FAST("GPU DV P5 → SDR (Fast)", "GPU DV Fast", usesGpuShader = true),
    GL_SHADER_HDR10_FULL("GPU HDR10 → SDR (Full)", "GPU PQ Full", usesGpuShader = true),
    GL_SHADER_HDR10_FAST("GPU HDR10 → SDR (Fast)", "GPU PQ Fast", usesGpuShader = true),
    GL_SHADER_HLG_FULL("GPU HLG → SDR (Full)", "GPU HLG Full", usesGpuShader = true),
    GL_SHADER_HLG_FAST("GPU HLG → SDR (Fast)", "GPU HLG Fast", usesGpuShader = true),
    FALLBACK_BYPASSED("GPU Bypassed (Raw)", "Bypassed");

    val isFastShader: Boolean
        get() = this == GL_SHADER_DV_P5_FAST ||
            this == GL_SHADER_HDR10_FAST ||
            this == GL_SHADER_HLG_FAST

    val isDolbyVisionP5Shader: Boolean
        get() = this == GL_SHADER_DV_P5_FULL || this == GL_SHADER_DV_P5_FAST
}

/**
 * Snapshot of the physical device display & hardware codec HDR capabilities.
 */
data class DisplayHdrProfile(
    val supportsDolbyVision: Boolean = false,
    val supportsHdr10: Boolean = false,
    val supportsHlg: Boolean = false,
    val hasDolbyVisionHardwareDecoder: Boolean = false,
    val supportsCodecSdrToneMapping: Boolean = false,
    val apiLevel: Int = Build.VERSION.SDK_INT
) {
    val isSdrOnly: Boolean
        get() = !supportsDolbyVision && !supportsHdr10 && !supportsHlg

    fun summaryLabel(): String {
        val caps = buildList {
            if (supportsDolbyVision && hasDolbyVisionHardwareDecoder) add("Dolby Vision")
            if (supportsHdr10) add("HDR10")
            if (supportsHlg) add("HLG")
        }
        return if (caps.isEmpty()) "SDR Display" else caps.joinToString(" · ")
    }

    companion object {
        fun probe(context: Context): DisplayHdrProfile {
            var supportsDv = false
            var supportsHdr10 = false
            var supportsHlg = false

            runCatching {
                val dm = context.getSystemService(Context.DISPLAY_SERVICE) as? DisplayManager
                val display = dm?.getDisplay(Display.DEFAULT_DISPLAY)
                val hdrTypes = display?.hdrCapabilities?.supportedHdrTypes
                if (hdrTypes != null) {
                    for (t in hdrTypes) {
                        when (t) {
                            Display.HdrCapabilities.HDR_TYPE_DOLBY_VISION -> supportsDv = true
                            Display.HdrCapabilities.HDR_TYPE_HDR10,
                            Display.HdrCapabilities.HDR_TYPE_HDR10_PLUS -> supportsHdr10 = true
                            Display.HdrCapabilities.HDR_TYPE_HLG -> supportsHlg = true
                        }
                    }
                }
            }

            var hasDvHwDecoder = false
            runCatching {
                val codecList = MediaCodecList(MediaCodecList.REGULAR_CODECS)
                for (info in codecList.codecInfos) {
                    if (info.isEncoder) continue
                    val isSoftware = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        info.isSoftwareOnly
                    } else {
                        DecoderFallbackHelper.isSoftwareCodecName(info.name)
                    }
                    if (isSoftware) continue
                    if (info.supportedTypes.any { it.equals(MimeTypes.VIDEO_DOLBY_VISION, ignoreCase = true) }) {
                        hasDvHwDecoder = true
                        break
                    }
                }
            }

            // Android 12+ (API 31) introduced MediaFormat.KEY_COLOR_TRANSFER_REQUEST = COLOR_TRANSFER_SDR_VIDEO;
            // verified live in MediaCodecVideoRenderer.onOutputFormatChanged() with auto GPU fallback if ignored.
            val supportsCodecToneMap = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S

            return DisplayHdrProfile(
                supportsDolbyVision = supportsDv,
                supportsHdr10 = supportsHdr10,
                supportsHlg = supportsHlg,
                hasDolbyVisionHardwareDecoder = hasDvHwDecoder,
                supportsCodecSdrToneMapping = supportsCodecToneMap,
                apiLevel = Build.VERSION.SDK_INT
            )
        }
    }
}

/**
 * Detailed classification output explaining both the detected [range] and *how* it was detected
 * (container atom, HEVC SPS VUI, MediaCodec output format, or filename/URL hint).
 */
data class HdrDetectionResult(
    val range: VideoDynamicRange = VideoDynamicRange.SDR,
    val source: String = "Track SDR",
    val rawColorDebug: String = ""
)

/**
 * Immutable UI & telemetry snapshot describing HDR detection and active color correction.
 */
data class HdrToneMappingState(
    val mode: HdrToneMappingMode = HdrToneMappingMode.AUTO,
    val detectedDynamicRange: VideoDynamicRange = VideoDynamicRange.SDR,
    val displayProfile: DisplayHdrProfile = DisplayHdrProfile(),
    val activePipeline: HdrToneMappingPipeline = HdrToneMappingPipeline.PASSTHROUGH,
    val gpuQualityTier: GpuShaderQualityTier = GpuShaderQualityTier.FULL,
    val detectionSource: String = "Track SDR",
    val rawColorDebug: String = "",
    val isVideoSinkActive: Boolean = false
) {
    val isColorFixActive: Boolean
        get() = activePipeline != HdrToneMappingPipeline.PASSTHROUGH &&
            activePipeline != HdrToneMappingPipeline.FALLBACK_BYPASSED

    fun statsSummary(): String {
        val stream = detectedDynamicRange.shortLabel
        val base = when (activePipeline) {
            HdrToneMappingPipeline.PASSTHROUGH -> "$stream · Native"
            HdrToneMappingPipeline.ADAPTIVE_SDR_TRACK -> "$stream → SDR Track"
            HdrToneMappingPipeline.MEDIACODEC_HW_TONEMAP -> "$stream → HW SDR"
            HdrToneMappingPipeline.GL_SHADER_DV_P5_FULL -> "DV P5 (IPTPQc2) → GPU SDR"
            HdrToneMappingPipeline.GL_SHADER_DV_P5_FAST -> "DV P5 → GPU Fast SDR"
            HdrToneMappingPipeline.GL_SHADER_HDR10_FULL -> "HDR10 PQ → GPU SDR"
            HdrToneMappingPipeline.GL_SHADER_HDR10_FAST -> "HDR10 → GPU Fast SDR"
            HdrToneMappingPipeline.GL_SHADER_HLG_FULL -> "HLG → GPU SDR"
            HdrToneMappingPipeline.GL_SHADER_HLG_FAST -> "HLG → GPU Fast SDR"
            HdrToneMappingPipeline.FALLBACK_BYPASSED -> "$stream · GPU Bypassed"
        }
        val tag = when {
            activePipeline.usesGpuShader && isVideoSinkActive -> " [GL ON]"
            activePipeline.usesGpuShader && !isVideoSinkActive -> " [GL INIT]"
            else -> ""
        }
        return "$base$tag"
    }
}

/**
 * Lightweight, zero-allocation HEVC `hvcC` & Annex-B SPS VUI bitstream inspector.
 *
 * Many re-muxed MKV/MP4/HLS files omit container-level `ColorInfo` or Dolby Vision `dvcC` atoms,
 * leaving `Format.colorInfo == null` even though the HEVC SPS VUI inside `Format.initializationData`
 * still advertises `general_profile_idc == 2` (Main 10), `colour_primaries == 9` (BT.2020),
 * `transfer_characteristics == 16` (PQ) / `18` (HLG), `matrix_coeffs == 14` (ICtCp),
 * `video_full_range_flag == 1`, or Dolby Vision RPU NAL units (type 62).
 */
object HevcBitstreamHdrInspector {

    data class HevcHdrSignals(
        val generalProfileIdc: Int = -1,
        val videoFullRangeFlag: Boolean? = null,
        val colourPrimaries: Int = -1,
        val transferCharacteristics: Int = -1,
        val matrixCoeffs: Int = -1,
        val hasDolbyVisionRpuNal: Boolean = false
    ) {
        val isMain10: Boolean get() = generalProfileIdc == 2
        val hasAnySignal: Boolean
            get() = generalProfileIdc >= 0 ||
                videoFullRangeFlag != null ||
                colourPrimaries >= 0 ||
                transferCharacteristics >= 0 ||
                matrixCoeffs >= 0 ||
                hasDolbyVisionRpuNal
    }

    fun inspect(initializationData: List<ByteArray>?): HevcHdrSignals {
        if (initializationData.isNullOrEmpty()) return HevcHdrSignals()

        var profileIdc = -1
        var fullRange: Boolean? = null
        var primaries = -1
        var transfer = -1
        var matrix = -1
        var hasDvRpu = false

        for (csd in initializationData) {
            if (csd.size < 4) continue
            if (isHvccRecord(csd)) {
                val parsed = parseHvcc(csd)
                if (parsed.generalProfileIdc >= 0) profileIdc = parsed.generalProfileIdc
                if (parsed.videoFullRangeFlag != null) fullRange = parsed.videoFullRangeFlag
                if (parsed.colourPrimaries >= 0) primaries = parsed.colourPrimaries
                if (parsed.transferCharacteristics >= 0) transfer = parsed.transferCharacteristics
                if (parsed.matrixCoeffs >= 0) matrix = parsed.matrixCoeffs
                if (parsed.hasDolbyVisionRpuNal) hasDvRpu = true
            } else {
                val parsed = parseAnnexB(csd)
                if (parsed.generalProfileIdc >= 0 && profileIdc < 0) profileIdc = parsed.generalProfileIdc
                if (parsed.videoFullRangeFlag != null && fullRange == null) fullRange = parsed.videoFullRangeFlag
                if (parsed.colourPrimaries >= 0 && primaries < 0) primaries = parsed.colourPrimaries
                if (parsed.transferCharacteristics >= 0 && transfer < 0) transfer = parsed.transferCharacteristics
                if (parsed.matrixCoeffs >= 0 && matrix < 0) matrix = parsed.matrixCoeffs
                if (parsed.hasDolbyVisionRpuNal) hasDvRpu = true
            }
        }

        return HevcHdrSignals(
            generalProfileIdc = profileIdc,
            videoFullRangeFlag = fullRange,
            colourPrimaries = primaries,
            transferCharacteristics = transfer,
            matrixCoeffs = matrix,
            hasDolbyVisionRpuNal = hasDvRpu
        )
    }

    private fun isHvccRecord(data: ByteArray): Boolean {
        // ISO/IEC 14496-15 HEVCDecoderConfigurationRecord starts with configurationVersion == 1
        // and is at least 23 bytes long, NOT starting with Annex-B 00 00 01 / 00 00 00 01.
        if (data.size < 23) return false
        if (data[0] == 0.toByte() && data[1] == 0.toByte()) return false
        return (data[0].toInt() and 0xFF) == 1
    }

    private fun parseHvcc(data: ByteArray): HevcHdrSignals {
        var profileIdc = data[1].toInt() and 0x1F
        var fullRange: Boolean? = null
        var primaries = -1
        var transfer = -1
        var matrix = -1
        var hasDvRpu = false

        val numArrays = data[22].toInt() and 0xFF
        var offset = 23
        for (a in 0 until numArrays) {
            if (offset + 3 > data.size) break
            val nalUnitType = data[offset].toInt() and 0x3F
            val numNalus = ((data[offset + 1].toInt() and 0xFF) shl 8) or (data[offset + 2].toInt() and 0xFF)
            offset += 3
            if (nalUnitType == 62) {
                hasDvRpu = true
            }
            for (n in 0 until numNalus) {
                if (offset + 2 > data.size) return HevcHdrSignals(profileIdc, fullRange, primaries, transfer, matrix, hasDvRpu)
                val nalLen = ((data[offset].toInt() and 0xFF) shl 8) or (data[offset + 1].toInt() and 0xFF)
                offset += 2
                if (nalLen <= 0 || offset + nalLen > data.size) {
                    return HevcHdrSignals(profileIdc, fullRange, primaries, transfer, matrix, hasDvRpu)
                }
                if (nalUnitType == 33 && nalLen > 2) {
                    val sps = parseSpsNal(data, offset, nalLen)
                    if (sps.generalProfileIdc >= 0) profileIdc = sps.generalProfileIdc
                    if (sps.videoFullRangeFlag != null) fullRange = sps.videoFullRangeFlag
                    if (sps.colourPrimaries >= 0) primaries = sps.colourPrimaries
                    if (sps.transferCharacteristics >= 0) transfer = sps.transferCharacteristics
                    if (sps.matrixCoeffs >= 0) matrix = sps.matrixCoeffs
                }
                offset += nalLen
            }
        }
        return HevcHdrSignals(profileIdc, fullRange, primaries, transfer, matrix, hasDvRpu)
    }

    private fun parseAnnexB(data: ByteArray): HevcHdrSignals {
        var profileIdc = -1
        var fullRange: Boolean? = null
        var primaries = -1
        var transfer = -1
        var matrix = -1
        var hasDvRpu = false

        val starts = ArrayList<Int>()
        var i = 0
        while (i + 3 < data.size) {
            if (data[i] == 0.toByte() && data[i + 1] == 0.toByte()) {
                if (data[i + 2] == 1.toByte()) {
                    starts.add(i + 3)
                    i += 3
                    continue
                } else if (i + 3 < data.size && data[i + 2] == 0.toByte() && data[i + 3] == 1.toByte()) {
                    starts.add(i + 4)
                    i += 4
                    continue
                }
            }
            i++
        }

        for (idx in starts.indices) {
            val start = starts[idx]
            val end = if (idx + 1 < starts.size) {
                var e = starts[idx + 1] - 3
                if (e > start && data[e - 1] == 0.toByte()) e--
                e
            } else {
                data.size
            }
            val len = end - start
            if (len < 2) continue
            val nalType = (data[start].toInt() shr 1) and 0x3F
            if (nalType == 62) {
                hasDvRpu = true
            } else if (nalType == 33) {
                val sps = parseSpsNal(data, start, len)
                if (sps.generalProfileIdc >= 0) profileIdc = sps.generalProfileIdc
                if (sps.videoFullRangeFlag != null) fullRange = sps.videoFullRangeFlag
                if (sps.colourPrimaries >= 0) primaries = sps.colourPrimaries
                if (sps.transferCharacteristics >= 0) transfer = sps.transferCharacteristics
                if (sps.matrixCoeffs >= 0) matrix = sps.matrixCoeffs
            }
        }
        return HevcHdrSignals(profileIdc, fullRange, primaries, transfer, matrix, hasDvRpu)
    }

    /**
     * Parses an HEVC SPS NAL unit (Rec. ITU-T H.265 7.3.2.2.1) up through VUI color parameters.
     */
    private fun parseSpsNal(data: ByteArray, offset: Int, length: Int): HevcHdrSignals {
        return runCatching {
            // Strip 2-byte NAL header and remove emulation prevention bytes (0x00 0x00 0x03)
            val rbsp = ByteArray(length)
            var outLen = 0
            var zeros = 0
            for (i in (offset + 2) until (offset + length)) {
                val b = data[i].toInt() and 0xFF
                if (zeros == 2 && b == 3) {
                    zeros = 0
                    continue
                }
                rbsp[outLen++] = b.toByte()
                zeros = if (b == 0) zeros + 1 else 0
            }

            val br = BitReader(rbsp, outLen)
            br.skipBits(4) // sps_video_parameter_set_id
            val maxSubLayersMinus1 = br.readBits(3)
            br.skipBits(1) // sps_temporal_id_nesting_flag

            // profile_tier_level(1, maxSubLayersMinus1)
            br.skipBits(2) // general_profile_space
            br.skipBits(1) // general_tier_flag
            val generalProfileIdc = br.readBits(5)
            br.skipBits(32) // general_profile_compatibility_flag[32]
            br.skipBits(48) // constraint indicator flags
            br.skipBits(8)  // general_level_idc

            val subLayerProfilePresent = BooleanArray(maxSubLayersMinus1)
            val subLayerLevelPresent = BooleanArray(maxSubLayersMinus1)
            for (i in 0 until maxSubLayersMinus1) {
                subLayerProfilePresent[i] = br.readBit()
                subLayerLevelPresent[i] = br.readBit()
            }
            if (maxSubLayersMinus1 > 0) {
                for (i in maxSubLayersMinus1 until 8) {
                    br.skipBits(2)
                }
            }
            for (i in 0 until maxSubLayersMinus1) {
                if (subLayerProfilePresent[i]) br.skipBits(88)
                if (subLayerLevelPresent[i]) br.skipBits(8)
            }

            br.readUe() // sps_seq_parameter_set_id
            val chromaFormatIdc = br.readUe()
            if (chromaFormatIdc == 3) {
                br.skipBits(1) // separate_colour_plane_flag
            }
            br.readUe() // pic_width_in_luma_samples
            br.readUe() // pic_height_in_luma_samples
            if (br.readBit()) { // conformance_window_flag
                br.readUe(); br.readUe(); br.readUe(); br.readUe()
            }
            br.readUe() // bit_depth_luma_minus8
            br.readUe() // bit_depth_chroma_minus8
            val log2MaxPicOrderCntLsbMinus4 = br.readUe()
            val subLayerOrderingInfoPresent = br.readBit()
            val startLayer = if (subLayerOrderingInfoPresent) 0 else maxSubLayersMinus1
            for (i in startLayer..maxSubLayersMinus1) {
                br.readUe(); br.readUe(); br.readUe()
            }
            br.readUe() // log2_min_luma_coding_block_size_minus3
            br.readUe() // log2_diff_max_min_luma_coding_block_size
            br.readUe() // log2_min_luma_transform_block_size_minus2
            br.readUe() // log2_diff_max_min_luma_transform_block_size
            br.readUe() // max_transform_hierarchy_depth_inter
            br.readUe() // max_transform_hierarchy_depth_intra

            if (br.readBit()) { // scaling_list_enabled_flag
                if (br.readBit()) { // sps_scaling_list_data_present_flag
                    skipScalingListData(br)
                }
            }
            br.skipBits(2) // amp_enabled_flag + sample_adaptive_offset_enabled_flag
            if (br.readBit()) { // pcm_enabled_flag
                br.skipBits(8)
                br.readUe()
                br.readUe()
                br.skipBits(1)
            }

            val numShortTermRefPicSets = br.readUe()
            skipShortTermRefPicSets(br, numShortTermRefPicSets)

            if (br.readBit()) { // long_term_ref_pics_present_flag
                val numLongTerm = br.readUe()
                for (i in 0 until numLongTerm) {
                    br.skipBits(log2MaxPicOrderCntLsbMinus4 + 4 + 1)
                }
            }
            br.skipBits(2) // sps_temporal_mvp_enabled_flag + strong_intra_smoothing_enabled_flag

            var fullRange: Boolean? = null
            var primaries = -1
            var transfer = -1
            var matrix = -1
            if (br.readBit()) { // vui_parameters_present_flag
                if (br.readBit()) { // aspect_ratio_info_present_flag
                    val aspectRatioIdc = br.readBits(8)
                    if (aspectRatioIdc == 255) {
                        br.skipBits(32)
                    }
                }
                if (br.readBit()) br.skipBits(1) // overscan_info_present_flag
                if (br.readBit()) { // video_signal_type_present_flag
                    br.skipBits(3) // video_format
                    fullRange = br.readBit() // video_full_range_flag
                    if (br.readBit()) { // colour_description_present_flag
                        primaries = br.readBits(8)
                        transfer = br.readBits(8)
                        matrix = br.readBits(8)
                    }
                }
            }
            HevcHdrSignals(
                generalProfileIdc = generalProfileIdc,
                videoFullRangeFlag = fullRange,
                colourPrimaries = primaries,
                transferCharacteristics = transfer,
                matrixCoeffs = matrix
            )
        }.getOrDefault(HevcHdrSignals())
    }

    private fun skipScalingListData(br: BitReader) {
        for (sizeId in 0..3) {
            val step = if (sizeId == 3) 3 else 1
            var matrixId = 0
            while (matrixId < 6) {
                if (!br.readBit()) {
                    br.readUe()
                } else {
                    val coefNum = minOf(64, 1 shl (4 + (sizeId shl 1)))
                    if (sizeId > 1) br.readSe()
                    for (i in 0 until coefNum) br.readSe()
                }
                matrixId += step
            }
        }
    }

    private fun skipShortTermRefPicSets(br: BitReader, numSets: Int) {
        var prevDeltaPocs = 0
        for (stRpsIdx in 0 until numSets) {
            val interRefPicSetPrediction = if (stRpsIdx != 0) br.readBit() else false
            if (interRefPicSetPrediction) {
                br.skipBits(1) // delta_rps_sign
                br.readUe()    // abs_delta_rps_minus1
                var nextDeltaPocs = 0
                for (j in 0..prevDeltaPocs) {
                    val usedByCurr = br.readBit()
                    val useDelta = if (!usedByCurr) br.readBit() else true
                    if (usedByCurr || useDelta) nextDeltaPocs++
                }
                prevDeltaPocs = nextDeltaPocs
            } else {
                val numNeg = br.readUe()
                val numPos = br.readUe()
                for (i in 0 until numNeg) {
                    br.readUe(); br.skipBits(1)
                }
                for (i in 0 until numPos) {
                    br.readUe(); br.skipBits(1)
                }
                prevDeltaPocs = numNeg + numPos
            }
        }
    }

    private class BitReader(private val bytes: ByteArray, private val length: Int) {
        private var bitPos = 0

        fun readBit(): Boolean {
            val byteIdx = bitPos ushr 3
            if (byteIdx >= length) throw IndexOutOfBoundsException("EOF")
            val bit = (bytes[byteIdx].toInt() ushr (7 - (bitPos and 7))) and 1
            bitPos++
            return bit == 1
        }

        fun readBits(count: Int): Int {
            var value = 0
            for (i in 0 until count) {
                value = (value shl 1) or if (readBit()) 1 else 0
            }
            return value
        }

        fun skipBits(count: Int) {
            bitPos += count
            if ((bitPos ushr 3) > length) throw IndexOutOfBoundsException("EOF")
        }

        fun readUe(): Int {
            var leadingZeros = 0
            while (!readBit()) {
                leadingZeros++
                if (leadingZeros > 30) throw IllegalStateException("Invalid Exp-Golomb")
            }
            if (leadingZeros == 0) return 0
            return ((1 shl leadingZeros) - 1) + readBits(leadingZeros)
        }

        fun readSe(): Int {
            val codeNum = readUe()
            val sign = if ((codeNum and 1) != 0) 1 else -1
            return sign * ((codeNum + 1) ushr 1)
        }
    }
}

/**
 * Pure, unit-testable video dynamic-range & Dolby Vision profile classifier.
 *
 * Combines 4 layers so stripped MKV/MP4/HLS streams are never missed:
 * 1. Explicit container/track MIME & RFC-6381 codecs (`dvhe.05`, `dvh1.05`, `dvhe.08`, `video/dolby-vision`)
 * 2. Track `ColorInfo` & live `MediaCodec` output `MediaFormat` (`ST2084`, `HLG`, `BT.2020`, `Full Range`)
 * 3. HEVC `hvcC` / Annex-B SPS VUI bitstream inspection (`colour_primaries == 9`, `transfer == 16/18`,
 *    `matrix == 14` ICtCp, `Main 10 + Full Range` DV P5 fingerprint, DV RPU NAL type 62)
 * 4. Safe filename / URL / title release-tag heuristics when muxers stripped all color headers
 */
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
object HdrFormatClassifier {

    private val DV_PROFILE_5_REGEX = Regex("""\b(?:dvhe|dvh1|dav1|dvav)\.0?5\b""", RegexOption.IGNORE_CASE)
    private val DV_COMPAT_PROFILE_REGEX = Regex("""\b(?:dvhe|dvh1|dav1|dvav)\.0?(?:4|7|8|9|10)\b""", RegexOption.IGNORE_CASE)
    private val DV_GENERIC_CODEC_REGEX = Regex("""\b(?:dvhe|dvh1|dav1|dvav)\.\d+""", RegexOption.IGNORE_CASE)

    // Safe word/release-delimiter regexes for URL / filename / media title hints (no false positives on "dvd", "adventure", etc.)
    private val HINT_DV_P5_EXPLICIT_REGEX = Regex(
        """(?:^|[^a-z0-9])(?:dvhe\.0?5|dvh1\.0?5|iptpqc2|(?:dv|dovi|dolby[ ._-]?vision)[ ._-]?(?:p5|profile[ ._-]?5))(?:$|[^a-z0-9])""",
        RegexOption.IGNORE_CASE
    )
    private val HINT_DV_EXPLICIT_REGEX = Regex(
        """(?:^|[^a-z0-9])(?:dolby[ ._-]?vision|dovi|dvhe|dvh1)(?:$|[^a-z0-9])""",
        RegexOption.IGNORE_CASE
    )
    private val HINT_DV_TOKEN_REGEX = Regex(
        """(?:^|[._\-\[\(\s/])dv(?:$|[._\-\]\)\s/])""",
        RegexOption.IGNORE_CASE
    )
    private val HINT_MEDIA_CONTEXT_REGEX = Regex(
        """(?:^|[^a-z0-9])(?:2160p|1080p|4k|uhd|hevc|h\.?265|x265|web[ ._-]?dl|webrip|bluray|remux|10bit|hdr|ddp|atmos|mkv|mp4)(?:$|[^a-z0-9])""",
        RegexOption.IGNORE_CASE
    )
    private val HINT_HDR10_REGEX = Regex(
        """(?:^|[^a-z0-9])(?:hdr10\+|hdr10plus|hdr10|st2084|pq10|hdr)(?:$|[^a-z0-9])""",
        RegexOption.IGNORE_CASE
    )
    private val HINT_DV_COMPAT_PROFILE_REGEX = Regex(
        """(?:^|[^a-z0-9])(?:p7|p8|profile[ ._-]?[78]|dvhe\.0?[78]|dvh1\.0?[78]|hdr10\+|hdr10|hdr)(?:$|[^a-z0-9])""",
        RegexOption.IGNORE_CASE
    )
    private val HINT_HLG_REGEX = Regex(
        """(?:^|[._\-\[\(\s/])hlg(?:$|[._\-\]\)\s/])""",
        RegexOption.IGNORE_CASE
    )
    private val HINT_EXPLICIT_SDR_REGEX = Regex(
        """(?:^|[._\-\[\(\s/])sdr(?:$|[._\-\]\)\s/])""",
        RegexOption.IGNORE_CASE
    )

    fun classify(format: Format?): VideoDynamicRange = classifyDetailed(format = format).range

    fun classifyDetailed(
        format: Format?,
        fallbackFormat: Format? = null,
        decoderOutputColorTransfer: Int = Format.NO_VALUE,
        decoderOutputColorStandard: Int = Format.NO_VALUE,
        decoderOutputColorRange: Int = Format.NO_VALUE,
        mediaHint: String? = null
    ): HdrDetectionResult {
        val primary = format ?: fallbackFormat
        val secondary = if (format != null && fallbackFormat != null && format !== fallbackFormat) fallbackFormat else null

        val sampleMime = primary?.sampleMimeType ?: secondary?.sampleMimeType
        val codecs = listOfNotNull(primary?.codecs, secondary?.codecs)
            .firstOrNull { it.isNotBlank() }
        val label = listOfNotNull(primary?.label, secondary?.label)
            .firstOrNull { it.isNotBlank() }

        val colorInfo = primary?.colorInfo ?: secondary?.colorInfo
        val colorTransfer = when {
            colorInfo != null && colorInfo.colorTransfer != Format.NO_VALUE -> colorInfo.colorTransfer
            decoderOutputColorTransfer != Format.NO_VALUE -> mapMediaFormatTransferToC(decoderOutputColorTransfer)
            else -> Format.NO_VALUE
        }
        val colorSpace = when {
            colorInfo != null && colorInfo.colorSpace != Format.NO_VALUE -> colorInfo.colorSpace
            decoderOutputColorStandard != Format.NO_VALUE -> mapMediaFormatStandardToC(decoderOutputColorStandard)
            else -> Format.NO_VALUE
        }
        val colorRange = when {
            colorInfo != null && colorInfo.colorRange != Format.NO_VALUE -> colorInfo.colorRange
            decoderOutputColorRange != Format.NO_VALUE -> mapMediaFormatRangeToC(decoderOutputColorRange)
            else -> Format.NO_VALUE
        }
        val lumaBitDepth = colorInfo?.lumaBitdepth ?: Format.NO_VALUE

        val initData = buildList {
            primary?.initializationData?.let { addAll(it) }
            secondary?.initializationData?.let { addAll(it) }
        }
        val hevcSignals = HevcBitstreamHdrInspector.inspect(initData)

        val effectiveBitDepth = when {
            lumaBitDepth >= 10 -> lumaBitDepth
            hevcSignals.isMain10 -> 10
            else -> lumaBitDepth
        }
        val effectiveFullRange = colorRange == C.COLOR_RANGE_FULL || hevcSignals.videoFullRangeFlag == true

        val combinedHint = listOfNotNull(label, mediaHint)
            .filter { it.isNotBlank() }
            .joinToString(" ")

        val rawDebug = buildString {
            append(sampleMime?.substringAfter('/') ?: "?")
            if (!codecs.isNullOrBlank()) append("·$codecs")
            if (effectiveBitDepth > 0) append("·${effectiveBitDepth}b")
            if (colorSpace != Format.NO_VALUE) append("·cs=$colorSpace")
            if (colorTransfer != Format.NO_VALUE) append("·tr=$colorTransfer")
            if (effectiveFullRange) append("·FULL")
            if (hevcSignals.transferCharacteristics > 0) append("·spsTr=${hevcSignals.transferCharacteristics}")
            if (hevcSignals.matrixCoeffs > 0) append("·spsMx=${hevcSignals.matrixCoeffs}")
        }

        // Layer 1 & 2: Explicit MIME / codecs / ColorInfo
        val baseClass = classify(
            sampleMimeType = sampleMime,
            codecs = codecs,
            colorTransfer = colorTransfer,
            colorSpace = colorSpace,
            lumaBitDepth = effectiveBitDepth
        )
        if (baseClass != VideoDynamicRange.SDR) {
            val source = when {
                baseClass == VideoDynamicRange.DOLBY_VISION_P5 -> "Container DV P5"
                baseClass == VideoDynamicRange.DOLBY_VISION_COMPAT -> "Container DV P7/8"
                colorTransfer == C.COLOR_TRANSFER_ST2084 -> "Track PQ HDR10"
                colorTransfer == C.COLOR_TRANSFER_HLG -> "Track HLG"
                else -> "Track BT.2020 10-bit"
            }
            return HdrDetectionResult(baseClass, source, rawDebug)
        }

        // Layer 3: HEVC hvcC / SPS VUI bitstream signals (catches stripped MKV/MP4 containers!)
        if (hevcSignals.hasDolbyVisionRpuNal || hevcSignals.matrixCoeffs == 14) {
            // Matrix 14 = ITU-T H.273 ICtCp; RPU NAL 62 = Dolby Vision metadata in HEVC bitstream
            val isCompat = hevcSignals.transferCharacteristics == 16 || hevcSignals.transferCharacteristics == 18
            return HdrDetectionResult(
                range = if (isCompat) VideoDynamicRange.DOLBY_VISION_COMPAT else VideoDynamicRange.DOLBY_VISION_P5,
                source = if (hevcSignals.matrixCoeffs == 14) "HEVC SPS ICtCp" else "HEVC DV RPU NAL",
                rawColorDebug = rawDebug
            )
        }
        if (hevcSignals.transferCharacteristics == 16) {
            return HdrDetectionResult(VideoDynamicRange.HDR10, "HEVC SPS PQ", rawDebug)
        }
        if (hevcSignals.transferCharacteristics == 18) {
            return HdrDetectionResult(VideoDynamicRange.HLG, "HEVC SPS HLG", rawDebug)
        }
        if (hevcSignals.colourPrimaries == 9 && effectiveBitDepth >= 10) {
            return HdrDetectionResult(VideoDynamicRange.HDR10, "HEVC SPS BT.2020", rawDebug)
        }

        // Layer 3B: Canonical stripped Dolby Vision Profile 5 fingerprint:
        // HEVC Main 10 + Full Range + Unspecified transfer (non-BT.709/601) — normal SDR/HDR10 cinema is Limited Range!
        val isHevc = sampleMime.equals(MimeTypes.VIDEO_H265, ignoreCase = true) ||
            codecs?.startsWith("hvc1", ignoreCase = true) == true ||
            codecs?.startsWith("hev1", ignoreCase = true) == true
        val transferIsUnspecified = colorTransfer == Format.NO_VALUE &&
            (hevcSignals.transferCharacteristics <= 0 || hevcSignals.transferCharacteristics == 2)
        val spaceIsUnspecifiedOr2020 = colorSpace == Format.NO_VALUE || colorSpace == C.COLOR_SPACE_BT2020
        if (isHevc &&
            effectiveBitDepth >= 10 &&
            effectiveFullRange &&
            transferIsUnspecified &&
            spaceIsUnspecifiedOr2020 &&
            !HINT_EXPLICIT_SDR_REGEX.containsMatchIn(combinedHint)
        ) {
            return HdrDetectionResult(
                range = VideoDynamicRange.DOLBY_VISION_P5,
                source = "HEVC 10b Full-Range DV",
                rawColorDebug = rawDebug
            )
        }

        // Layer 4: Safe filename / URL / title heuristics when container stripped all color headers
        val hintRange = classifyFromMediaHint(combinedHint)
        if (hintRange != VideoDynamicRange.SDR) {
            return HdrDetectionResult(
                range = hintRange,
                source = "Title/URL ${hintRange.shortLabel}",
                rawColorDebug = rawDebug
            )
        }

        return HdrDetectionResult(VideoDynamicRange.SDR, "Track SDR", rawDebug)
    }

    fun classify(
        sampleMimeType: String?,
        codecs: String?,
        colorTransfer: Int = Format.NO_VALUE,
        colorSpace: Int = Format.NO_VALUE,
        lumaBitDepth: Int = Format.NO_VALUE
    ): VideoDynamicRange {
        val mime = sampleMimeType?.lowercase(Locale.ROOT).orEmpty()
        val codecStr = codecs?.lowercase(Locale.ROOT).orEmpty()

        // 1. Explicit Dolby Vision Profile 5 (IPTPQc2 — no YCbCr HDR10 base layer -> purple/green!)
        if (DV_PROFILE_5_REGEX.containsMatchIn(codecStr)) {
            return VideoDynamicRange.DOLBY_VISION_P5
        }

        // 2. Explicit Dolby Vision Profile 4/7/8/9/10 (compatible YCbCr HDR10/HLG/SDR base layer)
        if (DV_COMPAT_PROFILE_REGEX.containsMatchIn(codecStr)) {
            return VideoDynamicRange.DOLBY_VISION_COMPAT
        }

        // 3. MIME is video/dolby-vision without explicit profile string:
        //    If stream advertises ST2084/HLG HDR10 base color metadata, treat as DV compatible;
        //    otherwise default conservatively to Profile 5 so IPTPQc2 purple/green gets fixed.
        val isDolbyVisionMime = mime == MimeTypes.VIDEO_DOLBY_VISION || DV_GENERIC_CODEC_REGEX.containsMatchIn(codecStr)
        if (isDolbyVisionMime) {
            return if (colorTransfer == C.COLOR_TRANSFER_ST2084 || colorTransfer == C.COLOR_TRANSFER_HLG) {
                VideoDynamicRange.DOLBY_VISION_COMPAT
            } else {
                VideoDynamicRange.DOLBY_VISION_P5
            }
        }

        // 4. Standard HDR10 / HDR10+ (ST.2084 Perceptual Quantizer)
        if (colorTransfer == C.COLOR_TRANSFER_ST2084) {
            return VideoDynamicRange.HDR10
        }

        // 5. Hybrid Log-Gamma (HLG)
        if (colorTransfer == C.COLOR_TRANSFER_HLG) {
            return VideoDynamicRange.HLG
        }

        // 6. BT.2020 + 10-bit without explicit transfer tag is almost always HDR10 PQ
        if (colorSpace == C.COLOR_SPACE_BT2020 && lumaBitDepth >= 10) {
            return VideoDynamicRange.HDR10
        }

        return VideoDynamicRange.SDR
    }

    /**
     * Parses common release/filename/URL tags when a muxer stripped container `dvcC` / `ColorInfo`.
     * Uses strict release-delimiter matching so normal titles never false-trigger.
     */
    fun classifyFromMediaHint(hint: String?): VideoDynamicRange {
        if (hint.isNullOrBlank()) return VideoDynamicRange.SDR
        if (HINT_EXPLICIT_SDR_REGEX.containsMatchIn(hint) && !HINT_DV_P5_EXPLICIT_REGEX.containsMatchIn(hint)) {
            return VideoDynamicRange.SDR
        }
        if (HINT_DV_P5_EXPLICIT_REGEX.containsMatchIn(hint)) {
            return VideoDynamicRange.DOLBY_VISION_P5
        }
        val hasDv = HINT_DV_EXPLICIT_REGEX.containsMatchIn(hint) ||
            (HINT_DV_TOKEN_REGEX.containsMatchIn(hint) && HINT_MEDIA_CONTEXT_REGEX.containsMatchIn(hint))
        if (hasDv) {
            return if (HINT_DV_COMPAT_PROFILE_REGEX.containsMatchIn(hint)) {
                VideoDynamicRange.DOLBY_VISION_COMPAT
            } else {
                VideoDynamicRange.DOLBY_VISION_P5
            }
        }
        if (HINT_HLG_REGEX.containsMatchIn(hint) && HINT_MEDIA_CONTEXT_REGEX.containsMatchIn(hint)) {
            return VideoDynamicRange.HLG
        }
        if (HINT_HDR10_REGEX.containsMatchIn(hint)) {
            return VideoDynamicRange.HDR10
        }
        return VideoDynamicRange.SDR
    }

    /** Returns true if a video track candidate is guaranteed SDR (safe fallback for non-HDR devices). */
    fun isSdrFormat(format: Format?): Boolean = classify(format) == VideoDynamicRange.SDR

    private fun mapMediaFormatTransferToC(transfer: Int): Int = when (transfer) {
        MediaFormat.COLOR_TRANSFER_ST2084 -> C.COLOR_TRANSFER_ST2084
        MediaFormat.COLOR_TRANSFER_HLG -> C.COLOR_TRANSFER_HLG
        MediaFormat.COLOR_TRANSFER_SDR_VIDEO -> C.COLOR_TRANSFER_SDR
        MediaFormat.COLOR_TRANSFER_LINEAR -> C.COLOR_TRANSFER_LINEAR
        else -> Format.NO_VALUE
    }

    private fun mapMediaFormatStandardToC(standard: Int): Int = when (standard) {
        MediaFormat.COLOR_STANDARD_BT2020 -> C.COLOR_SPACE_BT2020
        MediaFormat.COLOR_STANDARD_BT709 -> C.COLOR_SPACE_BT709
        MediaFormat.COLOR_STANDARD_BT601_NTSC,
        MediaFormat.COLOR_STANDARD_BT601_PAL -> C.COLOR_SPACE_BT601
        else -> Format.NO_VALUE
    }

    private fun mapMediaFormatRangeToC(range: Int): Int = when (range) {
        MediaFormat.COLOR_RANGE_FULL -> C.COLOR_RANGE_FULL
        MediaFormat.COLOR_RANGE_LIMITED -> C.COLOR_RANGE_LIMITED
        else -> Format.NO_VALUE
    }
}

/**
 * Pure policy engine selecting the optimal HDR-to-SDR color pipeline across all user modes,
 * display capabilities, Android API levels, and GPU performance tiers.
 */
object HdrToneMappingPolicy {

    fun resolvePipeline(
        mode: HdrToneMappingMode,
        streamRange: VideoDynamicRange,
        display: DisplayHdrProfile,
        gpuTier: GpuShaderQualityTier = GpuShaderQualityTier.FULL,
        hasAdaptiveSdrAlternative: Boolean = false,
        isFfmpegSoftwareForced: Boolean = false,
        hardwareCodecToneMapFailed: Boolean = false
    ): HdrToneMappingPipeline {
        if (mode == HdrToneMappingMode.OFF) {
            return HdrToneMappingPipeline.PASSTHROUGH
        }

        // Manual DV Fix ALWAYS applies the Dolby Vision Profile 5 (IPTPQc2) purple/green fix shader,
        // even if the container stripped dvcC/ColorInfo (so streamRange reads SDR) or display lied!
        if (mode == HdrToneMappingMode.DV_FIX_ONLY) {
            if (isFfmpegSoftwareForced) return HdrToneMappingPipeline.FALLBACK_BYPASSED
            return when (gpuTier) {
                GpuShaderQualityTier.FULL -> HdrToneMappingPipeline.GL_SHADER_DV_P5_FULL
                GpuShaderQualityTier.FAST -> HdrToneMappingPipeline.GL_SHADER_DV_P5_FAST
                GpuShaderQualityTier.DISABLED -> HdrToneMappingPipeline.FALLBACK_BYPASSED
            }
        }

        // Manual Force SDR ALWAYS applies a guaranteed GPU shader (never trusting optional OEM
        // KEY_COLOR_TRANSFER_REQUEST or stripped container metadata): DV P5 -> DV shader,
        // HLG -> HLG shader, HDR10/DV7-8/untagged SDR -> HDR10 PQ GPU shader.
        if (mode == HdrToneMappingMode.FORCE_SDR) {
            if (isFfmpegSoftwareForced) return HdrToneMappingPipeline.FALLBACK_BYPASSED
            return when (streamRange) {
                VideoDynamicRange.DOLBY_VISION_P5 -> when (gpuTier) {
                    GpuShaderQualityTier.FULL -> HdrToneMappingPipeline.GL_SHADER_DV_P5_FULL
                    GpuShaderQualityTier.FAST -> HdrToneMappingPipeline.GL_SHADER_DV_P5_FAST
                    GpuShaderQualityTier.DISABLED -> HdrToneMappingPipeline.FALLBACK_BYPASSED
                }
                VideoDynamicRange.HLG -> when (gpuTier) {
                    GpuShaderQualityTier.FULL -> HdrToneMappingPipeline.GL_SHADER_HLG_FULL
                    GpuShaderQualityTier.FAST -> HdrToneMappingPipeline.GL_SHADER_HLG_FAST
                    GpuShaderQualityTier.DISABLED -> HdrToneMappingPipeline.FALLBACK_BYPASSED
                }
                VideoDynamicRange.HDR10,
                VideoDynamicRange.DOLBY_VISION_COMPAT,
                VideoDynamicRange.SDR -> when (gpuTier) {
                    GpuShaderQualityTier.FULL -> HdrToneMappingPipeline.GL_SHADER_HDR10_FULL
                    GpuShaderQualityTier.FAST -> HdrToneMappingPipeline.GL_SHADER_HDR10_FAST
                    GpuShaderQualityTier.DISABLED -> HdrToneMappingPipeline.FALLBACK_BYPASSED
                }
            }
        }

        // AUTO mode: untouched passthrough on genuine SDR streams
        if (streamRange == VideoDynamicRange.SDR) {
            return HdrToneMappingPipeline.PASSTHROUGH
        }

        return when (streamRange) {
            VideoDynamicRange.SDR -> HdrToneMappingPipeline.PASSTHROUGH

            VideoDynamicRange.DOLBY_VISION_P5 -> {
                val nativeDvCapable = display.supportsDolbyVision && display.hasDolbyVisionHardwareDecoder
                if (nativeDvCapable) {
                    HdrToneMappingPipeline.PASSTHROUGH
                } else if (hasAdaptiveSdrAlternative) {
                    HdrToneMappingPipeline.ADAPTIVE_SDR_TRACK
                } else if (isFfmpegSoftwareForced) {
                    HdrToneMappingPipeline.FALLBACK_BYPASSED
                } else {
                    when (gpuTier) {
                        GpuShaderQualityTier.FULL -> HdrToneMappingPipeline.GL_SHADER_DV_P5_FULL
                        GpuShaderQualityTier.FAST -> HdrToneMappingPipeline.GL_SHADER_DV_P5_FAST
                        GpuShaderQualityTier.DISABLED -> HdrToneMappingPipeline.FALLBACK_BYPASSED
                    }
                }
            }

            VideoDynamicRange.DOLBY_VISION_COMPAT -> {
                val nativeDvCapable = display.supportsDolbyVision && display.hasDolbyVisionHardwareDecoder
                if (nativeDvCapable || display.supportsHdr10) {
                    HdrToneMappingPipeline.PASSTHROUGH
                } else {
                    resolveHdr10OrHlgToSdr(
                        isHlg = false,
                        display = display,
                        gpuTier = gpuTier,
                        isFfmpegSoftwareForced = isFfmpegSoftwareForced,
                        hardwareCodecToneMapFailed = hardwareCodecToneMapFailed
                    )
                }
            }

            VideoDynamicRange.HDR10 -> {
                if (display.supportsHdr10) {
                    HdrToneMappingPipeline.PASSTHROUGH
                } else {
                    resolveHdr10OrHlgToSdr(
                        isHlg = false,
                        display = display,
                        gpuTier = gpuTier,
                        isFfmpegSoftwareForced = isFfmpegSoftwareForced,
                        hardwareCodecToneMapFailed = hardwareCodecToneMapFailed
                    )
                }
            }

            VideoDynamicRange.HLG -> {
                if (display.supportsHlg) {
                    HdrToneMappingPipeline.PASSTHROUGH
                } else {
                    resolveHdr10OrHlgToSdr(
                        isHlg = true,
                        display = display,
                        gpuTier = gpuTier,
                        isFfmpegSoftwareForced = isFfmpegSoftwareForced,
                        hardwareCodecToneMapFailed = hardwareCodecToneMapFailed
                    )
                }
            }
        }
    }

    private fun resolveHdr10OrHlgToSdr(
        isHlg: Boolean,
        display: DisplayHdrProfile,
        gpuTier: GpuShaderQualityTier,
        isFfmpegSoftwareForced: Boolean,
        hardwareCodecToneMapFailed: Boolean
    ): HdrToneMappingPipeline {
        // Android 12+ hardware MediaCodec SDR tone-mapping (only when SoC actually honored it)
        if (!isFfmpegSoftwareForced && display.supportsCodecSdrToneMapping && !hardwareCodecToneMapFailed) {
            return HdrToneMappingPipeline.MEDIACODEC_HW_TONEMAP
        }
        if (isFfmpegSoftwareForced) {
            return HdrToneMappingPipeline.FALLBACK_BYPASSED
        }
        return when (gpuTier) {
            GpuShaderQualityTier.FULL ->
                if (isHlg) HdrToneMappingPipeline.GL_SHADER_HLG_FULL else HdrToneMappingPipeline.GL_SHADER_HDR10_FULL
            GpuShaderQualityTier.FAST ->
                if (isHlg) HdrToneMappingPipeline.GL_SHADER_HLG_FAST else HdrToneMappingPipeline.GL_SHADER_HDR10_FAST
            GpuShaderQualityTier.DISABLED -> HdrToneMappingPipeline.FALLBACK_BYPASSED
        }
    }

    /**
     * Generates a concise, non-sticky HUD notice message when color correction activates.
     */
    fun buildActivationToast(
        streamRange: VideoDynamicRange,
        pipeline: HdrToneMappingPipeline
    ): String? = when (pipeline) {
        HdrToneMappingPipeline.GL_SHADER_DV_P5_FULL -> "Dolby Vision P5 → SDR Color Fix Active"
        HdrToneMappingPipeline.GL_SHADER_DV_P5_FAST -> "Dolby Vision P5 → Fast GPU SDR Fix"
        HdrToneMappingPipeline.GL_SHADER_HDR10_FULL -> "HDR10 → SDR Tone-Mapping Active"
        HdrToneMappingPipeline.GL_SHADER_HDR10_FAST -> "HDR10 → Fast GPU SDR Tone-Map"
        HdrToneMappingPipeline.GL_SHADER_HLG_FULL -> "HLG → SDR Tone-Mapping Active"
        HdrToneMappingPipeline.GL_SHADER_HLG_FAST -> "HLG → Fast GPU SDR Tone-Map"
        HdrToneMappingPipeline.MEDIACODEC_HW_TONEMAP -> "${streamRange.shortLabel} → Hardware SDR Tone-Map"
        HdrToneMappingPipeline.ADAPTIVE_SDR_TRACK -> "Switched to SDR Track for Non-HDR Display"
        HdrToneMappingPipeline.PASSTHROUGH,
        HdrToneMappingPipeline.FALLBACK_BYPASSED -> null
    }
}

/**
 * Monitors live frame-drop telemetry while an OpenGL HDR-to-SDR shader is active and
 * automatically steps down older/weak Android TV GPUs (`FULL` -> `FAST` -> `DISABLED`)
 * before playback turns into a slideshow.
 */
class WeakGpuToneMapGuard(
    private val highDropThresholdPerSec: Float = 8.0f,
    private val consecutiveWindowsToStepDown: Int = 3
) {
    @Volatile
    var currentTier: GpuShaderQualityTier = GpuShaderQualityTier.FULL
        private set

    private var consecutiveHighDropWindows: Int = 0

    data class StepDownEvent(
        val newTier: GpuShaderQualityTier,
        val reasonMessage: String
    )

    fun reset() {
        currentTier = GpuShaderQualityTier.FULL
        consecutiveHighDropWindows = 0
    }

    fun evaluateFrameDrops(
        snapshot: FrameDropSnapshot,
        isPlayingSteady: Boolean,
        isGpuShaderActive: Boolean
    ): StepDownEvent? {
        if (!isGpuShaderActive || !isPlayingSteady || currentTier == GpuShaderQualityTier.DISABLED) {
            consecutiveHighDropWindows = 0
            return null
        }
        if (snapshot.diagnosis == FrameDropDiagnosis.SEEK_BURST) {
            consecutiveHighDropWindows = 0
            return null
        }

        if (snapshot.liveDropsPerSec >= highDropThresholdPerSec) {
            consecutiveHighDropWindows++
            if (consecutiveHighDropWindows >= consecutiveWindowsToStepDown) {
                consecutiveHighDropWindows = 0
                return stepDown(
                    fastMsg = "Weak GPU detected → Switched to Fast SDR Shader",
                    disabledMsg = "GPU overloaded → Disabled SDR shader for smooth playback"
                )
            }
        } else {
            consecutiveHighDropWindows = 0
        }
        return null
    }

    fun recordGlFailure(): StepDownEvent? {
        if (currentTier == GpuShaderQualityTier.DISABLED) return null
        consecutiveHighDropWindows = 0
        currentTier = GpuShaderQualityTier.DISABLED
        return StepDownEvent(
            newTier = GpuShaderQualityTier.DISABLED,
            reasonMessage = "GPU shader unsupported on this device → Using direct playback"
        )
    }

    private fun stepDown(fastMsg: String, disabledMsg: String): StepDownEvent? {
        return when (currentTier) {
            GpuShaderQualityTier.FULL -> {
                currentTier = GpuShaderQualityTier.FAST
                StepDownEvent(GpuShaderQualityTier.FAST, fastMsg)
            }
            GpuShaderQualityTier.FAST -> {
                currentTier = GpuShaderQualityTier.DISABLED
                StepDownEvent(GpuShaderQualityTier.DISABLED, disabledMsg)
            }
            GpuShaderQualityTier.DISABLED -> null
        }
    }
}

/**
 * Pure-Kotlin double-precision reference implementation of CineStream's GPU tone-mapping
 * shader math (Dolby Vision Profile 5 IPTPQc2 -> Rec.709 SDR, HDR10 ST.2084 PQ -> Rec.709 SDR,
 * and HLG -> Rec.709 SDR). Used to verify color-space invariants in JVM unit tests without EGL.
 */
object HdrColorMathReference {

    private const val PQ_M1 = 0.1593017578125 // 2610 / 16384
    private const val PQ_M2 = 78.84375        // 2523 / 4096 * 128
    private const val PQ_C1 = 0.8359375       // 3424 / 4096
    private const val PQ_C2 = 18.8515625      // 2413 / 4096 * 32
    private const val PQ_C3 = 18.6875         // 2392 / 4096 * 32

    data class Rgb(val r: Double, val g: Double, val b: Double)

    fun pqEotf(v: Double): Double {
        val clamped = v.coerceIn(0.0, 1.0)
        if (clamped <= 0.0) return 0.0
        val p = clamped.pow(1.0 / PQ_M2)
        val num = max(p - PQ_C1, 0.0)
        val den = max(PQ_C2 - PQ_C3 * p, 1e-6)
        return (num / den).pow(1.0 / PQ_M1)
    }

    fun hlgInverseOetf(v: Double): Double {
        val e = v.coerceIn(0.0, 1.0)
        return if (e <= 0.5) {
            (e * e) / 3.0
        } else {
            (kotlin.math.exp((e - 0.55991073) / 0.17883277) + 0.28466892) / 12.0
        }
    }

    fun rec709Oetf(linear: Double): Double {
        val l = linear.coerceIn(0.0, 1.0)
        return if (l < 0.018) 4.5 * l else 1.099 * l.pow(0.45) - 0.099
    }

    fun hableToneMapScalar(x: Double): Double {
        val a = 0.15
        val b = 0.50
        val c = 0.10
        val d = 0.20
        val e = 0.02
        val f = 0.30
        return ((x * (a * x + c * b) + d * e) / (x * (a * x + b) + d * f)) - e / f
    }

    fun toneMapLinearToSdr(rLin: Double, gLin: Double, bLin: Double, exposureScale: Double): Rgb {
        val whiteScale = 1.0 / hableToneMapScalar(4.0)
        val r = rec709Oetf((hableToneMapScalar(max(rLin, 0.0) * exposureScale) * whiteScale).coerceIn(0.0, 1.0))
        val g = rec709Oetf((hableToneMapScalar(max(gLin, 0.0) * exposureScale) * whiteScale).coerceIn(0.0, 1.0))
        val b = rec709Oetf((hableToneMapScalar(max(bLin, 0.0) * exposureScale) * whiteScale).coerceIn(0.0, 1.0))
        return Rgb(r, g, b)
    }

    /**
     * Exact reference of `GL_SHADER_DV_P5_FULL`:
     * Takes the broken RGB produced when SurfaceTexture decodes raw `(I, P, T)` as Rec.709/BT.2020/BT.601 YCbCr,
     * recovers `(I, P, T)`, converts IPTPQc2 -> PQ LMS -> Linear LMS -> Linear Rec.709,
     * and applies filmic Hable SDR tone-mapping + Rec.709 OETF.
     */
    fun dvProfile5BrokenRgbToSdr(rgb: Rgb, matrixMode: Int = 0): Rgb {
        // Step 1: Invert SurfaceTexture's YCbCr->RGB matrix back to raw IPTPQc2 channels
        val i: Double
        val p: Double
        val t: Double
        when (matrixMode) {
            1 -> { // BT.2020
                i = 0.262700 * rgb.r + 0.678000 * rgb.g + 0.059300 * rgb.b
                p = -0.139630 * rgb.r - 0.360370 * rgb.g + 0.500000 * rgb.b
                t = 0.500000 * rgb.r - 0.459786 * rgb.g - 0.040214 * rgb.b
            }
            2 -> { // BT.601
                i = 0.299000 * rgb.r + 0.587000 * rgb.g + 0.114000 * rgb.b
                p = -0.168736 * rgb.r - 0.331264 * rgb.g + 0.500000 * rgb.b
                t = 0.500000 * rgb.r - 0.418688 * rgb.g - 0.081312 * rgb.b
            }
            else -> { // BT.709 (default)
                i = 0.212600 * rgb.r + 0.715200 * rgb.g + 0.072200 * rgb.b
                p = -0.114572 * rgb.r - 0.385428 * rgb.g + 0.500000 * rgb.b
                t = 0.500000 * rgb.r - 0.454153 * rgb.g - 0.045847 * rgb.b
            }
        }

        // Step 2: Inverse IPTPQc2 -> PQ-encoded LMS
        val lPq = i + 0.097569 * p + 0.205226 * t
        val mPq = i - 0.113880 * p + 0.133217 * t
        val sPq = i + 0.032615 * p - 0.676890 * t

        // Step 3: ST.2084 PQ EOTF -> linear LMS (normalized to 10,000 nits)
        val lLin = pqEotf(lPq)
        val mLin = pqEotf(mPq)
        val sLin = pqEotf(sPq)

        // Step 4: LMS (Dolby c2=0.02) -> Linear Rec.709 (exact BT.2087 * inv(C2 * HPE))
        val r709 = 6.546131 * lLin - 5.681256 * mLin + 0.135125 * sLin
        val g709 = -1.430119 * lLin + 2.702369 * mLin - 0.272250 * sLin
        val b709 = -0.033848 * lLin - 0.302843 * mLin + 1.336690 * sLin

        // Step 5: Filmic SDR tone-map
        return toneMapLinearToSdr(r709, g709, b709, exposureScale = 24.0)
    }

    fun hdr10PqToSdr(rgb: Rgb): Rgb {
        val r2020 = pqEotf(rgb.r)
        val g2020 = pqEotf(rgb.g)
        val b2020 = pqEotf(rgb.b)

        val r709 = 1.6604910 * r2020 - 0.5876411 * g2020 - 0.0728499 * b2020
        val g709 = -0.1245505 * r2020 + 1.1328999 * g2020 - 0.0083494 * b2020
        val b709 = -0.0181508 * r2020 - 0.1005789 * g2020 + 1.1187297 * b2020

        return toneMapLinearToSdr(r709, g709, b709, exposureScale = 24.0)
    }

    fun hlgToSdr(rgb: Rgb): Rgb {
        val r2020 = hlgInverseOetf(rgb.r)
        val g2020 = hlgInverseOetf(rgb.g)
        val b2020 = hlgInverseOetf(rgb.b)
        val ys = (0.2627 * r2020 + 0.6780 * g2020 + 0.0593 * b2020).coerceAtLeast(1e-6)
        val ootfGain = ys.pow(0.2)
        val rL = r2020 * ootfGain
        val gL = g2020 * ootfGain
        val bL = b2020 * ootfGain

        val r709 = 1.6604910 * rL - 0.5876411 * gL - 0.0728499 * bL
        val g709 = -0.1245505 * rL + 1.1328999 * gL - 0.0083494 * bL
        val b709 = -0.0181508 * rL - 0.1005789 * gL + 1.1187297 * bL

        return toneMapLinearToSdr(r709, g709, b709, exposureScale = 2.6)
    }

    fun simulateBrokenDvProfile5SurfaceRgb(r2020: Double, g2020: Double, b2020: Double): Rgb {
        val l0 = (1688.0 * r2020 + 2146.0 * g2020 + 262.0 * b2020) / 4096.0
        val m0 = (683.0 * r2020 + 2951.0 * g2020 + 462.0 * b2020) / 4096.0
        val s0 = (99.0 * r2020 + 309.0 * g2020 + 3688.0 * b2020) / 4096.0
        val l = 0.96 * l0 + 0.02 * m0 + 0.02 * s0
        val m = 0.02 * l0 + 0.96 * m0 + 0.02 * s0
        val s = 0.02 * l0 + 0.02 * m0 + 0.96 * s0

        fun pqOetf(v: Double): Double {
            val y = max(v, 0.0).pow(PQ_M1)
            return ((PQ_C1 + PQ_C2 * y) / (1.0 + PQ_C3 * y)).pow(PQ_M2)
        }
        val lp = pqOetf(l)
        val mp = pqOetf(m)
        val sp = pqOetf(s)

        val i = 0.400007 * lp + 0.399993 * mp + 0.200000 * sp
        val p = 4.454925 * lp - 4.850915 * mp + 0.395990 * sp
        val t = 0.805602 * lp + 0.357194 * mp - 1.162796 * sp

        val rBad = i + 1.5748 * t
        val gBad = i - 0.1873 * p - 0.4681 * t
        val bBad = i + 1.8556 * p
        return Rgb(rBad, gBad, bBad)
    }
}
