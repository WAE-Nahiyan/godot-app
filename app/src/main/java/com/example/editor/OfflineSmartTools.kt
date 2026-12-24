package com.example.editor

import com.example.data.ProjectFileNode
import com.example.data.ProjectRepository
import com.example.data.ZipUtils
import com.example.diagnostics.ConsoleDiagnosticsEngine
import java.io.File

data class ConsoleErrorHint(
    val hint: String,
    val filePath: String? = null,
    val lineNumber: Int? = null,
)

data class SnippetSuggestion(
    val label: String,
    val insertText: String,
    val replaceStart: Int,
    val replaceEnd: Int,
)

data class FileSearchMatch(
    val node: ProjectFileNode,
    val score: Int,
)

data class ProjectSearchLineMatch(
    val lineNumber: Int,
    val lineText: String,
)

data class ProjectSearchFileGroup(
    val filePath: String,
    val relativePath: String,
    val fileName: String,
    val matches: List<ProjectSearchLineMatch>,
)

enum class DiagnosticSeverity { WARNING, INFO }

data class ScriptDiagnostic(
    val severity: DiagnosticSeverity,
    val lineNumber: Int,
    val message: String,
)

/**
 * Lightweight, offline, rules-first developer helpers (no network, no ML models):
 * - Console error-to-hint mapping
 * - GDScript snippet & block-close suggestions
 * - Conventional folder & bare-name path suggestions
 * - Fuzzy Quick Open file search
 * - Project-wide literal/regex text search
 * - Heuristic GDScript diagnostics
 */
object OfflineSmartTools {

    val CONVENTIONAL_FOLDERS = listOf(
        "scripts/",
        "scenes/",
        "assets/",
        "autoloads/",
        "episodes/",
    )

    private val SEARCHABLE_EXTENSIONS = setOf(".gd", ".json", ".tscn", ".tres", ".cfg", ".gdshader")

    private val extendsBases = listOf(
        "Node",
        "Node2D",
        "Control",
        "CharacterBody2D",
        "Area2D",
        "Resource",
    )

    private val funcTemplates = listOf(
        "_ready()" to "_ready() -> void:\n    pass",
        "_process(delta)" to "_process(delta: float) -> void:\n    pass",
        "_input(event)" to "_input(event: InputEvent) -> void:\n    pass",
        "_physics_process(delta)" to "_physics_process(delta: float) -> void:\n    pass",
    )

    private val signalTemplates = listOf(
        "changed(value)" to "changed(value)",
        "died" to "died",
        "score_updated(score)" to "score_updated(score)",
    )

    /**
     * Converts a 1-based line number into a safe 0-based character offset inside [text].
     */
    fun offsetForLine(text: String, lineNumber: Int): Int {
        if (lineNumber <= 1 || text.isEmpty()) return 0
        var line = 1
        for (i in text.indices) {
            if (text[i] == '\n') {
                line++
                if (line == lineNumber) return (i + 1).coerceAtMost(text.length)
            }
        }
        return text.length
    }

    // -------------------------------------------------------------------------
    // 1. Console error-to-hint mapping
    // -------------------------------------------------------------------------

    fun mapConsoleErrorHint(message: String): ConsoleErrorHint? {
        if (message.isBlank()) return null
        val lower = message.lowercase()
        val (parsedFile, parsedLine) = ConsoleDiagnosticsEngine.extractFileLocation(message)

        return when {
            lower.contains("couldn't load project data") ||
                lower.contains("missing .pck") ||
                lower.contains("no pack") ||
                (lower.contains(".pck") && (lower.contains("not found") || lower.contains("missing") || lower.contains("failed"))) -> {
                ConsoleErrorHint(
                    hint = "Project data not packed or root wrong; check Run/PCK pack.",
                    filePath = parsedFile,
                    lineNumber = parsedLine,
                )
            }
            lower.contains("resource not found") ||
                lower.contains("failed loading resource") ||
                lower.contains("cannot open file 'res://") ||
                lower.contains("error loading resource") -> {
                ConsoleErrorHint(
                    hint = "Missing asset or .godot import cache; verify project root.",
                    filePath = parsedFile,
                    lineNumber = parsedLine,
                )
            }
            lower.contains("no main scene") ||
                (lower.contains("run/main_scene") && (lower.contains("missing") || lower.contains("not found") || lower.contains("no "))) -> {
                ConsoleErrorHint(
                    hint = "Set run/main_scene in project.godot.",
                    filePath = "project.godot",
                    lineNumber = parsedLine,
                )
            }
            lower.contains("parse error") ||
                lower.contains("script error") ||
                (lower.contains("gdscript") && lower.contains("error")) -> {
                val where = when {
                    parsedFile != null && parsedLine != null -> " in $parsedFile:$parsedLine"
                    parsedFile != null -> " in $parsedFile"
                    parsedLine != null -> " at line $parsedLine"
                    else -> ""
                }
                ConsoleErrorHint(
                    hint = "GDScript parse error$where — check syntax and indentation.",
                    filePath = parsedFile,
                    lineNumber = parsedLine,
                )
            }
            else -> null
        }
    }

