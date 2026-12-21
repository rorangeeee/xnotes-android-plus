package com.xnotes.core.stats

import com.xnotes.core.model.Stroke
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.YearMonth
import java.time.temporal.ChronoUnit
import java.time.temporal.TemporalAdjusters
import java.util.Locale
import kotlin.math.floor
import kotlin.math.hypot

/** Computes physical handwriting length from raw stroke samples and document DPI. */
object StrokeLength {
    const val MM_PER_INCH = 25.4

    /** Physical arc length in millimeters, or 0.0 for non-stroke tools, invalid DPI, or single points. */
    fun mmOf(stroke: Stroke, dpi: Int): Double {
        if (!stroke.tool.isStroke || dpi <= 0) return 0.0
        val n = stroke.sampleCount
        if (n < 2) return 0.0
        var px = 0.0
        var prevX = stroke.xAt(0)
        var prevY = stroke.yAt(0)
        for (i in 1 until n) {
            val x = stroke.xAt(i)
            val y = stroke.yAt(i)
            val seg = hypot(x - prevX, y - prevY)
            if (seg.isFinite() && seg > 0.0) px += seg
            prevX = x
            prevY = y
        }
        return if (px > 0.0 && px.isFinite()) px * (MM_PER_INCH / dpi.toDouble()) else 0.0
    }
}

/** Accumulated writing distance and stroke count for one local calendar hour. */
data class HourBucket(
    val lengthMm: Double,
    val strokes: Int,
)

/** Time granularity tabs shown in the Writing Recap view. */
enum class RecapPeriod { DAY, WEEK, MONTH, TOTAL }

/** Reference writing instruments used for intuitive distance equivalence. */
enum class PenReference(
    /** Nominal total writing distance of a single pen/pencil in meters. */
    val metersPerPen: Double,
    /** Approximate Chinese character capacity per unit when officially cited (0 if unspecified). */
    val charsPerPen: Int,
) {
    /** Official Xiaomi High-Capacity Gel Pen spec: 1,600 m (~50,000 Chinese characters). */
    XIAOMI_GIANT(1_600.0, 50_000),

    /** Standard HB wooden pencil nominal writing length: ~45 km (45,000 m). */
    PENCIL(45_000.0, 0),
}

/** Equivalent number of exhausted pens/pencils and progress into the current one. */
data class PenEquivalence(
    val reference: PenReference,
    val totalMeters: Double,
    val count: Double,
    val wholePens: Int,
    val currentProgress: Double,
    val remainingMeters: Double,
) {
    /** Remaining ink/length fraction (0..1) of the active pen: 1.0 when brand new (0 written), 0.0 when just finished. */
    val remainingFraction: Double
        get() = when {
            totalMeters <= 0.0 -> 1.0
            else -> (1.0 - currentProgress).coerceIn(0.0, 1.0)
        }

    companion object {
        fun calculate(totalMm: Double, ref: PenReference): PenEquivalence {
            val totalMeters = (totalMm / 1000.0).coerceAtLeast(0.0)
            val count = totalMeters / ref.metersPerPen
            val wholePens = floor(count).toInt().coerceAtLeast(0)
            val rawFrac = count - wholePens
            val currentProgress = when {
                totalMeters <= 0.0 -> 0.0
                rawFrac < 1e-9 -> 1.0
                else -> rawFrac.coerceIn(0.0, 1.0)
            }
            val remainingMeters = when {
                totalMeters <= 0.0 -> ref.metersPerPen
                rawFrac < 1e-9 -> ref.metersPerPen
                else -> ((1.0 - rawFrac) * ref.metersPerPen).coerceAtLeast(0.0)
            }
            return PenEquivalence(
                reference = ref,
                totalMeters = totalMeters,
                count = count,
                wholePens = wholePens,
                currentProgress = currentProgress,
                remainingMeters = remainingMeters,
            )
        }
    }
}

/** One rendered bar in the Writing Recap chart. */
data class ChartBar(
    val id: String,
    val axisLabel: String,
    val detailLabel: String,
    val lengthMm: Double,
    val strokes: Int,
)

/** Aggregated chart series and summary metrics for a single period view. */
data class RecapSeries(
    val period: RecapPeriod,
    val anchorDate: LocalDate,
    val totalMm: Double,
    val totalStrokes: Int,
    val averageMm: Double,
    val activeBuckets: Int,
    val activeDays: Int,
    val peakBar: ChartBar?,
    val bars: List<ChartBar>,
    val canStepForward: Boolean,
    val earliestMonth: YearMonth?,
)

/** Pure query and aggregation routines over hourly writing buckets. */
object WritingStatsQuery {
    /** Canonical locale-independent bucket key: `yyyy-MM-ddTHH`. */
    fun hourKey(dateTime: LocalDateTime): String =
        "%04d-%02d-%02dT%02d".format(
            Locale.US,
            dateTime.year,
            dateTime.monthValue,
            dateTime.dayOfMonth,
            dateTime.hour,
        )

