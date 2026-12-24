package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.data.ProjectFileNode
import com.example.data.ProjectRepository
import com.example.data.ZipUtils
import com.example.editor.DiagnosticSeverity
import com.example.editor.OfflineSmartTools
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.io.FileOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class OfflineSmartToolsTest {

    private fun appContext(): Context = ApplicationProvider.getApplicationContext()

    private fun buildZip(dest: File, entries: Map<String, ByteArray>) {
        ZipOutputStream(FileOutputStream(dest)).use { zos ->
            entries.forEach { (name, bytes) ->
                zos.putNextEntry(ZipEntry(name))
                if (!name.endsWith("/")) {
                    zos.write(bytes)
                }
                zos.closeEntry()
            }
        }
    }

    @Test
    fun `junk filter skips vcs build and ide artifacts on import while keeping project files`() = runTest {
        assertTrue(ZipUtils.isImportJunkEntry(".git/HEAD"))
        assertTrue(ZipUtils.isImportJunkEntry("node_modules/pkg/index.js"))
        assertTrue(ZipUtils.isImportJunkEntry("__MACOSX/._file"))
        assertTrue(ZipUtils.isImportJunkEntry("scripts/.DS_Store"))
        assertTrue(ZipUtils.isImportJunkEntry("build/output.apk"))
        assertTrue(ZipUtils.isImportJunkEntry("dist/bundle.js"))
        assertTrue(ZipUtils.isImportJunkEntry(".idea/workspace.xml"))
        assertTrue(ZipUtils.isImportJunkEntry(".vscode/settings.json"))
        assertFalse(ZipUtils.isImportJunkEntry("scripts/player.gd"))
        assertFalse(ZipUtils.isImportJunkEntry("project.godot"))

        val ctx = appContext()
        val repo = ProjectRepository(ctx)
        val zipFile = File(ctx.cacheDir, "junk_filter_test.zip")
        var importedPath: String? = null
        try {
            buildZip(
                zipFile,
                linkedMapOf(
                    "MyRepo/project.godot" to "config_version=5\n".toByteArray(),
                    "MyRepo/scripts/main.gd" to "extends Node\n".toByteArray(),
                    "MyRepo/.git/HEAD" to "ref: refs/heads/main\n".toByteArray(),
                    "MyRepo/node_modules/left-pad/index.js" to "module.exports={}".toByteArray(),
                    "MyRepo/__MACOSX/._project.godot" to byteArrayOf(1, 2),
                    "MyRepo/.DS_Store" to byteArrayOf(0),
                    "MyRepo/build/temp.out" to "tmp".toByteArray(),
                    "MyRepo/dist/app.js" to "js".toByteArray(),
                    "MyRepo/.idea/misc.xml" to "<xml/>".toByteArray(),
                    "MyRepo/.vscode/launch.json" to "{}".toByteArray(),
                ),
            )
            val imported = repo.importFromZipFile(zipFile, "JunkFilter.zip").getOrThrow()
            importedPath = imported.path
            assertTrue(File(imported.path, "project.godot").isFile)
            assertTrue(File(imported.path, "scripts/main.gd").isFile)
            assertFalse(File(imported.path, ".git").exists())
            assertFalse(File(imported.path, "node_modules").exists())
            assertFalse(File(imported.path, "__MACOSX").exists())
            assertFalse(File(imported.path, ".DS_Store").exists())
            assertFalse(File(imported.path, "build").exists())
            assertFalse(File(imported.path, "dist").exists())
            assertFalse(File(imported.path, ".idea").exists())
            assertFalse(File(imported.path, ".vscode").exists())
        } finally {
            zipFile.delete()
            importedPath?.let { runCatching { repo.deleteProject(it) } }
        }
    }

    @Test
    fun `smart project root ranking prefers full Godot project over repo wrapper`() {
        val ctx = appContext()
        val tempRoot = File(ctx.cacheDir, "root_rank_${System.nanoTime()}").apply { mkdirs() }
        try {
            val wrapperLike = File(tempRoot, "a_wrapper").apply { mkdirs() }
            File(wrapperLike, "project.godot").writeText("config_version=5\n")
            File(wrapperLike, ".github").mkdirs()
            File(wrapperLike, "README.md").writeText("# Repo")
            File(wrapperLike, "LICENSE").writeText("MIT")

            val realGame = File(tempRoot, "z_game").apply { mkdirs() }
            File(realGame, "project.godot").writeText("config_version=5\n")
            File(realGame, "scripts").mkdirs()
            File(realGame, "scenes").mkdirs()
            File(realGame, "autoloads").mkdirs()
            File(realGame, "main.tscn").writeText("[gd_scene format=3]\n")
            File(realGame, "icon.svg").writeText("<svg/>")

            assertTrue(
                ProjectRepository.scoreProjectRootCandidate(realGame) >
                    ProjectRepository.scoreProjectRootCandidate(wrapperLike),
            )
            val ranked = ProjectRepository.findGodotProjectRoots(tempRoot)
            assertEquals(listOf("z_game", "a_wrapper"), ranked)
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun `error to hint mapping handles missing pck resource main scene and parse errors`() {
        val pckHint = OfflineSmartTools.mapConsoleErrorHint("Error: Couldn't load project data at path '.'. Is the .pck file missing?")
        assertNotNull(pckHint)
        assertTrue(pckHint!!.hint.contains("PCK", ignoreCase = true))

        val resHint = OfflineSmartTools.mapConsoleErrorHint("ERROR: Resource not found: res://assets/hero.png")
        assertNotNull(resHint)
        assertTrue(resHint!!.hint.contains("import cache", ignoreCase = true))

        val mainHint = OfflineSmartTools.mapConsoleErrorHint("ERROR: No main scene defined in project settings.")
        assertNotNull(mainHint)
        assertEquals("project.godot", mainHint!!.filePath)
        assertTrue(mainHint.hint.contains("run/main_scene"))

        val parseHint = OfflineSmartTools.mapConsoleErrorHint(
            "SCRIPT ERROR: Parse Error: Unexpected token at res://scripts/player.gd:42",
        )
        assertNotNull(parseHint)
        assertEquals("scripts/player.gd", parseHint!!.filePath)
        assertEquals(42, parseHint.lineNumber)
        assertTrue(parseHint.hint.contains("scripts/player.gd:42"))

        assertNull(OfflineSmartTools.mapConsoleErrorHint("Player tapped start button"))
    }

    @Test
    fun `GDScript snippet completion covers extends func signal and block close hints`() {
        val ext = OfflineSmartTools.suggestGdScriptSnippets("extends ", 8)
        assertTrue(ext.any { it.label == "Node" })
        assertTrue(ext.any { it.label == "Node2D" })
        assertTrue(ext.any { it.label == "Control" })
        assertTrue(ext.any { it.label == "CharacterBody2D" })
        assertTrue(ext.any { it.label == "Area2D" })
        assertTrue(ext.any { it.label == "Resource" })

        val extFiltered = OfflineSmartTools.suggestGdScriptSnippets("extends Char", 12)
        assertEquals(listOf("CharacterBody2D"), extFiltered.map { it.label })

        val funcs = OfflineSmartTools.suggestGdScriptSnippets("func ", 5)
        assertTrue(funcs.any { it.label == "_ready()" })
        assertTrue(funcs.any { it.label == "_process(delta)" })
        assertTrue(funcs.any { it.label == "_input(event)" })
        assertTrue(funcs.any { it.label == "_physics_process(delta)" })

        val sigs = OfflineSmartTools.suggestGdScriptSnippets("signal ", 7)
        assertTrue(sigs.any { it.label.contains("changed(value)") })

        val afterFunc = "func _ready():\n    "
        val funcClose = OfflineSmartTools.suggestBlockClose(afterFunc, afterFunc.length)
        assertNotNull(funcClose)
        assertEquals("pass", funcClose!!.insertText)

        val afterMatch = "match state:\n    "
        val matchClose = OfflineSmartTools.suggestBlockClose(afterMatch, afterMatch.length)
        assertNotNull(matchClose)
        assertTrue(matchClose!!.insertText.contains("_:"))
    }

    @Test
    fun `path creation smarts suggest conventional folders and matching bare filenames`() {
        val existingDirs = setOf("scripts", "scripts/ui", "scenes", "assets")

        val emptySuggestions = OfflineSmartTools.suggestPathCompletions("", existingDirs)
        assertTrue(emptySuggestions.contains("scripts/"))
        assertTrue(emptySuggestions.contains("scenes/"))
        assertTrue(emptySuggestions.contains("assets/"))
        assertTrue(emptySuggestions.contains("autoloads/"))
        assertTrue(emptySuggestions.contains("episodes/"))

        val bareMatch = OfflineSmartTools.suggestPathCompletions("ui_tokens.gd", existingDirs)
        assertEquals("scripts/ui/ui_tokens.gd", bareMatch.first())
    }

    @Test
    fun `fuzzy file search matches path segments camelCase underscores and acronyms`() {
        val files = listOf(
            ProjectFileNode("1", "ui_tokens.gd", "scripts/ui/ui_tokens.gd", false),
            ProjectFileNode("2", "PlayerMovement.gd", "scripts/player/PlayerMovement.gd", false),
            ProjectFileNode("3", "main.tscn", "scenes/main.tscn", false),
            ProjectFileNode("4", "settings.json", "data/settings.json", false),
        )

        val underscoreHit = OfflineSmartTools.fuzzySearchFiles(files, "uitok")
        assertEquals("scripts/ui/ui_tokens.gd", underscoreHit.first().node.relativePath)

        val camelHit = OfflineSmartTools.fuzzySearchFiles(files, "player move")
        assertEquals("scripts/player/PlayerMovement.gd", camelHit.first().node.relativePath)

        val segmentHit = OfflineSmartTools.fuzzySearchFiles(files, "scenes/main")
        assertEquals("scenes/main.tscn", segmentHit.first().node.relativePath)
    }

    @Test
    fun `project wide text search groups matches by file supports regex and skips junk`() {
        val ctx = appContext()
        val root = File(ctx.cacheDir, "proj_search_${System.nanoTime()}").apply { mkdirs() }
        try {
            File(root, "scripts").mkdirs()
            File(root, "scripts/player.gd").writeText("extends Node2D\nvar health = 100\nfunc damage():\n    health -= 10\n")
            File(root, "data").mkdirs()
            File(root, "data/config.json").writeText("{\"health\": 100}\n")
            File(root, "project.godot").writeText("config_version=5\nconfig/name=\"Demo\"\n")
            File(root, "node_modules").mkdirs()
            File(root, "node_modules/bad.gd").writeText("var health = 999\n")

            val (literalGroups, litErr) = OfflineSmartTools.searchProjectFiles(root, "health")
            assertNull(litErr)
            assertEquals(2, literalGroups.size)
            val playerGroup = literalGroups.first { it.relativePath == "scripts/player.gd" }
            assertEquals(listOf(2, 4), playerGroup.matches.map { it.lineNumber })

            val (regexGroups, rxErr) = OfflineSmartTools.searchProjectFiles(root, """\b1\d{2}\b""", useRegex = true)
            assertNull(rxErr)
            assertEquals(2, regexGroups.size)

            val (badGroups, badErr) = OfflineSmartTools.searchProjectFiles(root, "[unclosed", useRegex = true)
            assertTrue(badGroups.isEmpty())
            assertNotNull(badErr)
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun `lightweight GDScript diagnostics flag empty files missing extends and unmatched brackets`() {
        val empty = OfflineSmartTools.analyzeGdScript("   \n  ")
        assertEquals(1, empty.size)
        assertEquals(DiagnosticSeverity.WARNING, empty.first().severity)
        assertTrue(empty.first().message.contains("Empty"))

        val missingExtends = OfflineSmartTools.analyzeGdScript("var x = 1\nfunc foo():\n    pass\n")
        assertTrue(missingExtends.any { it.message.contains("extends") })

        val unmatched = OfflineSmartTools.analyzeGdScript(
            """
                extends Node
                var s = "ignored ( bracket" # comment [ ignored
                func test():
                    var a = [1, 2
            """.trimIndent(),
        )
        assertEquals(1, unmatched.size)
        assertEquals(4, unmatched.first().lineNumber)
        assertTrue(unmatched.first().message.contains("'['"))

        val valid = OfflineSmartTools.analyzeGdScript("extends Node\n\nfunc _ready():\n    print(\"ok\")\n")
        assertTrue(valid.isEmpty())
    }
}
