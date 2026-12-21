package com.xnotes.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.xnotes.R
import com.xnotes.core.stats.PenEquivalence
import com.xnotes.core.stats.PenReference
import com.xnotes.core.stats.RecapPeriod
import com.xnotes.core.stats.RecapSeries
import com.xnotes.core.stats.WritingStatsFormat
import com.xnotes.core.stats.WritingStatsQuery
import com.xnotes.ui.glass.GlassSides
import com.xnotes.ui.glass.LocalOnGlass
import com.xnotes.ui.glass.glass
import com.xnotes.ui.glass.glassHere
import com.xnotes.ui.icons.XnotesIcons
import com.xnotes.ui.theme.LocalPalette
import com.xnotes.ui.theme.toComposeColor
import kotlinx.coroutines.launch
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.YearMonth
import java.time.temporal.TemporalAdjusters
import java.util.Locale
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Apple Health-inspired handwriting distance recap modal situated above the Recent view.
 * Pulled down from the top of Recent; supports the app's native Liquid Glass backdrop & slabs.
 */
@Composable
fun WritingRecapScreen(
    editor: Editor,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    BackHandler(onBack = onClose)
    val palette = LocalPalette.current
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    val glassy = glassHere()
    val statsVersion = editor.writingStats.version
    val snapshot = remember(statsVersion) { editor.writingStats.snapshot() }
    val today = remember { LocalDate.now() }

    var period by remember { mutableStateOf(RecapPeriod.WEEK) }
    var anchorDate by remember { mutableStateOf(today) }
    var penRef by remember { mutableStateOf(PenReference.XIAOMI_GIANT) }
    var selectedBarIndex by remember(period, anchorDate) { mutableStateOf<Int?>(null) }

    val weekLabels = listOf(
        stringResource(R.string.recap_wd_mon),
        stringResource(R.string.recap_wd_tue),
        stringResource(R.string.recap_wd_wed),
        stringResource(R.string.recap_wd_thu),
        stringResource(R.string.recap_wd_fri),
        stringResource(R.string.recap_wd_sat),
        stringResource(R.string.recap_wd_sun),
    )
    val monthLabels = (1..12).map { stringResource(R.string.recap_month_short, it) }

    val series = remember(snapshot, period, anchorDate, today, weekLabels, monthLabels) {
        WritingStatsQuery.buildSeries(snapshot, period, anchorDate, today, weekLabels, monthLabels)
    }
    val equivalence = remember(series.totalMm, penRef) {
        PenEquivalence.calculate(series.totalMm, penRef)
    }

    // Spatial pull-up dismissal on the bottom grab handle (Recap sits above Recent).
    val dismissOffset = remember { Animatable(0f) }
    val dismissThresholdPx = with(density) { 88.dp.toPx() }
    val backdropFrame = if (glassy) {
        Modifier.glass(
            RectangleShape,
            sheet = true,
            sides = GlassSides(left = false, top = false, right = false, bottom = false),
            lifted = false,
        )
    } else {
        Modifier.background(palette.desk.toComposeColor())
    }

    Box(
        modifier
            .fillMaxSize()
            .graphicsLayer {
                translationY = dismissOffset.value
                alpha = (1f - ((-dismissOffset.value) / (dismissThresholdPx * 2.6f))).coerceIn(0.6f, 1f)
            }
            .then(backdropFrame)
            .pointerInput(Unit) {
                // Consume background taps so clicks never leak into the Recent screen underneath.
                detectTapGestures { }
            },
        contentAlignment = Alignment.TopCenter,
    ) {
        CompositionLocalProvider(LocalOnGlass provides glassy) {
            Column(
                Modifier
                    .fillMaxSize()
                    .widthIn(max = 700.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                // Navigation header.
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(start = 20.dp, end = 20.dp, top = 12.dp, bottom = 4.dp)
                        .height(48.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    val closeModifier = if (glassy) {
                        Modifier
                            .size(40.dp)
                            .glass(CircleShape, sheet = false, lifted = true)
                            .clip(CircleShape)
                    } else {
                        Modifier
                            .size(40.dp)
                            .clip(CircleShape)
                            .background(palette.surface.toComposeColor())
                            .then(
                                if (!palette.isDark) Modifier.border(1.dp, palette.border.toComposeColor(), CircleShape)
                                else Modifier,
                            )
                    }
                    Box(
                        closeModifier.clickable(role = Role.Button, onClick = onClose),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            XnotesIcons.close,
                            contentDescription = stringResource(R.string.close_recap),
                            tint = palette.text.toComposeColor(),
                            modifier = Modifier.size(18.dp),
                        )
                    }
                    Spacer(Modifier.width(12.dp))
                    Text(
                        stringResource(R.string.writing_recap_title),
                        color = palette.text.toComposeColor(),
                        fontSize = 18.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.weight(1f),
                    )
                    AnimatedVisibility(
                        visible = series.canStepForward && period != RecapPeriod.TOTAL,
                        enter = fadeIn(tween(160, easing = EaseSmoothOut)) + scaleIn(tween(180, easing = EaseEmphasizedDecelerate), initialScale = 0.92f),
                        exit = fadeOut(tween(120, easing = EaseEmphasizedAccelerate)) + scaleOut(tween(120, easing = EaseEmphasizedAccelerate), targetScale = 0.92f),
                    ) {
                        Text(
                            stringResource(R.string.recap_today),
                            color = palette.accent.toComposeColor(),
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier
                                .clip(CircleShape)
                                .background(palette.accent.toComposeColor().copy(alpha = 0.14f))
                                .clickable(role = Role.Button) { anchorDate = today }
                                .padding(horizontal = 12.dp, vertical = 6.dp),
                        )
                    }
                }

                Column(
                    Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                        .padding(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 18.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    // Segmented period switcher with sliding eased pill (or glass bead on Liquid Glass).
                    val periodOptions = listOf(
                        stringResource(R.string.recap_period_day),
                        stringResource(R.string.recap_period_week),
                        stringResource(R.string.recap_period_month),
                        stringResource(R.string.recap_period_total),
                    )
                    PanelSegmented(
                        options = periodOptions,
                        selected = period.ordinal,
                        onSelect = { idx ->
                            val next = RecapPeriod.entries[idx]
                            if (next != period) {
                                period = next
                                if (next == RecapPeriod.TOTAL) anchorDate = today
                            }
                        },
                        height = 36.dp,
                        sunken = false,
                    )

                    // Primary Apple Health-style chart surface.
                    RecapChartCard(
                        series = series,
                        selectedBarIndex = selectedBarIndex,
                        onSelectBar = { selectedBarIndex = it },
                        onStep = { dir ->
                            anchorDate = stepAnchor(period, anchorDate, dir, today)
                        },
                    )

                    // Skeuomorphic pen equivalence surface (Xiaomi Giant Pen vs shrinking Wooden Pencil).
                    PenEquivalenceCard(
                        equivalence = equivalence,
                        selected = penRef,
                        onSelect = { penRef = it },
                    )

                    // 3-column summary highlight strip.
                    RecapSummaryStrip(series = series)
                }

                // Bottom pull-up grab handle (swiping upward tucks Recap back above Recent).
                Box(
                    Modifier
                        .fillMaxWidth()
                        .height(30.dp)
                        .pointerInput(Unit) {
                            detectVerticalDragGestures(
                                onDragEnd = {
                                    if (-dismissOffset.value >= dismissThresholdPx) {
                                        onClose()
                                    } else {
                                        scope.launch {
                                            dismissOffset.animateTo(0f, tween(200, easing = EaseEmphasizedDecelerate))
                                        }
                                    }
                                },
                                onDragCancel = {
                                    scope.launch {
                                        dismissOffset.animateTo(0f, tween(200, easing = EaseEmphasizedDecelerate))
                                    }
                                },
                                onVerticalDrag = { _, dragAmount ->
                                    val next = (dismissOffset.value + dragAmount).coerceAtMost(0f)
                                    scope.launch { dismissOffset.snapTo(next) }
                                },
                            )
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Box(
                        Modifier
                            .size(width = 40.dp, height = 4.dp)
                            .clip(CircleShape)
                            .background(palette.textDim.toComposeColor().copy(alpha = 0.34f)),
                    )
                }
            }
        }
    }
}

private fun stepAnchor(period: RecapPeriod, anchor: LocalDate, dir: Int, today: LocalDate): LocalDate {
    val candidate = when (period) {
        RecapPeriod.DAY -> anchor.plusDays(dir.toLong())
        RecapPeriod.WEEK -> anchor.plusWeeks(dir.toLong())
        RecapPeriod.MONTH -> anchor.plusMonths(dir.toLong())
        RecapPeriod.TOTAL -> today
    }
    return if (candidate.isAfter(today)) today else candidate
}

@Composable
private fun Modifier.recapSurface(): Modifier {
    val palette = LocalPalette.current
    val shape = RoundedCornerShape(20.dp)
    if (glassHere()) {
        val wash = if (palette.isDark) Color.White.copy(alpha = 0.03f) else Color.White.copy(alpha = 0.18f)
        return this
            .fillMaxWidth()
            .glass(shape, sheet = true, lifted = true)
            .clip(shape)
            .background(wash)
    }
    return this
        .fillMaxWidth()
        .clip(shape)
        .background(palette.surface.toComposeColor())
        .then(if (!palette.isDark) Modifier.border(1.dp, palette.border.toComposeColor(), shape) else Modifier)
}

@Composable
private fun RecapChartCard(
    series: RecapSeries,
    selectedBarIndex: Int?,
    onSelectBar: (Int?) -> Unit,
    onStep: (Int) -> Unit,
) {
    val palette = LocalPalette.current
    val activeBar = selectedBarIndex?.let { series.bars.getOrNull(it) }
    val displayMm = activeBar?.lengthMm ?: series.totalMm
    val formatted = remember(displayMm) { WritingStatsFormat.formatLength(displayMm) }
    val readoutLabel = activeBar?.detailLabel ?: when (series.period) {
        RecapPeriod.DAY -> stringResource(R.string.recap_day_total)
        RecapPeriod.WEEK -> stringResource(R.string.recap_week_total)
        RecapPeriod.MONTH -> stringResource(R.string.recap_month_total)
        RecapPeriod.TOTAL -> stringResource(R.string.recap_total_label)
    }
    val rangeLabel = formatRangeLabel(series)

    Column(Modifier.recapSurface().padding(horizontal = 20.dp, vertical = 18.dp)) {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.Top,
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    readoutLabel,
                    color = palette.textDim.toComposeColor(),
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                )
                Spacer(Modifier.height(2.dp))
                Row {
                    Text(
                        formatted.number,
                        color = palette.text.toComposeColor(),
                        fontSize = 38.sp,
                        fontWeight = FontWeight.SemiBold,
                        style = tabularStyle(),
                        maxLines = 1,
                        modifier = Modifier.alignByBaseline(),
                    )
                    Spacer(Modifier.width(5.dp))
                    Text(
                        formatted.unit,
                        color = palette.textDim.toComposeColor(),
                        fontSize = 17.sp,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier.alignByBaseline(),
                    )
                }
                Spacer(Modifier.height(2.dp))
                val sub = if (activeBar != null) {
                    stringResource(R.string.recap_bar_strokes, activeBar.strokes)
                } else {
                    rangeLabel
                }
                Text(
                    sub,
                    color = palette.textDim.toComposeColor(),
                    fontSize = 13.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (series.period != RecapPeriod.TOTAL) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.padding(top = 8.dp),
                ) {
                    StepperButton(
                        icon = XnotesIcons.prev,
                        label = stringResource(R.string.recap_prev_period),
                        enabled = true,
                        onClick = { onStep(-1) },
                    )
                    StepperButton(
                        icon = XnotesIcons.next,
                        label = stringResource(R.string.recap_next_period),
                        enabled = series.canStepForward,
                        onClick = { onStep(1) },
                    )
                }
            }
        }

        Spacer(Modifier.height(20.dp))

        RecapBarChart(
            series = series,
            selectedIndex = selectedBarIndex,
            onSelectIndex = onSelectBar,
        )

        if (series.totalMm <= 0.0) {
            Spacer(Modifier.height(8.dp))
            Text(
                stringResource(R.string.recap_empty_period),
                color = palette.textDim.toComposeColor().copy(alpha = 0.85f),
                fontSize = 12.sp,
                modifier = Modifier.fillMaxWidth(),
                textAlign = TextAlign.Center,
            )
        }
    }
}