    // -------------------------------------------------------------------------
    // 2. Rule-based GDScript snippet completion & block-close hints
    // -------------------------------------------------------------------------

    fun suggestGdScriptSnippets(text: String, cursorIndex: Int): List<SnippetSuggestion> {
        val safeCursor = cursorIndex.coerceIn(0, text.length)
        val lineStart = text.lastIndexOf('\n', safeCursor - 1) + 1
        val linePrefix = text.substring(lineStart, safeCursor)
        val trimmedStart = linePrefix.trimStart()

        // extends <prefix>
        Regex("""^extends\s+([A-Za-z0-9_]*)$""").find(trimmedStart)?.let { match ->
            val typed = match.groupValues[1]
            val replaceStart = safeCursor - typed.length
            return extendsBases
                .filter { typed.isEmpty() || it.startsWith(typed, ignoreCase = true) }
                .filter { !it.equals(typed, ignoreCase = false) }
                .map { base ->
                    SnippetSuggestion(
                        label = base,
                        insertText = base,
                        replaceStart = replaceStart,
                        replaceEnd = safeCursor,
                    )
                }
        }

        // func <prefix>
        Regex("""^func\s+([A-Za-z0-9_]*)$""").find(trimmedStart)?.let { match ->
            val typed = match.groupValues[1]
            val replaceStart = safeCursor - typed.length
            return funcTemplates
                .filter { (label, _) -> typed.isEmpty() || label.startsWith(typed, ignoreCase = true) }
                .map { (label, snippet) ->
                    SnippetSuggestion(
                        label = label,
                        insertText = snippet,
                        replaceStart = replaceStart,
                        replaceEnd = safeCursor,
                    )
                }
        }

        // signal <prefix>
        Regex("""^signal\s+([A-Za-z0-9_]*)$""").find(trimmedStart)?.let { match ->
            val typed = match.groupValues[1]
            val replaceStart = safeCursor - typed.length
            return signalTemplates
                .filter { (label, _) -> typed.isEmpty() || label.startsWith(typed, ignoreCase = true) }
                .map { (label, snippet) ->
                    SnippetSuggestion(
                        label = "signal $label",
                        insertText = snippet,
                        replaceStart = replaceStart,
                        replaceEnd = safeCursor,
                    )
                }
        }

        suggestBlockClose(text, safeCursor)?.let { return listOf(it) }
        return emptyList()
    }

    /**
     * Suggests a one-tap closing body stub when the cursor is on a freshly indented empty line
     * directly after a `func`, `if`, `for`, or `match` header ending with `:`.
     */
    fun suggestBlockClose(text: String, cursorIndex: Int): SnippetSuggestion? {
        val safeCursor = cursorIndex.coerceIn(0, text.length)
        val lineStart = text.lastIndexOf('\n', safeCursor - 1) + 1
        if (lineStart == 0) return null
        val currentLine = text.substring(lineStart, safeCursor)
        if (currentLine.isNotBlank()) return null

        val prevLineEnd = lineStart - 1
        val prevLineStart = text.lastIndexOf('\n', prevLineEnd - 1) + 1
        val prevLine = text.substring(prevLineStart, prevLineEnd).trim()
        if (!prevLine.endsWith(":")) return null

        return when {
            prevLine.startsWith("match ") -> SnippetSuggestion(
                label = "_: pass",
                insertText = "_:\n    pass",
                replaceStart = safeCursor,
                replaceEnd = safeCursor,
            )
            prevLine.startsWith("func ") ||
                prevLine.startsWith("if ") ||
                prevLine.startsWith("for ") -> SnippetSuggestion(
                label = "pass",
                insertText = "pass",
                replaceStart = safeCursor,
                replaceEnd = safeCursor,
            )
            else -> null
        }
    }

