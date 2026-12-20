package com.xnotes.platform

import android.content.Context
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
    val lastVisionSyncMs: Long = 0L,
    val lastGitSyncMs: Long = 0L,
    val lastError: String? = null,
    val gitConflict: Boolean = false,
    val conflictMessage: String? = null,
) {
    fun toJson(): JSONObject = JSONObject()
        .put("note_key", noteKey)
        .put("doc_title", docTitle)
        .put("doc_uri", docUri ?: JSONObject.NULL)
        .put("recognition_enabled", recognitionEnabled)
        .put("git_enabled", gitEnabled)
        .put("git_repo_url", gitRepoUrl)
        .put("git_target_dir", gitTargetDir)
        .put("git_branch", gitBranch)
        .put("git_token_override", gitTokenOverride)
        .put("last_vision_sync_ms", lastVisionSyncMs)
        .put("last_git_sync_ms", lastGitSyncMs)
        .put("last_error", lastError ?: JSONObject.NULL)
        .put("git_conflict", gitConflict)
        .put("conflict_message", conflictMessage ?: JSONObject.NULL)

    companion object {
        fun fromJson(noteKey: String, o: JSONObject): NoteSyncConfig = NoteSyncConfig(
            noteKey = o.optString("note_key", noteKey).ifEmpty { noteKey },
            docTitle = o.optString("doc_title", noteKey),
            docUri = if (o.isNull("doc_uri")) null else o.optString("doc_uri").ifEmpty { null },
            recognitionEnabled = o.optBoolean("recognition_enabled", false),
            gitEnabled = o.optBoolean("git_enabled", false),
            gitRepoUrl = o.optString("git_repo_url", "").trim(),
            gitTargetDir = o.optString("git_target_dir", "~").trim().ifEmpty { "~" },
            gitBranch = o.optString("git_branch", "").trim(),
            gitTokenOverride = o.optString("git_token_override", "").trim(),
            lastVisionSyncMs = o.optLong("last_vision_sync_ms", 0L),
            lastGitSyncMs = o.optLong("last_git_sync_ms", 0L),
            lastError = if (o.isNull("last_error")) null else o.optString("last_error").ifEmpty { null },
            gitConflict = o.optBoolean("git_conflict", false),
            conflictMessage = if (o.isNull("conflict_message")) null else o.optString("conflict_message").ifEmpty { null },
        )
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
        configs[config.noteKey] = config
        persistLocked()
        onChange()
    }

    @Synchronized
    fun update(noteKey: String, defaultTitle: String = noteKey, defaultUri: String? = null, transform: (NoteSyncConfig) -> NoteSyncConfig): NoteSyncConfig {
        val current = configs[noteKey] ?: NoteSyncConfig(noteKey = noteKey, docTitle = defaultTitle, docUri = defaultUri)
        val updated = transform(current)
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
