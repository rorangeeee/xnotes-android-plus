package com.xnotes.platform

import android.content.Context
import android.graphics.Bitmap
import android.util.Log
import com.xnotes.canvas.PdfPageFilter
import com.xnotes.core.geometry.Rect
import com.xnotes.core.history.NotePageSyncTracker
import com.xnotes.core.history.NotePageTrigger
import com.xnotes.core.history.PageSyncSnapshot
import com.xnotes.core.model.PageLayers
import com.xnotes.core.model.PaperStrips
import com.xnotes.core.model.Rgba
import com.xnotes.core.model.Rooms
import com.xnotes.core.model.Stroke
import com.xnotes.core.model.paintPaperStrips
import com.xnotes.core.pdf.MarkupPainter
import com.xnotes.core.text.FlowFrame
import com.xnotes.core.text.FlowPainter
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.TreeMap
import kotlin.math.ceil

/**
 * Exports changed notebook pages as overwritten full-page PNGs organized per notebook:
 *
 * ```
 * NotePages/
 *   notes/<note_key>/
 *     pages/p001.png, p002.png, ...
 *     meta.json          (per-page hashes, revisions, and reserved Markdown line-range fields)
 *   changes.jsonl        (append-only log of exit events with changed/removed pages)
 *   latest.json          (snapshot of the most recent exit event)
 * ```
 */
class NotePageExporter(context: Context) {

    class PageRenderTask(
        val snapshot: PageSyncSnapshot,
        val cover: Rect,
        val paperColor: Rgba,
        val paperStrips: List<PaperStrips>,
        val flowFrame: FlowFrame? = null,
        val flowPageIndex: Int? = null,
    )

    class Batch(
        val timestampMs: Long,
        val trigger: NotePageTrigger,
        val docTitle: String,
        val docName: String?,
        val docUri: String?,
        val dpi: Int,
        val pdfFile: File?,
        val pdfFilter: PdfPageFilter,
        val pageCount: Int,
        val allPageHashes: List<String>,
        val changedPages: List<PageRenderTask>,
        val removedPageNumbers: List<Int>,
    )

    val baseDir: File = File(context.getExternalFilesDir(null) ?: context.filesDir, DIR_NAME)
    private val notesDir: File = File(baseDir, "notes")
    private val changesFile: File = File(baseDir, "changes.jsonl")
    private val latestFile: File = File(baseDir, "latest.json")
    private val writeLock = Any()

