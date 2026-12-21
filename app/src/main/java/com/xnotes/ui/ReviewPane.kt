package com.xnotes.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.InlineTextContent
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.appendInlineContent
import androidx.compose.foundation.text.selection.DisableSelection
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.Placeholder
import androidx.compose.ui.text.PlaceholderVerticalAlign
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withLink
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.xnotes.R
import com.xnotes.core.model.Rgba
import com.xnotes.core.sync.GitIntervalMode
import com.xnotes.core.sync.GitPathResolver
import com.xnotes.core.sync.MarkdownPageStore
import com.xnotes.core.sync.SyncSchedule
import com.xnotes.core.sync.VisionIntervalMode
import com.xnotes.core.text.MarkdownParser
import com.xnotes.platform.ActiveSyncState
import com.xnotes.platform.AndroidText
import com.xnotes.platform.MathRendering
import com.xnotes.platform.NoteSyncConfig
import com.xnotes.platform.ReviewNotebookInfo
import com.xnotes.settings.Preferences
import com.xnotes.ui.icons.XnotesIcons
import com.xnotes.ui.theme.LocalPalette
import com.xnotes.ui.theme.toComposeColor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.commonmark.ext.gfm.alerts.Alert
import org.commonmark.ext.gfm.strikethrough.Strikethrough
import org.commonmark.ext.gfm.tables.TableBlock
import org.commonmark.ext.gfm.tables.TableBody
import org.commonmark.ext.gfm.tables.TableCell
import org.commonmark.ext.gfm.tables.TableHead
import org.commonmark.ext.gfm.tables.TableRow
import org.commonmark.ext.task.list.items.TaskListItemMarker
import org.commonmark.node.BlockQuote
import org.commonmark.node.BulletList
import org.commonmark.node.Code
import org.commonmark.node.Emphasis
import org.commonmark.node.FencedCodeBlock
import org.commonmark.node.HardLineBreak
import org.commonmark.node.Heading
import org.commonmark.node.HtmlBlock
import org.commonmark.node.Image as MdImage
import org.commonmark.node.IndentedCodeBlock
import org.commonmark.node.Link
import org.commonmark.node.ListItem
import org.commonmark.node.Node
import org.commonmark.node.OrderedList
import org.commonmark.node.Paragraph as MdParagraph
import org.commonmark.node.SoftLineBreak
import org.commonmark.node.StrongEmphasis
import org.commonmark.node.Text as MdText
import org.commonmark.node.ThematicBreak
import java.io.File
import java.text.DateFormat
import java.util.Date
import kotlin.math.max
import kotlin.math.roundToInt

private val CONFLICT_COLOR = Color(0xFFD97706)
private val ERROR_COLOR = Color(0xFFD32F2F)
private val OK_COLOR = Color(0xFF2E7D32)
private val HTML_COMMENT_LINE = Regex("""^\s*<!--.*-->\s*$""")
private val MD_LINK_TARGET = Regex("""\([^)\r\n]*\)""")
private val LATIN_WORD = Regex("""[A-Za-z0-9_]+(?:['’-][A-Za-z0-9_]+)*""")

/** Backstage "Review" ("复习") pane showing all recognition-enabled notebooks and a read-only Markdown reader. */
@Composable
fun ReviewPane(
    editor: Editor,
    compact: Boolean,
    sidebarOpen: Boolean,
    onShowSidebar: () -> Unit,
    onBackToHome: () -> Unit,
    onOpenPreferences: () -> Unit,
) {
    val syncManager = editor.noteSyncManager
    val version = syncManager.syncVersion
    var refreshTick by remember { mutableIntStateOf(0) }
    val notebooks = remember(version, refreshTick) { syncManager.listReviewNotebooks() }
    var selectedNoteKey by remember { mutableStateOf<String?>(null) }
    var editingConfigFor by remember { mutableStateOf<NoteSyncConfig?>(null) }

    val selected = selectedNoteKey?.let { key -> notebooks.firstOrNull { it.config.noteKey == key } }
    if (selectedNoteKey != null && selected == null) {
        selectedNoteKey = null
    }

    val prefs = editor.preferences
    val apiReady = prefs.visionApiUrl.isNotBlank() && prefs.visionApiKey.isNotBlank() && prefs.visionModelId.isNotBlank()

    editingConfigFor?.let { cfg ->
        val liveCfg = syncManager.configFor(cfg.noteKey) ?: cfg
        NoteSyncSettingsDialog(
            initial = liveCfg,
            globalPrefs = prefs,
            apiReady = apiReady,
            activeState = syncManager.activeStateOf(cfg.noteKey),
            onDismiss = { editingConfigFor = null },
            onSave = { syncManager.saveConfig(it) },
            onRecognizeNow = { syncManager.enqueueSync(cfg.noteKey, forceReRecognize = false) },
            onReRecognizeAll = { syncManager.enqueueSync(cfg.noteKey, forceReRecognize = true) },
            onGitSync = { force -> syncManager.enqueueGitSync(cfg.noteKey, force = force) },
        )
    }

    if (selected != null) {
        BackHandler { selectedNoteKey = null }
        ReviewReaderView(
            info = selected,
            version = version + refreshTick,
            compact = compact,
            onBack = { selectedNoteKey = null },
            onOpenSettings = { editingConfigFor = selected.config },
            onRecognizeNow = { syncManager.enqueueSync(selected.config.noteKey, forceReRecognize = false) },
            onGitSync = { force -> syncManager.enqueueGitSync(selected.config.noteKey, force = force) },
        )
    } else {
        ReviewListView(
            notebooks = notebooks,
            apiReady = apiReady,
            compact = compact,
            sidebarOpen = sidebarOpen,
            onShowSidebar = onShowSidebar,
            onBackToHome = onBackToHome,
            onOpenPreferences = onOpenPreferences,
            onSelect = { selectedNoteKey = it.config.noteKey },
            onOpenSettings = { editingConfigFor = it.config },
            onGitSync = { info, force -> syncManager.enqueueGitSync(info.config.noteKey, force = force) },
            onRefresh = {
                syncManager.checkScheduledSyncs()
                refreshTick++
            },
        )
    }
}

