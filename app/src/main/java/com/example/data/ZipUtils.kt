package com.example.data

import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

/**
 * Shared ZIP path-safety, wrapper-stripping, and anti-zip-bomb helper reused by
 * BOTH project ZIP import and project ZIP export.
 */
object ZipUtils {

    const val MAX_ZIP_ENTRIES = 10_000
    const val MAX_SINGLE_FILE_BYTES = 100L * 1024L * 1024L // 100 MB
    const val MAX_TOTAL_UNCOMPRESSED_BYTES = 512L * 1024L * 1024L // 512 MB
    const val MAX_COMPRESSED_ARCHIVE_BYTES = 512L * 1024L * 1024L // 512 MB
    const val IMPORT_STAGING_PREFIX = ".importing_"

    private val drivePrefixRegex = Regex("^[a-zA-Z]:.*")

    /**
     * Validates a ZIP entry path for both import and export.
     * Rejects null bytes, backslashes, absolute paths, drive prefixes, and `..` traversal segments.
     * Returns normalized forward-slash relative path (no leading or trailing `/`), or throws [SecurityException].
     */
    fun validateSafeZipEntryPath(rawPath: String, isDirectory: Boolean = false): String {
        if (rawPath.contains('\u0000')) {
            throw SecurityException("ZIP entry contains null byte.")
        }
        if (rawPath.contains('\\')) {
            throw SecurityException("ZIP entry contains disallowed backslash: '$rawPath'")
        }
        if (rawPath.startsWith("/") || drivePrefixRegex.matches(rawPath)) {
            throw SecurityException("ZIP entry uses absolute path: '$rawPath'")
        }
        val trimmed = rawPath.trimEnd('/')
        if (trimmed.isBlank()) {
            return if (isDirectory) "" else throw SecurityException("ZIP entry path is empty.")
        }
        val segments = trimmed.split('/')
        for (segment in segments) {
            if (segment == "..") {
                throw SecurityException("ZIP entry attempts path traversal: '$rawPath'")
            }
            if (segment == ".") {
                throw SecurityException("ZIP entry contains disallowed '.' segment: '$rawPath'")
            }
        }
        val cleanSegments = segments.filter { it.isNotEmpty() }
        if (cleanSegments.isEmpty()) {
            return if (isDirectory) "" else throw SecurityException("ZIP entry path is empty.")
        }
        return cleanSegments.joinToString("/")
    }

    val IMPORT_JUNK_DIRS = setOf(
        ".git",
        "node_modules",
        "__MACOSX",
        ".DS_Store",
        "build",
        "dist",
        ".idea",
        ".vscode",
    )

    /**
     * Returns true when a normalized relative path belongs to metadata/staging directories
     * that should never be imported into or exported from a Godot project.
     */
    fun shouldSkipProjectEntry(normalizedRelPath: String): Boolean {
        if (normalizedRelPath.isEmpty()) return true
        val segments = normalizedRelPath.split('/')
        return segments.any { seg ->
            seg == ".git" ||
                seg == "__MACOSX" ||
                seg == ".DS_Store" ||
                seg.startsWith(IMPORT_STAGING_PREFIX)
        }
    }

    /**
     * Stricter junk/artifact filter used when importing/extracting a wrapper or repo archive.
     * Skips VCS/build/IDE artifacts without affecting user files already inside an existing project.
     */
    fun isImportJunkEntry(normalizedRelPath: String): Boolean {
        if (normalizedRelPath.isEmpty()) return true
        val segments = normalizedRelPath.split('/')
        return segments.any { seg ->
            seg in IMPORT_JUNK_DIRS || seg.startsWith(IMPORT_STAGING_PREFIX)
        }
    }

