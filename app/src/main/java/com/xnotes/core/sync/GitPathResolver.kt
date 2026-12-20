package com.xnotes.core.sync

import java.security.MessageDigest

/** Resolves Git target directories (`~` = repo root) and stable per-repo cache directory names. */
object GitPathResolver {

    /**
     * Resolves a user-supplied target directory relative to the Git repository root (`~`).
     * Returns `""` for repository root, or a normalized relative path like `"notes/physics"`.
     * Rejects traversal segments (`..`, `.`) and NUL bytes.
     */
    fun resolveTargetDir(raw: String): String {
        val cleaned = raw.trim().replace('\\', '/')
        if (cleaned.contains('\u0000')) {
            throw IllegalArgumentException("Target directory cannot contain NUL characters")
        }
        if (cleaned.isEmpty() || cleaned == "~" || cleaned == "~/" || cleaned == "/") {
            return ""
        }
        val withoutHome = when {
            cleaned.startsWith("~/") -> cleaned.substring(2)
            cleaned.startsWith("~") -> throw IllegalArgumentException("Use '~' or '~/subdir' for repository root")
            cleaned.startsWith("/") -> cleaned.substring(1)
            else -> cleaned
        }
        val segments = withoutHome.split('/').filter { it.isNotEmpty() }
        for (seg in segments) {
            if (seg == ".." || seg == ".") {
                throw IllegalArgumentException("Target directory cannot contain '$seg'")
            }
        }
        return segments.joinToString("/")
    }

    /** Stable 16-hex SHA-256 directory name for a Git remote URL. */
    fun repoCacheDirName(repoUrl: String): String {
        val normalized = repoUrl.trim().trimEnd('/').lowercase()
        val digest = MessageDigest.getInstance("SHA-256").digest(normalized.toByteArray(Charsets.UTF_8))
        val sb = StringBuilder(16)
        for (i in 0 until 8) {
            val b = digest[i].toInt() and 0xFF
            sb.append(HEX[b ushr 4]).append(HEX[b and 0x0F])
        }
        return sb.toString()
    }

    private val HEX = charArrayOf('0', '1', '2', '3', '4', '5', '6', '7', '8', '9', 'a', 'b', 'c', 'd', 'e', 'f')
}
