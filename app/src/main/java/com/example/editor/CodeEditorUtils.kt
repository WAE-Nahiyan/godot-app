package com.example.editor

/**
 * Pure Kotlin code editing helpers: auto-indent, bracket matching, auto-closing,
 * Find & Replace within file, and cursor line/column calculation.
 */
object CodeEditorUtils {

    private val openToClose = mapOf('(' to ')', '[' to ']', '{' to '}')
    private val closeToOpen = mapOf(')' to '(', ']' to '[', '}' to '{')
    private val autoCloseMap = mapOf('(' to ')', '[' to ']', '{' to '}', '"' to '"', '\'' to '\'')

    /**
     * Computes (line, column) 1-based for a cursor offset inside [text].
     */
    fun cursorLineAndColumn(text: String, cursorIndex: Int): Pair<Int, Int> {
        val safeCursor = cursorIndex.coerceIn(0, text.length)
        var line = 1
        var lastNewline = -1
        for (i in 0 until safeCursor) {
            if (text[i] == '\n') {
                line++
                lastNewline = i
            }
        }
        return line to (safeCursor - lastNewline)
    }

    /**
     * Finds the matching bracket pair indices around [cursorIndex], if any.
     */
    fun findMatchingBracket(text: String, cursorIndex: Int): Pair<Int, Int>? {
        val candidates = listOf(cursorIndex - 1, cursorIndex).filter { it in text.indices }
        for (pos in candidates) {
            val ch = text[pos]
            openToClose[ch]?.let { close ->
                var depth = 0
                for (i in pos until text.length) {
                    if (text[i] == ch) depth++
                    else if (text[i] == close) {
                        depth--
                        if (depth == 0) return pos to i
                    }
                }
            }
            closeToOpen[ch]?.let { open ->
                var depth = 0
                for (i in pos downTo 0) {
                    if (text[i] == ch) depth++
                    else if (text[i] == open) {
                        depth--
                        if (depth == 0) return i to pos
                    }
                }
            }
        }
        return null
    }

    /**
     * Applies smart auto-indent when a newline was inserted and auto-closes brackets/quotes.
     * Returns updated (newText, newCursorOffset).
     */
    fun applySmartEdit(oldText: String, newText: String, newCursor: Int): Pair<String, Int> {
        val delta = newText.length - oldText.length
        if (delta != 1 || newCursor <= 0 || newCursor > newText.length) {
            return newText to newCursor
        }
        val inserted = newText[newCursor - 1]

        // Auto-indent on Enter
        if (inserted == '\n') {
            val prevNewline = newText.lastIndexOf('\n', newCursor - 2)
            val prevLine = newText.substring(prevNewline + 1, newCursor - 1)
            val leadingIndent = prevLine.takeWhile { it == ' ' || it == '\t' }
            val trimmed = prevLine.trimEnd()
            val extraIndent = if (trimmed.endsWith(":") || trimmed.endsWith("{") || trimmed.endsWith("[") || trimmed.endsWith("(")) {
                if (leadingIndent.contains('\t')) "\t" else "    "
            } else {
                ""
            }
            val indent = leadingIndent + extraIndent
            if (indent.isNotEmpty()) {
                val updated = newText.substring(0, newCursor) + indent + newText.substring(newCursor)
                return updated to (newCursor + indent.length)
            }
        }

        // Auto-close brackets and quotes
        val closing = autoCloseMap[inserted]
        if (closing != null) {
            val nextChar = if (newCursor < newText.length) newText[newCursor] else null
            if ((inserted == '"' || inserted == '\'') && nextChar == inserted) {
                return newText to newCursor
            }
            if (nextChar == null || nextChar.isWhitespace() || nextChar in ")]},:;") {
                val updated = newText.substring(0, newCursor) + closing + newText.substring(newCursor)
                return updated to newCursor
            }
        }

        return newText to newCursor
    }

    /**
     * Finds all matching ranges in [text] for plain or regex search within the active file.
     */
    fun findAllMatches(
        text: String,
        query: String,
        useRegex: Boolean,
        caseSensitive: Boolean,
    ): Pair<List<IntRange>, String?> {
        if (query.isEmpty()) return emptyList<IntRange>() to null
        val options = if (caseSensitive) emptySet() else setOf(RegexOption.IGNORE_CASE)
        val regex = try {
            if (useRegex) Regex(query, options) else Regex(Regex.escape(query), options)
        } catch (e: Exception) {
            return emptyList<IntRange>() to (e.message ?: "Invalid regex")
        }
        val matches = regex.findAll(text)
            .map { it.range }
            .filter { !it.isEmpty() }
            .take(500)
            .toList()
        return matches to null
    }

