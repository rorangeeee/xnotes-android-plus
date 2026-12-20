package com.xnotes.core.history

import com.xnotes.core.geometry.Rect
import com.xnotes.core.model.AudioItem
import com.xnotes.core.model.CanvasItem
import com.xnotes.core.model.ConnectorItem
import com.xnotes.core.model.Document
import com.xnotes.core.model.ImageItem
import com.xnotes.core.model.Page
import com.xnotes.core.model.Rgba
import com.xnotes.core.model.Room
import com.xnotes.core.model.ShapeItem
import com.xnotes.core.model.Stroke
import com.xnotes.core.model.TapeItem
import com.xnotes.core.model.TextItem
import com.xnotes.core.model.TextMarkup
import com.xnotes.core.model.deepCopyAll
import com.xnotes.core.model.sourceHeight
import com.xnotes.core.model.sourceWidth
import com.xnotes.core.pal.TextMeasurer
import com.xnotes.core.text.FlowFrame
import com.xnotes.core.text.PlacedLine
import com.xnotes.core.text.TextFlow
import com.xnotes.core.tools.Tool
import java.security.MessageDigest
import java.util.IdentityHashMap
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.sqrt

/** Lifecycle event that triggered a full-page note sync export. */
enum class NotePageTrigger(val id: String) {
    EXIT_NOTE("exit_note"),
    APP_PAUSE("app_pause"),
}

/** How a page changed relative to the document's baseline hash list. */
enum class PageChangeKind(val id: String) {
    ADDED("added"),
    MODIFIED("modified"),
    CLEARED("cleared"),
}

/** Full-page crop, pixel dimensions, scale, and contrast-safe background color. */
class RenderLayout(
    val crop: Rect,
    val scale: Double,
    val widthPx: Int,
    val heightPx: Int,
    val background: Rgba,
)

/** Detached snapshot of a single changed page ready to render off the main thread. */
class PageSyncSnapshot(
    val pageIndex: Int,
    val pageNumber: Int,
    val changeKind: PageChangeKind,
    val contentHash: String,
    val items: List<CanvasItem>,
    val isEmpty: Boolean,
    val hasFlow: Boolean,
    val flowText: String?,
    val pdfKey: Int?,
    val sourceWidth: Double,
    val sourceHeight: Double,
    val rooms: List<Room>,
    val markups: List<TextMarkup>,
)

/** All changed and removed pages detected between a baseline and the current document state. */
class DocumentPageDelta(
    val changedPages: List<PageSyncSnapshot>,
    val removedPageNumbers: List<Int>,
    val allPageHashes: List<String>,
    val pageCount: Int,
)

/**
 * Tracks per-page SHA-256 content hashes for paged [Document] notes so exiting a notebook or
 * pausing the app detects additions, deletions, erasures, moves, transforms, restyles, text/label
 * edits, flow edits, and page additions/deletions/reorders, exporting only the changed pages as
 * overwritten full-page PNGs.
 */
class NotePageSyncTracker {

    private val baselines = IdentityHashMap<Document, List<String>>()

    /**
     * Record the initial per-page hash baseline for [doc] if not already tracked.
     * Idempotent so returning to a parked tab preserves its previously exported baseline.
     */
    fun ensureBaseline(doc: Document, flowFrame: FlowFrame? = null) {
        if (baselines.containsKey(doc)) return
        baselines[doc] = doc.pages.mapIndexed { idx, page ->
            computePageHash(doc, page, idx, flowFrame)
        }
    }

