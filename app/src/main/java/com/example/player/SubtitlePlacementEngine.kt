package com.example.player

import android.graphics.Color as AndroidColor
import android.graphics.Typeface
import android.text.Layout
import android.util.TypedValue
import androidx.annotation.OptIn
import androidx.media3.common.text.Cue
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.CaptionStyleCompat
import androidx.media3.ui.SubtitleView
import com.example.model.SubtitleAppearance
import com.example.model.SubtitleBgPreset
import com.example.model.SubtitleHorizontalAlign
import com.example.model.SubtitlePositionPreset
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Pure placement geometry computed from [SubtitleAppearance] for Media3 [Cue] rendering.
 */
data class CuePlacementSpec(
    val positionFraction: Float,
    val positionAnchor: Int,
    val lineFraction: Float,
    val lineAnchor: Int,
    val textAlignment: Layout.Alignment,
    val maxWidthFraction: Float
)

/**
 * Independent ARGB colors computed from [SubtitleAppearance] text and background opacity controls.
 */
data class ResolvedSubtitleColors(
    val foregroundArgb: Int,
    val backgroundArgb: Int,
    val edgeArgb: Int
)

/**
 * CineStream v1.46 Subtitle Placement & Dual-Opacity Engine.
 *
 * Transforms incoming Media3 [Cue] objects (SRT, WebVTT, ASS/SSA, TTML, HLS/DASH, EIA-608/708,
 * and bitmap PGS/VobSub) so subtitles can sit anywhere on screen (`4%..96%` X, `6%..94%` Y) with
 * explicit `Left` / `Center` / `Right` paragraph alignment, safe edge-clamped line wrapping, and
 * independent foreground text opacity (`20%..100%`) plus background box opacity (`0%..100%`).
 */
@OptIn(UnstableApi::class)
object SubtitlePlacementEngine {

    const val NUDGE_STEP_PERCENT = 2
    const val OPACITY_STEP_PERCENT = 10
    const val DEFAULT_LIVE_PREVIEW_TEXT = "CineStream Subtitle Preview — Move anywhere on screen"
    private const val SAFE_EDGE_MARGIN_FRACTION = 0.04f
    private const val SHADOW_OPACITY_MULTIPLIER = 0.80f
    private const val CINEMA_DIM_RGB = 0x00080A0F
    private const val SOLID_BLACK_RGB = 0x00000000

    /**
     * Combines an RGB color with a `0..100` percentage opacity into an ARGB int.
     */
    fun withOpacity(rgbColor: Int, opacityPercent: Int): Int {
        val clamped = opacityPercent.coerceIn(0, 100)
        val alpha = ((clamped * 255f) / 100f).roundToInt().coerceIn(0, 255)
        return (alpha shl 24) or (rgbColor and 0x00FFFFFF)
    }

    /**
     * Resolves independent foreground, drop-shadow edge, and background box ARGB colors.
     *
     * - Text foreground honors `textOpacityPercent` (`20%..100%`).
     * - Drop-shadow alpha scales proportionally with text opacity (`80%` of text alpha) so translucent
     *   text never gets trapped behind a harsh opaque black shadow.
     * - Background box honors `bgOpacityPercent` (`0%..100%`), transparently turning into Shadow Only
     *   at `0%` and automatically using dark Cinema Dim tint (`#080A0F`) whenever opacity is raised
     *   above `0%` even if the previous preset was `TRANSPARENT`.
     */
    fun resolveColors(appearance: SubtitleAppearance): ResolvedSubtitleColors {
        val textPct = appearance.textOpacityPercent.coerceIn(
            SubtitleAppearance.MIN_TEXT_OPACITY_PERCENT,
            SubtitleAppearance.MAX_TEXT_OPACITY_PERCENT
        )
        val bgPct = appearance.bgOpacityPercent.coerceIn(
            SubtitleAppearance.MIN_BG_OPACITY_PERCENT,
            SubtitleAppearance.MAX_BG_OPACITY_PERCENT
        )
        val foreground = withOpacity(appearance.colorPreset.argb, textPct)
        val shadowPct = (textPct * SHADOW_OPACITY_MULTIPLIER).roundToInt().coerceIn(0, 100)
        val edge = withOpacity(SOLID_BLACK_RGB, shadowPct)
        val background = if (bgPct == 0) {
            AndroidColor.TRANSPARENT
        } else {
            val baseRgb = if (appearance.bgPreset == SubtitleBgPreset.SOLID) {
                SOLID_BLACK_RGB
            } else {
                CINEMA_DIM_RGB
            }
            withOpacity(baseRgb, bgPct)
        }
        return ResolvedSubtitleColors(
            foregroundArgb = foreground,
            backgroundArgb = background,
            edgeArgb = edge
        )
    }

