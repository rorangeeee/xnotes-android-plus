package com.xnotes.core.pal

import com.xnotes.core.geometry.Flip
import com.xnotes.core.geometry.Pt
import com.xnotes.core.geometry.Rect
import com.xnotes.core.model.AdaptiveColor
import com.xnotes.core.model.ImageData
import com.xnotes.core.model.Rgba
import com.xnotes.core.vector.VectorContour

/**
 * Wraps a [Renderer] to adapt canonical light-paper ink colors via [AdaptiveColor.invertLightness]
 * (near-grayscale and extreme near-black/near-white colors only) and swap highlighter blend modes
 * (`MULTIPLY` <-> `SCREEN`) when rendering onto dark paper.
 *
 * Photos ([drawImage]), paper backgrounds ([fillBackground]), and raw raster blits ([drawRaster])
 * pass through unchanged. Special painters (neon cores, audio pills) inspect [darkInk] and call
 * [raw] to bypass double-adaptation or keep white-hot cores bright.
 */
class DarkInkRenderer(private val delegate: Renderer) : Renderer {

    override val darkInk: Boolean get() = true

    override fun raw(): Renderer = delegate.raw()

    override val writesText: Boolean get() = delegate.writesText

    private fun ink(c: Rgba): Rgba = AdaptiveColor.invertLightness(c)

    private fun ink(pen: Pen): Pen = pen.copy(color = AdaptiveColor.invertLightness(pen.color))

    // --- transform / clip stack ---
    override fun save() = delegate.save()
    override fun restore() = delegate.restore()
    override fun rotate(degrees: Double) = delegate.rotate(degrees)
    override fun saveLayerAlpha(bounds: Rect, alpha: Double) = delegate.saveLayerAlpha(bounds, alpha)
    override fun saveLayerBlended(bounds: Rect, alpha: Double, blend: BlendMode) =
        delegate.saveLayerBlended(bounds, alpha, AdaptiveColor.invertBlend(blend))

    override fun translate(dx: Double, dy: Double) = delegate.translate(dx, dy)
    override fun scale(sx: Double, sy: Double) = delegate.scale(sx, sy)
    override fun clipRect(rect: Rect) = delegate.clipRect(rect)
    override fun clipPolygon(points: List<Pt>) = delegate.clipPolygon(points)
    override fun clear() = delegate.clear()

    // --- fills ---
    override fun fillBackground(rect: Rect, color: Rgba) = delegate.fillBackground(rect, color)
    override fun fillRect(rect: Rect, color: Rgba) = delegate.fillRect(rect, ink(color))
    override fun fillPolygon(points: List<Pt>, color: Rgba, rule: FillRule) =
        delegate.fillPolygon(points, ink(color), rule)

    override fun fillCircle(center: Pt, radius: Double, color: Rgba) =
        delegate.fillCircle(center, radius, ink(color))

    override fun fillEllipse(center: Pt, rx: Double, ry: Double, color: Rgba) =
        delegate.fillEllipse(center, rx, ry, ink(color))

    override fun fillPolygonGlow(pts: FloatArray, color: Rgba, rule: FillRule, blurRadius: Double, inner: Boolean) =
        delegate.fillPolygonGlow(pts, ink(color), rule, blurRadius, inner)

    override fun fillCircleGlow(center: Pt, radius: Double, color: Rgba, blurRadius: Double, inner: Boolean) =
        delegate.fillCircleGlow(center, radius, ink(color), blurRadius, inner)

    override fun fillDiskRibbon(centers: FloatArray, radii: FloatArray, color: Rgba) =
        delegate.fillDiskRibbon(centers, radii, ink(color))

    override fun fillDiskRibbon(centers: FloatArray, radii: FloatArray, from: Int, count: Int, color: Rgba) =
        delegate.fillDiskRibbon(centers, radii, from, count, ink(color))

    // --- outlines ---
    override fun strokeRect(rect: Rect, pen: Pen) = delegate.strokeRect(rect, ink(pen))
    override fun strokePolyline(points: List<Pt>, pen: Pen) = delegate.strokePolyline(points, ink(pen))
    override fun strokePolyline(pts: FloatArray, pen: Pen) = delegate.strokePolyline(pts, ink(pen))
    override fun strokePolyline(pts: FloatArray, from: Int, count: Int, pen: Pen) =
        delegate.strokePolyline(pts, from, count, ink(pen))

    override fun strokePolygon(points: List<Pt>, pen: Pen) = delegate.strokePolygon(points, ink(pen))
    override fun strokeEllipse(center: Pt, rx: Double, ry: Double, pen: Pen) =
        delegate.strokeEllipse(center, rx, ry, ink(pen))

    // --- paths ---
    override fun fillPath(contours: List<VectorContour>, color: Rgba, rule: FillRule) =
        delegate.fillPath(contours, ink(color), rule)

    override fun strokePath(contours: List<VectorContour>, pen: Pen) =
        delegate.strokePath(contours, ink(pen))

    // --- raster + text ---
    override fun drawRaster(raster: RasterSurface, dest: Rect, src: Rect?) =
        delegate.drawRaster(raster, dest, src)

    override fun drawRasterBlended(raster: RasterSurface, dest: Rect, alpha: Double, blend: BlendMode, src: Rect?) =
        delegate.drawRasterBlended(raster, dest, alpha, AdaptiveColor.invertBlend(blend), src)

    override fun drawImage(image: ImageData, dest: Rect, orientation: Int, angle: Double, flip: Flip, part: Rect?) =
        delegate.drawImage(image, dest, orientation, angle, flip, part)

    override fun drawText(text: String, rect: Rect, font: FontSpec, color: Rgba, flags: TextFlags) =
        delegate.drawText(text, rect, font, ink(color), flags)

    override fun drawTextTurned(text: String, rect: Rect, font: FontSpec, color: Rgba, flags: TextFlags, angle: Double) =
        delegate.drawTextTurned(text, rect, font, ink(color), flags, angle)

    override fun drawTextRun(text: String, x: Double, baseline: Double, font: FontSpec, color: Rgba) =
        delegate.drawTextRun(text, x, baseline, font, ink(color))

    override fun linkArea(index: Int, rect: Rect, uri: String) = delegate.linkArea(index, rect, uri)
    override fun beginMark(mark: Mark) = delegate.beginMark(mark)
    override fun endMark() = delegate.endMark()

    override fun drawBullet(center: Pt, radius: Double, baseline: Double, font: FontSpec, color: Rgba) =
        delegate.drawBullet(center, radius, baseline, font, ink(color))

    override fun drawCheckbox(box: Rect, stroke: Double, checked: Boolean, baseline: Double, font: FontSpec, color: Rgba) =
        delegate.drawCheckbox(box, stroke, checked, baseline, font, ink(color))

    override fun drawMath(
        latex: String,
        x: Double,
        baseline: Double,
        sizePt: Double,
        color: Rgba,
        display: Boolean,
    ): Boolean = delegate.drawMath(latex, x, baseline, sizePt, ink(color), display)

    override fun drawMathPending(latex: String, sizePt: Double, display: Boolean, box: Rect, color: Rgba) =
        delegate.drawMathPending(latex, sizePt, display, box, ink(color))
}
