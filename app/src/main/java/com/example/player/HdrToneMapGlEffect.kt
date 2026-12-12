package com.example.player

import android.content.Context
import android.media.MediaFormat
import android.opengl.GLES20
import androidx.annotation.OptIn
import androidx.media3.common.VideoFrameProcessingException
import androidx.media3.common.util.GlProgram
import androidx.media3.common.util.GlUtil
import androidx.media3.common.util.Size
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.BaseGlShaderProgram
import androidx.media3.effect.GlEffect
import androidx.media3.effect.GlShaderProgram
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

/**
 * Live-switchable Media3 [GlEffect] performing real-time GPU HDR-to-SDR color-space conversion
 * and tone-mapping via an atomic `uMode` shader uniform:
 * - **Zero-reload live switching**: Toggling `Auto` / `DV Fix` / `Force SDR` / `Off` or stepping
 *   down GPU shader quality (`Full` -> `Fast` -> `Off`) updates `uMode` atomically on the very
 *   next GL frame (< 16 ms) with zero playback interruption or black flash.
 * - **Exact YCbCr matrix inversion**: `uMatrixMode` (`0 = BT.709`, `1 = BT.2020`, `2 = BT.601`)
 *   tracks the live `MediaCodec` output `KEY_COLOR_STANDARD` so Dolby Vision Profile 5 (`IPTPQc2`)
 *   recovery matches whatever matrix Android's `SurfaceTexture` used.
 * - **Universal OpenGL ES 2.0 compatibility**: Uses standard 8-bit FBOs (`useHighPrecisionColorComponents = false`)
 *   and GLSL ES 1.00 for maximum stability on Android 7–16 phones & TVs (Mali, PowerVR, Adreno).
 */
@OptIn(UnstableApi::class)
class HdrToneMapGlEffect(
    initialPipeline: HdrToneMappingPipeline = HdrToneMappingPipeline.PASSTHROUGH,
    private val onShaderError: ((Throwable) -> Unit)? = null
) : GlEffect {

    private val activePipelineRef = AtomicReference(initialPipeline)
    private val ycbcrMatrixModeRef = AtomicInteger(MATRIX_BT709)

    val pipeline: HdrToneMappingPipeline
        get() = activePipelineRef.get()

    fun setPipeline(next: HdrToneMappingPipeline) {
        activePipelineRef.set(next)
    }

    fun setYcbcrMatrixFromColorStandard(colorStandard: Int) {
        val mode = when (colorStandard) {
            MediaFormat.COLOR_STANDARD_BT2020 -> MATRIX_BT2020
            MediaFormat.COLOR_STANDARD_BT601_NTSC,
            MediaFormat.COLOR_STANDARD_BT601_PAL -> MATRIX_BT601
            else -> MATRIX_BT709
        }
        ycbcrMatrixModeRef.set(mode)
    }

    fun resetYcbcrMatrix() {
        ycbcrMatrixModeRef.set(MATRIX_BT709)
    }

    // Always return false while attached so Media3 keeps our live-uniform shader program alive
    // and switching uMode from 0 (Passthrough) <-> 1..6 takes effect on the very next frame!
    override fun isNoOp(inputWidth: Int, inputHeight: Int): Boolean = false

    override fun toGlShaderProgram(context: Context, useHdr: Boolean): GlShaderProgram {
        return try {
            HdrToneMapShaderProgram(
                pipelineProvider = { activePipelineRef.get() },
                matrixModeProvider = { ycbcrMatrixModeRef.get() }
            )
        } catch (t: Throwable) {
            onShaderError?.invoke(t)
            val ex = (t as? Exception) ?: RuntimeException(t)
            throw VideoFrameProcessingException.from(ex)
        }
    }

    companion object {
        const val MATRIX_BT709 = 0
        const val MATRIX_BT2020 = 1
        const val MATRIX_BT601 = 2
    }
}

@OptIn(UnstableApi::class)
private class HdrToneMapShaderProgram(
    private val pipelineProvider: () -> HdrToneMappingPipeline,
    private val matrixModeProvider: () -> Int
) : BaseGlShaderProgram(
    /* useHighPrecisionColorComponents = */ false,
    /* texturePoolCapacity = */ 1
) {
    private val glProgram: GlProgram = try {
        GlProgram(
            HdrToneMapShaders.VERTEX_SHADER,
            HdrToneMapShaders.FRAGMENT_LIVE_UBER
        ).apply {
            setBufferAttribute(
                "aFramePosition",
                GlUtil.getNormalizedCoordinateBounds(),
                GlUtil.HOMOGENEOUS_COORDINATE_VECTOR_SIZE
            )
        }
    } catch (e: Exception) {
        throw VideoFrameProcessingException.from(e)
    }

    override fun configure(inputWidth: Int, inputHeight: Int): Size {
        return Size(inputWidth, inputHeight)
    }

    override fun drawFrame(inputTexId: Int, presentationTimeUs: Long) {
        try {
            glProgram.use()
            glProgram.setSamplerTexIdUniform("uTexSampler", inputTexId, 0)
            glProgram.setIntUniform("uMode", HdrToneMapShaders.modeIdFor(pipelineProvider()))
            glProgram.setIntUniform("uMatrixMode", matrixModeProvider())
            glProgram.bindAttributesAndUniforms()
            GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
            GlUtil.checkGlError()
        } catch (e: Exception) {
            throw VideoFrameProcessingException.from(e)
        }
    }

    override fun release() {
        super.release()
        runCatching { glProgram.delete() }
    }
}