@Composable
private fun StepperButton(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    val palette = LocalPalette.current
    Box(
        Modifier
            .size(36.dp)
            .clip(CircleShape)
            .background(panelColors().raised.copy(alpha = if (enabled) 1f else 0.45f))
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            icon,
            contentDescription = label,
            tint = (if (enabled) palette.text else palette.disabled).toComposeColor(),
            modifier = Modifier.size(16.dp),
        )
    }
}

@Composable
private fun RecapBarChart(
    series: RecapSeries,
    selectedIndex: Int?,
    onSelectIndex: (Int?) -> Unit,
) {
    val palette = LocalPalette.current
    val haptic = LocalHapticFeedback.current
    val progress = remember(series.period, series.anchorDate, series.totalMm) { Animatable(0f) }
    LaunchedEffect(series.period, series.anchorDate, series.totalMm) {
        progress.snapTo(0f)
        progress.animateTo(1f, tween(340, easing = EaseEmphasizedDecelerate))
    }

    val bars = series.bars
    val maxRaw = max(bars.maxOfOrNull { it.lengthMm } ?: 0.0, series.averageMm)
    val chartMaxMm = remember(maxRaw) { niceScaleMaxMm(maxRaw) }
    val midLabel = remember(chartMaxMm) { WritingStatsFormat.formatLength(chartMaxMm / 2.0) }
    val maxLabel = remember(chartMaxMm) { WritingStatsFormat.formatLength(chartMaxMm) }
    val showAvg = series.period != RecapPeriod.TOTAL && series.averageMm > 0.0 && maxRaw > 0.0
    val accent = palette.accent.toComposeColor()
    val gridColor = palette.border.toComposeColor().copy(alpha = if (palette.isDark) 0.55f else 0.85f)
    val avgColor = palette.accent.toComposeColor().copy(alpha = 0.65f)
    val dimText = palette.textDim.toComposeColor()
    val avgText = stringResource(R.string.recap_average)

    var chartWidthPx by remember { mutableStateOf(1f) }
    var lastHapticIdx by remember { mutableIntStateOf(-1) }

    fun indexAtX(x: Float): Int? {
        if (bars.isEmpty() || chartWidthPx <= 0f) return null
        val step = chartWidthPx / bars.size
        return (x / step).toInt().coerceIn(0, bars.lastIndex)
    }

    Column(Modifier.fillMaxWidth()) {
        Row(
            Modifier.fillMaxWidth().height(180.dp),
            verticalAlignment = Alignment.Bottom,
        ) {
            Box(
                Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .pointerInput(bars) {
                        detectTapGestures { pos ->
                            chartWidthPx = size.width.toFloat()
                            val hit = indexAtX(pos.x)
                            if (hit != null) {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                onSelectIndex(if (selectedIndex == hit) null else hit)
                            }
                        }
                    }
                    .pointerInput(bars) {
                        detectHorizontalDragGestures(
                            onDragStart = { pos ->
                                chartWidthPx = size.width.toFloat()
                                val hit = indexAtX(pos.x)
                                lastHapticIdx = hit ?: -1
                                onSelectIndex(hit)
                            },
                            onDragEnd = { lastHapticIdx = -1 },
                            onDragCancel = { lastHapticIdx = -1 },
                            onHorizontalDrag = { change, _ ->
                                change.consume()
                                chartWidthPx = size.width.toFloat()
                                val hit = indexAtX(change.position.x)
                                if (hit != null && hit != lastHapticIdx) {
                                    lastHapticIdx = hit
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    onSelectIndex(hit)
                                }
                            },
                        )
                    },
            ) {
                Canvas(Modifier.fillMaxSize()) {
                    chartWidthPx = size.width
                    val topPad = 10.dp.toPx()
                    val plotH = size.height - topPad
                    val dashGrid = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 4.dp.toPx()))
                    val dashAvg = PathEffect.dashPathEffect(floatArrayOf(5.dp.toPx(), 4.dp.toPx()))

                    // Horizontal dashed guidelines (max, mid, baseline).
                    drawLine(gridColor, Offset(0f, topPad), Offset(size.width, topPad), strokeWidth = 1.dp.toPx(), pathEffect = dashGrid)
                    drawLine(gridColor, Offset(0f, topPad + plotH * 0.5f), Offset(size.width, topPad + plotH * 0.5f), strokeWidth = 1.dp.toPx(), pathEffect = dashGrid)
                    drawLine(gridColor, Offset(0f, size.height), Offset(size.width, size.height), strokeWidth = 1.dp.toPx())

                    val count = bars.size.coerceAtLeast(1)
                    val slotW = size.width / count
                    val gapRatio = when {
                        count <= 7 -> 0.42f
                        count <= 12 -> 0.36f
                        count <= 24 -> 0.30f
                        else -> 0.28f
                    }
                    val barW = (slotW * (1f - gapRatio)).coerceAtLeast(3.dp.toPx()).coerceAtMost(28.dp.toPx())
                    val radius = (barW / 2f).coerceAtMost(6.dp.toPx())
                    val anim = progress.value

                    // Vertical scrub hairline behind the active bar.
                    if (selectedIndex != null && selectedIndex in bars.indices) {
                        val cx = selectedIndex * slotW + slotW / 2f
                        drawLine(
                            accent.copy(alpha = 0.28f),
                            Offset(cx, topPad),
                            Offset(cx, size.height),
                            strokeWidth = 1.5.dp.toPx(),
                        )
                    }

                    bars.forEachIndexed { idx, bar ->
                        val ratio = if (chartMaxMm > 0.0 && bar.lengthMm > 0.0) {
                            (bar.lengthMm / chartMaxMm).toFloat().coerceIn(0f, 1f)
                        } else {
                            0f
                        }
                        val barH = (plotH * ratio * anim).let { h ->
                            if (bar.lengthMm > 0.0) max(h, 3.dp.toPx() * anim) else 0f
                        }
                        if (barH <= 0.1f) return@forEachIndexed
                        val left = idx * slotW + (slotW - barW) / 2f
                        val top = size.height - barH
                        val barColor = when {
                            selectedIndex == null -> accent
                            selectedIndex == idx -> accent
                            else -> accent.copy(alpha = 0.26f)
                        }
                        val path = Path().apply {
                            addRoundRect(
                                RoundRect(
                                    rect = Rect(left, top, left + barW, size.height),
                                    topLeft = CornerRadius(radius, radius),
                                    topRight = CornerRadius(radius, radius),
                                    bottomLeft = CornerRadius.Zero,
                                    bottomRight = CornerRadius.Zero,
                                ),
                            )
                        }
                        drawPath(path, color = barColor)
                    }

                    // Average dashed overlay line.
                    if (showAvg && chartMaxMm > 0.0) {
                        val avgRatio = (series.averageMm / chartMaxMm).toFloat().coerceIn(0f, 1f)
                        val avgY = size.height - plotH * avgRatio * anim
                        drawLine(
                            avgColor,
                            Offset(0f, avgY),
                            Offset(size.width, avgY),
                            strokeWidth = 1.5.dp.toPx(),
                            pathEffect = dashAvg,
                        )
                    }
                }
            }

            // Right-aligned tabular y-axis labels.
            Column(
                Modifier.width(50.dp).fillMaxHeight().padding(start = 8.dp, top = 2.dp),
                verticalArrangement = Arrangement.SpaceBetween,
                horizontalAlignment = Alignment.End,
            ) {
                Text("${maxLabel.number}${maxLabel.unit}", color = dimText, fontSize = 10.sp, style = tabularStyle(), maxLines = 1)
                Text("${midLabel.number}${midLabel.unit}", color = dimText, fontSize = 10.sp, style = tabularStyle(), maxLines = 1)
                Text("0", color = dimText, fontSize = 10.sp, style = tabularStyle(), maxLines = 1)
            }
        }

        Spacer(Modifier.height(6.dp))

        // Bottom x-axis tick labels.
        Row(
            Modifier.fillMaxWidth().padding(end = 50.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            val ticks = axisTicks(series)
            ticks.forEach { label ->
                Text(
                    label,
                    color = dimText,
                    fontSize = 10.sp,
                    style = tabularStyle(),
                    maxLines = 1,
                )
            }
        }

        if (showAvg) {
            val avgFmt = WritingStatsFormat.formatLength(series.averageMm)
            Spacer(Modifier.height(10.dp))
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Box(
                    Modifier
                        .width(14.dp)
                        .height(2.dp)
                        .background(avgColor, CircleShape),
                )
                Text(
                    "$avgText ${avgFmt.number} ${avgFmt.unit}",
                    color = dimText,
                    fontSize = 11.sp,
                    style = tabularStyle(),
                )
            }
        }
    }
}

