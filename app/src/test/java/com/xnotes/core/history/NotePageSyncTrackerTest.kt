package com.xnotes.core.history

import com.xnotes.core.FakeTextMeasurer
import com.xnotes.core.geometry.Pt
import com.xnotes.core.geometry.Rect
import com.xnotes.core.model.ConnectorEnd
import com.xnotes.core.model.ConnectorItem
import com.xnotes.core.model.Document
import com.xnotes.core.model.ImageData
import com.xnotes.core.model.ImageItem
import com.xnotes.core.model.Page
import com.xnotes.core.model.Rgba
import com.xnotes.core.model.Routing
import com.xnotes.core.model.ShapeItem
import com.xnotes.core.model.ShapeLabel
import com.xnotes.core.model.Stroke
import com.xnotes.core.model.TapeItem
import com.xnotes.core.model.TapeMode
import com.xnotes.core.model.TapePattern
import com.xnotes.core.model.TapeShape
import com.xnotes.core.model.TextItem
import com.xnotes.core.model.TextStyle
import com.xnotes.core.pal.FontFace
import com.xnotes.core.shapes.ShapeKind
import com.xnotes.core.stroke.Sample
import com.xnotes.core.text.FlowLayout
import com.xnotes.core.text.PageBox
import com.xnotes.core.text.Paragraph
import com.xnotes.core.text.Run
import com.xnotes.core.tools.Tool
import com.xnotes.core.tools.ToolConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class NotePageSyncTrackerTest {

    private val measurer = FakeTextMeasurer()

    private fun makeStroke(
        x0: Double,
        y0: Double,
        x1: Double,
        y1: Double,
        rgba: Rgba = Rgba(168, 147, 255, 255),
        tool: Tool = Tool.PEN,
        baseWidth: Double = 3.0,
    ): Stroke = Stroke(
        tool = tool,
        config = ToolConfig(baseWidth = baseWidth, rgba = rgba),
        samples = listOf(
            Sample(x0, y0, 0.8),
            Sample((x0 + x1) / 2.0, (y0 + y1) / 2.0, 0.9),
            Sample(x1, y1, 0.7),
        ),
    )

    private fun makeShape(
        x0: Double,
        y0: Double,
        x1: Double,
        y1: Double,
        rgba: Rgba = Rgba(168, 147, 255, 255),
    ): ShapeItem = ShapeItem(
        shape = ShapeKind.ROUNDED_RECT,
        start = Pt(x0, y0),
        end = Pt(x1, y1),
        strokeRgba = rgba,
        strokeWidth = 6.0,
    )

    private fun makeConnector(
        x0: Double,
        y0: Double,
        x1: Double,
        y1: Double,
        rgba: Rgba = Rgba(168, 147, 255, 255),
    ): ConnectorItem = ConnectorItem(
        routing = Routing.ROUNDED,
        start = ConnectorEnd(Pt(x0, y0)),
        end = ConnectorEnd(Pt(x1, y1)),
        strokeRgba = rgba,
        strokeWidth = 6.0,
    )

    private fun makeTape(
        x0: Double,
        y0: Double,
        x1: Double,
        y1: Double,
        rgba: Rgba = Rgba(168, 147, 255, 255),
        peeled: Boolean = false,
    ): TapeItem = TapeItem(
        shape = TapeShape(TapeMode.STRAIGHT, listOf(Pt(x0, y0), Pt(x1, y1)), 36.0),
        rgba = rgba,
        pattern = TapePattern.STRIPES,
    ).also { it.peeled = peeled }

    @Test
    fun exitingWithoutChangesReturnsNull() {
        val p0 = Page(1240.0, 1754.0).also { it.items.add(makeStroke(10.0, 10.0, 80.0, 40.0)) }
        val p1 = Page(1240.0, 1754.0).also { it.items.add(makeShape(100.0, 100.0, 260.0, 220.0)) }
        val doc = Document(pages = mutableListOf(p0, p1))

        val tracker = NotePageSyncTracker()
        tracker.ensureBaseline(doc)

        assertNull(tracker.collectAndAdvance(doc, measurer))
    }

    @Test
    fun deletingStrokeMarksOnlyThatPageModifiedWithRemainingItems() {
        val s1 = makeStroke(10.0, 10.0, 80.0, 40.0)
        val s2 = makeStroke(100.0, 10.0, 180.0, 40.0)
        val p0 = Page(1240.0, 1754.0).also { it.items.add(makeStroke(10.0, 10.0, 50.0, 50.0)) }
        val p1 = Page(1240.0, 1754.0).also {
            it.items.add(s1)
            it.items.add(s2)
        }
        val doc = Document(pages = mutableListOf(p0, p1))

        val tracker = NotePageSyncTracker()
        tracker.ensureBaseline(doc)

        // Delete one stroke from page 2 only.
        p1.items.remove(s2)

        val delta = tracker.collectAndAdvance(doc, measurer)
        assertNotNull(delta)
        assertEquals(1, delta!!.changedPages.size)
        assertTrue(delta.removedPageNumbers.isEmpty())
        val changed = delta.changedPages[0]
        assertEquals(1, changed.pageIndex)
        assertEquals(2, changed.pageNumber)
        assertEquals(PageChangeKind.MODIFIED, changed.changeKind)
        assertFalse(changed.isEmpty)
        assertEquals(1, changed.items.size)
        assertEquals(10.0, (changed.items[0] as Stroke).xAt(0), 1e-3)

        // Subsequent exit with no further edits returns null.
        assertNull(tracker.collectAndAdvance(doc, measurer))
    }

    @Test
    fun deletingAllItemsOnPageMarksPageCleared() {
        val p0 = Page(1240.0, 1754.0).also { it.items.add(makeStroke(10.0, 10.0, 50.0, 50.0)) }
        val p1 = Page(1240.0, 1754.0).also { it.items.add(makeStroke(20.0, 20.0, 60.0, 60.0)) }
        val doc = Document(pages = mutableListOf(p0, p1))

        val tracker = NotePageSyncTracker()
        tracker.ensureBaseline(doc)

        p1.items.clear()

        val delta = tracker.collectAndAdvance(doc, measurer)
        assertNotNull(delta)
        assertEquals(1, delta!!.changedPages.size)
        val changed = delta.changedPages[0]
        assertEquals(2, changed.pageNumber)
        assertEquals(PageChangeKind.CLEARED, changed.changeKind)
        assertTrue(changed.isEmpty)
        assertTrue(changed.items.isEmpty())
    }

    @Test
    fun addThenUndoBeforeExitRestoresHashAndReturnsNull() {
        val p0 = Page(1240.0, 1754.0).also { it.items.add(makeStroke(10.0, 10.0, 50.0, 50.0)) }
        val doc = Document(pages = mutableListOf(p0))

        val tracker = NotePageSyncTracker()
        tracker.ensureBaseline(doc)

        val temp = makeStroke(100.0, 100.0, 200.0, 150.0)
        p0.items.add(temp)
        p0.items.remove(temp)

        assertNull(tracker.collectAndAdvance(doc, measurer))
    }

    @Test
    fun inPlaceMoveLabelAndTextEditsTriggerOnlyAffectedPage() {
        val stroke = makeStroke(10.0, 10.0, 80.0, 40.0)
        val shape = makeShape(100.0, 100.0, 280.0, 220.0)
        val connector = makeConnector(280.0, 160.0, 400.0, 220.0)
        val textBox = TextItem(Pt(100.0, 300.0), text = "v1", measurer = measurer)

        val p0 = Page(1240.0, 1754.0).also { it.items.add(stroke) }
        val p1 = Page(1240.0, 1754.0).also { it.items.addAll(listOf(shape, connector, textBox)) }
        val p2 = Page(1240.0, 1754.0).also { it.items.add(makeStroke(50.0, 50.0, 90.0, 90.0)) }
        val doc = Document(pages = mutableListOf(p0, p1, p2))

        val tracker = NotePageSyncTracker()
        tracker.ensureBaseline(doc)

        // Move stroke on page 1.
        stroke.translate(50.0, 25.0)
        var delta = tracker.collectAndAdvance(doc, measurer)
        assertEquals(listOf(1), delta?.changedPages?.map { it.pageNumber })

        // Edit shape label on page 2.
        val labelStyle = TextStyle(Rgba(236, 236, 236, 255), 14.0, FontFace.SANS)
        shape.label = ShapeLabel("Box A", labelStyle, measurer)
        delta = tracker.collectAndAdvance(doc, measurer)
        assertEquals(listOf(2), delta?.changedPages?.map { it.pageNumber })
        assertEquals("Box A", (delta!!.changedPages[0].items[0] as ShapeItem).label?.text)

        // Edit connector label on page 2.
        connector.label = ShapeLabel("edge", labelStyle, measurer)
        delta = tracker.collectAndAdvance(doc, measurer)
        assertEquals(listOf(2), delta?.changedPages?.map { it.pageNumber })

        // Edit text box content on page 2.
        textBox.text = "v2 updated"
        delta = tracker.collectAndAdvance(doc, measurer)
        assertEquals(listOf(2), delta?.changedPages?.map { it.pageNumber })
        assertEquals("v2 updated", (delta!!.changedPages[0].items[2] as TextItem).text)

        // Mutating original shape afterwards must not affect previously returned snapshot copy.
        val snapShapeStartX = (delta.changedPages[0].items[0] as ShapeItem).start.x
        shape.translate(300.0, 300.0)
        assertEquals(snapShapeStartX, (delta.changedPages[0].items[0] as ShapeItem).start.x, 1e-6)
    }

    @Test
    fun tapeAdditionExportsWhileTogglingPeeledAloneDoesNot() {
        val page = Page(1240.0, 1754.0)
        val doc = Document(pages = mutableListOf(page))
        val tracker = NotePageSyncTracker()
        tracker.ensureBaseline(doc)

        val tape = makeTape(100.0, 200.0, 350.0, 200.0, peeled = false)
        page.items.add(tape)
        val first = tracker.collectAndAdvance(doc, measurer)
        assertNotNull(first)
        assertEquals(listOf(1), first!!.changedPages.map { it.pageNumber })
        assertFalse((first.changedPages[0].items[0] as TapeItem).peeled)

        // Peeling the tape is a view-only study toggle, not a document content change.
        tape.peeled = true
        assertNull(tracker.collectAndAdvance(doc, measurer))

        // If another real edit happens while peeled, the snapshot preserves peeled state.
        page.items.add(makeStroke(20.0, 20.0, 60.0, 60.0))
        val second = tracker.collectAndAdvance(doc, measurer)
        assertNotNull(second)
        assertTrue((second!!.changedPages[0].items[0] as TapeItem).peeled)
    }

    @Test
    fun structuralPageAdditionsAndDeletionsReportChangedAndRemovedPages() {
        val p0 = Page(1240.0, 1754.0).also { it.items.add(makeStroke(10.0, 10.0, 40.0, 40.0)) }
        val p1 = Page(1240.0, 1754.0).also { it.items.add(makeStroke(20.0, 20.0, 80.0, 80.0)) }
        val doc = Document(pages = mutableListOf(p0, p1))

        val tracker = NotePageSyncTracker()
        tracker.ensureBaseline(doc)

        // Add page 3.
        val p2 = Page(1240.0, 1754.0).also { it.items.add(makeStroke(30.0, 30.0, 120.0, 120.0)) }
        doc.pages.add(p2)
        var delta = tracker.collectAndAdvance(doc, measurer)
        assertNotNull(delta)
        assertEquals(listOf(3), delta!!.changedPages.map { it.pageNumber })
        assertEquals(PageChangeKind.ADDED, delta.changedPages[0].changeKind)
        assertTrue(delta.removedPageNumbers.isEmpty())

        // Delete middle page (old page 2) -> new page 2 holds old page 3, and page 3 is removed.
        doc.pages.removeAt(1)
        delta = tracker.collectAndAdvance(doc, measurer)
        assertNotNull(delta)
        assertEquals(listOf(2), delta!!.changedPages.map { it.pageNumber })
        assertEquals(listOf(3), delta.removedPageNumbers)
        assertEquals(2, delta.pageCount)

        // Delete trailing page (page 2) -> no changed pages, removedPageNumbers = [2].
        doc.pages.removeAt(1)
        delta = tracker.collectAndAdvance(doc, measurer)
        assertNotNull(delta)
        assertTrue(delta!!.changedPages.isEmpty())
        assertEquals(listOf(2), delta.removedPageNumbers)
        assertEquals(1, delta.pageCount)
    }

    @Test
    fun documentFlowEditsTriggerPageHashChangeWithFlowText() {
        val page = Page(1240.0, 1754.0)
        val doc = Document(pages = mutableListOf(page))
        val flowLayout = FlowLayout(measurer)
        val pageBoxes = listOf(PageBox(page.width, page.height))

        val initialFrame = flowLayout.layout(doc.flow, pageBoxes, doc.dpi)
        val tracker = NotePageSyncTracker()
        tracker.ensureBaseline(doc, initialFrame)
        assertNull(tracker.collectAndAdvance(doc, measurer, initialFrame))

        doc.flow.paragraphs.clear()
        doc.flow.paragraphs.add(Paragraph(mutableListOf(Run("Typed Flow Note"))).also { it.touch() })
        doc.flow.touch()
        val updatedFrame = flowLayout.layout(doc.flow, pageBoxes, doc.dpi)

        val delta = tracker.collectAndAdvance(doc, measurer, updatedFrame)
        assertNotNull(delta)
        assertEquals(1, delta!!.changedPages.size)
        assertTrue(delta.changedPages[0].hasFlow)
        assertFalse(delta.changedPages[0].isEmpty)
        assertEquals("Typed Flow Note", delta.changedPages[0].flowText)

        assertNull(tracker.collectAndAdvance(doc, measurer, updatedFrame))
    }

    @Test
    fun ensureBaselineIsIdempotentAcrossParkUnpark() {
        val page = Page(1240.0, 1754.0).also { it.items.add(makeStroke(10.0, 10.0, 50.0, 50.0)) }
        val doc = Document(pages = mutableListOf(page))
        val tracker = NotePageSyncTracker()
        tracker.ensureBaseline(doc)

        page.items.add(makeStroke(100.0, 100.0, 160.0, 140.0))
        assertNotNull(tracker.collectAndAdvance(doc, measurer))

        // Unparking calls ensureBaseline again on the same Document instance.
        tracker.ensureBaseline(doc)
        assertNull(tracker.collectAndAdvance(doc, measurer))
    }

    @Test
    fun fullPageLayoutAndNoteKeyBehaveAsExpected() {
        val a4Cover = Rect(0.0, 0.0, 1240.0, 1754.0)
        val darkPaper = Rgba(22, 22, 26, 255)
        val whitePaper = Rgba(255, 255, 255, 255)
        val offWhiteInk = Rgba(242, 238, 230, 255)
        val charcoalInk = Rgba(26, 23, 38, 255)

        val layout = NotePageSyncTracker.computeFullPageLayout(
            cover = a4Cover,
            items = listOf(makeStroke(100.0, 100.0, 300.0, 140.0, charcoalInk)),
            paperColor = darkPaper,
            isPdfPage = false,
        )
        assertTrue(layout.widthPx <= NotePageSyncTracker.MAX_EDGE_PX)
        assertTrue(layout.heightPx <= NotePageSyncTracker.MAX_EDGE_PX)
        assertTrue(layout.widthPx.toLong() * layout.heightPx.toLong() <= NotePageSyncTracker.MAX_PIXELS)
        // Dark paper always resolves to the light Vision export background.
        assertEquals(NotePageSyncTracker.LIGHT_FALLBACK_BG, layout.background)

        // Light paper stays light even when strokes are light (never falls back to DARK_FALLBACK_BG).
        val lightKept = NotePageSyncTracker.computeFullPageLayout(
            cover = a4Cover,
            items = listOf(makeStroke(100.0, 100.0, 300.0, 140.0, offWhiteInk)),
            paperColor = whitePaper,
            isPdfPage = false,
        )
        assertEquals(whitePaper, lightKept.background)

        // PDF page always preserves its paper color.
        val pdfLayout = NotePageSyncTracker.computeFullPageLayout(
            cover = a4Cover,
            items = listOf(makeStroke(100.0, 100.0, 300.0, 140.0, charcoalInk)),
            paperColor = darkPaper,
            isPdfPage = true,
        )
        assertEquals(darkPaper, pdfLayout.background)

        // Same-named notes at different URIs get distinct, stable folder keys.
        val k1 = NotePageSyncTracker.noteKey("物理笔记", "content://root/folderA/物理笔记.xnote")
        val k1Again = NotePageSyncTracker.noteKey("物理笔记", "content://root/folderA/物理笔记.xnote")
        val k2 = NotePageSyncTracker.noteKey("物理笔记", "content://root/folderB/物理笔记.xnote")
        val kUnsaved = NotePageSyncTracker.noteKey("Untitled", null)
        assertEquals(k1, k1Again)
        assertNotEquals(k1, k2)
        assertTrue(k1.startsWith("物理笔记__"))
        assertEquals("Untitled__unsaved", kUnsaved)

        // Image-only page on dark paper also resolves to the light export background.
        val imgLayout = NotePageSyncTracker.computeFullPageLayout(
            cover = a4Cover,
            items = listOf(ImageItem(ImageData(File("a.png"), 100, 100), Rect(0.0, 0.0, 100.0, 100.0))),
            paperColor = darkPaper,
            isPdfPage = false,
        )
        assertEquals(NotePageSyncTracker.LIGHT_FALLBACK_BG, imgLayout.background)
    }
}