@Composable
private fun ReviewListView(
    notebooks: List<ReviewNotebookInfo>,
    apiReady: Boolean,
    compact: Boolean,
    sidebarOpen: Boolean,
    onShowSidebar: () -> Unit,
    onBackToHome: () -> Unit,
    onOpenPreferences: () -> Unit,
    onSelect: (ReviewNotebookInfo) -> Unit,
    onOpenSettings: (ReviewNotebookInfo) -> Unit,
    onGitSync: (ReviewNotebookInfo, Boolean) -> Unit,
    onRefresh: () -> Unit,
) {
    val palette = LocalPalette.current
    Column(Modifier.fillMaxSize()) {
        Row(
            Modifier.fillMaxWidth().padding(bottom = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (compact) {
                IconButton(onClick = onBackToHome) {
                    Icon(XnotesIcons.prev, stringResource(R.string.back_to_home), tint = palette.text.toComposeColor())
                }
            } else if (!sidebarOpen) {
                IconButton(onClick = onShowSidebar) {
                    Icon(XnotesIcons.menu, stringResource(R.string.show_sidebar), tint = palette.text.toComposeColor())
                }
            }
            Text(
                stringResource(R.string.review),
                color = palette.text.toComposeColor(),
                fontSize = 22.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.weight(1f).padding(start = 4.dp),
            )
            TextButton(onClick = onRefresh) {
                Text(stringResource(R.string.review_refresh), fontSize = 13.sp, maxLines = 1)
            }
            TextButton(onClick = onOpenPreferences) {
                Icon(
                    XnotesIcons.sliders,
                    contentDescription = null,
                    tint = if (apiReady) palette.textDim.toComposeColor() else palette.accent.toComposeColor(),
                    modifier = Modifier.size(16.dp),
                )
                Spacer(Modifier.width(5.dp))
                Text(
                    stringResource(if (apiReady) R.string.review_vision_git_settings else R.string.review_configure_api),
                    color = if (apiReady) palette.text.toComposeColor() else palette.accent.toComposeColor(),
                    fontSize = 13.sp,
                    maxLines = 1,
                )
            }
        }

        if (notebooks.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Column(
                    Modifier.widthIn(max = 420.dp).padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Icon(
                        XnotesIcons.bookOpen,
                        contentDescription = null,
                        tint = palette.textDim.toComposeColor(),
                        modifier = Modifier.size(44.dp),
                    )
                    Text(
                        stringResource(R.string.review_empty_title),
                        color = palette.text.toComposeColor(),
                        fontSize = 17.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        stringResource(R.string.review_empty_body),
                        color = palette.textDim.toComposeColor(),
                        fontSize = 13.sp,
                        lineHeight = 19.sp,
                    )
                    if (!apiReady) {
                        Spacer(Modifier.height(4.dp))
                        OutlinedButton(onClick = onOpenPreferences) {
                            Text(stringResource(R.string.review_configure_api))
                        }
                    }
                }
            }
        } else {
            LazyColumn(
                Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                items(notebooks, key = { it.config.noteKey }) { info ->
                    ReviewNotebookCard(
                        info = info,
                        onOpen = { onSelect(info) },
                        onSettings = { onOpenSettings(info) },
                        onGitSync = { force -> onGitSync(info, force) },
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ReviewNotebookCard(
    info: ReviewNotebookInfo,
    onOpen: () -> Unit,
    onSettings: () -> Unit,
    onGitSync: (Boolean) -> Unit,
) {
    val palette = LocalPalette.current
    val shape = MaterialTheme.shapes.medium
    val cfg = info.config

    Column(
        Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(palette.surface.toComposeColor())
            .border(1.dp, (if (cfg.gitConflict) palette.accent else palette.border).toComposeColor(), shape)
            .clickable(onClick = onOpen)
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Icon(XnotesIcons.bookOpen, contentDescription = null, tint = palette.accent.toComposeColor(), modifier = Modifier.size(20.dp))
            Text(
                cfg.docTitle,
                color = palette.text.toComposeColor(),
                fontSize = 16.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            StatusBadge(info)
        }

        FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(info.markdownFileName, color = palette.textDim.toComposeColor(), fontSize = 12.sp)
            Text(stringResource(R.string.review_pages_summary, info.pageCount), color = palette.textDim.toComposeColor(), fontSize = 12.sp)
            if (info.pendingPages > 0) {
                Text(stringResource(R.string.review_pending_summary, info.pendingPages), color = CONFLICT_COLOR, fontSize = 12.sp)
            }
            if (cfg.recognitionEnabled && cfg.gitEnabled && cfg.gitRepoUrl.isNotBlank()) {
                Text("Git: ${cfg.gitTargetDir}", color = palette.textDim.toComposeColor(), fontSize = 12.sp)
            }
        }

        if (cfg.gitConflict && !cfg.conflictMessage.isNullOrBlank()) {
            Text(cfg.conflictMessage, color = CONFLICT_COLOR, fontSize = 12.sp, lineHeight = 16.sp)
        } else if (!cfg.lastError.isNullOrBlank()) {
            Text(cfg.lastError, color = ERROR_COLOR, fontSize = 12.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }

        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = onSettings) {
                Text(stringResource(R.string.review_open_settings), fontSize = 12.sp)
            }
            if (cfg.recognitionEnabled && cfg.gitEnabled && cfg.gitRepoUrl.isNotBlank()) {
                TextButton(enabled = info.activeState == ActiveSyncState.IDLE, onClick = { onGitSync(false) }) {
                    Text(stringResource(R.string.sync_git_now), fontSize = 12.sp)
                }
                if (cfg.gitConflict) {
                    TextButton(enabled = info.activeState == ActiveSyncState.IDLE, onClick = { onGitSync(true) }) {
                        Text(stringResource(R.string.sync_force_sync), color = CONFLICT_COLOR, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }
    }
}

@Composable
private fun StatusBadge(info: ReviewNotebookInfo) {
    val (label, color) = when {
        info.activeState == ActiveSyncState.RECOGNIZING -> stringResource(R.string.sync_status_recognizing) to LocalPalette.current.accent.toComposeColor()
        info.activeState == ActiveSyncState.SYNCING_GIT -> stringResource(R.string.sync_status_syncing) to LocalPalette.current.accent.toComposeColor()
        info.config.gitConflict -> stringResource(R.string.sync_status_conflict) to CONFLICT_COLOR
        !info.config.lastError.isNullOrBlank() -> stringResource(R.string.sync_status_error) to ERROR_COLOR
        info.pendingPages > 0 -> stringResource(R.string.sync_status_pending) to CONFLICT_COLOR
        info.markdownFile != null -> stringResource(R.string.sync_status_synced) to OK_COLOR
        else -> stringResource(R.string.sync_status_idle) to LocalPalette.current.textDim.toComposeColor()
    }
    Box(
        Modifier
            .clip(RoundedCornerShape(999.dp))
            .background(color.copy(alpha = 0.14f))
            .border(1.dp, color.copy(alpha = 0.35f), RoundedCornerShape(999.dp))
            .padding(horizontal = 10.dp, vertical = 3.dp),
    ) {
        Text(label, color = color, fontSize = 11.sp, fontWeight = FontWeight.Medium)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ReviewReaderView(
    info: ReviewNotebookInfo,
    version: Int,
    compact: Boolean,
    onBack: () -> Unit,
    onOpenSettings: () -> Unit,
    onRecognizeNow: () -> Unit,
    onGitSync: (Boolean) -> Unit,
) {
    val palette = LocalPalette.current
    val mdFile = info.markdownFile
    val markdown by produceState(initialValue = "", key1 = mdFile?.absolutePath, key2 = version, key3 = mdFile?.lastModified()) {
        value = withContext(Dispatchers.IO) {
            if (mdFile != null && mdFile.exists()) runCatching { mdFile.readText(Charsets.UTF_8) }.getOrDefault("")
            else ""
        }
    }
    val cleanMarkdown = remember(markdown) { MarkdownPageStore.stripPageMarkers(markdown) }
    val doc = remember(cleanMarkdown) { MarkdownParser.parseDocument(cleanMarkdown) }
    val wordCount = remember(cleanMarkdown) { countReadableUnits(cleanMarkdown) }
    val hideTitleHeading = remember(doc, info.config.docTitle) {
        val first = doc.firstChild
        first is Heading && first.level == 1 &&
            collectPlainText(first).trim().equals(info.config.docTitle.trim(), ignoreCase = true)
    }

    Column(Modifier.fillMaxSize()) {
        Row(
            Modifier.fillMaxWidth().padding(bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onBack) {
                Icon(XnotesIcons.prev, stringResource(R.string.back), tint = palette.text.toComposeColor())
            }
            Text(
                info.markdownFileName,
                color = palette.textDim.toComposeColor(),
                fontSize = 12.5.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f).padding(horizontal = 4.dp),
            )
            StatusBadge(info)
            Spacer(Modifier.width(4.dp))
            TextButton(enabled = info.activeState == ActiveSyncState.IDLE, onClick = onRecognizeNow) {
                Text(stringResource(R.string.sync_recognize_now), fontSize = 12.sp, maxLines = 1)
            }
            if (info.config.recognitionEnabled && info.config.gitEnabled && info.config.gitRepoUrl.isNotBlank()) {
                TextButton(enabled = info.activeState == ActiveSyncState.IDLE, onClick = { onGitSync(false) }) {
                    Text(stringResource(R.string.sync_git_now), fontSize = 12.sp, maxLines = 1)
                }
            }
            IconButton(onClick = onOpenSettings) {
                Icon(XnotesIcons.settings, stringResource(R.string.review_open_settings), tint = palette.text.toComposeColor())
            }
        }

        if (info.config.gitConflict) {
            ConflictBanner(
                message = info.config.conflictMessage ?: stringResource(R.string.sync_conflict_help),
                enabled = info.activeState == ActiveSyncState.IDLE,
                onForceSync = { onGitSync(true) },
            )
            Spacer(Modifier.height(8.dp))
        } else if (!info.config.lastError.isNullOrBlank()) {
            Text(
                info.config.lastError,
                color = ERROR_COLOR,
                fontSize = 12.sp,
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(MaterialTheme.shapes.small)
                    .background(ERROR_COLOR.copy(alpha = 0.08f))
                    .padding(10.dp),
            )
            Spacer(Modifier.height(8.dp))
        }

        HorizontalDivider(color = palette.border.toComposeColor().copy(alpha = 0.6f))

        if (cleanMarkdown.isBlank()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(
                    stringResource(R.string.review_no_markdown),
                    color = palette.textDim.toComposeColor(),
                    fontSize = 14.sp,
                )
            }
        } else {
            Box(
                Modifier
                    .fillMaxSize()
                    .background(palette.bg.toComposeColor())
                    .verticalScroll(rememberScrollState()),
                contentAlignment = Alignment.TopCenter,
            ) {
                SelectionContainer {
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .widthIn(max = 760.dp)
                            .padding(
                                start = if (compact) 20.dp else 44.dp,
                                end = if (compact) 20.dp else 44.dp,
                                top = 28.dp,
                                bottom = 72.dp,
                            ),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        if (!hideTitleHeading) {
                            Text(
                                info.config.docTitle,
                                color = palette.text.toComposeColor(),
                                fontSize = if (compact) 25.sp else 30.sp,
                                fontWeight = FontWeight.Bold,
                                lineHeight = if (compact) 32.sp else 38.sp,
                            )
                        }
                        // Obsidian-style quiet document metadata strip.
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(14.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Text(
                                stringResource(R.string.review_word_count, wordCount),
                                color = palette.textDim.toComposeColor(),
                                fontSize = 12.sp,
                            )
                            if (info.updatedMs > 0L) {
                                Text(
                                    formatTime(info.updatedMs),
                                    color = palette.textDim.toComposeColor(),
                                    fontSize = 12.sp,
                                )
                            }
                            if (info.config.recognitionEnabled && info.config.gitEnabled && info.config.gitRepoUrl.isNotBlank()) {
                                Text(
                                    "Git · ${info.config.gitTargetDir}",
                                    color = palette.textDim.toComposeColor(),
                                    fontSize = 12.sp,
                                )
                            }
                        }
                        HorizontalDivider(color = palette.border.toComposeColor().copy(alpha = 0.45f))
                        Spacer(Modifier.height(2.dp))
                        RenderBlockChildren(doc, info.noteDir, indentLevel = 0, parentTaskChecked = false)
                    }
                }
            }
        }
    }
}

@Composable
private fun ConflictBanner(message: String, enabled: Boolean, onForceSync: () -> Unit) {
    val shape = MaterialTheme.shapes.small
    Column(
        Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(CONFLICT_COLOR.copy(alpha = 0.12f))
            .border(1.dp, CONFLICT_COLOR.copy(alpha = 0.45f), shape)
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(stringResource(R.string.sync_conflict_title), color = CONFLICT_COLOR, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
        Text(message, color = LocalPalette.current.text.toComposeColor(), fontSize = 12.sp, lineHeight = 17.sp)
        TextButton(enabled = enabled, onClick = onForceSync) {
            Text(stringResource(R.string.sync_force_sync), color = CONFLICT_COLOR, fontWeight = FontWeight.Bold, fontSize = 13.sp)
        }
    }
}

// --- Shared Git guide & interval controls ---

/** Compact "?" button that opens a concise dialog explaining each Git sync setting. */
@Composable
internal fun GitSyncGuideButton() {
    var open by remember { mutableStateOf(false) }
    val palette = LocalPalette.current
    IconButton(
        onClick = { open = true },
        modifier = Modifier.size(32.dp),
    ) {
        Icon(
            XnotesIcons.help,
            contentDescription = stringResource(R.string.git_guide_button),
            tint = palette.textDim.toComposeColor(),
            modifier = Modifier.size(18.dp),
        )
    }
    if (open) {
        AlertDialog(
            onDismissRequest = { open = false },
            title = { Text(stringResource(R.string.git_guide_title)) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    Text(
                        stringResource(R.string.git_guide_body),
                        color = palette.text.toComposeColor(),
                        fontSize = 13.sp,
                        lineHeight = 20.sp,
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = { open = false }) {
                    Text(stringResource(R.string.sync_close))
                }
            },
        )
    }
}

/** Positive integer input row ("Every [N] unit") used by both Preferences and per-note sync settings. */
@Composable
internal fun IntervalCountRow(
    value: Int,
    unit: String,
    onValueChange: (Int) -> Unit,
) {
    val palette = LocalPalette.current
    var text by remember { mutableStateOf(value.coerceIn(1, SyncSchedule.MAX_INTERVAL_VALUE).toString()) }
    LaunchedEffect(value) {
        if (text.toIntOrNull() != value) text = value.coerceIn(1, SyncSchedule.MAX_INTERVAL_VALUE).toString()
    }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            stringResource(R.string.sync_interval_every),
            color = palette.textDim.toComposeColor(),
            fontSize = 13.sp,
        )
        OutlinedTextField(
            value = text,
            onValueChange = { raw ->
                val digits = raw.filter { it.isDigit() }.take(3)
                text = digits
                digits.toIntOrNull()?.takeIf { it >= 1 }?.let {
                    onValueChange(it.coerceIn(1, SyncSchedule.MAX_INTERVAL_VALUE))
                }
            },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Done),
            modifier = Modifier.width(84.dp),
        )
        Text(
            unit,
            color = palette.text.toComposeColor(),
            fontSize = 13.sp,
        )
    }
}

@Composable
private fun formatVisionInterval(mode: VisionIntervalMode, value: Int): String = when (mode) {
    VisionIntervalMode.INCREMENTS -> stringResource(R.string.sync_interval_increments_summary, value.coerceAtLeast(1))
    VisionIntervalMode.HOURS -> stringResource(R.string.sync_interval_hours_summary, value.coerceAtLeast(1))
    VisionIntervalMode.DAYS -> stringResource(R.string.sync_interval_days_summary, value.coerceAtLeast(1))
}

@Composable
private fun formatGitInterval(mode: GitIntervalMode, value: Int): String = when (mode) {
    GitIntervalMode.FOLLOW_VISION -> stringResource(R.string.sync_interval_follow_summary)
    GitIntervalMode.HOURS -> stringResource(R.string.sync_interval_hours_summary, value.coerceAtLeast(1))
    GitIntervalMode.DAYS -> stringResource(R.string.sync_interval_days_summary, value.coerceAtLeast(1))
}

// --- Shared per-notebook sync configuration editor & dialog ---

@Composable
internal fun NoteSyncSettingsDialog(
    initial: NoteSyncConfig,
    globalPrefs: Preferences,
    apiReady: Boolean,
    activeState: ActiveSyncState,
    onDismiss: () -> Unit,
    onSave: (NoteSyncConfig) -> Unit,
    onRecognizeNow: () -> Unit,
    onReRecognizeAll: () -> Unit,
    onGitSync: (Boolean) -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.sync_title)) },
        text = {
            Column(
                Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                NoteSyncSettingsEditor(
                    initial = initial,
                    globalPrefs = globalPrefs,
                    apiReady = apiReady,
                    activeState = activeState,
                    onSave = onSave,
                    onRecognizeNow = onRecognizeNow,
                    onReRecognizeAll = onReRecognizeAll,
                    onGitSync = onGitSync,
                )
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.sync_close))
            }
        },
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun NoteSyncSettingsEditor(
    initial: NoteSyncConfig,
    globalPrefs: Preferences,
    apiReady: Boolean,
    activeState: ActiveSyncState,
    onSave: (NoteSyncConfig) -> Unit,
    onRecognizeNow: () -> Unit,
    onReRecognizeAll: () -> Unit,
    onGitSync: (Boolean) -> Unit,
) {
    val palette = LocalPalette.current
    var recEnabled by remember(initial.noteKey) { mutableStateOf(initial.recognitionEnabled) }
    var gitEnabled by remember(initial.noteKey) { mutableStateOf(initial.recognitionEnabled && initial.gitEnabled) }
    var repoUrl by remember(initial.noteKey) { mutableStateOf(initial.gitRepoUrl) }
    var targetDir by remember(initial.noteKey) { mutableStateOf(initial.gitTargetDir) }
    var branch by remember(initial.noteKey) { mutableStateOf(initial.gitBranch) }
    var tokenOverride by remember(initial.noteKey) { mutableStateOf(initial.gitTokenOverride) }
    var visionMode by remember(initial.noteKey) { mutableStateOf(initial.visionIntervalMode) }
    var visionValue by remember(initial.noteKey) { mutableIntStateOf(initial.visionIntervalValue) }
    var gitMode by remember(initial.noteKey) { mutableStateOf(initial.gitIntervalMode) }
    var gitValue by remember(initial.noteKey) { mutableIntStateOf(initial.gitIntervalValue) }
    var showToken by remember { mutableStateOf(false) }

    val targetDirError = remember(targetDir) {
        runCatching { GitPathResolver.resolveTargetDir(targetDir) }.exceptionOrNull()?.message
    }

    fun persist(
        rec: Boolean = recEnabled,
        git: Boolean = gitEnabled,
        url: String = repoUrl,
        dir: String = targetDir,
        br: String = branch,
        tok: String = tokenOverride,
        vMode: VisionIntervalMode? = visionMode,
        vVal: Int = visionValue,
        gMode: GitIntervalMode? = gitMode,
        gVal: Int = gitValue,
    ) {
        val safeGit = if (rec) git else false
        onSave(
            initial.copy(
                recognitionEnabled = rec,
                gitEnabled = safeGit,
                gitRepoUrl = url.trim(),
                gitTargetDir = dir.trim().ifEmpty { "~" },
                gitBranch = br.trim(),
                gitTokenOverride = tok.trim(),
                visionIntervalMode = vMode,
                visionIntervalValue = vVal.coerceIn(1, SyncSchedule.MAX_INTERVAL_VALUE),
                gitIntervalMode = gMode,
                gitIntervalValue = gVal.coerceIn(1, SyncSchedule.MAX_INTERVAL_VALUE),
            ).normalized(),
        )
    }

    val busy = activeState != ActiveSyncState.IDLE

    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(
            stringResource(R.string.sync_enable_recognition),
            color = palette.text.toComposeColor(),
            fontSize = 14.sp,
            fontWeight = FontWeight.Medium,
            modifier = Modifier.weight(1f),
        )
        Switch(checked = recEnabled, onCheckedChange = {
            recEnabled = it
            if (!it) gitEnabled = false
            persist(rec = it, git = if (it) gitEnabled else false)
        })
    }
    Text(stringResource(R.string.sync_recognition_help), color = palette.textDim.toComposeColor(), fontSize = 12.sp, lineHeight = 17.sp)

    if (!apiReady && recEnabled) {
        Text(stringResource(R.string.sync_api_not_configured), color = CONFLICT_COLOR, fontSize = 12.sp, lineHeight = 17.sp)
    }

    if (recEnabled) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            OutlinedButton(enabled = !busy && apiReady, onClick = { persist(); onRecognizeNow() }) {
                Text(stringResource(R.string.sync_recognize_now), fontSize = 12.sp)
            }
            OutlinedButton(enabled = !busy && apiReady, onClick = { persist(); onReRecognizeAll() }) {
                Text(stringResource(R.string.sync_rerecognize_all), fontSize = 12.sp)
            }
        }

        Spacer(Modifier.height(2.dp))
        Text(stringResource(R.string.sync_vision_interval), color = palette.text.toComposeColor(), fontSize = 12.5.sp, fontWeight = FontWeight.Medium)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            PanelChip(stringResource(R.string.sync_interval_global), selected = visionMode == null) {
                visionMode = null
                persist(vMode = null)
            }
            PanelChip(stringResource(R.string.sync_interval_increments), selected = visionMode == VisionIntervalMode.INCREMENTS) {
                visionMode = VisionIntervalMode.INCREMENTS
                persist(vMode = VisionIntervalMode.INCREMENTS)
            }
            PanelChip(stringResource(R.string.sync_interval_hours), selected = visionMode == VisionIntervalMode.HOURS) {
                visionMode = VisionIntervalMode.HOURS
                persist(vMode = VisionIntervalMode.HOURS)
            }
            PanelChip(stringResource(R.string.sync_interval_days), selected = visionMode == VisionIntervalMode.DAYS) {
                visionMode = VisionIntervalMode.DAYS
                persist(vMode = VisionIntervalMode.DAYS)
            }
        }
        val activeVisionMode = visionMode
        if (activeVisionMode == null) {
            Text(
                stringResource(R.string.sync_interval_global_summary, formatVisionInterval(globalPrefs.visionIntervalMode, globalPrefs.visionIntervalValue)),
                color = palette.textDim.toComposeColor(),
                fontSize = 11.5.sp,
            )
        } else {
            IntervalCountRow(
                value = visionValue,
                unit = stringResource(
                    when (activeVisionMode) {
                        VisionIntervalMode.INCREMENTS -> R.string.sync_interval_unit_increments
                        VisionIntervalMode.HOURS -> R.string.sync_interval_unit_hours
                        VisionIntervalMode.DAYS -> R.string.sync_interval_unit_days
                    },
                ),
                onValueChange = { next ->
                    visionValue = next
                    persist(vVal = next)
                },
            )
        }
    }

    if (initial.lastVisionSyncMs > 0L) {
        Text(
            stringResource(R.string.sync_last_vision, formatTime(initial.lastVisionSyncMs)),
            color = palette.textDim.toComposeColor(),
            fontSize = 11.sp,
        )
    }

    HorizontalDivider(color = palette.border.toComposeColor())

    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Row(
            modifier = Modifier.weight(1f),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                stringResource(R.string.sync_enable_git),
                color = if (recEnabled) palette.text.toComposeColor() else palette.textDim.toComposeColor(),
                fontSize = 14.sp,
                fontWeight = FontWeight.Medium,
            )
            GitSyncGuideButton()
        }
        Switch(
            checked = recEnabled && gitEnabled,
            enabled = recEnabled,
            onCheckedChange = {
                if (!recEnabled) return@Switch
                gitEnabled = it
                persist(git = it)
            },
        )
    }

    if (!recEnabled) {
        Text(
            stringResource(R.string.sync_git_requires_recognition),
            color = palette.textDim.toComposeColor(),
            fontSize = 12.sp,
            lineHeight = 16.sp,
        )
    } else if (gitEnabled) {
        OutlinedTextField(
            value = repoUrl,
            onValueChange = { repoUrl = it; persist(url = it) },
            label = { Text(stringResource(R.string.sync_git_repo_url)) },
            placeholder = { Text(stringResource(R.string.sync_git_repo_url_hint)) },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Next),
            modifier = Modifier.fillMaxWidth(),
        )
        OutlinedTextField(
            value = targetDir,
            onValueChange = { targetDir = it; persist(dir = it) },
            label = { Text(stringResource(R.string.sync_git_target_dir)) },
            isError = targetDirError != null,
            supportingText = targetDirError?.let { msg -> { Text(stringResource(R.string.sync_invalid_target_dir, msg)) } },
            singleLine = true,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
            modifier = Modifier.fillMaxWidth(),
        )
        OutlinedTextField(
            value = branch,
            onValueChange = { branch = it; persist(br = it) },
            label = { Text(stringResource(R.string.sync_git_branch)) },
            placeholder = { Text(stringResource(R.string.sync_git_branch_hint)) },
            singleLine = true,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
            modifier = Modifier.fillMaxWidth(),
        )
        OutlinedTextField(
            value = tokenOverride,
            onValueChange = { tokenOverride = it; persist(tok = it) },
            label = { Text(stringResource(R.string.sync_git_token_override)) },
            singleLine = true,
            visualTransformation = if (showToken) VisualTransformation.None else PasswordVisualTransformation(),
            trailingIcon = {
                TextButton(onClick = { showToken = !showToken }) {
                    Text(stringResource(if (showToken) R.string.hide_secret else R.string.show_secret), fontSize = 12.sp)
                }
            },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done),
            modifier = Modifier.fillMaxWidth(),
        )

        Spacer(Modifier.height(2.dp))
        Text(stringResource(R.string.sync_git_interval), color = palette.text.toComposeColor(), fontSize = 12.5.sp, fontWeight = FontWeight.Medium)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            PanelChip(stringResource(R.string.sync_interval_global), selected = gitMode == null) {
                gitMode = null
                persist(gMode = null)
            }
            PanelChip(stringResource(R.string.sync_interval_follow_vision), selected = gitMode == GitIntervalMode.FOLLOW_VISION) {
                gitMode = GitIntervalMode.FOLLOW_VISION
                persist(gMode = GitIntervalMode.FOLLOW_VISION)
            }
            PanelChip(stringResource(R.string.sync_interval_hours), selected = gitMode == GitIntervalMode.HOURS) {
                gitMode = GitIntervalMode.HOURS
                persist(gMode = GitIntervalMode.HOURS)
            }
            PanelChip(stringResource(R.string.sync_interval_days), selected = gitMode == GitIntervalMode.DAYS) {
                gitMode = GitIntervalMode.DAYS
                persist(gMode = GitIntervalMode.DAYS)
            }
        }
        val activeGitMode = gitMode
        if (activeGitMode == null) {
            Text(
                stringResource(R.string.sync_interval_global_summary, formatGitInterval(globalPrefs.gitIntervalMode, globalPrefs.gitIntervalValue)),
                color = palette.textDim.toComposeColor(),
                fontSize = 11.5.sp,
            )
        } else if (activeGitMode == GitIntervalMode.HOURS || activeGitMode == GitIntervalMode.DAYS) {
            IntervalCountRow(
                value = gitValue,
                unit = stringResource(
                    if (activeGitMode == GitIntervalMode.HOURS) R.string.sync_interval_unit_hours
                    else R.string.sync_interval_unit_days,
                ),
                onValueChange = { next ->
                    gitValue = next
                    persist(gVal = next)
                },
            )
        }

        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            OutlinedButton(
                enabled = !busy && repoUrl.isNotBlank() && targetDirError == null,
                onClick = { persist(); onGitSync(false) },
            ) {
                Text(stringResource(R.string.sync_git_now), fontSize = 12.sp)
            }
            if (initial.gitConflict) {
                OutlinedButton(
                    enabled = !busy && repoUrl.isNotBlank() && targetDirError == null,
                    onClick = { persist(); onGitSync(true) },
                ) {
                    Text(stringResource(R.string.sync_force_sync), color = CONFLICT_COLOR, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                }
            }
        }
        if (initial.lastGitSyncMs > 0L) {
            Text(
                stringResource(R.string.sync_last_git, formatTime(initial.lastGitSyncMs)),
                color = palette.textDim.toComposeColor(),
                fontSize = 11.sp,
            )
        }
    }

    if (activeState == ActiveSyncState.RECOGNIZING) {
        Text(stringResource(R.string.sync_status_recognizing), color = palette.accent.toComposeColor(), fontSize = 12.sp)
    } else if (activeState == ActiveSyncState.SYNCING_GIT) {
        Text(stringResource(R.string.sync_status_syncing), color = palette.accent.toComposeColor(), fontSize = 12.sp)
    } else if (recEnabled && initial.gitConflict) {
        ConflictBanner(
            message = initial.conflictMessage ?: stringResource(R.string.sync_conflict_help),
            enabled = repoUrl.isNotBlank() && targetDirError == null,
            onForceSync = { persist(); onGitSync(true) },
        )
    } else if (!initial.lastError.isNullOrBlank()) {
        Text(initial.lastError, color = ERROR_COLOR, fontSize = 12.sp, lineHeight = 16.sp)
    }
}

