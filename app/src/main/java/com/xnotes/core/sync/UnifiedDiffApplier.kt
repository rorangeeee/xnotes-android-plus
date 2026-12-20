package com.xnotes.core.sync

/**
 * Parses and applies unified git diffs returned by multimodal Vision models when updating an
 * existing notebook page's Markdown section.
 */
object UnifiedDiffApplier {

    sealed class DiffResult {
        data class Applied(val text: String, val usedFallback: Boolean = false) : DiffResult()
        data object NoChanges : DiffResult()
    }

    class DiffApplyException(message: String) : Exception(message)

    private data class HunkLine(val kind: Char, val text: String)

    private data class Hunk(
        val oldStart: Int,
        val oldCount: Int,
        val newStart: Int,
        val newCount: Int,
        val lines: List<HunkLine>,
    )

    private val FENCE_START = Regex("""^\s*```[a-zA-Z0-9_-]*\s*$""")
    private val FENCE_END = Regex("""^\s*```\s*$""")
    private val HUNK_HEADER = Regex("""^@@\s+-(\d+)(?:,(\d+))?\s+\+(\d+)(?:,(\d+))?\s+@@.*$""")
    private const val LOCAL_SEARCH_WINDOW = 15

    fun apply(original: String, rawModelOutput: String): DiffResult {
        val origNorm = normalizeNewlines(original).trimEnd('\n')
        val stripped = stripCodeFences(normalizeNewlines(rawModelOutput)).trim()
        if (stripped.isEmpty() || stripped.equals("NO_CHANGES", ignoreCase = true) ||
            stripped.equals("```NO_CHANGES```", ignoreCase = true)
        ) {
            return DiffResult.NoChanges
        }

        val lines = stripped.split('\n')
        val hasHeaders = lines.any { it.startsWith("--- ") || it.startsWith("+++ ") || it.startsWith("diff --git ") }
        val hunks = parseHunks(lines)

        if (hunks.isEmpty()) {
            if (hasHeaders) return DiffResult.NoChanges
            return DiffResult.Applied(text = stripped, usedFallback = true)
        }

        val docLines = if (origNorm.isEmpty()) mutableListOf() else origNorm.split('\n').toMutableList()
        var cumulativeDelta = 0

        for ((idx, hunk) in hunks.withIndex()) {
            val expected = ArrayList<String>()
            val replacement = ArrayList<String>()
            val isContext = ArrayList<Pair<Boolean, Int>>()
            var expIdx = 0
            for (hl in hunk.lines) {
                when (hl.kind) {
                    ' ' -> {
                        expected.add(hl.text)
                        replacement.add(hl.text)
                        isContext.add(true to expIdx)
                        expIdx++
                    }
                    '-' -> {
                        expected.add(hl.text)
                        expIdx++
                    }
                    '+' -> {
                        replacement.add(hl.text)
                        isContext.add(false to -1)
                    }
                }
            }

            if (expected.isEmpty()) {
                val insertAt = (hunk.oldStart - 1 + cumulativeDelta).coerceIn(0, docLines.size)
                docLines.addAll(insertAt, replacement)
                cumulativeDelta += replacement.size
                continue
            }

            val hint = (hunk.oldStart - 1 + cumulativeDelta).coerceIn(0, docLines.size)
            val matchIndex = findMatch(docLines, expected, hint)
                ?: throw DiffApplyException("Failed to apply diff hunk ${idx + 1} (at line ${hunk.oldStart})")

            // Preserve original document whitespace on matched context lines.
            for (r in replacement.indices) {
                val (ctx, eIdx) = isContext[r]
                if (ctx) replacement[r] = docLines[matchIndex + eIdx]
            }

            docLines.subList(matchIndex, matchIndex + expected.size).clear()
            docLines.addAll(matchIndex, replacement)
            cumulativeDelta += (replacement.size - expected.size)
        }

        val result = docLines.joinToString("\n").trim()
        if (result == origNorm.trim()) return DiffResult.NoChanges
        return DiffResult.Applied(text = result, usedFallback = false)
    }

