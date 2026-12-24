package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.data.ProjectRepository
import com.example.data.ProjectTemplate
import com.example.godot.GodotPckPacker
import com.example.godot.GodotRuntimeManager
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class GodotPckPackerTest {

    @Test
    fun `buildCommandLine prefers main-pack and never returns empty path`() {
        val withPack = GodotRuntimeManager.buildCommandLine(
            projectPath = "/storage/emulated/0/projects/MyGodotGame",
            mainPackPath = "/data/user/0/app/cache/godot_runtime/MyGodotGame.pck",
        )
        assertEquals(
            listOf(
                "--main-pack",
                "/data/user/0/app/cache/godot_runtime/MyGodotGame.pck",
                "--rendering-method",
                "gl_compatibility",
                "--verbose",
            ),
            withPack,
        )

        val fallback = GodotRuntimeManager.buildCommandLine(
            projectPath = "/storage/emulated/0/projects/MyGodotGame",
            mainPackPath = null,
        )
        assertEquals(
            listOf(
                "--path",
                "/storage/emulated/0/projects/MyGodotGame",
                "--rendering-method",
                "gl_compatibility",
                "--verbose",
            ),
            fallback,
        )

        assertTrue(runCatching { GodotRuntimeManager.buildCommandLine("   ", "") }.isFailure)
    }

    @Test
    fun `packProjectDirectory writes valid Godot 4_4_1 PCK v2 binary with matching payloads and MD5`() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val repo = ProjectRepository(context)
        val created = repo.createNewProject("MyGodotGame", ProjectTemplate.SCENE_2D).getOrThrow()
        val projectDir = File(created.path)

        // Add ignored metadata + preserved .godot cache + 0-byte marker
        File(projectDir, ".git").mkdirs()
        File(projectDir, ".git/config").writeText("ignore me")
        File(projectDir, ".DS_Store").writeText("ignore me")
        File(projectDir, ".godot").mkdirs()
        File(projectDir, ".godot/global_script_class_cache.cfg").writeText("list=[]")
        File(projectDir, "empty.gdkeep").writeText("")

        val outPck = GodotRuntimeManager.runtimePackFile(context, created.name)
        val packed = GodotPckPacker.packProjectDirectory(projectDir, outPck)

        assertTrue(outPck.exists())
        assertEquals(6, packed.fileCount) // .godot/..., empty.gdkeep, icon.svg, main.tscn, project.godot, scripts/main.gd
        assertEquals(outPck.length(), packed.totalBytes)

        // Parse back using exact Godot 4.4.1 PackedSourcePCK v2 layout
        RandomAccessFile(outPck, "r").use { raf ->
            val headerBytes = ByteArray(100)
            raf.readFully(headerBytes)
            val header = ByteBuffer.wrap(headerBytes).order(ByteOrder.LITTLE_ENDIAN)

            assertEquals(GodotPckPacker.PCK_MAGIC, header.int)
            assertEquals(2, header.int) // format version
            assertEquals(4, header.int) // major
            assertEquals(4, header.int) // minor
            assertEquals(1, header.int) // patch
            assertEquals(0, header.int) // flags
            val fileBase = header.long
            assertEquals(0L, fileBase % 16L)
            repeat(16) { assertEquals(0, header.int) }
            val fileCount = header.int
            assertEquals(6, fileCount)

            val entries = mutableListOf<ParsedEntry>()
            val lenBuf = ByteArray(4)
            val metaBuf = ByteArray(36) // ofs(8) + size(8) + md5(16) + flags(4)
            repeat(fileCount) {
                raf.readFully(lenBuf)
                val pathLen = ByteBuffer.wrap(lenBuf).order(ByteOrder.LITTLE_ENDIAN).int
                assertEquals(0, pathLen % 4)
                val pathBytes = ByteArray(pathLen)
                raf.readFully(pathBytes)
                val path = pathBytes.toString(Charsets.UTF_8).trimEnd('\u0000')

                raf.readFully(metaBuf)
                val meta = ByteBuffer.wrap(metaBuf).order(ByteOrder.LITTLE_ENDIAN)
                val ofs = meta.long
                val size = meta.long
                val md5 = ByteArray(16)
                meta.get(md5)
                val flags = meta.int
                assertEquals(0L, ofs % 16L)
                assertEquals(0, flags)
                entries.add(ParsedEntry(path, ofs, size, md5))
            }

            assertTrue(raf.filePointer <= fileBase)
            val paths = entries.map { it.path }.toSet()
            assertTrue(paths.contains("project.godot"))
            assertTrue(paths.contains("main.tscn"))
            assertTrue(paths.contains("scripts/main.gd"))
            assertTrue(paths.contains("icon.svg"))
            assertTrue(paths.contains(".godot/global_script_class_cache.cfg"))
            assertTrue(paths.contains("empty.gdkeep"))
            assertFalse(paths.any { it.contains(".git") || it.contains(".DS_Store") })

            for (entry in entries) {
                raf.seek(fileBase + entry.offset)
                val payload = ByteArray(entry.size.toInt())
                raf.readFully(payload)
                val expected = File(projectDir, entry.path).readBytes()
                assertArrayEquals("Payload mismatch for ${entry.path}", expected, payload)
                val actualMd5 = MessageDigest.getInstance("MD5").digest(payload)
                assertArrayEquals("MD5 mismatch for ${entry.path}", entry.md5, actualMd5)
            }
        }
    }

    private data class ParsedEntry(
        val path: String,
        val offset: Long,
        val size: Long,
        val md5: ByteArray,
    )
}
