package com.xnotes.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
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
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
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
import com.xnotes.core.util.NaturalOrder
import com.xnotes.platform.ActiveSyncState
import com.xnotes.platform.ReviewNotebookInfo
import com.xnotes.settings.ExplorerLayout
import com.xnotes.settings.ExplorerSortKey
import com.xnotes.settings.ExplorerView
import com.xnotes.settings.GroupBy
import com.xnotes.settings.ThumbShape
import com.xnotes.ui.icons.XnotesIcons
import com.xnotes.ui.theme.LocalPalette
import com.xnotes.ui.theme.Palette
import com.xnotes.ui.theme.toComposeColor
import kotlinx.coroutines.launch
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.temporal.WeekFields
import java.util.Locale

internal data class ReviewGroup(
    val key: String,
    val label: String,
    val items: List<ReviewNotebookInfo>,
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

/** Resolves Home's layout for Review: Columns has no folder tree here, so fall back cleanly. */
internal fun resolveReviewLayout(homeLayout: ExplorerLayout, compact: Boolean): ExplorerLayout = when (homeLayout) {
    ExplorerLayout.COLUMNS -> if (compact) ExplorerLayout.LIST else ExplorerLayout.GRID
    else -> homeLayout
}

internal fun reviewTimestamp(info: ReviewNotebookInfo): Long =
    maxOf(info.updatedMs, info.markdownFile?.lastModified() ?: 0L)

internal fun reviewSizeBytes(info: ReviewNotebookInfo): Long =
    info.markdownFile?.takeIf { it.exists() }?.length() ?: 0L

internal fun sortReviewNotebooks(
    items: List<ReviewNotebookInfo>,
    sortKey: ExplorerSortKey,
    descending: Boolean,
): List<ReviewNotebookInfo> {
    val base: Comparator<ReviewNotebookInfo> = when (sortKey) {
        ExplorerSortKey.NAME -> compareBy(NaturalOrder) { it.config.docTitle }
        ExplorerSortKey.MODIFIED, ExplorerSortKey.CREATED -> compareBy { reviewTimestamp(it) }
        ExplorerSortKey.SIZE -> compareBy { reviewSizeBytes(it) }
    }
    val ordered = (if (descending) base.reversed() else base).thenBy(NaturalOrder) { it.config.docTitle }
    return items.sortedWith(ordered)
}

internal fun groupReviewNotebooks(
    words: ExplorerWords,
    items: List<ReviewNotebookInfo>,
    groupBy: GroupBy,
    sortKey: ExplorerSortKey,
    descending: Boolean,
    now: Long,
    zone: ZoneId,
    undatedLabel: String,
    weekStart: DayOfWeek = DayOfWeek.MONDAY,
): List<ReviewGroup> {
    if (items.isEmpty()) return emptyList()
    if (groupBy != GroupBy.DATE) return listOf(ReviewGroup("all", "", items))

    val dated = items.filter { reviewTimestamp(it) > 0L }
    val undated = items.filter { reviewTimestamp(it) <= 0L }
    if (dated.isEmpty()) return listOf(ReviewGroup("all", "", undated))

    val buckets = LinkedHashMap<String, Pair<DateBucket, MutableList<ReviewNotebookInfo>>>()
    for (info in dated) {
        val bucket = dateBucket(words, reviewTimestamp(info), now, zone, weekStart)
        buckets.getOrPut(bucket.label) { bucket to ArrayList() }.second.add(info)
    }
    val oldestFirst = !descending && (sortKey == ExplorerSortKey.MODIFIED || sortKey == ExplorerSortKey.CREATED)
    val sortedBuckets = buckets.values.sortedBy { it.first.start }
    val groups = (if (oldestFirst) sortedBuckets else sortedBuckets.reversed())
        .map { (bucket, list) -> ReviewGroup(bucket.label, bucket.label, list) }
        .toMutableList()
    if (undated.isNotEmpty()) {
        groups.add(ReviewGroup("undated", undatedLabel, undated))
    }
    return groups
}

private fun reviewAccentColor(info: ReviewNotebookInfo, palette: Palette): Color = when {
    info.config.gitConflict -> CONFLICT_COLOR
    !info.config.lastError.isNullOrBlank() -> ERROR_COLOR
    else -> palette.accent.toComposeColor()
}

private fun reviewBorderColor(info: ReviewNotebookInfo, palette: Palette, paper: Boolean = false): Color = when {
    info.config.gitConflict -> CONFLICT_COLOR
    !info.config.lastError.isNullOrBlank() -> ERROR_COLOR
    else -> (if (paper) palette.paperBorder else palette.border).toComposeColor()
}

private fun reviewNeedsCoverStatus(info: ReviewNotebookInfo): Boolean =
    info.activeState != ActiveSyncState.IDLE ||
        info.config.gitConflict ||
        !info.config.lastError.isNullOrBlank() ||
        info.pendingPages > 0

private fun reviewMetaLine(
    info: ReviewNotebookInfo,
    view: ExplorerView,
    words: ExplorerWords,
    dateStyle: String,
    clock24: Boolean,
    now: Long,
    zone: ZoneId,
    pendingText: String?,
): Pair<String, Color?> {
    val cfg = info.config
    if (cfg.gitConflict && !cfg.conflictMessage.isNullOrBlank()) {
        return cfg.conflictMessage to CONFLICT_COLOR
    }
    if (!cfg.lastError.isNullOrBlank()) {
        return cfg.lastError to ERROR_COLOR
    }
    val ts = reviewTimestamp(info)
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

        Column(
            Modifier
                .fillMaxSize()
                .padding(start = startPad, top = topPad, end = endPad, bottom = bottomPad),
            verticalArrangement = Arrangement.spacedBy(ruleGap),
        ) {
            Box(
                Modifier
                    .width((maxWidth * 0.16f).coerceIn(16.dp, 32.dp))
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

/** Miniature monogram cover shown in compact/regular List rows where a full cover title will not fit. */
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

/** Renders the Review notebook list using Home's live ExplorerView style with book-cover titles. */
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
    val root = editor.browseRoot
    val homeKey = remember(root) { root?.let { editor.folderKey(it, editor.browseRootDocId(it)) } }
    val view = editor.viewFor(homeKey)
    val prefs = remember(editor.prefsVersion) { editor.preferences }
    val context = LocalContext.current
    val words = rememberExplorerWords()
    val screenWidthDp = LocalConfiguration.current.screenWidthDp
    val compactScreen = screenWidthDp < COMPACT_WIDTH_DP
    val railedWidth = screenWidthDp.dp - (if (compactScreen) 0.dp else RAIL_WIDTH) - PANE_GUTTER * 2
    val layout = resolveReviewLayout(view.layout, compact || compactScreen)
    val clock24 = android.text.format.DateFormat.is24HourFormat(context)
    val zone = remember { ZoneId.systemDefault() }
    val now = remember(notebooks) { System.currentTimeMillis() }
    val undatedLabel = stringResource(R.string.sync_status_idle)
    val sorted = remember(notebooks, view.sortKey, view.descending) {
        sortReviewNotebooks(notebooks, view.sortKey, view.descending)
    }
    val groups = remember(sorted, view.groupBy, view.sortKey, view.descending, words, now, undatedLabel) {
        groupReviewNotebooks(
            words = words,
            items = sorted,
            groupBy = view.groupBy,
            sortKey = view.sortKey,
            descending = view.descending,
            now = now,
            zone = zone,
            undatedLabel = undatedLabel,
            weekStart = WeekFields.of(Locale.getDefault()).firstDayOfWeek,
        )
    }

    when (layout) {
        ExplorerLayout.GRID -> ReviewGridBody(
            groups = groups,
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
            modifier = modifier,
        )
        ExplorerLayout.GALLERY -> ReviewGalleryBody(
            groups = groups,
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
            modifier = modifier,
        )
        ExplorerLayout.LIST -> ReviewListBody(
            groups = groups,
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
            modifier = modifier,
        )
        ExplorerLayout.TIMELINE -> ReviewTimelineBody(
            notebooks = sorted,
            view = view,
            words = words,
            clock24 = clock24,
            now = now,
            zone = zone,
            onSelect = onSelect,
            onOpenSettings = onOpenSettings,
            onRecognizeNow = onRecognizeNow,
            onGitSync = onGitSync,
            modifier = modifier,
        )
        ExplorerLayout.COLUMNS -> ReviewGridBody(
            groups = groups,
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
            modifier = modifier,
        )
    }
}

@Composable
private fun ReviewGridBody(
    groups: List<ReviewGroup>,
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
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        contentPadding = PaddingValues(top = 4.dp, bottom = 24.dp),
    ) {
        groups.forEach { g ->
            if (g.label.isNotEmpty()) {
                item(key = "group:${g.key}", span = { GridItemSpan(maxLineSpan) }, contentType = "header") {
                    GroupHeader(g.label, g.items.size, modifier = Modifier.padding(top = 2.dp))
                }
            }
            items(g.items, key = { it.config.noteKey }, contentType = { "reviewGrid" }) { info ->
                ReviewGridTile(
                    info = info,
                    view = view,
                    words = words,
                    dateStyle = dateStyle,
                    clock24 = clock24,
                    now = now,
                    zone = zone,
                    onOpen = { onSelect(info) },
                    onOpenSettings = { onOpenSettings(info) },
                    onRecognizeNow = { onRecognizeNow(info) },
                    onGitSync = { force -> onGitSync(info, force) },
                )
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ReviewGridTile(
    info: ReviewNotebookInfo,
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
    val palette = LocalPalette.current
    val shape = MaterialTheme.shapes.medium
    var menuOpen by remember { mutableStateOf(false) }
    val pendingText = if (info.pendingPages > 0) stringResource(R.string.review_pending_summary, info.pendingPages) else null
    val (meta, metaColor) = reviewMetaLine(info, view, words, dateStyle, clock24, now, zone, pendingText)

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
                .border(1.dp, reviewBorderColor(info, palette), shape),
        ) {
            ReviewBookCover(
                title = info.config.docTitle,
                accentColor = reviewAccentColor(info, palette),
                modifier = Modifier.fillMaxSize(),
            )
            if (reviewNeedsCoverStatus(info)) {
                Box(Modifier.align(Alignment.BottomStart).padding(8.dp)) {
                    StatusBadge(info)
                }
            }
            if (view.showPages && info.pageCount > 0) {
                TileBadge(
                    XnotesIcons.pages,
                    "${info.pageCount}",
                    Modifier.align(Alignment.BottomEnd).padding(8.dp),
                )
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
            modifier = Modifier.fillMaxSize(),
            horizontalArrangement = Arrangement.spacedBy(GALLERY_GAP),
            verticalArrangement = Arrangement.spacedBy(22.dp),
            contentPadding = PaddingValues(top = 4.dp, bottom = 24.dp),
        ) {
            groups.forEach { g ->
                if (g.label.isNotEmpty()) {
                    item(key = "group:${g.key}", span = { GridItemSpan(maxLineSpan) }, contentType = "header") {
                        SectionHeader(g.label, g.items.size)
                    }
                }
                items(g.items, key = { it.config.noteKey }, contentType = { "reviewGallery" }) { info ->
                    ReviewGalleryItem(
                        info = info,
                        shelf = shelf,
                        view = view,
                        words = words,
                        dateStyle = dateStyle,
                        clock24 = clock24,
                        now = now,
                        zone = zone,
                        onOpen = { onSelect(info) },
                        onOpenSettings = { onOpenSettings(info) },
                        onRecognizeNow = { onRecognizeNow(info) },
                        onGitSync = { force -> onGitSync(info, force) },
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ReviewGalleryItem(
    info: ReviewNotebookInfo,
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
    val palette = LocalPalette.current
    val edge = reviewBorderColor(info, palette, paper = true)
    val pages = info.pageCount
    var menuOpen by remember { mutableStateOf(false) }
    val pendingText = if (info.pendingPages > 0) stringResource(R.string.review_pending_summary, info.pendingPages) else null
    val (meta, metaColor) = reviewMetaLine(info, view, words, dateStyle, clock24, now, zone, pendingText)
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
                        accentColor = reviewAccentColor(info, palette),
                        modifier = Modifier.fillMaxSize(),
                    )
                    if (reviewNeedsCoverStatus(info)) {
                        Box(Modifier.align(Alignment.BottomStart).padding(6.dp)) {
                            StatusBadge(info)
                        }
                    }
                }
            }
        }
        Spacer(Modifier.height(10.dp))
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp),
        ) {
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
        if (subtitle.isNotEmpty()) {
            Text(
                subtitle,
                color = metaColor ?: palette.textDim.toComposeColor(),
                fontSize = 12.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(horizontal = 4.dp),
            )
        }
    }
}

@Composable
private fun ReviewListBody(
    groups: List<ReviewGroup>,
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
    BoxWithConstraints(modifier) {
        val wide = maxWidth >= 720.dp
        val compactRow = view.compactRows
        val inset = 8.dp + (if (compactRow) 28.dp else 40.dp) + 14.dp
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(top = 4.dp, bottom = 24.dp),
        ) {
            item(key = "columnHeads", contentType = "columnHeads") {
                Row(
                    Modifier.fillMaxWidth().height(36.dp).padding(end = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    ReviewColumnHead(
                        stringResource(R.string.sort_name),
                        active = view.sortKey == ExplorerSortKey.NAME,
                        descending = view.descending,
                        modifier = Modifier.weight(1f).padding(start = inset),
                    )
                    if (wide) {
                        ReviewColumnHead(
                            stringResource(R.string.review_status),
                            active = false,
                            descending = view.descending,
                            modifier = Modifier.width(LIST_KIND_W),
                        )
                        ReviewColumnHead(
                            stringResource(R.string.pages),
                            active = false,
                            descending = view.descending,
                            modifier = Modifier.width(LIST_PAGES_W),
                            align = TextAlign.End,
                        )
                        ReviewColumnHead(
                            stringResource(R.string.sort_size),
                            active = view.sortKey == ExplorerSortKey.SIZE,
                            descending = view.descending,
                            modifier = Modifier.width(LIST_SIZE_W),
                            align = TextAlign.End,
                        )
                        val byCreated = view.sortKey == ExplorerSortKey.CREATED
                        ReviewColumnHead(
                            stringResource(if (byCreated) R.string.created else R.string.modified),
                            active = view.sortKey == ExplorerSortKey.MODIFIED || byCreated,
                            descending = view.descending,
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
                        GroupHeader(g.label, g.items.size, modifier = Modifier.padding(start = 8.dp, top = 10.dp))
                    }
                }
                items(g.items, key = { it.config.noteKey }, contentType = { "reviewRow" }) { info ->
                    ReviewListRow(
                        info = info,
                        wide = wide,
                        compactRow = compactRow,
                        view = view,
                        words = words,
                        dateStyle = dateStyle,
                        clock24 = clock24,
                        now = now,
                        zone = zone,
                        onOpen = { onSelect(info) },
                        onOpenSettings = { onOpenSettings(info) },
                        onRecognizeNow = { onRecognizeNow(info) },
                        onGitSync = { force -> onGitSync(info, force) },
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
    active: Boolean,
    descending: Boolean,
    modifier: Modifier,
    align: TextAlign = TextAlign.Start,
) {
    val palette = LocalPalette.current
    val tint = (if (active) palette.accent else palette.textDim).toComposeColor()
    Row(
        modifier,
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
    info: ReviewNotebookInfo,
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
    val palette = LocalPalette.current
    val fg = palette.text.toComposeColor()
    val dim = palette.textDim.toComposeColor()
    val boxSize = if (compactRow) 28.dp else 40.dp
    val ts = reviewTimestamp(info)
    val bytes = reviewSizeBytes(info)
    var menuOpen by remember { mutableStateOf(false) }
    val pendingText = if (info.pendingPages > 0) stringResource(R.string.review_pending_summary, info.pendingPages) else null
    val (meta, metaColor) = reviewMetaLine(info, view, words, dateStyle, clock24, now, zone, pendingText)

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
            accentColor = reviewAccentColor(info, palette),
            borderColor = reviewBorderColor(info, palette),
            modifier = Modifier.size(boxSize),
        )
        Row(
            Modifier.weight(1f).padding(start = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Column(Modifier.weight(1f, fill = false)) {
                Text(info.config.docTitle, color = fg, fontSize = 14.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (!wide && !compactRow && meta.isNotEmpty()) {
                    Text(meta, color = metaColor ?: dim, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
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
    notebooks: List<ReviewNotebookInfo>,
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
    val newestMonth = remember(notebooks) {
        notebooks.maxOfOrNull { reviewTimestamp(it) }?.takeIf { it > 0L }
            ?.let { YearMonth.from(Instant.ofEpochMilli(it).atZone(zone)) } ?: YearMonth.now()
    }
    var month by remember { mutableStateOf(newestMonth) }
    val dated = remember(notebooks) { notebooks.filter { reviewTimestamp(it) > 0L } }
    val undated = remember(notebooks) { notebooks.filter { reviewTimestamp(it) <= 0L } }
    val byDay = remember(dated, month) {
        dated.groupBy { Instant.ofEpochMilli(reviewTimestamp(it)).atZone(zone).toLocalDate() }
            .filterKeys { YearMonth.from(it) == month }
            .toSortedMap(compareByDescending { it })
    }
    val counts = remember(dated, month) {
        dated.groupingBy { Instant.ofEpochMilli(reviewTimestamp(it)).atZone(zone).toLocalDate() }.eachCount()
    }
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val card = timelineCard(view.tileSize)

    LazyColumn(
        state = listState,
        modifier = modifier,
        contentPadding = PaddingValues(top = 4.dp, bottom = 24.dp),
    ) {
        item(key = "month", contentType = "month") {
            Row(
                Modifier.fillMaxWidth().height(70.dp).padding(top = 4.dp, bottom = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(Modifier.width(164.dp), verticalAlignment = Alignment.CenterVertically) {
                    ExplorerIcon(XnotesIcons.prev, stringResource(R.string.previous_month), palette.textDim.toComposeColor()) {
                        month = month.minusMonths(1)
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
                        month = month.plusMonths(1)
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
                EmptyNote(stringResource(R.string.nothing_saved_in, words.month(month.month)))
            }
        } else {
            byDay.forEach { (date, items) ->
                item(key = date.toString()) {
                    ReviewTimelineDay(
                        date = date,
                        today = today,
                        items = items.sortedByDescending { reviewTimestamp(it) },
                        card = card,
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
                    EmptyNote(stringResource(R.string.nothing_saved_in, words.month(month.month)))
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
                        items(undated, key = { it.config.noteKey }) { info ->
                            ReviewTimelineCard(
                                info = info,
                                side = card,
                                words = words,
                                clock24 = clock24,
                                zone = zone,
                                onOpen = { onSelect(info) },
                                onOpenSettings = { onOpenSettings(info) },
                                onRecognizeNow = { onRecognizeNow(info) },
                                onGitSync = { force -> onGitSync(info, force) },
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
    items: List<ReviewNotebookInfo>,
    card: Dp,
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
            items(items, key = { it.config.noteKey }) { info ->
                ReviewTimelineCard(
                    info = info,
                    side = card,
                    words = words,
                    clock24 = clock24,
                    zone = zone,
                    onOpen = { onSelect(info) },
                    onOpenSettings = { onOpenSettings(info) },
                    onRecognizeNow = { onRecognizeNow(info) },
                    onGitSync = { force -> onGitSync(info, force) },
                )
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ReviewTimelineCard(
    info: ReviewNotebookInfo,
    side: Dp,
    words: ExplorerWords,
    clock24: Boolean,
    zone: ZoneId,
    onOpen: () -> Unit,
    onOpenSettings: () -> Unit,
    onRecognizeNow: () -> Unit,
    onGitSync: (Boolean) -> Unit,
) {
    val palette = LocalPalette.current
    val shape = MaterialTheme.shapes.medium
    var menuOpen by remember { mutableStateOf(false) }
    val ts = reviewTimestamp(info)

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
                .border(1.dp, reviewBorderColor(info, palette), shape),
        ) {
            ReviewBookCover(
                title = info.config.docTitle,
                accentColor = reviewAccentColor(info, palette),
                modifier = Modifier.fillMaxSize(),
            )
            if (reviewNeedsCoverStatus(info)) {
                Box(Modifier.align(Alignment.BottomStart).padding(6.dp)) {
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
                if (ts > 0L) {
                    Text(
                        formatClock(words, ts, clock24, zone),
                        color = palette.textDim.toComposeColor(),
                        fontSize = 11.5.sp,
                        maxLines = 1,
                    )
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
