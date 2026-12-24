package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.data.ProjectRepository
import com.example.data.ProjectSummary
import com.example.godot.GodotPckPacker
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ProjectRootDetectionTest {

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

    private fun readPckEntryPaths(pckFile: File): Set<String> {
        val bytes = pckFile.readBytes()
        val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        assertEquals(GodotPckPacker.PCK_MAGIC, buf.int)
        assertEquals(GodotPckPacker.PCK_FORMAT_VERSION, buf.int)
        buf.position(96)
        val count = buf.int
        val paths = linkedSetOf<String>()
        repeat(count) {
            val pathLen = buf.int
            val pathBytes = ByteArray(pathLen)
            buf.get(pathBytes)
            paths.add(String(pathBytes, Charsets.UTF_8).trimEnd('\u0000'))
            buf.position(buf.position() + 36) // offset(8) + size(8) + md5(16) + flags(4)
        }
        return paths
    }

    private fun sampleProjectGodot(name: String = "NIGHTWIRE"): ByteArray =
        """
            config_version=5
            [application]
            config/name="$name"
            run/main_scene="res://main.tscn"
            config/features=PackedStringArray("4.4", "GL Compatibility")
        """.trimIndent().toByteArray(Charsets.UTF_8)

    @Test
    fun `nested GitHub wrapper zip auto-detects NIGHTWIRE root scans tree packs pck and exports from NIGHTWIRE`() = runTest {
        val ctx = appContext()
        val repo = ProjectRepository(ctx)
        val zipFile = File(ctx.cacheDir, "nightwire_repo.zip")
        val pckFile = File(ctx.cacheDir, "nightwire_test.pck")
        var importedPath: String? = null
        var exportedZip: File? = null
        try {
            buildZip(
                zipFile,
                linkedMapOf(
                    "repo-main/.github/workflows/android-build.yml" to "name: build\n".toByteArray(),
                    "repo-main/NIGHTWIRE/project.godot" to sampleProjectGodot("NIGHTWIRE"),
                    "repo-main/NIGHTWIRE/main.tscn" to "[gd_scene format=3]\n".toByteArray(),
                    "repo-main/NIGHTWIRE/scripts/main.gd" to "extends Node\n".toByteArray(),
                    "repo-main/NIGHTWIRE/assets/icon.svg" to "<svg/>".toByteArray(),
                ),
            )

            val imported = repo.importFromZipFile(zipFile, "repo-main.zip").getOrThrow()
            importedPath = imported.path

            assertTrue("hasProjectGodot must be true after auto-detect", imported.hasProjectGodot)
            assertEquals("NIGHTWIRE", imported.resolvedRootRelativePath)
            assertEquals("NIGHTWIRE", imported.detectedRootName)
            assertTrue("No multi-root ambiguity", imported.candidateProjectRoots.isEmpty())
            assertTrue("Resolved path must point to NIGHTWIRE/", imported.path.endsWith("/NIGHTWIRE"))

            val topLevelNames = imported.files.map { it.name }.toSet()
            assertTrue(topLevelNames.contains("project.godot"))
            assertTrue(topLevelNames.contains("scripts"))
            assertTrue(topLevelNames.contains("assets"))
            assertFalse("Wrapper sibling .github must not pollute project tree", topLevelNames.contains(".github"))

            // Persisted across fresh ProjectRepository instance and listProjects()
            val freshRepo = ProjectRepository(ctx)
            val listed = freshRepo.listProjects().first { it.name == imported.name }
            assertEquals(imported.path, listed.path)
            assertEquals("NIGHTWIRE", listed.rootRelativePath)
            assertTrue(listed.hasProjectGodot)

            val reopened = freshRepo.openProject(File(repo.projectsRootDir, imported.name).absolutePath).getOrThrow()
            assertEquals(imported.path, reopened.path)
            assertTrue(reopened.hasProjectGodot)
            assertEquals("NIGHTWIRE", reopened.resolvedRootRelativePath)

            // PCK packer packs directly from NIGHTWIRE/
            val packResult = GodotPckPacker.packProjectDirectory(File(imported.path), pckFile)
            assertTrue(packResult.fileCount >= 4)
            val pckPaths = readPckEntryPaths(pckFile)
            assertTrue(pckPaths.contains("project.godot"))
            assertTrue(pckPaths.contains("scripts/main.gd"))
            assertTrue(pckPaths.contains("assets/icon.svg"))
            assertFalse(pckPaths.any { it.startsWith("NIGHTWIRE/") || it.startsWith(".github/") })

            // Export ZIP zips directly from NIGHTWIRE/
            exportedZip = freshRepo.exportProjectZip(
                ProjectSummary(listed.name, listed.path, listed.lastModifiedMillis, true, listed.engineVersion, listed.rootRelativePath),
            ).getOrThrow()
            ZipFile(exportedZip).use { zf ->
                val zipNames = zf.entries().asSequence().map { it.name }.toSet()
                assertTrue(zipNames.contains("project.godot"))
                assertTrue(zipNames.contains("scripts/main.gd"))
                assertFalse(zipNames.any { it.startsWith("NIGHTWIRE/") || it.startsWith(".github/") })
            }

            // Delete removes entire container including .github wrapper sibling
            val containerDir = File(repo.projectsRootDir, imported.name)
            freshRepo.deleteProject(listed.path).getOrThrow()
            assertFalse("Container directory must be deleted", containerDir.exists())
        } finally {
            zipFile.delete()
            pckFile.delete()
            exportedZip?.delete()
            importedPath?.let { runCatching { repo.deleteProject(it) } }
        }
    }

    @Test
    fun `top-level project godot keeps root at top level without regression`() = runTest {
        val ctx = appContext()
        val repo = ProjectRepository(ctx)
        val zipFile = File(ctx.cacheDir, "top_level.zip")
        var importedPath: String? = null
        try {
            buildZip(
                zipFile,
                linkedMapOf(
                    "project.godot" to sampleProjectGodot("TopLevel"),
                    "main.tscn" to "[gd_scene format=3]\n".toByteArray(),
                    "scripts/main.gd" to "extends Node\n".toByteArray(),
                ),
            )
            val imported = repo.importFromZipFile(zipFile, "TopLevel.zip").getOrThrow()
            importedPath = imported.path
            assertTrue(imported.hasProjectGodot)
            assertNull(imported.resolvedRootRelativePath)
            assertNull(imported.detectedRootName)
            assertTrue(imported.candidateProjectRoots.isEmpty())
            assertEquals(File(repo.projectsRootDir, "TopLevel").canonicalPath, File(imported.path).canonicalPath)
            assertTrue(File(imported.path, "project.godot").isFile)
        } finally {
            zipFile.delete()
            importedPath?.let { runCatching { repo.deleteProject(it) } }
        }
    }

    @Test
    fun `zip with no project godot preserves warning behavior`() = runTest {
        val ctx = appContext()
        val repo = ProjectRepository(ctx)
        val zipFile = File(ctx.cacheDir, "empty_repo.zip")
        var importedPath: String? = null
        try {
            buildZip(
                zipFile,
                linkedMapOf(
                    "repo-main/README.md" to "# Empty\n".toByteArray(),
                    "repo-main/docs/guide.md" to "hello\n".toByteArray(),
                    "repo-main/node_modules/fake/project.godot" to sampleProjectGodot("Ignored"),
                    "repo-main/build/project.godot" to sampleProjectGodot("Ignored"),
                    "repo-main/dist/project.godot" to sampleProjectGodot("Ignored"),
                    "repo-main/.godot/project.godot" to sampleProjectGodot("Ignored"),
                    "repo-main/a/b/c/d/project.godot" to sampleProjectGodot("TooDeep"),
                ),
            )
            val imported = repo.importFromZipFile(zipFile, "EmptyRepo.zip").getOrThrow()
            importedPath = imported.path
            assertFalse("No valid project.godot should be detected", imported.hasProjectGodot)
            assertNull(imported.resolvedRootRelativePath)
            assertTrue(imported.candidateProjectRoots.isEmpty())
        } finally {
            zipFile.delete()
            importedPath?.let { runCatching { repo.deleteProject(it) } }
        }
    }

    @Test
    fun `zip with two projects returns both candidates and persists user selection`() = runTest {
        val ctx = appContext()
        val repo = ProjectRepository(ctx)
        val zipFile = File(ctx.cacheDir, "multi_proj.zip")
        var importedPath: String? = null
        try {
            buildZip(
                zipFile,
                linkedMapOf(
                    "monorepo/.github/workflows/ci.yml" to "name: ci\n".toByteArray(),
                    "monorepo/AlphaGame/project.godot" to sampleProjectGodot("AlphaGame"),
                    "monorepo/AlphaGame/scripts/alpha.gd" to "extends Node\n".toByteArray(),
                    "monorepo/BetaGame/project.godot" to sampleProjectGodot("BetaGame"),
                    "monorepo/BetaGame/scripts/beta.gd" to "extends Node\n".toByteArray(),
                ),
            )
            val imported = repo.importFromZipFile(zipFile, "MonoRepo.zip").getOrThrow()
            importedPath = imported.path
            assertFalse("Should not auto-pick when multiple projects exist", imported.hasProjectGodot)
            assertEquals(listOf("AlphaGame", "BetaGame"), imported.candidateProjectRoots)

            val selected = repo.setProjectRoot(imported.path, "BetaGame").getOrThrow()
            assertTrue(selected.hasProjectGodot)
            assertEquals("BetaGame", selected.resolvedRootRelativePath)
            assertTrue(selected.path.endsWith("/BetaGame"))
            assertTrue(selected.files.any { it.name == "project.godot" })
            assertTrue(selected.files.any { it.name == "scripts" })

            val listed = repo.listProjects().first { it.name == imported.name }
            assertEquals(selected.path, listed.path)
            assertEquals("BetaGame", listed.rootRelativePath)
            assertTrue(listed.hasProjectGodot)
        } finally {
            zipFile.delete()
            importedPath?.let { runCatching { repo.deleteProject(it) } }
        }
    }

    @Test
    fun `sole nested wrapper chain is flattened cleanly into container root`() = runTest {
        val ctx = appContext()
        val repo = ProjectRepository(ctx)
        val zipFile = File(ctx.cacheDir, "sole_nested.zip")
        var importedPath: String? = null
        try {
            buildZip(
                zipFile,
                linkedMapOf(
                    "outer/NIGHTWIRE/project.godot" to sampleProjectGodot("NIGHTWIRE"),
                    "outer/NIGHTWIRE/scripts/main.gd" to "extends Node\n".toByteArray(),
                ),
            )
            val imported = repo.importFromZipFile(zipFile, "SoleNested.zip").getOrThrow()
            importedPath = imported.path
            assertTrue(imported.hasProjectGodot)
            assertNull("Sole wrapper should be flattened into container root", imported.resolvedRootRelativePath)
            assertEquals("NIGHTWIRE", imported.detectedRootName)
            assertTrue(File(imported.path, "project.godot").isFile)
            assertTrue(File(imported.path, "scripts/main.gd").isFile)
            assertFalse(File(imported.path, "NIGHTWIRE").exists())
        } finally {
            zipFile.delete()
            importedPath?.let { runCatching { repo.deleteProject(it) } }
        }
    }
}
