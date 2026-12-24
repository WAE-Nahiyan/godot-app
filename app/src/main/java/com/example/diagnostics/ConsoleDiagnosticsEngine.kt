package com.example.diagnostics

import com.example.data.ConsoleLogEntry
import com.example.data.LogLevel
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

enum class NormalizedSeverity {
    ERROR,
    WARNING,
    INFO,
    SYSTEM_NOISE,
}

enum class DiagnosticCategory(
    val id: String,
    val label: String,
    val defaultCause: String,
    val defaultFix: String,
) {
    MISSING_PCK(
        id = "missing_pck",
        label = "Missing PCK / Wrong Root",
        defaultCause = "Godot could not load the packed project data (.pck) at launch.",
        defaultFix = "Confirm project.godot is at the resolved project root and re-run to rebuild the .pck pack.",
    ),
    NO_MAIN_SCENE(
        id = "no_main_scene",
        label = "No Main Scene",
        defaultCause = "project.godot does not define a valid run/main_scene entry.",
        defaultFix = "Set run/main_scene=\"res://main.tscn\" (or your starter scene path) in project.godot.",
    ),
    MISSING_RESOURCE(
        id = "missing_resource",
        label = "Missing Resource / Import Cache",
        defaultCause = "A referenced scene, script, texture, or audio asset could not be opened or imported.",
        defaultFix = "Check that the asset exists under the resolved project root and that its .godot import cache is present.",
    ),
    SCRIPT_PARSE_ERROR(
        id = "script_parse_error",
        label = "GDScript Parse Error",
        defaultCause = "A GDScript file contains a syntax, typing, or indentation error preventing compilation.",
        defaultFix = "Open the reported script at the highlighted line and fix the syntax or indentation issue.",
    ),
    SCRIPT_RUNTIME_ERROR(
        id = "script_runtime_error",
        label = "GDScript Runtime Error",
        defaultCause = "A script raised a runtime error while executing game logic.",
        defaultFix = "Inspect the failing function and guard inputs/state before executing the operation.",
    ),
    INVALID_CALL(
        id = "invalid_call",
        label = "Invalid Call",
        defaultCause = "Code invoked a method or signature that does not exist on the target object.",
        defaultFix = "Verify the method name, argument count, and target node/class type.",
    ),
    NULL_INSTANCE(
        id = "null_instance",
        label = "Null Instance",
        defaultCause = "Script accessed a property or method on a null node or resource reference.",
        defaultFix = "Check @onready node paths, get_node_or_null(), and ensure the node is inside the scene tree.",
    ),
    RENDERER_ERROR(
        id = "renderer_error",
        label = "Renderer Error (GLES / Vulkan)",
        defaultCause = "The embedded Godot runtime failed to initialize graphics or shaders on this device.",
        defaultFix = "Switch rendering_method to \"gl_compatibility\" in project.godot and avoid unsupported shaders.",
    ),
    PLUGIN_MISSING(
        id = "plugin_or_extension_missing",
        label = "Plugin / Extension Missing",
        defaultCause = "The project references a GDExtension, native library, or Android plugin not bundled in the runtime.",
        defaultFix = "Disable or stub optional plugins/extensions when previewing inside the embedded runtime.",
    ),
    UNKNOWN(
        id = "unknown",
        label = "Unknown Error",
        defaultCause = "This error did not match a known local diagnostic pattern.",
        defaultFix = "Inspect the raw error line and surrounding log lines for details.",
    );

    companion object {
        fun fromId(id: String): DiagnosticCategory =
            entries.firstOrNull { it.id == id } ?: UNKNOWN
    }
}

data class NormalizedLogLine(
    val rawMessage: String,
    val timestamp: String,
    val tag: String,
    val normalizedText: String,
    val tokens: List<String>,
    val severity: NormalizedSeverity,
    val count: Int = 1,
    val firstIndex: Int = 0,
)

data class ExtractedLogFeatures(
    val rawMessage: String,
    val normalizedText: String,
    val tokens: List<String>,
    val filePath: String? = null,
    val lineNumber: Int? = null,
    val functionName: String? = null,
    val errorPrefix: String? = null,
    val occurrenceCount: Int = 1,
    val firstIndex: Int = 0,
)

