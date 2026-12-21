package com.xnotes.core.tools

import com.xnotes.core.model.AdaptiveColor
import com.xnotes.core.model.Rgba

/** The preset ink colours (spec 04 §4). Ink colour is global across stroke tools. */
object InkPalette {
    private fun hex(rgb: Int) = Rgba((rgb shr 16) and 0xFF, (rgb shr 8) and 0xFF, rgb and 0xFF, 255)

    /** The canonical toolbar swatches in light-paper space; dark/OLED derives its view by inverting HSL lightness. */
    val light = listOf(
        hex(0xD6336C), hex(0x1A1726), hex(0x5B3FD6), hex(0x0F8A8A), hex(0xB7791F),
        hex(0x1E8C45), hex(0xD93030), hex(0x2457E0), hex(0xE0661A), hex(0x5E9A0A),
        hex(0x0A84C2), hex(0x6E6E78), hex(0x8B5A2E), hex(0x283C8C), hex(0xECECEC),
    )

    /** Exact HSL lightness-inverses of [light], shown on dark/OLED chrome and dark paper. */
    val dark: List<Rgba> = light.map { AdaptiveColor.invertLightness(it) }

    /** Canonical unified preset swatches (light-paper space). */
    val presets: List<Rgba> = light

    val DEFAULT = light[0]

    /** What a stroke, tape or shape saved without a colour has always loaded as; pinned, it must not follow [DEFAULT]. */
    val LEGACY = Rgba(0, 230, 118, 255)

    /** The one swatch set before light and dark had their own, to tell an untouched set from an edited one. */
    val legacyPresets = listOf(
        LEGACY, hex(0xECECEC), hex(0xFF5C5C), hex(0xFFC740), hex(0x58C4FF), hex(0xC786FF), hex(0x808080),
        hex(0xFF913C), hex(0xFF69B4), hex(0x4678FF), hex(0xBEF03C), hex(0x00BEB4), hex(0xA06E46), hex(0x283C8C), hex(0x141414),
    )

    /** Most swatches the toolbar can show; one per preset. */
    val MAX_SWATCHES = light.size
}
