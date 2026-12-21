package com.xnotes.platform

import android.content.Context
import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import com.xnotes.core.model.Stroke
import com.xnotes.core.stats.HourBucket
import com.xnotes.core.stats.StrokeLength
import com.xnotes.core.stats.WritingStatsQuery
import org.json.JSONObject
import java.time.Instant
import java.time.ZoneId
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit

/**
 * Process-wide persistence store for hourly handwriting length stats.
 * Writes are debounced on a background single-thread executor so pen-up never blocks the UI thread.
 */
class WritingStatsStore private constructor(appContext: Context) {
    private val store = JsonStore.writingStats(appContext)
    private val lock = Any()
    private val buckets = HashMap<String, HourBucket>()
    private val mainHandler = Handler(Looper.getMainLooper())
    private val writer = Executors.newSingleThreadScheduledExecutor { r ->
        Thread(r, "xnotes-writing-stats").apply { isDaemon = true }
    }
    private var pendingSave: ScheduledFuture<*>? = null
    private var versionBumpQueued = false

    /** Bumped on the main thread when new strokes are recorded, so Compose screens refresh reactively. */
    var version by mutableIntStateOf(0)
        private set

    init {
        load()
    }

    private fun load() {
        val root = store.read()
        val hours = root.optJSONObject("hours") ?: return
        synchronized(lock) {
            val keys = hours.keys()
            while (keys.hasNext()) {
                val key = keys.next()
                val obj = hours.optJSONObject(key) ?: continue
                val mm = obj.optDouble("mm", 0.0)
                val n = obj.optInt("n", 0)
                if (mm.isFinite() && mm > 0.0 && n > 0) {
                    buckets[key] = HourBucket(mm, n)
                }
            }
        }
    }

    /** Record one committed non-ephemeral stroke using its document DPI. */
    fun recordStroke(stroke: Stroke, dpi: Int, atMillis: Long = System.currentTimeMillis()) {
        val mm = StrokeLength.mmOf(stroke, dpi)
        if (mm <= 0.0) return
        val dt = Instant.ofEpochMilli(atMillis).atZone(ZoneId.systemDefault()).toLocalDateTime()
        val key = WritingStatsQuery.hourKey(dt)
        synchronized(lock) {
            val prev = buckets[key]
            buckets[key] = HourBucket((prev?.lengthMm ?: 0.0) + mm, (prev?.strokes ?: 0) + 1)
            scheduleSaveLocked()
        }
        queueVersionBump()
    }

    /** Immutable snapshot of all stored hourly buckets. */
    fun snapshot(): Map<String, HourBucket> = synchronized(lock) { HashMap(buckets) }

    private fun queueVersionBump() {
        synchronized(lock) {
            if (versionBumpQueued) return
            versionBumpQueued = true
        }
        mainHandler.post {
            synchronized(lock) { versionBumpQueued = false }
            version++
        }
    }

    private fun scheduleSaveLocked() {
        pendingSave?.cancel(false)
        pendingSave = writer.schedule({ flush() }, SAVE_DEBOUNCE_MS, TimeUnit.MILLISECONDS)
    }

    /** Write the current snapshot to disk atomically (safe to call from background thread). */
    fun flush() {
        val copy = snapshot()
        val hours = JSONObject()
        for ((k, b) in copy) {
            hours.put(k, JSONObject().put("mm", b.lengthMm).put("n", b.strokes))
        }
        store.write(JSONObject().put("version", 1).put("hours", hours))
    }

    companion object {
        private const val SAVE_DEBOUNCE_MS = 1500L

        @Volatile
        private var instance: WritingStatsStore? = null

        fun shared(context: Context): WritingStatsStore =
            instance ?: synchronized(this) {
                instance ?: WritingStatsStore(context.applicationContext).also { instance = it }
            }
    }
}
