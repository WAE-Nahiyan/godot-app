package com.example

import android.content.Context
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import com.example.data.ProjectRepository
import com.example.data.ProjectTemplate
import com.example.godot.GodotRuntimeManager
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.util.zip.ZipFile

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class EditorWorkflowRobolectricTest {

    @get:Rule
    val composeTestRule = createAndroidComposeRule<MainActivity>()

    @Test
    fun `project home displays import and new project pill buttons and opens template dialog`() {
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("import_project_button").assertIsDisplayed()
        composeTestRule.onNodeWithTag("new_project_button").assertIsDisplayed()
        composeTestRule.onNodeWithTag("new_project_button").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("template_empty", useUnmergedTree = true).assertExists()
        composeTestRule.onNodeWithTag("template_scene_2d", useUnmergedTree = true).assertExists()
        composeTestRule.onNodeWithTag("template_control_ui", useUnmergedTree = true).assertExists()
        composeTestRule.onNodeWithTag("confirm_create_project_button", useUnmergedTree = true).assertIsDisplayed()
    }

    @Test
    fun `import project button opens dialog with zip primary and folder secondary options`() {
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("import_project_button").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("import_zip_option", useUnmergedTree = true).assertIsDisplayed()
        composeTestRule.onNodeWithTag("import_folder_option", useUnmergedTree = true).assertIsDisplayed()
    }

    @Test
    fun `full local storage workflow create collision edit save rename duplicate export zip and delete`() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val repo = ProjectRepository(context)

        // Create + collision resolution (-2)
        val first = repo.createNewProject("SpaceDemo", ProjectTemplate.CONTROL_UI).getOrThrow()
        val second = repo.createNewProject("SpaceDemo", ProjectTemplate.EMPTY).getOrThrow()
        assertEquals("SpaceDemo", first.name)
        assertEquals("SpaceDemo-2", second.name)
        assertTrue(File(first.path, "project.godot").exists())
        assertTrue(File(first.path, "icon.svg").exists())
        assertTrue(File(first.path, "main.tscn").exists())
        assertTrue(File(first.path, "scripts/main.gd").exists())

        // Edit .gd & save
        val mainScript = repo.flattenFiles(first.files).first { it.name == "main.gd" }
        val original = repo.readFileText(mainScript.id).getOrThrow()
        assertTrue(original.contains("extends Control"))
        val updated = original + "\n# edited by test\n"
        repo.writeFileText(mainScript.id, updated).getOrThrow()
        assertEquals(updated, repo.readFileText(mainScript.id).getOrThrow())

        // Preview Intent points directly at real filesystem path
        val previewIntent = GodotRuntimeManager.buildPreviewIntent(context, File(first.path), first.name)
        assertEquals(first.path, previewIntent.getStringExtra(GodotRuntimeManager.EXTRA_PROJECT_PATH))

        // List + Rename + Duplicate
        val listed = repo.listProjects()
        assertTrue(listed.any { it.name == "SpaceDemo" })
        val summary = listed.first { it.name == "SpaceDemo" }
        val renamed = repo.renameProject(summary, "SpaceRenamed").getOrThrow()
        assertEquals("SpaceRenamed", renamed.name)

        val duplicated = repo.duplicateProject(renamed).getOrThrow()
        assertEquals("SpaceRenamed-copy", duplicated.name)

        // Export ZIP contains all project files
        val zipFile = repo.exportProjectZip(renamed).getOrThrow()
        assertTrue(zipFile.exists())
        ZipFile(zipFile).use { zip ->
            val names = zip.entries().asSequence().map { it.name }.toSet()
            assertTrue(names.contains("project.godot"))
            assertTrue(names.contains("icon.svg"))
            assertTrue(names.contains("main.tscn"))
            assertTrue(names.contains("scripts/main.gd"))
        }

        // Clean up
        repo.deleteProject(renamed.path).getOrThrow()
        repo.deleteProject(duplicated.path).getOrThrow()
        repo.deleteProject(second.path).getOrThrow()
        assertFalse(File(renamed.path).exists())
    }
}