    fun buildCaptionStyle(appearance: SubtitleAppearance): CaptionStyleCompat {
        val colors = resolveColors(appearance)
        return CaptionStyleCompat(
            colors.foregroundArgb,
            colors.backgroundArgb,
            AndroidColor.TRANSPARENT,
            CaptionStyleCompat.EDGE_TYPE_DROP_SHADOW,
            colors.edgeArgb,
            Typeface.SANS_SERIF
        )
    }

    /**
     * Computes Media3 fractional cue placement, anchor types, text alignment, and edge-safe width
     * bounds so captions never clip off the left, right, top, or bottom of the screen.
     */
    fun resolveCuePlacement(appearance: SubtitleAppearance): CuePlacementSpec {
        val clampedX = appearance.xPercent.coerceIn(
            SubtitleAppearance.MIN_X_PERCENT,
            SubtitleAppearance.MAX_X_PERCENT
        )
        val clampedY = appearance.yPercent.coerceIn(
            SubtitleAppearance.MIN_Y_PERCENT,
            SubtitleAppearance.MAX_Y_PERCENT
        )
        val xFrac = clampedX / 100f
        val yFrac = clampedY / 100f

        val positionAnchor: Int
        val textAlignment: Layout.Alignment
        val maxWidth: Float
        when (appearance.horizontalAlign) {
            SubtitleHorizontalAlign.LEFT -> {
                positionAnchor = Cue.ANCHOR_TYPE_START
                textAlignment = Layout.Alignment.ALIGN_NORMAL
                maxWidth = (1.0f - xFrac - SAFE_EDGE_MARGIN_FRACTION).coerceIn(0.24f, 0.92f)
            }
            SubtitleHorizontalAlign.CENTER -> {
                positionAnchor = Cue.ANCHOR_TYPE_MIDDLE
                textAlignment = Layout.Alignment.ALIGN_CENTER
                val halfSpan = min(xFrac, 1.0f - xFrac)
                maxWidth = (halfSpan * 2.0f - SAFE_EDGE_MARGIN_FRACTION).coerceIn(0.28f, 0.92f)
            }
            SubtitleHorizontalAlign.RIGHT -> {
                positionAnchor = Cue.ANCHOR_TYPE_END
                textAlignment = Layout.Alignment.ALIGN_OPPOSITE
                maxWidth = (xFrac - SAFE_EDGE_MARGIN_FRACTION).coerceIn(0.24f, 0.92f)
            }
        }

        val lineAnchor = when {
            clampedY <= 33 -> Cue.ANCHOR_TYPE_START
            clampedY <= 66 -> Cue.ANCHOR_TYPE_MIDDLE
            else -> Cue.ANCHOR_TYPE_END
        }

        return CuePlacementSpec(
            positionFraction = xFrac,
            positionAnchor = positionAnchor,
            lineFraction = yFrac,
            lineAnchor = lineAnchor,
            textAlignment = textAlignment,
            maxWidthFraction = maxWidth
        )
    }

    /**
     * Rewrites each cue with explicit screen coordinates and alignment while preserving rich spans
     * and embedded bitmaps. If [rawCues] is empty and [previewTextWhenEmpty] is non-blank (e.g.,
     * while the Live Position bar is open during silent video), injects a live sample cue rendered
     * through the exact same pipeline.
     */
    fun transformCues(
        rawCues: List<Cue>,
        appearance: SubtitleAppearance,
        previewTextWhenEmpty: String? = null
    ): List<Cue> {
        val spec = resolveCuePlacement(appearance)
        if (rawCues.isEmpty()) {
            if (previewTextWhenEmpty.isNullOrBlank()) return emptyList()
            return listOf(
                Cue.Builder()
                    .setText(previewTextWhenEmpty)
                    .setPosition(spec.positionFraction)
                    .setPositionAnchor(spec.positionAnchor)
                    .setLine(spec.lineFraction, Cue.LINE_TYPE_FRACTION)
                    .setLineAnchor(spec.lineAnchor)
                    .setTextAlignment(spec.textAlignment)
                    .setMultiRowAlignment(spec.textAlignment)
                    .setSize(spec.maxWidthFraction)
                    .build()
            )
        }

        return rawCues.map { cue ->
            val builder = cue.buildUpon()
                .setPosition(spec.positionFraction)
                .setPositionAnchor(spec.positionAnchor)
                .setLine(spec.lineFraction, Cue.LINE_TYPE_FRACTION)
                .setLineAnchor(spec.lineAnchor)

            if (cue.bitmap == null) {
                builder
                    .setTextAlignment(spec.textAlignment)
                    .setMultiRowAlignment(spec.textAlignment)
                    .setSize(spec.maxWidthFraction)
            }
            builder.build()
        }
    }