data class DiagnosticRunContext(
    val runId: String,
    val timestampMillis: Long,
    val projectName: String,
    val projectRootPath: String,
    val hasProjectGodot: Boolean,
    val hasMainScene: Boolean,
    val hasGodotCache: Boolean,
    val pckPath: String? = null,
    val pckSizeBytes: Long? = null,
    val commandLine: String? = null,
    val activeTabPath: String? = null,
)

data class DiagnosticItem(
    val id: String,
    val category: DiagnosticCategory,
    val confidence: Double,
    val confidenceLabel: String,
    val score: Double,
    val cause: String,
    val fix: String,
    val rawSample: String,
    val groupedSamples: List<String>,
    val occurrenceCount: Int,
    val firstIndex: Int,
    val isLikelyRootCause: Boolean,
    val isCascading: Boolean,
    val filePath: String? = null,
    val lineNumber: Int? = null,
    val functionName: String? = null,
    val contextLines: List<String> = emptyList(),
    val matchedPatterns: List<String> = emptyList(),
)

data class DiagnosticReport(
    val runId: String,
    val timestampMillis: Long,
    val context: DiagnosticRunContext?,
    val totalErrorCount: Int,
    val totalWarningCount: Int,
    val systemNoiseCount: Int,
    val likelyRootCause: DiagnosticItem?,
    val diagnostics: List<DiagnosticItem>,
    val normalizedLines: List<NormalizedLogLine>,
)

/**
 * Fully offline, rule-weighted local diagnostic engine (no LLM, no cloud, no heavy ML).
 * Performs log normalization, system-noise separation, feature extraction, weighted scoring,
 * deduplication/grouping, root-cause ranking, and JSON/plain-text report export.
 */
object ConsoleDiagnosticsEngine {

    private data class WeightedRule(
        val id: String,
        val weight: Double,
        val regex: Regex,
    )

    private data class CategoryRuleSet(
        val category: DiagnosticCategory,
        val rules: List<WeightedRule>,
    )

    private val systemNoisePatterns = listOf(
        Regex("""\bquality\b"""),
        Regex("""\brefreshrate\b"""),
        Regex("""\bprocessname\b"""),
        Regex("""\bchoreographer\b"""),
        Regex("""\begl_emulation\b"""),
        Regex("""\bviewrootimpl\b"""),
        Regex("""\binputmethodmanager\b"""),
        Regex("""\bopenglrenderer\b"""),
        Regex("""\bblastbufferqueue\b"""),
        Regex("""\binsetscontroller\b"""),
        Regex("""\bgralloc\b"""),
        Regex("""\badreno\b"""),
        Regex("""\bmali\b"""),
        Regex("""\bskipped \d+ frames\b"""),
        Regex("""\baudiotrack\b"""),
        Regex("""\blibegl\b"""),
    )

    private val systemNoiseTags = setOf(
        "quality",
        "choreographer",
        "egl_emulation",
        "viewrootimpl",
        "inputmethodmanager",
        "openglrenderer",
        "blastbufferqueue",
        "insetscontroller",
        "gralloc",
    )

    private val leadingTimestampRegex = Regex("""^\s*(?:\d{4}-\d{2}-\d{2}[ T])?\d{2}:\d{2}(?::\d{2}(?:\.\d+)?)?\s*""")
    private val leadingDateTimeLogcatRegex = Regex("""^\s*\d{2}-\d{2}\s+\d{2}:\d{2}:\d{2}\.\d+\s+\d+\s+\d+\s*""")
    private val leadingTagRegex = Regex("""^\s*([VDIWEFA])/([A-Za-z0-9_.\-]+)(?:\s*\(\s*\d+\s*\))?\s*:\s*""")
    private val whitespaceRegex = Regex("""\s+""")
    private val tokenRegex = Regex("""[a-z0-9_./:\-]+""")
    private val digitsCanonicalRegex = Regex("""\b\d+\b""")
    private val hexCanonicalRegex = Regex("""0x[0-9a-f]+""")

    private val fileLineRegex = Regex("""(?:res://)?([A-Za-z0-9_./\-]+\.(?:gd|tscn|tres|gdshader|json|cfg|godot)):(\d+)""")
    private val fileOnlyRegex = Regex("""(?:res://)?([A-Za-z0-9_./\-]+\.(?:gd|tscn|tres|gdshader|json|cfg|godot))\b""")
    private val functionRegex = Regex("""(?:at:\s*|in function\s+['"]?)([A-Za-z_][A-Za-z0-9_]*)\s*(?:\(|['"]|$)""")
    private val lineNumberRegex = Regex("""(?i)\bline\s+(\d+)\b""")