    /** Render changed pages, overwrite `pNNN.png`, update `meta.json`, and log the change event. */
    fun export(batch: Batch) {
        if (batch.changedPages.isEmpty() && batch.removedPageNumbers.isEmpty()) return
        runCatching {
            synchronized(writeLock) {
                val noteKey = NotePageSyncTracker.noteKey(batch.docTitle, batch.docUri)
                val noteDir = File(notesDir, noteKey)
                val pagesDir = File(noteDir, "pages")
                val metaFile = File(noteDir, "meta.json")
                if (!pagesDir.exists()) pagesDir.mkdirs()

                val zoned = Instant.ofEpochMilli(batch.timestampMs).atZone(ZoneId.systemDefault())
                val isoTime = DateTimeFormatter.ISO_OFFSET_DATE_TIME.format(zoned)

                val existingMeta = readExistingMeta(metaFile)
                val oldPagesByNum = HashMap<Int, JSONObject>()
                existingMeta?.optJSONArray("pages")?.let { arr ->
                    for (i in 0 until arr.length()) {
                        val obj = arr.optJSONObject(i) ?: continue
                        val num = obj.optInt("page_number", -1)
                        if (num > 0) oldPagesByNum[num] = obj
                    }
                }
                val markdownFile = existingMeta?.optString("markdown_file", "").orEmpty()
                    .ifEmpty { "${NotePageSyncTracker.sanitizeFileStem(batch.docTitle)}.md" }

                val updatedPagesByNum = HashMap<Int, JSONObject>()
                val changedEvents = ArrayList<JSONObject>()

                val needsPdf = batch.pdfFile != null && batch.changedPages.any { it.snapshot.pdfKey != null }
                val pdfSrc = if (needsPdf) runCatching { PdfSource.create(batch.pdfFile!!) }.getOrNull() else null
                try {
                    for (task in batch.changedPages) {
                        val snap = task.snapshot
                        val layout = NotePageSyncTracker.computeFullPageLayout(
                            cover = task.cover,
                            items = snap.items,
                            paperColor = task.paperColor,
                            isPdfPage = snap.pdfKey != null,
                            hasFlow = snap.hasFlow,
                            flowInkColor = task.flowFrame?.defaultColor,
                        )
                        val pngName = String.format(Locale.US, "p%03d.png", snap.pageNumber)
                        val relPath = "pages/$pngName"
                        val finalPng = File(pagesDir, pngName)
                        val tmpPng = File(pagesDir, "$pngName.tmp")

                        val surface = AndroidRasterSurface.create(layout.widthPx, layout.heightPx)
                        try {
                            surface.fill(layout.background)
                            val r = surface.renderer()
                            r.scale(layout.scale, layout.scale)
                            r.translate(-layout.crop.left, -layout.crop.top)
                            paintPaperStrips(r, task.paperStrips)

                            if (pdfSrc != null && snap.pdfKey != null) {
                                val sw = snap.sourceWidth
                                val sh = snap.sourceHeight
                                if (sw > 0.0 && sh > 0.0) {
                                    val rw = ceil(sw * layout.scale).toInt().coerceAtLeast(1)
                                    val rh = ceil(sh * layout.scale).toInt().coerceAtLeast(1)
                                    val pxPerPt = layout.scale * batch.dpi / 72.0
                                    pdfSrc.renderRegion(snap.pdfKey, pxPerPt, 0, 0, rw, rh, batch.pdfFilter, snap.markups)?.let { bg ->
                                        val at = Rect(0.0, 0.0, rw / layout.scale, rh / layout.scale)
                                        if (snap.rooms.isNotEmpty()) {
                                            Rooms.drawBanded(r, bg, at, snap.rooms, sw, sh)
                                        } else {
                                            r.save()
                                            r.clipRect(Rect(0.0, 0.0, sw, sh))
                                            r.drawRaster(bg, at)
                                            r.restore()
                                        }
                                        bg.recycle()
                                    }
                                }
                            } else if (snap.pdfKey == null && snap.markups.isNotEmpty()) {
                                MarkupPainter.paint(r, snap.markups, batch.dpi / 72.0)
                            }

                            val under = PageLayers.underText(snap.items)
                            for (i in 0 until under) snap.items[i].paint(r)
                            if (snap.hasFlow && task.flowFrame != null && task.flowPageIndex != null) {
                                FlowPainter.paintPage(
                                    r,
                                    task.flowFrame,
                                    task.flowPageIndex,
                                    layout.crop,
                                    math = true,
                                    chrome = false,
                                    marks = false,
                                )
                            }
                            for (i in under until snap.items.size) snap.items[i].paint(r)

                            FileOutputStream(tmpPng).use { out ->
                                if (!surface.bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)) {
                                    throw IOException("PNG compress failed for $pngName")
                                }
                            }
                            moveAtomically(tmpPng, finalPng)
                        } finally {
                            surface.recycle()
                            if (tmpPng.exists()) tmpPng.delete()
                        }

                        val oldEntry = oldPagesByNum[snap.pageNumber]
                        val nextRev = (oldEntry?.optInt("revision", 0) ?: 0) + 1
                        val syncedHash = if (oldEntry != null && !oldEntry.isNull("synced_hash")) {
                            oldEntry.optString("synced_hash", "").ifEmpty { null }
                        } else null
                        val mdStart = if (oldEntry != null && !oldEntry.isNull("markdown_start_line")) {
                            oldEntry.optInt("markdown_start_line")
                        } else null
                        val mdEnd = if (oldEntry != null && !oldEntry.isNull("markdown_end_line")) {
                            oldEntry.optInt("markdown_end_line")
                        } else null

                        val kindCounts = TreeMap<String, Int>()
                        for (item in snap.items) {
                            kindCounts[item.kind] = (kindCounts[item.kind] ?: 0) + 1
                        }
                        val itemKinds = JSONObject()
                        for ((k, v) in kindCounts) itemKinds.put(k, v)
                        val strokeCount = snap.items.count { it is Stroke }

                        val pageObj = JSONObject()
                            .put("page_index", snap.pageIndex)
                            .put("page_number", snap.pageNumber)
                            .put("image_file", relPath)
                            .put("image_width", layout.widthPx)
                            .put("image_height", layout.heightPx)
                            .put("background_rgba", rgbaArray(layout.background))
                            .put("content_hash", snap.contentHash)
                            .put("revision", nextRev)
                            .put("updated_ms", batch.timestampMs)
                            .put("updated_iso", isoTime)
                            .put("is_empty", snap.isEmpty)
                            .put("item_count", snap.items.size)
                            .put("item_kinds", itemKinds)
                            .put("stroke_count", strokeCount)
                            .put("has_flow", snap.hasFlow)
                            .put("synced_hash", syncedHash ?: JSONObject.NULL)
                            .put("needs_sync", snap.contentHash != syncedHash)
                            .put("markdown_start_line", mdStart ?: JSONObject.NULL)
                            .put("markdown_end_line", mdEnd ?: JSONObject.NULL)
                        if (snap.hasFlow && !snap.flowText.isNullOrBlank()) {
                            pageObj.put("flow_text", snap.flowText)
                        }
                        updatedPagesByNum[snap.pageNumber] = pageObj

                        changedEvents.add(
                            JSONObject()
                                .put("page_index", snap.pageIndex)
                                .put("page_number", snap.pageNumber)
                                .put("change_kind", snap.changeKind.id)
                                .put("image_file", "notes/$noteKey/$relPath")
                                .put("content_hash", snap.contentHash)
                                .put("revision", nextRev)
                                .put("image_width", layout.widthPx)
                                .put("image_height", layout.heightPx)
                                .put("is_empty", snap.isEmpty)
                                .put("item_count", snap.items.size)
                                .put("item_kinds", itemKinds)
                                .put("stroke_count", strokeCount)
                                .put("has_flow", snap.hasFlow)
                                .put("markdown_start_line", mdStart ?: JSONObject.NULL)
                                .put("markdown_end_line", mdEnd ?: JSONObject.NULL),
                        )
                    }
                } finally {
                    pdfSrc?.close()
                }

                // Delete stale PNGs for trailing pages removed since the last export.
                val removedSet = sortedSetOf<Int>()
                removedSet.addAll(batch.removedPageNumbers.filter { it > batch.pageCount })
                for (oldNum in oldPagesByNum.keys) {
                    if (oldNum > batch.pageCount) removedSet.add(oldNum)
                }
                pagesDir.listFiles()?.forEach { f ->
                    val match = PAGE_PNG_REGEX.matchEntire(f.name) ?: return@forEach
                    val num = match.groupValues[1].toIntOrNull() ?: return@forEach
                    if (num > batch.pageCount) {
                        f.delete()
                        removedSet.add(num)
                    }
                }

                val removedEvents = JSONArray()
                for (num in removedSet) {
                    val oldEntry = oldPagesByNum[num]
                    val mdStart = if (oldEntry != null && !oldEntry.isNull("markdown_start_line")) {
                        oldEntry.optInt("markdown_start_line")
                    } else null
                    val mdEnd = if (oldEntry != null && !oldEntry.isNull("markdown_end_line")) {
                        oldEntry.optInt("markdown_end_line")
                    } else null
                    removedEvents.put(
                        JSONObject()
                            .put("page_number", num)
                            .put("markdown_start_line", mdStart ?: JSONObject.NULL)
                            .put("markdown_end_line", mdEnd ?: JSONObject.NULL),
                    )
                }

                // Rebuild meta.json preserving untouched pages and reserved Markdown sync fields.
                val pagesArr = JSONArray()
                for (idx in 0 until batch.pageCount) {
                    val pageNum = idx + 1
                    val currentHash = batch.allPageHashes.getOrNull(idx) ?: ""
                    val updated = updatedPagesByNum[pageNum]
                    if (updated != null) {
                        pagesArr.put(updated)
                    } else {
                        val old = oldPagesByNum[pageNum]
                        if (old != null) {
                            val kept = JSONObject(old.toString())
                            kept.put("page_index", idx)
                            kept.put("page_number", pageNum)
                            kept.put("content_hash", currentHash)
                            val hasImage = !kept.isNull("image_file")
                            val syncedHash = if (!kept.isNull("synced_hash")) kept.optString("synced_hash", "").ifEmpty { null } else null
                            kept.put("needs_sync", hasImage && currentHash != syncedHash)
                            if (!kept.has("markdown_start_line")) kept.put("markdown_start_line", JSONObject.NULL)
                            if (!kept.has("markdown_end_line")) kept.put("markdown_end_line", JSONObject.NULL)
                            if (!kept.has("synced_hash")) kept.put("synced_hash", JSONObject.NULL)
                            pagesArr.put(kept)
                        } else {
                            pagesArr.put(
                                JSONObject()
                                    .put("page_index", idx)
                                    .put("page_number", pageNum)
                                    .put("image_file", JSONObject.NULL)
                                    .put("content_hash", currentHash)
                                    .put("revision", 0)
                                    .put("synced_hash", JSONObject.NULL)
                                    .put("needs_sync", false)
                                    .put("markdown_start_line", JSONObject.NULL)
                                    .put("markdown_end_line", JSONObject.NULL),
                            )
                        }
                    }
                }

                val metaObj = JSONObject()
                    .put("schema_version", 1)
                    .put("note_key", noteKey)
                    .put("doc_title", batch.docTitle)
                    .put("doc_name", batch.docName ?: JSONObject.NULL)
                    .put("doc_uri", batch.docUri ?: JSONObject.NULL)
                    .put("markdown_file", markdownFile)
                    .put("page_count", batch.pageCount)
                    .put("updated_ms", batch.timestampMs)
                    .put("updated_iso", isoTime)
                    .put("pages", pagesArr)

                val tmpMeta = File(noteDir, "meta.json.tmp")
                try {
                    tmpMeta.writeText(metaObj.toString(2) + "\n", Charsets.UTF_8)
                    moveAtomically(tmpMeta, metaFile)
                } finally {
                    if (tmpMeta.exists()) tmpMeta.delete()
                }

                val eventObj = JSONObject()
                    .put("schema_version", 1)
                    .put("timestamp_ms", batch.timestampMs)
                    .put("timestamp_iso", isoTime)
                    .put("trigger", batch.trigger.id)
                    .put("note_key", noteKey)
                    .put("meta_file", "notes/$noteKey/meta.json")
                    .put("doc_title", batch.docTitle)
                    .put("doc_name", batch.docName ?: JSONObject.NULL)
                    .put("doc_uri", batch.docUri ?: JSONObject.NULL)
                    .put("page_count", batch.pageCount)
                    .put("changed_pages", JSONArray(changedEvents))
                    .put("removed_pages", removedEvents)

                FileOutputStream(changesFile, true).use { out ->
                    out.write((eventObj.toString() + "\n").toByteArray(Charsets.UTF_8))
                }

                val tmpLatest = File(baseDir, "latest.json.tmp")
                try {
                    tmpLatest.writeText(eventObj.toString(2) + "\n", Charsets.UTF_8)
                    moveAtomically(tmpLatest, latestFile)
                } finally {
                    if (tmpLatest.exists()) tmpLatest.delete()
                }

                Log.i(
                    TAG,
                    "synced ${batch.trigger.id} '${batch.docTitle}' ($noteKey) " +
                        "changed=${batch.changedPages.map { it.snapshot.pageNumber }} removed=${removedSet.toList()}",
                )
            }
        }.onFailure { err ->
            Log.e(TAG, "note page sync export failed", err)
        }
    }

    private fun readExistingMeta(file: File): JSONObject? {
        if (!file.exists()) return null
        return runCatching { JSONObject(file.readText(Charsets.UTF_8)) }.getOrNull()
    }

    private fun moveAtomically(src: File, dst: File) {
        if (!src.renameTo(dst)) {
            src.copyTo(dst, overwrite = true)
            src.delete()
        }
    }

    private fun rgbaArray(c: Rgba): JSONArray =
        JSONArray().put(c.r).put(c.g).put(c.b).put(c.a)

    companion object {
        const val DIR_NAME = "NotePages"
        private const val TAG = "xnotes.pagesync"
        private val PAGE_PNG_REGEX = Regex("^p(\\d+)\\.png$")
    }
}
