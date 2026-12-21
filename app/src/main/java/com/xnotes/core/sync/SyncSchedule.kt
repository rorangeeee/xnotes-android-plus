package com.xnotes.core.sync

/** Scheduling mode for incremental Vision recognition. */
enum class VisionIntervalMode(val id: String) {
    /** Run Vision recognition every N incremental note exports (default 1 = every export). */
    INCREMENTS("increments"),

    /** Run Vision recognition at most once every N hours when pages are pending. */
    HOURS("hours"),

    /** Run Vision recognition at most once every N days when pages are pending. */
    DAYS("days"),
    ;

    companion object {
        fun fromId(raw: String?): VisionIntervalMode =
            entries.firstOrNull { it.id == raw?.trim()?.lowercase() } ?: INCREMENTS
    }
}

/** Scheduling mode for per-notebook Git synchronization. */
enum class GitIntervalMode(val id: String) {
    /** Trigger Git sync immediately after each Vision recognition update (default). */
    FOLLOW_VISION("follow_vision"),

    /** Run Git sync at most once every N hours when recognized output has unsynced changes. */
    HOURS("hours"),

    /** Run Git sync at most once every N days when recognized output has unsynced changes. */
    DAYS("days"),
    ;

    companion object {
        fun fromId(raw: String?): GitIntervalMode =
            entries.firstOrNull { it.id == raw?.trim()?.lowercase() } ?: FOLLOW_VISION
    }
}

/** Effective Vision recognition schedule (mode + positive integer value). */
data class VisionSchedule(
    val mode: VisionIntervalMode = VisionIntervalMode.INCREMENTS,
    val value: Int = 1,
) {
    val safeValue: Int get() = value.coerceIn(1, SyncSchedule.MAX_INTERVAL_VALUE)

    fun intervalMs(): Long = when (mode) {
        VisionIntervalMode.INCREMENTS -> 0L
        VisionIntervalMode.HOURS -> safeValue.toLong() * SyncSchedule.HOUR_MS
        VisionIntervalMode.DAYS -> safeValue.toLong() * SyncSchedule.DAY_MS
    }
}

/** Effective Git synchronization schedule (mode + positive integer value). */
data class GitSchedule(
    val mode: GitIntervalMode = GitIntervalMode.FOLLOW_VISION,
    val value: Int = 1,
) {
    val safeValue: Int get() = value.coerceIn(1, SyncSchedule.MAX_INTERVAL_VALUE)

    fun intervalMs(): Long = when (mode) {
        GitIntervalMode.FOLLOW_VISION -> 0L
        GitIntervalMode.HOURS -> safeValue.toLong() * SyncSchedule.HOUR_MS
        GitIntervalMode.DAYS -> safeValue.toLong() * SyncSchedule.DAY_MS
    }
}

/** Pure decision helpers for Vision recognition and Git sync interval throttling. */
object SyncSchedule {
    const val MAX_INTERVAL_VALUE = 999
    const val HOUR_MS = 3_600_000L
    const val DAY_MS = 86_400_000L

    fun shouldRunVision(
        schedule: VisionSchedule,
        pendingIncrements: Int,
        hasPendingPages: Boolean,
        lastVisionSyncMs: Long,
        nowMs: Long,
    ): Boolean {
        if (!hasPendingPages) return false
        return when (schedule.mode) {
            VisionIntervalMode.INCREMENTS -> pendingIncrements >= schedule.safeValue
            VisionIntervalMode.HOURS, VisionIntervalMode.DAYS ->
                lastVisionSyncMs <= 0L || (nowMs - lastVisionSyncMs) >= schedule.intervalMs()
        }
    }

    fun shouldRunGit(
        schedule: GitSchedule,
        afterVisionUpdate: Boolean,
        gitDirty: Boolean,
        lastGitSyncMs: Long,
        nowMs: Long,
    ): Boolean = when (schedule.mode) {
        GitIntervalMode.FOLLOW_VISION -> afterVisionUpdate
        GitIntervalMode.HOURS, GitIntervalMode.DAYS ->
            gitDirty && (lastGitSyncMs <= 0L || (nowMs - lastGitSyncMs) >= schedule.intervalMs())
    }
}
