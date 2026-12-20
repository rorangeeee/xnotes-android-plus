package com.xnotes.core.sync

import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Finds figure-crop directives inserted by the Vision model in page Markdown and maps normalized
 * bounding boxes to safe clamped pixel coordinates on the source page PNG.
 *
 * Supported syntaxes:
 * - `![caption](xnotes-crop:x1,y1,x2,y2)` (also `crop:...` and optional `[...]` brackets)
 * - `<!-- xnotes:crop bbox=[x1,y1,x2,y2] caption="..." -->` (in either attribute order)
 */
object CropDirectiveParser {

    data class CropRect(val left: Int, val top: Int, val right: Int, val bottom: Int) {
        val width: Int get() = right - left
        val height: Int get() = bottom - top
    }

    data class CropDirective(
        val fullMatch: String,
        val range: IntRange,
        val caption: String,
        val x1: Double,
        val y1: Double,
        val x2: Double,
        val y2: Double,
    )

    private const val NUM = """-?\d+(?:\.\d+)?"""
    private val MD_CROP = Regex(
        """!\[([^\]\r\n]*)\]\(\s*(?:xnotes-crop|crop)\s*:\s*\[?\s*($NUM)\s*,\s*($NUM)\s*,\s*($NUM)\s*,\s*($NUM)\s*\]?\s*\)""",
        RegexOption.IGNORE_CASE,
    )
    private val HTML_CROP_BBOX_FIRST = Regex(
        """<!--\s*xnotes:crop\s+bbox\s*=\s*\[?\s*($NUM)\s*,\s*($NUM)\s*,\s*($NUM)\s*,\s*($NUM)\s*\]?(?:\s+caption\s*=\s*(?:"([^"]*)"|'([^']*)'))?\s*-->""",
        RegexOption.IGNORE_CASE,
    )
    private val HTML_CROP_CAPTION_FIRST = Regex(
        """<!--\s*xnotes:crop\s+caption\s*=\s*(?:"([^"]*)"|'([^']*)')\s+bbox\s*=\s*\[?\s*($NUM)\s*,\s*($NUM)\s*,\s*($NUM)\s*,\s*($NUM)\s*\]?\s*-->""",
        RegexOption.IGNORE_CASE,
    )

    private const val MIN_CROP_PX = 12

    fun findDirectives(markdown: String): List<CropDirective> {
        val found = ArrayList<CropDirective>()
        for (m in MD_CROP.findAll(markdown)) {
            found.add(
                CropDirective(
                    fullMatch = m.value,
                    range = m.range,
                    caption = m.groupValues[1].trim().ifEmpty { "Figure" },
                    x1 = m.groupValues[2].toDoubleOrNull() ?: continue,
                    y1 = m.groupValues[3].toDoubleOrNull() ?: continue,
                    x2 = m.groupValues[4].toDoubleOrNull() ?: continue,
                    y2 = m.groupValues[5].toDoubleOrNull() ?: continue,
                ),
            )
        }
        for (m in HTML_CROP_BBOX_FIRST.findAll(markdown)) {
            if (overlapsAny(found, m.range)) continue
            val caption = m.groupValues[5].ifEmpty { m.groupValues[6] }.trim().ifEmpty { "Figure" }
            found.add(
                CropDirective(
                    fullMatch = m.value,
                    range = m.range,
                    caption = caption,
                    x1 = m.groupValues[1].toDoubleOrNull() ?: continue,
                    y1 = m.groupValues[2].toDoubleOrNull() ?: continue,
                    x2 = m.groupValues[3].toDoubleOrNull() ?: continue,
                    y2 = m.groupValues[4].toDoubleOrNull() ?: continue,
                ),
            )
        }
        for (m in HTML_CROP_CAPTION_FIRST.findAll(markdown)) {
            if (overlapsAny(found, m.range)) continue
            val caption = m.groupValues[1].ifEmpty { m.groupValues[2] }.trim().ifEmpty { "Figure" }
            found.add(
                CropDirective(
                    fullMatch = m.value,
                    range = m.range,
                    caption = caption,
                    x1 = m.groupValues[3].toDoubleOrNull() ?: continue,
                    y1 = m.groupValues[4].toDoubleOrNull() ?: continue,
                    x2 = m.groupValues[5].toDoubleOrNull() ?: continue,
                    y2 = m.groupValues[6].toDoubleOrNull() ?: continue,
                ),
            )
        }
        return found.sortedBy { it.range.first }
    }

    /**
     * Converts [d] into clamped pixel coordinates for a bitmap of size [imageWidth] x [imageHeight].
     * Automatically detects `0..1`, `0..1000`, or raw pixel coordinates.
     */
    fun toPixelRect(d: CropDirective, imageWidth: Int, imageHeight: Int, padPx: Int = 8): CropRect? {
        if (imageWidth <= 0 || imageHeight <= 0) return null
        val rx1 = min(d.x1, d.x2)
        val rx2 = max(d.x1, d.x2)
        val ry1 = min(d.y1, d.y2)
        val ry2 = max(d.y1, d.y2)
        val maxVal = max(max(rx1, rx2), max(ry1, ry2))
        val (sx, sy) = when {
            maxVal <= 1.0 -> imageWidth.toDouble() to imageHeight.toDouble()
            maxVal <= 1000.0 -> (imageWidth / 1000.0) to (imageHeight / 1000.0)
            else -> 1.0 to 1.0
        }
        val left = (floor(rx1 * sx).toInt() - padPx).coerceIn(0, imageWidth)
        val top = (floor(ry1 * sy).toInt() - padPx).coerceIn(0, imageHeight)
        val right = ((rx2 * sx).roundToInt() + padPx).coerceIn(0, imageWidth)
        val bottom = ((ry2 * sy).roundToInt() + padPx).coerceIn(0, imageHeight)
        if (right - left < MIN_CROP_PX || bottom - top < MIN_CROP_PX) return null
        return CropRect(left, top, right, bottom)
    }

    /** Replaces every [CropDirective] in [markdown] using [replacer], preserving surrounding text. */
    fun replaceAll(markdown: String, replacer: (Int, CropDirective) -> String): String {
        val directives = findDirectives(markdown)
        if (directives.isEmpty()) return markdown
        val sb = StringBuilder(markdown.length)
        var cursor = 0
        for ((idx, d) in directives.withIndex()) {
            if (d.range.first < cursor) continue
            sb.append(markdown, cursor, d.range.first)
            sb.append(replacer(idx, d))
            cursor = d.range.last + 1
        }
        sb.append(markdown, cursor, markdown.length)
        return sb.toString()
    }

    /** Returns every asset filename referenced inside `assets/<assetSlug>/...` in [markdown]. */
    fun extractAssetRefs(markdown: String, assetSlug: String): Set<String> {
        val escaped = Regex.escape(assetSlug)
        val regex = Regex("""assets/$escaped/([^)\s"'#?]+)""")
        return regex.findAll(markdown).map { it.groupValues[1] }.toSet()
    }

    private fun overlapsAny(existing: List<CropDirective>, range: IntRange): Boolean =
        existing.any { range.first <= it.range.last && it.range.first <= range.last }
}