    private val errorPrefixList = listOf(
        "SCRIPT ERROR",
        "Parse Error",
        "Resource not found",
        "Couldn't load project data",
        "Unable to setup",
        "Invalid call",
        "Null instance",
        "ERROR",
        "WARNING",
    )

    private val categoryRuleSets = listOf(
        CategoryRuleSet(
            category = DiagnosticCategory.MISSING_PCK,
            rules = listOf(
                WeightedRule("couldn't_load_project_data", 6.0, Regex("""couldn'?t load project data""")),
                WeightedRule("pck_missing", 5.0, Regex("""\.pck.{0,30}(missing|not found|failed|cannot|unable)""")),
                WeightedRule("missing_pck", 5.0, Regex("""(missing|no)\s+(main\s+)?(pack|\.pck)""")),
                WeightedRule("no_project_godot", 4.5, Regex("""missing project\.godot|no project\.godot""")),
                WeightedRule("unable_to_open_pack", 4.5, Regex("""unable to (open|load).*pack""")),
            ),
        ),
        CategoryRuleSet(
            category = DiagnosticCategory.NO_MAIN_SCENE,
            rules = listOf(
                WeightedRule("no_main_scene", 6.0, Regex("""no main scene""")),
                WeightedRule("run_main_scene", 4.5, Regex("""run/main_scene""")),
                WeightedRule("main_scene_missing", 4.5, Regex("""main scene.{0,24}(missing|not found|invalid|empty)""")),
                WeightedRule("cannot_load_main_scene", 4.0, Regex("""cannot load.{0,20}main scene""")),
            ),
        ),
        CategoryRuleSet(
            category = DiagnosticCategory.MISSING_RESOURCE,
            rules = listOf(
                WeightedRule("resource_not_found", 6.0, Regex("""resource not found""")),
                WeightedRule("failed_loading_resource", 5.5, Regex("""failed loading resource|error loading resource""")),
                WeightedRule("cannot_open_res", 5.0, Regex("""cannot open file\s*['"]?res://""")),
                WeightedRule("import_cache_missing", 4.0, Regex("""\.godot/imported|no loader found for resource""")),
                WeightedRule("file_not_found_res", 4.0, Regex("""res://.{1,80}(not found|missing|does not exist)""")),
            ),
        ),
        CategoryRuleSet(
            category = DiagnosticCategory.SCRIPT_PARSE_ERROR,
            rules = listOf(
                WeightedRule("parse_error", 6.0, Regex("""parse error""")),
                WeightedRule("unexpected_token", 4.5, Regex("""unexpected token|expected ['":)\]}]""")),
                WeightedRule("indentation_error", 4.5, Regex("""expected indented block|unexpected indent|mixed tabs and spaces""")),
                WeightedRule("script_load_failed", 3.5, Regex("""failed to load script|error compiling script""")),
            ),
        ),
        CategoryRuleSet(
            category = DiagnosticCategory.INVALID_CALL,
            rules = listOf(
                WeightedRule("invalid_call", 6.0, Regex("""invalid call""")),
                WeightedRule("nonexistent_function", 5.5, Regex("""nonexistent function""")),
                WeightedRule("invalid_get_index", 4.0, Regex("""invalid get index|invalid set index|invalid operands""")),
                WeightedRule("wrong_argument_count", 4.0, Regex("""too (few|many) arguments|cannot convert argument""")),
            ),
        ),
        CategoryRuleSet(
            category = DiagnosticCategory.NULL_INSTANCE,
            rules = listOf(
                WeightedRule("null_instance", 6.0, Regex("""null instance|base ['"]?nil['"]?""")),
                WeightedRule("previously_freed", 5.0, Regex("""previously freed|freed instance""")),
                WeightedRule("node_not_found", 4.0, Regex("""node not found|cannot call method.+on a null""")),
            ),
        ),
        CategoryRuleSet(
            category = DiagnosticCategory.SCRIPT_RUNTIME_ERROR,
            rules = listOf(
                WeightedRule("script_error", 4.5, Regex("""script error""")),
                WeightedRule("runtime_error", 4.0, Regex("""assertion failed|index .+ out of bounds|division by zero""")),
                WeightedRule("gd_traceback", 2.5, Regex("""\.gd:\d+""")),
            ),
        ),
        CategoryRuleSet(
            category = DiagnosticCategory.RENDERER_ERROR,
            rules = listOf(
                WeightedRule("vulkan_error", 5.5, Regex("""vulkan.{0,30}(error|failed|not supported|unable)""")),
                WeightedRule("gles_error", 5.5, Regex("""(gles|opengl|egl).{0,30}(error|failed|unable|context)""")),
                WeightedRule("shader_error", 4.5, Regex("""shader.{0,24}(error|compile|failed)""")),
                WeightedRule("unable_setup_display", 5.0, Regex("""unable to setup.{0,24}(display|video|render|driver)""")),
            ),
        ),
        CategoryRuleSet(
            category = DiagnosticCategory.PLUGIN_MISSING,
            rules = listOf(
                WeightedRule("gdextension_missing", 6.0, Regex("""gdextension|can'?t open dynamic library|dlopen failed""")),
                WeightedRule("plugin_missing", 5.5, Regex("""(plugin|singleton|native library).{0,30}(not found|missing|failed|unavailable)""")),
                WeightedRule("android_plugin", 4.5, Regex("""could not find.{0,24}(plugin|singleton)""")),
            ),
        ),
    )

