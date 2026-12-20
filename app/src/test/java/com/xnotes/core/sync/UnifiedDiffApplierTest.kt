package com.xnotes.core.sync

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UnifiedDiffApplierTest {

    @Test fun appliesStandardUnifiedDiff() {
        val original = """
            # Physics Notes
            Line one
            Old formula: $ E = m c $
            Keep this line
        """.trimIndent()
        val diff = """
            ```diff
            --- a/page.md
            +++ b/page.md
            @@ -1,4 +1,5 @@
             # Physics Notes
             Line one
            -Old formula: $ E = m c $
            +New formula: $ E = m c^2 $
            +Added diagram: ![orbit](xnotes-crop:100,200,400,500)
             Keep this line
            ```
        """.trimIndent()
        val result = UnifiedDiffApplier.apply(original, diff)
        assertTrue(result is UnifiedDiffApplier.DiffResult.Applied)
        val applied = result as UnifiedDiffApplier.DiffResult.Applied
        assertFalse(applied.usedFallback)
        assertEquals(
            """
                # Physics Notes
                Line one
                New formula: $ E = m c^2 $
                Added diagram: ![orbit](xnotes-crop:100,200,400,500)
                Keep this line
            """.trimIndent(),
            applied.text,
        )
    }

    @Test fun returnsNoChangesForSentinelAndHeaderOnlyDiff() {
        assertEquals(UnifiedDiffApplier.DiffResult.NoChanges, UnifiedDiffApplier.apply("abc", "NO_CHANGES"))
        assertEquals(UnifiedDiffApplier.DiffResult.NoChanges, UnifiedDiffApplier.apply("abc", "```text\nno_changes\n```"))
        assertEquals(
            UnifiedDiffApplier.DiffResult.NoChanges,
            UnifiedDiffApplier.apply("abc", "--- a/page.md\n+++ b/page.md\n"),
        )
    }

    @Test fun handlesShiftedLineOffsetAndTrimmedWhitespace() {
        val original = "alpha\nbeta\ngamma\ndelta\nepsilon\nzeta"
        val diff = """
            --- a/page.md
            +++ b/page.md
            @@ -1,3 +1,3 @@
              delta 
            -epsilon
            +EPSILON
             zeta
        """.trimIndent()
        val result = UnifiedDiffApplier.apply(original, diff) as UnifiedDiffApplier.DiffResult.Applied
        assertEquals("alpha\nbeta\ngamma\ndelta\nEPSILON\nzeta", result.text)
    }

    @Test fun treatsPlainMarkdownWithoutDiffHeadersAsFallbackReplacement() {
        val result = UnifiedDiffApplier.apply("old", "# Replaced\n\nNew content")
        assertTrue(result is UnifiedDiffApplier.DiffResult.Applied)
        val applied = result as UnifiedDiffApplier.DiffResult.Applied
        assertTrue(applied.usedFallback)
        assertEquals("# Replaced\n\nNew content", applied.text)
    }

    @Test(expected = UnifiedDiffApplier.DiffApplyException::class)
    fun throwsWhenHunkDoesNotMatch() {
        val diff = """
            --- a/page.md
            +++ b/page.md
            @@ -1,2 +1,2 @@
            -does not exist
            +replacement
        """.trimIndent()
        UnifiedDiffApplier.apply("actual line one\nactual line two", diff)
    }

    @Test fun handlesMultipleSequentialHunks() {
        val original = (1..8).joinToString("\n") { "line $it" }
        val diff = """
            --- a/page.md
            +++ b/page.md
            @@ -1,3 +1,4 @@
             line 1
            -line 2
            +LINE TWO
            +line 2b
             line 3
            @@ -6,3 +7,2 @@
             line 6
            -line 7
             line 8
        """.trimIndent()
        val result = UnifiedDiffApplier.apply(original, diff) as UnifiedDiffApplier.DiffResult.Applied
        assertEquals("line 1\nLINE TWO\nline 2b\nline 3\nline 4\nline 5\nline 6\nline 8", result.text)
    }
}