/**
 * Pure-string GLSL ES 1.00 vertex & fragment shaders for all 6 GPU tone-mapping modes plus
 * the unified live-switchable uber shader (`FRAGMENT_LIVE_UBER`).
 */
object HdrToneMapShaders {

    const val MODE_PASSTHROUGH = 0
    const val MODE_DV_P5_FULL = 1
    const val MODE_DV_P5_FAST = 2
    const val MODE_HDR10_FULL = 3
    const val MODE_HDR10_FAST = 4
    const val MODE_HLG_FULL = 5
    const val MODE_HLG_FAST = 6

    fun modeIdFor(pipeline: HdrToneMappingPipeline): Int = when (pipeline) {
        HdrToneMappingPipeline.GL_SHADER_DV_P5_FULL -> MODE_DV_P5_FULL
        HdrToneMappingPipeline.GL_SHADER_DV_P5_FAST -> MODE_DV_P5_FAST
        HdrToneMappingPipeline.GL_SHADER_HDR10_FULL -> MODE_HDR10_FULL
        HdrToneMappingPipeline.GL_SHADER_HDR10_FAST -> MODE_HDR10_FAST
        HdrToneMappingPipeline.GL_SHADER_HLG_FULL -> MODE_HLG_FULL
        HdrToneMappingPipeline.GL_SHADER_HLG_FAST -> MODE_HLG_FAST
        else -> MODE_PASSTHROUGH
    }

    const val VERTEX_SHADER: String = """
        attribute vec4 aFramePosition;
        varying vec2 vTexSamplingCoord;
        void main() {
            gl_Position = aFramePosition;
            vTexSamplingCoord = aFramePosition.xy * 0.5 + 0.5;
        }
    """

    private const val FRAGMENT_HEADER: String = """
        #ifdef GL_FRAGMENT_PRECISION_HIGH
        precision highp float;
        #else
        precision mediump float;
        #endif
        uniform sampler2D uTexSampler;
        varying vec2 vTexSamplingCoord;
    """

    private const val PQ_AND_HABLE_HELPERS: String = """
        vec3 pqEotf(vec3 v) {
            vec3 c = clamp(v, 0.0, 1.0);
            vec3 p = pow(max(c, vec3(0.00001)), vec3(0.0126833135));
            vec3 num = max(p - vec3(0.8359375), vec3(0.0));
            vec3 den = max(vec3(18.8515625) - vec3(18.6875) * p, vec3(0.00001));
            return pow(num / den, vec3(6.277394636));
        }

        vec3 hlgInvOetf(vec3 e) {
            vec3 c = clamp(e, 0.0, 1.0);
            vec3 lo = (c * c) / 3.0;
            vec3 hi = (exp((c - vec3(0.55991073)) / 0.17883277) + vec3(0.28466892)) / 12.0;
            return mix(lo, hi, step(vec3(0.5), c));
        }

        vec3 hableCurve(vec3 x) {
            const float A = 0.15;
            const float B = 0.50;
            const float C = 0.10;
            const float D = 0.20;
            const float E = 0.02;
            const float F = 0.30;
            return ((x * (A * x + C * B) + D * E) / (x * (A * x + B) + D * F)) - E / F;
        }

        vec3 rec709Oetf(vec3 lin) {
            vec3 c = clamp(lin, 0.0, 1.0);
            vec3 lo = 4.5 * c;
            vec3 hi = 1.099 * pow(max(c, vec3(0.00001)), vec3(0.45)) - 0.099;
            return mix(lo, hi, step(vec3(0.018), c));
        }

        vec3 toneMapLinearToSdr(vec3 rgb709, float exposure) {
            vec3 scaled = max(rgb709, vec3(0.0)) * exposure;
            vec3 mapped = hableCurve(scaled) * 1.4847;
            return rec709Oetf(clamp(mapped, 0.0, 1.0));
        }

        // Soft gamut-mapping + luminance-preserving Hable roll-off for Dolby Vision Profile 5:
        // Android SurfaceTexture clamps 10-bit IPTPQc2 to 8-bit RGB before our shader runs;
        // compressing negative/out-of-gamut LMS->RGB spikes toward neutral luminance and rolling
        // off highlight saturation avoids flat "oil-painted" patches on skin tones and skies.
        vec3 softGamutAndToneMapDvP5(vec3 rgb709, float exposure) {
            float luma = max(dot(rgb709, vec3(0.2126, 0.7152, 0.0722)), 0.0);
            float minComp = min(rgb709.r, min(rgb709.g, rgb709.b));
            vec3 gamutSafe = rgb709;
            if (minComp < 0.0 && luma > 0.0001) {
                float blend = clamp(-minComp / (luma - minComp + 0.0001), 0.0, 0.85);
                gamutSafe = mix(rgb709, vec3(luma), blend);
            }
            gamutSafe = max(gamutSafe, vec3(0.0));
            // Gentle chroma damping (0.86) counteracts missing per-scene DV RPU polynomial curves
            vec3 naturalRgb = mix(vec3(luma), gamutSafe, 0.86);
            vec3 scaled = naturalRgb * exposure;
            float scaledLuma = max(dot(scaled, vec3(0.2126, 0.7152, 0.0722)), 0.00001);
            float mappedLuma = hableCurve(vec3(scaledLuma)).x * 1.4847;
            vec3 lumaPreserved = scaled * (mappedLuma / scaledLuma);
            vec3 perChannel = hableCurve(scaled) * 1.4847;
            // Blend luminance-preserving midtones with soft per-channel highlight roll-off
            float hiWeight = smoothstep(0.35, 1.15, mappedLuma);
            vec3 mapped = mix(lumaPreserved, perChannel, 0.35 + 0.45 * hiWeight);
            float finalLuma = dot(mapped, vec3(0.2126, 0.7152, 0.0722));
            mapped = mix(mapped, vec3(finalLuma), hiWeight * 0.28);
            return rec709Oetf(clamp(mapped, 0.0, 1.0));
        }
    """

