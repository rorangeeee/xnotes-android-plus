package com.xnotes.core.sync

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MarkdownPageStoreTest {

    @Test fun rendersAndComputesExactOneBasedLineRangesAndRoundTrips() {
        val rendered = MarkdownPageStore.render(
            linkedMapOf(
                3 to "Page three line 1\nPage three line 2",
                1 to "Page one",
                2 to "   ", // dropped
            ),
        )
        val lines = rendered.fullText.trimEnd('\n').split('\n')
        assertEquals(listOf(1, 3), rendered.ranges.keys.toList())

        val r1 = rendered.ranges[1]!!
        assertEquals(1, r1.startLine)
        assertEquals(3, r1.endLine)
        assertEquals("<!-- xnotes:page:1 -->", lines[r1.startLine - 1])
        assertEquals("<!-- /xnotes:page:1 -->", lines[r1.endLine - 1])

        val r3 = rendered.ranges[3]!!
        assertEquals(5, r3.startLine)
        assertEquals(8, r3.endLine)
        assertEquals("<!-- xnotes:page:3 -->", lines[r3.startLine - 1])
        assertEquals("<!-- /xnotes:page:3 -->", lines[r3.endLine - 1])

        val parsed = MarkdownPageStore.parsePages(rendered.fullText)
        assertEquals(mapOf(1 to "Page one", 3 to "Page three line 1\nPage three line 2"), parsed)
    }

    @Test fun stripPageMarkersReturnsContinuousMarkdown() {
        val raw = "<!-- xnotes:page:1 -->\n# Title\n\nParagraph 1\n<!-- /xnotes:page:1 -->\n\n\n<!-- xnotes:page:2 -->\nParagraph 2\n<!-- /xnotes:page:2 -->\n"
        assertEquals("# Title\n\nParagraph 1\n\nParagraph 2", MarkdownPageStore.stripPageMarkers(raw))
        assertEquals("", MarkdownPageStore.stripPageMarkers("   \n<!-- xnotes:page:1 -->\n<!-- /xnotes:page:1 -->"))
    }

    @Test fun assetSlugIsFilesystemSafe() {
        val slug = MarkdownPageStore.assetDirSlug("My Note / 1__ab12cd34")
        assertTrue(slug.matches(Regex("^[a-z0-9_-]+$")))
        assertEquals("note", MarkdownPageStore.assetDirSlug("///"))
    }
}
