package com.xnotes.core.stats

import com.xnotes.core.model.Stroke
import com.xnotes.core.stroke.Sample
import com.xnotes.core.tools.Tool
import com.xnotes.core.tools.ToolConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class WritingStatsTest {

    @Test
    fun strokeLengthUsesPhysicalDpi() {
        val stroke = Stroke(
            tool = Tool.PEN,
            config = ToolConfig(),
            samples = listOf(Sample(0.0, 0.0, 1.0), Sample(150.0, 0.0, 1.0), Sample(150.0, 150.0, 1.0)),
        )
        // 300 content px at 150 DPI = 2 inches = 50.8 mm
        assertEquals(50.8, StrokeLength.mmOf(stroke, 150), 1e-6)
        // Same px at 300 DPI = 1 inch = 25.4 mm
        assertEquals(25.4, StrokeLength.mmOf(stroke, 300), 1e-6)
    }

    @Test
    fun strokeLengthIgnoresSinglePointAndNonStrokeTools() {
        val dot = Stroke(Tool.PEN, ToolConfig(), listOf(Sample(10.0, 20.0, 1.0)))
        assertEquals(0.0, StrokeLength.mmOf(dot, 150), 1e-9)

        val eraser = Stroke(Tool.ERASER, ToolConfig(), listOf(Sample(0.0, 0.0, 1.0), Sample(100.0, 0.0, 1.0)))
        assertEquals(0.0, StrokeLength.mmOf(eraser, 150), 1e-9)
    }

    @Test
    fun penEquivalenceHandlesZeroPartialExactAndMultiple() {
        val empty = PenEquivalence.calculate(0.0, PenReference.XIAOMI_GIANT)
        assertEquals(0.0, empty.count, 1e-9)
        assertEquals(0, empty.wholePens)
        assertEquals(0.0, empty.currentProgress, 1e-9)
        assertEquals(1.0, empty.remainingFraction, 1e-9)
        assertEquals(1_600.0, empty.remainingMeters, 1e-6)

        val partial = PenEquivalence.calculate(400_000.0, PenReference.XIAOMI_GIANT) // 400 m
        assertEquals(0.25, partial.count, 1e-6)
        assertEquals(0, partial.wholePens)
        assertEquals(0.25, partial.currentProgress, 1e-6)
        assertEquals(0.75, partial.remainingFraction, 1e-6)
        assertEquals(1_200.0, partial.remainingMeters, 1e-6)

        val exactOne = PenEquivalence.calculate(1_600_000.0, PenReference.XIAOMI_GIANT) // 1,600 m
        assertEquals(1.0, exactOne.count, 1e-6)
        assertEquals(1, exactOne.wholePens)
        assertEquals(1.0, exactOne.currentProgress, 1e-6)
        assertEquals(0.0, exactOne.remainingFraction, 1e-6)

        val pencil = PenEquivalence.calculate(22_500_000.0, PenReference.PENCIL) // 22.5 km
        assertEquals(0.5, pencil.count, 1e-6)
        assertEquals(0, pencil.wholePens)
        assertEquals(0.5, pencil.currentProgress, 1e-6)
        assertEquals(0.5, pencil.remainingFraction, 1e-6)
        assertEquals(22_500.0, pencil.remainingMeters, 1e-6)
    }

    @Test
    fun buildSeriesProducesExpectedBinsAndAggregates() {
        val today = LocalDate.of(2026, 12, 21)
        val buckets = mapOf(
            "2026-12-21T09" to HourBucket(12_000.0, 20),
            "2026-12-21T14" to HourBucket(28_000.0, 45),
            "2026-12-18T10" to HourBucket(40_000.0, 80),
            "2025-11-05T08" to HourBucket(50_000.0, 100),
        )
        val weekLabels = listOf("M", "T", "W", "T", "F", "S", "S")
        val monthLabels = (1..12).map { "$it" }

        val day = WritingStatsQuery.buildSeries(buckets, RecapPeriod.DAY, today, today, weekLabels, monthLabels)
        assertEquals(24, day.bars.size)
        assertEquals(40_000.0, day.totalMm, 1e-6)
        assertEquals(65, day.totalStrokes)
        assertEquals(2, day.activeBuckets)
        assertEquals(20_000.0, day.averageMm, 1e-6)
        assertFalse(day.canStepForward)
        assertEquals("h-14", day.peakBar?.id)

        val week = WritingStatsQuery.buildSeries(buckets, RecapPeriod.WEEK, today, today, weekLabels, monthLabels)
        assertEquals(7, week.bars.size)
        assertEquals(40_000.0, week.totalMm, 1e-6)

        val prevWeek = WritingStatsQuery.buildSeries(buckets, RecapPeriod.WEEK, today.minusWeeks(1), today, weekLabels, monthLabels)
        assertEquals(40_000.0, prevWeek.totalMm, 1e-6)
        assertTrue(prevWeek.canStepForward)

        val month = WritingStatsQuery.buildSeries(buckets, RecapPeriod.MONTH, today, today, weekLabels, monthLabels)
        assertEquals(31, month.bars.size)
        assertEquals(80_000.0, month.totalMm, 1e-6)
        assertEquals(2, month.activeDays)

        val total = WritingStatsQuery.buildSeries(buckets, RecapPeriod.TOTAL, today, today, weekLabels, monthLabels)
        assertEquals(12, total.bars.size)
        assertEquals(130_000.0, total.totalMm, 1e-6)
        assertEquals(245, total.totalStrokes)
        assertEquals(3, total.activeDays)
        assertNotNull(total.earliestMonth)
    }

    @Test
    fun formattersScaleUnitsCleanly() {
        assertEquals(WritingStatsFormat.FormattedLength("0", "m"), WritingStatsFormat.formatLength(0.0))
        assertEquals(WritingStatsFormat.FormattedLength("42", "cm"), WritingStatsFormat.formatLength(420.0))
        assertEquals(WritingStatsFormat.FormattedLength("12.5", "m"), WritingStatsFormat.formatLength(12_500.0))
        assertEquals(WritingStatsFormat.FormattedLength("1.60", "km"), WritingStatsFormat.formatLength(1_600_000.0))
        assertEquals("0.005", WritingStatsFormat.formatPenCount(0.005))
        assertEquals("1.84", WritingStatsFormat.formatPenCount(1.842))
        assertEquals("12.4", WritingStatsFormat.formatPenCount(12.42))
    }
}