    private fun parseHunks(lines: List<String>): List<Hunk> {
        val hunks = ArrayList<Hunk>()
        var i = 0
        while (i < lines.size) {
            val match = HUNK_HEADER.matchEntire(lines[i])
            if (match == null) {
                i++
                continue
            }
            val oldStart = match.groupValues[1].toIntOrNull() ?: 1
            val oldCount = match.groupValues[2].toIntOrNull() ?: 1
            val newStart = match.groupValues[3].toIntOrNull() ?: 1
            val newCount = match.groupValues[4].toIntOrNull() ?: 1
            val hunkLines = ArrayList<HunkLine>()
            i++
            while (i < lines.size) {
                val l = lines[i]
                if (HUNK_HEADER.matches(l) || l.startsWith("diff --git ") || l.startsWith("--- ")) break
                if (l.startsWith("\\ No newline")) {
                    i++
                    continue
                }
                if (l.isEmpty()) {
                    hunkLines.add(HunkLine(' ', ""))
                } else {
                    val prefix = l[0]
                    if (prefix == ' ' || prefix == '+' || prefix == '-') {
                        hunkLines.add(HunkLine(prefix, l.substring(1)))
                    } else {
                        // Tolerate bare unprefixed trailing prose lines outside diff.
                        break
                    }
                }
                i++
            }
            hunks.add(Hunk(oldStart, oldCount, newStart, newCount, hunkLines))
        }
        return hunks
    }

    private fun findMatch(docLines: List<String>, expected: List<String>, hint: Int): Int? {
        if (expected.size > docLines.size) return null
        val maxStart = docLines.size - expected.size

        // 1. Exact at hinted offset
        val clampedHint = hint.coerceIn(0, maxStart)
        if (matchesAt(docLines, expected, clampedHint, trim = false)) return clampedHint

        // 2. Exact near hinted offset
        for (delta in 1..LOCAL_SEARCH_WINDOW) {
            val up = clampedHint - delta
            if (up >= 0 && matchesAt(docLines, expected, up, trim = false)) return up
            val down = clampedHint + delta
            if (down <= maxStart && matchesAt(docLines, expected, down, trim = false)) return down
        }

        // 3. Exact anywhere in page
        for (pos in 0..maxStart) {
            if (matchesAt(docLines, expected, pos, trim = false)) return pos
        }

        // 4. Trimmed-whitespace fallback near hint, then anywhere
        for (delta in 0..LOCAL_SEARCH_WINDOW) {
            val up = clampedHint - delta
            if (up >= 0 && matchesAt(docLines, expected, up, trim = true)) return up
            if (delta > 0) {
                val down = clampedHint + delta
                if (down <= maxStart && matchesAt(docLines, expected, down, trim = true)) return down
            }
        }
        for (pos in 0..maxStart) {
            if (matchesAt(docLines, expected, pos, trim = true)) return pos
        }
        return null
    }

    private fun matchesAt(docLines: List<String>, expected: List<String>, start: Int, trim: Boolean): Boolean {
        for (j in expected.indices) {
            val a = docLines[start + j]
            val b = expected[j]
            if (trim) {
                if (a.trim() != b.trim()) return false
            } else {
                if (a != b) return false
            }
        }
        return true
    }

    private fun stripCodeFences(raw: String): String {
        val lines = raw.trim().split('\n')
        if (lines.size >= 2 && FENCE_START.matches(lines.first()) && FENCE_END.matches(lines.last())) {
            return lines.subList(1, lines.size - 1).joinToString("\n")
        }
        // If there is a fenced diff block inside surrounding chatter, pull that inner block.
        val startIdx = lines.indexOfFirst { FENCE_START.matches(it) }
        if (startIdx >= 0) {
            val endIdx = lines.subList(startIdx + 1, lines.size).indexOfFirst { FENCE_END.matches(it) }
            if (endIdx >= 0) {
                val inner = lines.subList(startIdx + 1, startIdx + 1 + endIdx).joinToString("\n")
                if (inner.contains("@@") || inner.contains("NO_CHANGES")) return inner
            }
        }
        // Strip leading preamble before unified diff header when no code fence is present.
        val firstDiffHeader = lines.indexOfFirst { it.startsWith("--- ") || it.startsWith("diff --git ") }
        if (firstDiffHeader > 0 && lines.any { HUNK_HEADER.matches(it) }) {
            return lines.subList(firstDiffHeader, lines.size).joinToString("\n")
        }
        return raw
    }

    private fun normalizeNewlines(s: String): String = s.replace("\r\n", "\n").replace('\r', '\n')
}