    // -------------------------------------------------------------------------
    // Step 1: Log ingestion & normalization
    // -------------------------------------------------------------------------

    fun normalizeLine(
        entry: ConsoleLogEntry,
        index: Int,
    ): NormalizedLogLine {
        val raw = entry.message.trim()
        var stripped = raw
        var extractedTag = entry.tag.trim()

        stripped = leadingDateTimeLogcatRegex.replace(stripped, "")
        stripped = leadingTimestampRegex.replace(stripped, "")

        val tagMatch = leadingTagRegex.find(stripped)
        val tagSeverityChar = tagMatch?.groupValues?.get(1)?.firstOrNull()
        if (tagMatch != null) {
            if (extractedTag.isBlank() || extractedTag.equals("Godot", ignoreCase = true)) {
                extractedTag = tagMatch.groupValues[2]
            }
            stripped = stripped.removeRange(tagMatch.range)
        }

        val normalized = stripped
            .replace(whitespaceRegex, " ")
            .trim()
            .lowercase(Locale.US)
        val tokens = tokenRegex.findAll(normalized).map { it.value }.toList()

        val tagLower = extractedTag.lowercase(Locale.US)
        val isNoise = tagLower in systemNoiseTags ||
            systemNoisePatterns.any { it.containsMatchIn(normalized) } ||
            systemNoisePatterns.any { it.containsMatchIn(raw.lowercase(Locale.US)) }

        val severity = when {
            isNoise -> NormalizedSeverity.SYSTEM_NOISE
            entry.level == LogLevel.ERROR || tagSeverityChar == 'E' || tagSeverityChar == 'F' ||
                normalized.startsWith("error:") || normalized.contains("script error:") ||
                normalized.contains("parse error:") || normalized.contains("couldn't load project data") -> NormalizedSeverity.ERROR
            entry.level == LogLevel.WARNING || tagSeverityChar == 'W' ||
                normalized.startsWith("warning:") -> NormalizedSeverity.WARNING
            else -> NormalizedSeverity.INFO
        }

        return NormalizedLogLine(
            rawMessage = raw,
            timestamp = entry.timestamp,
            tag = extractedTag.ifBlank { "Godot" },
            normalizedText = normalized,
            tokens = tokens,
            severity = severity,
            count = 1,
            firstIndex = index,
        )
    }

    private fun dedupKey(line: NormalizedLogLine): String {
        val canonical = line.normalizedText
            .replace(hexCanonicalRegex, "0x#")
            .replace(digitsCanonicalRegex, "#")
        return "${line.severity.name}|$canonical"
    }

    // -------------------------------------------------------------------------
    // Step 2: Feature extraction
    // -------------------------------------------------------------------------

    /**
     * Shared file/line parser reused by both [ConsoleDiagnosticsEngine] and `OfflineSmartTools`.
     * Returns `(relativePathWithoutResPrefix, 1BasedLineNumber)`.
     */
    fun extractFileLocation(rawMessage: String): Pair<String?, Int?> {
        val fileLineMatch = fileLineRegex.find(rawMessage)
        val filePath = fileLineMatch?.groupValues?.get(1)
            ?: fileOnlyRegex.find(rawMessage)?.groupValues?.get(1)
        val lineNumber = fileLineMatch?.groupValues?.get(2)?.toIntOrNull()
            ?: lineNumberRegex.find(rawMessage)?.groupValues?.get(1)?.toIntOrNull()
        return filePath to lineNumber
    }

