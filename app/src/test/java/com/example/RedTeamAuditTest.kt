package com.example

import android.app.Application
import android.content.Context
import android.content.Intent
import androidx.test.core.app.ApplicationProvider
import com.example.data.LogLevel
import com.example.data.ProjectFileNode
import com.example.data.ProjectRepository
import com.example.data.ProjectSummary
import com.example.data.ProjectTemplate
import com.example.data.SyntaxLanguage
import com.example.editor.CodeEditorUtils
import com.example.editor.SyntaxHighlighter
import com.example.godot.GodotPreviewActivity
import com.example.godot.GodotRuntimeManager
import com.example.ui.screens.EditorViewModel
import com.example.ui.theme.AppTokens
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.util.zip.ZipFile

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class RedTeamAuditTest {

    private fun appContext(): Context = ApplicationProvider.getApplicationContext()

    @Test
    fun `path traversal names and escaping paths are strictly rejected`() = runTest {
        val repo = ProjectRepository(appContext())
        val proj = repo.createNewProject("SecTest", ProjectTemplate.EMPTY).getOrThrow()
        try {
            val badNames = listOf("", " ", ".", "..", "../evil.gd", "sub/file.gd", "sub\\file.gd", "a\u0000b.gd")
            for (name in badNames) {
                assertTrue("createFile should reject '$name'", repo.createFile(proj, "", name, "x").isFailure)
                assertTrue("createFolder should reject '$name'", repo.createFolder(proj, "", name).isFailure)
            }
            // Escaping parent relative path
            assertTrue(repo.createFile(proj, "../../", "pwn.gd", "x").isFailure)
            assertTrue(repo.createFolder(proj, "../", "pwn_dir").isFailure)

            // Escaping openProject / deleteProject
            val outsideDir = appContext().cacheDir
            assertTrue(repo.openProject(outsideDir.absolutePath).isFailure)
            assertTrue(repo.deleteProject(outsideDir.absolutePath).isFailure)

            // Escaping renameNode
            val mainGd = repo.flattenFiles(proj.files).first { it.name == "main.gd" }
            assertTrue(repo.renameNode(mainGd, "..").isFailure)
            assertTrue(repo.renameNode(mainGd, "../escape.gd").isFailure)
            assertTrue(repo.renameNode(mainGd, "dir\\escape.gd").isFailure)

            // Escaping deleteNode
            val outsideNode = ProjectFileNode(
                id = File(outsideDir, "dummy.txt").absolutePath,
                name = "dummy.txt",
                relativePath = "dummy.txt",
                isDirectory = false,
            )
            assertTrue(repo.deleteNode(outsideNode).isFailure)
        } finally {
            repo.deleteProject(proj.path)
        }
    }

    @Test
    fun `exportProjectZip excludes nested git dirs and preserves godot cache`() = runTest {
        val repo = ProjectRepository(appContext())
        val proj = repo.createNewProject("ZipAudit", ProjectTemplate.SCENE_2D).getOrThrow()
        try {
            val root = File(proj.path)
            File(root, ".git").mkdirs()
            File(root, ".git/HEAD").writeText("ref: refs/heads/main\n")
            File(root, "sub/.git/objects").mkdirs()
            File(root, "sub/.git/objects/deadbeef").writeText("gitobj")
            File(root, ".godot/imported").mkdirs()
            File(root, ".godot/imported/sprite.ctex").writeBytes(byteArrayOf(1, 2, 3, 4))
            File(root, "episodes").mkdirs()
            File(root, "episodes/ep1.json").writeText("""{"title":"Intro"}""")

            val zipFile = repo.exportProjectZip(
                ProjectSummary(proj.name, proj.path, System.currentTimeMillis(), true, "4.4"),
            ).getOrThrow()

            ZipFile(zipFile).use { zip ->
                val entries = zip.entries().asSequence().map { it.name }.toSet()
                assertTrue(entries.contains("project.godot"))
                assertTrue(entries.contains("episodes/ep1.json"))
                assertTrue(entries.contains(".godot/imported/sprite.ctex"))
                assertFalse("root .git must be excluded", entries.any { it == ".git/" || it.startsWith(".git/") })
                assertFalse("nested .git must be excluded", entries.any { it.contains("/.git/") || it.endsWith("/.git/") })
                assertFalse("no zip entry may start with / or contain ..", entries.any { it.startsWith("/") || it.contains("..") })
            }
            zipFile.delete()
        } finally {
            repo.deleteProject(proj.path)
        }
    }

    @Test
    fun `listProjects hides and cleans orphaned importing staging dirs`() = runTest {
        val repo = ProjectRepository(appContext())
        val stale = File(repo.projectsRootDir, ".importing_BrokenHalfCopy_12345")
        stale.mkdirs()
        File(stale, "partial.gd").writeText("incomplete")
        assertTrue(stale.exists())

        val listed = repo.listProjects()
        assertFalse(listed.any { it.name.startsWith(".importing_") })
        assertFalse("stale staging folder should be deleted", stale.exists())
    }

    @Test
    fun `readFileText rejects null-byte binaries and files over 2MB`() = runTest {
        val repo = ProjectRepository(appContext())
        val proj = repo.createNewProject("BinaryGuard", ProjectTemplate.EMPTY).getOrThrow()
        try {
            val disguised = File(proj.path, "fake_script.gd")
            disguised.writeBytes(byteArrayOf(0x47, 0x44, 0x00, 0x01, 0x02))
            assertTrue(repo.readFileText(disguised.absolutePath).isFailure)

            val huge = File(proj.path, "huge.txt")
            huge.writeBytes(ByteArray((ProjectRepository.MAX_TEXT_FILE_BYTES + 1024L).toInt()) { 'a'.code.toByte() })
            assertTrue(repo.readFileText(huge.absolutePath).isFailure)
        } finally {
            repo.deleteProject(proj.path)
        }
    }

    @Test
    fun `SyntaxLanguage binary filter rejects Godot and media binaries`() {
        val binaries = listOf(
            "bg.png", "icon.jpg", "tex.webp", "theme.ttf", "font.otf", "music.ogg", "sfx.wav",
            "model.glb", "data.pck", "cache.ctex", "compiled.res", "scene.scn", "lib.so", "clip.mp4", "archive.zip",
        )
        for (name in binaries) {
            assertFalse("$name should be marked binary", SyntaxLanguage.isEditableText(name))
        }
        val texts = listOf("main.gd", "main.tscn", "theme.tres", "ep1.json", "project.godot", "export.cfg", "fx.gdshader", "icon.svg")
        for (name in texts) {
            assertTrue("$name should be editable text", SyntaxLanguage.isEditableText(name))
        }
    }

    @Test
    fun `plain text replace with dollar sign node path does not crash`() {
        val code = "var lbl = old_node\nvar lbl2 = old_node"
        val replaced = CodeEditorUtils.replaceAllMatches(
            text = code,
            query = "old_node",
            replacement = "${'$'}CanvasLayer/TitleLabel",
            useRegex = false,
            caseSensitive = true,
        )
        assertEquals("var lbl = ${'$'}CanvasLayer/TitleLabel\nvar lbl2 = ${'$'}CanvasLayer/TitleLabel", replaced)

        // Invalid regex group backreference in regex mode returns original safely instead of crashing
        val safeRegex = CodeEditorUtils.replaceAllMatches(
            text = "abc",
            query = "a",
            replacement = "${'$'}9",
            useRegex = true,
            caseSensitive = true,
        )
        assertEquals("abc", safeRegex)
    }

    @Test
    fun `godot version and renderer parsing handles 3x 4x and missing fields`() {
        val godot3 = "config_version=4\n\n[application]\nconfig/name=\"Old\"\n"
        assertEquals("3.x (config_version=4)", CodeEditorUtils.detectGodotVersion(godot3))
        assertFalse(CodeEditorUtils.isVersionCompatible("3.x (config_version=4)", "4.4"))

        val godot43Mobile = """
            config_version=5
            [application]
            run/main_scene="res://scenes/title.tscn"
            config/features=PackedStringArray("4.3", "Mobile")
            [rendering]
            renderer/rendering_method="forward_plus"
            renderer/rendering_method.mobile="mobile"
        """.trimIndent()
        assertEquals("4.3", CodeEditorUtils.detectGodotVersion(godot43Mobile))
        assertFalse(CodeEditorUtils.isVersionCompatible("4.3", "4.4"))
        assertEquals("scenes/title.tscn", CodeEditorUtils.parseMainScenePath(godot43Mobile))
        assertEquals("mobile", CodeEditorUtils.detectConfiguredRenderer(godot43Mobile))

        val godot44Uid = """
            config_version=5
            [application]
            run/main_scene="uid://abc123def"
            config/features=PackedStringArray("4.4.1", "GL Compatibility")
        """.trimIndent()
        assertTrue(CodeEditorUtils.isVersionCompatible(CodeEditorUtils.detectGodotVersion(godot44Uid), "4.4"))
        assertEquals("uid://abc123def", CodeEditorUtils.parseMainScenePath(godot44Uid))
    }

    @Test
    fun `validateProjectForLaunch catches corrupt config and missing main scene`() = runTest {
        val repo = ProjectRepository(appContext())
        val proj = repo.createNewProject("LaunchCheck", ProjectTemplate.SCENE_2D).getOrThrow()
        try {
            val root = File(proj.path)
            // Valid starter project passes
            assertTrue(ProjectRepository.validateProjectForLaunch(proj.path).isValid)

            // Blank path / missing folder fail
            assertFalse(ProjectRepository.validateProjectForLaunch("").isValid)
            assertFalse(ProjectRepository.validateProjectForLaunch(File(root, "nope").absolutePath).isValid)

            // Empty/corrupt project.godot fails
            val cfg = File(root, "project.godot")
            cfg.writeText("")
            assertFalse(ProjectRepository.validateProjectForLaunch(proj.path).isValid)
            cfg.writeBytes(byteArrayOf(0x00, 0x01, 0x02))
            assertFalse(ProjectRepository.validateProjectForLaunch(proj.path).isValid)

            // Missing run/main_scene key fails
            cfg.writeText("config_version=5\n[application]\nconfig/name=\"X\"\n")
            assertFalse(ProjectRepository.validateProjectForLaunch(proj.path).isValid)

            // Nonexistent scene file fails
            cfg.writeText("config_version=5\n[application]\nrun/main_scene=\"res://missing.tscn\"\n")
            val missingResult = ProjectRepository.validateProjectForLaunch(proj.path)
            assertFalse(missingResult.isValid)
            assertTrue(missingResult.errorMessage.orEmpty().contains("missing.tscn"))

            // UID main scene passes pre-flight
            cfg.writeText("config_version=5\n[application]\nrun/main_scene=\"uid://xyz789\"\n")
            assertTrue(ProjectRepository.validateProjectForLaunch(proj.path).isValid)

            // Missing project.godot fails
            cfg.delete()
            assertFalse(ProjectRepository.validateProjectForLaunch(proj.path).isValid)
        } finally {
            repo.deleteProject(proj.path)
        }
    }

    @Test
    fun `CRLF UTF8 round trip and 3500 line GDScript highlight safety`() = runTest {
        val repo = ProjectRepository(appContext())
        val proj = repo.createNewProject("LargeFileTest", ProjectTemplate.EMPTY).getOrThrow()
        try {
            val sb = StringBuilder()
            sb.append("extends Node\r\n")
            sb.append("# Unicode: 日本語 · café · 🚀\r\n")
            repeat(3500) { idx ->
                sb.append("var line_$idx: String = \"value_$idx\" # comment $idx\r\n")
            }
            val original = sb.toString()
            assertTrue("Should exceed MAX_HIGHLIGHT_CHARS to test guard", original.length > SyntaxHighlighter.MAX_HIGHLIGHT_CHARS)

            val file = File(proj.path, "scripts/large_main.gd")
            repo.writeFileText(file.absolutePath, original).getOrThrow()
            val reloaded = repo.readFileText(file.absolutePath).getOrThrow()
            assertEquals("CRLF and UTF-8 bytes must round-trip losslessly", original, reloaded)

            val startNs = System.nanoTime()
            val annotated = SyntaxHighlighter.highlight(reloaded, SyntaxLanguage.GDSCRIPT, AppTokens())
            val elapsedMs = (System.nanoTime() - startNs) / 1_000_000L
            assertEquals("Highlighter must never truncate text", original.length, annotated.text.length)
            assertTrue("Guarded highlight should finish quickly (was ${elapsedMs}ms)", elapsedMs < 500L)
        } finally {
            repo.deleteProject(proj.path)
        }
    }

    @Test
    fun `GodotRuntimeManager synchronized log writes produce clean TSV lines`() = runTest {
        val context = appContext()
        GodotRuntimeManager.clearRunLog(context)
        coroutineScope {
            (1..40).map { i ->
                async(Dispatchers.IO) {
                    GodotRuntimeManager.appendRunLogLine(context, LogLevel.STDOUT, "Godot", "line\twith\nbreak $i")
                }
            }.awaitAll()
        }
        val logs = GodotRuntimeManager.readPersistedLogs(context)
        assertEquals(40, logs.size)
        assertTrue(logs.all { it.tag == "Godot" && !it.message.contains('\n') && !it.message.contains('\t') })
        GodotRuntimeManager.clearRunLog(context)
    }

    @Test
    fun `EditorViewModel rejects double-tap preview launch and closes child tabs on folder delete`() = runTest {
        val app = appContext() as Application
        val vm = EditorViewModel(app)
        val proj = vm.repository.createNewProject("VmAudit", ProjectTemplate.SCENE_2D).getOrThrow()

        fun awaitCondition(timeoutMs: Long = 3000L, condition: () -> Boolean) {
            val deadline = System.currentTimeMillis() + timeoutMs
            while (System.currentTimeMillis() < deadline) {
                org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
                if (condition()) return
                Thread.sleep(20)
            }
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
        }

        try {
            vm.openProject(proj.path)
            awaitCondition { vm.uiState.value.project != null && vm.uiState.value.tabs.any { it.name == "main.gd" } }
            val activeProject = vm.uiState.value.project
            assertNotNull("Project should be loaded in ViewModel", activeProject)
            val scriptsFolder = activeProject!!.files.first { it.isDirectory && it.name == "scripts" }
            assertTrue("main.gd tab should be open", vm.uiState.value.tabs.any { it.name == "main.gd" })

            // Deleting parent folder closes child tab immediately
            vm.deleteNode(scriptsFolder)
            awaitCondition { vm.uiState.value.tabs.none { it.name == "main.gd" } }
            assertFalse("child tab must be closed after folder delete", vm.uiState.value.tabs.any { it.name == "main.gd" })

            // Double-tap preview launch only triggers one intent
            var launchCount = 0
            vm.launchGodotPreviewNow { launchCount++ }
            vm.launchGodotPreviewNow { launchCount++ }
            awaitCondition { launchCount > 0 && vm.uiState.value.isPreviewRunning }
            assertEquals("double-tap Run must launch only once", 1, launchCount)
            vm.onReturnedFromPreview()
        } finally {
            vm.repository.deleteProject(proj.path)
        }
    }

    @Test
    fun `GodotPreviewActivity handles missing project godot without crashing`() {
        val context = appContext()
        val intent = Intent(context, GodotPreviewActivity::class.java).apply {
            putExtra(GodotRuntimeManager.EXTRA_PROJECT_PATH, File(context.cacheDir, "nonexistent_proj").absolutePath)
            putExtra(GodotRuntimeManager.EXTRA_PROJECT_NAME, "BrokenProj")
        }
        val controller = Robolectric.buildActivity(GodotPreviewActivity::class.java, intent).create().start().resume()
        val activity = controller.get()
        assertNotNull(activity)
        val persisted = GodotRuntimeManager.logFile(context).readText(Charsets.UTF_8)
        assertTrue("Error should be logged when project folder is missing", persisted.contains("ERROR"))
        assertNull(activity.godot)
        controller.pause().stop().destroy()
    }
}