    // -------------------------------------------------------------------------
    // 3. Path-based creation smarts
    // -------------------------------------------------------------------------

    fun suggestPathCompletions(
        rawInput: String,
        existingDirs: Set<String>,
        limit: Int = 5,
    ): List<String> {
        val trimmed = rawInput.trim().replace('\\', '/')
        val suggestions = linkedSetOf<String>()

        if (trimmed.isEmpty()) {
            CONVENTIONAL_FOLDERS.forEach { suggestions.add(it) }
            return suggestions.take(limit)
        }

        val hasSlash = trimmed.contains('/')
        val lower = trimmed.lowercase()

        if (!hasSlash) {
            val looksLikeFile = ProjectRepository.isFileSegment(trimmed)
            if (looksLikeFile) {
                // Bare filename (e.g. `ui_tokens.gd`) — match against existing folders by token overlap
                val nameStem = trimmed.substringBeforeLast('.').lowercase()
                val tokens = splitTokens(nameStem).filter { it.length >= 2 }.toSet()
                val rankedDirs = existingDirs
                    .filter { it.isNotBlank() }
                    .mapNotNull { dir ->
                        val cleanDir = dir.trimEnd('/')
                        val dirTokens = splitTokens(cleanDir.lowercase()).toSet()
                        val overlap = tokens.count { t -> dirTokens.any { d -> d == t || d.startsWith(t) || t.startsWith(d) } }
                        val extBonus = when {
                            lower.endsWith(".gd") && (cleanDir == "scripts" || cleanDir.startsWith("scripts/")) -> 1
                            lower.endsWith(".tscn") && (cleanDir == "scenes" || cleanDir.startsWith("scenes/")) -> 1
                            lower.endsWith(".json") && (cleanDir == "episodes" || cleanDir == "data" || cleanDir.startsWith("episodes/") || cleanDir.startsWith("data/")) -> 1
                            (lower.endsWith(".svg") || lower.endsWith(".png") || lower.endsWith(".ogg")) && (cleanDir == "assets" || cleanDir.startsWith("assets/")) -> 1
                            else -> 0
                        }
                        val score = overlap * 10 + extBonus
                        if (score > 0) "$cleanDir/$trimmed" to score else null
                    }
                    .sortedWith(compareByDescending<Pair<String, Int>> { it.second }.thenBy { it.first.length })
                rankedDirs.forEach { suggestions.add(it.first) }
            }

            // Conventional folder prefix matches (e.g. `sc` -> `scripts/`, `scenes/`)
            CONVENTIONAL_FOLDERS
                .filter { it.lowercase().startsWith(lower) && it.lowercase() != lower }
                .forEach { suggestions.add(it) }
            existingDirs
                .map { "${it.trimEnd('/')}/" }
                .filter { it.lowercase().startsWith(lower) && it.lowercase() != lower }
                .sorted()
                .forEach { suggestions.add(it) }
        } else {
            val dirPrefix = trimmed.substringBeforeLast('/') + "/"
            val partial = trimmed.substringAfterLast('/').lowercase()
            existingDirs
                .map { "${it.trimEnd('/')}/" }
                .filter { it.lowercase().startsWith(dirPrefix.lowercase()) && it.length > dirPrefix.length }
                .filter { cand ->
                    val rest = cand.substring(dirPrefix.length).lowercase()
                    partial.isEmpty() || rest.startsWith(partial)
                }
                .sorted()
                .forEach { suggestions.add(it) }
        }

        return suggestions.take(limit)
    }

    // -------------------------------------------------------------------------
    // 4. Quick Open / fuzzy file search (NLP/IR-style, no ML)
    // -------------------------------------------------------------------------

