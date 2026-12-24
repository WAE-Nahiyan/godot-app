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
            val gdNode = repo.createFileAtPath(proj, "", "scripts/ui/ui_tokens.gd").getOrThrow()
            assertEquals("scripts/ui/ui_tokens.gd", gdNode.relativePath)
            assertEquals("ui_tokens.gd", gdNode.name)
            assertFalse(gdNode.isDirectory)

            val gdTarget = File(proj.path, "scripts/ui/ui_tokens.gd")
            assertTrue("Nested file must exist", gdTarget.exists())
            assertTrue("Target must be a regular file", gdTarget.isFile)
            assertFalse("Target must NOT be a directory", gdTarget.isDirectory)
            assertTrue("Missing parent dirs must exist", File(proj.path, "scripts/ui").isDirectory)
            assertEquals("extends Node\n", gdTarget.readText(Charsets.UTF_8))

            val tscnFile = File(
                repo.createFileAtPath(proj, "", "scenes/levels/intro.tscn").getOrThrow().id,
            )
            assertTrue(tscnFile.isFile && !tscnFile.isDirectory)
            assertTrue(tscnFile.readText(Charsets.UTF_8).startsWith("[gd_scene format=3]"))

            val jsonFile = File(
                repo.createFileAtPath(proj, "", "data/config/settings.json").getOrThrow().id,
            )
            assertTrue(jsonFile.isFile && !jsonFile.isDirectory)
            assertEquals("{}", jsonFile.readText(Charsets.UTF_8))

            val tresFile = File(
                repo.createFileAtPath(proj, "", "resources/themes/main.tres").getOrThrow().id,
            )
            assertTrue(tresFile.isFile && !tresFile.isDirectory)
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
            val panelFile = File(proj.path, "scripts/ui/panel.gd")
            assertTrue("Normalized file must be a regular file", panelFile.isFile && !panelFile.isDirectory)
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
    fun `existing file or directory conflict returns EntryAlreadyExistsException`() = runTest {
        val repo = ProjectRepository(appContext())
        val proj = repo.createNewProject("ConflictTest", ProjectTemplate.EMPTY).getOrThrow()
        try {
            val file = File(proj.path, "scripts/existing.gd")
            file.parentFile?.mkdirs()
            val original = "extends Node2D\n# keep me\n"
            file.writeText(original, Charsets.UTF_8)

            val fileConflict = repo.createFileAtPath(proj, "", "scripts/existing.gd", "extends Node\n")
            assertTrue("Creating over an existing file must fail", fileConflict.isFailure)
            assertTrue(
                "Failure should be EntryAlreadyExistsException",
                fileConflict.exceptionOrNull() is EntryAlreadyExistsException,
            )
            assertEquals("Existing file contents must stay intact", original, file.readText(Charsets.UTF_8))

            val existingDir = File(proj.path, "scripts/ui/screens")
            assertTrue(existingDir.mkdirs())
            val dirConflict = repo.createFileAtPath(proj, "", "scripts/ui/screens")
            assertTrue("Creating a file where a directory already exists must fail", dirConflict.isFailure)
            assertTrue(dirConflict.exceptionOrNull() is EntryAlreadyExistsException)
            assertTrue("Existing directory must remain a directory", existingDir.isDirectory && !existingDir.isFile)
        } finally {
            repo.deleteProject(proj.path)
        }
    }

    @Test
    fun `folder path creation creates nested dirs warns on duplicate and rejects file extensions`() = runTest {
        val repo = ProjectRepository(appContext())
        val proj = repo.createNewProject("FolderPathTest", ProjectTemplate.EMPTY).getOrThrow()
        try {
            val folder = repo.createFolderAtPath(proj, "", "scripts/ui/screens").getOrThrow()
            assertEquals("scripts/ui/screens", folder.relativePath)
            assertEquals("screens", folder.name)
            assertTrue(folder.isDirectory)
            val target = File(proj.path, "scripts/ui/screens")
            assertTrue("Folder target must be a directory", target.isDirectory)
            assertFalse("Folder target must NOT be a file", target.isFile)

            val duplicate = repo.createFolderAtPath(proj, "", "scripts/ui/screens")
            assertTrue("Duplicate folder creation should return warning failure", duplicate.isFailure)
            assertTrue(duplicate.exceptionOrNull() is EntryAlreadyExistsException)

            val fileLikePaths = listOf(
                "scripts/ui/ui_tokens.gd",
                "scenes/main.tscn",
                "data/config.json",
                "icons/logo.svg",
                "audio/theme.ogg",
                "project.godot",
                ".gitignore",
            )
            for (path in fileLikePaths) {
                val rejected = repo.createFolderAtPath(proj, "", path)
                assertTrue("createFolderAtPath must reject file-like path '$path'", rejected.isFailure)
                assertTrue(
                    "Rejection for '$path' should be IllegalArgumentException",
                    rejected.exceptionOrNull() is IllegalArgumentException,
                )
            }
            assertFalse(File(proj.path, "scripts/ui/ui_tokens.gd").exists())
            assertFalse(File(proj.path, "audio/theme.ogg").exists())
        } finally {
            repo.deleteProject(proj.path)
        }
    }

    @Test
    fun `dotfiles and extension classification create files and folders accurately`() = runTest {
        assertTrue(ProjectRepository.isFileSegment(".gitignore"))
        assertTrue(ProjectRepository.isFileSegment(".gdignore"))
        assertTrue(ProjectRepository.isFileSegment(".env.local"))
        assertTrue(ProjectRepository.isFileSegment("ui_tokens.gd"))
        assertTrue(ProjectRepository.isFileSegment("main.tscn"))
        assertTrue(ProjectRepository.isFileSegment("settings.json"))
        assertTrue(ProjectRepository.isFileSegment("logo.svg"))
        assertTrue(ProjectRepository.isFileSegment("bgm.ogg"))
        assertTrue(ProjectRepository.isFileSegment("project.godot"))
        assertFalse(ProjectRepository.isFileSegment("screens"))
        assertFalse(ProjectRepository.isFileSegment("components"))
        assertFalse(ProjectRepository.isFileSegment("trailing."))
        assertFalse(ProjectRepository.isFileSegment("."))
        assertFalse(ProjectRepository.isFileSegment(".."))

        val repo = ProjectRepository(appContext())
        val proj = repo.createNewProject("DotfileAndAutoClassifyTest", ProjectTemplate.EMPTY).getOrThrow()
        try {
            val rootGitignore = repo.createEntryAtPath(proj, "", ".gitignore").getOrThrow()
            assertFalse("Dotfile must be classified as a file", rootGitignore.isDirectory)
            assertEquals(".gitignore", rootGitignore.name)
            val rootGitignoreFile = File(proj.path, ".gitignore")
            assertTrue(rootGitignoreFile.isFile && !rootGitignoreFile.isDirectory)

            val nestedGdignore = repo.createFileAtPath(proj, "", "assets/raw/.gdignore").getOrThrow()
            assertFalse(nestedGdignore.isDirectory)
            val nestedGdignoreFile = File(proj.path, "assets/raw/.gdignore")
            assertTrue(nestedGdignoreFile.isFile && !nestedGdignoreFile.isDirectory)
            assertTrue(File(proj.path, "assets/raw").isDirectory)

            val autoFile = repo.createEntryAtPath(proj, "", "scripts/ui/ui_tokens.gd").getOrThrow()
            assertFalse(autoFile.isDirectory)
            val autoFileTarget = File(proj.path, "scripts/ui/ui_tokens.gd")
            assertTrue(autoFileTarget.isFile && !autoFileTarget.isDirectory)
            assertEquals("extends Node\n", autoFileTarget.readText(Charsets.UTF_8))

            val autoFolder = repo.createEntryAtPath(proj, "", "scripts/ui/screens").getOrThrow()
            assertTrue(autoFolder.isDirectory)
            val autoFolderTarget = File(proj.path, "scripts/ui/screens")
            assertTrue(autoFolderTarget.isDirectory && !autoFolderTarget.isFile)

            val dotfileAsFolder = repo.createFolderAtPath(proj, "", "assets/.gitignore")
            assertTrue("createFolderAtPath must reject dotfile path", dotfileAsFolder.isFailure)
            assertTrue(dotfileAsFolder.exceptionOrNull() is IllegalArgumentException)

            val svgFile = repo.createEntryAtPath(proj, "", "assets/icons/badge.svg").getOrThrow()
            assertFalse(svgFile.isDirectory)
            assertTrue(File(proj.path, "assets/icons/badge.svg").isFile)

            val oggFile = repo.createEntryAtPath(proj, "", "assets/audio/click.ogg").getOrThrow()
            assertFalse(oggFile.isDirectory)
            assertTrue(File(proj.path, "assets/audio/click.ogg").isFile)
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