private fun axisTicks(series: RecapSeries): List<String> = when (series.period) {
    RecapPeriod.DAY -> listOf("00", "06", "12", "18", "24")
    RecapPeriod.WEEK -> series.bars.map { it.axisLabel }
    RecapPeriod.MONTH -> {
        val last = series.bars.size
        listOf("1", "8", "15", "22", "$last")
    }
    RecapPeriod.TOTAL -> {
        val bars = series.bars
        listOf(0, 3, 6, 9, 11).mapNotNull { bars.getOrNull(it)?.axisLabel }
    }
}

/** Round [rawMax] up to a tidy chart ceiling in millimeters. */
private fun niceScaleMaxMm(rawMax: Double): Double {
    if (!rawMax.isFinite() || rawMax <= 0.0) return 10_000.0 // 10 m default baseline
    val niceSteps = doubleArrayOf(1.0, 1.5, 2.0, 2.5, 4.0, 5.0, 6.0, 8.0, 10.0)
    var pow = 1.0
    while (pow * 10.0 < rawMax) pow *= 10.0
    while (pow > rawMax && pow > 10.0) pow /= 10.0
    for (s in niceSteps) {
        val cand = s * pow
        if (cand >= rawMax * 1.12) return cand
    }
    return ceil(rawMax / pow) * pow
}