    fun fuzzySearchFiles(
        files: List<ProjectFileNode>,
        query: String,
        limit: Int = 30,
    ): List<FileSearchMatch> {
        val flatFiles = mutableListOf<ProjectFileNode>()
        fun collect(nodes: List<ProjectFileNode>) {
            for (n in nodes) {
                if (n.isDirectory) collect(n.children) else flatFiles.add(n)
            }
        }
        collect(files)

        val cleanQuery = query.trim()
        if (cleanQuery.isEmpty()) {
            return flatFiles
                .sortedWith(
                    compareByDescending<ProjectFileNode> {
                        when {
                            it.name.endsWith(".gd") -> 3
                            it.name == "project.godot" -> 2
                            it.name.endsWith(".tscn") -> 1
                            else -> 0
                        }
                    }.thenBy { it.relativePath.lowercase() },
                )
                .take(limit)
                .map { FileSearchMatch(it, 0) }
        }

        val lowerQuery = cleanQuery.lowercase()
        val queryTokens = splitTokens(cleanQuery).map { it.lowercase() }.filter { it.isNotEmpty() }

        return flatFiles.mapNotNull { node ->
            val score = scoreFuzzyMatch(node.name, node.relativePath, lowerQuery, queryTokens)
            if (score > 0) FileSearchMatch(node, score) else null
        }
            .sortedWith(compareByDescending<FileSearchMatch> { it.score }.thenBy { it.node.relativePath.length })
            .take(limit)
    }

    private fun scoreFuzzyMatch(
        fileName: String,
        relativePath: String,
        lowerQuery: String,
        queryTokens: List<String>,
    ): Int {
        val lowerName = fileName.lowercase()
        val lowerPath = relativePath.lowercase()
        var score = 0

        if (lowerName == lowerQuery) score += 200
        else if (lowerName.startsWith(lowerQuery)) score += 120
        else if (lowerName.contains(lowerQuery)) score += 80
        else if (lowerPath.contains(lowerQuery)) score += 50

        // Token match over path segments + camelCase/underscore words
        val pathTokens = splitTokens(relativePath).map { it.lowercase() }
        if (queryTokens.isNotEmpty()) {
            val allMatched = queryTokens.all { qt -> pathTokens.any { pt -> pt.contains(qt) || pt.startsWith(qt) } }
            if (allMatched) {
                score += 60 + queryTokens.sumOf { qt ->
                    if (pathTokens.any { it == qt }) 15 else 5
                }
            }
        }

        // Acronym match across camelCase/underscore tokens (e.g. "pm" -> "player_movement.gd")
        val acronym = pathTokens.mapNotNull { it.firstOrNull() }.joinToString("")
        if (lowerQuery.length >= 2 && acronym.contains(lowerQuery)) {
            score += 40
        }

        // Ordered character subsequence fuzzy score on relativePath
        val subScore = subsequenceScore(lowerName, lowerQuery)
            .coerceAtLeast(subsequenceScore(lowerPath, lowerQuery) - 10)
        if (subScore > 0) {
            score += subScore
        }

        return if (score > 0) score else 0
    }

    private fun subsequenceScore(target: String, query: String): Int {
        var qi = 0
        var prevMatch = -2
        var score = 0
        for (ti in target.indices) {
            if (qi >= query.length) break
            if (target[ti] == query[qi]) {
                score += 4
                if (ti == prevMatch + 1) score += 6 // consecutive match bonus
                if (ti == 0 || target[ti - 1] in "/_-. ") score += 5 // word boundary bonus
                prevMatch = ti
                qi++
            }
        }
        return if (qi == query.length) score else 0
    }

    internal fun splitTokens(input: String): List<String> {
        val spaced = input
            .replace(Regex("([a-z0-9])([A-Z])"), "$1 $2")
            .replace(Regex("[/_\\-.]+"), " ")
        return spaced.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
    }

    // -------------------------------------------------------------------------
    // 5. Project-wide text search
    // -------------------------------------------------------------------------

    fun isSearchableProjectFile(file: File): Boolean {
        if (!file.isFile) return false
        val lower = file.name.lowercase()
        return lower == "project.godot" || SEARCHABLE_EXTENSIONS.any { lower.endsWith(it) }
    }

