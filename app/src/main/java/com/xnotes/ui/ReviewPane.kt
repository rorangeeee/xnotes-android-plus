package com.xnotes.ui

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
import androidx.compose.foundation.layout.ColumnScope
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
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.Placeholder
import androidx.compose.ui.text.PlaceholderVerticalAlign
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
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
import com.xnotes.core.sync.GitPathResolver
import com.xnotes.core.sync.MarkdownPageStore
import com.xnotes.core.text.MarkdownParser
import com.xnotes.platform.ActiveSyncState
import com.xnotes.platform.AndroidText
import com.xnotes.platform.MathRendering
import com.xnotes.platform.NoteSyncConfig
import com.xnotes.platform.ReviewNotebookInfo
import com.xnotes.ui.icons.XnotesIcons
import com.xnotes.ui.theme.LocalPalette
import com.xnotes.ui.theme.toComposeColor
import kotlinx.coroutines.Dispatchers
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
            onRefresh = { refreshTick++ },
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
            if (!apiReady) {
                TextButton(onClick = onOpenPreferences) {
                    Text(stringResource(R.string.review_configure_api), fontSize = 13.sp)
                }
            }
            TextButton(onClick = onRefresh) {
                Text(stringResource(R.string.review_refresh), fontSize = 13.sp)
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
            if (cfg.gitEnabled && cfg.gitRepoUrl.isNotBlank()) {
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
            if (cfg.gitEnabled && cfg.gitRepoUrl.isNotBlank()) {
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

@Composable
private fun ReviewReaderView(
    info: ReviewNotebookInfo,
    version: Int,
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

    Column(Modifier.fillMaxSize()) {
        Row(
            Modifier.fillMaxWidth().padding(bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onBack) {
                Icon(XnotesIcons.prev, stringResource(R.string.back), tint = palette.text.toComposeColor())
            }
            Column(Modifier.weight(1f).padding(horizontal = 4.dp)) {
                Text(
                    info.config.docTitle,
                    color = palette.text.toComposeColor(),
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(info.markdownFileName, color = palette.textDim.toComposeColor(), fontSize = 12.sp)
            }
            StatusBadge(info)
            Spacer(Modifier.width(4.dp))
            TextButton(enabled = info.activeState == ActiveSyncState.IDLE, onClick = onRecognizeNow) {
                Text(stringResource(R.string.sync_recognize_now), fontSize = 12.sp)
            }
            if (info.config.gitEnabled && info.config.gitRepoUrl.isNotBlank()) {
                TextButton(enabled = info.activeState == ActiveSyncState.IDLE, onClick = { onGitSync(false) }) {
                    Text(stringResource(R.string.sync_git_now), fontSize = 12.sp)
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

        HorizontalDivider(color = palette.border.toComposeColor())

        if (markdown.isBlank()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(
                    stringResource(R.string.review_no_markdown),
                    color = palette.textDim.toComposeColor(),
                    fontSize = 14.sp,
                )
            }
        } else {
            val doc = remember(markdown) { MarkdownParser.parseDocument(markdown) }
            Box(
                Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(vertical = 20.dp),
                contentAlignment = Alignment.TopCenter,
            ) {
                SelectionContainer {
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .widthIn(max = 780.dp)
                            .clip(MaterialTheme.shapes.medium)
                            .background(palette.surface.toComposeColor())
                            .padding(horizontal = 24.dp, vertical = 22.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        RenderBlockChildren(doc, info.noteDir, indentLevel = 0)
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

// --- Shared per-notebook sync configuration editor & dialog ---

@Composable
internal fun NoteSyncSettingsDialog(
    initial: NoteSyncConfig,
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
    apiReady: Boolean,
    activeState: ActiveSyncState,
    onSave: (NoteSyncConfig) -> Unit,
    onRecognizeNow: () -> Unit,
    onReRecognizeAll: () -> Unit,
    onGitSync: (Boolean) -> Unit,
) {
    val palette = LocalPalette.current
    var recEnabled by remember(initial.noteKey) { mutableStateOf(initial.recognitionEnabled) }
    var gitEnabled by remember(initial.noteKey) { mutableStateOf(initial.gitEnabled) }
    var repoUrl by remember(initial.noteKey) { mutableStateOf(initial.gitRepoUrl) }
    var targetDir by remember(initial.noteKey) { mutableStateOf(initial.gitTargetDir) }
    var branch by remember(initial.noteKey) { mutableStateOf(initial.gitBranch) }
    var tokenOverride by remember(initial.noteKey) { mutableStateOf(initial.gitTokenOverride) }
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
    ) {
        onSave(
            initial.copy(
                recognitionEnabled = rec,
                gitEnabled = git,
                gitRepoUrl = url.trim(),
                gitTargetDir = dir.trim().ifEmpty { "~" },
                gitBranch = br.trim(),
                gitTokenOverride = tok.trim(),
            ),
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
            persist(rec = it)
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
        Text(
            stringResource(R.string.sync_enable_git),
            color = palette.text.toComposeColor(),
            fontSize = 14.sp,
            fontWeight = FontWeight.Medium,
            modifier = Modifier.weight(1f),
        )
        Switch(checked = gitEnabled, onCheckedChange = {
            gitEnabled = it
            persist(git = it)
        })
    }

    if (gitEnabled) {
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
    } else if (initial.gitConflict) {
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

// --- Read-only Markdown AST Renderer ---

@Composable
private fun RenderBlockChildren(parent: Node, noteDir: File, indentLevel: Int) {
    var child = parent.firstChild
    while (child != null) {
        RenderBlock(child, noteDir, indentLevel)
        child = child.next
    }
}

@Composable
private fun RenderBlock(node: Node, noteDir: File, indentLevel: Int) {
    val palette = LocalPalette.current
    when (node) {
        is HtmlBlock -> {
            val rawLines = node.literal.replace("\r\n", "\n").split('\n')
            for (line in rawLines) {
                val pageNum = MarkdownPageStore.parseOpenMarker(line)
                if (pageNum != null) {
                    PageMarkerDivider(pageNum)
                } else if (MarkdownPageStore.parseCloseMarker(line) != null || line.isBlank()) {
                    // Closing page markers stay hidden in the reader view.
                } else {
                    Text(line, color = palette.textDim.toComposeColor(), fontSize = 13.sp, fontFamily = FontFamily.Monospace)
                }
            }
        }
        is Heading -> {
            val size = when (node.level) {
                1 -> 24.sp
                2 -> 20.sp
                3 -> 17.sp
                else -> 15.sp
            }
            RichInlineParagraph(
                node = node,
                noteDir = noteDir,
                fontSizeSp = size.value,
                baseWeight = FontWeight.Bold,
                topPadding = if (node.level <= 2) 8.dp else 4.dp,
            )
            if (node.level <= 2) {
                HorizontalDivider(color = palette.border.toComposeColor().copy(alpha = 0.6f))
            }
        }
        is MarkdownParser.MathBlock -> {
            MathBlockView(node.latex, fontSizePt = 16.0)
        }
        is MdParagraph -> {
            val lone = node.firstChild?.takeIf { it.next == null }
            when {
                lone is MarkdownParser.MathInline && lone.display -> MathBlockView(lone.latex, fontSizePt = 16.0)
                lone is MdImage -> LocalFigureView(noteDir, lone.destination, imageAltText(lone))
                else -> RichInlineParagraph(node = node, noteDir = noteDir, fontSizeSp = 15f, baseWeight = FontWeight.Normal)
            }
        }
        is FencedCodeBlock -> CodeBlockView(node.literal.removeSuffix("\n"), node.info.orEmpty().trim())
        is IndentedCodeBlock -> CodeBlockView(node.literal.removeSuffix("\n"), "")
        is BulletList -> {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.padding(start = (indentLevel * 12).dp)) {
                var item = node.firstChild
                while (item != null) {
                    if (item is ListItem) {
                        val task = item.firstChild as? TaskListItemMarker
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
                            if (task != null) {
                                Checkbox(checked = task.isChecked, onCheckedChange = null, modifier = Modifier.size(22.dp).padding(top = 2.dp))
                                Spacer(Modifier.width(6.dp))
                            } else {
                                Text("•", color = palette.accent.toComposeColor(), fontSize = 15.sp, modifier = Modifier.width(18.dp))
                            }
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                RenderBlockChildren(item, noteDir, indentLevel + 1)
                            }
                        }
                    }
                    item = item.next
                }
            }
        }
        is OrderedList -> {
            var num = node.markerStartNumber ?: 1
            Column(verticalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.padding(start = (indentLevel * 12).dp)) {
                var item = node.firstChild
                while (item != null) {
                    if (item is ListItem) {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
                            Text("$num.", color = palette.accent.toComposeColor(), fontSize = 14.sp, modifier = Modifier.width(24.dp))
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                RenderBlockChildren(item, noteDir, indentLevel + 1)
                            }
                        }
                        num++
                    }
                    item = item.next
                }
            }
        }
        is BlockQuote -> {
            Row(
                Modifier
                    .fillMaxWidth()
                    .background(palette.bg.toComposeColor().copy(alpha = 0.5f), MaterialTheme.shapes.small)
                    .padding(horizontal = 12.dp, vertical = 8.dp),
            ) {
                Box(Modifier.width(3.dp).height(20.dp).background(palette.accent.toComposeColor()))
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    RenderBlockChildren(node, noteDir, indentLevel)
                }
            }
        }
        is Alert -> {
            val accent = palette.accent.toComposeColor()
            Column(
                Modifier
                    .fillMaxWidth()
                    .clip(MaterialTheme.shapes.small)
                    .background(accent.copy(alpha = 0.08f))
                    .border(1.dp, accent.copy(alpha = 0.3f), MaterialTheme.shapes.small)
                    .padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(node.type.uppercase(), color = accent, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                RenderBlockChildren(node, noteDir, indentLevel)
            }
        }
        is ThematicBreak -> HorizontalDivider(color = palette.border.toComposeColor(), modifier = Modifier.padding(vertical = 4.dp))
        is TableBlock -> TableBlockView(node, noteDir)
        else -> {
            if (node.firstChild != null) RenderBlockChildren(node, noteDir, indentLevel)
        }
    }
}

@Composable
private fun PageMarkerDivider(pageNumber: Int) {
    val palette = LocalPalette.current
    Row(
        Modifier.fillMaxWidth().padding(top = 6.dp, bottom = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        HorizontalDivider(color = palette.border.toComposeColor().copy(alpha = 0.7f), modifier = Modifier.weight(1f))
        Box(
            Modifier
                .clip(RoundedCornerShape(999.dp))
                .background(palette.bg.toComposeColor())
                .border(1.dp, palette.border.toComposeColor(), RoundedCornerShape(999.dp))
                .padding(horizontal = 10.dp, vertical = 2.dp),
        ) {
            Text(
                stringResource(R.string.review_page_badge, pageNumber),
                color = palette.textDim.toComposeColor(),
                fontSize = 11.sp,
                fontWeight = FontWeight.Medium,
            )
        }
        HorizontalDivider(color = palette.border.toComposeColor().copy(alpha = 0.7f), modifier = Modifier.weight(1f))
    }
}

@Composable
private fun CodeBlockView(code: String, lang: String) {
    val palette = LocalPalette.current
    Column(
        Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.small)
            .background(palette.bg.toComposeColor())
            .border(1.dp, palette.border.toComposeColor(), MaterialTheme.shapes.small)
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        if (lang.isNotEmpty()) {
            Text(lang, color = palette.textDim.toComposeColor(), fontSize = 11.sp, fontFamily = FontFamily.Monospace)
        }
        Box(Modifier.horizontalScroll(rememberScrollState())) {
            Text(code, color = palette.text.toComposeColor(), fontSize = 13.sp, fontFamily = FontFamily.Monospace, lineHeight = 19.sp)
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
    Box(
        Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .clip(MaterialTheme.shapes.small)
            .border(1.dp, palette.border.toComposeColor(), MaterialTheme.shapes.small),
    ) {
        Column {
            for ((isHead, cells) in rows) {
                Row(
                    Modifier.background(if (isHead) palette.bg.toComposeColor() else Color.Transparent),
                ) {
                    for (cell in cells) {
                        Box(
                            Modifier
                                .widthIn(min = 96.dp, max = 260.dp)
                                .padding(horizontal = 10.dp, vertical = 7.dp),
                        ) {
                            RichInlineParagraph(
                                node = cell,
                                noteDir = noteDir,
                                fontSizeSp = 13f,
                                baseWeight = if (isHead) FontWeight.SemiBold else FontWeight.Normal,
                            )
                        }
                    }
                }
                HorizontalDivider(color = palette.border.toComposeColor().copy(alpha = 0.6f))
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
            .padding(vertical = 6.dp),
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
                fontSize = 15.sp,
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
        Modifier.fillMaxWidth().padding(vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        val bmp = bitmap
        if (bmp != null) {
            Image(
                bitmap = bmp,
                contentDescription = caption,
                contentScale = ContentScale.Fit,
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(MaterialTheme.shapes.small)
                    .border(1.dp, palette.border.toComposeColor(), MaterialTheme.shapes.small)
                    .background(Color.White),
            )
        } else {
            Text(
                "[$caption]",
                color = palette.textDim.toComposeColor(),
                fontSize = 12.sp,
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
    topPadding: androidx.compose.ui.unit.Dp = 0.dp,
) {
    val palette = LocalPalette.current
    val textColor = palette.text.toComposeColor()
    val accentColor = palette.accent.toComposeColor()
    val codeBg = palette.bg.toComposeColor()
    val uriHandler = LocalUriHandler.current
    val rgba = remember(textColor) { textColor.toRgba() }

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

    val (annotated, inlineContent, embeddedImages) = remember(node, textColor, accentColor, codeBg, mathBitmaps) {
        val builder = AnnotatedString.Builder()
        val contentMap = LinkedHashMap<String, InlineTextContent>()
        val extraImages = ArrayList<Pair<String, String>>()
        var mathCursor = 0

        fun walk(n: Node, style: SpanStyle) {
            when (n) {
                is MdText -> builder.withStyle(style) { append(n.literal) }
                is Code -> builder.withStyle(style.copy(fontFamily = FontFamily.Monospace, background = codeBg)) {
                    append(n.literal)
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
                    while (c != null) { walk(c, style.copy(background = accentColor.copy(alpha = 0.25f))); c = c.next }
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

        val baseStyle = SpanStyle(color = textColor, fontWeight = baseWeight, fontSize = fontSizeSp.sp)
        var child = node.firstChild
        while (child != null) {
            walk(child, baseStyle)
            child = child.next
        }
        Triple(builder.toAnnotatedString(), contentMap, extraImages)
    }

    Column(Modifier.padding(top = topPadding), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (annotated.isNotEmpty()) {
            Text(
                text = annotated,
                inlineContent = inlineContent,
                lineHeight = (fontSizeSp * 1.48f).sp,
                color = textColor,
            )
        }
        for ((dest, cap) in embeddedImages) {
            LocalFigureView(noteDir, dest, cap)
        }
    }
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