    /**
     * Compare every page in [doc] against its baseline hash list, advance the baseline
     * immediately, and return detached snapshots of all changed/added pages plus any removed
     * trailing page numbers (or `null` if nothing changed).
     */
    fun collectAndAdvance(
        doc: Document,
        measurer: TextMeasurer,
        flowFrame: FlowFrame? = null,
    ): DocumentPageDelta? {
        val currentHashes = doc.pages.mapIndexed { idx, page ->
            computePageHash(doc, page, idx, flowFrame)
        }
        val prevHashes = baselines[doc]
        if (prevHashes == null) {
            baselines[doc] = currentHashes
            return null
        }

        val changedPages = ArrayList<PageSyncSnapshot>()
        for (idx in doc.pages.indices) {
            val currentHash = currentHashes[idx]
            val isNew = idx >= prevHashes.size
            if (!isNew && currentHash == prevHashes[idx]) continue

            val page = doc.pages[idx]
            val recordable = page.items.filter(::isRecordable)
            val copies = if (recordable.isNotEmpty()) snapshotItems(recordable, measurer) else emptyList()
            val hasFlow = flowFrame != null && pageFlowSignature(doc.flow, flowFrame, idx).isNotEmpty()
            val flowText = if (hasFlow) extractPageFlowText(doc.flow, flowFrame, idx) else null
            val isEmpty = recordable.isEmpty() && !hasFlow && page.pdfPage == null
            val changeKind = when {
                isNew -> PageChangeKind.ADDED
                isEmpty -> PageChangeKind.CLEARED
                else -> PageChangeKind.MODIFIED
            }

            changedPages.add(
                PageSyncSnapshot(
                    pageIndex = idx,
                    pageNumber = idx + 1,
                    changeKind = changeKind,
                    contentHash = currentHash,
                    items = copies,
                    isEmpty = isEmpty,
                    hasFlow = hasFlow,
                    flowText = flowText,
                    pdfKey = page.pdfKey,
                    sourceWidth = page.sourceWidth,
                    sourceHeight = page.sourceHeight,
                    rooms = page.rooms.toList(),
                    markups = page.markups.toList(),
                ),
            )
        }

        val removedPageNumbers = if (doc.pages.size < prevHashes.size) {
            ((doc.pages.size + 1)..prevHashes.size).toList()
        } else {
            emptyList()
        }

        baselines[doc] = currentHashes
        if (changedPages.isEmpty() && removedPageNumbers.isEmpty()) return null
        return DocumentPageDelta(
            changedPages = changedPages,
            removedPageNumbers = removedPageNumbers,
            allPageHashes = currentHashes,
            pageCount = doc.pages.size,
        )
    }

    /** Clear the saved baseline hashes for [doc] so the next collection exports every page. */
    fun markAllDirty(doc: Document) {
        baselines[doc] = emptyList()
    }

    /** Release baseline tracking when a document is closed or dropped. */
    fun forget(doc: Document) {
        baselines.remove(doc)
    }

