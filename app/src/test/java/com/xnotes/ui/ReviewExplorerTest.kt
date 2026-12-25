package com.xnotes.ui

import com.xnotes.core.model.Rgba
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

    private fun item(
        title: String,
        updatedMs: Long = 0L,
        createdMs: Long = 0L,
        mdFile: File? = null,
        mdName: String = "$title.md",
        pages: Int = 1,
        kind: EntryKind = EntryKind.NOTE,
        color: Rgba? = null,
        where: String? = null,
    ) = ReviewItem(
        info = ReviewNotebookInfo(
            config = NoteSyncConfig(noteKey = title, docTitle = title, recognitionEnabled = true),
            noteDir = File("/tmp/review/$title"),
            markdownFile = mdFile,
            markdownFileName = mdName,
            pageCount = pages,
            pendingPages = 0,
            updatedMs = updatedMs,
            activeState = ActiveSyncState.IDLE,
        ),
        kind = kind,
        color = color,
        createdMs = createdMs,
        where = where,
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

    @Test fun resolveLayoutSupportsAllFiveLayoutsAndFallbacks() {
        assertEquals(ExplorerLayout.COLUMNS, resolveReviewLayout(ExplorerLayout.COLUMNS, compact = false, searching = false))
        assertEquals(ExplorerLayout.LIST, resolveReviewLayout(ExplorerLayout.COLUMNS, compact = true, searching = false))
        assertEquals(ExplorerLayout.GRID, resolveReviewLayout(ExplorerLayout.COLUMNS, compact = false, searching = true))
        assertEquals(ExplorerLayout.GRID, resolveReviewLayout(ExplorerLayout.TIMELINE, compact = false, searching = true))
        assertEquals(ExplorerLayout.GRID, resolveReviewLayout(ExplorerLayout.TIMELINE, compact = true, searching = true))
        for (layout in listOf(ExplorerLayout.GRID, ExplorerLayout.GALLERY, ExplorerLayout.LIST)) {
            assertEquals(layout, resolveReviewLayout(layout, compact = false, searching = false))
            assertEquals(layout, resolveReviewLayout(layout, compact = true, searching = false))
            assertEquals(layout, resolveReviewLayout(layout, compact = false, searching = true))
            assertEquals(layout, resolveReviewLayout(layout, compact = true, searching = true))
        }
        assertEquals(ExplorerLayout.TIMELINE, resolveReviewLayout(ExplorerLayout.TIMELINE, compact = false, searching = false))
        assertEquals(ExplorerLayout.TIMELINE, resolveReviewLayout(ExplorerLayout.TIMELINE, compact = true, searching = false))
    }

    @Test fun filterItemsMatchesTitleMarkdownNameAndKind() {
        val items = listOf(
            item("Linear Algebra", mdName = "la_notes.md", kind = EntryKind.NOTE),
            item("Calculus PDF", mdName = "calc.md", kind = EntryKind.PDF),
            item("Physics", mdName = "quantum_review.md", kind = EntryKind.NOTE),
        )

        assertEquals(listOf("Linear Algebra", "Calculus PDF", "Physics"), filterReviewItems(items, "", null).map { it.info.config.docTitle })
        assertEquals(listOf("Calculus PDF"), filterReviewItems(items, "", EntryKind.PDF).map { it.info.config.docTitle })
        assertEquals(listOf("Linear Algebra", "Physics"), filterReviewItems(items, "", EntryKind.NOTE).map { it.info.config.docTitle })
        assertEquals(listOf("Linear Algebra"), filterReviewItems(items, "linear", null).map { it.info.config.docTitle })
        assertEquals(listOf("Physics"), filterReviewItems(items, "QUANTUM", null).map { it.info.config.docTitle })
        assertEquals(emptyList<String>(), filterReviewItems(items, "quantum", EntryKind.PDF).map { it.info.config.docTitle })
    }

    @Test fun sortItemsSupportsNaturalNameModifiedCreatedAndSize() {
        val dir = Files.createTempDirectory("xnotes-review-sort").toFile()
        val small = File(dir, "small.md").apply { writeText("hi"); setLastModified(200L) }
        val large = File(dir, "large.md").apply { writeText("hello world this is longer"); setLastModified(500L) }
        val items = listOf(
            item("Note 10", updatedMs = 200L, createdMs = 900L, mdFile = small),
            item("Note 2", updatedMs = 500L, createdMs = 100L, mdFile = large),
            item("Note 1", updatedMs = 100L, createdMs = 500L, mdFile = null),
        )

        assertEquals(
            listOf("Note 1", "Note 2", "Note 10"),
            sortReviewItems(items, ExplorerSortKey.NAME, descending = false).map { it.info.config.docTitle },
        )
        assertEquals(
            listOf("Note 10", "Note 2", "Note 1"),
            sortReviewItems(items, ExplorerSortKey.NAME, descending = true).map { it.info.config.docTitle },
        )
        assertEquals(
            listOf("Note 2", "Note 10", "Note 1"),
            sortReviewItems(items, ExplorerSortKey.MODIFIED, descending = true).map { it.info.config.docTitle },
        )
        assertEquals(
            listOf("Note 1", "Note 10", "Note 2"),
            sortReviewItems(items, ExplorerSortKey.MODIFIED, descending = false).map { it.info.config.docTitle },
        )
        assertEquals(
            listOf("Note 10", "Note 1", "Note 2"),
            sortReviewItems(items, ExplorerSortKey.CREATED, descending = true).map { it.info.config.docTitle },
        )
        assertEquals(
            listOf("Note 2", "Note 1", "Note 10"),
            sortReviewItems(items, ExplorerSortKey.CREATED, descending = false).map { it.info.config.docTitle },
        )
        assertEquals(
            listOf("Note 2", "Note 10", "Note 1"),
            sortReviewItems(items, ExplorerSortKey.SIZE, descending = true).map { it.info.config.docTitle },
        )
        assertEquals(
            listOf("Note 1", "Note 10", "Note 2"),
            sortReviewItems(items, ExplorerSortKey.SIZE, descending = false).map { it.info.config.docTitle },
        )
    }

    @Test fun groupItemsSupportsNoneDateKindAndColour() {
        val zone = ZoneOffset.UTC
        val today = LocalDate.of(2026, 12, 25)
        val now = today.atTime(12, 0).toInstant(zone).toEpochMilli()
        val yest = today.minusDays(1).atTime(12, 0).toInstant(zone).toEpochMilli()
        val red = Rgba(220, 40, 40, 255)
        val blue = Rgba(40, 80, 220, 255)

        val items = listOf(
            item("Today Note", updatedMs = now, createdMs = yest, kind = EntryKind.NOTE, color = red),
            item("Yesterday PDF", updatedMs = yest, createdMs = now, kind = EntryKind.PDF, color = blue),
            item("Idle Note", updatedMs = 0L, createdMs = 0L, kind = EntryKind.NOTE, color = null),
        )

        val flat = groupReviewItems(fakeWords, items, GroupBy.NONE, ExplorerSortKey.MODIFIED, true, { null }, now, zone, "Idle")
        assertEquals(1, flat.size)
        assertEquals("", flat.first().label)
        assertEquals(3, flat.first().items.size)

        val descMod = groupReviewItems(fakeWords, items, GroupBy.DATE, ExplorerSortKey.MODIFIED, true, { null }, now, zone, "Idle")
        assertEquals(listOf("Today", "Yesterday", "Idle"), descMod.map { it.label })
        assertEquals(listOf("Today Note"), descMod[0].items.map { it.info.config.docTitle })

        val ascMod = groupReviewItems(fakeWords, items, GroupBy.DATE, ExplorerSortKey.MODIFIED, false, { null }, now, zone, "Idle")
        assertEquals(listOf("Yesterday", "Today", "Idle"), ascMod.map { it.label })

        val descCreated = groupReviewItems(fakeWords, items, GroupBy.DATE, ExplorerSortKey.CREATED, true, { null }, now, zone, "Idle")
        assertEquals(listOf("Today", "Yesterday", "Idle"), descCreated.map { it.label })
        assertEquals(listOf("Yesterday PDF"), descCreated[0].items.map { it.info.config.docTitle })

        val allUndated = groupReviewItems(fakeWords, listOf(item("A"), item("B")), GroupBy.DATE, ExplorerSortKey.MODIFIED, true, { null }, now, zone, "Idle")
        assertEquals(1, allUndated.size)
        assertEquals("", allUndated.first().label)

        val byKind = groupReviewItems(fakeWords, items, GroupBy.KIND, ExplorerSortKey.MODIFIED, true, { null }, now, zone, "Idle")
        assertEquals(listOf("NOTE", "PDF"), byKind.map { it.label })
        assertEquals(listOf("Today Note", "Idle Note"), byKind[0].items.map { it.info.config.docTitle })
        assertEquals(listOf("Yesterday PDF"), byKind[1].items.map { it.info.config.docTitle })

        val colorNames = mapOf(blue to "Math")
        val byColor = groupReviewItems(fakeWords, items, GroupBy.COLOUR, ExplorerSortKey.MODIFIED, true, { colorNames[it] }, now, zone, "Idle")
        assertEquals(listOf("Math", "RED", "No colour"), byColor.map { it.label })
        assertEquals(listOf(blue, red, null), byColor.map { it.color })
    }
}
