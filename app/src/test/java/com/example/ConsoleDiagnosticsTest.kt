package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.data.ConsoleLogEntry
import com.example.data.LogLevel
import com.example.diagnostics.ConsoleDiagnosticsEngine
import com.example.diagnostics.DiagnosticCategory
import com.example.diagnostics.DiagnosticRunContext
import com.example.diagnostics.DiagnosticStore
import com.example.diagnostics.NormalizedSeverity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ConsoleDiagnosticsTest {

    private lateinit var ctx: Context
    private lateinit var store: DiagnosticStore

    @Before
    fun setUp() {
        ctx = ApplicationProvider.getApplicationContext()
        store = DiagnosticStore(ctx)
        store.diagnosticsDir.listFiles()?.forEach { it.delete() }
    }

    private fun entry(
        level: LogLevel,
        message: String,
        tag: String = "Godot",
        timestamp: String = "12:00:01",
    ) = ConsoleLogEntry(timestamp = timestamp, level = level, tag = tag, message = message)

    @Test
    fun `normalizeLine strips timestamps pid tid and tags and filters system noise`() {
        val noise1 = ConsoleDiagnosticsEngine.normalizeLine(
            entry(LogLevel.INFO, "12-24 11:20:30.123 1234 5678 I/Quality(1234): refreshRate=120", tag = "Godot"),
            index = 0,
        )
        assertEquals(NormalizedSeverity.SYSTEM_NOISE, noise1.severity)
        assertEquals("Quality", noise1.tag)
        assertFalse(noise1.normalizedText.contains("12-24"))
        assertFalse(noise1.normalizedText.contains("i/quality"))
        assertTrue(noise1.tokens.contains("refreshrate"))

        val noise2 = ConsoleDiagnosticsEngine.normalizeLine(
            entry(LogLevel.WARNING, "Skipped 45 frames! The application may be doing too much work.", tag = "Choreographer"),
            index = 1,
        )
        assertEquals(NormalizedSeverity.SYSTEM_NOISE, noise2.severity)

        val noise3 = ConsoleDiagnosticsEngine.normalizeLine(
            entry(LogLevel.INFO, "egl_emulation: app_time_stats avg=16.6ms", tag = "EGL_emulation"),
            index = 2,
        )
        assertEquals(NormalizedSeverity.SYSTEM_NOISE, noise3.severity)

        val realError = ConsoleDiagnosticsEngine.normalizeLine(
            entry(LogLevel.INFO, "2026-12-24 11:21:00 E/Godot:   Parse Error:   Unexpected token  ", tag = "Godot"),
            index = 3,
        )
        assertEquals(NormalizedSeverity.ERROR, realError.severity)
        assertEquals("parse error: unexpected token", realError.normalizedText)
        assertTrue(realError.tokens.contains("parse"))
        assertTrue(realError.tokens.contains("error:"))
    }

    @Test
    fun `extractFeatures parses file path line number function name and error prefix`() {
        val norm = ConsoleDiagnosticsEngine.normalizeLine(
            entry(
                LogLevel.ERROR,
                "SCRIPT ERROR: Invalid call to function 'jump' in function '_physics_process' at: res://scripts/player.gd:42",
            ),
            index = 0,
        )
        val features = ConsoleDiagnosticsEngine.extractFeatures(norm)
        assertEquals("scripts/player.gd", features.filePath)
        assertEquals(42, features.lineNumber)
        assertEquals("_physics_process", features.functionName)
        assertEquals("SCRIPT ERROR", features.errorPrefix)

        assertEquals("scenes/main.tscn" to 9, ConsoleDiagnosticsEngine.extractFileLocation("Error in res://scenes/main.tscn:9"))
        assertEquals("project.godot" to null, ConsoleDiagnosticsEngine.extractFileLocation("Invalid key in project.godot"))
        assertEquals(null to 27, ConsoleDiagnosticsEngine.extractFileLocation("Parse error at line 27"))
    }

    @Test
    fun `classifyFeatures maps all known categories and falls back to unknown`() {
        val cases = listOf(
            "ERROR: Couldn't load project data at path 'main.pck'. Is the .pck file missing?" to DiagnosticCategory.MISSING_PCK,
            "ERROR: No main scene defined in project.godot (run/main_scene is empty)" to DiagnosticCategory.NO_MAIN_SCENE,
            "ERROR: Resource not found: res://assets/hero.png" to DiagnosticCategory.MISSING_RESOURCE,
            "SCRIPT ERROR: Parse Error: Expected indented block after 'if' statement." to DiagnosticCategory.SCRIPT_PARSE_ERROR,
            "ERROR: Invalid call. Nonexistent function 'foo' in base 'Node2D'." to DiagnosticCategory.INVALID_CALL,
            "SCRIPT ERROR: Attempt to call function 'play' in base 'null instance' on a null instance." to DiagnosticCategory.NULL_INSTANCE,
            "SCRIPT ERROR: Assertion failed: health must be positive at res://game.gd:18" to DiagnosticCategory.SCRIPT_RUNTIME_ERROR,
            "ERROR: Vulkan driver failed to initialize display" to DiagnosticCategory.RENDERER_ERROR,
            "ERROR: Can't open dynamic library for GDExtension libcustom.so" to DiagnosticCategory.PLUGIN_MISSING,
        )

        for ((message, expected) in cases) {
            val norm = ConsoleDiagnosticsEngine.normalizeLine(entry(LogLevel.ERROR, message), index = 0)
            val (cat, score, matches) = ConsoleDiagnosticsEngine.classifyFeatures(ConsoleDiagnosticsEngine.extractFeatures(norm))
            assertEquals("Failed for: $message", expected, cat)
            assertTrue("Expected positive score for $expected", score > 0.0)
            assertTrue("Expected matched rule IDs for $expected", matches.isNotEmpty())
        }

        val unknownReport = ConsoleDiagnosticsEngine.analyze(
            listOf(entry(LogLevel.ERROR, "ERROR: completely novel opaque failure code xyzzy")),
        )
        val unknownItem = unknownReport.likelyRootCause
        assertNotNull(unknownItem)
        assertEquals(DiagnosticCategory.UNKNOWN, unknownItem!!.category)
        assertEquals(0.0, unknownItem.confidence, 0.0001)
        assertEquals("unknown", unknownItem.confidenceLabel)
    }

    @Test
    fun `analyze deduplicates jittered lines groups missing resources and ranks root cause`() {
        val logs = listOf(
            entry(LogLevel.INFO, "processName=com.example.gdscriptpad", tag = "Quality"),
            entry(LogLevel.INFO, "Godot Engine v4.4.1.stable.official"),
            entry(LogLevel.INFO, "Loading project pack..."),
            entry(LogLevel.ERROR, "ERROR: Couldn't load project data at path 'game.pck'.", timestamp = "12:00:02"),
            entry(LogLevel.ERROR, "ERROR: Resource not found: res://textures/tile_1.png", timestamp = "12:00:03"),
            entry(LogLevel.ERROR, "ERROR: Resource not found: res://textures/tile_2.png", timestamp = "12:00:03"),
            entry(LogLevel.ERROR, "ERROR: Resource not found: res://audio/hit.ogg", timestamp = "12:00:04"),
            entry(LogLevel.ERROR, "ERROR: Frame 0x10ab failed after 12 ms", timestamp = "12:00:05"),
            entry(LogLevel.ERROR, "ERROR: Frame 0x20cd failed after 99 ms", timestamp = "12:00:06"),
            entry(LogLevel.WARNING, "WARNING: Audio buffer underrun"),
        )
        val runCtx = DiagnosticRunContext(
            runId = "run_test_1",
            timestampMillis = 1700000001000L,
            projectName = "Nightwire",
            projectRootPath = "/data/projects/Nightwire",
            hasProjectGodot = true,
            hasMainScene = true,
            hasGodotCache = false,
            pckPath = "/data/cache/Nightwire.pck",
            pckSizeBytes = 0L,
            commandLine = "--main-pack /data/cache/Nightwire.pck",
            activeTabPath = "scripts/main.gd",
        )

        val report = ConsoleDiagnosticsEngine.analyze(logs, runCtx, contextWindowLines = 5)
        assertEquals(6, report.totalErrorCount)
        assertEquals(1, report.totalWarningCount)
        assertEquals(1, report.systemNoiseCount)

        // Root cause is earliest known error (MISSING_PCK); later groups are cascading
        val root = report.likelyRootCause
        assertNotNull(root)
        assertEquals(DiagnosticCategory.MISSING_PCK, root!!.category)
        assertTrue(root.isLikelyRootCause)
        assertFalse(root.isCascading)
        // Context lines exclude SYSTEM_NOISE
        assertEquals(
            listOf("Godot Engine v4.4.1.stable.official", "Loading project pack..."),
            root.contextLines,
        )

        // All 3 missing resource lines grouped into one diagnostic
        val missingRes = report.diagnostics.firstOrNull { it.category == DiagnosticCategory.MISSING_RESOURCE }
        assertNotNull(missingRes)
        assertEquals(3, missingRes!!.occurrenceCount)
        assertTrue(missingRes.isCascading)
        assertEquals(3, missingRes.groupedSamples.size) // tile_1.png, tile_2.png, and hit.ogg are kept as distinct samples

        // Hex/digit-jittered unknown error lines deduplicated into count 2
        val dedupedFrame = report.normalizedLines.firstOrNull { it.rawMessage.contains("0x10ab") }
        assertNotNull(dedupedFrame)
        assertEquals(2, dedupedFrame!!.count)
    }

    @Test
    fun `diagnostic store persists under logs diagnostics prunes to 10 and preserves feedback weights`() {
        for (i in 1..13) {
            val r = ConsoleDiagnosticsEngine.analyze(
                entries = listOf(entry(LogLevel.ERROR, "ERROR: No main scene defined")),
                context = DiagnosticRunContext(
                    runId = "run_$i",
                    timestampMillis = 1700000000000L + i * 1000L,
                    projectName = "Demo",
                    projectRootPath = "/tmp/Demo",
                    hasProjectGodot = true,
                    hasMainScene = false,
                    hasGodotCache = true,
                ),
            )
            store.saveReport(r)
        }

        val freshStore = DiagnosticStore(ctx)
        assertEquals(File(ctx.filesDir, "logs/diagnostics").canonicalPath, freshStore.diagnosticsDir.canonicalPath)

        val loaded = freshStore.loadReports()
        assertEquals(DiagnosticStore.MAX_STORED_RUNS, loaded.size)
        assertEquals("run_13", loaded.first().runId)
        assertEquals("run_4", loaded.last().runId)

        // Feedback counter clamping [-5, +10]
        repeat(15) { freshStore.recordFeedback(DiagnosticCategory.MISSING_PCK, helpful = true) }
        repeat(10) { freshStore.recordFeedback(DiagnosticCategory.NULL_INSTANCE, helpful = false) }
        val weights = freshStore.loadFeedbackWeights()
        assertEquals(10, weights[DiagnosticCategory.MISSING_PCK.id])
        assertEquals(-5, weights[DiagnosticCategory.NULL_INSTANCE.id])

        // Clearing reports preserves feedback weights
        freshStore.clearReports()
        assertTrue(freshStore.loadReports().isEmpty())
        assertEquals(10, freshStore.loadFeedbackWeights()[DiagnosticCategory.MISSING_PCK.id])

        // Feedback adjustment changes weighted score
        val norm = ConsoleDiagnosticsEngine.normalizeLine(entry(LogLevel.ERROR, "ERROR: No main scene defined"), 0)
        val features = ConsoleDiagnosticsEngine.extractFeatures(norm)
        val (_, baseScore, _) = ConsoleDiagnosticsEngine.classifyFeatures(features, emptyMap())
        val (_, boostedScore, _) = ConsoleDiagnosticsEngine.classifyFeatures(
            features,
            mapOf(DiagnosticCategory.NO_MAIN_SCENE.id to 8),
        )
        assertTrue(boostedScore > baseScore)
    }

    @Test
    fun `json round trip and plain text export preserve report details`() {
        val runCtx = DiagnosticRunContext(
            runId = "run_export_1",
            timestampMillis = 1700000099000L,
            projectName = "SpaceGame",
            projectRootPath = "/projects/SpaceGame",
            hasProjectGodot = true,
            hasMainScene = true,
            hasGodotCache = true,
            pckPath = "/cache/SpaceGame.pck",
            pckSizeBytes = 2048L,
            commandLine = "--main-pack /cache/SpaceGame.pck",
            activeTabPath = "scripts/ship.gd",
        )
        val report = ConsoleDiagnosticsEngine.analyze(
            entries = listOf(
                entry(LogLevel.INFO, "Booting scene"),
                entry(LogLevel.ERROR, "SCRIPT ERROR: Parse Error: Unexpected token at res://scripts/ship.gd:17"),
            ),
            context = runCtx,
        )

        val json = ConsoleDiagnosticsEngine.toJson(report)
        val restored = ConsoleDiagnosticsEngine.fromJson(json)
        assertEquals(report.runId, restored.runId)
        assertEquals(report.timestampMillis, restored.timestampMillis)
        assertEquals(report.totalErrorCount, restored.totalErrorCount)
        assertEquals(runCtx.projectName, restored.context?.projectName)
        assertEquals(runCtx.pckSizeBytes, restored.context?.pckSizeBytes)
        assertEquals(runCtx.commandLine, restored.context?.commandLine)
        assertEquals(DiagnosticCategory.SCRIPT_PARSE_ERROR, restored.likelyRootCause?.category)
        assertEquals("scripts/ship.gd", restored.likelyRootCause?.filePath)
        assertEquals(17, restored.likelyRootCause?.lineNumber)

        val text = ConsoleDiagnosticsEngine.toPlainText(report)
        assertTrue(text.contains("GDScript Pad Diagnostic Report"))
        assertTrue(text.contains("Run ID: run_export_1"))
        assertTrue(text.contains("Likely cause: GDScript Parse Error"))
        assertTrue(text.contains("Command line: --main-pack /cache/SpaceGame.pck"))
        assertTrue(text.contains("Location: scripts/ship.gd:17"))
    }
}