@Composable
private fun PenEquivalenceCard(
    equivalence: PenEquivalence,
    selected: PenReference,
    onSelect: (PenReference) -> Unit,
) {
    val palette = LocalPalette.current
    val animRemaining by animateFloatAsState(
        equivalence.remainingFraction.toFloat(),
        tween(440, easing = EaseEmphasizedDecelerate),
        label = "penRemaining",
    )

    Column(
        Modifier.recapSurface().padding(horizontal = 20.dp, vertical = 18.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                stringResource(R.string.recap_equivalent_title),
                color = palette.text.toComposeColor(),
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f),
            )
            Box(Modifier.widthIn(min = 184.dp, max = 224.dp)) {
                PanelSegmented(
                    options = listOf(
                        stringResource(R.string.recap_pen_xiaomi),
                        stringResource(R.string.recap_pen_pencil),
                    ),
                    selected = if (selected == PenReference.XIAOMI_GIANT) 0 else 1,
                    onSelect = { onSelect(if (it == 0) PenReference.XIAOMI_GIANT else PenReference.PENCIL) },
                    height = 30.dp,
                )
            }
        }

        AnimatedContent(
            targetState = selected,
            transitionSpec = {
                val dir = if (targetState.ordinal >= initialState.ordinal) 1 else -1
                (slideInHorizontally(tween(220, easing = EaseEmphasizedStandard)) { dir * it / 8 } + fadeIn(tween(180, easing = EaseSmoothOut))) togetherWith
                    (slideOutHorizontally(tween(160, easing = EaseEmphasizedAccelerate)) { -dir * it / 8 } + fadeOut(tween(110, easing = EaseEmphasizedAccelerate)))
            },
            label = "penReference",
        ) { ref ->
            val eq = remember(equivalence.totalMeters, ref) {
                PenEquivalence.calculate(equivalence.totalMeters * 1000.0, ref)
            }
            val countText = WritingStatsFormat.formatPenCount(eq.count)
            val penName = stringResource(if (ref == PenReference.XIAOMI_GIANT) R.string.recap_pen_xiaomi else R.string.recap_pen_pencil)
            val specText = stringResource(if (ref == PenReference.XIAOMI_GIANT) R.string.recap_pen_xiaomi_spec else R.string.recap_pen_pencil_spec)
            val remainPct = (eq.remainingFraction * 100.0).roundToInt().coerceIn(0, 100)
            val usedPct = (100 - remainPct).coerceIn(0, 100)
            val remainFmt = WritingStatsFormat.formatMetersCompact(eq.remainingMeters)

            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(Modifier.fillMaxWidth()) {
                    Text(
                        countText,
                        color = palette.text.toComposeColor(),
                        fontSize = 36.sp,
                        fontWeight = FontWeight.SemiBold,
                        style = tabularStyle(),
                        modifier = Modifier.alignByBaseline(),
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        stringResource(R.string.recap_pen_unit, penName),
                        color = palette.textDim.toComposeColor(),
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier.alignByBaseline(),
                    )
                    Spacer(Modifier.weight(1f))
                    Text(
                        specText,
                        color = palette.textDim.toComposeColor().copy(alpha = 0.85f),
                        fontSize = 11.sp,
                        style = tabularStyle(),
                        modifier = Modifier.alignByBaseline(),
                    )
                }

                // Skeuomorphic pen gauge: remaining ink in frosted Xiaomi barrel, or physically shrinking pencil.
                PenGaugeCanvas(
                    reference = ref,
                    remainingFraction = animRemaining,
                    modifier = Modifier.fillMaxWidth().height(62.dp),
                )

                val progressText = when {
                    ref == PenReference.XIAOMI_GIANT && eq.totalMeters <= 0.0 ->
                        stringResource(R.string.recap_xiaomi_empty_hint)
                    ref == PenReference.XIAOMI_GIANT && eq.wholePens > 0 ->
                        stringResource(R.string.recap_xiaomi_progress_whole, eq.wholePens, remainPct, remainFmt)
                    ref == PenReference.XIAOMI_GIANT ->
                        stringResource(R.string.recap_xiaomi_progress_first, remainPct, usedPct, remainFmt)
                    eq.totalMeters <= 0.0 ->
                        stringResource(R.string.recap_pencil_empty_hint)
                    eq.wholePens > 0 ->
                        stringResource(R.string.recap_pencil_progress_whole, eq.wholePens, remainPct, remainFmt)
                    else ->
                        stringResource(R.string.recap_pencil_progress_first, remainPct, usedPct, remainFmt)
                }
                val bonusText = when {
                    eq.totalMeters <= 0.0 -> null
                    ref == PenReference.XIAOMI_GIANT -> {
                        val chars = (eq.count * ref.charsPerPen).roundToInt()
                        stringResource(R.string.recap_xiaomi_chars, "%,d".format(Locale.US, chars))
                    }
                    else -> {
                        val laps = eq.totalMeters / 400.0
                        stringResource(R.string.recap_pencil_track, "%.1f".format(Locale.US, laps))
                    }
                }
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        progressText,
                        color = palette.text.toComposeColor().copy(alpha = 0.88f),
                        fontSize = 13.sp,
                        style = tabularStyle(),
                    )
                    if (bonusText != null) {
                        Text(
                            bonusText,
                            color = palette.textDim.toComposeColor(),
                            fontSize = 12.sp,
                            style = tabularStyle(),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun PenGaugeCanvas(
    reference: PenReference,
    remainingFraction: Float,
    modifier: Modifier = Modifier,
) {
    val palette = LocalPalette.current
    val dark = palette.isDark
    val clamped = remainingFraction.coerceIn(0f, 1f)
    val rimStroke = if (dark) Color.White.copy(alpha = 0.24f) else Color(0xFF4B5568).copy(alpha = 0.34f)
    val shadowCol = Color.Black.copy(alpha = if (dark) 0.42f else 0.14f)

    Canvas(modifier) {
        val w = size.width
        val h = size.height
        val cy = h * 0.50f

        if (reference == PenReference.XIAOMI_GIANT) {
            // Bare uncapped Xiaomi Giant Pen matching the real product anatomy (tip left -> tail right).
            val bodyH = (h * 0.42f).coerceIn(22.dp.toPx(), 26.dp.toPx())
            val top = cy - bodyH / 2f
            val bot = cy + bodyH / 2f
            val wallInset = 2.4.dp.toPx()

            val tipX = 8.dp.toPx()
            val silverEndX = 13.5.dp.toPx()
            val collarEndX = 20.dp.toPx()
            val coneEndX = 42.dp.toPx()

            val barrelLeft = coneEndX
            val barrelRight = w - 20.dp.toPx()
            val nubEndX = w - 8.dp.toPx()
            val plugLeft = barrelRight - 28.dp.toPx()
            val chamberW = (plugLeft - barrelLeft).coerceAtLeast(24.dp.toPx())
            val greaseW = 34.dp.toPx().coerceAtMost(chamberW * 0.22f)
            val inkMaxW = (chamberW - greaseW).coerceAtLeast(10.dp.toPx())
            val inkW = inkMaxW * clamped

            // Soft ground shadow directly beneath the pen.
            drawRoundRect(
                color = shadowCol,
                topLeft = Offset(coneEndX - 4.dp.toPx(), bot + 4.dp.toPx()),
                size = Size((nubEndX - coneEndX + 2.dp.toPx()).coerceAtLeast(0f), 4.5.dp.toPx()),
                cornerRadius = CornerRadius(3.dp.toPx()),
            )

            // 1. Fine polished silver stainless bullet tip.
            val silverBrush = Brush.verticalGradient(
                0f to Color(0xFF8C929C),
                0.30f to Color(0xFFF2F5F9),
                0.56f to Color(0xFFBFC6D2),
                1f to Color(0xFF565D68),
                startY = cy - 3.dp.toPx(),
                endY = cy + 3.dp.toPx(),
            )
            val silverTip = Path().apply {
                moveTo(tipX, cy - 0.6.dp.toPx())
                lineTo(silverEndX, cy - 2.6.dp.toPx())
                lineTo(silverEndX, cy + 2.6.dp.toPx())
                lineTo(tipX, cy + 0.6.dp.toPx())
                close()
            }
            drawPath(silverTip, silverBrush)
            drawCircle(Color(0xFF343A44), radius = 1.1.dp.toPx(), center = Offset(tipX + 0.4.dp.toPx(), cy))
            drawCircle(Color.White.copy(alpha = 0.85f), radius = 0.45.dp.toPx(), center = Offset(tipX + 0.2.dp.toPx(), cy - 0.35.dp.toPx()))

            // 2. Short matte charcoal-black nose tip collar.
            val blackCollarBrush = Brush.verticalGradient(
                0f to Color(0xFF454A54),
                0.32f to Color(0xFF23272F),
                0.76f to Color(0xFF14171C),
                1f to Color(0xFF0E1014),
                startY = cy - 4.dp.toPx(),
                endY = cy + 4.dp.toPx(),
            )
            val collarPath = Path().apply {
                moveTo(silverEndX, cy - 2.7.dp.toPx())
                lineTo(collarEndX, cy - 4.4.dp.toPx())
                lineTo(collarEndX, cy + 4.4.dp.toPx())
                lineTo(silverEndX, cy + 2.7.dp.toPx())
                close()
            }
            drawPath(collarPath, blackCollarBrush)

            // 3. Stepped smoky dark-translucent tapered front cone (narrower than barrel).
            val coneBaseHalfH = bodyH * 0.38f
            val coneBrush = Brush.verticalGradient(
                0f to Color(0xFF626873),
                0.28f to Color(0xFF9AA1AC),
                0.56f to Color(0xFF565C66),
                1f to Color(0xFF32363E),
                startY = cy - coneBaseHalfH,
                endY = cy + coneBaseHalfH,
            )
            val conePath = Path().apply {
                moveTo(collarEndX, cy - 4.5.dp.toPx())
                lineTo(coneEndX - 3.dp.toPx(), cy - coneBaseHalfH)
                lineTo(coneEndX, cy - coneBaseHalfH)
                lineTo(coneEndX, cy + coneBaseHalfH)
                lineTo(coneEndX - 3.dp.toPx(), cy + coneBaseHalfH)
                lineTo(collarEndX, cy + 4.5.dp.toPx())
                close()
            }
            drawPath(conePath, coneBrush)
            // Internal dark capillary feed line visible through the smoky cone.
            drawLine(
                color = if (clamped > 0.005f) Color(0xFF1A1D24).copy(alpha = 0.72f) else Color(0xFF2D323B).copy(alpha = 0.35f),
                start = Offset(collarEndX + 2.dp.toPx(), cy),
                end = Offset(coneEndX, cy),
                strokeWidth = 3.2.dp.toPx(),
                cap = StrokeCap.Round,
            )
            // Crisp dark step ring where the front cone meets the main straight barrel.
            drawLine(
                color = Color(0xFF23272F).copy(alpha = 0.65f),
                start = Offset(coneEndX - 3.dp.toPx(), cy - coneBaseHalfH),
                end = Offset(coneEndX - 3.dp.toPx(), cy + coneBaseHalfH),
                strokeWidth = 1.dp.toPx(),
            )
            drawPath(conePath, rimStroke.copy(alpha = 0.55f), style = Stroke(width = 0.9.dp.toPx(), join = StrokeJoin.Round))

            // 4. Straight uniform frosted matte cylindrical barrel encasing ink + sealing oil + tail plug.
            val barrelRect = Rect(barrelLeft, top, barrelRight, bot)
            val barrelPath = Path().apply {
                addRoundRect(
                    RoundRect(
                        rect = barrelRect,
                        topLeft = CornerRadius(1.5.dp.toPx()),
                        bottomLeft = CornerRadius(1.5.dp.toPx()),
                        topRight = CornerRadius(1.5.dp.toPx()),
                        bottomRight = CornerRadius(1.5.dp.toPx()),
                    ),
                )
            }
            val frostedShell = Brush.verticalGradient(
                0f to (if (dark) Color(0xFF3E4554).copy(alpha = 0.72f) else Color(0xFFE3E7EE)),
                0.28f to (if (dark) Color(0xFF5D6678).copy(alpha = 0.68f) else Color(0xFFF3F6FA)),
                0.68f to (if (dark) Color(0xFF313744).copy(alpha = 0.76f) else Color(0xFFD8DEE8)),
                1f to (if (dark) Color(0xFF212630).copy(alpha = 0.80f) else Color(0xFFC7CFD9)),
                startY = top,
                endY = bot,
            )
            drawPath(barrelPath, frostedShell)

            clipPath(barrelPath) {
                val innerTop = top + wallInset
                val innerH = bodyH - wallInset * 2f
                val innerBot = bot - wallInset

                // Empty cavity background behind the sliding sealing oil.
                val emptyCavityBrush = Brush.verticalGradient(
                    0f to (if (dark) Color(0xFF2B303B).copy(alpha = 0.55f) else Color(0xFFDCE1E9)),
                    0.35f to (if (dark) Color(0xFF3C4352).copy(alpha = 0.45f) else Color(0xFFEAEEF4)),
                    1f to (if (dark) Color(0xFF22262F).copy(alpha = 0.60f) else Color(0xFFCFD6E2)),
                    startY = innerTop,
                    endY = innerBot,
                )
                drawRect(emptyCavityBrush, Offset(barrelLeft, innerTop), Size(chamberW, innerH))

                // 4a. Velvety matte charcoal-grey ink column diffused through thick frosted plastic.
                if (inkW > 0.5f) {
                    val inkBrush = Brush.verticalGradient(
                        0f to Color(0xFF3C4047),
                        0.32f to Color(0xFF5F646D),
                        0.68f to Color(0xFF3A3E45),
                        1f to Color(0xFF2E3138),
                        startY = innerTop,
                        endY = innerBot,
                    )
                    drawRect(inkBrush, Offset(barrelLeft, innerTop), Size(inkW, innerH))
                }

                // 4b. Pure cool white-transparent sealing oil (封墨油) sliding directly behind the ink.
                val greaseLeft = barrelLeft + inkW
                val greaseRight = (greaseLeft + greaseW).coerceAtMost(plugLeft)
                val actualGreaseW = (greaseRight - greaseLeft).coerceAtLeast(0f)
                if (actualGreaseW > 1f) {
                    val greaseBrush = Brush.verticalGradient(
                        0f to (if (dark) Color(0xFFE6ECF5).copy(alpha = 0.52f) else Color(0xFFF3F6FA).copy(alpha = 0.90f)),
                        0.32f to (if (dark) Color(0xFFFFFFFF).copy(alpha = 0.68f) else Color(0xFFFFFFFF).copy(alpha = 0.96f)),
                        0.72f to (if (dark) Color(0xFFD6DEE9).copy(alpha = 0.48f) else Color(0xFFE9EEF5).copy(alpha = 0.88f)),
                        1f to (if (dark) Color(0xFFC2CBD8).copy(alpha = 0.42f) else Color(0xFFDCE2EC).copy(alpha = 0.84f)),
                        startY = innerTop,
                        endY = innerBot,
                    )
                    val greasePath = Path().apply {
                        addRoundRect(
                            RoundRect(
                                rect = Rect(greaseLeft, innerTop, greaseRight, innerBot),
                                topLeft = CornerRadius.Zero,
                                bottomLeft = CornerRadius.Zero,
                                topRight = CornerRadius(if (clamped < 0.995f) 4.5.dp.toPx() else 0f),
                                bottomRight = CornerRadius(if (clamped < 0.995f) 4.5.dp.toPx() else 0f),
                            ),
                        )
                    }
                    drawPath(greasePath, greaseBrush)
                    // Crisp front interface edge where dark ink meets white sealing oil.
                    drawLine(
                        color = if (dark) Color.White.copy(alpha = 0.40f) else Color(0xFF4F5766).copy(alpha = 0.30f),
                        start = Offset(greaseLeft, innerTop),
                        end = Offset(greaseLeft, innerBot),
                        strokeWidth = 0.9.dp.toPx(),
                    )
                    // Subtle contour around the translucent white gel oil so it reads clearly in both themes.
                    if (clamped < 0.995f) {
                        drawPath(
                            greasePath,
                            color = if (dark) Color.White.copy(alpha = 0.28f) else Color(0xFF8B95A8).copy(alpha = 0.34f),
                            style = Stroke(width = 0.8.dp.toPx()),
                        )
                    }
                }

                // 4c. Recessed matte charcoal-black tail plug encased inside the frosted outer barrel wall.
                val recessedPlugBrush = Brush.verticalGradient(
                    0f to Color(0xFF3E424B),
                    0.30f to Color(0xFF5A5F69),
                    0.72f to Color(0xFF282C33),
                    1f to Color(0xFF1A1D22),
                    startY = innerTop,
                    endY = innerBot,
                )
                drawRect(recessedPlugBrush, Offset(plugLeft, innerTop), Size(barrelRight - plugLeft, innerH))
                // Fine dark seal ring inside the sleeve at the plug's inner edge.
                drawLine(
                    color = Color.Black.copy(alpha = 0.32f),
                    start = Offset(plugLeft + 6.dp.toPx(), innerTop),
                    end = Offset(plugLeft + 6.dp.toPx(), innerBot),
                    strokeWidth = 1.dp.toPx(),
                )

                // Outer frosted cylindrical sheen across the entire straight barrel (including over the recessed plug).
                val sheenBrush = Brush.verticalGradient(
                    0f to Color.White.copy(alpha = if (dark) 0.14f else 0.42f),
                    0.26f to Color.White.copy(alpha = if (dark) 0.10f else 0.28f),
                    0.50f to Color.Transparent,
                    0.82f to Color.Black.copy(alpha = if (dark) 0.10f else 0.03f),
                    1f to Color.White.copy(alpha = if (dark) 0.08f else 0.20f),
                    startY = top,
                    endY = bot,
                )
                drawRect(sheenBrush, barrelRect.topLeft, barrelRect.size)
            }
            drawPath(barrelPath, rimStroke, style = Stroke(width = 1.dp.toPx()))

            // 5. Stepped narrower solid matte black end-cap nub protruding out the tail.
            val nubInset = wallInset + 1.5.dp.toPx()
            val nubBrush = Brush.verticalGradient(
                0f to Color(0xFF3C414A),
                0.32f to Color(0xFF20232A),
                0.76f to Color(0xFF121418),
                1f to Color(0xFF0B0C0F),
                startY = top + nubInset,
                endY = bot - nubInset,
            )
            val nubPath = Path().apply {
                addRoundRect(
                    RoundRect(
                        rect = Rect(barrelRight, top + nubInset, nubEndX, bot - nubInset),
                        topRight = CornerRadius(2.5.dp.toPx()),
                        bottomRight = CornerRadius(2.5.dp.toPx()),
                    ),
                )
            }
            drawPath(nubPath, nubBrush)
        } else {
            // Physically shrinking hexagonal wooden pencil anchored at the right eraser end.
            val bodyH = (h * 0.36f).coerceIn(20.dp.toPx(), 24.dp.toPx())
            val top = cy - bodyH / 2f
            val bot = cy + bodyH / 2f
            val fullLeft = 8.dp.toPx()
            val fullRight = w - 8.dp.toPx()
            val fullLen = (fullRight - fullLeft).coerceAtLeast(80.dp.toPx())
            val activeLen = fullLen * (0.24f + 0.76f * clamped)
            val tipX = fullRight - activeLen
            val coneLen = 36.dp.toPx().coerceAtMost(activeLen * 0.42f)
            val woodEnd = tipX + coneLen
            val eraserW = 20.dp.toPx()
            val ferruleW = 26.dp.toPx()
            val eraserEnd = fullRight
            val ferruleEnd = eraserEnd - eraserW
            val bodyEnd = (ferruleEnd - ferruleW).coerceAtLeast(woodEnd + 4.dp.toPx())

            // Ghost full-length dashed reference outline so wear-down length reads immediately.
            val dash = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 4.dp.toPx()))
            val ghostRect = Rect(fullLeft + 8.dp.toPx(), top, fullRight, bot)
            drawRoundRect(
                color = if (dark) Color.White.copy(alpha = 0.14f) else Color(0xFF5A6478).copy(alpha = 0.22f),
                topLeft = ghostRect.topLeft,
                size = ghostRect.size,
                cornerRadius = CornerRadius(4.dp.toPx()),
                style = Stroke(width = 1.dp.toPx(), pathEffect = dash),
            )
            // Subtle baseline ticks at 0%, 50%, 100%.
            val tickColor = if (dark) Color.White.copy(alpha = 0.18f) else Color(0xFF5A6478).copy(alpha = 0.28f)
            for (f in floatArrayOf(0f, 0.5f, 1f)) {
                val tx = fullLeft + fullLen * f
                drawLine(tickColor, Offset(tx, bot + 6.dp.toPx()), Offset(tx, bot + 10.dp.toPx()), strokeWidth = 1.dp.toPx())
            }

            // Soft ambient shadow beneath the remaining active pencil length.
            drawRoundRect(
                color = shadowCol,
                topLeft = Offset(tipX + 6.dp.toPx(), bot + 4.dp.toPx()),
                size = Size((eraserEnd - tipX - 6.dp.toPx()).coerceAtLeast(0f), 4.5.dp.toPx()),
                cornerRadius = CornerRadius(3.dp.toPx()),
            )

            // Raw cedar wood cone.
            val woodBrush = Brush.verticalGradient(
                0f to Color(0xFFF3DAC0),
                0.35f to Color(0xFFE3BC92),
                0.78f to Color(0xFFC59668),
                1f to Color(0xFF9F7046),
                startY = top,
                endY = bot,
            )
            val conePath = Path().apply {
                moveTo(tipX, cy)
                lineTo(woodEnd, top)
                lineTo(woodEnd, bot)
                close()
            }
            drawPath(conePath, woodBrush)

            // Metallic dark graphite lead tip.
            val leadEnd = tipX + coneLen * 0.34f
            val leadHalfH = (bodyH / 2f) * 0.34f
            val leadBrush = Brush.verticalGradient(
                0f to Color(0xFF5B616C),
                0.35f to Color(0xFF2D3138),
                1f to Color(0xFF14161A),
                startY = cy - leadHalfH,
                endY = cy + leadHalfH,
            )
            val leadPath = Path().apply {
                moveTo(tipX, cy)
                lineTo(leadEnd, cy - leadHalfH)
                lineTo(leadEnd, cy + leadHalfH)
                close()
            }
            drawPath(leadPath, leadBrush)
            drawPath(conePath, rimStroke.copy(alpha = 0.45f), style = Stroke(width = 0.9.dp.toPx(), join = StrokeJoin.Round))

            // 3-facet hexagonal lacquered barrel.
            val facetH = bodyH / 3f
            drawRect(Color(0xFFF4C958), Offset(woodEnd, top), Size(bodyEnd - woodEnd, facetH))
            drawRect(Color(0xFFDF9E2A), Offset(woodEnd, top + facetH), Size(bodyEnd - woodEnd, facetH))
            drawRect(Color(0xFFB77715), Offset(woodEnd, top + facetH * 2f), Size(bodyEnd - woodEnd, facetH))
            // Fine top highlight ridge along the hexagonal edge.
            drawLine(
                Color.White.copy(alpha = 0.42f),
                Offset(woodEnd, top + facetH),
                Offset(bodyEnd, top + facetH),
                strokeWidth = 0.9.dp.toPx(),
            )
            drawLine(
                Color.Black.copy(alpha = 0.14f),
                Offset(woodEnd, top + facetH * 2f),
                Offset(bodyEnd, top + facetH * 2f),
                strokeWidth = 0.9.dp.toPx(),
            )
            drawRect(rimStroke.copy(alpha = 0.4f), Offset(woodEnd, top), Size(bodyEnd - woodEnd, bodyH), style = Stroke(width = 0.9.dp.toPx()))

            // Crimped brushed metal ferrule.
            val ferruleBrush = Brush.verticalGradient(
                0f to Color(0xFF9EA5B2),
                0.28f to Color(0xFFECEFF4),
                0.55f to Color(0xFFBCC2CD),
                0.85f to Color(0xFF7D8491),
                1f to Color(0xFF636A76),
                startY = top,
                endY = bot,
            )
            drawRect(ferruleBrush, Offset(bodyEnd, top - 0.5.dp.toPx()), Size(ferruleW, bodyH + 1.dp.toPx()))
            for (cf in floatArrayOf(0.24f, 0.42f, 0.72f)) {
                val cx = bodyEnd + ferruleW * cf
                drawLine(Color.Black.copy(alpha = 0.25f), Offset(cx, top), Offset(cx, bot), strokeWidth = 1.dp.toPx())
                drawLine(Color.White.copy(alpha = 0.35f), Offset(cx + 1.dp.toPx(), top), Offset(cx + 1.dp.toPx(), bot), strokeWidth = 0.7.dp.toPx())
            }

            // Soft matte rubber eraser dome.
            val eraserBrush = Brush.verticalGradient(
                0f to Color(0xFFF3B8C0),
                0.38f to Color(0xFFD98490),
                1f to Color(0xFFAE5B67),
                startY = top,
                endY = bot,
            )
            val eraserPath = Path().apply {
                addRoundRect(
                    RoundRect(
                        rect = Rect(ferruleEnd, top + 0.5.dp.toPx(), eraserEnd, bot - 0.5.dp.toPx()),
                        topRight = CornerRadius(5.dp.toPx()),
                        bottomRight = CornerRadius(5.dp.toPx()),
                    ),
                )
            }
            drawPath(eraserPath, eraserBrush)
            drawPath(eraserPath, rimStroke.copy(alpha = 0.35f), style = Stroke(width = 0.9.dp.toPx()))
        }
    }
}

