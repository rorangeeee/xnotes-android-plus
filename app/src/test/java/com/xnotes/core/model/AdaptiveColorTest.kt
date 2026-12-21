package com.xnotes.core.model

import com.xnotes.core.FakeTextMeasurer
import com.xnotes.core.geometry.Pt
import com.xnotes.core.geometry.Rect
import com.xnotes.core.infinite.InkPass
import com.xnotes.core.infinite.ItemMesher
import com.xnotes.core.pal.BlendMode
import com.xnotes.core.pal.DarkInkRenderer
import com.xnotes.core.pal.FillRule
import com.xnotes.core.pal.FontSpec
import com.xnotes.core.pal.Pen
import com.xnotes.core.pal.RasterSurface
import com.xnotes.core.pal.Renderer
import com.xnotes.core.pal.TextFlags
import com.xnotes.core.shapes.ShapeKind
import com.xnotes.core.stroke.Sample
import com.xnotes.core.tools.Tool
import com.xnotes.core.tools.ToolConfig
import com.xnotes.core.vector.VectorContour
import com.xnotes.ui.theme.ColorMath
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.math.abs

class AdaptiveColorTest {

    private fun rgbToHsl(c: Rgba): DoubleArray {
        val r = c.r / 255.0
        val g = c.g / 255.0
        val b = c.b / 255.0
        val max = maxOf(r, g, b)
        val min = minOf(r, g, b)
        val l = (max + min) / 2.0
        val d = max - min
        if (d < 1e-9) return doubleArrayOf(0.0, 0.0, l)
        val s = if (l > 0.5) d / (2.0 - max - min) else d / (max + min)
        var h = when (max) {
            r -> ((g - b) / d + if (g < b) 6.0 else 0.0) * 60.0
            g -> ((b - r) / d + 2.0) * 60.0
            else -> ((r - g) / d + 4.0) * 60.0
        }
        if (h < 0.0) h += 360.0
        return doubleArrayOf(h, s, l)
    }

    @Test
    fun lightPurple70PercentInvertsToDarkPurple30PercentPreservingHueAndSat() {
        // Light purple: H ≈ 270°, S ≈ 60%, L = 70%
        val lightPurple = Rgba(179, 133, 224, 200)
        val darkPurple = AdaptiveColor.invertLightness(lightPurple)

        assertEquals(Rgba(77, 31, 122, 200), darkPurple)

        val h1 = rgbToHsl(lightPurple)
        val h2 = rgbToHsl(darkPurple)
        assertEquals(h1[0], h2[0], 0.5)
        assertEquals(h1[1], h2[1], 0.01)
        assertEquals(1.0 - h1[2], h2[2], 0.01)
    }

    @Test
    fun endpointsGraysAndPureSaturatedHuesBehaveAsExpected() {
        assertEquals(Rgba(255, 255, 255, 255), AdaptiveColor.invertLightness(Rgba(0, 0, 0, 255)))
        assertEquals(Rgba(0, 0, 0, 128), AdaptiveColor.invertLightness(Rgba(255, 255, 255, 128)))
        assertEquals(Rgba(205, 205, 205, 255), AdaptiveColor.invertLightness(Rgba(50, 50, 50, 255)))
        // Pure hues at L = 50% remain identical.
        assertEquals(Rgba(255, 0, 0, 255), AdaptiveColor.invertLightness(Rgba(255, 0, 0, 255)))
        assertEquals(Rgba(255, 255, 0, 255), AdaptiveColor.invertLightness(Rgba(255, 255, 0, 255)))
        assertEquals(Rgba(0, 0, 255, 255), AdaptiveColor.invertLightness(Rgba(0, 0, 255, 255)))
    }

    @Test
    fun invertLightnessIsBitExactInvolutionAcrossGrid() {
        val steps = listOf(0, 1, 17, 50, 85, 127, 128, 170, 200, 240, 254, 255)
        for (r in steps) {
            for (g in steps) {
                for (b in steps) {
                    val c = Rgba(r, g, b, 213)
                    val once = AdaptiveColor.invertLightness(c)
                    val twice = AdaptiveColor.invertLightness(once)
                    assertEquals(c, twice)
                    val hsl1 = rgbToHsl(c)
                    val hsl2 = rgbToHsl(once)
                    assertTrue(abs(hsl2[2] - (1.0 - hsl1[2])) <= 0.01)
                }
            }
        }
        // Sanity check helper compatibility with HSV hue on saturated colors.
        val sample = Rgba(214, 51, 108, 255)
        val hsv1 = ColorMath.rgbToHsv(sample)
        val hsv2 = ColorMath.rgbToHsv(AdaptiveColor.invertLightness(sample))
        assertEquals(hsv1[0], hsv2[0], 1.0)
    }

