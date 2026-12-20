package com.xnotes.platform

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import com.xnotes.core.sync.CropDirectiveParser
import com.xnotes.core.sync.MarkdownPageStore
import com.xnotes.core.sync.UnifiedDiffApplier
import com.xnotes.settings.Preferences
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest
import java.util.Locale
import java.util.TreeMap
import java.util.concurrent.ConcurrentHashMap

enum class ActiveSyncState { IDLE, RECOGNIZING, SYNCING_GIT }

data class ReviewNotebookInfo(
    val config: NoteSyncConfig,
    val noteDir: File,
    val markdownFile: File?,
    val markdownFileName: String,
    val pageCount: Int,
    val pendingPages: Int,
    val updatedMs: Long,
    val activeState: ActiveSyncState,
)

/**
 * Coordinates per-notebook Vision-to-Markdown incremental recognition, figure cropping into
 * `assets/<slug>/`, single-file Markdown line-range persistence into `meta.json`, and Git sync.
 */
class NoteSyncManager(
    context: Context,
    private val exporter: NotePageExporter,
    private val preferencesProvider: () -> Preferences,
) {
    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mutexes = ConcurrentHashMap<String, Mutex>()
    private val activeStates = ConcurrentHashMap<String, ActiveSyncState>()
    private val notesDir: File = File(exporter.baseDir, "notes")
    private val gitSyncer = GitNoteSyncer(
        reposRoot = File(appContext.filesDir, "git_repos"),
        gitHomeDir = File(appContext.filesDir, "git_home"),
    )

    /** Bumped on every config, status, or Markdown update so Compose UI refreshes live. */
    private val mainHandler = Handler(Looper.getMainLooper())
    var syncVersion by mutableIntStateOf(0)
        private set

    val configStore = NoteSyncConfigStore(appContext) { bumpVersion() }

    private fun bumpVersion() {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            syncVersion++
        } else {
            mainHandler.post { syncVersion++ }
        }
    }

    fun noteDirFor(noteKey: String): File = File(notesDir, noteKey)

    fun configFor(noteKey: String): NoteSyncConfig? = configStore.get(noteKey)

    fun isRecognitionEnabled(noteKey: String): Boolean = configStore.get(noteKey)?.recognitionEnabled == true

    fun activeStateOf(noteKey: String): ActiveSyncState = activeStates[noteKey] ?: ActiveSyncState.IDLE

    fun saveConfig(config: NoteSyncConfig) {
        configStore.put(config)
    }

    fun enqueueSync(
        noteKey: String,
        forceReRecognize: Boolean = false,
        triggerGit: Boolean = true,
        forceGit: Boolean = false,
    ) {
        scope.launch {
            syncNotebook(noteKey, forceReRecognize, triggerGit, forceGit)
        }
    }

    fun enqueueGitSync(noteKey: String, force: Boolean = false) {
        scope.launch {
            gitSyncOnly(noteKey, force)
        }
    }

    suspend fun syncNotebook(
        noteKey: String,
        forceReRecognize: Boolean = false,
        triggerGit: Boolean = true,
        forceGit: Boolean = false,
    ) {
        val mutex = mutexes.getOrPut(noteKey) { Mutex() }
        mutex.withLock {
            val cfg = configStore.get(noteKey) ?: return
            if (!cfg.recognitionEnabled) return
            val prefs = preferencesProvider()
            val noteDir = noteDirFor(noteKey)
            val metaFile = File(noteDir, "meta.json")
            if (!metaFile.exists()) {
                if (triggerGit && cfg.gitEnabled && cfg.gitRepoUrl.isNotBlank()) {
                    runGitSyncLocked(noteKey, cfg, prefs, forceGit)
                }
                return
            }

            if (prefs.visionApiUrl.isBlank() || prefs.visionApiKey.isBlank() || prefs.visionModelId.isBlank()) {
                configStore.update(noteKey) {
                    it.copy(lastError = "Vision API is not configured in Preferences.")
                }
                return
            }

            setActive(noteKey, ActiveSyncState.RECOGNIZING)
            try {
                val meta = JSONObject(metaFile.readText(Charsets.UTF_8))
                val markdownFileName = meta.optString("markdown_file", "").ifEmpty { "${cfg.docTitle}.md" }
                val mdFile = File(noteDir, markdownFileName)
                val pageCount = meta.optInt("page_count", 0)
                val assetSlug = MarkdownPageStore.assetDirSlug(noteKey)
                val assetsSlugDir = File(File(noteDir, "assets"), assetSlug)
                val pagesArr = meta.optJSONArray("pages")

                val pageBlocks: TreeMap<Int, String> = if (mdFile.exists()) {
                    TreeMap(MarkdownPageStore.parsePages(mdFile.readText(Charsets.UTF_8)))
                } else {
                    TreeMap()
                }

                // Prune removed pages (> page_count) and their cropped assets.
                var pruned = false
                val removedKeys = pageBlocks.keys.filter { it > pageCount }
                for (num in removedKeys) {
                    pageBlocks.remove(num)
                    deletePageAssets(assetsSlugDir, num)
                    pruned = true
                }
                if (pruned) {
                    persistMarkdownAndMeta(mdFile, metaFile, meta, pageBlocks)
                    bumpVersion()
                }

                var anyUpdated = pruned
                if (pagesArr != null) {
                    for (i in 0 until pagesArr.length()) {
                        val pageObj = pagesArr.optJSONObject(i) ?: continue
                        val pageNum = pageObj.optInt("page_number", i + 1)
                        val relImg = if (pageObj.isNull("image_file")) "" else pageObj.optString("image_file", "")
                        if (relImg.isEmpty()) continue
                        val contentHash = pageObj.optString("content_hash", "")
                        val needsSync = pageObj.optBoolean("needs_sync", false)
                        if (!forceReRecognize && !needsSync) continue

                        val isEmpty = pageObj.optBoolean("is_empty", false)
                        if (isEmpty) {
                            pageBlocks.remove(pageNum)
                            deletePageAssets(assetsSlugDir, pageNum)
                            pageObj.put("synced_hash", contentHash)
                            pageObj.put("needs_sync", false)
                            persistMarkdownAndMeta(mdFile, metaFile, meta, pageBlocks)
                            anyUpdated = true
                            bumpVersion()
                            continue
                        }

                        val pngFile = File(noteDir, relImg)
                        if (!pngFile.exists()) continue

                        val oldPageMd = pageBlocks[pageNum].orEmpty()
                        val rawOutput = if (oldPageMd.isBlank() || forceReRecognize) {
                            VisionApiClient.transcribeNewPage(
                                baseUrl = prefs.visionApiUrl,
                                apiKey = prefs.visionApiKey,
                                modelId = prefs.visionModelId,
                                pngFile = pngFile,
                                pageNumber = pageNum,
                            )
                        } else {
                            val diffRaw = VisionApiClient.diffModifiedPage(
                                baseUrl = prefs.visionApiUrl,
                                apiKey = prefs.visionApiKey,
                                modelId = prefs.visionModelId,
                                pngFile = pngFile,
                                pageNumber = pageNum,
                                existingPageMarkdown = oldPageMd,
                            )
                            try {
                                when (val applied = UnifiedDiffApplier.apply(oldPageMd, diffRaw)) {
                                    UnifiedDiffApplier.DiffResult.NoChanges -> oldPageMd
                                    is UnifiedDiffApplier.DiffResult.Applied -> applied.text
                                }
                            } catch (diffErr: UnifiedDiffApplier.DiffApplyException) {
                                Log.w(TAG, "diff failed on $noteKey p$pageNum, falling back to full transcription: ${diffErr.message}")
                                VisionApiClient.transcribeNewPage(
                                    baseUrl = prefs.visionApiUrl,
                                    apiKey = prefs.visionApiKey,
                                    modelId = prefs.visionModelId,
                                    pngFile = pngFile,
                                    pageNumber = pageNum,
                                )
                            }
                        }

                        val processedMd = materializeCrops(
                            pageMarkdown = rawOutput.trim(),
                            pngFile = pngFile,
                            pageNumber = pageNum,
                            assetSlug = assetSlug,
                            assetsSlugDir = assetsSlugDir,
                        )
                        if (processedMd.isBlank()) {
                            pageBlocks.remove(pageNum)
                        } else {
                            pageBlocks[pageNum] = processedMd
                        }
                        pageObj.put("synced_hash", contentHash)
                        pageObj.put("needs_sync", false)
                        persistMarkdownAndMeta(mdFile, metaFile, meta, pageBlocks)
                        anyUpdated = true
                        bumpVersion()
                    }
                }

                val now = System.currentTimeMillis()
                configStore.update(noteKey) {
                    it.copy(
                        lastVisionSyncMs = if (anyUpdated || it.lastVisionSyncMs == 0L) now else it.lastVisionSyncMs,
                        lastError = null,
                    )
                }

                val latestCfg = configStore.get(noteKey) ?: cfg
                if (triggerGit && latestCfg.gitEnabled && latestCfg.gitRepoUrl.isNotBlank()) {
                    runGitSyncLocked(noteKey, latestCfg, prefs, forceGit)
                }
            } catch (err: Exception) {
                Log.e(TAG, "vision sync failed for $noteKey", err)
                configStore.update(noteKey) {
                    it.copy(lastError = err.message ?: err.javaClass.simpleName)
                }
            } finally {
                setActive(noteKey, ActiveSyncState.IDLE)
            }
        }
    }

    suspend fun gitSyncOnly(noteKey: String, force: Boolean = false) {
        val mutex = mutexes.getOrPut(noteKey) { Mutex() }
        mutex.withLock {
            val cfg = configStore.get(noteKey) ?: return
            if (!cfg.gitEnabled || cfg.gitRepoUrl.isBlank()) return
            runGitSyncLocked(noteKey, cfg, preferencesProvider(), force)
        }
    }

    private fun runGitSyncLocked(
        noteKey: String,
        cfg: NoteSyncConfig,
        prefs: Preferences,
        force: Boolean,
    ) {
        val noteDir = noteDirFor(noteKey)
        val metaFile = File(noteDir, "meta.json")
        val mdFileName = runCatching {
            if (metaFile.exists()) JSONObject(metaFile.readText(Charsets.UTF_8)).optString("markdown_file", "")
            else ""
        }.getOrDefault("").ifEmpty { "${cfg.docTitle}.md" }
        val mdFile = File(noteDir, mdFileName)
        if (!mdFile.exists()) {
            configStore.update(noteKey) {
                it.copy(lastError = "No recognized Markdown file exists yet.")
            }
            return
        }

        val assetSlug = MarkdownPageStore.assetDirSlug(noteKey)
        val assetsSlugDir = File(File(noteDir, "assets"), assetSlug)
        val token = cfg.gitTokenOverride.ifBlank { prefs.gitToken }

        setActive(noteKey, ActiveSyncState.SYNCING_GIT)
        try {
            val result = gitSyncer.sync(
                GitNoteSyncer.GitSyncParams(
                    repoUrl = cfg.gitRepoUrl,
                    targetDir = cfg.gitTargetDir,
                    branch = cfg.gitBranch,
                    username = prefs.gitUsername,
                    token = token,
                    authorName = prefs.gitAuthorName,
                    authorEmail = prefs.gitAuthorEmail,
                    markdownFile = mdFile,
                    markdownFileName = mdFileName,
                    localAssetsSlugDir = assetsSlugDir.takeIf { it.isDirectory },
                    assetSlug = assetSlug,
                    commitMessage = "xnotes+: update ${cfg.docTitle}",
                ),
                force = force,
            )
            when (result) {
                is GitNoteSyncer.GitSyncResult.Success -> {
                    configStore.update(noteKey) {
                        it.copy(
                            lastGitSyncMs = System.currentTimeMillis(),
                            gitConflict = false,
                            conflictMessage = null,
                            lastError = null,
                        )
                    }
                }
                is GitNoteSyncer.GitSyncResult.Conflict -> {
                    configStore.update(noteKey) {
                        it.copy(
                            gitConflict = true,
                            conflictMessage = result.message,
                            lastError = result.message,
                        )
                    }
                }
                is GitNoteSyncer.GitSyncResult.Error -> {
                    configStore.update(noteKey) {
                        it.copy(lastError = result.message)
                    }
                }
            }
        } finally {
            setActive(noteKey, ActiveSyncState.IDLE)
        }
    }

    /** Returns every notebook with Vision recognition enabled, enriched with local file metadata. */
    fun listReviewNotebooks(): List<ReviewNotebookInfo> {
        return configStore.allRecognitionEnabled().map { cfg ->
            val noteDir = noteDirFor(cfg.noteKey)
            val metaFile = File(noteDir, "meta.json")
            var mdName = "${cfg.docTitle}.md"
            var pageCount = 0
            var pendingPages = 0
            var updatedMs = cfg.lastVisionSyncMs

            if (metaFile.exists()) {
                runCatching {
                    val meta = JSONObject(metaFile.readText(Charsets.UTF_8))
                    mdName = meta.optString("markdown_file", mdName).ifEmpty { mdName }
                    pageCount = meta.optInt("page_count", 0)
                    updatedMs = maxOf(updatedMs, meta.optLong("updated_ms", 0L))
                    val arr = meta.optJSONArray("pages")
                    if (arr != null) {
                        for (i in 0 until arr.length()) {
                            if (arr.optJSONObject(i)?.optBoolean("needs_sync", false) == true) {
                                pendingPages++
                            }
                        }
                    }
                }
            }
            val mdFile = File(noteDir, mdName).takeIf { it.exists() }
            ReviewNotebookInfo(
                config = cfg,
                noteDir = noteDir,
                markdownFile = mdFile,
                markdownFileName = mdName,
                pageCount = pageCount,
                pendingPages = pendingPages,
                updatedMs = updatedMs,
                activeState = activeStateOf(cfg.noteKey),
            )
        }
    }

    private fun materializeCrops(
        pageMarkdown: String,
        pngFile: File,
        pageNumber: Int,
        assetSlug: String,
        assetsSlugDir: File,
    ): String {
        val directives = CropDirectiveParser.findDirectives(pageMarkdown)
        val result = if (directives.isEmpty()) {
            pageMarkdown
        } else {
            val bitmap = BitmapFactory.decodeFile(pngFile.absolutePath)
            if (bitmap == null) {
                pageMarkdown
            } else {
                try {
                    assetsSlugDir.mkdirs()
                    CropDirectiveParser.replaceAll(pageMarkdown) { idx, d ->
                        val rect = CropDirectiveParser.toPixelRect(d, bitmap.width, bitmap.height)
                            ?: return@replaceAll d.caption
                        val hash = shortHash("${d.x1},${d.y1},${d.x2},${d.y2}:$idx")
                        val fileName = String.format(Locale.US, "p%03d_fig_%s.png", pageNumber, hash)
                        val dst = File(assetsSlugDir, fileName)
                        val tmp = File(assetsSlugDir, "$fileName.tmp")
                        val cropped = Bitmap.createBitmap(bitmap, rect.left, rect.top, rect.width, rect.height)
                        try {
                            FileOutputStream(tmp).use { out ->
                                cropped.compress(Bitmap.CompressFormat.PNG, 100, out)
                            }
                            moveAtomically(tmp, dst)
                        } finally {
                            cropped.recycle()
                            if (tmp.exists()) tmp.delete()
                        }
                        "![${d.caption}](assets/$assetSlug/$fileName)"
                    }
                } finally {
                    bitmap.recycle()
                }
            }
        }

        // Remove stale figure PNGs for this page no longer referenced by its Markdown.
        val referenced = CropDirectiveParser.extractAssetRefs(result, assetSlug)
        val prefix = String.format(Locale.US, "p%03d_fig_", pageNumber)
        assetsSlugDir.listFiles()?.forEach { f ->
            if (f.isFile && f.name.startsWith(prefix) && f.name.endsWith(".png") && f.name !in referenced) {
                f.delete()
            }
        }
        return result
    }

    private fun deletePageAssets(assetsSlugDir: File, pageNumber: Int) {
        if (!assetsSlugDir.isDirectory) return
        val prefix = String.format(Locale.US, "p%03d_fig_", pageNumber)
        assetsSlugDir.listFiles()?.forEach { f ->
            if (f.isFile && f.name.startsWith(prefix)) f.delete()
        }
    }

    private fun persistMarkdownAndMeta(
        mdFile: File,
        metaFile: File,
        meta: JSONObject,
        pageBlocks: Map<Int, String>,
    ) {
        val rendered = MarkdownPageStore.render(pageBlocks)
        mdFile.parentFile?.mkdirs()
        val tmpMd = File(mdFile.parentFile, "${mdFile.name}.tmp")
        try {
            tmpMd.writeText(rendered.fullText, Charsets.UTF_8)
            moveAtomically(tmpMd, mdFile)
        } finally {
            if (tmpMd.exists()) tmpMd.delete()
        }

        val pagesArr = meta.optJSONArray("pages")
        if (pagesArr != null) {
            for (i in 0 until pagesArr.length()) {
                val pageObj = pagesArr.optJSONObject(i) ?: continue
                val pageNum = pageObj.optInt("page_number", i + 1)
                val range = rendered.ranges[pageNum]
                if (range != null) {
                    pageObj.put("markdown_start_line", range.startLine)
                    pageObj.put("markdown_end_line", range.endLine)
                } else {
                    pageObj.put("markdown_start_line", JSONObject.NULL)
                    pageObj.put("markdown_end_line", JSONObject.NULL)
                }
            }
        }

        val tmpMeta = File(metaFile.parentFile, "${metaFile.name}.tmp")
        try {
            tmpMeta.writeText(meta.toString(2) + "\n", Charsets.UTF_8)
            moveAtomically(tmpMeta, metaFile)
        } finally {
            if (tmpMeta.exists()) tmpMeta.delete()
        }
    }

    private fun setActive(noteKey: String, state: ActiveSyncState) {
        if (state == ActiveSyncState.IDLE) activeStates.remove(noteKey)
        else activeStates[noteKey] = state
        bumpVersion()
    }

    private fun shortHash(s: String): String {
        val bytes = MessageDigest.getInstance("SHA-256").digest(s.toByteArray(Charsets.UTF_8))
        return buildString(6) {
            for (i in 0 until 3) {
                val b = bytes[i].toInt() and 0xFF
                append(HEX[b ushr 4]).append(HEX[b and 0x0F])
            }
        }
    }

    private fun moveAtomically(src: File, dst: File) {
        if (!src.renameTo(dst)) {
            src.copyTo(dst, overwrite = true)
            src.delete()
        }
    }

    companion object {
        private const val TAG = "xnotes.sync"
        private val HEX = charArrayOf('0', '1', '2', '3', '4', '5', '6', '7', '8', '9', 'a', 'b', 'c', 'd', 'e', 'f')
    }
}
