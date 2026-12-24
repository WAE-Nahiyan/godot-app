package com.example.godot

import com.example.data.ZipUtils
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest

data class PckPackResult(
    val pckFile: File,
    val fileCount: Int,
    val totalBytes: Long,
)

/**
 * Packs a local Godot 4.x project directory into a spec-compliant Godot 4.4.1 PCK v2 archive
 * (`PACK_HEADER_MAGIC = 0x43504447`, `PACK_FORMAT_VERSION = 2`) using streaming I/O.
 *
 * The official `org.godotengine:godot:4.4.1.stable` AAR is a `template_release` build whose
 * default `res://` loader (`FileAccessAndroid`) reads from APK `assets/`. Packing the active
 * project folder into a `.pck` and launching with `--main-pack <absPath>` mounts the project
 * cleanly through `PackedSourcePCK`.
 */
object GodotPckPacker {

    const val PCK_MAGIC = 0x43504447 // "GDPC" (little-endian)
    const val PCK_FORMAT_VERSION = 2
    const val ENGINE_MAJOR = 4
    const val ENGINE_MINOR = 4
    const val ENGINE_PATCH = 1
    const val PACK_FLAGS_NONE = 0

    private const val RESERVED_INT_COUNT = 16
    private const val HEADER_FIXED_BYTES = (6 * 4) + 8 + (RESERVED_INT_COUNT * 4) + 4 // 100 bytes
    private const val DATA_ALIGNMENT = 16L
    private const val PATH_ALIGNMENT = 4
    private const val COPY_BUFFER_BYTES = 64 * 1024

    private data class PackEntry(
        val relativePath: String,
        val pathBytesPadded: ByteArray,
        val sourceFile: File,
        val size: Long,
        val md5: ByteArray,
        val relativeOffset: Long,
    )