    /** Parse a canonical `yyyy-MM-ddTHH` key, returning null if malformed. */
    fun parseHourKey(key: String): LocalDateTime? {
        if (key.length != 13 || key[4] != '-' || key[7] != '-' || key[10] != 'T') return null
        val y = key.substring(0, 4).toIntOrNull() ?: return null
        val m = key.substring(5, 7).toIntOrNull() ?: return null
        val d = key.substring(8, 10).toIntOrNull() ?: return null
        val h = key.substring(11, 13).toIntOrNull() ?: return null
        return runCatching { LocalDateTime.of(y, m, d, h, 0) }.getOrNull()
    }

    fun buildSeries(
        buckets: Map<String, HourBucket>,
        period: RecapPeriod,
        anchorDate: LocalDate,
        today: LocalDate,
        weekDayLabels: List<String>,
        monthLabels: List<String>,
    ): RecapSeries {
        val dayTotals = HashMap<LocalDate, Pair<Double, Int>>()
        val monthTotals = HashMap<YearMonth, Pair<Double, Int>>()
        var allMm = 0.0
        var allStrokes = 0
        var earliestMonth: YearMonth? = null

        // Pre-aggregate per day and per month in a single pass.
        for ((k, b) in buckets) {
            if (b.lengthMm <= 0.0 && b.strokes <= 0) continue
            val dt = parseHourKey(k) ?: continue
            val date = dt.toLocalDate()
            val ym = YearMonth.of(date.year, date.monthValue)
            allMm += b.lengthMm
            allStrokes += b.strokes
            val prevDay = dayTotals[date]
            dayTotals[date] = ((prevDay?.first ?: 0.0) + b.lengthMm) to ((prevDay?.second ?: 0) + b.strokes)
            val prevMonth = monthTotals[ym]
            monthTotals[ym] = ((prevMonth?.first ?: 0.0) + b.lengthMm) to ((prevMonth?.second ?: 0) + b.strokes)
            if (earliestMonth == null || ym.isBefore(earliestMonth)) earliestMonth = ym
        }

        return when (period) {
            RecapPeriod.DAY -> {
                val datePrefix = "%04d-%02d-%02dT".format(Locale.US, anchorDate.year, anchorDate.monthValue, anchorDate.dayOfMonth)
                val bars = (0..23).map { hour ->
                    val b = buckets["$datePrefix%02d".format(Locale.US, hour)]
                    val nextHour = hour + 1
                    ChartBar(
                        id = "h-$hour",
                        axisLabel = "%02d".format(Locale.US, hour),
                        detailLabel = "%02d:00 – %02d:00".format(Locale.US, hour, nextHour),
                        lengthMm = b?.lengthMm ?: 0.0,
                        strokes = b?.strokes ?: 0,
                    )
                }
                val totalMm = bars.sumOf { it.lengthMm }
                val totalStrokes = bars.sumOf { it.strokes }
                val activeBuckets = bars.count { it.lengthMm > 0.0 }
                val avgMm = if (activeBuckets > 0) totalMm / activeBuckets else 0.0
                val peak = bars.filter { it.lengthMm > 0.0 }.maxByOrNull { it.lengthMm }
                RecapSeries(
                    period = period,
                    anchorDate = anchorDate,
                    totalMm = totalMm,
                    totalStrokes = totalStrokes,
                    averageMm = avgMm,
                    activeBuckets = activeBuckets,
                    activeDays = if (totalMm > 0.0) 1 else 0,
                    peakBar = peak,
                    bars = bars,
                    canStepForward = anchorDate.isBefore(today),
                    earliestMonth = earliestMonth,
                )
            }

            RecapPeriod.WEEK -> {
                val weekStart = anchorDate.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
                val weekEnd = weekStart.plusDays(6)
                val bars = (0..6).map { offset ->
                    val d = weekStart.plusDays(offset.toLong())
                    val pair = dayTotals[d]
                    val dayName = weekDayLabels.getOrElse(offset) { d.dayOfWeek.name.take(3) }
                    ChartBar(
                        id = "w-$d",
                        axisLabel = dayName,
                        detailLabel = "$dayName · ${d.monthValue}/${d.dayOfMonth}",
                        lengthMm = pair?.first ?: 0.0,
                        strokes = pair?.second ?: 0,
                    )
                }
                val totalMm = bars.sumOf { it.lengthMm }
                val totalStrokes = bars.sumOf { it.strokes }
                val activeBuckets = bars.count { it.lengthMm > 0.0 }
                val elapsedDays = if (!weekEnd.isBefore(today)) {
                    (ChronoUnit.DAYS.between(weekStart, today).toInt() + 1).coerceIn(1, 7)
                } else {
                    7
                }
                val avgMm = if (totalMm > 0.0) totalMm / elapsedDays else 0.0
                val peak = bars.filter { it.lengthMm > 0.0 }.maxByOrNull { it.lengthMm }
                RecapSeries(
                    period = period,
                    anchorDate = anchorDate,
                    totalMm = totalMm,
                    totalStrokes = totalStrokes,
                    averageMm = avgMm,
                    activeBuckets = activeBuckets,
                    activeDays = activeBuckets,
                    peakBar = peak,
                    bars = bars,
                    canStepForward = weekEnd.isBefore(today),
                    earliestMonth = earliestMonth,
                )
            }

            RecapPeriod.MONTH -> {
                val ym = YearMonth.from(anchorDate)
                val daysInMonth = ym.lengthOfMonth()
                val bars = (1..daysInMonth).map { day ->
                    val d = ym.atDay(day)
                    val pair = dayTotals[d]
                    ChartBar(
                        id = "m-$d",
                        axisLabel = "$day",
                        detailLabel = "${ym.monthValue}/$day",
                        lengthMm = pair?.first ?: 0.0,
                        strokes = pair?.second ?: 0,
                    )
                }
                val totalMm = bars.sumOf { it.lengthMm }
                val totalStrokes = bars.sumOf { it.strokes }
                val activeBuckets = bars.count { it.lengthMm > 0.0 }
                val elapsedDays = if (ym == YearMonth.from(today)) {
                    today.dayOfMonth.coerceIn(1, daysInMonth)
                } else {
                    daysInMonth
                }
                val avgMm = if (totalMm > 0.0) totalMm / elapsedDays else 0.0
                val peak = bars.filter { it.lengthMm > 0.0 }.maxByOrNull { it.lengthMm }
                RecapSeries(
                    period = period,
                    anchorDate = anchorDate,
                    totalMm = totalMm,
                    totalStrokes = totalStrokes,
                    averageMm = avgMm,
                    activeBuckets = activeBuckets,
                    activeDays = activeBuckets,
                    peakBar = peak,
                    bars = bars,
                    canStepForward = ym.isBefore(YearMonth.from(today)),
                    earliestMonth = earliestMonth,
                )
            }

            RecapPeriod.TOTAL -> {
                val endMonth = YearMonth.from(today)
                val bars = (11 downTo 0).map { back ->
                    val ym = endMonth.minusMonths(back.toLong())
                    val pair = monthTotals[ym]
                    val label = monthLabels.getOrElse(ym.monthValue - 1) { "${ym.monthValue}" }
                    ChartBar(
                        id = "t-$ym",
                        axisLabel = label,
                        detailLabel = "${ym.year}/%02d".format(Locale.US, ym.monthValue),
                        lengthMm = pair?.first ?: 0.0,
                        strokes = pair?.second ?: 0,
                    )
                }
                val activeDays = dayTotals.count { it.value.first > 0.0 }
                val activeMonths = bars.count { it.lengthMm > 0.0 }
                val avgMm = if (activeDays > 0) allMm / activeDays else 0.0
                val peak = monthTotals.entries.filter { it.value.first > 0.0 }.maxByOrNull { it.value.first }?.let { (ym, pair) ->
                    ChartBar(
                        id = "t-$ym",
                        axisLabel = monthLabels.getOrElse(ym.monthValue - 1) { "${ym.monthValue}" },
                        detailLabel = "${ym.year}/%02d".format(Locale.US, ym.monthValue),
                        lengthMm = pair.first,
                        strokes = pair.second,
                    )
                }
                RecapSeries(
                    period = period,
                    anchorDate = today,
                    totalMm = allMm,
                    totalStrokes = allStrokes,
                    averageMm = avgMm,
                    activeBuckets = activeMonths,
                    activeDays = activeDays,
                    peakBar = peak,
                    bars = bars,
                    canStepForward = false,
                    earliestMonth = earliestMonth,
                )
            }
        }
    }
}

