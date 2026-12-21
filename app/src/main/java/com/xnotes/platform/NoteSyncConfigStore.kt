package com.xnotes.platform

import android.content.Context
import com.xnotes.core.sync.GitIntervalMode
import com.xnotes.core.sync.GitSchedule
import com.xnotes.core.sync.SyncSchedule
import com.xnotes.core.sync.VisionIntervalMode
import com.xnotes.core.sync.VisionSchedule
import com.xnotes.settings.Preferences
import org.json.JSONObject
import java.io.File

/** Per-notebook Vision recognition and Git sync configuration plus latest runtime status. */
data class NoteSyncConfig(
    val noteKey: String,
    val docTitle: String,
    val docUri: String? = null,
    val recognitionEnabled: Boolean = false,
    val gitEnabled: Boolean = false,
    val gitRepoUrl: String = "",
    val gitTargetDir: String = "~",
    val gitBranch: String = "",
    val gitTokenOverride: String = "",
    /** Optional per-notebook Vision schedule override; null inherits global [Preferences]. */
    val visionIntervalMode: VisionIntervalMode? = null,
    val visionIntervalValue: Int = 1,
    /** Optional per-notebook Git schedule override; null inherits global [Preferences]. */
    val gitIntervalMode: GitIntervalMode? = null,
    val gitIntervalValue: Int = 1,
    /** Number of incremental note exports accumulated since the last Vision recognition run. */
    val pendingVisionIncrements: Int = 0,
    /** True when recognized Markdown has changes not yet pushed to Git. */
    val gitDirty: Boolean = false,
    val lastVisionSyncMs: Long = 0L,
    val lastGitSyncMs: Long = 0L,
    val lastError: String? = null,
    val gitConflict: Boolean = false,
    val conflictMessage: String? = null,
) {
    /** Enforces the invariant that Git sync requires Vision recognition and bounds numeric fields. */
    fun normalized(): NoteSyncConfig = copy(
        gitEnabled = if (recognitionEnabled) gitEnabled else false,
        visionIntervalValue = visionIntervalValue.coerceIn(1, SyncSchedule.MAX_INTERVAL_VALUE),
        gitIntervalValue = gitIntervalValue.coerceIn(1, SyncSchedule.MAX_INTERVAL_VALUE),
        pendingVisionIncrements = pendingVisionIncrements.coerceAtLeast(0),
    )

    fun effectiveVisionSchedule(prefs: Preferences): VisionSchedule =
        if (visionIntervalMode != null) {
            VisionSchedule(visionIntervalMode, visionIntervalValue.coerceIn(1, SyncSchedule.MAX_INTERVAL_VALUE))
        } else {
            VisionSchedule(prefs.visionIntervalMode, prefs.visionIntervalValue.coerceIn(1, SyncSchedule.MAX_INTERVAL_VALUE))
        }

    fun effectiveGitSchedule(prefs: Preferences): GitSchedule =
        if (gitIntervalMode != null) {
            GitSchedule(gitIntervalMode, gitIntervalValue.coerceIn(1, SyncSchedule.MAX_INTERVAL_VALUE))
        } else {
            GitSchedule(prefs.gitIntervalMode, prefs.gitIntervalValue.coerceIn(1, SyncSchedule.MAX_INTERVAL_VALUE))
        }

    fun toJson(): JSONObject = JSONObject()
        .put("note_key", noteKey)
        .put("doc_title", docTitle)
        .put("doc_uri", docUri ?: JSONObject.NULL)
        .put("recognition_enabled", recognitionEnabled)
        .put("git_enabled", if (recognitionEnabled) gitEnabled else false)
        .put("git_repo_url", gitRepoUrl)
        .put("git_target_dir", gitTargetDir)
        .put("git_branch", gitBranch)
        .put("git_token_override", gitTokenOverride)
        .put("vision_interval_mode", visionIntervalMode?.id ?: JSONObject.NULL)
        .put("vision_interval_value", visionIntervalValue.coerceIn(1, SyncSchedule.MAX_INTERVAL_VALUE))
        .put("git_interval_mode", gitIntervalMode?.id ?: JSONObject.NULL)
        .put("git_interval_value", gitIntervalValue.coerceIn(1, SyncSchedule.MAX_INTERVAL_VALUE))
        .put("pending_vision_increments", pendingVisionIncrements.coerceAtLeast(0))
        .put("git_dirty", gitDirty)
        .put("last_vision_sync_ms", lastVisionSyncMs)
        .put("last_git_sync_ms", lastGitSyncMs)
        .put("last_error", lastError ?: JSONObject.NULL)
        .put("git_conflict", gitConflict)
        .put("conflict_message", conflictMessage ?: JSONObject.NULL)

    companion object {
        fun fromJson(noteKey: String, o: JSONObject): NoteSyncConfig {
            val recEnabled = o.optBoolean("recognition_enabled", false)
            val rawVisionMode = if (o.isNull("vision_interval_mode")) null else o.optString("vision_interval_mode", "").ifBlank { null }
            val rawGitMode = if (o.isNull("git_interval_mode")) null else o.optString("git_interval_mode", "").ifBlank { null }
            return NoteSyncConfig(
                noteKey = o.optString("note_key", noteKey).ifEmpty { noteKey },
                docTitle = o.optString("doc_title", noteKey),
                docUri = if (o.isNull("doc_uri")) null else o.optString("doc_uri").ifEmpty { null },
                recognitionEnabled = recEnabled,
                gitEnabled = recEnabled && o.optBoolean("git_enabled", false),
                gitRepoUrl = o.optString("git_repo_url", "").trim(),
                gitTargetDir = o.optString("git_target_dir", "~").trim().ifEmpty { "~" },
                gitBranch = o.optString("git_branch", "").trim(),
                gitTokenOverride = o.optString("git_token_override", "").trim(),
                visionIntervalMode = rawVisionMode?.let { VisionIntervalMode.fromId(it) },
                visionIntervalValue = o.optInt("vision_interval_value", 1).coerceIn(1, SyncSchedule.MAX_INTERVAL_VALUE),
                gitIntervalMode = rawGitMode?.let { GitIntervalMode.fromId(it) },
                gitIntervalValue = o.optInt("git_interval_value", 1).coerceIn(1, SyncSchedule.MAX_INTERVAL_VALUE),
                pendingVisionIncrements = o.optInt("pending_vision_increments", 0).coerceAtLeast(0),
                gitDirty = o.optBoolean("git_dirty", false),
                lastVisionSyncMs = o.optLong("last_vision_sync_ms", 0L),
                lastGitSyncMs = o.optLong("last_git_sync_ms", 0L),
                lastError = if (o.isNull("last_error")) null else o.optString("last_error").ifEmpty { null },
                gitConflict = o.optBoolean("git_conflict", false),
                conflictMessage = if (o.isNull("conflict_message")) null else o.optString("conflict_message").ifEmpty { null },
            ).normalized()
        }
    }
}