private fun formatTime(ms: Long): String =
    DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(ms))

// --- Obsidian-style Read-only Markdown AST Renderer ---

@Composable
private fun RenderBlockChildren(
    parent: Node,
    noteDir: File,
    indentLevel: Int,
    parentTaskChecked: Boolean = false,
) {
    var child = parent.firstChild
    while (child != null) {
        RenderBlock(child, noteDir, indentLevel, parentTaskChecked)
        child = child.next
    }
}

@Composable
private fun RenderBlock(
    node: Node,
    noteDir: File,
    indentLevel: Int,
    parentTaskChecked: Boolean,
) {
    val palette = LocalPalette.current
    when (node) {
        is HtmlBlock -> {
            // Hide internal page markers and HTML comments in reading view.
            val visibleLines = node.literal
                .replace("\r\n", "\n")
                .split('\n')
                .filterNot {
                    it.isBlank() ||
                        MarkdownPageStore.parseOpenMarker(it) != null ||
                        MarkdownPageStore.parseCloseMarker(it) != null ||
                        HTML_COMMENT_LINE.matches(it)
                }
            if (visibleLines.isNotEmpty()) {
                Text(
                    visibleLines.joinToString("\n"),
                    color = palette.textDim.toComposeColor(),
                    fontSize = 13.sp,
                    fontFamily = FontFamily.Monospace,
                    lineHeight = 19.sp,
                )
            }
        }
        is Heading -> {
            val (size, weight, topPad) = when (node.level) {
                1 -> Triple(24f, FontWeight.ExtraBold, 14.dp)
                2 -> Triple(20f, FontWeight.Bold, 12.dp)
                3 -> Triple(17.5f, FontWeight.SemiBold, 8.dp)
                4 -> Triple(15.5f, FontWeight.SemiBold, 6.dp)
                5 -> Triple(14.5f, FontWeight.SemiBold, 4.dp)
                else -> Triple(13.5f, FontWeight.Medium, 4.dp)
            }
            Column(Modifier.fillMaxWidth().padding(top = topPad), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                RichInlineParagraph(
                    node = node,
                    noteDir = noteDir,
                    fontSizeSp = size,
                    baseWeight = weight,
                    baseColor = if (node.level == 6) palette.textDim.toComposeColor() else palette.text.toComposeColor(),
                    lineHeightMultiplier = 1.32f,
                )
                if (node.level <= 2) {
                    HorizontalDivider(color = palette.border.toComposeColor().copy(alpha = 0.55f))
                }
            }
        }
        is MarkdownParser.MathBlock -> {
            MathBlockView(node.latex, fontSizePt = 16.5)
        }
        is MdParagraph -> {
            val lone = node.firstChild?.takeIf { it.next == null }
            when {
                lone is MarkdownParser.MathInline && lone.display -> MathBlockView(lone.latex, fontSizePt = 16.5)
                lone is MdImage -> LocalFigureView(noteDir, lone.destination, imageAltText(lone))
                else -> RichInlineParagraph(
                    node = node,
                    noteDir = noteDir,
                    fontSizeSp = 15.5f,
                    baseWeight = FontWeight.Normal,
                    baseColor = if (parentTaskChecked) palette.textDim.toComposeColor() else palette.text.toComposeColor(),
                    strikeThrough = parentTaskChecked,
                )
            }
        }
        is FencedCodeBlock -> CodeBlockView(node.literal.removeSuffix("\n"), node.info.orEmpty().trim())
        is IndentedCodeBlock -> CodeBlockView(node.literal.removeSuffix("\n"), "")
        is BulletList -> {
            val bulletGlyph = when (indentLevel % 3) {
                0 -> "•"
                1 -> "◦"
                else -> "▪"
            }
            Column(
                verticalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.padding(start = (if (indentLevel > 0) 20 else 4).dp),
            ) {
                var item = node.firstChild
                while (item != null) {
                    if (item is ListItem) {
                        val task = item.firstChild as? TaskListItemMarker
                        val checked = task?.isChecked == true
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
                            if (task != null) {
                                TaskCheckBadge(checked)
                                Spacer(Modifier.width(9.dp))
                            } else {
                                Text(
                                    bulletGlyph,
                                    color = palette.accent.toComposeColor(),
                                    fontSize = 15.5.sp,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.width(18.dp).padding(top = 1.dp),
                                )
                            }
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                RenderBlockChildren(item, noteDir, indentLevel + 1, parentTaskChecked = checked)
                            }
                        }
                    }
                    item = item.next
                }
            }
        }
        is OrderedList -> {
            var num = node.markerStartNumber ?: 1
            Column(
                verticalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.padding(start = (if (indentLevel > 0) 20 else 4).dp),
            ) {
                var item = node.firstChild
                while (item != null) {
                    if (item is ListItem) {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
                            Text(
                                "$num.",
                                color = palette.accent.toComposeColor(),
                                fontSize = 14.5.sp,
                                fontWeight = FontWeight.Medium,
                                modifier = Modifier.width(26.dp).padding(top = 1.5.dp),
                            )
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                RenderBlockChildren(item, noteDir, indentLevel + 1, parentTaskChecked = false)
                            }
                        }
                        num++
                    }
                    item = item.next
                }
            }
        }
        is BlockQuote -> {
            val accent = palette.accent.toComposeColor()
            val surface = palette.surface.toComposeColor().copy(alpha = 0.65f)
            val shape = RoundedCornerShape(topEnd = 8.dp, bottomEnd = 8.dp)
            Column(
                Modifier
                    .fillMaxWidth()
                    .clip(shape)
                    .background(surface)
                    .drawBehind {
                        val barW = 3.dp.toPx()
                        drawRect(color = accent, topLeft = Offset.Zero, size = Size(barW, size.height))
                    }
                    .padding(start = 16.dp, end = 14.dp, top = 10.dp, bottom = 10.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                RenderBlockChildren(node, noteDir, indentLevel, parentTaskChecked = false)
            }
        }
        is Alert -> {
            val (accent, icon) = calloutStyle(node.type, palette.accent.toComposeColor())
            val shape = RoundedCornerShape(8.dp)
            Column(
                Modifier
                    .fillMaxWidth()
                    .clip(shape)
                    .background(accent.copy(alpha = 0.08f))
                    .drawBehind {
                        val barW = 3.5.dp.toPx()
                        drawRect(color = accent, topLeft = Offset.Zero, size = Size(barW, size.height))
                    }
                    .padding(start = 16.dp, end = 14.dp, top = 11.dp, bottom = 12.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Icon(icon, contentDescription = null, tint = accent, modifier = Modifier.size(16.dp))
                    Text(
                        node.type.uppercase(),
                        color = accent,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                    )
                }
                RenderBlockChildren(node, noteDir, indentLevel, parentTaskChecked = false)
            }
        }
        is ThematicBreak -> HorizontalDivider(
            color = palette.border.toComposeColor().copy(alpha = 0.65f),
            modifier = Modifier.padding(vertical = 8.dp),
        )
        is TableBlock -> TableBlockView(node, noteDir)
        else -> {
            if (node.firstChild != null) RenderBlockChildren(node, noteDir, indentLevel, parentTaskChecked)
        }
    }
}

