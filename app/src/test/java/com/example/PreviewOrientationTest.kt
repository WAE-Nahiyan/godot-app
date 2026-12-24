package com.example

import android.content.Context
import android.content.pm.ActivityInfo
import androidx.test.core.app.ApplicationProvider
import com.example.data.EditorPreferences
import com.example.data.PreferencesStore
import com.example.data.PreviewOrientationMode
import com.example.godot.GodotPreviewActivity
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class PreviewOrientationTest {

    @Test
    fun `default preference is portrait and unknown id falls back to portrait`() {
        assertEquals(PreviewOrientationMode.PORTRAIT, EditorPreferences().previewOrientation)
        assertEquals(PreviewOrientationMode.PORTRAIT, PreviewOrientationMode.fromId(null))
        assertEquals(PreviewOrientationMode.PORTRAIT, PreviewOrientationMode.fromId("invalid_mode"))
        assertEquals(PreviewOrientationMode.FOLLOW_PROJECT, PreviewOrientationMode.fromId("follow_project"))
        assertEquals(PreviewOrientationMode.AUTO_ROTATE, PreviewOrientationMode.fromId("auto_rotate"))
    }

    @Test
    fun `portrait mode ignores landscape project godot and runtime landscape requests`() {
        val landscapeProject = """
            [display]
            window/handheld/orientation="landscape"
        """.trimIndent()
        val numericLandscapeProject = """
            [display]
            window/handheld/orientation=0
        """.trimIndent()

        assertEquals(
            ActivityInfo.SCREEN_ORIENTATION_PORTRAIT,
            GodotPreviewActivity.resolveRequestedOrientation(
                mode = PreviewOrientationMode.PORTRAIT,
                projectGodotContent = landscapeProject,
                requestedByRuntime = ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE,
            ),
        )
        assertEquals(
            ActivityInfo.SCREEN_ORIENTATION_PORTRAIT,
            GodotPreviewActivity.resolveRequestedOrientation(
                mode = PreviewOrientationMode.PORTRAIT,
                projectGodotContent = numericLandscapeProject,
                requestedByRuntime = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE,
            ),
        )
    }

    @Test
    fun `follow project parses godot orientation keys and falls back to portrait`() {
        val landscapeStr = "display/window/handheld/orientation=\"landscape\""
        val sectionLandscapeNum = "[display]\n\nwindow/handheld/orientation=0"
        val portraitNum = "display/window/handheld/orientation=1"
        val legacySensor = "screen/handheld/orientation=6"

        assertEquals(ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE, GodotPreviewActivity.parseProjectOrientation(landscapeStr))
        assertEquals(ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE, GodotPreviewActivity.parseProjectOrientation(sectionLandscapeNum))
        assertEquals(ActivityInfo.SCREEN_ORIENTATION_PORTRAIT, GodotPreviewActivity.parseProjectOrientation(portraitNum))
        assertEquals(ActivityInfo.SCREEN_ORIENTATION_FULL_SENSOR, GodotPreviewActivity.parseProjectOrientation(legacySensor))

        assertEquals(
            ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE,
            GodotPreviewActivity.resolveRequestedOrientation(
                mode = PreviewOrientationMode.FOLLOW_PROJECT,
                projectGodotContent = landscapeStr,
            ),
        )
        assertEquals(
            ActivityInfo.SCREEN_ORIENTATION_REVERSE_LANDSCAPE,
            GodotPreviewActivity.resolveRequestedOrientation(
                mode = PreviewOrientationMode.FOLLOW_PROJECT,
                projectGodotContent = landscapeStr,
                requestedByRuntime = ActivityInfo.SCREEN_ORIENTATION_REVERSE_LANDSCAPE,
            ),
        )
        assertEquals(
            ActivityInfo.SCREEN_ORIENTATION_PORTRAIT,
            GodotPreviewActivity.resolveRequestedOrientation(
                mode = PreviewOrientationMode.FOLLOW_PROJECT,
                projectGodotContent = null,
            ),
        )
    }

    @Test
    fun `auto rotate mode always allows full sensor rotation`() {
        assertEquals(
            ActivityInfo.SCREEN_ORIENTATION_FULL_SENSOR,
            GodotPreviewActivity.resolveRequestedOrientation(
                mode = PreviewOrientationMode.AUTO_ROTATE,
                projectGodotContent = "display/window/handheld/orientation=1",
                requestedByRuntime = ActivityInfo.SCREEN_ORIENTATION_PORTRAIT,
            ),
        )
    }

    @Test
    fun `preferences store persists preview orientation mode`() = runTest {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val store = PreferencesStore(ctx)

        store.setPreviewOrientation(PreviewOrientationMode.FOLLOW_PROJECT)
        assertEquals(PreviewOrientationMode.FOLLOW_PROJECT, store.preferencesFlow.first().previewOrientation)

        store.setPreviewOrientation(PreviewOrientationMode.AUTO_ROTATE)
        assertEquals(PreviewOrientationMode.AUTO_ROTATE, store.preferencesFlow.first().previewOrientation)

        store.setPreviewOrientation(PreviewOrientationMode.PORTRAIT)
        assertEquals(PreviewOrientationMode.PORTRAIT, store.preferencesFlow.first().previewOrientation)
    }

    @Test
    fun `manifest declares portrait for main and preview activities without landscape`() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val pm = ctx.packageManager
        val previewInfo = pm.getActivityInfo(
            android.content.ComponentName(ctx.packageName, GodotPreviewActivity::class.java.name),
            0,
        )
        val mainInfo = pm.getActivityInfo(
            android.content.ComponentName(ctx.packageName, MainActivity::class.java.name),
            0,
        )
        assertEquals(ActivityInfo.SCREEN_ORIENTATION_PORTRAIT, previewInfo.screenOrientation)
        assertEquals(ActivityInfo.SCREEN_ORIENTATION_PORTRAIT, mainInfo.screenOrientation)
        assertNotEquals(ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE, previewInfo.screenOrientation)
    }
}