    fun extractFeatures(line: NormalizedLogLine): ExtractedLogFeatures {
        val (filePath, lineNumber) = extractFileLocation(line.rawMessage)
        val funcName = functionRegex.find(line.rawMessage)?.groupValues?.get(1)
        val prefix = errorPrefixList.firstOrNull { p ->
            line.rawMessage.contains(p, ignoreCase = true)
        }
        return ExtractedLogFeatures(
            rawMessage = line.rawMessage,
            normalizedText = line.normalizedText,
            tokens = line.tokens,
            filePath = filePath,
            lineNumber = lineNumber,
            functionName = funcName,
            errorPrefix = prefix,
            occurrenceCount = line.count,
            firstIndex = line.firstIndex,
        )
    }

    // -------------------------------------------------------------------------
    // Step 3: Local weighted classifier
    // -------------------------------------------------------------------------

    fun classifyFeatures(
        features: ExtractedLogFeatures,
        feedbackAdjustments: Map<String, Int> = emptyMap(),
    ): Triple<DiagnosticCategory, Double, List<String>> {
        var bestCategory = DiagnosticCategory.UNKNOWN
        var bestScore = 0.0
        var bestMatches: List<String> = emptyList()

        for (set in categoryRuleSets) {
            var score = 0.0
            val matchedIds = mutableListOf<String>()
            for (rule in set.rules) {
                if (rule.regex.containsMatchIn(features.normalizedText)) {
                    score += rule.weight
                    matchedIds.add(rule.id)
                }
            }
            if (score > 0.0) {
                val adj = (feedbackAdjustments[set.category.id] ?: 0).coerceIn(-5, 10)
                val adjustedScore = (score + adj * 0.45).coerceAtLeast(0.1)
                if (adjustedScore > bestScore) {
                    bestScore = adjustedScore
                    bestCategory = set.category
                    bestMatches = matchedIds
                }
            }
        }
        return Triple(bestCategory, bestScore, bestMatches)
    }

    private fun normalizeConfidence(category: DiagnosticCategory, score: Double): Pair<Double, String> {
        if (category == DiagnosticCategory.UNKNOWN || score <= 0.0) {
            return 0.0 to "unknown"
        }
        val conf = (score / (score + 3.0)).coerceIn(0.0, 0.99)
        return conf to String.format(Locale.US, "%.2f", conf)
    }

    // -------------------------------------------------------------------------
    // Step 4: Analyze, deduplicate, group, and rank root cause
    // -------------------------------------------------------------------------

