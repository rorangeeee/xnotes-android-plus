package com.xnotes.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.ScrollableState
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.xnotes.R
import com.xnotes.core.model.Rgba
import com.xnotes.core.util.NaturalOrder
import com.xnotes.platform.ActiveSyncState
import com.xnotes.platform.ReviewNotebookInfo
import com.xnotes.settings.ExplorerLayout
import com.xnotes.settings.ExplorerSortKey
import com.xnotes.settings.ExplorerView
import com.xnotes.settings.GroupBy
import com.xnotes.settings.ThumbShape
import com.xnotes.settings.TileSize
import com.xnotes.ui.icons.XnotesIcons
import com.xnotes.ui.theme.LocalPalette
import com.xnotes.ui.theme.Palette
import com.xnotes.ui.theme.toComposeColor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.temporal.WeekFields
import java.util.Locale

internal data class ReviewItem(
    val info: ReviewNotebookInfo,
    val kind: EntryKind = EntryKind.NOTE,
    val color: Rgba? = null,
    val createdMs: Long = 0L,
    val where: String? = null,
)

private data class ReviewSourceMeta(
    val kind: EntryKind,
    val color: Rgba?,
    val createdMs: Long,
    val where: String?,
)

internal data class ReviewGroup(
    val key: String,
    val label: String,
    val items: List<ReviewItem>,
    val color: Rgba? = null,
)

/** Picks the first letter/digit code point (uppercased), else first non-whitespace char, else "?". */
internal fun reviewTitleInitial(title: String): String {
    var i = 0
    var fallback: String? = null
    while (i < title.length) {
        val cp = Character.codePointAt(title, i)
        val count = Character.charCount(cp)
        if (Character.isLetterOrDigit(cp)) {
            return String(Character.toChars(cp)).uppercase(Locale.getDefault())
        }
        if (fallback == null && !Character.isWhitespace(cp)) {
            fallback = String(Character.toChars(cp))
        }
        i += count
    }
    return fallback ?: "?"
}

/** Resolves Review's layout the same way Home does: flat search falls back to Grid, compact hides Columns. */
internal fun resolveReviewLayout(
    requestedLayout: ExplorerLayout,
    compact: Boolean,
    searching: Boolean = false,
): ExplorerLayout = when {
    searching && (requestedLayout == ExplorerLayout.COLUMNS || requestedLayout == ExplorerLayout.TIMELINE) -> ExplorerLayout.GRID
    compact && requestedLayout == ExplorerLayout.COLUMNS -> ExplorerLayout.LIST
    else -> requestedLayout
}

internal fun reviewTimestamp(info: ReviewNotebookInfo): Long =
    maxOf(info.updatedMs, info.markdownFile?.lastModified() ?: 0L)

internal fun reviewSizeBytes(info: ReviewNotebookInfo): Long =
    info.markdownFile?.takeIf { it.exists() }?.length() ?: 0L

internal fun reviewCreatedMs(item: ReviewItem): Long =
    item.createdMs.takeIf { it > 0L } ?: reviewTimestamp(item.info)

internal fun reviewDisplayTime(item: ReviewItem, sortKey: ExplorerSortKey): Long =
    if (sortKey == ExplorerSortKey.CREATED) reviewCreatedMs(item) else reviewTimestamp(item.info)

internal fun reviewTimelineTime(item: ReviewItem, byCreated: Boolean): Long =
    if (byCreated) reviewCreatedMs(item) else reviewTimestamp(item.info)

internal fun filterReviewItems(
    items: List<ReviewItem>,
    query: String,
    kindFilter: EntryKind?,
): List<ReviewItem> {
    val trimmed = query.trim()
    return items.filter { item ->
        (kindFilter == null || item.kind == kindFilter) &&
            (trimmed.isEmpty() ||
                item.info.config.docTitle.contains(trimmed, ignoreCase = true) ||
                item.info.markdownFileName.contains(trimmed, ignoreCase = true))
    }
}

internal fun sortReviewItems(
    items: List<ReviewItem>,
    sortKey: ExplorerSortKey,
    descending: Boolean,
): List<ReviewItem> {
    val base: Comparator<ReviewItem> = when (sortKey) {
        ExplorerSortKey.NAME -> compareBy(NaturalOrder) { it.info.config.docTitle }
        ExplorerSortKey.MODIFIED -> compareBy { reviewTimestamp(it.info) }
        ExplorerSortKey.CREATED -> compareBy { reviewCreatedMs(it) }
        ExplorerSortKey.SIZE -> compareBy { reviewSizeBytes(it.info) }
    }
    val ordered = (if (descending) base.reversed() else base).thenBy(NaturalOrder) { it.info.config.docTitle }
    return items.sortedWith(ordered)
}

internal fun groupReviewItems(
    words: ExplorerWords,
    items: List<ReviewItem>,
    groupBy: GroupBy,
    sortKey: ExplorerSortKey,
    descending: Boolean,
    colorNameOf: (Rgba) -> String?,
    now: Long,
    zone: ZoneId,
    undatedLabel: String,
    weekStart: DayOfWeek = DayOfWeek.MONDAY,
): List<ReviewGroup> {
    if (items.isEmpty()) return emptyList()
    return when (groupBy) {
        GroupBy.NONE -> listOf(ReviewGroup("all", "", items))
        GroupBy.DATE -> {
            val dated = items.filter { reviewDisplayTime(it, sortKey) > 0L }
            val undated = items.filter { reviewDisplayTime(it, sortKey) <= 0L }
            if (dated.isEmpty()) return listOf(ReviewGroup("all", "", undated))

            val buckets = LinkedHashMap<String, Pair<DateBucket, MutableList<ReviewItem>>>()
            for (item in dated) {
                val bucket = dateBucket(words, reviewDisplayTime(item, sortKey), now, zone, weekStart)
                buckets.getOrPut(bucket.label) { bucket to ArrayList() }.second.add(item)
            }
            val oldestFirst = !descending && (sortKey == ExplorerSortKey.MODIFIED || sortKey == ExplorerSortKey.CREATED)
            val sortedBuckets = buckets.values.sortedBy { it.first.start }
            val groups = (if (oldestFirst) sortedBuckets else sortedBuckets.reversed())
                .map { (bucket, list) -> ReviewGroup(bucket.label, bucket.label, list) }
                .toMutableList()
            if (undated.isNotEmpty()) {
                groups.add(ReviewGroup("undated", undatedLabel, undated))
            }
            groups
        }
        GroupBy.KIND -> {
            val byKind = items.groupBy { it.kind }
            EntryKind.entries.mapNotNull { k -> byKind[k]?.let { ReviewGroup(k.name, words.kinds(k), it) } }
        }
        GroupBy.COLOUR -> {
            val byColor = items.groupBy { it.color }
            val named = byColor.keys.filterNotNull()
                .mapNotNull { c -> colorNameOf(c)?.let { c to it } }
                .sortedBy { it.second.lowercase() }
            val unnamed = byColor.keys.filterNotNull()
                .filter { colorNameOf(it) == null }
                .map { it to hueName(words, it) }
                .sortedWith(compareBy({ it.second }, { Rgba.toHex(it.first) }))
            (named + unnamed).map { (c, label) -> ReviewGroup(Rgba.toHex(c), label, byColor.getValue(c), c) } +
                listOfNotNull(byColor[null]?.let { ReviewGroup("none", words.noColour, it) })
        }
    }
}

private fun reviewAccentColor(item: ReviewItem, view: ExplorerView, palette: Palette): Color = when {
    item.info.config.gitConflict -> CONFLICT_COLOR
    !item.info.config.lastError.isNullOrBlank() -> ERROR_COLOR
    view.showColour && item.color != null -> codeTint(item.color, palette)
    else -> palette.accent.toComposeColor()
}

private fun reviewBorderColor(item: ReviewItem, view: ExplorerView, palette: Palette, paper: Boolean = false): Color = when {
    item.info.config.gitConflict -> CONFLICT_COLOR
    !item.info.config.lastError.isNullOrBlank() -> ERROR_COLOR
    view.showColour && item.color != null -> codeTint(item.color, palette)
    else -> (if (paper) palette.paperBorder else palette.border).toComposeColor()
}

private fun reviewNeedsCoverStatus(info: ReviewNotebookInfo): Boolean =
    info.activeState != ActiveSyncState.IDLE ||
        info.config.gitConflict ||
        !info.config.lastError.isNullOrBlank() ||
        info.pendingPages > 0

private fun reviewStatusDotColor(info: ReviewNotebookInfo, palette: Palette): Color = when {
    info.config.gitConflict -> CONFLICT_COLOR
    !info.config.lastError.isNullOrBlank() -> ERROR_COLOR
    info.pendingPages > 0 -> CONFLICT_COLOR
    else -> palette.accent.toComposeColor()
}