/** Human-readable numeric formatters for lengths and pen counts. */
object WritingStatsFormat {
    data class FormattedLength(val number: String, val unit: String)

    fun formatLength(mm: Double): FormattedLength {
        if (!mm.isFinite() || mm <= 0.0) return FormattedLength("0", "m")
        return when {
            mm < 1_000.0 -> {
                val cm = mm / 10.0
                val num = if (cm < 10.0) "%.1f".format(Locale.US, cm) else "%.0f".format(Locale.US, cm)
                FormattedLength(num, "cm")
            }
            mm < 1_000_000.0 -> {
                val m = mm / 1_000.0
                val num = if (m < 100.0) "%.1f".format(Locale.US, m) else "%.0f".format(Locale.US, m)
                FormattedLength(num, "m")
            }
            else -> {
                val km = mm / 1_000_000.0
                val num = if (km < 10.0) "%.2f".format(Locale.US, km) else "%.1f".format(Locale.US, km)
                FormattedLength(num, "km")
            }
        }
    }

    fun formatPenCount(count: Double): String {
        if (!count.isFinite() || count <= 0.0) return "0"
        return when {
            count < 0.01 -> "%.3f".format(Locale.US, count)
            count < 10.0 -> "%.2f".format(Locale.US, count)
            else -> "%.1f".format(Locale.US, count)
        }
    }

    fun formatMetersCompact(meters: Double): String {
        if (!meters.isFinite() || meters <= 0.0) return "0 m"
        return if (meters >= 1000.0) {
            "%.1f km".format(Locale.US, meters / 1000.0)
        } else {
            "%.0f m".format(Locale.US, meters)
        }
    }
}