    fun analyze(
        entries: List<ConsoleLogEntry>,
        context: DiagnosticRunContext? = null,
        feedbackAdjustments: Map<String, Int> = emptyMap(),
        contextWindowLines: Int = 5,
    ): DiagnosticReport {
        val rawNormalized = entries.mapIndexed { idx, e -> normalizeLine(e, idx) }

        // Deduplicate near-identical lines preserving first occurrence & count
        val dedupedMap = linkedMapOf<String, NormalizedLogLine>()
        for (line in rawNormalized) {
            val key = dedupKey(line)
            val existing = dedupedMap[key]
            if (existing == null) {
                dedupedMap[key] = line
            } else {
                dedupedMap[key] = existing.copy(count = existing.count + 1)
            }
        }
        val dedupedLines = dedupedMap.values.toList()

        val errorLines = dedupedLines.filter { it.severity == NormalizedSeverity.ERROR }
        val totalErrors = rawNormalized.count { it.severity == NormalizedSeverity.ERROR }
        val totalWarnings = rawNormalized.count { it.severity == NormalizedSeverity.WARNING }
        val systemNoiseCount = rawNormalized.count { it.severity == NormalizedSeverity.SYSTEM_NOISE }

        // Classify and group related error lines
        data class GroupAcc(
            val category: DiagnosticCategory,
            val fileKey: String?,
            var maxScore: Double,
            var firstIndex: Int,
            var totalCount: Int,
            val samples: MutableList<String>,
            val matchedPatterns: MutableSet<String>,
            var bestFile: String?,
            var bestLine: Int?,
            var bestFunc: String?,
            val contextLines: List<String>,
        )

        val groups = linkedMapOf<String, GroupAcc>()
        for (errLine in errorLines) {
            val features = extractFeatures(errLine)
            val (category, score, matchedIds) = classifyFeatures(features, feedbackAdjustments)
            val groupFileKey = if (category == DiagnosticCategory.SCRIPT_PARSE_ERROR || category == DiagnosticCategory.UNKNOWN) {
                features.filePath
            } else {
                null
            }
            val groupKey = "${category.id}|${groupFileKey.orEmpty()}"
            val startCtx = (errLine.firstIndex - contextWindowLines).coerceAtLeast(0)
            val snippetCtx = rawNormalized
                .subList(startCtx, errLine.firstIndex)
                .filter { it.severity != NormalizedSeverity.SYSTEM_NOISE }
                .map { it.rawMessage }
                .takeLast(contextWindowLines)

            val existing = groups[groupKey]
            if (existing == null) {
                groups[groupKey] = GroupAcc(
                    category = category,
                    fileKey = groupFileKey,
                    maxScore = score,
                    firstIndex = errLine.firstIndex,
                    totalCount = errLine.count,
                    samples = mutableListOf(errLine.rawMessage),
                    matchedPatterns = matchedIds.toMutableSet(),
                    bestFile = features.filePath,
                    bestLine = features.lineNumber,
                    bestFunc = features.functionName,
                    contextLines = snippetCtx,
                )
            } else {
                existing.totalCount += errLine.count
                if (errLine.firstIndex < existing.firstIndex) existing.firstIndex = errLine.firstIndex
                if (score > existing.maxScore) existing.maxScore = score
                if (existing.samples.size < 6 && errLine.rawMessage !in existing.samples) {
                    existing.samples.add(errLine.rawMessage)
                }
                existing.matchedPatterns.addAll(matchedIds)
                if (existing.bestFile == null && features.filePath != null) existing.bestFile = features.filePath
                if (existing.bestLine == null && features.lineNumber != null) existing.bestLine = features.lineNumber
                if (existing.bestFunc == null && features.functionName != null) existing.bestFunc = features.functionName
            }
        }

        // Rank: known root causes ahead of unknown, earliest occurrence, highest score, highest frequency
        val rankedRaw = groups.values.sortedWith(
            compareByDescending<GroupAcc> { it.category != DiagnosticCategory.UNKNOWN }
                .thenBy { it.firstIndex }
                .thenByDescending { it.maxScore }
                .thenByDescending { it.totalCount },
        )

        val rootIndex = rankedRaw.firstOrNull()?.firstIndex
        val diagnostics = rankedRaw.mapIndexed { idx, acc ->
            val (conf, confLabel) = normalizeConfidence(acc.category, acc.maxScore)
            val cause = if (acc.category == DiagnosticCategory.SCRIPT_PARSE_ERROR && acc.bestFile != null) {
                val loc = if (acc.bestLine != null) "${acc.bestFile}:${acc.bestLine}" else acc.bestFile
                "Syntax or indentation error in $loc."
            } else {
                acc.category.defaultCause
            }
            DiagnosticItem(
                id = "${acc.category.id}_${idx}_${acc.firstIndex}",
                category = acc.category,
                confidence = conf,
                confidenceLabel = confLabel,
                score = acc.maxScore,
                cause = cause,
                fix = acc.category.defaultFix,
                rawSample = acc.samples.firstOrNull().orEmpty(),
                groupedSamples = acc.samples.toList(),
                occurrenceCount = acc.totalCount,
                firstIndex = acc.firstIndex,
                isLikelyRootCause = idx == 0,
                isCascading = idx > 0 && rootIndex != null && acc.firstIndex > rootIndex,
                filePath = acc.bestFile,
                lineNumber = acc.bestLine,
                functionName = acc.bestFunc,
                contextLines = acc.contextLines,
                matchedPatterns = acc.matchedPatterns.sorted(),
            )
        }

        val runId = context?.runId ?: "run_${System.currentTimeMillis()}"
        val timestamp = context?.timestampMillis ?: System.currentTimeMillis()
        return DiagnosticReport(
            runId = runId,
            timestampMillis = timestamp,
            context = context,
            totalErrorCount = totalErrors,
            totalWarningCount = totalWarnings,
            systemNoiseCount = systemNoiseCount,
            likelyRootCause = diagnostics.firstOrNull(),
            diagnostics = diagnostics,
            normalizedLines = dedupedLines,
        )
    }