private fun calloutStyle(type: String, fallback: Color): Pair<Color, ImageVector> = when (type.uppercase()) {
    "TIP", "HINT" -> Color(0xFF10B981) to XnotesIcons.idea
    "WARNING", "ATTENTION" -> CONFLICT_COLOR to XnotesIcons.info
    "CAUTION", "DANGER" -> Color(0xFFDC2626) to XnotesIcons.info
    "IMPORTANT" -> Color(0xFF8B5CF6) to XnotesIcons.bookmark
    else -> fallback to XnotesIcons.info
}

@Composable
private fun TaskCheckBadge(checked: Boolean) {
    val palette = LocalPalette.current
    val accent = palette.accent.toComposeColor()
    Box(
        Modifier
            .padding(top = 4.dp)
            .size(17.dp)
            .clip(RoundedCornerShape(4.dp))
            .background(if (checked) accent else Color.Transparent)
            .border(1.5.dp, if (checked) accent else palette.border.toComposeColor(), RoundedCornerShape(4.dp)),
        contentAlignment = Alignment.Center,
    ) {
        if (checked) {
            Icon(XnotesIcons.check, contentDescription = null, tint = Color.White, modifier = Modifier.size(12.dp))
        }
    }
}

@Composable
private fun CodeBlockView(code: String, lang: String) {
    val palette = LocalPalette.current
    val context = LocalContext.current
    val clipboard = remember(context) { context.getSystemService(ClipboardManager::class.java) }
    var copied by remember(code) { mutableStateOf(false) }
    LaunchedEffect(copied) {
        if (copied) {
            delay(1500)
            copied = false
        }
    }
    val shape = RoundedCornerShape(8.dp)
    Column(
        Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(palette.surface.toComposeColor())
            .border(1.dp, palette.border.toComposeColor().copy(alpha = 0.7f), shape),
    ) {
        DisableSelection {
            Row(
                Modifier
                    .fillMaxWidth()
                    .background(palette.bg.toComposeColor().copy(alpha = 0.55f))
                    .padding(start = 12.dp, end = 6.dp, top = 4.dp, bottom = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    lang.ifEmpty { "code" },
                    color = palette.textDim.toComposeColor(),
                    fontSize = 11.5.sp,
                    fontFamily = FontFamily.Monospace,
                    modifier = Modifier.weight(1f),
                )
                Row(
                    Modifier
                        .clip(RoundedCornerShape(5.dp))
                        .clickable {
                            clipboard?.setPrimaryClip(ClipData.newPlainText("code", code))
                            copied = true
                        }
                        .padding(horizontal = 8.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Icon(
                        if (copied) XnotesIcons.check else XnotesIcons.copy,
                        contentDescription = null,
                        tint = if (copied) palette.accent.toComposeColor() else palette.textDim.toComposeColor(),
                        modifier = Modifier.size(13.dp),
                    )
                    Text(
                        stringResource(if (copied) R.string.review_copied else R.string.review_copy_code),
                        color = if (copied) palette.accent.toComposeColor() else palette.textDim.toComposeColor(),
                        fontSize = 11.5.sp,
                    )
                }
            }
        }
        HorizontalDivider(color = palette.border.toComposeColor().copy(alpha = 0.5f))
        Box(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(14.dp)) {
            Text(
                code,
                color = palette.text.toComposeColor(),
                fontSize = 13.sp,
                fontFamily = FontFamily.Monospace,
                lineHeight = 20.sp,
            )
        }
    }
}

@Composable
private fun TableBlockView(table: TableBlock, noteDir: File) {
    val palette = LocalPalette.current
    val rows = remember(table) {
        buildList<Pair<Boolean, List<TableCell>>> {
            var sec = table.firstChild
            while (sec != null) {
                val isHead = sec is TableHead
                if (sec is TableHead || sec is TableBody) {
                    var r = sec.firstChild
                    while (r != null) {
                        if (r is TableRow) {
                            val cells = buildList {
                                var c = r.firstChild
                                while (c != null) {
                                    if (c is TableCell) add(c)
                                    c = c.next
                                }
                            }
                            add(isHead to cells)
                        }
                        r = r.next
                    }
                }
                sec = sec.next
            }
        }
    }
    val shape = RoundedCornerShape(8.dp)
    Box(
        Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .clip(shape)
            .border(1.dp, palette.border.toComposeColor().copy(alpha = 0.75f), shape),
    ) {
        Column {
            var bodyIndex = 0
            for ((rowIdx, entry) in rows.withIndex()) {
                val (isHead, cells) = entry
                val rowBg = when {
                    isHead -> palette.surface.toComposeColor()
                    bodyIndex % 2 == 1 -> palette.surface.toComposeColor().copy(alpha = 0.45f)
                    else -> Color.Transparent
                }
                if (!isHead) bodyIndex++
                Row(Modifier.background(rowBg)) {
                    for (cell in cells) {
                        Box(
                            Modifier
                                .widthIn(min = 104.dp, max = 280.dp)
                                .padding(horizontal = 12.dp, vertical = 9.dp),
                        ) {
                            RichInlineParagraph(
                                node = cell,
                                noteDir = noteDir,
                                fontSizeSp = 13.5f,
                                baseWeight = if (isHead) FontWeight.SemiBold else FontWeight.Normal,
                                lineHeightMultiplier = 1.45f,
                            )
                        }
                    }
                }
                if (rowIdx < rows.lastIndex) {
                    HorizontalDivider(color = palette.border.toComposeColor().copy(alpha = 0.5f))
                }
            }
        }
    }
}

@Composable
private fun MathBlockView(latex: String, fontSizePt: Double) {
    val palette = LocalPalette.current
    val textColor = palette.text.toComposeColor()
    val density = LocalDensity.current
    val rgba = remember(textColor) { textColor.toRgba() }
    val rendered by produceState<Pair<ImageBitmap, Pair<Double, Double>>?>(initialValue = null, key1 = latex, key2 = rgba, key3 = fontSizePt) {
        value = withContext(Dispatchers.Default) {
            runCatching {
                MathRendering.formulaBitmap(latex, fontSizePt, rgba, display = true)?.let { (bmp, box) ->
                    bmp.asImageBitmap() to (box.width to (box.ascent + box.descent))
                }
            }.getOrNull()
        }
    }
    Box(
        Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(vertical = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        val pair = rendered
        if (pair != null) {
            val (bmp, dims) = pair
            val hDp = with(density) { (dims.second / AndroidText.POINTS_TO_PX).toFloat().sp.toDp() }.coerceIn(18.dp, 220.dp)
            val wDp = with(density) { (dims.first / AndroidText.POINTS_TO_PX).toFloat().sp.toDp() }.coerceAtLeast(12.dp)
            Image(
                bitmap = bmp,
                contentDescription = latex,
                modifier = Modifier.size(width = wDp, height = hDp),
                contentScale = ContentScale.Fit,
            )
        } else {
            Text(
                latex,
                color = textColor,
                fontFamily = FontFamily.Serif,
                fontStyle = FontStyle.Italic,
                fontSize = 15.5.sp,
            )
        }
    }
}

@Composable
private fun LocalFigureView(noteDir: File, destination: String, caption: String) {
    val palette = LocalPalette.current
    val imgFile = remember(noteDir.absolutePath, destination) {
        val candidate = File(noteDir, destination)
        val canonicalBase = runCatching { noteDir.canonicalPath }.getOrDefault(noteDir.absolutePath)
        val canonicalTarget = runCatching { candidate.canonicalPath }.getOrDefault("")
        if (canonicalTarget.startsWith(canonicalBase) && candidate.exists()) candidate else null
    }
    val bitmap by produceState<ImageBitmap?>(initialValue = null, key1 = imgFile?.absolutePath, key2 = imgFile?.lastModified()) {
        value = withContext(Dispatchers.IO) {
            if (imgFile == null) null else decodeSampledBitmap(imgFile, maxEdge = 2048)?.asImageBitmap()
        }
    }
    Column(
        Modifier.fillMaxWidth().padding(vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        val bmp = bitmap
        if (bmp != null) {
            val shape = RoundedCornerShape(8.dp)
            Image(
                bitmap = bmp,
                contentDescription = caption,
                contentScale = ContentScale.Fit,
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(shape)
                    .border(1.dp, palette.border.toComposeColor().copy(alpha = 0.7f), shape)
                    .background(Color.White),
            )
        } else {
            Text(
                "[$caption]",
                color = palette.textDim.toComposeColor(),
                fontSize = 12.5.sp,
                fontStyle = FontStyle.Italic,
            )
        }
        if (caption.isNotBlank() && caption != "Figure") {
            Text(caption, color = palette.textDim.toComposeColor(), fontSize = 12.sp, fontStyle = FontStyle.Italic)
        }
    }
}

@Composable
private fun RichInlineParagraph(
    node: Node,
    noteDir: File,
    fontSizeSp: Float,
    baseWeight: FontWeight,
    baseColor: Color = LocalPalette.current.text.toComposeColor(),
    strikeThrough: Boolean = false,
    lineHeightMultiplier: Float = 1.65f,
) {
    val palette = LocalPalette.current
    val accentColor = palette.accent.toComposeColor()
    val codeBg = palette.surface.toComposeColor()
    val uriHandler = LocalUriHandler.current
    val rgba = remember(baseColor) { baseColor.toRgba() }

    val inlineMathExprs = remember(node) { collectInlineMath(node) }
    val mathBitmaps by produceState<Map<Int, Pair<ImageBitmap, Pair<Double, Double>>>>(
        initialValue = emptyMap(),
        key1 = inlineMathExprs,
        key2 = rgba,
        key3 = fontSizeSp,
    ) {
        if (inlineMathExprs.isEmpty()) {
            value = emptyMap()
        } else {
            value = withContext(Dispatchers.Default) {
                buildMap {
                    for ((idx, expr) in inlineMathExprs.withIndex()) {
                        runCatching {
                            MathRendering.formulaBitmap(expr, fontSizeSp.toDouble(), rgba, display = false)?.let { (bmp, box) ->
                                put(idx, bmp.asImageBitmap() to (box.width to (box.ascent + box.descent)))
                            }
                        }
                    }
                }
            }
        }
    }

    val (annotated, inlineContent, embeddedImages) = remember(node, baseColor, strikeThrough, accentColor, codeBg, mathBitmaps) {
        val builder = AnnotatedString.Builder()
        val contentMap = LinkedHashMap<String, InlineTextContent>()
        val extraImages = ArrayList<Pair<String, String>>()
        var mathCursor = 0

        fun walk(n: Node, style: SpanStyle) {
            when (n) {
                is MdText -> builder.withStyle(style) { append(n.literal) }
                is Code -> builder.withStyle(
                    style.copy(
                        fontFamily = FontFamily.Monospace,
                        fontSize = (fontSizeSp * 0.88f).sp,
                        background = codeBg,
                    ),
                ) {
                    append(" ${n.literal} ")
                }
                is StrongEmphasis -> {
                    var c = n.firstChild
                    while (c != null) { walk(c, style.copy(fontWeight = FontWeight.Bold)); c = c.next }
                }
                is Emphasis -> {
                    var c = n.firstChild
                    while (c != null) { walk(c, style.copy(fontStyle = FontStyle.Italic)); c = c.next }
                }
                is Strikethrough -> {
                    var c = n.firstChild
                    while (c != null) { walk(c, style.copy(textDecoration = TextDecoration.LineThrough)); c = c.next }
                }
                is MarkdownParser.Marked -> {
                    var c = n.firstChild
                    while (c != null) { walk(c, style.copy(background = accentColor.copy(alpha = 0.24f))); c = c.next }
                }
                is Link -> {
                    val target = MarkdownParser.linkTarget(n.destination)
                    if (target != null) {
                        builder.withLink(
                            LinkAnnotation.Url(
                                url = target,
                                styles = TextLinkStyles(style = style.copy(color = accentColor, textDecoration = TextDecoration.Underline)),
                                linkInteractionListener = { runCatching { uriHandler.openUri(target) } },
                            ),
                        ) {
                            var c = n.firstChild
                            while (c != null) { walk(c, style.copy(color = accentColor, textDecoration = TextDecoration.Underline)); c = c.next }
                        }
                    } else {
                        var c = n.firstChild
                        while (c != null) { walk(c, style); c = c.next }
                    }
                }
                is MarkdownParser.MathInline -> {
                    val idx = mathCursor++
                    val entry = mathBitmaps[idx]
                    if (entry != null) {
                        val (bmp, dims) = entry
                        val id = "math_$idx"
                        val wSp = (dims.first / AndroidText.POINTS_TO_PX).toFloat().coerceAtLeast(6f).sp
                        val hSp = (dims.second / AndroidText.POINTS_TO_PX).toFloat().coerceAtLeast(fontSizeSp).sp
                        builder.appendInlineContent(id, n.latex)
                        contentMap[id] = InlineTextContent(
                            Placeholder(width = wSp, height = hSp, placeholderVerticalAlign = PlaceholderVerticalAlign.TextCenter),
                        ) {
                            Image(bitmap = bmp, contentDescription = n.latex, contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize())
                        }
                    } else {
                        builder.withStyle(style.copy(fontFamily = FontFamily.Serif, fontStyle = FontStyle.Italic)) {
                            append(n.latex)
                        }
                    }
                }
                is MdImage -> {
                    extraImages.add(n.destination to imageAltText(n))
                }
                is SoftLineBreak -> builder.append(' ')
                is HardLineBreak -> builder.append('\n')
                is TaskListItemMarker -> Unit
                else -> {
                    var c = n.firstChild
                    while (c != null) { walk(c, style); c = c.next }
                }
            }
        }

        val baseStyle = SpanStyle(
            color = baseColor,
            fontWeight = baseWeight,
            fontSize = fontSizeSp.sp,
            textDecoration = if (strikeThrough) TextDecoration.LineThrough else null,
        )
        var child = node.firstChild
        while (child != null) {
            walk(child, baseStyle)
            child = child.next
        }
        Triple(builder.toAnnotatedString(), contentMap, extraImages)
    }

    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (annotated.isNotEmpty()) {
            Text(
                text = annotated,
                inlineContent = inlineContent,
                lineHeight = (fontSizeSp * lineHeightMultiplier).sp,
                color = baseColor,
            )
        }
        for ((dest, cap) in embeddedImages) {
            LocalFigureView(noteDir, dest, cap)
        }
    }
}

private fun countReadableUnits(markdown: String): Int {
    if (markdown.isBlank()) return 0
    val cleaned = markdown.replace(MD_LINK_TARGET, " ")
    var cjk = 0
    val nonCjk = StringBuilder(cleaned.length)
    for (ch in cleaned) {
        if (Character.UnicodeScript.of(ch.code) == Character.UnicodeScript.HAN ||
            Character.UnicodeScript.of(ch.code) == Character.UnicodeScript.HIRAGANA ||
            Character.UnicodeScript.of(ch.code) == Character.UnicodeScript.KATAKANA ||
            Character.UnicodeScript.of(ch.code) == Character.UnicodeScript.HANGUL
        ) {
            cjk++
            nonCjk.append(' ')
        } else {
            nonCjk.append(ch)
        }
    }
    return cjk + LATIN_WORD.findAll(nonCjk).count()
}

private fun collectPlainText(node: Node): String {
    val sb = StringBuilder()
    fun walk(n: Node) {
        when (n) {
            is MdText -> sb.append(n.literal)
            is Code -> sb.append(n.literal)
            else -> {
                var c = n.firstChild
                while (c != null) {
                    walk(c)
                    c = c.next
                }
            }
        }
    }
    walk(node)
    return sb.toString()
}

private fun collectInlineMath(node: Node): List<String> {
    val out = ArrayList<String>()
    fun walk(n: Node) {
        if (n is MarkdownParser.MathInline) out.add(n.latex)
        var c = n.firstChild
        while (c != null) {
            walk(c)
            c = c.next
        }
    }
    walk(node)
    return out
}

private fun imageAltText(img: MdImage): String {
    val sb = StringBuilder()
    var c = img.firstChild
    while (c != null) {
        if (c is MdText) sb.append(c.literal)
        c = c.next
    }
    return sb.toString()
}

private fun Color.toRgba(): Rgba = Rgba(
    r = (red * 255f).roundToInt().coerceIn(0, 255),
    g = (green * 255f).roundToInt().coerceIn(0, 255),
    b = (blue * 255f).roundToInt().coerceIn(0, 255),
    a = (alpha * 255f).roundToInt().coerceIn(0, 255),
)

private fun decodeSampledBitmap(file: File, maxEdge: Int): Bitmap? {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(file.absolutePath, bounds)
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
    var sample = 1
    while (max(bounds.outWidth / sample, bounds.outHeight / sample) > maxEdge) {
        sample *= 2
    }
    val opts = BitmapFactory.Options().apply { inSampleSize = sample }
    return runCatching { BitmapFactory.decodeFile(file.absolutePath, opts) }.getOrNull()
}