private fun reviewMetaLine(
    item: ReviewItem,
    view: ExplorerView,
    words: ExplorerWords,
    dateStyle: String,
    clock24: Boolean,
    now: Long,
    zone: ZoneId,
    pendingText: String?,
): Pair<String, Color?> {
    val info = item.info
    val cfg = info.config
    if (cfg.gitConflict && !cfg.conflictMessage.isNullOrBlank()) {
        return cfg.conflictMessage to CONFLICT_COLOR
    }
    if (!cfg.lastError.isNullOrBlank()) {
        return cfg.lastError to ERROR_COLOR
    }
    val ts = reviewDisplayTime(item, view.sortKey)
    val bytes = reviewSizeBytes(info)
    val parts = buildList {
        if (ts > 0L) {
            formatWhen(words, ts, now, dateStyle, view.showTime, clock24, zone)
                .takeIf { it.isNotEmpty() }
                ?.let(::add)
        }
        if (view.showSize && bytes > 0L) add(formatSize(bytes))
        if (!pendingText.isNullOrBlank()) add(pendingText)
    }
    return parts.joinToString(" · ") to null
}

/** Editorial book-cover thumbnail with a subtle spine and title anchored upper-left of center. */
@Composable
internal fun ReviewBookCover(
    title: String,
    accentColor: Color,
    modifier: Modifier = Modifier,
) {
    val palette = LocalPalette.current
    val spineShade = if (palette.isDark) Color.White.copy(alpha = 0.035f) else Color.Black.copy(alpha = 0.032f)
    val creaseColor = palette.border.toComposeColor().copy(alpha = if (palette.isDark) 0.55f else 0.72f)
    val embossColor = Color.White.copy(alpha = if (palette.isDark) 0.05f else 0.45f)

    BoxWithConstraints(
        modifier
            .background(palette.paper.toComposeColor())
            .drawBehind {
                val spineW = (size.width * 0.085f).coerceIn(6.dp.toPx(), 18.dp.toPx())
                drawRect(spineShade, topLeft = Offset.Zero, size = Size(spineW, size.height))
                val lineW = 1.dp.toPx()
                drawRect(creaseColor, topLeft = Offset(spineW, 0f), size = Size(lineW, size.height))
                drawRect(embossColor, topLeft = Offset(spineW + lineW, 0f), size = Size(lineW, size.height))
            },
    ) {
        val spineDp = (maxWidth * 0.085f).coerceIn(6.dp, 18.dp)
        val startPad = spineDp + (maxWidth * 0.10f).coerceIn(8.dp, 22.dp)
        val endPad = (maxWidth * 0.12f).coerceIn(10.dp, 24.dp)
        val topPad = (maxHeight * 0.20f).coerceIn(14.dp, 46.dp)
        val bottomPad = (maxHeight * 0.22f).coerceIn(24.dp, 44.dp)
        val ruleGap = (maxHeight * 0.045f).coerceIn(6.dp, 10.dp)
        val titleSp = (maxWidth.value * 0.105f).coerceIn(12f, 22f)
        val maxLines = if (maxHeight > maxWidth * 1.1f) 4 else 3
        val ruleWidth = (maxWidth * 0.16f).coerceIn(16.dp, 32.dp)

        Column(
            Modifier
                .fillMaxSize()
                .padding(start = startPad, top = topPad, end = endPad, bottom = bottomPad),
            verticalArrangement = Arrangement.spacedBy(ruleGap),
        ) {
            Box(
                Modifier
                    .width(ruleWidth)
                    .height(2.5.dp)
                    .clip(CircleShape)
                    .background(accentColor.copy(alpha = 0.85f)),
            )
            Text(
                text = title,
                color = palette.text.toComposeColor(),
                fontSize = titleSp.sp,
                lineHeight = (titleSp * 1.28f).sp,
                fontWeight = FontWeight.SemiBold,
                letterSpacing = (-0.2).sp,
                textAlign = TextAlign.Start,
                maxLines = maxLines,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** Miniature monogram cover shown in compact/regular List rows and Columns where a full cover title will not fit. */
@Composable
internal fun ReviewInitialThumb(
    title: String,
    compact: Boolean,
    accentColor: Color,
    borderColor: Color,
    modifier: Modifier = Modifier,
) {
    val palette = LocalPalette.current
    val shape = MaterialTheme.shapes.small
    Box(
        modifier
            .clip(shape)
            .background(palette.paper.toComposeColor())
            .border(1.dp, borderColor, shape),
    ) {
        Box(
            Modifier
                .align(Alignment.CenterStart)
                .fillMaxHeight()
                .width(if (compact) 2.5.dp else 3.5.dp)
                .background(accentColor.copy(alpha = 0.85f)),
        )
        Text(
            text = reviewTitleInitial(title),
            color = palette.text.toComposeColor(),
            fontSize = if (compact) 12.5.sp else 16.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            modifier = Modifier
                .align(Alignment.Center)
                .padding(start = if (compact) 2.dp else 3.dp),
        )
    }
}

@Composable
private fun ReviewOverflowMenu(
    expanded: Boolean,
    onDismiss: () -> Unit,
    info: ReviewNotebookInfo,
    onOpenSettings: () -> Unit,
    onRecognizeNow: () -> Unit,
    onGitSync: (Boolean) -> Unit,
) {
    val cfg = info.config
    val idle = info.activeState == ActiveSyncState.IDLE
    val hasGit = cfg.recognitionEnabled && cfg.gitEnabled && cfg.gitRepoUrl.isNotBlank()
    DropdownMenu(expanded = expanded, onDismissRequest = onDismiss) {
        MenuItem(stringResource(R.string.review_open_settings), XnotesIcons.settings) {
            onDismiss()
            onOpenSettings()
        }
        MenuItem(stringResource(R.string.sync_recognize_now), XnotesIcons.bookOpen, enabled = idle) {
            onDismiss()
            onRecognizeNow()
        }
        if (hasGit) {
            MenuDivider()
            MenuItem(stringResource(R.string.sync_git_now), XnotesIcons.github, enabled = idle) {
                onDismiss()
                onGitSync(false)
            }
            if (cfg.gitConflict) {
                MenuItem(stringResource(R.string.sync_force_sync), XnotesIcons.github, enabled = idle) {
                    onDismiss()
                    onGitSync(true)
                }
            }
        }
    }
}

/**
 * Renders the Review notebook explorer replicating Home's controls, layouts, sorting, grouping,
 * filtering, search, and pinch-to-resize using Review's own independent [Editor.reviewView] settings
 * and book-cover / monogram thumbnails.
 */
@Composable
internal fun ReviewExplorerContent(
    editor: Editor,
    notebooks: List<ReviewNotebookInfo>,
    compact: Boolean,
    onSelect: (ReviewNotebookInfo) -> Unit,
    onOpenSettings: (ReviewNotebookInfo) -> Unit,
    onRecognizeNow: (ReviewNotebookInfo) -> Unit,
    onGitSync: (ReviewNotebookInfo, Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = LocalPalette.current
    val view = editor.reviewView
    val setView: (ExplorerView) -> Unit = { editor.applyReviewView(it) }
    val setViewNow = rememberUpdatedState(setView)
    val viewNow = rememberUpdatedState(view)
    val prefs = remember(editor.prefsVersion) { editor.preferences }
    val context = LocalContext.current
    val words = rememberExplorerWords()
    val screenWidthDp = LocalConfiguration.current.screenWidthDp
    val compactScreen = compact || screenWidthDp < COMPACT_WIDTH_DP
    val railedWidth = screenWidthDp.dp - (if (screenWidthDp < COMPACT_WIDTH_DP) 0.dp else RAIL_WIDTH) - PANE_GUTTER * 2
    val clock24 = android.text.format.DateFormat.is24HourFormat(context)
    val zone = remember { ZoneId.systemDefault() }
    val now = remember(notebooks) { System.currentTimeMillis() }
    val undatedLabel = stringResource(R.string.sync_status_idle)
    val colorNames = editor.colorNames
    val root = editor.browseRoot

    var query by remember { mutableStateOf("") }
    var kindFilter by remember { mutableStateOf<EntryKind?>(null) }
    var timelineMonth by remember { mutableStateOf<YearMonth?>(null) }
    var columnsPickKey by remember { mutableStateOf<String?>(null) }

    val searching = query.isNotBlank()
    val layout = resolveReviewLayout(view.layout, compactScreen, searching)
    val switcherLayouts = prefs.switcherLayouts.filter { !(compactScreen && it == ExplorerLayout.COLUMNS) }

    // Enrich Review notebooks with source file kind, colour code, created time, and folder name off-thread.
    val sourceMeta by produceState<Map<String, ReviewSourceMeta>>(emptyMap(), root, notebooks, editor.treeVersion) {
        value = if (root == null || notebooks.isEmpty()) {
            emptyMap()
        } else {
            withContext(Dispatchers.IO) {
                val tree = editor.filesUnder(root, editor.browseRootDocId(root), recursive = true)
                val byKey = HashMap<String, BrowseEntry>(tree.files.size)
                for (e in tree.files) {
                    byKey[entryNoteKey(e)] = e
                }
                val result = HashMap<String, ReviewSourceMeta>(notebooks.size)
                for (info in notebooks) {
                    val matched = byKey[info.config.noteKey]
                        ?: info.config.docUri?.let { uri -> tree.files.firstOrNull { editor.isSameDocument(it.documentUri, uri) } }
                    if (matched != null) {
                        result[info.config.noteKey] = ReviewSourceMeta(
                            kind = entryKind(matched),
                            color = matched.color,
                            createdMs = editor.createdOf(matched),
                            where = tree.folderNames[matched.parentDocId],
                        )
                    }
                }
                result
            }
        }
    }

    val items = remember(notebooks, sourceMeta) {
        notebooks.map { info ->
            val meta = sourceMeta[info.config.noteKey]
            val fallbackKind = if (info.config.docUri?.endsWith(".pdf", ignoreCase = true) == true) EntryKind.PDF else EntryKind.NOTE
            ReviewItem(
                info = info,
                kind = meta?.kind ?: fallbackKind,
                color = meta?.color,
                createdMs = meta?.createdMs ?: 0L,
                where = meta?.where,
            )
        }
    }

    val filtered = remember(items, query, kindFilter) {
        filterReviewItems(items, query, kindFilter)
    }
    val sorted = remember(filtered, view.sortKey, view.descending) {
        sortReviewItems(filtered, view.sortKey, view.descending)
    }
    val groups = remember(sorted, view.groupBy, view.sortKey, view.descending, colorNames, words, now, undatedLabel) {
        groupReviewItems(
            words = words,
            items = sorted,
            groupBy = view.groupBy,
            sortKey = view.sortKey,
            descending = view.descending,
            colorNameOf = { colorNames[it] },
            now = now,
            zone = zone,
            undatedLabel = undatedLabel,
            weekStart = WeekFields.of(Locale.getDefault()).firstDayOfWeek,
        )
    }

    val newestMonth = remember(sorted, view.timelineByCreated) {
        sorted.maxOfOrNull { reviewTimelineTime(it, view.timelineByCreated) }?.takeIf { it > 0L }
            ?.let { YearMonth.from(Instant.ofEpochMilli(it).atZone(zone)) } ?: YearMonth.now()
    }
    val shownMonth = timelineMonth ?: newestMonth

    val gridState = rememberLazyGridState()
    val galleryState = rememberLazyGridState()
    val listState = rememberLazyListState()
    val timelineState = rememberLazyListState()
    val scrollNow = rememberUpdatedState<ScrollableState>(
        when (layout) {
            ExplorerLayout.LIST -> listState
            ExplorerLayout.GALLERY -> galleryState
            ExplorerLayout.TIMELINE -> timelineState
            else -> gridState
        },
    )
    val liftAlpha = remember { Animatable(0f) }
    val showRuleSource = rememberUpdatedState(layout == ExplorerLayout.COLUMNS || (sorted.isNotEmpty() && scrollNow.value.canScrollBackward))
    LaunchedEffect(liftAlpha) {
        snapshotFlow { showRuleSource.value }.collectLatest {
            liftAlpha.animateTo(if (it) 1f else 0f, tween(180))
        }
    }

    val pinchable = layout == ExplorerLayout.GRID || layout == ExplorerLayout.GALLERY || layout == ExplorerLayout.TIMELINE

    Column(modifier) {
        // Explorer controls bar replicating Home's chip row, count, search, layout switcher, and View options.
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val wide = maxWidth >= 760.dp
            val barWidth = maxWidth
            Row(
                Modifier.fillMaxWidth().height(48.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                FittedChipRow(Modifier.weight(1f)) { labelled ->
                    if (layout == ExplorerLayout.TIMELINE) {
                        var byOpen by remember { mutableStateOf(false) }
                        Box {
                            ExplorerChip(
                                stringResource(if (view.timelineByCreated) R.string.sort_created else R.string.sort_modified),
                                on = true,
                                icon = XnotesIcons.sort,
                                trailing = XnotesIcons.chevronDown,
                                labelled = labelled,
                            ) { byOpen = true }
                            DropdownMenu(expanded = byOpen, onDismissRequest = { byOpen = false }) {
                                listOf(
                                    true to stringResource(R.string.sort_created),
                                    false to stringResource(R.string.sort_modified),
                                ).forEach { (created, label) ->
                                    ChoiceMenuItem(
                                        created == view.timelineByCreated,
                                        onClick = { byOpen = false; setView(view.copy(timelineByCreated = created)) },
                                    ) { fg -> Text(label, color = fg) }
                                }
                            }
                        }
                    } else if (layout != ExplorerLayout.LIST && layout != ExplorerLayout.COLUMNS) {
                        var sortOpen by remember { mutableStateOf(false) }
                        Box {
                            ExplorerChip(
                                sortLabel(view.sortKey),
                                on = true,
                                icon = XnotesIcons.sort,
                                trailing = if (view.descending) XnotesIcons.arrowDown else XnotesIcons.arrowUp,
                                labelled = labelled,
                            ) { sortOpen = true }
                            DropdownMenu(expanded = sortOpen, onDismissRequest = { sortOpen = false }) {
                                val pick: (ExplorerSortKey, Boolean) -> Unit = { k, d ->
                                    sortOpen = false
                                    setView(view.copy(sortKey = k, descending = d))
                                }
                                ExplorerSortKey.entries.forEach { k ->
                                    SortOption(sortLabel(k), k, view.sortKey, view.descending, pick)
                                }
                            }
                        }
                    }
                    if (layout != ExplorerLayout.TIMELINE && layout != ExplorerLayout.COLUMNS) {
                        var groupOpen by remember { mutableStateOf(false) }
                        Box {
                            val grouped = view.groupBy != GroupBy.NONE
                            ExplorerChip(
                                stringResource(view.groupBy.chipRes),
                                on = grouped,
                                icon = XnotesIcons.layers,
                                trailing = XnotesIcons.chevronDown,
                                labelled = labelled,
                            ) { groupOpen = true }
                            DropdownMenu(expanded = groupOpen, onDismissRequest = { groupOpen = false }) {
                                GroupBy.entries.forEach { g ->
                                    ChoiceMenuItem(
                                        g == view.groupBy,
                                        onClick = { groupOpen = false; setView(view.copy(groupBy = g)) },
                                    ) { fg -> Text(stringResource(g.labelRes), color = fg) }
                                }
                            }
                        }
                    }
                    var kindOpen by remember { mutableStateOf(false) }
                    Box {
                        val k = kindFilter
                        ExplorerChip(
                            k?.let { words.kinds(it) } ?: stringResource(R.string.all_kinds),
                            on = k != null,
                            icon = XnotesIcons.filter,
                            trailing = XnotesIcons.chevronDown,
                            labelled = labelled,
                        ) { kindOpen = true }
                        DropdownMenu(expanded = kindOpen, onDismissRequest = { kindOpen = false }) {
                            listOf<EntryKind?>(null, EntryKind.NOTE, EntryKind.PDF).forEach { option ->
                                ChoiceMenuItem(
                                    option == kindFilter,
                                    onClick = { kindOpen = false; kindFilter = option },
                                ) { fg -> Text(option?.let { words.kinds(it) } ?: stringResource(R.string.all_kinds), color = fg) }
                            }
                        }
                    }
                }
                if (barWidth >= 520.dp && (!wide || barWidth >= 820.dp || layout != ExplorerLayout.TIMELINE)) {
                    val countLabel = if (layout == ExplorerLayout.TIMELINE) {
                        val n = sorted.count { item ->
                            val t = reviewTimelineTime(item, view.timelineByCreated)
                            t > 0L && YearMonth.from(Instant.ofEpochMilli(t).atZone(zone)) == shownMonth
                        }
                        pluralStringResource(
                            if (view.timelineByCreated) R.plurals.notes_created_in else R.plurals.notes_saved_in,
                            n, n, words.month(shownMonth.month),
                        )
                    } else {
                        val totalSize = if (layout == ExplorerLayout.LIST) {
                            sorted.sumOf { reviewSizeBytes(it.info) }.takeIf { it > 0L }?.let { formatSize(it) }
                        } else null
                        listOfNotNull(countsLabel(words, 0, sorted.size).ifEmpty { null }, totalSize).joinToString(" · ")
                    }
                    if (countLabel.isNotEmpty()) {
                        Spacer(Modifier.width(8.dp))
                        Text(countLabel, color = palette.textDim.toComposeColor(), fontSize = 12.5.sp, maxLines = 1)
                    }
                }
                Spacer(Modifier.width(8.dp))
                ExplorerSearchField(
                    query = query,
                    onQueryChange = { query = it },
                    expandedWidth = if (wide) 220.dp else (barWidth - 180.dp).coerceIn(140.dp, 220.dp),
                )
                if (wide && switcherLayouts.size > 1) {
                    Spacer(Modifier.width(8.dp))
                    LayoutSwitcher(switcherLayouts, layout) {
                        setView(view.copy(layout = it))
                        columnsPickKey = null
                    }
                }
                Spacer(Modifier.width(4.dp))
                var optionsOpen by remember { mutableStateOf(false) }
                Box {
                    ExplorerIcon(XnotesIcons.sliders, stringResource(R.string.view_options)) { optionsOpen = true }
                    if (optionsOpen) {
                        ViewOptionsMenu(
                            view = view.copy(layout = layout),
                            layouts = ExplorerLayout.entries.filter { !(compactScreen && it == ExplorerLayout.COLUMNS) },
                            showFoldersOption = false,
                            onChange = { v ->
                                setView(if (v.layout == layout) v.copy(layout = view.layout) else v)
                                if (v.layout != layout) columnsPickKey = null
                            },
                            onReset = {
                                editor.applyReviewView(null)
                                columnsPickKey = null
                            },
                            onEveryFolder = null,
                            onDismiss = { optionsOpen = false },
                        )
                    }
                }
            }
        }

        Hairline(Modifier.alpha(liftAlpha.value))

        Box(
            Modifier
                .weight(1f)
                .fillMaxWidth()
                .imePadding()
                .then(
                    if (!pinchable) Modifier else Modifier.pointerInput(layout) {
                        awaitEachGesture {
                            awaitFirstDown(requireUnconsumed = false)
                            var zoom = 1f
                            do {
                                val e = awaitPointerEvent(PointerEventPass.Initial)
                                if (e.changes.count { it.pressed } >= 2) {
                                    zoom *= e.calculateZoom()
                                    e.changes.forEach { if (it.positionChanged()) it.consume() }
                                    val step = when {
                                        zoom > 1.3f -> 1
                                        zoom < 0.77f -> -1
                                        else -> 0
                                    }
                                    if (step != 0) {
                                        val v = viewNow.value
                                        val size = TileSize.entries[(v.tileSize.ordinal + step).coerceIn(0, TileSize.entries.lastIndex)]
                                        if (size != v.tileSize) setViewNow.value(v.copy(tileSize = size))
                                        zoom = 1f
                                    }
                                }
                            } while (e.changes.any { it.pressed })
                        }
                    },
                ),
        ) {
            if (sorted.isEmpty()) {
                val emptyText = when {
                    searching -> stringResource(R.string.no_notes_match, query.trim())
                    kindFilter == EntryKind.PDF -> stringResource(R.string.no_pdf_notes_here)
                    kindFilter == EntryKind.NOTE -> stringResource(R.string.kind_no_notes)
                    else -> stringResource(R.string.nothing_to_show)
                }
                EmptyPane(emptyText, EmptyArt.SEARCH)
            } else {
                when (layout) {
                    ExplorerLayout.GRID -> ReviewGridBody(
                        groups = groups,
                        state = gridState,
                        columns = gridColumns(screenWidthDp, view.tileSize),
                        view = view,
                        words = words,
                        dateStyle = prefs.dateStyle,
                        clock24 = clock24,
                        now = now,
                        zone = zone,
                        onSelect = onSelect,
                        onOpenSettings = onOpenSettings,
                        onRecognizeNow = onRecognizeNow,
                        onGitSync = onGitSync,
                        modifier = Modifier.fillMaxSize(),
                    )
                    ExplorerLayout.GALLERY -> ReviewGalleryBody(
                        groups = groups,
                        state = galleryState,
                        railedWidth = railedWidth,
                        view = view,
                        words = words,
                        dateStyle = prefs.dateStyle,
                        clock24 = clock24,
                        now = now,
                        zone = zone,
                        onSelect = onSelect,
                        onOpenSettings = onOpenSettings,
                        onRecognizeNow = onRecognizeNow,
                        onGitSync = onGitSync,
                        modifier = Modifier.fillMaxSize(),
                    )
                    ExplorerLayout.LIST -> ReviewListBody(
                        groups = groups,
                        state = listState,
                        view = view,
                        words = words,
                        dateStyle = prefs.dateStyle,
                        clock24 = clock24,
                        now = now,
                        zone = zone,
                        onSort = { k ->
                            setView(
                                if (view.sortKey == k) view.copy(descending = !view.descending)
                                else view.copy(sortKey = k, descending = k != ExplorerSortKey.NAME),
                            )
                        },
                        onSelect = onSelect,
                        onOpenSettings = onOpenSettings,
                        onRecognizeNow = onRecognizeNow,
                        onGitSync = onGitSync,
                        modifier = Modifier.fillMaxSize(),
                    )
                    ExplorerLayout.TIMELINE -> ReviewTimelineBody(
                        items = sorted,
                        month = shownMonth,
                        onMonth = { timelineMonth = it },
                        listState = timelineState,
                        view = view,
                        words = words,
                        clock24 = clock24,
                        now = now,
                        zone = zone,
                        onSelect = onSelect,
                        onOpenSettings = onOpenSettings,
                        onRecognizeNow = onRecognizeNow,
                        onGitSync = onGitSync,
                        modifier = Modifier.fillMaxSize(),
                    )
                    ExplorerLayout.COLUMNS -> ReviewColumnsBody(
                        items = sorted,
                        pickedKey = columnsPickKey,
                        onPick = { columnsPickKey = it.info.config.noteKey },
                        view = view,
                        words = words,
                        clock24 = clock24,
                        zone = zone,
                        onSelect = onSelect,
                        onOpenSettings = onOpenSettings,
                        onRecognizeNow = onRecognizeNow,
                        onGitSync = onGitSync,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            }
        }
    }
}

@Composable
private fun ReviewGridBody(
    groups: List<ReviewGroup>,
    state: LazyGridState,
    columns: Int,
    view: ExplorerView,
    words: ExplorerWords,
    dateStyle: String,
    clock24: Boolean,
    now: Long,
    zone: ZoneId,
    onSelect: (ReviewNotebookInfo) -> Unit,
    onOpenSettings: (ReviewNotebookInfo) -> Unit,
    onRecognizeNow: (ReviewNotebookInfo) -> Unit,
    onGitSync: (ReviewNotebookInfo, Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    LazyVerticalGrid(
        columns = GridCells.Fixed(columns),
        state = state,
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        contentPadding = PaddingValues(top = 8.dp, bottom = 88.dp),
    ) {
        groups.forEach { g ->
            if (g.label.isNotEmpty()) {
                item(key = "group:${g.key}", span = { GridItemSpan(maxLineSpan) }, contentType = "header") {
                    GroupHeader(g.label, g.items.size, g.color, modifier = Modifier.padding(top = 2.dp))
                }
            }
            items(g.items, key = { it.info.config.noteKey }, contentType = { "reviewGrid" }) { item ->
                ReviewGridTile(
                    item = item,
                    view = view,
                    words = words,
                    dateStyle = dateStyle,
                    clock24 = clock24,
                    now = now,
                    zone = zone,
                    onOpen = { onSelect(item.info) },
                    onOpenSettings = { onOpenSettings(item.info) },
                    onRecognizeNow = { onRecognizeNow(item.info) },
                    onGitSync = { force -> onGitSync(item.info, force) },
                )
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ReviewGridTile(
    item: ReviewItem,
    view: ExplorerView,
    words: ExplorerWords,
    dateStyle: String,
    clock24: Boolean,
    now: Long,
    zone: ZoneId,
    onOpen: () -> Unit,
    onOpenSettings: () -> Unit,
    onRecognizeNow: () -> Unit,
    onGitSync: (Boolean) -> Unit,
) {
    val info = item.info
    val palette = LocalPalette.current
    val shape = MaterialTheme.shapes.medium
    var menuOpen by remember { mutableStateOf(false) }
    val pendingText = if (info.pendingPages > 0) stringResource(R.string.review_pending_summary, info.pendingPages) else null
    val (meta, metaColor) = reviewMetaLine(item, view, words, dateStyle, clock24, now, zone, pendingText)

    Column(
        Modifier.combinedClickable(
            interactionSource = remember { MutableInteractionSource() },
            indication = null,
            onClick = onOpen,
            onLongClick = { menuOpen = true },
        ),
    ) {
        Box(
            Modifier
                .fillMaxWidth()
                .aspectRatio(if (view.thumb == ThumbShape.PAGE) A4_RATIO else 1f)
                .clip(shape)
                .border(1.dp, reviewBorderColor(item, view, palette), shape),
        ) {
            ReviewBookCover(
                title = info.config.docTitle,
                accentColor = reviewAccentColor(item, view, palette),
                modifier = Modifier.fillMaxSize(),
            )
            if (view.showKind && item.kind == EntryKind.PDF) {
                TileBadge(
                    kindIcon(item.kind),
                    "PDF",
                    Modifier.align(Alignment.BottomStart).padding(8.dp),
                )
            }
            if (view.showPages && info.pageCount > 0) {
                TileBadge(
                    XnotesIcons.pages,
                    "${info.pageCount}",
                    Modifier.align(Alignment.BottomEnd).padding(8.dp),
                )
            }
            if (reviewNeedsCoverStatus(info)) {
                Box(Modifier.align(Alignment.TopEnd).padding(8.dp)) {
                    StatusBadge(info)
                }
            }
        }
        Row(
            Modifier
                .fillMaxWidth()
                .heightIn(min = 50.dp)
                .padding(start = 10.dp, end = 2.dp, top = 7.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    info.config.docTitle,
                    color = palette.text.toComposeColor(),
                    fontSize = 13.5.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (meta.isNotEmpty()) {
                    Text(
                        meta,
                        color = metaColor ?: palette.textDim.toComposeColor(),
                        fontSize = 11.5.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            Box {
                Tooltip(stringResource(R.string.more)) {
                    IconButton(onClick = { menuOpen = true }, modifier = Modifier.size(width = 32.dp, height = 36.dp)) {
                        Icon(
                            XnotesIcons.more,
                            stringResource(R.string.more_for, info.config.docTitle),
                            tint = palette.textDim.toComposeColor(),
                            modifier = Modifier.size(17.dp),
                        )
                    }
                }
                ReviewOverflowMenu(
                    expanded = menuOpen,
                    onDismiss = { menuOpen = false },
                    info = info,
                    onOpenSettings = onOpenSettings,
                    onRecognizeNow = onRecognizeNow,
                    onGitSync = onGitSync,
                )
            }
        }
    }
}

@Composable
private fun ReviewGalleryBody(
    groups: List<ReviewGroup>,
    state: LazyGridState,
    railedWidth: Dp,
    view: ExplorerView,
    words: ExplorerWords,
    dateStyle: String,
    clock24: Boolean,
    now: Long,
    zone: ZoneId,
    onSelect: (ReviewNotebookInfo) -> Unit,
    onOpenSettings: (ReviewNotebookInfo) -> Unit,
    onRecognizeNow: (ReviewNotebookInfo) -> Unit,
    onGitSync: (ReviewNotebookInfo, Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    val columns = galleryColumns(railedWidth, view.tileSize)
    BoxWithConstraints(modifier) {
        val column = (maxWidth - GALLERY_GAP * (columns - 1)) / columns
        val shelf = minOf(galleryShelf(view.tileSize) * 1.15f, (column - 8.dp) / A4_RATIO + 14.dp)
        LazyVerticalGrid(
            columns = GridCells.Fixed(columns),
            state = state,
            modifier = Modifier.fillMaxSize(),
            horizontalArrangement = Arrangement.spacedBy(GALLERY_GAP),
            verticalArrangement = Arrangement.spacedBy(22.dp),
            contentPadding = PaddingValues(top = 8.dp, bottom = 88.dp),
        ) {
            groups.forEach { g ->
                if (g.label.isNotEmpty()) {
                    item(key = "group:${g.key}", span = { GridItemSpan(maxLineSpan) }, contentType = "header") {
                        SectionHeader(g.label, g.items.size, g.color)
                    }
                }
                items(g.items, key = { it.info.config.noteKey }, contentType = { "reviewGallery" }) { item ->
                    ReviewGalleryItem(
                        item = item,
                        shelf = shelf,
                        view = view,
                        words = words,
                        dateStyle = dateStyle,
                        clock24 = clock24,
                        now = now,
                        zone = zone,
                        onOpen = { onSelect(item.info) },
                        onOpenSettings = { onOpenSettings(item.info) },
                        onRecognizeNow = { onRecognizeNow(item.info) },
                        onGitSync = { force -> onGitSync(item.info, force) },
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ReviewGalleryItem(
    item: ReviewItem,
    shelf: Dp,
    view: ExplorerView,
    words: ExplorerWords,
    dateStyle: String,
    clock24: Boolean,
    now: Long,
    zone: ZoneId,
    onOpen: () -> Unit,
    onOpenSettings: () -> Unit,
    onRecognizeNow: () -> Unit,
    onGitSync: (Boolean) -> Unit,
) {
    val info = item.info
    val palette = LocalPalette.current
    val code = item.color.takeIf { view.showColour }?.let { codeTint(it, palette) }
    val edge = reviewBorderColor(item, view, palette, paper = true)
    val pages = info.pageCount
    var menuOpen by remember { mutableStateOf(false) }
    val pendingText = if (info.pendingPages > 0) stringResource(R.string.review_pending_summary, info.pendingPages) else null
    val (meta, metaColor) = reviewMetaLine(item, view, words, dateStyle, clock24, now, zone, pendingText)
    val countText = if (view.showPages && pages > 0) pluralStringResource(R.plurals.pages_count, pages, pages) else null
    val subtitle = if (metaColor != null) meta else listOfNotNull(countText, meta.ifEmpty { null }).joinToString(" · ")

    Column(
        Modifier
            .fillMaxWidth()
            .combinedClickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onOpen,
                onLongClick = { menuOpen = true },
            ),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        BoxWithConstraints(Modifier.fillMaxWidth().height(shelf), contentAlignment = Alignment.BottomCenter) {
            val (pageW, pageH) = pageFit(A4_RATIO, maxWidth - 8.dp, shelf - 14.dp)
            Box(Modifier.size(pageW + 8.dp, pageH + 8.dp)) {
                val sheet = RoundedCornerShape(3.dp)
                if (pages > 8) {
                    Box(
                        Modifier
                            .offset(8.dp, 0.dp)
                            .size(pageW, pageH)
                            .clip(sheet)
                            .background(palette.paper.toComposeColor())
                            .border(1.dp, edge, sheet),
                    )
                }
                if (pages > 1) {
                    Box(
                        Modifier
                            .offset(4.dp, 4.dp)
                            .size(pageW, pageH)
                            .clip(sheet)
                            .background(palette.paper.toComposeColor())
                            .border(1.dp, edge, sheet),
                    )
                }
                Box(
                    Modifier
                        .offset(0.dp, 8.dp)
                        .size(pageW, pageH)
                        .clip(sheet)
                        .border(1.dp, edge, sheet),
                ) {
                    ReviewBookCover(
                        title = info.config.docTitle,
                        accentColor = reviewAccentColor(item, view, palette),
                        modifier = Modifier.fillMaxSize(),
                    )
                    if (reviewNeedsCoverStatus(info)) {
                        Box(Modifier.align(Alignment.TopEnd).padding(6.dp)) {
                            StatusBadge(info)
                        }
                    }
                }
            }
        }
        Spacer(Modifier.height(10.dp))
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(7.dp, Alignment.CenterHorizontally),
            modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp),
        ) {
            if (code != null) Box(Modifier.size(8.dp).clip(CircleShape).background(code))
            Text(
                info.config.docTitle,
                color = palette.text.toComposeColor(),
                fontSize = 14.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false),
            )
            Box {
                IconButton(onClick = { menuOpen = true }, modifier = Modifier.size(28.dp)) {
                    Icon(
                        XnotesIcons.more,
                        stringResource(R.string.more_for, info.config.docTitle),
                        tint = palette.textDim.toComposeColor(),
                        modifier = Modifier.size(16.dp),
                    )
                }
                ReviewOverflowMenu(
                    expanded = menuOpen,
                    onDismiss = { menuOpen = false },
                    info = info,
                    onOpenSettings = onOpenSettings,
                    onRecognizeNow = onRecognizeNow,
                    onGitSync = onGitSync,
                )
            }
        }
        if (subtitle.isNotEmpty() || (view.showKind && item.kind == EntryKind.PDF)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp),
                modifier = Modifier.padding(horizontal = 4.dp),
            ) {
                if (view.showKind && item.kind == EntryKind.PDF) {
                    Icon(kindIcon(item.kind), null, tint = palette.textDim.toComposeColor(), modifier = Modifier.size(13.dp))
                }
                if (subtitle.isNotEmpty()) {
                    Text(
                        subtitle,
                        color = metaColor ?: palette.textDim.toComposeColor(),
                        fontSize = 12.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

@Composable
private fun ReviewListBody(
    groups: List<ReviewGroup>,
    state: LazyListState,
    view: ExplorerView,
    words: ExplorerWords,
    dateStyle: String,
    clock24: Boolean,
    now: Long,
    zone: ZoneId,
    onSort: (ExplorerSortKey) -> Unit,
    onSelect: (ReviewNotebookInfo) -> Unit,
    onOpenSettings: (ReviewNotebookInfo) -> Unit,
    onRecognizeNow: (ReviewNotebookInfo) -> Unit,
    onGitSync: (ReviewNotebookInfo, Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    BoxWithConstraints(modifier) {
        val wide = maxWidth >= 720.dp
        val compactRow = view.compactRows
        val inset = 8.dp + (if (compactRow) 28.dp else 40.dp) + 14.dp
        LazyColumn(
            state = state,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(top = 4.dp, bottom = 88.dp),
        ) {
            item(key = "columnHeads", contentType = "columnHeads") {
                Row(
                    Modifier.fillMaxWidth().height(36.dp).padding(end = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    ReviewColumnHead(
                        stringResource(R.string.sort_name),
                        key = ExplorerSortKey.NAME,
                        active = view.sortKey == ExplorerSortKey.NAME,
                        descending = view.descending,
                        onSort = onSort,
                        modifier = Modifier.weight(1f).padding(start = inset),
                    )
                    if (wide) {
                        ReviewColumnHead(
                            stringResource(R.string.review_status),
                            key = null,
                            active = false,
                            descending = view.descending,
                            onSort = onSort,
                            modifier = Modifier.width(LIST_KIND_W),
                        )
                        ReviewColumnHead(
                            stringResource(R.string.pages),
                            key = null,
                            active = false,
                            descending = view.descending,
                            onSort = onSort,
                            modifier = Modifier.width(LIST_PAGES_W),
                            align = TextAlign.End,
                        )
                        ReviewColumnHead(
                            stringResource(R.string.sort_size),
                            key = ExplorerSortKey.SIZE,
                            active = view.sortKey == ExplorerSortKey.SIZE,
                            descending = view.descending,
                            onSort = onSort,
                            modifier = Modifier.width(LIST_SIZE_W),
                            align = TextAlign.End,
                        )
                        val byCreated = view.sortKey == ExplorerSortKey.CREATED
                        ReviewColumnHead(
                            stringResource(if (byCreated) R.string.created else R.string.modified),
                            key = if (byCreated) ExplorerSortKey.CREATED else ExplorerSortKey.MODIFIED,
                            active = view.sortKey == ExplorerSortKey.MODIFIED || byCreated,
                            descending = view.descending,
                            onSort = onSort,
                            modifier = Modifier.width(LIST_WHEN_W).padding(start = 28.dp),
                        )
                    }
                    Spacer(Modifier.width(40.dp))
                }
                Hairline()
            }
            groups.forEach { g ->
                if (g.label.isNotEmpty()) {
                    item(key = "group:${g.key}", contentType = "header") {
                        GroupHeader(g.label, g.items.size, g.color, modifier = Modifier.padding(start = 8.dp, top = 10.dp))
                    }
                }
                items(g.items, key = { it.info.config.noteKey }, contentType = { "reviewRow" }) { item ->
                    ReviewListRow(
                        item = item,
                        wide = wide,
                        compactRow = compactRow,
                        view = view,
                        words = words,
                        dateStyle = dateStyle,
                        clock24 = clock24,
                        now = now,
                        zone = zone,
                        onOpen = { onSelect(item.info) },
                        onOpenSettings = { onOpenSettings(item.info) },
                        onRecognizeNow = { onRecognizeNow(item.info) },
                        onGitSync = { force -> onGitSync(item.info, force) },
                    )
                    Hairline()
                }
            }
        }
    }
}

@Composable
private fun ReviewColumnHead(
    label: String,
    key: ExplorerSortKey?,
    active: Boolean,
    descending: Boolean,
    onSort: (ExplorerSortKey) -> Unit,
    modifier: Modifier,
    align: TextAlign = TextAlign.Start,
) {
    val palette = LocalPalette.current
    val tint = (if (active) palette.accent else palette.textDim).toComposeColor()
    Row(
        modifier.then(if (key != null) Modifier.clickable { onSort(key) } else Modifier),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = if (align == TextAlign.End) Arrangement.End else Arrangement.Start,
    ) {
        Text(label, color = tint, fontSize = 12.5.sp, fontWeight = FontWeight.Medium, maxLines = 1)
        if (active) {
            Spacer(Modifier.width(4.dp))
            Icon(
                if (descending) XnotesIcons.arrowDown else XnotesIcons.arrowUp,
                null,
                tint = tint,
                modifier = Modifier.size(14.dp),
            )
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ReviewListRow(
    item: ReviewItem,
    wide: Boolean,
    compactRow: Boolean,
    view: ExplorerView,
    words: ExplorerWords,
    dateStyle: String,
    clock24: Boolean,
    now: Long,
    zone: ZoneId,
    onOpen: () -> Unit,
    onOpenSettings: () -> Unit,
    onRecognizeNow: () -> Unit,
    onGitSync: (Boolean) -> Unit,
) {
    val info = item.info
    val palette = LocalPalette.current
    val fg = palette.text.toComposeColor()
    val dim = palette.textDim.toComposeColor()
    val code = item.color.takeIf { view.showColour }?.let { codeTint(it, palette) }
    val boxSize = if (compactRow) 28.dp else 40.dp
    val ts = reviewDisplayTime(item, view.sortKey)
    val bytes = reviewSizeBytes(info)
    var menuOpen by remember { mutableStateOf(false) }
    val pendingText = if (info.pendingPages > 0) stringResource(R.string.review_pending_summary, info.pendingPages) else null
    val (meta, metaColor) = reviewMetaLine(item, view, words, dateStyle, clock24, now, zone, pendingText)

    Row(
        Modifier
            .fillMaxWidth()
            .height(if (compactRow) 40.dp else 56.dp)
            .combinedClickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onOpen,
                onLongClick = { menuOpen = true },
            )
            .padding(start = 8.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ReviewInitialThumb(
            title = info.config.docTitle,
            compact = compactRow,
            accentColor = reviewAccentColor(item, view, palette),
            borderColor = reviewBorderColor(item, view, palette),
            modifier = Modifier.size(boxSize),
        )
        Row(
            Modifier.weight(1f).padding(start = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Column(Modifier.weight(1f, fill = false)) {
                Text(info.config.docTitle, color = fg, fontSize = 14.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (!wide && !compactRow) {
                    val sub = listOfNotNull(item.where, meta.ifEmpty { null }).joinToString(" · ")
                    if (sub.isNotEmpty()) {
                        Text(sub, color = metaColor ?: dim, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                } else if (item.where != null && !compactRow) {
                    Text(item.where, color = dim, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            if (code != null) Box(Modifier.size(8.dp).clip(CircleShape).background(code))
            if (!wide && reviewNeedsCoverStatus(info)) {
                StatusBadge(info)
            }
        }
        if (wide) {
            Box(Modifier.width(LIST_KIND_W), contentAlignment = Alignment.CenterStart) {
                StatusBadge(info)
            }
            Text(
                info.pageCount.takeIf { it > 0 }?.toString() ?: "",
                color = fg,
                fontSize = 13.sp,
                textAlign = TextAlign.End,
                modifier = Modifier.width(LIST_PAGES_W),
            )
            Text(
                if (bytes > 0L) formatSize(bytes) else "",
                color = fg,
                fontSize = 13.sp,
                textAlign = TextAlign.End,
                maxLines = 1,
                modifier = Modifier.width(LIST_SIZE_W),
            )
            Text(
                if (ts > 0L) formatWhen(words, ts, now, dateStyle, withTime = true, clock24, zone) else "",
                color = dim,
                fontSize = 13.sp,
                maxLines = 1,
                modifier = Modifier.width(LIST_WHEN_W).padding(start = 28.dp),
            )
        }
        Box {
            Tooltip(stringResource(R.string.more)) {
                IconButton(onClick = { menuOpen = true }, modifier = Modifier.size(width = 40.dp, height = 36.dp)) {
                    Icon(
                        XnotesIcons.more,
                        stringResource(R.string.more_for, info.config.docTitle),
                        tint = dim,
                        modifier = Modifier.size(17.dp),
                    )
                }
            }
            ReviewOverflowMenu(
                expanded = menuOpen,
                onDismiss = { menuOpen = false },
                info = info,
                onOpenSettings = onOpenSettings,
                onRecognizeNow = onRecognizeNow,
                onGitSync = onGitSync,
            )
        }
    }
}

@Composable
private fun ReviewTimelineBody(
    items: List<ReviewItem>,
    month: YearMonth,
    onMonth: (YearMonth) -> Unit,
    listState: LazyListState,
    view: ExplorerView,
    words: ExplorerWords,
    clock24: Boolean,
    now: Long,
    zone: ZoneId,
    onSelect: (ReviewNotebookInfo) -> Unit,
    onOpenSettings: (ReviewNotebookInfo) -> Unit,
    onRecognizeNow: (ReviewNotebookInfo) -> Unit,
    onGitSync: (ReviewNotebookInfo, Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = LocalPalette.current
    val today = remember(now) { Instant.ofEpochMilli(now).atZone(zone).toLocalDate() }
    val dated = remember(items, view.timelineByCreated) { items.filter { reviewTimelineTime(it, view.timelineByCreated) > 0L } }
    val undated = remember(items, view.timelineByCreated) { items.filter { reviewTimelineTime(it, view.timelineByCreated) <= 0L } }
    val byDay = remember(dated, month, view.timelineByCreated) {
        dated.groupBy { Instant.ofEpochMilli(reviewTimelineTime(it, view.timelineByCreated)).atZone(zone).toLocalDate() }
            .filterKeys { YearMonth.from(it) == month }
            .toSortedMap(compareByDescending { it })
    }
    val counts = remember(dated, month, view.timelineByCreated) {
        dated.groupingBy { Instant.ofEpochMilli(reviewTimelineTime(it, view.timelineByCreated)).atZone(zone).toLocalDate() }.eachCount()
    }
    val scope = rememberCoroutineScope()
    val card = timelineCard(view.tileSize)

    LazyColumn(
        state = listState,
        modifier = modifier,
        contentPadding = PaddingValues(top = 4.dp, bottom = 88.dp),
    ) {
        item(key = "month", contentType = "month") {
            Row(
                Modifier.fillMaxWidth().height(70.dp).padding(top = 4.dp, bottom = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(Modifier.width(164.dp), verticalAlignment = Alignment.CenterVertically) {
                    ExplorerIcon(XnotesIcons.prev, stringResource(R.string.previous_month), palette.textDim.toComposeColor()) {
                        onMonth(month.minusMonths(1))
                    }
                    Text(
                        if (month.year == today.year) words.month(month.month) else words.monthYear(month.month, month.year),
                        color = palette.text.toComposeColor(),
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Medium,
                        textAlign = TextAlign.Center,
                        maxLines = 1,
                        modifier = Modifier.weight(1f),
                    )
                    ExplorerIcon(
                        XnotesIcons.next,
                        stringResource(R.string.next_month),
                        palette.textDim.toComposeColor(),
                        enabled = month < YearMonth.from(today),
                    ) {
                        onMonth(month.plusMonths(1))
                    }
                }
                Spacer(Modifier.width(16.dp))
                Row(Modifier.weight(1f).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    for (d in 1..month.lengthOfMonth()) {
                        val date = month.atDay(d)
                        val ahead = date.isAfter(today)
                        val n = counts[date] ?: 0
                        val shape = RoundedCornerShape(3.dp)
                        val fill = when {
                            ahead -> Color.Transparent
                            n == 0 -> palette.surface.toComposeColor()
                            n <= 2 -> palette.accentAlpha(72).toComposeColor()
                            n == 3 -> palette.accentAlpha(140).toComposeColor()
                            else -> palette.accent.toComposeColor()
                        }
                        Box(
                            Modifier
                                .size(24.dp)
                                .then(if (date == today) Modifier.border(1.5.dp, palette.text.toComposeColor(), shape) else Modifier)
                                .clip(shape)
                                .background(fill)
                                .then(if (ahead) Modifier.border(1.dp, palette.border.toComposeColor(), shape) else Modifier)
                                .clickable(enabled = n > 0) {
                                    val index = byDay.keys.indexOf(date)
                                    if (index >= 0) scope.launch { listState.animateScrollToItem(1 + index) }
                                },
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                "$d",
                                fontSize = 10.5.sp,
                                color = when {
                                    ahead -> palette.textDim.toComposeColor()
                                    n >= 4 -> palette.onAccent.toComposeColor()
                                    else -> palette.text.toComposeColor()
                                },
                            )
                        }
                    }
                }
            }
        }
        if (byDay.isEmpty() && undated.isEmpty()) {
            item(key = "none", contentType = "none") {
                EmptyNote(stringResource(if (view.timelineByCreated) R.string.nothing_created_in else R.string.nothing_saved_in, words.month(month.month)))
            }
        } else {
            byDay.forEach { (date, dayItems) ->
                item(key = date.toString()) {
                    ReviewTimelineDay(
                        date = date,
                        today = today,
                        items = dayItems.sortedByDescending { reviewTimelineTime(it, view.timelineByCreated) },
                        card = card,
                        view = view,
                        words = words,
                        clock24 = clock24,
                        zone = zone,
                        onSelect = onSelect,
                        onOpenSettings = onOpenSettings,
                        onRecognizeNow = onRecognizeNow,
                        onGitSync = onGitSync,
                    )
                }
            }
            if (byDay.isEmpty() && undated.isNotEmpty()) {
                item(key = "none-month", contentType = "none") {
                    EmptyNote(stringResource(if (view.timelineByCreated) R.string.nothing_created_in else R.string.nothing_saved_in, words.month(month.month)))
                }
            }
            if (undated.isNotEmpty()) {
                item(key = "undated-header", contentType = "header") {
                    GroupHeader(
                        stringResource(R.string.sync_status_idle),
                        undated.size,
                        modifier = Modifier.padding(top = 8.dp, bottom = 8.dp),
                    )
                }
                item(key = "undated-row", contentType = "undatedRow") {
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                        items(undated, key = { it.info.config.noteKey }) { item ->
                            ReviewTimelineCard(
                                item = item,
                                side = card,
                                view = view,
                                words = words,
                                clock24 = clock24,
                                zone = zone,
                                onOpen = { onSelect(item.info) },
                                onOpenSettings = { onOpenSettings(item.info) },
                                onRecognizeNow = { onRecognizeNow(item.info) },
                                onGitSync = { force -> onGitSync(item.info, force) },
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ReviewTimelineDay(
    date: LocalDate,
    today: LocalDate,
    items: List<ReviewItem>,
    card: Dp,
    view: ExplorerView,
    words: ExplorerWords,
    clock24: Boolean,
    zone: ZoneId,
    onSelect: (ReviewNotebookInfo) -> Unit,
    onOpenSettings: (ReviewNotebookInfo) -> Unit,
    onRecognizeNow: (ReviewNotebookInfo) -> Unit,
    onGitSync: (ReviewNotebookInfo, Boolean) -> Unit,
) {
    val palette = LocalPalette.current
    Row(Modifier.fillMaxWidth().height(card + 64.dp)) {
        Column(Modifier.width(84.dp)) {
            Text(
                "${date.dayOfMonth}",
                color = palette.text.toComposeColor(),
                fontSize = 28.sp,
                fontWeight = FontWeight.Medium,
                lineHeight = 28.sp,
            )
            Spacer(Modifier.height(6.dp))
            Text(words.shortWeekday(date.dayOfWeek), color = palette.textDim.toComposeColor(), fontSize = 12.sp)
            val rel = when (date) {
                today -> words.today
                today.minusDays(1) -> words.yesterday
                else -> null
            }
            if (rel != null) Text(rel, color = palette.textDim.toComposeColor(), fontSize = 12.sp)
        }
        Box(Modifier.width(28.dp).fillMaxHeight()) {
            Box(Modifier.offset(x = 4.dp, y = 12.dp).width(1.dp).fillMaxHeight().background(palette.border.toComposeColor()))
            Box(Modifier.offset(y = 8.dp).size(9.dp).clip(CircleShape).background(palette.accent.toComposeColor()))
        }
        LazyRow(horizontalArrangement = Arrangement.spacedBy(14.dp), modifier = Modifier.weight(1f)) {
            items(items, key = { it.info.config.noteKey }) { item ->
                ReviewTimelineCard(
                    item = item,
                    side = card,
                    view = view,
                    words = words,
                    clock24 = clock24,
                    zone = zone,
                    onOpen = { onSelect(item.info) },
                    onOpenSettings = { onOpenSettings(item.info) },
                    onRecognizeNow = { onRecognizeNow(item.info) },
                    onGitSync = { force -> onGitSync(item.info, force) },
                )
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ReviewTimelineCard(
    item: ReviewItem,
    side: Dp,
    view: ExplorerView,
    words: ExplorerWords,
    clock24: Boolean,
    zone: ZoneId,
    onOpen: () -> Unit,
    onOpenSettings: () -> Unit,
    onRecognizeNow: () -> Unit,
    onGitSync: (Boolean) -> Unit,
) {
    val info = item.info
    val palette = LocalPalette.current
    val shape = MaterialTheme.shapes.medium
    var menuOpen by remember { mutableStateOf(false) }
    val ts = reviewTimelineTime(item, view.timelineByCreated)

    Column(
        Modifier
            .width(side)
            .combinedClickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onOpen,
                onLongClick = { menuOpen = true },
            ),
        verticalArrangement = Arrangement.spacedBy(7.dp),
    ) {
        Box(
            Modifier
                .size(side)
                .clip(shape)
                .border(1.dp, reviewBorderColor(item, view, palette), shape),
        ) {
            ReviewBookCover(
                title = info.config.docTitle,
                accentColor = reviewAccentColor(item, view, palette),
                modifier = Modifier.fillMaxSize(),
            )
            if (view.showKind && item.kind == EntryKind.PDF) {
                TileBadge(
                    kindIcon(item.kind),
                    "PDF",
                    Modifier.align(Alignment.BottomStart).padding(6.dp),
                )
            }
            if (reviewNeedsCoverStatus(info)) {
                Box(Modifier.align(Alignment.TopEnd).padding(6.dp)) {
                    StatusBadge(info)
                }
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    info.config.docTitle,
                    color = palette.text.toComposeColor(),
                    fontSize = 13.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (ts > 0L || item.where != null) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                        if (ts > 0L) {
                            Text(
                                formatClock(words, ts, clock24, zone),
                                color = palette.textDim.toComposeColor(),
                                fontSize = 11.5.sp,
                                maxLines = 1,
                            )
                        }
                        if (item.where != null) {
                            Icon(XnotesIcons.folder, null, tint = palette.textDim.toComposeColor(), modifier = Modifier.size(12.dp))
                            Text(
                                item.where,
                                color = palette.textDim.toComposeColor(),
                                fontSize = 11.5.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
            Box {
                IconButton(onClick = { menuOpen = true }, modifier = Modifier.size(28.dp)) {
                    Icon(
                        XnotesIcons.more,
                        stringResource(R.string.more_for, info.config.docTitle),
                        tint = palette.textDim.toComposeColor(),
                        modifier = Modifier.size(16.dp),
                    )
                }
                ReviewOverflowMenu(
                    expanded = menuOpen,
                    onDismiss = { menuOpen = false },
                    info = info,
                    onOpenSettings = onOpenSettings,
                    onRecognizeNow = onRecognizeNow,
                    onGitSync = onGitSync,
                )
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ReviewColumnsBody(
    items: List<ReviewItem>,
    pickedKey: String?,
    onPick: (ReviewItem) -> Unit,
    view: ExplorerView,
    words: ExplorerWords,
    clock24: Boolean,
    zone: ZoneId,
    onSelect: (ReviewNotebookInfo) -> Unit,
    onOpenSettings: (ReviewNotebookInfo) -> Unit,
    onRecognizeNow: (ReviewNotebookInfo) -> Unit,
    onGitSync: (ReviewNotebookInfo, Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = LocalPalette.current
    val picked = items.firstOrNull { it.info.config.noteKey == pickedKey }
    Row(modifier) {
        Column(Modifier.width(272.dp).fillMaxHeight().padding(horizontal = 6.dp)) {
            Text(
                "${stringResource(R.string.review)} · ${items.size}",
                color = palette.textDim.toComposeColor(),
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
                letterSpacing = 0.4.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.height(36.dp).padding(start = 12.dp, top = 11.dp),
            )
            LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 88.dp)) {
                items(items, key = { it.info.config.noteKey }) { item ->
                    val info = item.info
                    val selected = picked?.info?.config?.noteKey == info.config.noteKey
                    val shape = MaterialTheme.shapes.small
                    val fg = (if (selected) palette.selectionForeground else palette.text).toComposeColor()
                    val code = item.color.takeIf { view.showColour }?.let { codeTint(it, palette) }
                    var menuOpen by remember { mutableStateOf(false) }

                    Box {
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .height(44.dp)
                                .clip(shape)
                                .background(if (selected) palette.selectionBackground.toComposeColor() else Color.Transparent)
                                .combinedClickable(
                                    interactionSource = remember { MutableInteractionSource() },
                                    indication = null,
                                    onClick = { onPick(item) },
                                    onLongClick = { menuOpen = true },
                                )
                                .padding(start = 10.dp, end = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            ReviewInitialThumb(
                                title = info.config.docTitle,
                                compact = true,
                                accentColor = reviewAccentColor(item, view, palette),
                                borderColor = if (selected) fg.copy(alpha = 0.4f) else reviewBorderColor(item, view, palette),
                                modifier = Modifier.size(26.dp),
                            )
                            Text(
                                info.config.docTitle,
                                color = fg,
                                fontSize = 14.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            if (code != null) {
                                Box(Modifier.size(8.dp).clip(CircleShape).background(code))
                            }
                            if (reviewNeedsCoverStatus(info)) {
                                Box(Modifier.size(8.dp).clip(CircleShape).background(reviewStatusDotColor(info, palette)))
                            }
                        }
                        ReviewOverflowMenu(
                            expanded = menuOpen,
                            onDismiss = { menuOpen = false },
                            info = info,
                            onOpenSettings = { onOpenSettings(info) },
                            onRecognizeNow = { onRecognizeNow(info) },
                            onGitSync = { force -> onGitSync(info, force) },
                        )
                    }
                }
            }
        }
        Box(Modifier.width(1.dp).fillMaxHeight().background(palette.border.toComposeColor()))
        Box(Modifier.weight(1f).fillMaxHeight()) {
            if (picked != null) {
                ReviewColumnPreview(
                    item = picked,
                    view = view,
                    words = words,
                    clock24 = clock24,
                    zone = zone,
                    onOpen = { onSelect(picked.info) },
                    onOpenSettings = { onOpenSettings(picked.info) },
                    onRecognizeNow = { onRecognizeNow(picked.info) },
                    onGitSync = { force -> onGitSync(picked.info, force) },
                    modifier = Modifier.fillMaxSize(),
                )
            } else {
                EmptyNote(stringResource(R.string.pick_note_hint), Modifier.fillMaxSize())
            }
        }
    }
}

@Composable
private fun ReviewColumnPreview(
    item: ReviewItem,
    view: ExplorerView,
    words: ExplorerWords,
    clock24: Boolean,
    zone: ZoneId,
    onOpen: () -> Unit,
    onOpenSettings: () -> Unit,
    onRecognizeNow: () -> Unit,
    onGitSync: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    val info = item.info
    val cfg = info.config
    val palette = LocalPalette.current
    val idle = info.activeState == ActiveSyncState.IDLE
    val hasGit = cfg.recognitionEnabled && cfg.gitEnabled && cfg.gitRepoUrl.isNotBlank()
    val modifiedMs = reviewTimestamp(info)
    val createdMs = reviewCreatedMs(item)
    val bytes = reviewSizeBytes(info)
    val edge = reviewBorderColor(item, view, palette, paper = true)
    val shape = RoundedCornerShape(3.dp)

    Column(
        modifier.verticalScroll(rememberScrollState()).padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(22.dp),
    ) {
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val stacked = maxWidth < 440.dp
            val cover: @Composable () -> Unit = {
                ReviewBookCover(
                    title = cfg.docTitle,
                    accentColor = reviewAccentColor(item, view, palette),
                    modifier = Modifier
                        .size(208.dp, 293.dp)
                        .clip(shape)
                        .border(1.dp, edge, shape),
                )
            }
            val details: @Composable () -> Unit = {
                Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            cfg.docTitle,
                            color = palette.text.toComposeColor(),
                            fontSize = 20.sp,
                            fontWeight = FontWeight.Medium,
                            lineHeight = 25.sp,
                        )
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            StatusBadge(info)
                            Icon(kindIcon(item.kind), null, tint = palette.textDim.toComposeColor(), modifier = Modifier.size(15.dp))
                            val count = if (info.pageCount > 0) " · " + pluralStringResource(R.plurals.pages_count, info.pageCount, info.pageCount) else ""
                            Text(kindLabel(item.kind) + count, color = palette.textDim.toComposeColor(), fontSize = 13.sp)
                        }
                    }
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (modifiedMs > 0L) DetailRow(stringResource(R.string.modified), formatFull(words, modifiedMs, clock24, zone))
                        if (createdMs > 0L) DetailRow(stringResource(R.string.created), formatFull(words, createdMs, clock24, zone))
                        if (bytes > 0L) DetailRow(stringResource(R.string.sort_size), formatSize(bytes))
                        if (item.where != null) DetailRow(stringResource(R.string.where_label), item.where)
                    }
                    if (cfg.gitConflict) {
                        val bannerShape = MaterialTheme.shapes.small
                        Column(
                            Modifier
                                .widthIn(max = 360.dp)
                                .fillMaxWidth()
                                .clip(bannerShape)
                                .background(CONFLICT_COLOR.copy(alpha = 0.12f))
                                .border(1.dp, CONFLICT_COLOR.copy(alpha = 0.45f), bannerShape)
                                .padding(10.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Text(stringResource(R.string.sync_conflict_title), color = CONFLICT_COLOR, fontWeight = FontWeight.SemiBold, fontSize = 12.5.sp)
                            Text(
                                cfg.conflictMessage ?: stringResource(R.string.sync_conflict_help),
                                color = palette.text.toComposeColor(),
                                fontSize = 12.sp,
                                lineHeight = 17.sp,
                            )
                        }
                    } else if (!cfg.lastError.isNullOrBlank()) {
                        Text(
                            cfg.lastError,
                            color = ERROR_COLOR,
                            fontSize = 12.sp,
                            modifier = Modifier
                                .widthIn(max = 360.dp)
                                .fillMaxWidth()
                                .clip(MaterialTheme.shapes.small)
                                .background(ERROR_COLOR.copy(alpha = 0.08f))
                                .padding(10.dp),
                        )
                    }
                    Column(Modifier.widthIn(max = 320.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        PreviewButton(XnotesIcons.bookOpen, stringResource(R.string.open), filled = true, onClick = onOpen)
                        PreviewButton(XnotesIcons.edit, stringResource(R.string.sync_recognize_now), filled = false, enabled = idle, onClick = onRecognizeNow)
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        if (hasGit) {
                            ExplorerIcon(XnotesIcons.github, stringResource(R.string.sync_git_now), palette.accent.toComposeColor(), enabled = idle) {
                                onGitSync(false)
                            }
                        }
                        ExplorerIcon(XnotesIcons.settings, stringResource(R.string.review_open_settings), palette.accent.toComposeColor(), onClick = onOpenSettings)
                    }
                }
            }
            if (stacked) {
                Column(verticalArrangement = Arrangement.spacedBy(20.dp)) { cover(); details() }
            } else {
                Row(horizontalArrangement = Arrangement.spacedBy(24.dp)) { cover(); Box(Modifier.weight(1f)) { details() } }
            }
        }
    }
}