    /**
     * Detects a single common top-level wrapper folder across all non-skipped entry paths
     * (for example, `NIGHTWIRE-Modern/` wrapping every file inside a GitHub archive).
     * Returns the wrapper folder name (without trailing `/`), or `null` if no single wrapper exists.
     */
    fun detectCommonWrapperFolder(
        normalizedPaths: Collection<String>,
        skipPredicate: (String) -> Boolean = ::shouldSkipProjectEntry,
    ): String? {
        var commonRoot: String? = null
        var sawFileOrNestedEntry = false
        for (path in normalizedPaths) {
            if (skipPredicate(path)) continue
            val slashIdx = path.indexOf('/')
            if (slashIdx == -1) {
                // Top-level entry directly at archive root -> do not strip wrapper
                return null
            }
            val top = path.substring(0, slashIdx)
            if (top.isEmpty()) return null
            if (commonRoot == null) {
                commonRoot = top
            } else if (commonRoot != top) {
                return null
            }
            sawFileOrNestedEntry = true
        }
        return if (sawFileOrNestedEntry) commonRoot else null
    }

    /**
     * Strips [wrapperFolder] prefix from [normalizedPath] if present.
     * Returns empty string when the entry IS the wrapper folder itself.
     */
    fun stripWrapperPrefix(normalizedPath: String, wrapperFolder: String?): String {
        if (wrapperFolder == null) return normalizedPath
        val prefix = "$wrapperFolder/"
        return when {
            normalizedPath == wrapperFolder -> ""
            normalizedPath.startsWith(prefix) -> normalizedPath.removePrefix(prefix)
            else -> normalizedPath
        }
    }

    /**
     * Resolves [normalizedRelPath] strictly inside [rootDir] using canonical paths.
     */
    fun resolveInsideDir(rootDir: File, normalizedRelPath: String): File {
        val safeRel = validateSafeZipEntryPath(normalizedRelPath)
        val canonicalRoot = rootDir.canonicalFile
        val canonicalTarget = File(canonicalRoot, safeRel).canonicalFile
        val prefix = canonicalRoot.path.trimEnd(File.separatorChar) + File.separatorChar
        if (!canonicalTarget.path.startsWith(prefix)) {
            throw SecurityException("ZIP entry escapes target directory: '$normalizedRelPath'")
        }
        return canonicalTarget
    }

    /**
     * Extracts [archiveFile] safely into [stagingDir] using two-pass validation:
     * 1. Validate every entry name (zip-slip safe), count cap, and detect single common wrapper folder.
     * 2. Extract entries into [stagingDir], enforcing actual byte caps (anti zip-bomb) and checking [checkActive].
     * Returns the number of extracted files.
     */
    fun extractSafely(
        archiveFile: File,
        stagingDir: File,
        maxEntries: Int = MAX_ZIP_ENTRIES,
        maxSingleFileBytes: Long = MAX_SINGLE_FILE_BYTES,
        maxTotalBytes: Long = MAX_TOTAL_UNCOMPRESSED_BYTES,
        skipPredicate: (String) -> Boolean = ::shouldSkipProjectEntry,
        checkActive: () -> Unit = {},
        onFileExtracted: (copiedCount: Int, entryName: String) -> Unit = { _, _ -> },
    ): Int {
        if (!archiveFile.exists() || archiveFile.length() == 0L) {
            throw IOException("Selected ZIP archive is empty or missing.")
        }
        if (archiveFile.length() > MAX_COMPRESSED_ARCHIVE_BYTES) {
            throw IOException("ZIP archive exceeds maximum allowed size (${MAX_COMPRESSED_ARCHIVE_BYTES / (1024 * 1024)} MB).")
        }
        if (!stagingDir.exists() && !stagingDir.mkdirs()) {
            throw IOException("Could not create staging directory for ZIP extraction.")
        }

        ZipFile(archiveFile).use { zip ->
            val validatedEntries = mutableListOf<Pair<ZipEntry, String>>()
            val wrapperCandidates = mutableListOf<String>()
            var entryCount = 0

            val enum = zip.entries()
            while (enum.hasMoreElements()) {
                checkActive()
                val entry = enum.nextElement()
                entryCount++
                if (entryCount > maxEntries) {
                    throw IOException("ZIP archive contains too many entries (max $maxEntries).")
                }
                val normalized = validateSafeZipEntryPath(entry.name, isDirectory = entry.isDirectory)
                if (normalized.isEmpty() || skipPredicate(normalized)) continue
                validatedEntries.add(entry to normalized)
                if (!entry.isDirectory) {
                    wrapperCandidates.add(normalized)
                }
            }

            if (wrapperCandidates.isEmpty()) {
                throw IOException("ZIP archive contains no extractable project files.")
            }

            val wrapper = detectCommonWrapperFolder(wrapperCandidates, skipPredicate)
            var totalBytesWritten = 0L
            var extractedFiles = 0
            val buffer = ByteArray(16 * 1024)

            for ((entry, normalized) in validatedEntries) {
                checkActive()
                val relPath = stripWrapperPrefix(normalized, wrapper)
                if (relPath.isEmpty() || skipPredicate(relPath)) continue

                val targetFile = resolveInsideDir(stagingDir, relPath)
                if (entry.isDirectory) {
                    if (!targetFile.exists() && !targetFile.mkdirs()) {
                        throw IOException("Could not create directory '$relPath'.")
                    }
                    continue
                }

                val parent = targetFile.parentFile
                if (parent != null && !parent.exists() && !parent.mkdirs()) {
                    throw IOException("Could not create parent directory for '$relPath'.")
                }

                var entryBytesWritten = 0L
                zip.getInputStream(entry).use { input ->
                    targetFile.outputStream().use { output ->
                        while (true) {
                            checkActive()
                            val read = input.read(buffer)
                            if (read == -1) break
                            entryBytesWritten += read
                            totalBytesWritten += read
                            if (entryBytesWritten > maxSingleFileBytes) {
                                throw IOException("ZIP entry '$relPath' exceeds per-file limit (${maxSingleFileBytes / (1024 * 1024)} MB).")
                            }
                            if (totalBytesWritten > maxTotalBytes) {
                                throw IOException("Extracted ZIP exceeds total size limit (${maxTotalBytes / (1024 * 1024)} MB).")
                            }
                            output.write(buffer, 0, read)
                        }
                    }
                }
                extractedFiles++
                onFileExtracted(extractedFiles, targetFile.name)
            }

            if (extractedFiles == 0) {
                throw IOException("ZIP archive contains no extractable project files.")
            }
            return extractedFiles
        }
    }