    /**
     * Unified GLSL ES 1.00 live-switchable shader supporting all 6 HDR/DV fix modes + zero-math passthrough.
     * Supports live `uMode` and `uMatrixMode` (BT.709 / BT.2020 / BT.601) uniform updates per frame.
     */
    val FRAGMENT_LIVE_UBER: String = """
        $FRAGMENT_HEADER
        uniform int uMode;
        uniform int uMatrixMode;
        $PQ_AND_HABLE_HELPERS

        vec3 recoverIpt(vec3 rgb, int matrixMode) {
            if (matrixMode == 1) {
                return vec3(
                    dot(rgb, vec3( 0.262700,  0.678000,  0.059300)),
                    dot(rgb, vec3(-0.139630, -0.360370,  0.500000)),
                    dot(rgb, vec3( 0.500000, -0.459786, -0.040214))
                );
            } else if (matrixMode == 2) {
                return vec3(
                    dot(rgb, vec3( 0.299000,  0.587000,  0.114000)),
                    dot(rgb, vec3(-0.168736, -0.331264,  0.500000)),
                    dot(rgb, vec3( 0.500000, -0.418688, -0.081312))
                );
            } else {
                return vec3(
                    dot(rgb, vec3( 0.212600,  0.715200,  0.072200)),
                    dot(rgb, vec3(-0.114572, -0.385428,  0.500000)),
                    dot(rgb, vec3( 0.500000, -0.454153, -0.045847))
                );
            }
        }

        void main() {
            vec4 src = texture2D(uTexSampler, vTexSamplingCoord);
            if (uMode == 0) {
                gl_FragColor = src;
                return;
            }
            if (uMode == 1) {
                // Dolby Vision Profile 5 (IPTPQc2) Full Quality -> Rec.709 SDR (anti-posterization)
                vec3 ipt = recoverIpt(src.rgb, uMatrixMode);
                vec3 lmsPq = vec3(
                    ipt.x + 0.097569 * ipt.y + 0.205226 * ipt.z,
                    ipt.x - 0.113880 * ipt.y + 0.133217 * ipt.z,
                    ipt.x + 0.032615 * ipt.y - 0.676890 * ipt.z
                );
                vec3 lmsLin = pqEotf(lmsPq);
                vec3 rgb709 = vec3(
                    dot(lmsLin, vec3( 6.546131, -5.681256,  0.135125)),
                    dot(lmsLin, vec3(-1.430119,  2.702369, -0.272250)),
                    dot(lmsLin, vec3(-0.033848, -0.302843,  1.336690))
                );
                gl_FragColor = vec4(softGamutAndToneMapDvP5(rgb709, 14.5), src.a);
                return;
            }
            if (uMode == 2) {
                // Dolby Vision Profile 5 Fast GPU path (zero pow() ALU cost, softened gamut)
                vec3 ipt = recoverIpt(src.rgb, uMatrixMode);
                vec3 lms = clamp(vec3(
                    ipt.x + 0.097569 * ipt.y + 0.205226 * ipt.z,
                    ipt.x - 0.113880 * ipt.y + 0.133217 * ipt.z,
                    ipt.x + 0.032615 * ipt.y - 0.676890 * ipt.z
                ), 0.0, 1.0);
                vec3 approxLin = lms * lms * lms;
                vec3 rgb709 = vec3(
                    dot(approxLin, vec3( 4.10, -3.25,  0.15)),
                    dot(approxLin, vec3(-0.95,  2.15, -0.20)),
                    dot(approxLin, vec3(-0.05, -0.22,  1.27))
                );
                float fastLuma = max(dot(rgb709, vec3(0.2126, 0.7152, 0.0722)), 0.0);
                rgb709 = max(mix(vec3(fastLuma), rgb709, 0.84), vec3(0.0));
                vec3 mapped = (rgb709 * 2.15) / (rgb709 * 2.15 + vec3(0.58));
                gl_FragColor = vec4(sqrt(clamp(mapped, 0.0, 1.0)), src.a);
                return;
            }
            if (uMode == 3) {
                // HDR10 ST.2084 PQ BT.2020 -> Rec.709 SDR Full Quality
                vec3 rgb2020 = pqEotf(src.rgb);
                vec3 rgb709 = vec3(
                    dot(rgb2020, vec3( 1.6604910, -0.5876411, -0.0728499)),
                    dot(rgb2020, vec3(-0.1245505,  1.1328999, -0.0083494)),
                    dot(rgb2020, vec3(-0.0181508, -0.1005789,  1.1187297))
                );
                gl_FragColor = vec4(toneMapLinearToSdr(rgb709, 24.0), src.a);
                return;
            }
            if (uMode == 4) {
                // HDR10 Fast GPU path
                vec3 c = clamp(src.rgb, 0.0, 1.0);
                vec3 approxLin = c * c * c;
                vec3 rgb709 = max(vec3(
                    dot(approxLin, vec3( 1.6605, -0.5876, -0.0728)),
                    dot(approxLin, vec3(-0.1246,  1.1329, -0.0083)),
                    dot(approxLin, vec3(-0.0182, -0.1006,  1.1187))
                ), vec3(0.0));
                vec3 mapped = (rgb709 * 2.6) / (rgb709 * 2.6 + vec3(0.52));
                gl_FragColor = vec4(sqrt(clamp(mapped, 0.0, 1.0)), src.a);
                return;
            }
            if (uMode == 5) {
                // HLG BT.2020 -> Rec.709 SDR Full Quality
                vec3 rgb2020 = hlgInvOetf(src.rgb);
                float ys = max(dot(rgb2020, vec3(0.2627, 0.6780, 0.0593)), 0.00001);
                vec3 lin2020 = rgb2020 * pow(ys, 0.2);
                vec3 rgb709 = vec3(
                    dot(lin2020, vec3( 1.6604910, -0.5876411, -0.0728499)),
                    dot(lin2020, vec3(-0.1245505,  1.1328999, -0.0083494)),
                    dot(lin2020, vec3(-0.0181508, -0.1005789,  1.1187297))
                );
                gl_FragColor = vec4(toneMapLinearToSdr(rgb709, 2.6), src.a);
                return;
            }
            // uMode == 6: HLG Fast GPU path
            vec3 c = clamp(src.rgb, 0.0, 1.0);
            vec3 lin2020 = c * c;
            vec3 rgb709 = max(vec3(
                dot(lin2020, vec3( 1.6605, -0.5876, -0.0728)),
                dot(lin2020, vec3(-0.1246,  1.1329, -0.0083)),
                dot(lin2020, vec3(-0.0182, -0.1006,  1.1187))
            ), vec3(0.0));
            vec3 mapped = (rgb709 * 1.45) / (rgb709 * 1.45 + vec3(0.45));
            gl_FragColor = vec4(sqrt(clamp(mapped, 0.0, 1.0)), src.a);
        }
    """

    // Individual shader references preserved for unit-test coverage and diagnostics
    val FRAGMENT_DV_P5_FULL: String = FRAGMENT_LIVE_UBER
    val FRAGMENT_DV_P5_FAST: String = FRAGMENT_LIVE_UBER
    val FRAGMENT_HDR10_FULL: String = FRAGMENT_LIVE_UBER
    val FRAGMENT_HDR10_FAST: String = FRAGMENT_LIVE_UBER
    val FRAGMENT_HLG_FULL: String = FRAGMENT_LIVE_UBER
    val FRAGMENT_HLG_FAST: String = FRAGMENT_LIVE_UBER

    fun fragmentShaderFor(pipeline: HdrToneMappingPipeline): String = FRAGMENT_LIVE_UBER
}