    fun searchProjectFiles(
        projectRoot: File,
        query: String,
        useRegex: Boolean = false,
        caseSensitive: Boolean = false,
        maxResults: Int = 200,
    ): Pair<List<ProjectSearchFileGroup>, String?> {
        if (query.isEmpty() || !projectRoot.exists() || !projectRoot.isDirectory) {
            return emptyList<ProjectSearchFileGroup>() to null
        }
        val options = if (caseSensitive) emptySet() else setOf(RegexOption.IGNORE_CASE)
        val regex = try {
            if (useRegex) Regex(query, options) else Regex(Regex.escape(query), options)
        } catch (e: Exception) {
            return emptyList<ProjectSearchFileGroup>() to (e.message ?: "Invalid regex")
        }

        val canonicalRoot = projectRoot.canonicalFile
        val groups = mutableListOf<ProjectSearchFileGroup>()
        var totalMatches = 0

        canonicalRoot.walkTopDown()
            .onEnter { dir ->
                if (dir == canonicalRoot) true
                else dir.name !in ProjectRepository.PROJECT_SCAN_SKIP_DIRS &&
                    !dir.name.startsWith(ZipUtils.IMPORT_STAGING_PREFIX)
            }
            .sortedBy { it.relativeTo(canonicalRoot).invariantSeparatorsPath.lowercase() }
            .forEach { file ->
                if (totalMatches >= maxResults) return@forEach
                if (!isSearchableProjectFile(file)) return@forEach
                if (file.length() > ProjectRepository.MAX_TEXT_FILE_BYTES) return@forEach

                val bytes = runCatching { file.readBytes() }.getOrNull() ?: return@forEach
                val sample = minOf(bytes.size, 4096)
                for (i in 0 until sample) {
                    if (bytes[i] == 0.toByte()) return@forEach
                }

                val text = String(bytes, Charsets.UTF_8)
                val lineMatches = mutableListOf<ProjectSearchLineMatch>()
                text.lineSequence().forEachIndexed { idx, line ->
                    if (totalMatches >= maxResults) return@forEachIndexed
                    if (regex.containsMatchIn(line)) {
                        lineMatches.add(ProjectSearchLineMatch(idx + 1, line.trim()))
                        totalMatches++
                    }
                }
                if (lineMatches.isNotEmpty()) {
                    groups.add(
                        ProjectSearchFileGroup(
                            filePath = file.absolutePath,
                            relativePath = file.relativeTo(canonicalRoot).invariantSeparatorsPath,
                            fileName = file.name,
                            matches = lineMatches,
                        ),
                    )
                }
            }

        return groups to null
    }

    // -------------------------------------------------------------------------
    // 6. Lightweight heuristic GDScript diagnostics
    // -------------------------------------------------------------------------

    fun analyzeGdScript(text: String): List<ScriptDiagnostic> {
        if (text.isBlank()) {
            return listOf(ScriptDiagnostic(DiagnosticSeverity.WARNING, 1, "Empty GDScript file."))
        }
        val diagnostics = mutableListOf<ScriptDiagnostic>()

        val hasExtends = Regex("""(?m)^\s*extends\s+\S+""").containsMatchIn(text)
        val hasClassName = Regex("""(?m)^\s*class_name\s+\S+""").containsMatchIn(text)
        if (!hasExtends && !hasClassName) {
            diagnostics.add(
                ScriptDiagnostic(DiagnosticSeverity.WARNING, 1, "Missing 'extends' declaration."),
            )
        }

        // Track unmatched (), [], {} ignoring strings and # comments
        val stack = ArrayDeque<Pair<Char, Int>>()
        var line = 1
        var i = 0
        while (i < text.length) {
            val ch = text[i]
            when {
                ch == '\n' -> line++
                ch == '#' -> {
                    while (i < text.length && text[i] != '\n') i++
                    continue
                }
                ch == '"' || ch == '\'' -> {
                    val quote = ch
                    // Handle triple-quoted strings
                    val isTriple = i + 2 < text.length && text[i + 1] == quote && text[i + 2] == quote
                    i += if (isTriple) 3 else 1
                    while (i < text.length) {
                        val c = text[i]
                        if (c == '\n') line++
                        if (c == '\\') {
                            i += 2
                            continue
                        }
                        if (isTriple) {
                            if (i + 2 < text.length && text[i] == quote && text[i + 1] == quote && text[i + 2] == quote) {
                                i += 2
                                break
                            }
                        } else if (c == quote) {
                            break
                        }
                        i++
                    }
                }
                ch == '(' || ch == '[' || ch == '{' -> stack.addLast(ch to line)
                ch == ')' || ch == ']' || ch == '}' -> {
                    val expectedOpen = when (ch) {
                        ')' -> '('
                        ']' -> '['
                        else -> '{'
                    }
                    if (stack.isEmpty() || stack.last().first != expectedOpen) {
                        diagnostics.add(
                            ScriptDiagnostic(DiagnosticSeverity.WARNING, line, "Unmatched closing '$ch'."),
                        )
                    } else {
                        stack.removeLast()
                    }
                }
            }
            i++
        }

        for ((openCh, openLine) in stack) {
            diagnostics.add(
                ScriptDiagnostic(DiagnosticSeverity.WARNING, openLine, "Unclosed '$openCh'."),
            )
        }

        return diagnostics
    }
}
