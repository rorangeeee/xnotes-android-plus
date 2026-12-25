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
import com.xnotes.core.tools.InkPalette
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
    fun midRangeChromaticColorsStayUnchanged() {
        val accentLight = Rgba(0x8E, 0x7A, 0xFF, 255) // #8E7AFF
        val accentDark = Rgba(0x40, 0x00, 0x9E, 255) // #40009E
        val lightPurple = Rgba(179, 133, 224, 200) // #B385E0

        for (c in listOf(accentLight, accentDark, lightPurple)) {
            assertFalse(AdaptiveColor.shouldAdapt(c))
            assertEquals(c, AdaptiveColor.invertLightness(c))
        }

        // In InkPalette.light, only the 3 near-grayscale swatches adapt (#1A1726, #6E6E78, #ECECEC).
        val adapted = InkPalette.light.filter { AdaptiveColor.shouldAdapt(it) }
        assertEquals(
            listOf(Rgba(0x1A, 0x17, 0x26), Rgba(0x6E, 0x6E, 0x78), Rgba(0xEC, 0xEC, 0xEC)),
            adapted,
        )
        for (c in InkPalette.light) {
            if (!AdaptiveColor.shouldAdapt(c)) {
                assertEquals(c, AdaptiveColor.invertLightness(c))
            }
        }
    }

    @Test
    fun nearGrayscaleAndExtremeLightnessInvertPreservingHueAndSat() {
        assertEquals(Rgba(255, 255, 255, 255), AdaptiveColor.invertLightness(Rgba(0, 0, 0, 255)))
        assertEquals(Rgba(0, 0, 0, 128), AdaptiveColor.invertLightness(Rgba(255, 255, 255, 128)))
        assertEquals(Rgba(205, 205, 205, 255), AdaptiveColor.invertLightness(Rgba(50, 50, 50, 255)))

        // Extreme near-black chromatic blue (#0A1642, L ≈ 14.9%) inverts cleanly.
        val midnight = Rgba(0x0A, 0x16, 0x42, 200)
        assertTrue(AdaptiveColor.shouldAdapt(midnight))
        val midnightInverted = AdaptiveColor.invertLightness(midnight)
        assertEquals(Rgba(189, 201, 245, 200), midnightInverted)
        val m1 = rgbToHsl(midnight)
        val m2 = rgbToHsl(midnightInverted)
        assertEquals(m1[0], m2[0], 0.5)
        assertEquals(m1[1], m2[1], 0.01)
        assertEquals(1.0 - m1[2], m2[2], 0.01)

        // Extreme near-white chromatic sky (#D6F0FF, L ≈ 92.0%) inverts cleanly.
        val iceSky = Rgba(0xD6, 0xF0, 0xFF, 255)
        assertTrue(AdaptiveColor.shouldAdapt(iceSky))
        val iceInverted = AdaptiveColor.invertLightness(iceSky)
        assertEquals(Rgba(0, 26, 41, 255), iceInverted)
        assertEquals(ColorMath.rgbToHsv(iceSky)[0], ColorMath.rgbToHsv(iceInverted)[0], 1.0)

        // Pure hues at L = 50% stay identical.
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
                    val adapts = AdaptiveColor.shouldAdapt(c)
                    val once = AdaptiveColor.invertLightness(c)
                    val twice = AdaptiveColor.invertLightness(once)
                    assertEquals(c, twice)
                    assertEquals(adapts, AdaptiveColor.shouldAdapt(once))
                    if (adapts) {
                        val hsl1 = rgbToHsl(c)
                        val hsl2 = rgbToHsl(once)
                        assertTrue(abs(hsl2[2] - (1.0 - hsl1[2])) <= 0.01)
                    } else {
                        assertEquals(c, once)
                    }
                }
            }
        }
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
    fun darkInkRendererAdaptsNeutralsExtremesAndBlendWhileKeepingChromaticColorsAndImages() {
        val rec = RecordingRenderer()
        val dark = DarkInkRenderer(rec)
        val midPurple = Rgba(0x8E, 0x7A, 0xFF, 255)
        val deepPurple = Rgba(0x40, 0x00, 0x9E, 255)
        val midnight = Rgba(0x0A, 0x16, 0x42, 255)

        dark.fillRect(Rect(0.0, 0.0, 10.0, 10.0), midPurple)
        dark.fillRect(Rect(0.0, 0.0, 10.0, 10.0), midnight)
        dark.fillBackground(Rect(0.0, 0.0, 10.0, 10.0), Rgba(20, 20, 20, 255))
        dark.strokeRect(Rect(0.0, 0.0, 10.0, 10.0), Pen(deepPurple, width = 2.0))
        dark.drawTextRun("hi", 0.0, 10.0, FontSpec(12.0), Rgba(28, 28, 28, 255))
        dark.saveLayerBlended(Rect(0.0, 0.0, 10.0, 10.0), 0.5, BlendMode.MULTIPLY)
        dark.drawImage(ImageData(File("photo.png"), 10, 10), Rect(0.0, 0.0, 10.0, 10.0))

        assertEquals(listOf(midPurple, AdaptiveColor.invertLightness(midnight)), rec.fills)
        assertEquals(Rgba(20, 20, 20, 255), rec.backgrounds.single())
        assertEquals(deepPurple, rec.strokes.single())
        assertEquals(AdaptiveColor.invertLightness(Rgba(28, 28, 28, 255)), rec.texts.single())
        assertEquals(BlendMode.SCREEN, rec.blends.single())
        assertEquals(1, rec.images)
        assertTrue(dark.darkInk)
        assertTrue(dark.raw() === rec)

        // Neon stroke keeps its white-hot core white even under DarkInkRenderer.
        val neonRec = RecordingRenderer()
        val neonStroke = Stroke(
            tool = Tool.PEN,
            config = ToolConfig(baseWidth = 4.0, rgba = midPurple, neon = true, neonStrength = 0.5),
            samples = listOf(Sample(0.0, 0.0, 1.0), Sample(10.0, 0.0, 1.0), Sample(20.0, 0.0, 1.0)),
        )
        neonStroke.paint(DarkInkRenderer(neonRec))
        assertTrue(neonRec.ribbons.contains(Rgba(255, 255, 255, 255)))
    }

    @Test
    fun itemMesherAdaptsSelectivelySwapsHighlighterPassAndKeepsNeonCoreAndAudio() {
        val midPurple = Rgba(0x8E, 0x7A, 0xFF, 255)
        val midnight = Rgba(0x0A, 0x16, 0x42, 255)
        val expectedMidnightDark = AdaptiveColor.invertLightness(midnight)

        val chromaticPen = Stroke(
            tool = Tool.PEN,
            config = ToolConfig(baseWidth = 3.0, rgba = midPurple),
            samples = listOf(Sample(0.0, 0.0, 1.0), Sample(20.0, 10.0, 1.0), Sample(40.0, 0.0, 1.0)),
        )
        assertEquals(midPurple, ItemMesher.mesh(chromaticPen, darkInk = true)!!.parts.single().color)

        val extremePen = Stroke(
            tool = Tool.PEN,
            config = ToolConfig(baseWidth = 3.0, rgba = midnight),
            samples = listOf(Sample(0.0, 0.0, 1.0), Sample(20.0, 10.0, 1.0), Sample(40.0, 0.0, 1.0)),
        )
        val penDark = ItemMesher.mesh(extremePen, darkInk = true)
        assertNotNull(penDark)
        assertEquals(expectedMidnightDark, penDark!!.parts.single().color)

        val hl = Stroke(
            tool = Tool.HIGHLIGHTER,
            config = ToolConfig(baseWidth = 10.0, rgba = Rgba(255, 240, 120, 255), highlighterInverse = false),
            samples = listOf(Sample(0.0, 0.0, 1.0), Sample(30.0, 0.0, 1.0), Sample(60.0, 0.0, 1.0)),
        )
        assertEquals(InkPass.MULTIPLY, ItemMesher.passFor(hl, darkInk = false))
        assertEquals(InkPass.SCREEN, ItemMesher.passFor(hl, darkInk = true))

        val neon = Stroke(
            tool = Tool.PEN,
            config = ToolConfig(baseWidth = 4.0, rgba = midPurple, neon = true),
            samples = listOf(Sample(0.0, 0.0, 1.0), Sample(20.0, 0.0, 1.0), Sample(40.0, 0.0, 1.0)),
        )
        val neonDark = ItemMesher.mesh(neon, darkInk = true)!!
        val glow = neonDark.parts.single().glow!!
        assertEquals(midPurple, neonDark.parts.single().color)
        assertEquals(Rgba(255, 255, 255, 255), glow.coreColor)

        val shape = ShapeItem(ShapeKind.ROUNDED_RECT, Pt(0.0, 0.0), Pt(40.0, 40.0), strokeRgba = midnight, strokeWidth = 2.0)
        val shapeDark = ItemMesher.mesh(shape, darkInk = true)!!
        assertTrue(shapeDark.parts.any { it.color == expectedMidnightDark })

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