    fun packProjectDirectory(
        projectDir: File,
        outputPckFile: File,
        verMajor: Int = ENGINE_MAJOR,
        verMinor: Int = ENGINE_MINOR,
        verPatch: Int = ENGINE_PATCH,
    ): PckPackResult {
        if (!projectDir.exists() || !projectDir.isDirectory) {
            throw IOException("Project directory does not exist: ${projectDir.absolutePath}")
        }
        val projectGodot = File(projectDir, "project.godot")
        if (!projectGodot.exists() || !projectGodot.isFile) {
            throw IOException("Missing project.godot in ${projectDir.absolutePath}")
        }

        val canonicalRoot = projectDir.canonicalFile
        val rootPrefix = canonicalRoot.path.trimEnd(File.separatorChar) + File.separatorChar
        val collectedFiles = mutableListOf<Pair<String, File>>()

        canonicalRoot.walkTopDown()
            .onEnter { dir ->
                if (dir == canonicalRoot) return@onEnter true
                val rel = dir.canonicalFile.path.removePrefix(rootPrefix).replace(File.separatorChar, '/')
                !shouldSkipEntry(rel)
            }
            .forEach { file ->
                if (!file.isFile) return@forEach
                val canonicalFile = file.canonicalFile
                if (!canonicalFile.path.startsWith(rootPrefix)) return@forEach
                val rel = canonicalFile.path.removePrefix(rootPrefix).replace(File.separatorChar, '/')
                if (shouldSkipEntry(rel)) return@forEach
                collectedFiles.add(rel to canonicalFile)
            }

        if (collectedFiles.isEmpty()) {
            throw IOException("Project directory has no packable files.")
        }
        collectedFiles.sortBy { it.first }

        // Pass 1: compute MD5, padded UTF-8 path bytes, and aligned offsets relative to file_base.
        var directoryTableBytes = 0L
        var runningOffset = 0L
        val entries = ArrayList<PackEntry>(collectedFiles.size)

        for ((relPath, file) in collectedFiles) {
            val rawPathBytes = relPath.toByteArray(Charsets.UTF_8)
            val paddedLen = alignUp(rawPathBytes.size.toLong(), PATH_ALIGNMENT.toLong()).toInt()
            val paddedPath = rawPathBytes.copyOf(paddedLen)
            val fileSize = file.length()
            val md5 = computeMd5(file)

            directoryTableBytes += 4L + paddedLen + 8L + 8L + 16L + 4L
            entries.add(
                PackEntry(
                    relativePath = relPath,
                    pathBytesPadded = paddedPath,
                    sourceFile = file,
                    size = fileSize,
                    md5 = md5,
                    relativeOffset = runningOffset,
                ),
            )
            runningOffset = alignUp(runningOffset + fileSize, DATA_ALIGNMENT)
        }

        val headerAndDirBytes = HEADER_FIXED_BYTES.toLong() + directoryTableBytes
        val fileBase = alignUp(headerAndDirBytes, DATA_ALIGNMENT)

        val parentDir = outputPckFile.parentFile
        if (parentDir != null && !parentDir.exists() && !parentDir.mkdirs()) {
            throw IOException("Unable to create runtime pack directory: ${parentDir.absolutePath}")
        }
        // Clear previous temp packs in the same runtime directory (ignore our target until swap).
        val tempFile = File(parentDir ?: outputPckFile.absoluteFile.parentFile, "${outputPckFile.name}.${System.nanoTime()}.tmp")

        try {
            BufferedOutputStream(FileOutputStream(tempFile), COPY_BUFFER_BYTES).use { out ->
                val header = ByteBuffer.allocate(HEADER_FIXED_BYTES).order(ByteOrder.LITTLE_ENDIAN)
                header.putInt(PCK_MAGIC)
                header.putInt(PCK_FORMAT_VERSION)
                header.putInt(verMajor)
                header.putInt(verMinor)
                header.putInt(verPatch)
                header.putInt(PACK_FLAGS_NONE)
                header.putLong(fileBase)
                repeat(RESERVED_INT_COUNT) { header.putInt(0) }
                header.putInt(entries.size)
                out.write(header.array())

                val entryMeta = ByteBuffer.allocate(8 + 8 + 16 + 4).order(ByteOrder.LITTLE_ENDIAN)
                val pathLenBuf = ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN)
                for (entry in entries) {
                    pathLenBuf.clear()
                    pathLenBuf.putInt(entry.pathBytesPadded.size)
                    out.write(pathLenBuf.array())
                    out.write(entry.pathBytesPadded)

                    entryMeta.clear()
                    entryMeta.putLong(entry.relativeOffset)
                    entryMeta.putLong(entry.size)
                    entryMeta.put(entry.md5)
                    entryMeta.putInt(0) // file flags
                    out.write(entryMeta.array())
                }

                // Zero-pad between directory table and fileBase.
                writeZeroPadding(out, fileBase - headerAndDirBytes)

                // Pass 2: stream payloads aligned to DATA_ALIGNMENT.
                val buffer = ByteArray(COPY_BUFFER_BYTES)
                for (entry in entries) {
                    FileInputStream(entry.sourceFile).use { input ->
                        var copied = 0L
                        while (true) {
                            val read = input.read(buffer)
                            if (read <= 0) break
                            out.write(buffer, 0, read)
                            copied += read
                        }
                        if (copied != entry.size) {
                            throw IOException("File changed during packing: ${entry.relativePath}")
                        }
                    }
                    val alignedEnd = alignUp(entry.relativeOffset + entry.size, DATA_ALIGNMENT)
                    val padding = alignedEnd - (entry.relativeOffset + entry.size)
                    writeZeroPadding(out, padding)
                }
                out.flush()
            }

            if (outputPckFile.exists() && !outputPckFile.delete()) {
                throw IOException("Unable to replace previous runtime pack: ${outputPckFile.name}")
            }
            if (!tempFile.renameTo(outputPckFile)) {
                tempFile.copyTo(outputPckFile, overwrite = true)
                tempFile.delete()
            }
            return PckPackResult(
                pckFile = outputPckFile,
                fileCount = entries.size,
                totalBytes = outputPckFile.length(),
            )
        } catch (err: Exception) {
            runCatching { tempFile.delete() }
            throw err
        }
    }

    private fun shouldSkipEntry(normalizedRelPath: String): Boolean {
        if (ZipUtils.shouldSkipProjectEntry(normalizedRelPath)) return true
        val lower = normalizedRelPath.lowercase()
        return lower.endsWith(".pck") && lower.contains("godot_runtime_")
    }

    private fun computeMd5(file: File): ByteArray {
        val digest = MessageDigest.getInstance("MD5")
        val buffer = ByteArray(COPY_BUFFER_BYTES)
        FileInputStream(file).use { input ->
            while (true) {
                val read = input.read(buffer)
                if (read <= 0) break
                digest.update(buffer, 0, read)
            }
        }
        return digest.digest()
    }

    private fun writeZeroPadding(out: BufferedOutputStream, count: Long) {
        if (count <= 0L) return
        val zeros = ByteArray(minOf(count, 4096L).toInt())
        var remaining = count
        while (remaining > 0L) {
            val chunk = minOf(remaining, zeros.size.toLong()).toInt()
            out.write(zeros, 0, chunk)
            remaining -= chunk
        }
    }

    private fun alignUp(value: Long, alignment: Long): Long {
        val rem = value % alignment
        return if (rem == 0L) value else value + (alignment - rem)
    }
}