    /**
     * Copies an [InputStream] to [destFile] while enforcing a strict maximum compressed size and cancellation hook.
     */
    fun copyStreamWithLimit(
        input: InputStream,
        destFile: File,
        maxBytes: Long = MAX_COMPRESSED_ARCHIVE_BYTES,
        checkActive: () -> Unit = {},
    ): Long {
        var total = 0L
        val buffer = ByteArray(16 * 1024)
        destFile.parentFile?.mkdirs()
        destFile.outputStream().use { output ->
            while (true) {
                checkActive()
                val read = input.read(buffer)
                if (read == -1) break
                total += read
                if (total > maxBytes) {
                    throw IOException("Archive exceeds maximum allowed size (${maxBytes / (1024 * 1024)} MB).")
                }
                output.write(buffer, 0, read)
            }
        }
        return total
    }

    /**
     * Writes all safe project files under [sourceDir] into [outputStream] as a ZIP archive,
     * reusing the same path-safety and skip rules as [extractSafely].
     */
    fun writeProjectZip(
        sourceDir: File,
        outputStream: OutputStream,
        checkActive: () -> Unit = {},
    ) {
        ZipOutputStream(outputStream.buffered()).use { zos ->
            sourceDir.walkTopDown()
                .onEnter { dir ->
                    if (dir == sourceDir) true
                    else {
                        val rel = dir.relativeTo(sourceDir).invariantSeparatorsPath
                        !shouldSkipProjectEntry(rel)
                    }
                }
                .forEach { file ->
                    checkActive()
                    if (file == sourceDir) return@forEach
                    val rawRel = file.relativeTo(sourceDir).invariantSeparatorsPath
                    val safeRel = validateSafeZipEntryPath(rawRel, isDirectory = file.isDirectory)
                    if (safeRel.isEmpty() || shouldSkipProjectEntry(safeRel)) return@forEach
                    if (file.isDirectory) {
                        zos.putNextEntry(ZipEntry("$safeRel/"))
                        zos.closeEntry()
                    } else {
                        zos.putNextEntry(ZipEntry(safeRel))
                        file.inputStream().use { input -> input.copyTo(zos) }
                        zos.closeEntry()
                    }
                }
        }
    }
}
