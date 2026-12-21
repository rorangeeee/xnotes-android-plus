package com.xnotes.core.sync

import java.util.SortedMap
import java.util.TreeMap

/**
 * Manages a single Markdown file per notebook by wrapping each page in HTML comment markers:
 *
 * ```markdown
 * <!-- xnotes:page:1 -->
 * ...page 1 content...
 * <!-- /xnotes:page:1 -->
 * ```
 *
 * Every render returns exact 1-based inclusive line ranges so `meta.json` stays synchronized with
 * the single notebook Markdown file.
 */
object MarkdownPageStore {

    data class PageLineRange(val pageNumber: Int, val startLine: Int, val endLine: Int)

    data class RenderedMarkdown(
        val fullText: String,
        val ranges: Map<Int, PageLineRange>,
    )

    private val OPEN_TAG = Regex("""^\s*<!--\s*xnotes:page:(\d+)\s*-->\s*$""")
    private val CLOSE_TAG = Regex("""^\s*<!--\s*/xnotes:page:(\d+)\s*-->\s*$""")
    private val NON_SLUG = Regex("""[^a-z0-9_-]+""")

    /** Returns the page number if [line] is an opening page marker, else null. */
    fun parseOpenMarker(line: String): Int? = OPEN_TAG.matchEntire(line)?.groupValues?.get(1)?.toIntOrNull()

    /** Returns the page number if [line] is a closing page marker, else null. */
    fun parseCloseMarker(line: String): Int? = CLOSE_TAG.matchEntire(line)?.groupValues?.get(1)?.toIntOrNull()

    /** Extracts per-page Markdown blocks keyed by 1-based page number. */
    fun parsePages(markdown: String): SortedMap<Int, String> {
        val out: SortedMap<Int, String> = TreeMap()
        if (markdown.isBlank()) return out
        val lines = markdown.replace("\r\n", "\n").replace('\r', '\n').split('\n')
        var currentPage: Int? = null
        val buffer = ArrayList<String>()

        fun flush() {
            val page = currentPage ?: return
            val body = buffer.joinToString("\n").trim()
            if (body.isNotEmpty()) out[page] = body
            buffer.clear()
            currentPage = null
        }

        for (line in lines) {
            val opened = parseOpenMarker(line)
            if (opened != null) {
                flush()
                currentPage = opened
                continue
            }
            val closed = parseCloseMarker(line)
            if (closed != null) {
                if (currentPage == closed) {
                    flush()
                }
                continue
            }
            if (currentPage != null) {
                buffer.add(line)
            }
        }
        flush()
        return out
    }

    /** Renders sorted non-blank page blocks into one Markdown file with exact 1-based line ranges. */
    fun render(pages: Map<Int, String>): RenderedMarkdown {
        val sorted = TreeMap<Int, String>()
        for ((pageNum, raw) in pages) {
            if (pageNum <= 0) continue
            val normalized = raw.replace("\r\n", "\n").replace('\r', '\n').trim()
            if (normalized.isNotEmpty()) sorted[pageNum] = normalized
        }
        if (sorted.isEmpty()) return RenderedMarkdown("", emptyMap())

        val sb = StringBuilder()
        val ranges = LinkedHashMap<Int, PageLineRange>()
        var lineCursor = 1
        var first = true

        for ((pageNum, body) in sorted) {
            if (!first) {
                sb.append('\n')
                lineCursor += 1
            }
            first = false

            val startLine = lineCursor
            sb.append("<!-- xnotes:page:").append(pageNum).append(" -->\n")
            lineCursor += 1

            sb.append(body).append('\n')
            val bodyLineCount = body.count { it == '\n' } + 1
            lineCursor += bodyLineCount

            val endLine = lineCursor
            sb.append("<!-- /xnotes:page:").append(pageNum).append(" -->\n")
            lineCursor += 1

            ranges[pageNum] = PageLineRange(pageNumber = pageNum, startLine = startLine, endLine = endLine)
        }

        return RenderedMarkdown(fullText = sb.toString(), ranges = ranges)
    }

    /** Removes `<!-- xnotes:page:N -->` / `<!-- /xnotes:page:N -->` markers for continuous reading. */
    fun stripPageMarkers(markdown: String): String {
        if (markdown.isBlank()) return ""
        return markdown
            .replace("\r\n", "\n")
            .replace('\r', '\n')
            .split('\n')
            .filterNot { parseOpenMarker(it) != null || parseCloseMarker(it) != null }
            .joinToString("\n")
            .replace(EXCESS_BLANK_LINES, "\n\n")
            .trim()
    }

    /** Short filesystem-safe subdirectory name so assets from multiple notebooks never collide in Git. */
    fun assetDirSlug(noteKey: String): String {
        val clean = noteKey.lowercase().trim().replace(NON_SLUG, "-").trim('-', '_')
        return clean.take(48).trim('-', '_').ifEmpty { "note" }
    }

    private val EXCESS_BLANK_LINES = Regex("""\n{3,}""")
}
