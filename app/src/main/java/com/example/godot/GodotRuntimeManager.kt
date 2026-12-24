package com.example.godot

import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import com.example.data.ConsoleLogEntry
import com.example.data.LogLevel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Coordinates runtime launch against real project paths, cross-process run logs,
 * embedded Godot version metadata, and secure ZIP sharing via FileProvider.
 */
object GodotRuntimeManager {

    const val EMBEDDED_GODOT_VERSION = "4.4"
    const val EMBEDDED_GODOT_AAR_COORDINATE = "org.godotengine:godot:4.4.1.stable"

    const val EXTRA_PROJECT_PATH = "extra_godot_project_path"
    const val EXTRA_PROJECT_NAME = "extra_godot_project_name"
    private const val RUN_LOG_FILE = "last_godot_run.log"

    fun buildPreviewIntent(
        context: Context,
        projectDir: File,
        projectName: String,
    ): Intent = Intent(context, GodotPreviewActivity::class.java).apply {
        putExtra(EXTRA_PROJECT_PATH, projectDir.absolutePath)
        putExtra(EXTRA_PROJECT_NAME, projectName)
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
    }

    fun runtimePackFile(context: Context, projectName: String): File {
        val safeName = projectName
            .trim()
            .replace(Regex("[^a-zA-Z0-9._-]"), "_")
            .trim('_', '.')
            .ifBlank { "project" }
        val dir = File(context.cacheDir, "godot_runtime").apply {
            if (!exists()) mkdirs()
        }
        return File(dir, "$safeName.pck")
    }

    /**
     * Builds the command-line arguments passed to `GodotHost#getCommandLine()`.
     *
     * Prefers `--main-pack <absPathToPck>` because the official `org.godotengine:godot:4.4.1.stable`
     * AAR is a `template_release` build whose default `res://` loader targets APK `assets/`.
     * Falls back to `--path <absProjectDir>` only when no `.pck` path is supplied.
     */
    fun buildCommandLine(projectPath: String, mainPackPath: String?): List<String> {
        val args = mutableListOf<String>()
        val cleanPack = mainPackPath?.trim().orEmpty()
        val cleanProject = projectPath.trim()
        when {
            cleanPack.isNotEmpty() -> {
                args.add("--main-pack")
                args.add(cleanPack)
            }
            cleanProject.isNotEmpty() -> {
                args.add("--path")
                args.add(cleanProject)
            }
            else -> {
                throw IllegalStateException("Cannot launch Godot without a valid project path or --main-pack file.")
            }
        }
        args.add("--rendering-method")
        args.add("gl_compatibility")
        args.add("--verbose")
        return args
    }

    fun buildShareZipIntent(context: Context, zipFile: File, projectName: String): Intent {
        val uri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.exportprovider",
            zipFile,
        )
        val shareIntent = Intent(Intent.ACTION_SEND).apply {
            type = "application/zip"
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, "$projectName (Godot Project)")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        return Intent.createChooser(shareIntent, "Export $projectName")
    }

    fun logFile(context: Context): File = File(context.filesDir, RUN_LOG_FILE)

    private val logLock = Any()

    fun clearRunLog(context: Context) {
        synchronized(logLock) {
            runCatching {
                val file = logFile(context)
                if (file.exists()) file.delete()
            }
        }
    }

    fun appendRunLogLine(context: Context, level: LogLevel, tag: String, message: String) {
        synchronized(logLock) {
            runCatching {
                val ts = currentTimestamp()
                val clean = message.replace("\n", " ").replace("\r", " ").replace("\t", " ")
                logFile(context).appendText("${level.name}\t$ts\t$tag\t$clean\n", Charsets.UTF_8)
            }
        }
    }

    suspend fun readPersistedLogs(context: Context): List<ConsoleLogEntry> = withContext(Dispatchers.IO) {
        val file = logFile(context)
        if (!file.exists()) return@withContext emptyList()
        runCatching {
            file.readLines(Charsets.UTF_8).takeLast(300).mapIndexedNotNull { idx, line ->
                val parts = line.split("\t", limit = 4)
                if (parts.size < 4) return@mapIndexedNotNull null
                val level = runCatching { LogLevel.valueOf(parts[0]) }.getOrDefault(LogLevel.INFO)
                ConsoleLogEntry(
                    id = idx.toLong(),
                    timestamp = parts[1],
                    level = level,
                    tag = parts[2],
                    message = parts[3],
                )
            }
        }.getOrDefault(emptyList())
    }

    fun currentTimestamp(): String =
        SimpleDateFormat("HH:mm:ss", Locale.US).format(Date())
}
