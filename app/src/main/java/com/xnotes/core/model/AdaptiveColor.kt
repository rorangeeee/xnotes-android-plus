package com.xnotes.core.model

import com.xnotes.core.pal.BlendMode

/**
 * Selective hue-preserving HSL lightness inversion for the unified light/dark color system.
 *
 * Colors are stored canonically in **light-paper space**. On light paper (and Vision exports),
 * colors render directly. On dark paper (or dark-inverted PDF pages), only near-grayscale inks
 * (`chroma <= NEUTRAL_CHROMA_MAX`) and extreme near-black / near-white colors
 * (`max + min <= EXTREME_SUM_LOW` or `max + min >= EXTREME_SUM_HIGH`, i.e., `L <= ~16%` or
 * `L >= ~84%`) shift by `offset = 255 - (max(r, g, b) + min(r, g, b))`. Mid-range chromatic colors
 * keep their exact RGB so intentional color coding stays consistent across themes.
 *
 * Because the lightness band is symmetric around `255` and chroma is preserved, [invertLightness]
 * remains a bit-exact involution (`invertLightness(invertLightness(c)) == c`).
 */
object AdaptiveColor {

    /** Maximum RGB channel spread (`max - min`) treated as near-grayscale ink. */
    const val NEUTRAL_CHROMA_MAX = 28

    /** Lower `max + min` cutoff (0..510 scale; ~16.1% HSL lightness) for extreme near-black colors. */
    const val EXTREME_SUM_LOW = 82

    /** Upper `max + min` cutoff (symmetric around 255; ~83.9% HSL lightness) for extreme near-white colors. */
    const val EXTREME_SUM_HIGH = 510 - EXTREME_SUM_LOW

    /** Canonical light-paper default text color (near-black). */
    val LIGHT_DEFAULT_TEXT = Rgba(28, 28, 28, 255)

    /** Canonical light-paper default table rule color. */
    val LIGHT_TABLE_RULE = Rgba(100, 100, 100, 255)

    /** Default paper used for light exports when the current theme is dark. */
    val LIGHT_EXPORT_PAPER = Rgba(255, 255, 255, 255)

    /** Default paper used for dark exports when the current theme is light. */
    val DARK_EXPORT_PAPER = Rgba(22, 22, 26, 255)

    /**
     * True when [c] should invert lightness between light and dark paper:
     * near-grayscale colors (`chroma <= NEUTRAL_CHROMA_MAX`) or extreme near-black/near-white
     * colors (`max + min <= EXTREME_SUM_LOW` or `>= EXTREME_SUM_HIGH`).
     */
    fun shouldAdapt(c: Rgba): Boolean {
        val max = maxOf(c.r, c.g, c.b)
        val min = minOf(c.r, c.g, c.b)
        val sum = max + min
        return (max - min) <= NEUTRAL_CHROMA_MAX || sum <= EXTREME_SUM_LOW || sum >= EXTREME_SUM_HIGH
    }

    /**
     * Invert HSL lightness (`L' = 1 - L`) for colors matching [shouldAdapt], leaving mid-range
     * chromatic colors unchanged. Preserves hue, HSL saturation, and alpha.
     */
    fun invertLightness(c: Rgba): Rgba {
        val max = maxOf(c.r, c.g, c.b)
        val min = minOf(c.r, c.g, c.b)
        val sum = max + min
        if ((max - min) > NEUTRAL_CHROMA_MAX && sum > EXTREME_SUM_LOW && sum < EXTREME_SUM_HIGH) {
            return c
        }
        val offset = 255 - sum
        return Rgba(
            (c.r + offset).coerceIn(0, 255),
            (c.g + offset).coerceIn(0, 255),
            (c.b + offset).coerceIn(0, 255),
            c.a,
        )
    }

    /** Transform a canonical light-paper color into its display color for the active paper. */
    fun forDisplay(c: Rgba, darkPaper: Boolean): Rgba =
        if (darkPaper) invertLightness(c) else c

    /** Transform a display color picked on the active paper back into canonical light-paper space. */
    fun toCanonical(c: Rgba, darkPaper: Boolean): Rgba =
        if (darkPaper) invertLightness(c) else c

    /** Swap separable highlighter blend modes between light (`MULTIPLY`) and dark (`SCREEN`) paper. */
    fun invertBlend(blend: BlendMode): BlendMode = when (blend) {
        BlendMode.MULTIPLY -> BlendMode.SCREEN
        BlendMode.SCREEN -> BlendMode.MULTIPLY
        BlendMode.SRC_OVER -> BlendMode.SRC_OVER
    }

    /** True when [paper] is dark enough that canonical light-paper ink should invert for contrast. */
    fun isDarkPaper(paper: Rgba): Boolean = paper.luminance() < 0.5

    /**
     * True when ink drawn on this page should invert lightness:
     * - Imported PDF pages follow the PDF inversion filter (`pdfInvert >= 50`).
     * - Plain note pages and infinite canvases follow the effective paper luminance.
     */
    fun isDarkPage(isPdfPage: Boolean, paper: Rgba, pdfInvert: Int = 0): Boolean =
        if (isPdfPage) pdfInvert >= 50 else isDarkPaper(paper)
}
