package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.data.EntryAlreadyExistsException
import com.example.data.ProjectRepository
import com.example.data.ProjectTemplate
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class PathCreationTest {

    private fun appContext(): Context = ApplicationProvider.getApplicationContext()

    @Test
    fun `creating nested file path auto-creates all parent directories and applies default content`() = runTest {
        val repo = ProjectRepository(appContext())
        val proj = repo.createNewProject("NestedFileTest", ProjectTemplate.EMPTY).getOrThrow()
        try {
            val gdNode = repo.createFileAtPath(proj, "", "scripts/ui/ui_styles.gd").getOrThrow()
            assertEquals("scripts/ui/ui_styles.gd", gdNode.relativePath)
            assertEquals("ui_styles.gd", gdNode.name)
            assertFalse(gdNode.isDirectory)

            val gdFile = File(proj.path, "scripts/ui/ui_styles.gd")
            assertTrue("Nested file must exist", gdFile.exists())
            assertTrue("Missing parent dirs must exist", File(proj.path, "scripts/ui").isDirectory)
            assertEquals("extends Node\n", gdFile.readText(Charsets.UTF_8))

            val tscnFile = File(
                repo.createFileAtPath(proj, "", "scenes/levels/intro.tscn").getOrThrow().id,
            )
            assertTrue(tscnFile.readText(Charsets.UTF_8).startsWith("[gd_scene format=3]"))

            val jsonFile = File(
                repo.createFileAtPath(proj, "", "data/config/settings.json").getOrThrow().id,
            )
            assertEquals("{}", jsonFile.readText(Charsets.UTF_8))

            val tresFile = File(
                repo.createFileAtPath(proj, "", "resources/themes/main.tres").getOrThrow().id,
            )
            assertTrue(tresFile.readText(Charsets.UTF_8).startsWith("[gd_resource type=\"Resource\" format=3]"))
        } finally {
            repo.deleteProject(proj.path)
        }
    }

    @Test
    fun `normalization handles whitespace backslashes duplicate slashes and trailing slash`() = runTest {
        assertEquals(
            "scripts/ui/ui_styles.gd",
            ProjectRepository.normalizeAndValidateRelativePath("  scripts\\ui//ui_styles.gd/  "),
        )
        assertEquals(
            "assets/sprites",
            ProjectRepository.normalizeAndValidateRelativePath("assets\\\\sprites///"),
        )
        assertEquals(
            "scripts/ui/theme.tres",
            ProjectRepository.resolveRelativeProjectPath("scripts", "ui//theme.tres"),
        )

        val repo = ProjectRepository(appContext())
        val proj = repo.createNewProject("NormalizeTest", ProjectTemplate.EMPTY).getOrThrow()
        try {
            val created = repo.createFileAtPath(proj, "", "  scripts\\ui//panel.gd  ").getOrThrow()
            assertEquals("scripts/ui/panel.gd", created.relativePath)
            assertTrue(File(proj.path, "scripts/ui/panel.gd").exists())
        } finally {
            repo.deleteProject(proj.path)
        }
    }

    @Test
    fun `path traversal and absolute paths are strictly rejected`() = runTest {
        val unsafe = listOf(
            "../evil.gd",
            "scripts/../../evil.gd",
            "..\\evil.gd",
            "/abs/path.gd",
            "\\abs\\path.gd",
            "C:/evil.gd",
            "C:\\Windows\\System32\\evil.gd",
            "./local.gd",
            "scripts/./main.gd",
            "bad\u0000name.gd",
        )
        for (path in unsafe) {
            assertTrue(
                "normalizeAndValidateRelativePath should reject '$path'",
                runCatching { ProjectRepository.normalizeAndValidateRelativePath(path) }.isFailure,
            )
        }

        val repo = ProjectRepository(appContext())
        val proj = repo.createNewProject("TraversalTest", ProjectTemplate.EMPTY).getOrThrow()
        try {
            for (path in unsafe) {
                assertTrue(
                    "createFileAtPath should reject '$path'",
                    repo.createFileAtPath(proj, "", path).isFailure,
                )
                assertTrue(
                    "createFolderAtPath should reject '$path'",
                    repo.createFolderAtPath(proj, "", path).isFailure,
                )
            }
            assertTrue(
                "Escaping parentRelativePath must be rejected",
                repo.createFileAtPath(proj, "../../", "escaped.gd").isFailure,
            )
        } finally {
            repo.deleteProject(proj.path)
        }
    }

    @Test
    fun `existing file is never overwritten and returns EntryAlreadyExistsException`() = runTest {
        val repo = ProjectRepository(appContext())
        val proj = repo.createNewProject("ConflictTest", ProjectTemplate.EMPTY).getOrThrow()
        try {
            val file = File(proj.path, "scripts/existing.gd")
            file.parentFile?.mkdirs()
            val original = "extends Node2D\n# keep me\n"
            file.writeText(original, Charsets.UTF_8)

            val result = repo.createFileAtPath(proj, "", "scripts/existing.gd", "extends Node\n")
            assertTrue("Creating over an existing file must fail", result.isFailure)
            assertTrue(
                "Failure should be EntryAlreadyExistsException",
                result.exceptionOrNull() is EntryAlreadyExistsException,
            )
            assertEquals("Existing file contents must stay intact", original, file.readText(Charsets.UTF_8))
        } finally {
            repo.deleteProject(proj.path)
        }
    }

    @Test
    fun `folder path creation creates nested dirs and warns when already existing`() = runTest {
        val repo = ProjectRepository(appContext())
        val proj = repo.createNewProject("FolderPathTest", ProjectTemplate.EMPTY).getOrThrow()
        try {
            val folder = repo.createFolderAtPath(proj, "", "assets/ui/icons").getOrThrow()
            assertEquals("assets/ui/icons", folder.relativePath)
            assertEquals("icons", folder.name)
            assertTrue(folder.isDirectory)
            assertTrue(File(proj.path, "assets/ui/icons").isDirectory)

            val duplicate = repo.createFolderAtPath(proj, "", "assets/ui/icons")
            assertTrue("Duplicate folder creation should return warning failure", duplicate.isFailure)
            assertTrue(duplicate.exceptionOrNull() is EntryAlreadyExistsException)
        } finally {
            repo.deleteProject(proj.path)
        }
    }

    @Test
    fun `empty and invalid paths are rejected with a clear error message`() = runTest {
        val invalid = listOf("", "   ", "///", "scripts/ /file.gd")
        for (path in invalid) {
            val result = runCatching { ProjectRepository.normalizeAndValidateRelativePath(path) }
            assertTrue("Should reject '$path'", result.isFailure)
            val msg = result.exceptionOrNull()?.message.orEmpty()
            assertTrue("Error message must be non-empty and clear for '$path': '$msg'", msg.isNotBlank())
        }

        val repo = ProjectRepository(appContext())
        val proj = repo.createNewProject("EmptyPathTest", ProjectTemplate.EMPTY).getOrThrow()
        try {
            for (path in invalid) {
                assertTrue(repo.createFileAtPath(proj, "", path).isFailure)
                assertTrue(repo.createFolderAtPath(proj, "", path).isFailure)
            }
        } finally {
            repo.deleteProject(proj.path)
        }
    }
}
