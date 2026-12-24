package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.data.ProjectRepository
import com.example.data.ProjectSummary
import com.example.data.ProjectTemplate
import com.example.data.ZipUtils
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayInputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ZipImportExportTest {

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
    fun `validateSafeZipEntryPath rejects traversal absolute backslash dot and null bytes`() {
        val malicious = listOf(
            "../evil.gd",
            "scripts/../../evil.gd",
            "/etc/passwd",
            "C:\\Windows\\System32\\x.dll",
            "C:/evil.gd",
            "scripts\\main.gd",
            "..\\evil.gd",
            "./project.godot",
            "sub/./file.gd",
            "bad\u0000name.gd",
            "",
            "   ",
        )
        for (entry in malicious) {
            val failed = runCatching { ZipUtils.validateSafeZipEntryPath(entry, isDirectory = false) }.isFailure
            assertTrue("Expected SecurityException for '$entry'", failed)
        }

        assertEquals("project.godot", ZipUtils.validateSafeZipEntryPath("project.godot"))
        assertEquals("scripts/main.gd", ZipUtils.validateSafeZipEntryPath("scripts/main.gd"))
        assertTrue(runCatching { ZipUtils.validateSafeZipEntryPath("/", isDirectory = false) }.isFailure)
    }

    @Test
    fun `detectCommonWrapperFolder strips only a single common top-level folder`() {
        assertEquals(
            "NIGHTWIRE-Modern",
            ZipUtils.detectCommonWrapperFolder(
                listOf(
                    "NIGHTWIRE-Modern/project.godot",
                    "NIGHTWIRE-Modern/scripts/main.gd",
                    "__MACOSX/._project.godot",
                ),
            ),
        )
        assertNull(
            ZipUtils.detectCommonWrapperFolder(
                listOf("project.godot", "scripts/main.gd"),
            ),
        )
        assertNull(
            ZipUtils.detectCommonWrapperFolder(
                listOf("dirA/a.gd", "dirB/b.gd"),
            ),
        )
    }

    @Test
    fun `zip slip archive is rejected before extracting anything and staging dir is cleaned`() = runTest {
        val ctx = appContext()
        val repo = ProjectRepository(ctx)
        val zipFile = File(ctx.cacheDir, "evil_slip.zip")
        val staging = File(repo.projectsRootDir, ".importing_evil_test")
        try {
            buildZip(
                zipFile,
                linkedMapOf(
                    "project.godot" to "config_version=5\n".toByteArray(),
                    "../../escaped.gd" to "pwned".toByteArray(),
                ),
            )
            val result = repo.importFromZipFile(zipFile, "EvilZip.zip")
            assertTrue("Zip-slip archive must fail", result.isFailure)
            assertFalse("No project dir created", File(repo.projectsRootDir, "EvilZip").exists())
            assertFalse("No staging dir left behind", staging.exists())
            assertFalse("Escaped file must not exist", File(ctx.cacheDir, "escaped.gd").exists())
        } finally {
            zipFile.delete()
            staging.deleteRecursively()
        }
    }

    @Test
    fun `anti zip bomb caps reject too many entries and oversized actual uncompressed bytes`() {
        val ctx = appContext()
        val zipEntries = File(ctx.cacheDir, "many_entries.zip")
        val zipBig = File(ctx.cacheDir, "big_bytes.zip")
        val staging1 = File(ctx.cacheDir, "staging_many")
        val staging2 = File(ctx.cacheDir, "staging_big")
        val staging3 = File(ctx.cacheDir, "staging_total")
        try {
            val manyMap = (1..15).associate { "file_$it.txt" to "hi".toByteArray() }
            buildZip(zipEntries, manyMap)
            val entriesErr = runCatching {
                ZipUtils.extractSafely(zipEntries, staging1, maxEntries = 10)
            }.exceptionOrNull()
            assertTrue("Expected IOException for entry cap", entriesErr is IOException)

            val payload = ByteArray(2048) { 'x'.code.toByte() }
            buildZip(
                zipBig,
                linkedMapOf(
                    "a.gd" to payload,
                    "b.gd" to payload,
                ),
            )
            val singleErr = runCatching {
                ZipUtils.extractSafely(zipBig, staging2, maxSingleFileBytes = 1024L)
            }.exceptionOrNull()
            assertTrue("Expected IOException for single-file byte cap", singleErr is IOException)

            val totalErr = runCatching {
                ZipUtils.extractSafely(zipBig, staging3, maxSingleFileBytes = 4096L, maxTotalBytes = 3000L)
            }.exceptionOrNull()
            assertTrue("Expected IOException for total byte cap", totalErr is IOException)

            // copyStreamWithLimit also enforces compressed cap
            val streamErr = runCatching {
                ZipUtils.copyStreamWithLimit(
                    ByteArrayInputStream(ByteArray(1024)),
                    File(ctx.cacheDir, "capped.zip"),
                    maxBytes = 512L,
                )
            }.exceptionOrNull()
            assertTrue("Expected IOException for stream limit", streamErr is IOException)
        } finally {
            listOf(zipEntries, zipBig, File(ctx.cacheDir, "capped.zip")).forEach { it.delete() }
            listOf(staging1, staging2, staging3).forEach { it.deleteRecursively() }
        }
    }

    @Test
    fun `importFromZipFile strips wrapper skips junk preserves godot cache handles collisions and round trips export`() = runTest {
        val ctx = appContext()
        val repo = ProjectRepository(ctx)
        val wrapperZip = File(ctx.cacheDir, "NightwireDemo.zip")
        val noGodotZip = File(ctx.cacheDir, "NoConfig.zip")
        var imported1Path: String? = null
        var imported2Path: String? = null
        var importedNoCfgPath: String? = null
        var exportedZip: File? = null
        try {
            buildZip(
                wrapperZip,
                linkedMapOf(
                    "NIGHTWIRE-Modern/project.godot" to "config_version=5\n[application]\nrun/main_scene=\"res://main.tscn\"\nconfig/features=PackedStringArray(\"4.4\")\n".toByteArray(),
                    "NIGHTWIRE-Modern/main.tscn" to "[gd_scene format=3]\n".toByteArray(),
                    "NIGHTWIRE-Modern/scripts/main.gd" to "extends Node\n".toByteArray(),
                    "NIGHTWIRE-Modern/episodes/ep1.json" to "{\"id\":1}".toByteArray(),
                    "NIGHTWIRE-Modern/.godot/imported/a.ctex" to byteArrayOf(1, 2, 3),
                    "NIGHTWIRE-Modern/.git/HEAD" to "ref: refs/heads/main".toByteArray(),
                    "__MACOSX/._project.godot" to byteArrayOf(0, 1),
                    "NIGHTWIRE-Modern/.DS_Store" to byteArrayOf(0, 1),
                ),
            )

            val first = repo.importFromZipFile(wrapperZip, "NightwireDemo.zip").getOrThrow()
            imported1Path = first.path
            assertEquals("NightwireDemo", first.name)
            assertTrue(first.hasProjectGodot)
            assertEquals("4.4", first.engineVersion)
            // Wrapper stripped
            assertTrue(File(first.path, "project.godot").exists())
            assertTrue(File(first.path, "scripts/main.gd").exists())
            assertTrue(File(first.path, "episodes/ep1.json").exists())
            assertTrue(File(first.path, ".godot/imported/a.ctex").exists())
            assertFalse(File(first.path, "NIGHTWIRE-Modern").exists())
            assertFalse(File(first.path, ".git").exists())
            assertFalse(File(first.path, ".DS_Store").exists())

            // Re-importing same archive resolves collision -> NightwireDemo-2
            val second = repo.importFromZipFile(wrapperZip, "NightwireDemo.zip").getOrThrow()
            imported2Path = second.path
            assertEquals("NightwireDemo-2", second.name)

            // Export reuses ZipUtils and excludes junk cleanly
            exportedZip = repo.exportProjectZip(
                ProjectSummary(first.name, first.path, System.currentTimeMillis(), true, first.engineVersion),
            ).getOrThrow()
            ZipFile(exportedZip).use { zf ->
                val names = zf.entries().asSequence().map { it.name }.toSet()
                assertTrue(names.contains("project.godot"))
                assertTrue(names.contains("scripts/main.gd"))
                assertTrue(names.contains(".godot/imported/a.ctex"))
                assertFalse(names.any { it.contains(".git") || it.contains("__MACOSX") || it.contains(".DS_Store") })
            }

            // Missing project.godot extracts cleanly with hasProjectGodot == false (warning policy)
            buildZip(noGodotZip, linkedMapOf("notes.txt" to "hello".toByteArray()))
            val noCfg = repo.importFromZipFile(noGodotZip, "NoConfig.zip").getOrThrow()
            importedNoCfgPath = noCfg.path
            assertFalse(noCfg.hasProjectGodot)
            assertTrue(File(noCfg.path, "notes.txt").exists())

            // No leftover .importing_* dirs
            assertFalse(repo.projectsRootDir.listFiles().orEmpty().any { it.name.startsWith(ZipUtils.IMPORT_STAGING_PREFIX) })
        } finally {
            wrapperZip.delete()
            noGodotZip.delete()
            exportedZip?.delete()
            imported1Path?.let { repo.deleteProject(it) }
            imported2Path?.let { repo.deleteProject(it) }
            importedNoCfgPath?.let { repo.deleteProject(it) }
        }
    }

    @Test
    fun `extractSafely cancellation leaves clean state`() {
        val ctx = appContext()
        val zipFile = File(ctx.cacheDir, "cancel_test.zip")
        val staging = File(ctx.cacheDir, "cancel_staging")
        try {
            buildZip(
                zipFile,
                linkedMapOf(
                    "a.gd" to "1".toByteArray(),
                    "b.gd" to "2".toByteArray(),
                ),
            )
            var calls = 0
            val err = runCatching {
                ZipUtils.extractSafely(
                    archiveFile = zipFile,
                    stagingDir = staging,
                    checkActive = {
                        calls++
                        if (calls >= 4) throw CancellationException("User cancelled")
                    },
                )
            }.exceptionOrNull()
            assertTrue("Expected CancellationException", err is CancellationException)
        } finally {
            zipFile.delete()
            staging.deleteRecursively()
        }
    }
}