    // -------------------------------------------------------------------------
    // Step 5: JSON & Plain-text export / persistence serialization
    // -------------------------------------------------------------------------

    fun toJson(report: DiagnosticReport): JSONObject = JSONObject().apply {
        put("runId", report.runId)
        put("timestampMillis", report.timestampMillis)
        put("totalErrorCount", report.totalErrorCount)
        put("totalWarningCount", report.totalWarningCount)
        put("systemNoiseCount", report.systemNoiseCount)
        report.context?.let { ctx ->
            put(
                "context",
                JSONObject().apply {
                    put("runId", ctx.runId)
                    put("timestampMillis", ctx.timestampMillis)
                    put("projectName", ctx.projectName)
                    put("projectRootPath", ctx.projectRootPath)
                    put("hasProjectGodot", ctx.hasProjectGodot)
                    put("hasMainScene", ctx.hasMainScene)
                    put("hasGodotCache", ctx.hasGodotCache)
                    ctx.pckPath?.let { put("pckPath", it) }
                    ctx.pckSizeBytes?.let { put("pckSizeBytes", it) }
                    ctx.commandLine?.let { put("commandLine", it) }
                    ctx.activeTabPath?.let { put("activeTabPath", it) }
                },
            )
        }
        put(
            "diagnostics",
            JSONArray().apply {
                report.diagnostics.forEach { d ->
                    put(
                        JSONObject().apply {
                            put("id", d.id)
                            put("category", d.category.id)
                            put("confidence", d.confidence)
                            put("confidenceLabel", d.confidenceLabel)
                            put("score", d.score)
                            put("cause", d.cause)
                            put("fix", d.fix)
                            put("rawSample", d.rawSample)
                            put("groupedSamples", JSONArray(d.groupedSamples))
                            put("occurrenceCount", d.occurrenceCount)
                            put("firstIndex", d.firstIndex)
                            put("isLikelyRootCause", d.isLikelyRootCause)
                            put("isCascading", d.isCascading)
                            d.filePath?.let { put("filePath", it) }
                            d.lineNumber?.let { put("lineNumber", it) }
                            d.functionName?.let { put("functionName", it) }
                            put("contextLines", JSONArray(d.contextLines))
                            put("matchedPatterns", JSONArray(d.matchedPatterns))
                        },
                    )
                }
            },
        )
        put(
            "normalizedLines",
            JSONArray().apply {
                report.normalizedLines.takeLast(200).forEach { l ->
                    put(
                        JSONObject().apply {
                            put("rawMessage", l.rawMessage)
                            put("timestamp", l.timestamp)
                            put("tag", l.tag)
                            put("normalizedText", l.normalizedText)
                            put("severity", l.severity.name)
                            put("count", l.count)
                            put("firstIndex", l.firstIndex)
                        },
                    )
                }
            },
        )
    }