@Composable
private fun RecapSummaryStrip(series: RecapSeries) {
    val palette = LocalPalette.current
    val peakText = series.peakBar?.detailLabel ?: "—"
    val peakVal = series.peakBar?.let { WritingStatsFormat.formatLength(it.lengthMm) }
    val avgFmt = WritingStatsFormat.formatLength(series.averageMm)
    val thirdLabel = if (series.period == RecapPeriod.TOTAL) {
        stringResource(R.string.recap_stat_active_days)
    } else {
        stringResource(R.string.recap_stat_avg)
    }
    val thirdValue = if (series.period == RecapPeriod.TOTAL) {
        stringResource(R.string.recap_days_unit, series.activeDays)
    } else {
        "${avgFmt.number} ${avgFmt.unit}"
    }

    Row(
        Modifier
            .recapSurface()
            .height(IntrinsicSize.Min)
            .padding(vertical = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        SummaryCell(
            label = stringResource(R.string.recap_stat_strokes),
            value = "%,d".format(Locale.US, series.totalStrokes),
            sub = stringResource(R.string.recap_strokes_unit),
            modifier = Modifier.weight(1f),
        )
        Box(Modifier.width(1.dp).fillMaxHeight().background(palette.border.toComposeColor()))
        SummaryCell(
            label = stringResource(R.string.recap_stat_peak),
            value = peakVal?.let { "${it.number} ${it.unit}" } ?: "—",
            sub = peakText,
            modifier = Modifier.weight(1f),
        )
        Box(Modifier.width(1.dp).fillMaxHeight().background(palette.border.toComposeColor()))
        SummaryCell(
            label = thirdLabel,
            value = thirdValue,
            sub = if (series.period == RecapPeriod.TOTAL) {
                series.earliestMonth?.let { "${it.year}/%02d+".format(Locale.US, it.monthValue) } ?: "—"
            } else {
                stringResource(if (series.period == RecapPeriod.DAY) R.string.recap_per_active_hour else R.string.recap_per_day)
            },
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun SummaryCell(
    label: String,
    value: String,
    sub: String,
    modifier: Modifier = Modifier,
) {
    val palette = LocalPalette.current
    Column(
        modifier.padding(horizontal = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Text(
            label,
            color = palette.textDim.toComposeColor(),
            fontSize = 11.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
        )
        Text(
            value,
            color = palette.text.toComposeColor(),
            fontSize = 17.sp,
            fontWeight = FontWeight.SemiBold,
            style = tabularStyle(),
            maxLines = 1,
        )
        Text(
            sub,
            color = palette.textDim.toComposeColor().copy(alpha = 0.8f),
            fontSize = 11.sp,
            style = tabularStyle(),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun formatRangeLabel(series: RecapSeries): String = when (series.period) {
    RecapPeriod.DAY -> "${series.anchorDate.year}-${"%02d".format(Locale.US, series.anchorDate.monthValue)}-${"%02d".format(Locale.US, series.anchorDate.dayOfMonth)}"
    RecapPeriod.WEEK -> {
        val start = series.anchorDate.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
        val end = start.plusDays(6)
        "${start.monthValue}/${start.dayOfMonth} – ${end.monthValue}/${end.dayOfMonth}"
    }
    RecapPeriod.MONTH -> {
        val ym = YearMonth.from(series.anchorDate)
        "${ym.year} · %02d".format(Locale.US, ym.monthValue)
    }
    RecapPeriod.TOTAL -> {
        val earliest = series.earliestMonth
        if (earliest != null) {
            stringResource(R.string.recap_all_time_since, "${earliest.year}/%02d".format(Locale.US, earliest.monthValue))
        } else {
            stringResource(R.string.recap_all_time_range)
        }
    }
}

@Composable
private fun tabularStyle(): TextStyle = LocalTextStyle.current.copy(fontFeatureSettings = "tnum")