    @Test
    fun darkPageDetectionHandlesPaperAndPdfInvert() {
        val white = Rgba(255, 255, 255, 255)
        val cream = Rgba(248, 241, 225, 255)
        val oled = Rgba(0, 0, 0, 255)
        val dark = Rgba(22, 22, 26, 255)

        assertFalse(AdaptiveColor.isDarkPaper(white))
        assertFalse(AdaptiveColor.isDarkPaper(cream))
        assertTrue(AdaptiveColor.isDarkPaper(oled))
        assertTrue(AdaptiveColor.isDarkPaper(dark))

        assertFalse(AdaptiveColor.isDarkPage(isPdfPage = false, paper = cream, pdfInvert = 95))
        assertTrue(AdaptiveColor.isDarkPage(isPdfPage = false, paper = dark, pdfInvert = 0))
        assertFalse(AdaptiveColor.isDarkPage(isPdfPage = true, paper = dark, pdfInvert = 0))
        assertTrue(AdaptiveColor.isDarkPage(isPdfPage = true, paper = white, pdfInvert = 95))
    }

    @Test
    fun darkInkRendererInvertsInkSwapsBlendAndPreservesRawAndImages() {
        val rec = RecordingRenderer()
        val dark = DarkInkRenderer(rec)
        val lightPurple = Rgba(179, 133, 224, 255)
        val expectedDarkPurple = AdaptiveColor.invertLightness(lightPurple)

        dark.fillRect(Rect(0.0, 0.0, 10.0, 10.0), lightPurple)
        dark.fillBackground(Rect(0.0, 0.0, 10.0, 10.0), Rgba(20, 20, 20, 255))
        dark.strokeRect(Rect(0.0, 0.0, 10.0, 10.0), Pen(lightPurple, width = 2.0))
        dark.drawTextRun("hi", 0.0, 10.0, FontSpec(12.0), Rgba(28, 28, 28, 255))
        dark.saveLayerBlended(Rect(0.0, 0.0, 10.0, 10.0), 0.5, BlendMode.MULTIPLY)
        dark.drawImage(ImageData(File("photo.png"), 10, 10), Rect(0.0, 0.0, 10.0, 10.0))

        assertEquals(expectedDarkPurple, rec.fills.single())
        assertEquals(Rgba(20, 20, 20, 255), rec.backgrounds.single())
        assertEquals(expectedDarkPurple, rec.strokes.single())
        assertEquals(AdaptiveColor.invertLightness(Rgba(28, 28, 28, 255)), rec.texts.single())
        assertEquals(BlendMode.SCREEN, rec.blends.single())
        assertEquals(1, rec.images)
        assertTrue(dark.darkInk)
        assertTrue(dark.raw() === rec)

        // Neon stroke keeps its white-hot core white even under DarkInkRenderer.
        val neonRec = RecordingRenderer()
        val neonStroke = Stroke(
            tool = Tool.PEN,
            config = ToolConfig(baseWidth = 4.0, rgba = lightPurple, neon = true, neonStrength = 0.5),
            samples = listOf(Sample(0.0, 0.0, 1.0), Sample(10.0, 0.0, 1.0), Sample(20.0, 0.0, 1.0)),
        )
        neonStroke.paint(DarkInkRenderer(neonRec))
        assertTrue(neonRec.ribbons.contains(Rgba(255, 255, 255, 255)))
    }

