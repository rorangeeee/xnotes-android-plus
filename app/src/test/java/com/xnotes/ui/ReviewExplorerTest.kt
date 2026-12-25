package com.xnotes.ui

import com.xnotes.platform.ActiveSyncState
import com.xnotes.platform.NoteSyncConfig
import com.xnotes.platform.ReviewNotebookInfo
import com.xnotes.settings.ExplorerLayout
import com.xnotes.settings.ExplorerSortKey
import com.xnotes.settings.GroupBy
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.Month
import java.time.ZoneOffset

class ReviewExplorerTest {

    private val fakeWords = object : ExplorerWords {
        override fun month(m: Month) = m.name
        override fun shortMonth(m: Month) = m.name.take(3)
        override fun shortWeekday(d: DayOfWeek) = d.name.take(3)
        override val today = "Today"
        override val yesterday = "Yesterday"
        override val earlierThisWeek = "Earlier this week"
        override val lastWeek = "Last week"
        override fun earlierIn(m: Month) = "Earlier in ${m.name}"
        override fun monthYear(m: Month, year: Int) = "${m.name} $year"
        override val justNow = "Just now"
        override fun minutesAgo(n: Long) = "$n min ago"
        override fun hoursAgo(n: Long) = "$n hr ago"
        override fun daysAgo(n: Long) = "$n days ago"
        override fun dayMonth(day: Int, m: Month) = "$day ${m.name.take(3)}"
        override fun dayMonthYear(day: Int, m: Month, year: Int) = "$day ${m.name.take(3)} $year"
        override fun withTime(date: String, clock: String) = "$date, $clock"
        override fun clock12(hour: Int, minute: Int, pm: Boolean) = "$hour:$minute ${if (pm) "PM" else "AM"}"
        override fun opened(ago: String) = "Opened $ago"
        override fun folders(n: Int) = "$n folders"
        override fun files(n: Int) = "$n files"
        override fun items(n: Int) = "$n items"
        override fun kinds(k: EntryKind) = k.name
        override fun hue(h: Hue) = h.name
        override val noColour = "No colour"
    }

    private fun info(
        title: String,
        updatedMs: Long = 0L,
        mdFile: File? = null,
        pages: Int = 1,
    ) = ReviewNotebookInfo(
        config = NoteSyncConfig(noteKey = title, docTitle = title, recognitionEnabled = true),
        noteDir = File("/tmp/review/$title"),
        markdownFile = mdFile,
        markdownFileName = "$title.md",
        pageCount = pages,
        pendingPages = 0,
        updatedMs = updatedMs,
        activeState = ActiveSyncState.IDLE,
    )

    @Test fun titleInitialHandlesCjkLatinBracketsDigitsAndEmoji() {
        assertEquals("高", reviewTitleInitial("高等数学"))
        assertEquals("L", reviewTitleInitial("linear algebra"))
        assertEquals("数", reviewTitleInitial("  《数据结构》"))
        assertEquals("C", reviewTitleInitial("[CS101] Notes"))
        assertEquals("2", reviewTitleInitial("2026 Plan"))
        assertEquals("N", reviewTitleInitial("📘 Notes"))
        assertEquals("📘", reviewTitleInitial("📘"))
        assertEquals("-", reviewTitleInitial("---"))
        assertEquals("?", reviewTitleInitial("   "))
    }

    @Test fun resolveLayoutMatchesHomeAndFallsBackForColumns() {
        assertEquals(ExplorerLayout.GRID, resolveReviewLayout(ExplorerLayout.COLUMNS, compact = false))
        assertEquals(ExplorerLayout.LIST, resolveReviewLayout(ExplorerLayout.COLUMNS, compact = true))
        for (layout in listOf(ExplorerLayout.GRID, ExplorerLayout.GALLERY, ExplorerLayout.LIST, ExplorerLayout.TIMELINE)) {
            assertEquals(layout, resolveReviewLayout(layout, compact = false))
            assertEquals(layout, resolveReviewLayout(layout, compact = true))
        }
    }

    @Test fun sortNotebooksSupportsNaturalNameModifiedAndSize() {
        val dir = Files.createTempDirectory("xnotes-review-sort").toFile()
        val small = File(dir, "small.md").apply { writeText("hi") }
        val large = File(dir, "large.md").apply { writeText("hello world this is longer") }
        val items = listOf(
            info("Note 10", updatedMs = 200L, mdFile = small),
            info("Note 2", updatedMs = 500L, mdFile = large),
            info("Note 1", updatedMs = 100L, mdFile = null),
        )

        assertEquals(
            listOf("Note 1", "Note 2", "Note 10"),
            sortReviewNotebooks(items, ExplorerSortKey.NAME, descending = false).map { it.config.docTitle },
        )
        assertEquals(
            listOf("Note 10", "Note 2", "Note 1"),
            sortReviewNotebooks(items, ExplorerSortKey.NAME, descending = true).map { it.config.docTitle },
        )
        assertEquals(
            listOf("Note 2", "Note 10", "Note 1"),
            sortReviewNotebooks(items, ExplorerSortKey.MODIFIED, descending = true).map { it.config.docTitle },
        )
        assertEquals(
            listOf("Note 1", "Note 10", "Note 2"),
            sortReviewNotebooks(items, ExplorerSortKey.MODIFIED, descending = false).map { it.config.docTitle },
        )
        assertEquals(
            listOf("Note 2", "Note 10", "Note 1"),
            sortReviewNotebooks(items, ExplorerSortKey.SIZE, descending = true).map { it.config.docTitle },
        )
        assertEquals(
            listOf("Note 1", "Note 10", "Note 2"),
            sortReviewNotebooks(items, ExplorerSortKey.SIZE, descending = false).map { it.config.docTitle },
        )
    }

    @Test fun groupNotebooksHandlesDateBucketsUndatedAndNonDateModes() {
        val zone = ZoneOffset.UTC
        val today = LocalDate.of(2026, 12, 25)
        val now = today.atTime(12, 0).toInstant(zone).toEpochMilli()
        val yest = today.minusDays(1).atTime(12, 0).toInstant(zone).toEpochMilli()

        val items = listOf(
            info("Today Note", updatedMs = now),
            info("Yesterday Note", updatedMs = yest),
            info("Idle Note", updatedMs = 0L),
        )

        val desc = groupReviewNotebooks(fakeWords, items, GroupBy.DATE, ExplorerSortKey.MODIFIED, true, now, zone, "Idle")
        assertEquals(listOf("Today", "Yesterday", "Idle"), desc.map { it.label })

        val asc = groupReviewNotebooks(fakeWords, items, GroupBy.DATE, ExplorerSortKey.MODIFIED, false, now, zone, "Idle")
        assertEquals(listOf("Yesterday", "Today", "Idle"), asc.map { it.label })

        val allUndated = groupReviewNotebooks(fakeWords, listOf(info("A"), info("B")), GroupBy.DATE, ExplorerSortKey.MODIFIED, true, now, zone, "Idle")
        assertEquals(1, allUndated.size)
        assertEquals("", allUndated.first().label)

        for (mode in listOf(GroupBy.NONE, GroupBy.KIND, GroupBy.COLOUR)) {
            val flat = groupReviewNotebooks(fakeWords, items, mode, ExplorerSortKey.MODIFIED, true, now, zone, "Idle")
            assertEquals(1, flat.size)
            assertEquals("", flat.first().label)
            assertEquals(3, flat.first().items.size)
        }
    }
}