    /**
     * Replaces all matches in [text] using plain or regex mode.
     */
    fun replaceAllMatches(
        text: String,
        query: String,
        replacement: String,
        useRegex: Boolean,
        caseSensitive: Boolean,
    ): String {
        if (query.isEmpty()) return text
        val options = if (caseSensitive) emptySet() else setOf(RegexOption.IGNORE_CASE)
        val regex = runCatching {
            if (useRegex) Regex(query, options) else Regex(Regex.escape(query), options)
        }.getOrNull() ?: return text
        val safeReplacement = if (useRegex) replacement else Regex.escapeReplacement(replacement)
        return runCatching { regex.replace(text, safeReplacement) }.getOrDefault(text)
    }

    /**
     * Formats last-opened epoch milliseconds into a compact human-readable label.
     */
    fun formatRelativeTime(epochMillis: Long, nowMillis: Long = System.currentTimeMillis()): String {
        if (epochMillis <= 0L) return "Recently"
        val diffSec = ((nowMillis - epochMillis) / 1000L).coerceAtLeast(0L)
        return when {
            diffSec < 60L -> "Just now"
            diffSec < 3600L -> "${diffSec / 60L}m ago"
            diffSec < 86400L -> "${diffSec / 3600L}h ago"
            diffSec < 604800L -> "${diffSec / 86400L}d ago"
            else -> java.text.SimpleDateFormat("MMM d", java.util.Locale.US).format(java.util.Date(epochMillis))
        }
    }

    /**
     * Parses Godot major.minor version (e.g. "4.3", "4.4") from project.godot `config/features`.
     * Also detects Godot 3.x projects via `config_version=4`.
     */
    fun detectGodotVersion(projectGodotContent: String): String? {
        val featuresRegex = Regex("""config/features\s*=\s*PackedStringArray\(([^)]*)\)""")
        val featuresMatch = featuresRegex.find(projectGodotContent)
        if (featuresMatch != null) {
            val versionRegex = Regex(""""(\d+\.\d+(?:\.\d+)?)"""")
            versionRegex.find(featuresMatch.groupValues[1])?.groupValues?.get(1)?.let { return it }
        }
        val configVersionMatch = Regex("""(?m)^\s*config_version\s*=\s*(\d+)\s*$""").find(projectGodotContent)
        val cfgVersion = configVersionMatch?.groupValues?.get(1)?.toIntOrNull()
        if (cfgVersion != null && cfgVersion <= 4) {
            return "3.x (config_version=$cfgVersion)"
        }
        return null
    }

    /**
     * Parses `run/main_scene="res://..."` from project.godot (returns path without `res://` prefix).
     */
    fun parseMainScenePath(projectGodotContent: String): String? {
        val match = Regex("""(?m)^\s*run/main_scene\s*=\s*"([^"]*)"\s*$""").find(projectGodotContent)
            ?: return null
        val raw = match.groupValues[1].trim()
        if (raw.isEmpty()) return null
        return if (raw.startsWith("res://")) raw.removePrefix("res://") else raw
    }

    /**
     * Parses configured renderer method (`forward_plus`, `mobile`, or `gl_compatibility`).
     */
    fun detectConfiguredRenderer(projectGodotContent: String): String? {
        val mobileMatch = Regex("""(?m)^\s*renderer/rendering_method\.mobile\s*=\s*"([^"]+)"\s*$""")
            .find(projectGodotContent)?.groupValues?.get(1)?.trim()
        if (!mobileMatch.isNullOrEmpty()) return mobileMatch
        return Regex("""(?m)^\s*renderer/rendering_method\s*=\s*"([^"]+)"\s*$""")
            .find(projectGodotContent)?.groupValues?.get(1)?.trim()?.ifEmpty { null }
    }

    /**
     * Returns true when detected major.minor matches the embedded runtime major.minor.
     */
    fun isVersionCompatible(detectedVersion: String?, embeddedVersion: String): Boolean {
        if (detectedVersion.isNullOrBlank()) return true
        if (detectedVersion.startsWith("3.")) return false
        val detectedParts = detectedVersion.split(".")
        val embeddedParts = embeddedVersion.split(".")
        if (detectedParts.size < 2 || embeddedParts.size < 2) return true
        return detectedParts[0] == embeddedParts[0] && detectedParts[1] == embeddedParts[1]
    }
}