    @Test
    fun itemMesherInvertsColorsSwapsHighlighterPassAndKeepsNeonCoreAndAudio() {
        val lightPurple = Rgba(179, 133, 224, 255)
        val expectedDarkPurple = AdaptiveColor.invertLightness(lightPurple)

        val pen = Stroke(
            tool = Tool.PEN,
            config = ToolConfig(baseWidth = 3.0, rgba = lightPurple),
            samples = listOf(Sample(0.0, 0.0, 1.0), Sample(20.0, 10.0, 1.0), Sample(40.0, 0.0, 1.0)),
        )
        val penDark = ItemMesher.mesh(pen, darkInk = true)
        assertNotNull(penDark)
        assertEquals(expectedDarkPurple, penDark!!.parts.single().color)

        val hl = Stroke(
            tool = Tool.HIGHLIGHTER,
            config = ToolConfig(baseWidth = 10.0, rgba = Rgba(255, 240, 120, 255), highlighterInverse = false),
            samples = listOf(Sample(0.0, 0.0, 1.0), Sample(30.0, 0.0, 1.0), Sample(60.0, 0.0, 1.0)),
        )
        assertEquals(InkPass.MULTIPLY, ItemMesher.passFor(hl, darkInk = false))
        assertEquals(InkPass.SCREEN, ItemMesher.passFor(hl, darkInk = true))

        val neon = Stroke(
            tool = Tool.PEN,
            config = ToolConfig(baseWidth = 4.0, rgba = lightPurple, neon = true),
            samples = listOf(Sample(0.0, 0.0, 1.0), Sample(20.0, 0.0, 1.0), Sample(40.0, 0.0, 1.0)),
        )
        val neonDark = ItemMesher.mesh(neon, darkInk = true)!!
        val glow = neonDark.parts.single().glow!!
        assertEquals(expectedDarkPurple, neonDark.parts.single().color)
        assertEquals(Rgba(255, 255, 255, 255), glow.coreColor)

        val shape = ShapeItem(ShapeKind.ROUNDED_RECT, Pt(0.0, 0.0), Pt(40.0, 40.0), strokeRgba = lightPurple, strokeWidth = 2.0)
        val shapeDark = ItemMesher.mesh(shape, darkInk = true)!!
        assertTrue(shapeDark.parts.any { it.color == expectedDarkPurple })

        val audioLook = AudioLook.of(
            primary = Rgba(10, 100, 200, 255),
            onPrimary = Rgba(255, 255, 255, 255),
            primaryContainer = Rgba(220, 230, 250, 255),
            onPrimaryContainer = Rgba(15, 25, 45, 255),
            paper = Rgba(20, 20, 24, 255),
        )
        AudioLook.current = audioLook
        val audio = AudioItem(AudioData(File("a.m4a"), "m4a", 1000, ByteArray(0)), Rect(0.0, 0.0, 120.0, 32.0), "clip", 1, FakeTextMeasurer())
        val audioLight = ItemMesher.mesh(audio, darkInk = false)!!
        val audioDark = ItemMesher.mesh(audio, darkInk = true)!!
        assertEquals(audioLight.parts.map { it.color }, audioDark.parts.map { it.color })
    }

    private class RecordingRenderer : Renderer {
        val fills = ArrayList<Rgba>()
        val backgrounds = ArrayList<Rgba>()
        val strokes = ArrayList<Rgba>()
        val texts = ArrayList<Rgba>()
        val ribbons = ArrayList<Rgba>()
        val blends = ArrayList<BlendMode>()
        var images = 0

        override fun save() {}
        override fun restore() {}
        override fun saveLayerAlpha(bounds: Rect, alpha: Double) {}
        override fun saveLayerBlended(bounds: Rect, alpha: Double, blend: BlendMode) { blends += blend }
        override fun translate(dx: Double, dy: Double) {}
        override fun scale(sx: Double, sy: Double) {}
        override fun clipRect(rect: Rect) {}
        override fun clear() {}
        override fun fillBackground(rect: Rect, color: Rgba) { backgrounds += color }
        override fun fillRect(rect: Rect, color: Rgba) { fills += color }
        override fun fillPolygon(points: List<Pt>, color: Rgba, rule: FillRule) { fills += color }
        override fun fillCircle(center: Pt, radius: Double, color: Rgba) { fills += color }
        override fun fillEllipse(center: Pt, rx: Double, ry: Double, color: Rgba) { fills += color }
        override fun fillDiskRibbon(centers: FloatArray, radii: FloatArray, from: Int, count: Int, color: Rgba) { ribbons += color }
        override fun strokeRect(rect: Rect, pen: Pen) { strokes += pen.color }
        override fun strokePolyline(points: List<Pt>, pen: Pen) { strokes += pen.color }
        override fun strokePolygon(points: List<Pt>, pen: Pen) { strokes += pen.color }
        override fun strokeEllipse(center: Pt, rx: Double, ry: Double, pen: Pen) { strokes += pen.color }
        override fun fillPath(contours: List<VectorContour>, color: Rgba, rule: FillRule) { fills += color }
        override fun strokePath(contours: List<VectorContour>, pen: Pen) { strokes += pen.color }
        override fun drawRaster(raster: RasterSurface, dest: Rect, src: Rect?) {}
        override fun drawImage(image: ImageData, dest: Rect, orientation: Int, angle: Double, flip: com.xnotes.core.geometry.Flip, part: Rect?) { images++ }
        override fun drawText(text: String, rect: Rect, font: FontSpec, color: Rgba, flags: TextFlags) { texts += color }
        override fun drawTextRun(text: String, x: Double, baseline: Double, font: FontSpec, color: Rgba) { texts += color }
    }
}