/**
 * Atomic JSON store for [NoteSyncConfig] records under `filesDir/config/note_sync_configs.json`.
 */
class NoteSyncConfigStore(context: Context, private val onChange: () -> Unit = {}) {
    private val store = JsonStore(File(File(context.applicationContext.filesDir, "config"), "note_sync_configs.json"))
    private val configs = LinkedHashMap<String, NoteSyncConfig>()

    init {
        val root = store.read()
        for (key in root.keys()) {
            val obj = root.optJSONObject(key) ?: continue
            configs[key] = NoteSyncConfig.fromJson(key, obj)
        }
    }

    @Synchronized
    fun get(noteKey: String): NoteSyncConfig? = configs[noteKey]

    @Synchronized
    fun put(config: NoteSyncConfig) {
        val normalized = config.normalized()
        configs[normalized.noteKey] = normalized
        persistLocked()
        onChange()
    }

    @Synchronized
    fun update(noteKey: String, defaultTitle: String = noteKey, defaultUri: String? = null, transform: (NoteSyncConfig) -> NoteSyncConfig): NoteSyncConfig {
        val current = configs[noteKey] ?: NoteSyncConfig(noteKey = noteKey, docTitle = defaultTitle, docUri = defaultUri)
        val updated = transform(current).normalized()
        configs[noteKey] = updated
        persistLocked()
        onChange()
        return updated
    }

    @Synchronized
    fun allRecognitionEnabled(): List<NoteSyncConfig> =
        configs.values.filter { it.recognitionEnabled }.sortedBy { it.docTitle.lowercase() }

    @Synchronized
    fun all(): List<NoteSyncConfig> = configs.values.toList()

    private fun persistLocked() {
        val root = JSONObject()
        for ((k, v) in configs) root.put(k, v.toJson())
        store.write(root)
    }
}