    companion object {
        const val TARGET_PAGE_SCALE = 1.5
        const val MAX_EDGE_PX = 2400
        const val MAX_PIXELS = 4_000_000L
        const val MIN_LUMA_CONTRAST = 0.25

        val DARK_FALLBACK_BG = Rgba(20, 20, 24, 255)
        val LIGHT_FALLBACK_BG = Rgba(255, 255, 255, 255)

        fun isRecordable(item: CanvasItem): Boolean = when (item) {
            is Stroke -> !item.isEmpty
            is TextItem -> item.text.isNotBlank() || item.box.visible
            is ImageItem -> item.rect.w > 0.0 && item.rect.h > 0.0
            else -> true
        }

        private fun snapshotItems(items: List<CanvasItem>, measurer: TextMeasurer): List<CanvasItem> {
            val copies = items.deepCopyAll(measurer)
            for (i in items.indices) {
                val orig = items[i]
                val copy = copies[i]
                if (orig is TapeItem && copy is TapeItem) {
                    copy.peeled = orig.peeled
                }
            }
            return copies
        }

        /** Deterministic 32-hex-char SHA-256 content hash for a single page of [doc]. */
        fun computePageHash(
            doc: Document,
            page: Page,
            pageIndex: Int,
            flowFrame: FlowFrame? = null,
        ): String {
            val md = MessageDigest.getInstance("SHA-256")
            fun putInt(v: Int) {
                md.update((v ushr 24).toByte())
                md.update((v ushr 16).toByte())
                md.update((v ushr 8).toByte())
                md.update(v.toByte())
            }
            fun putStr(s: String) {
                val bytes = s.toByteArray(Charsets.UTF_8)
                putInt(bytes.size)
                md.update(bytes)
            }
            fun putLong(v: Long) {
                for (shift in 56 downTo 0 step 8) {
                    md.update((v ushr shift).toByte())
                }
            }
            fun putDouble(v: Double) {
                val normalized = if (v == 0.0) 0.0 else v
                putLong(java.lang.Double.doubleToLongBits(normalized))
            }
            fun putBool(v: Boolean) {
                md.update(if (v) 1.toByte() else 0.toByte())
            }
            fun putRgba(c: Rgba?) {
                if (c == null) {
                    putBool(false)
                } else {
                    putBool(true)
                    putInt(c.r)
                    putInt(c.g)
                    putInt(c.b)
                    putInt(c.a)
                }
            }

            // Page size, PDF binding, styling, and margins
            putDouble(page.width)
            putDouble(page.height)
            putInt(page.pdfPage ?: -1)
            putInt(page.pdfTurn)
            putBool(page.cover)
            putStr(page.style.toString())
            putStr(page.margins.toString())
            putStr(doc.style.toString())
            putStr(doc.margins.toString())

            // Inserted space rooms
            putInt(page.rooms.size)
            for (r in page.rooms) {
                putDouble(r.at)
                putDouble(r.size)
                putBool(r.sideways)
                putRgba(r.color)
            }

            // PDF text markups
            putInt(page.markups.size)
            for (m in page.markups) {
                putStr(m.id)
                putStr(m.type.id)
                putRgba(m.color)
                putDouble(m.intensity)
                putStr(m.note ?: "")
                putLong(m.modified)
                putInt(m.quads.size)
            }

            // Recordable items in exact z-order
            val items = page.items
            var count = 0
            for (item in items) {
                if (isRecordable(item)) count++
            }
            putInt(count)
            for (item in items) {
                if (!isRecordable(item)) continue
                putStr(item.kind)
                when (item) {
                    is Stroke -> {
                        putStr(item.tool.id)
                        putStr(item.config.toString())
                        val n = item.sampleCount
                        putInt(n)
                        putBool(item.straight)
                        putDouble(item.smoothScale)
                        putDouble(item.speedScale)
                        putInt(item.cuts.size)
                        for (c in item.cuts) {
                            putDouble(c.x)
                            putDouble(c.y)
                            putDouble(c.nx)
                            putDouble(c.ny)
                        }
                        if (n > 0) {
                            val step = maxOf(1, n / 16)
                            var i = 0
                            while (i < n - 1) {
                                putDouble(item.xAt(i))
                                putDouble(item.yAt(i))
                                putDouble(item.pAt(i))
                                i += step
                            }
                            val last = n - 1
                            putDouble(item.xAt(last))
                            putDouble(item.yAt(last))
                            putDouble(item.pAt(last))
                        }
                    }
                    is ShapeItem -> {
                        putStr(item.shape.id)
                        putDouble(item.start.x)
                        putDouble(item.start.y)
                        putDouble(item.end.x)
                        putDouble(item.end.y)
                        putRgba(item.strokeRgba)
                        putDouble(item.strokeWidth)
                        putRgba(item.fillRgba)
                        putBool(item.neon)
                        putDouble(item.neonStrength)
                        putBool(item.dashed)
                        putDouble(item.dashLength)
                        putDouble(item.dashGap)
                        putDouble(item.rotation)
                        putStr(item.flip.id)
                        putInt(item.n)
                        putStr(item.headStart.id)
                        putStr(item.headEnd.id)
                        putInt(item.adj.contentHashCode())
                        putStr(item.label?.text ?: "")
                        putStr(item.label?.style?.toString() ?: "")
                        putDouble(item.labelAt)
                        putInt(item.path?.size ?: -1)
                    }
                    is ConnectorItem -> {
                        putStr(item.routing.id)
                        putDouble(item.start.at.x)
                        putDouble(item.start.at.y)
                        putDouble(item.end.at.x)
                        putDouble(item.end.at.y)
                        putRgba(item.strokeRgba)
                        putDouble(item.strokeWidth)
                        putStr(item.headStart.id)
                        putStr(item.headEnd.id)
                        putBool(item.dashed)
                        putDouble(item.dashLength)
                        putDouble(item.dashGap)
                        putBool(item.neon)
                        putDouble(item.neonStrength)
                        putInt(item.waypoints.size)
                        for (wp in item.waypoints) {
                            putDouble(wp.x)
                            putDouble(wp.y)
                        }
                        putStr(item.elbow.toString())
                        putStr(item.label?.text ?: "")
                        putStr(item.label?.style?.toString() ?: "")
                        putDouble(item.labelAt)
                    }
                    is TapeItem -> {
                        // Intentionally exclude transient view-only `peeled` state so tapping tape
                        // to study does not trigger a spurious full-page re-export.
                        putStr(item.shape.toString())
                        putRgba(item.rgba)
                        putStr(item.pattern.id)
                    }
                    is TextItem -> {
                        putDouble(item.pos.x)
                        putDouble(item.pos.y)
                        putDouble(item.width)
                        putBool(item.autoWidth)
                        putStr(item.content.plain)
                        putInt(item.flow.rev)
                        putStr(item.box.toString())
                        putRgba(item.color)
                        putDouble(item.pointSize)
                        putStr(item.face.id)
                    }
                    is ImageItem -> {
                        putStr(item.image.file.path)
                        putDouble(item.rect.x)
                        putDouble(item.rect.y)
                        putDouble(item.rect.w)
                        putDouble(item.rect.h)
                        putInt(item.orientation)
                        putDouble(item.angle)
                        putStr(item.flip.id)
                        putStr(item.part?.toString() ?: "")
                    }
                    is AudioItem -> {
                        putStr(item.audio.file.path)
                        putDouble(item.rect.x)
                        putDouble(item.rect.y)
                        putDouble(item.rect.w)
                        putDouble(item.rect.h)
                        putStr(item.name)
                        putInt(item.rid)
                    }
                }
            }

            // Laid-out typed flow signature for this page
            putStr(if (flowFrame != null) pageFlowSignature(doc.flow, flowFrame, pageIndex) else "")

            val digest = md.digest()
            val hex = StringBuilder(32)
            for (i in 0 until 16) {
                val b = digest[i].toInt() and 0xFF
                hex.append(HEX_CHARS[b ushr 4])
                hex.append(HEX_CHARS[b and 0x0F])
            }
            return hex.toString()
        }

        private val HEX_CHARS = charArrayOf(
            '0', '1', '2', '3', '4', '5', '6', '7', '8', '9', 'a', 'b', 'c', 'd', 'e', 'f',
        )

        private fun sha256Hex(text: String): String {
            val digest = MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8))
            val sb = StringBuilder(digest.size * 2)
            for (byte in digest) {
                val b = byte.toInt() and 0xFF
                sb.append(HEX_CHARS[b ushr 4])
                sb.append(HEX_CHARS[b and 0x0F])
            }
            return sb.toString()
        }

        /** Stable per-notebook folder key derived from title + URI hash (disambiguates same-name notes). */
        fun noteKey(docTitle: String, docUri: String?): String {
            val stem = sanitizeFileStem(docTitle, maxLen = 32)
            return if (docUri.isNullOrBlank()) {
                "${stem}__unsaved"
            } else {
                "${stem}__${sha256Hex(docUri).substring(0, 8)}"
            }
        }

        private fun isVisibleFlowLine(line: PlacedLine): Boolean =
            line.startChar < line.endChar || line.rule || line.marker != null || line.codeLine || line.quoteId >= 0

        /** Deterministic content signature for page [pageIndex]'s laid-out flow, or empty when blank. */
        fun pageFlowSignature(flow: TextFlow, frame: FlowFrame, pageIndex: Int): String {
            val pf = frame.pages.getOrNull(pageIndex) ?: return ""
            val visibleLines = pf.lines.filter(::isVisibleFlowLine)
            if (visibleLines.isEmpty() && pf.tables.isEmpty() && pf.callouts.isEmpty()) return ""
            val sb = StringBuilder()
            for (line in visibleLines) {
                val rev = flow.paragraphs.getOrNull(line.paraIndex)?.rev ?: -1
                sb.append("L:").append(line.paraIndex).append(':')
                    .append(rev).append(':')
                    .append(line.startChar).append(':')
                    .append(line.endChar).append(':')
                    .append(line.rule).append(':')
                    .append(line.done).append(';')
            }
            for (t in pf.tables) {
                sb.append("T:").append(t.ordinal).append(':').append(t.rows.size).append(';')
            }
            for (c in pf.callouts) {
                sb.append("C:").append(c.quoteId).append(':').append(c.kind.id).append(';')
            }
            return sb.toString()
        }

        /** Plain text of distinct non-empty paragraphs placed on page [pageIndex], or null if blank. */
        fun extractPageFlowText(flow: TextFlow, frame: FlowFrame, pageIndex: Int): String? {
            val pf = frame.pages.getOrNull(pageIndex) ?: return null
            val seen = LinkedHashSet<Int>()
            for (line in pf.lines) {
                if (line.startChar < line.endChar) seen.add(line.paraIndex)
            }
            if (seen.isEmpty()) return null
            val text = seen.mapNotNull { idx -> flow.paragraphs.getOrNull(idx)?.plainText() }
                .joinToString("\n")
                .trim()
            return text.ifEmpty { null }
        }

        /** Compute a full-page render layout capped cleanly at [MAX_EDGE_PX] and [MAX_PIXELS]. */
        fun computeFullPageLayout(
            cover: Rect,
            items: List<CanvasItem>,
            paperColor: Rgba,
            isPdfPage: Boolean,
            hasFlow: Boolean = false,
            flowInkColor: Rgba? = null,
        ): RenderLayout {
            val pageW = cover.w.coerceAtLeast(1.0)
            val pageH = cover.h.coerceAtLeast(1.0)
            val scale = minOf(
                TARGET_PAGE_SCALE,
                MAX_EDGE_PX.toDouble() / maxOf(pageW, pageH),
                sqrt(MAX_PIXELS.toDouble() / (pageW * pageH)),
            ).coerceAtLeast(0.1)
            val widthPx = kotlin.math.floor(pageW * scale).toInt().coerceIn(1, MAX_EDGE_PX)
            val heightPx = kotlin.math.floor(pageH * scale).toInt().coerceIn(1, MAX_EDGE_PX)
            val background = if (isPdfPage) {
                paperColor.withAlpha(255)
            } else {
                resolveBackground(items, paperColor, if (hasFlow) flowInkColor else null)
            }
            return RenderLayout(cover, scale, widthPx, heightPx, background)
        }

        /**
         * Keep [paperColor] when it contrasts cleanly with the foreground items; otherwise switch to
         * a dark or light fallback so light-on-light or dark-on-dark pages stay legible.
         */
        fun resolveBackground(
            items: List<CanvasItem>,
            paperColor: Rgba,
            extraInkColor: Rgba? = null,
        ): Rgba {
            val paper = paperColor.withAlpha(255)
            var weightedSum = 0.0
            var totalWeight = 0L
            fun addSample(color: Rgba, weight: Long) {
                weightedSum += luminance(color) * weight
                totalWeight += weight
            }

            for (item in items) {
                when (item) {
                    is Stroke -> if (!item.isEmpty && item.tool != Tool.HIGHLIGHTER) {
                        addSample(item.config.rgba, item.sampleCount.coerceAtLeast(1).toLong())
                    }
                    is ShapeItem -> addSample(if (item.isFill) (item.fillRgba ?: item.strokeRgba) else item.strokeRgba, 32L)
                    is ConnectorItem -> addSample(item.strokeRgba, 32L)
                    is TapeItem -> addSample(item.coverColor, 32L)
                    is TextItem -> addSample(item.rgba, 32L)
                    is ImageItem, is AudioItem -> Unit
                }
            }
            if (extraInkColor != null) {
                addSample(extraInkColor, 32L)
            }
            if (totalWeight <= 0L) {
                for (item in items) {
                    if (item is Stroke && !item.isEmpty && item.tool == Tool.HIGHLIGHTER) {
                        addSample(item.config.rgba, item.sampleCount.coerceAtLeast(1).toLong())
                    }
                }
            }
            if (totalWeight <= 0L) return paper
            val avgLuma = weightedSum / totalWeight.toDouble()
            if (abs(avgLuma - luminance(paper)) >= MIN_LUMA_CONTRAST) return paper
            return if (avgLuma >= 0.5) DARK_FALLBACK_BG else LIGHT_FALLBACK_BG
        }

        private fun luminance(c: Rgba): Double =
            (0.299 * c.r + 0.587 * c.g + 0.114 * c.b) / 255.0

        /** Preserve Unicode letters/digits (including CJK), `_`, and `-`; replace unsafe chars with `_`. */
        fun sanitizeFileStem(raw: String, maxLen: Int = 40): String {
            val sb = StringBuilder(raw.length)
            var lastUnderscore = false
            for (ch in raw.trim()) {
                val safe = Character.isLetterOrDigit(ch) || ch == '_' || ch == '-'
                if (safe) {
                    sb.append(ch)
                    lastUnderscore = (ch == '_')
                } else if (!lastUnderscore) {
                    sb.append('_')
                    lastUnderscore = true
                }
            }
            var out = sb.toString().trim('_')
            if (out.length > maxLen) {
                out = out.substring(0, maxLen).trim('_')
            }
            return out.ifEmpty { "untitled" }
        }
    }
}
