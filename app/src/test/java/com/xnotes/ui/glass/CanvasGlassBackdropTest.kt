package com.xnotes.ui.glass

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CanvasGlassBackdropTest {

    @Test fun nonPositiveSizesReturnZero() {
        assertEquals(0 to 0, glassBackdropSize(0, 1000))
        assertEquals(0 to 0, glassBackdropSize(1000, 0))
        assertEquals(0 to 0, glassBackdropSize(-10, 500))
    }

    @Test fun tinySizesClampToAtLeastOne() {
        assertEquals(1 to 1, glassBackdropSize(1, 1))
        assertEquals(1 to 2, glassBackdropSize(3, 5))
    }

    @Test fun standardTabletDownscalesByQuarter() {
        assertEquals(640 to 400, glassBackdropSize(2560, 1600))
        assertEquals(300 to 450, glassBackdropSize(1200, 1800))
    }

    @Test fun large4kViewportCapsLongestEdgeAt720PreservingAspect() {
        val (w, h) = glassBackdropSize(3840, 2160)
        assertEquals(720, w)
        assertEquals(405, h)
        assertTrue(maxOf(w, h) <= 720)
    }
}