    fun fromJson(json: JSONObject): DiagnosticReport {
        val ctxObj = json.optJSONObject("context")
        val context = ctxObj?.let {
            DiagnosticRunContext(
                runId = it.optString("runId"),
                timestampMillis = it.optLong("timestampMillis"),
                projectName = it.optString("projectName"),
                projectRootPath = it.optString("projectRootPath"),
                hasProjectGodot = it.optBoolean("hasProjectGodot"),
                hasMainScene = it.optBoolean("hasMainScene"),
                hasGodotCache = it.optBoolean("hasGodotCache"),
                pckPath = it.optString("pckPath").ifBlank { null },
                pckSizeBytes = if (it.has("pckSizeBytes")) it.optLong("pckSizeBytes") else null,
                commandLine = it.optString("commandLine").ifBlank { null },
                activeTabPath = it.optString("activeTabPath").ifBlank { null },
            )
        }
        val diagArr = json.optJSONArray("diagnostics") ?: JSONArray()
        val diagnostics = (0 until diagArr.length()).map { i ->
            val o = diagArr.getJSONObject(i)
            val samplesArr = o.optJSONArray("groupedSamples") ?: JSONArray()
            val ctxArr = o.optJSONArray("contextLines") ?: JSONArray()
            val patArr = o.optJSONArray("matchedPatterns") ?: JSONArray()
            DiagnosticItem(
                id = o.optString("id"),
                category = DiagnosticCategory.fromId(o.optString("category")),
                confidence = o.optDouble("confidence", 0.0),
                confidenceLabel = o.optString("confidenceLabel", "unknown"),
                score = o.optDouble("score", 0.0),
                cause = o.optString("cause"),
                fix = o.optString("fix"),
                rawSample = o.optString("rawSample"),
                groupedSamples = (0 until samplesArr.length()).map { samplesArr.optString(it) },
                occurrenceCount = o.optInt("occurrenceCount", 1),
                firstIndex = o.optInt("firstIndex", 0),
                isLikelyRootCause = o.optBoolean("isLikelyRootCause", false),
                isCascading = o.optBoolean("isCascading", false),
                filePath = o.optString("filePath").ifBlank { null },
                lineNumber = if (o.has("lineNumber")) o.optInt("lineNumber") else null,
                functionName = o.optString("functionName").ifBlank { null },
                contextLines = (0 until ctxArr.length()).map { ctxArr.optString(it) },
                matchedPatterns = (0 until patArr.length()).map { patArr.optString(it) },
            )
        }
        val linesArr = json.optJSONArray("normalizedLines") ?: JSONArray()
        val normalizedLines = (0 until linesArr.length()).map { i ->
            val o = linesArr.getJSONObject(i)
            val normalizedText = o.optString("normalizedText")
            val sev = runCatching { NormalizedSeverity.valueOf(o.optString("severity")) }
                .getOrDefault(NormalizedSeverity.INFO)
            NormalizedLogLine(
                rawMessage = o.optString("rawMessage"),
                timestamp = o.optString("timestamp"),
                tag = o.optString("tag"),
                normalizedText = normalizedText,
                tokens = tokenRegex.findAll(normalizedText).map { it.value }.toList(),
                severity = sev,
                count = o.optInt("count", 1),
                firstIndex = o.optInt("firstIndex", i),
            )
        }
        return DiagnosticReport(
            runId = json.optString("runId"),
            timestampMillis = json.optLong("timestampMillis"),
            context = context,
            totalErrorCount = json.optInt("totalErrorCount", 0),
            totalWarningCount = json.optInt("totalWarningCount", 0),
            systemNoiseCount = json.optInt("systemNoiseCount", 0),
            likelyRootCause = diagnostics.firstOrNull { it.isLikelyRootCause } ?: diagnostics.firstOrNull(),
            diagnostics = diagnostics,
            normalizedLines = normalizedLines,
        )
    }

    fun toPlainText(report: DiagnosticReport): String = buildString {
        appendLine("GDScript Pad Diagnostic Report")
        appendLine("Run ID: ${report.runId}")
        appendLine("Errors: ${report.totalErrorCount} | Warnings: ${report.totalWarningCount} | System noise filtered: ${report.systemNoiseCount}")
        report.context?.let { ctx ->
            appendLine("Project: ${ctx.projectName} (${ctx.projectRootPath})")
            appendLine("project.godot: ${ctx.hasProjectGodot} | main_scene: ${ctx.hasMainScene} | .godot cache: ${ctx.hasGodotCache}")
            if (ctx.pckPath != null) appendLine("PCK: ${ctx.pckPath} (${ctx.pckSizeBytes ?: -1} bytes)")
            if (ctx.commandLine != null) appendLine("Command line: ${ctx.commandLine}")
            if (ctx.activeTabPath != null) appendLine("Active tab: ${ctx.activeTabPath}")
        }
        appendLine()
        val root = report.likelyRootCause
        if (root != null) {
            appendLine("Likely cause: ${root.category.label} (confidence ${root.confidenceLabel})")
            appendLine("Cause: ${root.cause}")
            appendLine("Fix: ${root.fix}")
        } else {
            appendLine("Likely cause: None (no errors detected)")
        }
        if (report.diagnostics.isNotEmpty()) {
            appendLine()
            appendLine("Diagnostics:")
            report.diagnostics.forEachIndexed { idx, d ->
                val tag = if (d.isLikelyRootCause) "ROOT" else if (d.isCascading) "CASCADE" else "ISSUE"
                appendLine("${idx + 1}. [$tag] ${d.category.label} (x${d.occurrenceCount}, confidence ${d.confidenceLabel})")
                appendLine("   Cause: ${d.cause}")
                appendLine("   Fix: ${d.fix}")
                appendLine("   Sample: ${d.rawSample}")
                if (d.filePath != null) appendLine("   Location: ${d.filePath}${d.lineNumber?.let { ":$it" }.orEmpty()}")
            }
        }
    }
}
