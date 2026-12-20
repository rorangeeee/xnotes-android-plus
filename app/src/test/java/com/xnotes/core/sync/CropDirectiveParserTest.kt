package com.xnotes.core.sync

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class CropDirectiveParserTest {

    @Test fun parsesMarkdownAndHtmlCropSyntaxes() {
        val md = """
            Intro text
            ![Free body diagram](xnotes-crop:100,200,500,600)
            Middle
            <!-- xnotes:crop bbox=[50, 700, 900, 950] caption="Force graph" -->
            <!-- xnotes:crop caption='Circuit' bbox=[0.1,0.2,0.5,0.4] -->
            ![Legacy](crop:[10, 20, 300, 400])
        """.trimIndent()
        val list = CropDirectiveParser.findDirectives(md)
        assertEquals(4, list.size)
        assertEquals("Free body diagram", list[0].caption)
        assertEquals(100.0, list[0].x1, 1e-6)
        assertEquals("Force graph", list[1].caption)
        assertEquals(950.0, list[1].y2, 1e-6)
        assertEquals("Circuit", list[2].caption)
        assertEquals(0.1, list[2].x1, 1e-6)
        assertEquals("Legacy", list[3].caption)
    }

    @Test fun mapsNormalizedAndPixelCoordinatesAndClamps() {
        val norm1000 = CropDirectiveParser.CropDirective("", 0..0, "A", 100.0, 200.0, 500.0, 600.0)
        val r1 = CropDirectiveParser.toPixelRect(norm1000, imageWidth = 1000, imageHeight = 2000, padPx = 0)
        assertNotNull(r1)
        assertEquals(CropDirectiveParser.CropRect(100, 400, 500, 1200), r1)

        val norm1 = CropDirectiveParser.CropDirective("", 0..0, "B", 0.2, 0.25, 0.8, 0.75)
        val r2 = CropDirectiveParser.toPixelRect(norm1, imageWidth = 1000, imageHeight = 800, padPx = 0)
        assertEquals(CropDirectiveParser.CropRect(200, 200, 800, 600), r2)

        val rawPx = CropDirectiveParser.CropDirective("", 0..0, "C", 1500.0, 100.0, 1200.0, 500.0)
        val r3 = CropDirectiveParser.toPixelRect(rawPx, imageWidth = 1400, imageHeight = 1000, padPx = 10)
        assertEquals(CropDirectiveParser.CropRect(1190, 90, 1400, 510), r3)

        val tiny = CropDirectiveParser.CropDirective("", 0..0, "Tiny", 100.0, 100.0, 101.0, 101.0)
        assertNull(CropDirectiveParser.toPixelRect(tiny, imageWidth = 1000, imageHeight = 1000, padPx = 0))
    }

    @Test fun replacesDirectivesAndExtractsAssetRefs() {
        val md = "A ![fig](xnotes-crop:10,20,300,400) B"
        val out = CropDirectiveParser.replaceAll(md) { idx, d -> "![${d.caption}](assets/slug/p001_fig_$idx.png)" }
        assertEquals("A ![fig](assets/slug/p001_fig_0.png) B", out)
        assertEquals(setOf("p001_fig_0.png"), CropDirectiveParser.extractAssetRefs(out, "slug"))
    }
}
