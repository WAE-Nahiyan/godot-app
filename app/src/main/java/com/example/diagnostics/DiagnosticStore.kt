package com.example.diagnostics

import android.content.ContentValues
import android.content.Context
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.io.IOException

/**
 * Persists diagnostic reports under app-private `files/logs/diagnostics/`, prunes old runs,
 * stores lightweight counter-based user feedback adjustments, and exports reports to Downloads.
 */
class DiagnosticStore(private val context: Context) {

    companion object {
        const val MAX_STORED_RUNS = 10
        private const val DIAGNOSTICS_DIR_REL = "logs/diagnostics"
        private const val FEEDBACK_FILE_NAME = "feedback_weights.json"
        private const val REPORT_FILE_PREFIX = "diag_"
        private val lock = Any()
    }

    val diagnosticsDir: File
        get() = File(context.filesDir, DIAGNOSTICS_DIR_REL).apply {
            if (!exists()) mkdirs()
        }

    private val feedbackFile: File
        get() = File(diagnosticsDir, FEEDBACK_FILE_NAME)

    fun saveReport(report: DiagnosticReport, maxRuns: Int = MAX_STORED_RUNS): File = synchronized(lock) {
        val safeRunId = report.runId.replace(Regex("[^a-zA-Z0-9._-]"), "_").ifBlank { "run" }
        val fileName = "${REPORT_FILE_PREFIX}${report.timestampMillis}_$safeRunId.json"
        val target = File(diagnosticsDir, fileName)
        val tmp = File(diagnosticsDir, "$fileName.tmp")
        tmp.writeText(ConsoleDiagnosticsEngine.toJson(report).toString(), Charsets.UTF_8)
        if (target.exists()) target.delete()
        if (!tmp.renameTo(target)) {
            tmp.copyTo(target, overwrite = true)
            tmp.delete()
        }
        pruneOldRuns(maxRuns)
        target
    }

    fun loadReports(): List<DiagnosticReport> = synchronized(lock) {
        val files = diagnosticsDir.listFiles().orEmpty()
            .filter { it.isFile && it.name.startsWith(REPORT_FILE_PREFIX) && it.name.endsWith(".json") }
        files.mapNotNull { file ->
            runCatching {
                ConsoleDiagnosticsEngine.fromJson(JSONObject(file.readText(Charsets.UTF_8)))
            }.getOrNull()
        }.sortedByDescending { it.timestampMillis }
    }

    fun pruneOldRuns(maxRuns: Int = MAX_STORED_RUNS): Int = synchronized(lock) {
        val safeMax = maxRuns.coerceAtLeast(1)
        val reportFiles = diagnosticsDir.listFiles().orEmpty()
            .filter { it.isFile && it.name.startsWith(REPORT_FILE_PREFIX) && it.name.endsWith(".json") }
            .sortedByDescending { it.name }
        val toDelete = reportFiles.drop(safeMax)
        var deleted = 0
        toDelete.forEach { file ->
            if (file.delete()) deleted++
        }
        deleted
    }

    fun clearReports() = synchronized(lock) {
        diagnosticsDir.listFiles().orEmpty()
            .filter { it.isFile && it.name.startsWith(REPORT_FILE_PREFIX) && it.name.endsWith(".json") }
            .forEach { runCatching { it.delete() } }
    }

    /**
     * Counter-based local feedback adjustment (no ML framework, no cloud).
     * Clamps each category counter to [-5, +10].
     */
    fun recordFeedback(category: DiagnosticCategory, helpful: Boolean): Int = synchronized(lock) {
        val weights = loadFeedbackWeights().toMutableMap()
        val current = weights[category.id] ?: 0
        val next = (current + if (helpful) 1 else -1).coerceIn(-5, 10)
        weights[category.id] = next
        val json = JSONObject()
        weights.forEach { (k, v) -> json.put(k, v) }
        feedbackFile.writeText(json.toString(), Charsets.UTF_8)
        next
    }

    fun loadFeedbackWeights(): Map<String, Int> = synchronized(lock) {
        if (!feedbackFile.exists()) return emptyMap()
        runCatching {
            val json = JSONObject(feedbackFile.readText(Charsets.UTF_8))
            val map = mutableMapOf<String, Int>()
            val keys = json.keys()
            while (keys.hasNext()) {
                val key = keys.next()
                map[key] = json.optInt(key, 0).coerceIn(-5, 10)
            }
            map
        }.getOrDefault(emptyMap())
    }

    suspend fun saveReportToDownloads(
        report: DiagnosticReport,
        asJson: Boolean,
    ): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
                throw UnsupportedOperationException("Direct Downloads save requires Android 10+; use Share instead.")
            }
            val safeId = report.runId.replace(Regex("[^a-zA-Z0-9._-]"), "_").ifBlank { "run" }
            val ext = if (asJson) "json" else "txt"
            val mime = if (asJson) "application/json" else "text/plain"
            val fileName = "diagnostic_$safeId.$ext"
            val content = if (asJson) {
                ConsoleDiagnosticsEngine.toJson(report).toString(2)
            } else {
                ConsoleDiagnosticsEngine.toPlainText(report)
            }
            val resolver = context.contentResolver
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, fileName)
                put(MediaStore.Downloads.MIME_TYPE, mime)
                put(MediaStore.Downloads.RELATIVE_PATH, "${Environment.DIRECTORY_DOWNLOADS}/GDScriptPad")
                put(MediaStore.Downloads.IS_PENDING, 1)
            }
            val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                ?: throw IOException("Could not create diagnostic report in Downloads.")
            var published = false
            try {
                resolver.openOutputStream(uri)?.use { out ->
                    out.write(content.toByteArray(Charsets.UTF_8))
                } ?: throw IOException("Could not write diagnostic report to Downloads.")
                val done = ContentValues().apply {
                    put(MediaStore.Downloads.IS_PENDING, 0)
                    put(MediaStore.Downloads.DISPLAY_NAME, fileName)
                    put(MediaStore.Downloads.MIME_TYPE, mime)
                }
                if (resolver.update(uri, done, null, null) <= 0) {
                    throw IOException("Could not finalize diagnostic report in Downloads.")
                }
                published = true
                "${Environment.DIRECTORY_DOWNLOADS}/GDScriptPad/$fileName"
            } finally {
                if (!published) {
                    runCatching { resolver.delete(uri, null, null) }
                }
            }
        }
    }
}