    /**
     * Applies full placement, font scaling, independent text/box opacity, and transformed cues to
     * a dedicated Media3 [SubtitleView].
     */
    fun applyToSubtitleView(
        subtitleView: SubtitleView,
        rawCues: List<Cue>,
        appearance: SubtitleAppearance,
        isTv: Boolean,
        previewTextWhenEmpty: String? = null
    ) {
        val transformed = transformCues(rawCues, appearance, previewTextWhenEmpty)
        val hasBitmapCues = transformed.any { it.bitmap != null }
        val tvBoost = if (isTv) 1.35f else 1.0f

        subtitleView.setApplyEmbeddedStyles(false)
        subtitleView.setApplyEmbeddedFontSizes(false)
        subtitleView.setFixedTextSize(
            TypedValue.COMPLEX_UNIT_SP,
            appearance.textSize.sp * tvBoost
        )
        subtitleView.setStyle(buildCaptionStyle(appearance))
        // Fractional line placement encodes exact vertical position; keep bottom padding tiny
        // so SubtitleView does not fight user coordinates near the bottom edge.
        subtitleView.setBottomPaddingFraction(0.02f)
        // Text cues bake exact text/shadow/box alpha inside CaptionStyleCompat; bitmap cues (PGS/VobSub)
        // honor textOpacityPercent via view alpha so opacity works uniformly on image subtitles too.
        subtitleView.alpha = if (hasBitmapCues) {
            appearance.textOpacityPercent.coerceIn(
                SubtitleAppearance.MIN_TEXT_OPACITY_PERCENT,
                SubtitleAppearance.MAX_TEXT_OPACITY_PERCENT
            ) / 100f
        } else {
            1.0f
        }
        subtitleView.setCues(transformed)
    }

    /**
     * Clamps nudged `(xPercent, yPercent)` inside safe viewport coordinates.
     */
    fun nudgeXY(appearance: SubtitleAppearance, deltaX: Int, deltaY: Int): Pair<Int, Int> {
        val nextX = (appearance.xPercent + deltaX).coerceIn(
            SubtitleAppearance.MIN_X_PERCENT,
            SubtitleAppearance.MAX_X_PERCENT
        )
        val nextY = (appearance.yPercent + deltaY).coerceIn(
            SubtitleAppearance.MIN_Y_PERCENT,
            SubtitleAppearance.MAX_Y_PERCENT
        )
        return nextX to nextY
    }

    /**
     * Returns `true` when the floating live placement bar should dock at the TOP of the screen
     * (because subtitles are in the lower half `Y >= 50%`), preventing the bar from ever covering
     * the subtitles being positioned.
     */
    fun shouldDockBarAtTop(appearance: SubtitleAppearance): Boolean = appearance.yPercent >= 50

    /**
     * Returns `true` when the Secondary (Dual) Subtitle overlay should flip to the BOTTOM edge
     * (because primary subtitles have been placed in the upper zone `Y <= 35%`).
     */
    fun shouldDockSecondaryAtBottom(appearance: SubtitleAppearance): Boolean = appearance.yPercent <= 35

    /**
     * Formats the concise JetBrains Mono telemetry badge displayed in the live placement bar and
     * Subtitle sheet header (e.g. `"Bottom-Center · X 50% Y 90% · Text 100% · Box 70%"`).
     */
    fun formatTelemetryBadge(appearance: SubtitleAppearance): String {
        val zoneLabel = if (appearance.positionPreset == SubtitlePositionPreset.CUSTOM) {
            "Custom (${appearance.horizontalAlign.label})"
        } else {
            appearance.positionPreset.label
        }
        return "$zoneLabel · X ${appearance.xPercent}% Y ${appearance.yPercent}% · " +
            "Text ${appearance.textOpacityPercent}% · Box ${appearance.bgOpacityPercent}%"
    }
}
