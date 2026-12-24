package com.example.data

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.provider.OpenableColumns
import androidx.documentfile.provider.DocumentFile
import com.example.editor.CodeEditorUtils
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import org.json.JSONObject

data class ProjectLaunchValidation(
    val isValid: Boolean,
    val errorMessage: String? = null,
    val engineVersion: String? = null,
    val configuredRenderer: String? = null,
    val mainScenePath: String? = null,
)

class EntryAlreadyExistsException(message: String) : IOException(message)

/**
 * Owns all Godot projects under real filesystem paths inside:
 * `context.getExternalFilesDir(null)/projects/` (falls back to `filesDir/projects/`).
 *
 * SAF is used strictly ONCE during Import to copy a source folder into app-owned storage.
 * All editing, file tree CRUD, and embedded Godot preview run directly against real Files.
 */
class ProjectRepository(private val context: Context) {

    companion object {
        const val MAX_TEXT_FILE_BYTES = 2L * 1024L * 1024L // 2 MB text editor guard
        const val MAX_PROJECT_ROOT_SCAN_DEPTH = 3
        private const val IMPORT_STAGING_PREFIX = ZipUtils.IMPORT_STAGING_PREFIX
        private const val ROOT_METADATA_FILE = "project_roots.json"

        private val drivePrefixRegex = Regex("^[a-zA-Z]:.*")
        private val rootMetadataLock = Any()

        val PROJECT_SCAN_SKIP_DIRS = setOf(
            ".git",
            "node_modules",
            "build",
            "dist",
            ".godot",
            "__MACOSX",
            ".idea",
            ".vscode",
        )

        /**
         * Scores a candidate directory containing `project.godot` so real Godot project roots
         * rank ahead of repository wrappers when multiple matches are found.
         */
        fun scoreProjectRootCandidate(dir: File): Int {
            if (!dir.exists() || !dir.isDirectory) return Int.MIN_VALUE
            var score = 0
            if (File(dir, "scripts").isDirectory) score += 3
            if (File(dir, "scenes").isDirectory) score += 3
            if (File(dir, "main.tscn").isFile) score += 4
            if (File(dir, "icon.svg").isFile) score += 2
            if (File(dir, "autoloads").isDirectory) score += 3
            // Repo-wrapper signals lower a folder's score as a project root.
            if (File(dir, ".github").isDirectory) score -= 4
            if (File(dir, "README.md").isFile) score -= 1
            if (File(dir, "LICENSE").isFile) score -= 1
            return score
        }

        /**
         * Scans [root] for `project.godot`:
         * - If present at [root], returns `listOf("")`.
         * - Otherwise recursively scans subdirectories up to [maxDepth], skipping noisy folders
         *   (`.git`, `node_modules`, `build`, `dist`, `.godot`, `__MACOSX`, `.idea`, `.vscode`, and staging prefixes).
         * - Returns relative paths sorted by smart root score descending, then alphabetically.
         */
        fun findGodotProjectRoots(root: File, maxDepth: Int = MAX_PROJECT_ROOT_SCAN_DEPTH): List<String> {
            if (!root.exists() || !root.isDirectory) return emptyList()
            if (File(root, "project.godot").isFile) return listOf("")

            val matches = mutableListOf<String>()
            fun scan(dir: File, depth: Int) {
                if (depth >= maxDepth) return
                val children = dir.listFiles().orEmpty()
                    .filter {
                        it.isDirectory &&
                            it.name !in PROJECT_SCAN_SKIP_DIRS &&
                            !it.name.startsWith(IMPORT_STAGING_PREFIX)
                    }
                    .sortedBy { it.name.lowercase() }
                for (child in children) {
                    if (File(child, "project.godot").isFile) {
                        matches.add(child.relativeTo(root).invariantSeparatorsPath)
                    } else {
                        scan(child, depth + 1)
                    }
                }
            }
            scan(root, 0)
            return matches.sortedWith(
                compareByDescending<String> { scoreProjectRootCandidate(File(root, it)) }
                    .thenBy { it.lowercase() },
            )
        }

        fun validateEntryName(rawName: String): String {
            val clean = rawName.trim()
            require(
                clean.isNotEmpty() &&
                    clean != "." &&
                    clean != ".." &&
                    !clean.contains('/') &&
                    !clean.contains('\\') &&
                    !clean.contains('\u0000'),
            ) { "Invalid name: '$rawName'." }
            return clean
        }

        /**
         * Normalizes and validates a user-entered relative path (e.g. `scripts/ui/ui_styles.gd`).
         * - Rejects null bytes, absolute paths (`/abs`, `C:/...`, `C:\...`), `..` traversal, `.` segments, and empty/whitespace segments.
         * - Trims outer whitespace, converts `\` to `/`, collapses duplicate `/`, strips trailing `/`.
         * - Reuses [ZipUtils.validateSafeZipEntryPath] for canonical path-safety enforcement.
         */
        fun normalizeAndValidateRelativePath(rawPath: String): String {
            if (rawPath.contains('\u0000')) {
                throw SecurityException("Path contains null byte.")
            }
            val trimmed = rawPath.trim()
            if (trimmed.isEmpty()) {
                throw IllegalArgumentException("Path cannot be empty.")
            }
            if (trimmed.startsWith("/") || trimmed.startsWith("\\") || drivePrefixRegex.matches(trimmed)) {
                throw SecurityException("Absolute paths are not allowed: '$rawPath'.")
            }

            val converted = trimmed
                .replace('\\', '/')
                .replace(Regex("/+"), "/")
                .trimEnd('/')

            if (converted.isEmpty()) {
                throw IllegalArgumentException("Path cannot be empty.")
            }

            val rawSegments = converted.split('/')
            for (seg in rawSegments) {
                if (seg.trim().isEmpty()) {
                    throw IllegalArgumentException("Path contains an empty segment: '$rawPath'.")
                }
            }

            val normalized = ZipUtils.validateSafeZipEntryPath(converted, isDirectory = false)
            normalized.split('/').forEach { segment ->
                validateEntryName(segment)
            }
            return normalized
        }

        /**
         * Joins an optional parent folder relative path with a user-entered relative path safely.
         */
        fun resolveRelativeProjectPath(parentRelativePath: String, rawRelativePath: String): String {
            val childNormalized = normalizeAndValidateRelativePath(rawRelativePath)
            val parentTrimmed = parentRelativePath.trim()
            if (parentTrimmed.isEmpty()) return childNormalized
            val parentNormalized = normalizeAndValidateRelativePath(parentTrimmed)
            return ZipUtils.validateSafeZipEntryPath("$parentNormalized/$childNormalized", isDirectory = false)
        }

        /**
         * Classifies a single path segment as a file or folder by extension:
         * - Has a non-empty extension (e.g. `ui_tokens.gd`, `icon.svg`, `project.godot`, `bgm.ogg`) -> file
         * - Dotfile (e.g. `.gitignore`, `.gdignore`, `.env`) -> file
         * - No extension (e.g. `screens`, `components`) or trailing dot -> folder
         */
        fun isFileSegment(segment: String): Boolean {
            val clean = segment.trim()
            if (clean.isEmpty() || clean == "." || clean == "..") return false
            val lastDot = clean.lastIndexOf('.')
            if (lastDot < 0) return false
            if (lastDot == 0) return clean.length > 1
            return lastDot < clean.length - 1
        }

        /**
         * Returns true if the final segment of [relativePath] has a file extension or is a dotfile.
         */
        fun isFileRelativePath(relativePath: String): Boolean {
            val lastSegment = relativePath
                .trim()
                .trimEnd('/', '\\')
                .substringAfterLast('/')
                .substringAfterLast('\\')
            return isFileSegment(lastSegment)
        }

        /**
         * Sensible default starter content for newly created Godot files by extension.
         */
        fun defaultContentForPath(relativePath: String): String {
            val lower = relativePath.lowercase()
            return when {
                lower.endsWith(".gd") -> "extends Node\n"
                lower.endsWith(".tscn") -> "[gd_scene format=3]\n\n[node name=\"Root\" type=\"Node2D\"]\n"
                lower.endsWith(".json") -> "{}"
                lower.endsWith(".tres") -> "[gd_resource type=\"Resource\" format=3]\n"
                else -> ""
            }
        }

        fun requireInsideDir(root: File, target: File): File {
            val canonicalRoot = root.canonicalFile
            val canonicalTarget = target.canonicalFile
            val rootPrefix = canonicalRoot.path.trimEnd(File.separatorChar) + File.separatorChar
            if (!canonicalTarget.path.startsWith(rootPrefix)) {
                throw SecurityException("Path escapes allowed directory: ${target.name}")
            }
            return canonicalTarget
        }

        /**
         * Validates that [projectPath] is ready to hand off to the embedded Godot runtime.
         */
        fun validateProjectForLaunch(projectPath: String): ProjectLaunchValidation {
            if (projectPath.isBlank()) {
                return ProjectLaunchValidation(false, "No project path was provided.")
            }
            val root = File(projectPath)
            if (!root.exists() || !root.isDirectory) {
                return ProjectLaunchValidation(false, "Project folder does not exist: ${root.name}")
            }
            val projectFile = File(root, "project.godot")
            if (!projectFile.exists() || !projectFile.isFile) {
                return ProjectLaunchValidation(
                    false,
                    "Missing project.godot in staged runtime folder. Ensure your folder contains a valid Godot 4 project.",
                )
            }
            val content = runCatching { projectFile.readText(Charsets.UTF_8) }.getOrNull()
                ?: return ProjectLaunchValidation(false, "Unable to read project.godot.")
            if (content.isBlank() || content.contains('\u0000')) {
                return ProjectLaunchValidation(false, "project.godot is empty or corrupted.")
            }
            val version = CodeEditorUtils.detectGodotVersion(content)
            val renderer = CodeEditorUtils.detectConfiguredRenderer(content)
            val mainScene = CodeEditorUtils.parseMainScenePath(content)
            if (mainScene == null) {
                return ProjectLaunchValidation(
                    isValid = false,
                    errorMessage = "project.godot has no run/main_scene configured. Set a main scene before running.",
                    engineVersion = version,
                    configuredRenderer = renderer,
                )
            }
            // Godot 4.4+ may store main_scene as uid://...; skip path check for UIDs since runtime resolves them.
            if (!mainScene.startsWith("uid://")) {
                val sceneFile = runCatching { requireInsideDir(root, File(root, mainScene)) }.getOrNull()
                if (sceneFile == null || !sceneFile.exists()) {
                    return ProjectLaunchValidation(
                        isValid = false,
                        errorMessage = "Configured main scene not found: res://$mainScene",
                        engineVersion = version,
                        configuredRenderer = renderer,
                        mainScenePath = mainScene,
                    )
                }
            }
            return ProjectLaunchValidation(
                isValid = true,
                engineVersion = version,
                configuredRenderer = renderer,
                mainScenePath = mainScene,
            )
        }
    }

    val projectsRootDir: File
        get() = File(context.getExternalFilesDir(null) ?: context.filesDir, "projects").apply {
            if (!exists()) mkdirs()
        }

    private val exportCacheDir: File
        get() = File(context.cacheDir, "exports").apply {
            if (!exists()) mkdirs()
        }

    private val importTempDir: File
        get() = File(context.cacheDir, "imports").apply {
            if (!exists()) mkdirs()
        }

    private val rootMetadataFile: File
        get() = File(context.filesDir, ROOT_METADATA_FILE)

    private fun readRootOverrides(): MutableMap<String, String> = synchronized(rootMetadataLock) {
        val file = rootMetadataFile
        if (!file.exists()) return mutableMapOf()
        return runCatching {
            val json = JSONObject(file.readText(Charsets.UTF_8))
            val out = mutableMapOf<String, String>()
            val keys = json.keys()
            while (keys.hasNext()) {
                val key = keys.next()
                val value = json.optString(key, "").trim().trim('/')
                if (key.isNotBlank() && value.isNotEmpty()) {
                    out[key] = value
                }
            }
            out
        }.getOrDefault(mutableMapOf())
    }

    private fun writeRootOverrides(map: Map<String, String>) = synchronized(rootMetadataLock) {
        val json = JSONObject()
        map.forEach { (k, v) -> json.put(k, v) }
        rootMetadataFile.parentFile?.mkdirs()
        rootMetadataFile.writeText(json.toString(), Charsets.UTF_8)
    }

    private fun persistRootOverride(containerName: String, relativeRoot: String?) {
        synchronized(rootMetadataLock) {
            val map = readRootOverrides()
            val clean = relativeRoot?.trim()?.trim('/')
            if (clean.isNullOrEmpty()) {
                map.remove(containerName)
            } else {
                map[containerName] = clean
            }
            writeRootOverrides(map)
        }
    }

    private fun resolveContainerDir(projectPath: File): File {
        val canonicalRoot = projectsRootDir.canonicalFile
        var cur = requireInsideDir(canonicalRoot, projectPath)
        while (cur.parentFile != null && cur.parentFile != canonicalRoot) {
            cur = cur.parentFile!!
        }
        return cur
    }

    private fun resolveEffectiveProjectRoot(containerDir: File, overrides: Map<String, String>): Pair<File, String?> {
        val rel = overrides[containerDir.name]?.trim()?.trim('/')
        if (!rel.isNullOrEmpty()) {
            val candidate = runCatching { ZipUtils.resolveInsideDir(containerDir, rel) }.getOrNull()
            if (candidate != null && candidate.exists() && candidate.isDirectory) {
                return candidate to rel
            }
        }
        return containerDir to null
    }

    private fun canFlattenSoleChain(root: File, relativePath: String): Boolean {
        val segments = relativePath.split('/').filter { it.isNotEmpty() }
        if (segments.isEmpty()) return false
        var current = root
        for (seg in segments) {
            val entries = current.listFiles().orEmpty()
                .filterNot { it.name == ".DS_Store" || it.name == "__MACOSX" }
            if (entries.size != 1 || !entries[0].isDirectory || entries[0].name != seg) {
                return false
            }
            current = entries[0]
        }
        return true
    }

    private fun flattenSoleWrapper(root: File, relativePath: String): Boolean {
        val targetDir = runCatching { ZipUtils.resolveInsideDir(root, relativePath) }.getOrNull() ?: return false
        if (!targetDir.exists() || !targetDir.isDirectory) return false
        val parent = root.parentFile ?: return false
        val tempDir = File(parent, "${IMPORT_STAGING_PREFIX}flatten_${System.nanoTime()}")
        if (!targetDir.renameTo(tempDir)) return false
        val topWrapper = File(root, relativePath.substringBefore('/'))
        if (!topWrapper.deleteRecursively()) {
            tempDir.renameTo(targetDir)
            return false
        }
        val movedAll = tempDir.listFiles().orEmpty().all { child ->
            val dest = File(root, child.name)
            child.renameTo(dest) || (child.copyRecursively(dest, overwrite = true) && child.deleteRecursively())
        }
        if (movedAll) {
            tempDir.deleteRecursively()
        }
        return movedAll
    }

    private fun finalizeImportedProject(destDir: File): ActiveProject {
        val matches = findGodotProjectRoots(destDir, MAX_PROJECT_ROOT_SCAN_DEPTH)
        return when {
            matches == listOf("") -> {
                persistRootOverride(destDir.name, null)
                destDir.setLastModified(System.currentTimeMillis())
                buildActiveProject(destDir, destDir, null, null, emptyList())
            }
            matches.size == 1 -> {
                val relRoot = matches.first()
                if (canFlattenSoleChain(destDir, relRoot) && flattenSoleWrapper(destDir, relRoot)) {
                    persistRootOverride(destDir.name, null)
                    destDir.setLastModified(System.currentTimeMillis())
                    buildActiveProject(destDir, destDir, null, relRoot, emptyList())
                } else {
                    persistRootOverride(destDir.name, relRoot)
                    val resolvedDir = ZipUtils.resolveInsideDir(destDir, relRoot)
                    destDir.setLastModified(System.currentTimeMillis())
                    buildActiveProject(destDir, resolvedDir, relRoot, relRoot, emptyList())
                }
            }
            matches.size > 1 -> {
                persistRootOverride(destDir.name, null)
                destDir.setLastModified(System.currentTimeMillis())
                buildActiveProject(destDir, destDir, null, null, matches)
            }
            else -> {
                persistRootOverride(destDir.name, null)
                destDir.setLastModified(System.currentTimeMillis())
                buildActiveProject(destDir, destDir, null, null, emptyList())
            }
        }
    }

    private fun buildActiveProject(
        containerDir: File,
        projectRoot: File,
        resolvedRootRelativePath: String?,
        detectedRootName: String?,
        candidateProjectRoots: List<String>,
    ): ActiveProject {
        val godotFile = File(projectRoot, "project.godot")
        val version = if (godotFile.exists()) {
            runCatching { CodeEditorUtils.detectGodotVersion(godotFile.readText(Charsets.UTF_8)) }.getOrNull()
        } else {
            null
        }
        val tree = scanDirectory(projectRoot, projectRoot)
        return ActiveProject(
            name = containerDir.name,
            path = projectRoot.absolutePath,
            hasProjectGodot = godotFile.exists(),
            engineVersion = version,
            files = tree,
            resolvedRootRelativePath = resolvedRootRelativePath,
            detectedRootName = detectedRootName,
            candidateProjectRoots = candidateProjectRoots,
        )
    }

    /**
     * Persists a user-selected relative Godot project root inside an imported container folder
     * and returns the reopened [ActiveProject] rooted at that directory.
     */
    suspend fun setProjectRoot(containerPath: String, relativeRoot: String): Result<ActiveProject> =
        withContext(Dispatchers.IO) {
            runCatching {
                val containerDir = resolveContainerDir(File(containerPath))
                val safeRel = normalizeAndValidateRelativePath(relativeRoot)
                val resolvedDir = ZipUtils.resolveInsideDir(containerDir, safeRel)
                if (!resolvedDir.exists() || !resolvedDir.isDirectory) {
                    throw IOException("Selected project root does not exist: $safeRel")
                }
                if (!File(resolvedDir, "project.godot").isFile) {
                    throw IOException("Selected folder '$safeRel' does not contain project.godot.")
                }
                persistRootOverride(containerDir.name, safeRel)
                containerDir.setLastModified(System.currentTimeMillis())
                buildActiveProject(containerDir, resolvedDir, safeRel, safeRel, emptyList())
            }
        }

    /**
     * Instantly lists all project folders in `projects/`, sorted most recently modified first.
     * Also cleans up orphaned `.importing_*` staging directories and temp zip archives.
     */
    suspend fun listProjects(): List<ProjectSummary> = withContext(Dispatchers.IO) {
        val allEntries = projectsRootDir.listFiles().orEmpty()
        allEntries.filter { it.isDirectory && it.name.startsWith(IMPORT_STAGING_PREFIX) }.forEach { stale ->
            runCatching { stale.deleteRecursively() }
        }
        importTempDir.listFiles().orEmpty().forEach { staleZip ->
            runCatching { staleZip.delete() }
        }
        val overrides = readRootOverrides()
        val dirs = allEntries.filter { it.isDirectory && !it.name.startsWith(IMPORT_STAGING_PREFIX) }
        dirs.map { containerDir ->
            val (effectiveRoot, relRoot) = resolveEffectiveProjectRoot(containerDir, overrides)
            val godotFile = File(effectiveRoot, "project.godot")
            val version = if (godotFile.exists()) {
                runCatching { CodeEditorUtils.detectGodotVersion(godotFile.readText(Charsets.UTF_8)) }.getOrNull()
            } else {
                null
            }
            ProjectSummary(
                name = containerDir.name,
                path = effectiveRoot.absolutePath,
                lastModifiedMillis = containerDir.lastModified(),
                hasProjectGodot = godotFile.exists(),
                engineVersion = version,
                rootRelativePath = relRoot,
            )
        }.sortedByDescending { it.lastModifiedMillis }
    }

    /**
     * Resolves a unique folder name inside `projects/` by appending `-2`, `-3`, etc. on collision.
     */
    fun resolveUniqueProjectName(rawName: String): String {
        val base = rawName.trim()
            .replace(Regex("[^a-zA-Z0-9._-]"), "_")
            .trim('_', '.')
            .ifBlank { "GodotProject" }
        var candidate = base
        var suffix = 2
        while (File(projectsRootDir, candidate).exists()) {
            candidate = "$base-$suffix"
            suffix++
        }
        return candidate
    }

    suspend fun openProject(projectPath: String): Result<ActiveProject> = withContext(Dispatchers.IO) {
        runCatching {
            val requested = requireInsideDir(projectsRootDir, File(projectPath))
            if (!requested.exists() || !requested.isDirectory) {
                throw IOException("Project folder does not exist: ${requested.name}")
            }
            val containerDir = resolveContainerDir(requested)
            val (effectiveRoot, relRoot) = if (requested.canonicalFile == containerDir.canonicalFile) {
                resolveEffectiveProjectRoot(containerDir, readRootOverrides())
            } else {
                val rel = requested.canonicalFile.relativeTo(containerDir.canonicalFile).invariantSeparatorsPath
                requested.canonicalFile to rel
            }
            buildActiveProject(containerDir, effectiveRoot, relRoot, null, emptyList())
        }
    }

    /**
     * Atomically imports a `.zip` archive selected via SAF (`application/zip`).
     * Streams into a temporary cache file first, validates zip-slip safety + anti-zip-bomb caps,
     * strips a single common top-level wrapper folder, extracts into a staging dir, and renames atomically.
     */
    suspend fun importFromZipUri(
        zipUri: Uri,
        onProgress: (ImportProgress) -> Unit = {},
    ): Result<ActiveProject> = withContext(Dispatchers.IO) {
        runCatching {
            val displayName = resolveUriDisplayName(zipUri)
                ?.ifBlank { "ImportedProject.zip" }
                ?: "ImportedProject.zip"
            val tempArchive = File(importTempDir, "import_${System.nanoTime()}.zip")
            try {
                val ctx = currentCoroutineContext()
                onProgress(ImportProgress(displayName.removeSuffix(".zip"), 0, "Reading archive…"))
                context.contentResolver.openInputStream(zipUri)?.use { input ->
                    ZipUtils.copyStreamWithLimit(
                        input = input,
                        destFile = tempArchive,
                        checkActive = { ctx.ensureActive() },
                    )
                } ?: throw IOException("Unable to open selected ZIP file.")
                importFromZipFile(tempArchive, displayName, onProgress).getOrThrow()
            } finally {
                runCatching { tempArchive.delete() }
            }
        }
    }

    /**
     * Atomically extracts a local `.zip` file into `projects/<uniqueName>/` using [ZipUtils.extractSafely].
     */
    suspend fun importFromZipFile(
        archiveFile: File,
        rawDisplayName: String = archiveFile.name,
        onProgress: (ImportProgress) -> Unit = {},
    ): Result<ActiveProject> = withContext(Dispatchers.IO) {
        runCatching {
            val baseName = rawDisplayName
                .trim()
                .replace(Regex("""\.zip$""", RegexOption.IGNORE_CASE), "")
                .ifBlank { "ImportedProject" }
            val uniqueName = resolveUniqueProjectName(baseName)
            val stagingDir = File(projectsRootDir, "$IMPORT_STAGING_PREFIX${uniqueName}_${System.nanoTime()}")
            val destDir = requireInsideDir(projectsRootDir, File(projectsRootDir, uniqueName))
            val ctx = currentCoroutineContext()

            try {
                ZipUtils.extractSafely(
                    archiveFile = archiveFile,
                    stagingDir = stagingDir,
                    skipPredicate = ZipUtils::isImportJunkEntry,
                    checkActive = { ctx.ensureActive() },
                    onFileExtracted = { count, entryName ->
                        onProgress(ImportProgress(uniqueName, count, entryName))
                    },
                )
                ctx.ensureActive()
                if (!stagingDir.renameTo(destDir)) {
                    throw IOException("Failed to finalize imported project folder.")
                }
            } catch (e: Throwable) {
                runCatching { stagingDir.deleteRecursively() }
                throw e
            }

            finalizeImportedProject(destDir)
        }
    }

    private fun resolveUriDisplayName(uri: Uri): String? = runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) {
                val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (idx >= 0) cursor.getString(idx) else null
            } else {
                null
            }
        } ?: uri.lastPathSegment?.substringAfterLast('/')
    }.getOrNull()

    /**
     * Atomically imports a user-selected SAF folder into `projects/<uniqueName>/` via a staging directory.
     * Supports coroutine cancellation cleanly without leaving partial project folders behind.
     */
    suspend fun importFromSafTree(
        treeUri: Uri,
        onProgress: (ImportProgress) -> Unit = {},
    ): Result<ActiveProject> = withContext(Dispatchers.IO) {
        runCatching {
            val docRoot = DocumentFile.fromTreeUri(context, treeUri)
                ?: throw IOException("Unable to access selected folder.")
            if (!docRoot.exists() || !docRoot.canRead()) {
                throw IOException("Selected folder is unreadable.")
            }
            val sourceName = docRoot.name?.ifBlank { "ImportedProject" } ?: "ImportedProject"
            val uniqueName = resolveUniqueProjectName(sourceName)
            val stagingDir = File(projectsRootDir, "$IMPORT_STAGING_PREFIX${uniqueName}_${System.nanoTime()}")
            val destDir = requireInsideDir(projectsRootDir, File(projectsRootDir, uniqueName))
            if (!stagingDir.mkdirs()) {
                throw IOException("Could not create staging directory for import.")
            }

            var copiedCount = 0
            try {
                copyDocumentTree(
                    srcDir = docRoot,
                    dstDir = stagingDir,
                    onFileCopied = { name ->
                        copiedCount++
                        onProgress(ImportProgress(uniqueName, copiedCount, name))
                    },
                )
                currentCoroutineContext().ensureActive()
                if (!stagingDir.renameTo(destDir)) {
                    throw IOException("Failed to finalize imported project folder.")
                }
            } catch (e: Throwable) {
                runCatching { stagingDir.deleteRecursively() }
                throw e
            }

            finalizeImportedProject(destDir)
        }
    }

    /**
     * Creates a valid minimal Godot 4 project inside `projects/<uniqueName>/`.
     */
    suspend fun createNewProject(
        rawName: String,
        template: ProjectTemplate = ProjectTemplate.SCENE_2D,
    ): Result<ActiveProject> = withContext(Dispatchers.IO) {
        runCatching {
            val uniqueName = resolveUniqueProjectName(rawName)
            val projectDir = requireInsideDir(projectsRootDir, File(projectsRootDir, uniqueName))
            projectDir.mkdirs()
            writeTemplateFiles(projectDir, uniqueName, template)
            projectDir.setLastModified(System.currentTimeMillis())
            openProject(projectDir.absolutePath).getOrThrow()
        }
    }

    suspend fun initializeProjectTemplate(
        project: ActiveProject,
        template: ProjectTemplate = ProjectTemplate.SCENE_2D,
    ): Result<ActiveProject> = withContext(Dispatchers.IO) {
        runCatching {
            val dir = requireInsideDir(projectsRootDir, File(project.path))
            writeTemplateFiles(dir, project.name, template)
            dir.setLastModified(System.currentTimeMillis())
            openProject(dir.absolutePath).getOrThrow()
        }
    }

    suspend fun renameProject(project: ProjectSummary, rawNewName: String): Result<ProjectSummary> =
        withContext(Dispatchers.IO) {
            runCatching {
                val src = resolveContainerDir(File(project.path))
                if (!src.exists()) throw IOException("Project folder not found.")
                val sanitized = rawNewName.trim()
                    .replace(Regex("[^a-zA-Z0-9._-]"), "_")
                    .trim('_', '.')
                    .ifBlank { throw IOException("Project name cannot be empty.") }
                if (sanitized == src.name) return@runCatching project
                val unique = resolveUniqueProjectName(sanitized)
                val dest = requireInsideDir(projectsRootDir, File(projectsRootDir, unique))
                if (!src.renameTo(dest)) throw IOException("Could not rename project folder.")
                val existingRel = readRootOverrides()[src.name]
                persistRootOverride(src.name, null)
                persistRootOverride(dest.name, existingRel)
                val (effectiveRoot, relRoot) = resolveEffectiveProjectRoot(dest, readRootOverrides())
                dest.setLastModified(System.currentTimeMillis())
                project.copy(
                    name = dest.name,
                    path = effectiveRoot.absolutePath,
                    lastModifiedMillis = dest.lastModified(),
                    rootRelativePath = relRoot,
                )
            }
        }

    suspend fun duplicateProject(project: ProjectSummary): Result<ProjectSummary> =
        withContext(Dispatchers.IO) {
            runCatching {
                val src = resolveContainerDir(File(project.path))
                if (!src.exists()) throw IOException("Project folder not found.")
                val unique = resolveUniqueProjectName("${src.name}-copy")
                val dest = requireInsideDir(projectsRootDir, File(projectsRootDir, unique))
                if (!src.copyRecursively(dest, overwrite = false)) {
                    throw IOException("Failed to duplicate project.")
                }
                val existingRel = readRootOverrides()[src.name]
                persistRootOverride(dest.name, existingRel)
                val (effectiveRoot, relRoot) = resolveEffectiveProjectRoot(dest, readRootOverrides())
                dest.setLastModified(System.currentTimeMillis())
                ProjectSummary(
                    name = dest.name,
                    path = effectiveRoot.absolutePath,
                    lastModifiedMillis = dest.lastModified(),
                    hasProjectGodot = File(effectiveRoot, "project.godot").exists(),
                    engineVersion = project.engineVersion,
                    rootRelativePath = relRoot,
                )
            }
        }

    suspend fun deleteProject(projectPath: String): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val target = resolveContainerDir(File(projectPath))
            if (target.exists() && !target.deleteRecursively()) {
                throw IOException("Failed to delete project folder.")
            }
            persistRootOverride(target.name, null)
        }
    }

    /**
     * Packages the entire project folder into a shareable ZIP archive in `cacheDir/exports/`.
     * Reuses [ZipUtils.writeProjectZip] so export shares the exact same path-safety and skip rules as import.
     */
    suspend fun exportProjectZip(project: ProjectSummary): Result<File> = withContext(Dispatchers.IO) {
        runCatching {
            val src = requireInsideDir(projectsRootDir, File(project.path))
            if (!src.exists() || !src.isDirectory) {
                throw IOException("Project folder not found.")
            }
            val safeName = src.name.replace(Regex("[^a-zA-Z0-9._-]"), "_")
            val zipFile = File(exportCacheDir, "$safeName.zip")
            if (zipFile.exists()) zipFile.delete()

            val ctx = currentCoroutineContext()
            try {
                FileOutputStream(zipFile).use { fos ->
                    ZipUtils.writeProjectZip(src, fos, checkActive = { ctx.ensureActive() })
                }
            } catch (e: Throwable) {
                runCatching { zipFile.delete() }
                throw e
            }
            zipFile
        }
    }

    /**
     * Writes the project ZIP directly into Downloads via MediaStore (zero broad storage permissions on API 29+).
     * Returns the saved file display name.
     */
    suspend fun saveProjectZipToDownloads(project: ProjectSummary): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
                throw UnsupportedOperationException("Direct Downloads save requires Android 10+; use the file picker.")
            }
            val zipFile = exportProjectZip(project).getOrThrow()
            val fileName = zipFile.name
            val resolver = context.contentResolver
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, fileName)
                put(MediaStore.Downloads.MIME_TYPE, "application/zip")
                put(MediaStore.Downloads.RELATIVE_PATH, "${Environment.DIRECTORY_DOWNLOADS}/GDScriptPad")
                put(MediaStore.Downloads.IS_PENDING, 1)
            }
            val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                ?: throw IOException("Could not create file in Downloads.")
            var published = false
            try {
                resolver.openOutputStream(uri)?.use { out ->
                    zipFile.inputStream().use { input -> input.copyTo(out) }
                } ?: throw IOException("Could not write to Downloads.")
                val done = ContentValues().apply {
                    put(MediaStore.Downloads.IS_PENDING, 0)
                    put(MediaStore.Downloads.DISPLAY_NAME, fileName)
                    put(MediaStore.Downloads.MIME_TYPE, "application/zip")
                }
                val updated = resolver.update(uri, done, null, null)
                if (updated <= 0) {
                    throw IOException("Could not finalize exported ZIP in Downloads.")
                }
                published = true
                "${Environment.DIRECTORY_DOWNLOADS}/GDScriptPad/$fileName"
            } finally {
                if (!published) {
                    runCatching { resolver.delete(uri, null, null) }
                }
            }
        }
    }

    /**
     * Writes the project ZIP directly to a SAF `CreateDocument` destination URI.
     */
    suspend fun exportProjectZipToUri(project: ProjectSummary, targetUri: Uri): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val zipFile = exportProjectZip(project).getOrThrow()
            context.contentResolver.openOutputStream(targetUri)?.use { out ->
                zipFile.inputStream().use { input -> input.copyTo(out) }
            } ?: throw IOException("Could not write to selected destination.")
            Unit
        }
    }

    // Real filesystem file operations inside the active project
    suspend fun readFileText(filePath: String): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val file = requireInsideDir(projectsRootDir, File(filePath))
            if (!file.exists()) throw IOException("File not found: ${file.name}")
            if (file.length() > MAX_TEXT_FILE_BYTES) {
                throw IOException("File '${file.name}' is too large (${file.length() / 1024} KB). Max editable size is 2 MB.")
            }
            val bytes = file.readBytes()
            val sampleLen = minOf(bytes.size, 4096)
            for (i in 0 until sampleLen) {
                if (bytes[i] == 0.toByte()) {
                    throw IOException("'${file.name}' appears to be a binary file and cannot be edited as text.")
                }
            }
            String(bytes, Charsets.UTF_8)
        }
    }

    suspend fun writeFileText(filePath: String, content: String): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val file = requireInsideDir(projectsRootDir, File(filePath))
            file.parentFile?.mkdirs()
            file.writeText(content, Charsets.UTF_8)
            touchProjectRoot(file)
        }
    }

    suspend fun createFile(
        project: ActiveProject,
        parentRelativePath: String,
        fileName: String,
        initialContent: String = "",
    ): Result<ProjectFileNode> = withContext(Dispatchers.IO) {
        runCatching {
            val cleanName = validateEntryName(fileName)
            val projectRoot = requireInsideDir(projectsRootDir, File(project.path))
            val parent = if (parentRelativePath.isBlank()) {
                projectRoot
            } else {
                requireInsideDir(projectRoot, File(projectRoot, parentRelativePath))
            }
            parent.mkdirs()
            val target = requireInsideDir(projectRoot, File(parent, cleanName))
            if (target.exists()) throw IOException("'$cleanName' already exists.")
            target.writeText(initialContent, Charsets.UTF_8)
            projectRoot.setLastModified(System.currentTimeMillis())
            val rel = target.relativeTo(projectRoot).invariantSeparatorsPath
            ProjectFileNode(
                id = target.absolutePath,
                name = cleanName,
                relativePath = rel,
                isDirectory = false,
                sizeBytes = target.length(),
            )
        }
    }

    suspend fun createFolder(
        project: ActiveProject,
        parentRelativePath: String,
        folderName: String,
    ): Result<ProjectFileNode> = withContext(Dispatchers.IO) {
        runCatching {
            val cleanName = validateEntryName(folderName)
            val projectRoot = requireInsideDir(projectsRootDir, File(project.path))
            val parent = if (parentRelativePath.isBlank()) {
                projectRoot
            } else {
                requireInsideDir(projectRoot, File(projectRoot, parentRelativePath))
            }
            val target = requireInsideDir(projectRoot, File(parent, cleanName))
            if (target.exists()) throw EntryAlreadyExistsException("'$cleanName' already exists.")
            if (!target.mkdirs()) throw IOException("Could not create folder '$cleanName'.")
            projectRoot.setLastModified(System.currentTimeMillis())
            val rel = target.relativeTo(projectRoot).invariantSeparatorsPath
            ProjectFileNode(
                id = target.absolutePath,
                name = cleanName,
                relativePath = rel,
                isDirectory = true,
            )
        }
    }

    /**
     * Creates a file at a relative path (e.g. `scripts/ui/ui_tokens.gd`), auto-creating any missing
     * parent directories under the active project root. Splits into `parentDir` + `fileName`; only
     * `parentDir` is created via `mkdirs()`, and the final segment is always written as a file.
     * Never overwrites existing files or folders.
     */
    suspend fun createFileAtPath(
        project: ActiveProject,
        parentRelativePath: String,
        rawRelativePath: String,
        initialContent: String? = null,
    ): Result<ProjectFileNode> = withContext(Dispatchers.IO) {
        runCatching {
            val fullRelPath = resolveRelativeProjectPath(parentRelativePath, rawRelativePath)
            val lastSlash = fullRelPath.lastIndexOf('/')
            val parentRelPath = if (lastSlash >= 0) fullRelPath.substring(0, lastSlash) else ""
            val fileName = if (lastSlash >= 0) fullRelPath.substring(lastSlash + 1) else fullRelPath
            validateEntryName(fileName)

            val projectRoot = requireInsideDir(projectsRootDir, File(project.path))
            val parentDir = if (parentRelPath.isEmpty()) {
                projectRoot
            } else {
                ZipUtils.resolveInsideDir(projectRoot, parentRelPath)
            }
            val target = ZipUtils.resolveInsideDir(projectRoot, fullRelPath)
            if (target.exists()) {
                if (target.isDirectory) {
                    throw EntryAlreadyExistsException(
                        "Cannot create file '$fullRelPath': a folder with that name already exists.",
                    )
                }
                throw EntryAlreadyExistsException("'$fullRelPath' already exists.")
            }
            if (!parentDir.exists() && !parentDir.mkdirs()) {
                throw IOException("Could not create parent folders for '$fullRelPath'.")
            }
            if (!parentDir.isDirectory) {
                throw EntryAlreadyExistsException("Parent path '$parentRelPath' is not a folder.")
            }
            val content = initialContent ?: defaultContentForPath(fileName)
            target.writeText(content, Charsets.UTF_8)
            projectRoot.setLastModified(System.currentTimeMillis())
            val canonicalRel = target.relativeTo(projectRoot).invariantSeparatorsPath
            ProjectFileNode(
                id = target.absolutePath,
                name = fileName,
                relativePath = canonicalRel,
                isDirectory = false,
                sizeBytes = target.length(),
            )
        }
    }

    /**
     * Creates a folder (and any missing parent directories) at a relative path (e.g. `scripts/ui/screens`).
     * Rejects paths whose final segment has a file extension or is a dotfile.
     * Throws [EntryAlreadyExistsException] if a file or folder already exists at the resolved path.
     */
    suspend fun createFolderAtPath(
        project: ActiveProject,
        parentRelativePath: String,
        rawRelativePath: String,
    ): Result<ProjectFileNode> = withContext(Dispatchers.IO) {
        runCatching {
            val fullRelPath = resolveRelativeProjectPath(parentRelativePath, rawRelativePath)
            val folderName = fullRelPath.substringAfterLast('/')
            if (isFileSegment(folderName)) {
                throw IllegalArgumentException(
                    "Cannot create folder '$fullRelPath': final segment '$folderName' has a file extension.",
                )
            }
            val projectRoot = requireInsideDir(projectsRootDir, File(project.path))
            val target = ZipUtils.resolveInsideDir(projectRoot, fullRelPath)
            if (target.exists()) {
                val kind = if (target.isDirectory) "Folder" else "File"
                throw EntryAlreadyExistsException("$kind '$fullRelPath' already exists.")
            }
            if (!target.mkdirs()) {
                throw IOException("Could not create folder '$fullRelPath'.")
            }
            projectRoot.setLastModified(System.currentTimeMillis())
            val canonicalRel = target.relativeTo(projectRoot).invariantSeparatorsPath
            ProjectFileNode(
                id = target.absolutePath,
                name = target.name,
                relativePath = canonicalRel,
                isDirectory = true,
            )
        }
    }

    /**
     * Creates a file or folder by classifying the final path segment:
     * - Extension or dotfile (e.g. `.gd`, `.tscn`, `.json`, `.svg`, `.ogg`, `.godot`, `.gitignore`) -> file
     * - No extension -> folder
     */
    suspend fun createEntryAtPath(
        project: ActiveProject,
        parentRelativePath: String,
        rawRelativePath: String,
        initialContent: String? = null,
    ): Result<ProjectFileNode> {
        val resolved = runCatching {
            resolveRelativeProjectPath(parentRelativePath, rawRelativePath)
        }.getOrElse { return Result.failure(it) }
        return if (isFileRelativePath(resolved)) {
            createFileAtPath(project, parentRelativePath, rawRelativePath, initialContent)
        } else {
            createFolderAtPath(project, parentRelativePath, rawRelativePath)
        }
    }

    suspend fun renameNode(node: ProjectFileNode, newName: String): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val cleanName = validateEntryName(newName)
            val oldFile = requireInsideDir(projectsRootDir, File(node.id))
            val parentDir = oldFile.parentFile ?: throw IOException("Invalid parent directory.")
            val target = requireInsideDir(projectsRootDir, File(parentDir, cleanName))
            if (target.canonicalPath == oldFile.canonicalPath) return@runCatching oldFile.absolutePath
            if (target.exists()) throw IOException("'$cleanName' already exists.")
            if (!oldFile.renameTo(target)) throw IOException("Rename failed.")
            touchProjectRoot(target)
            target.absolutePath
        }
    }

    suspend fun deleteNode(node: ProjectFileNode): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val target = requireInsideDir(projectsRootDir, File(node.id))
            if (target.exists() && !target.deleteRecursively()) {
                throw IOException("Failed to delete '${node.name}'.")
            }
        }
    }

    fun flattenFiles(nodes: List<ProjectFileNode>): List<ProjectFileNode> {
        val out = mutableListOf<ProjectFileNode>()
        fun walk(list: List<ProjectFileNode>) {
            for (n in list) {
                if (n.isDirectory) walk(n.children) else out.add(n)
            }
        }
        walk(nodes)
        return out
    }

    private fun touchProjectRoot(file: File) {
        val rootPath = projectsRootDir.canonicalPath.trimEnd(File.separatorChar) + File.separatorChar
        var cur: File? = file.canonicalFile.parentFile
        while (cur != null && (cur.path + File.separatorChar).startsWith(rootPath)) {
            if (cur.parentFile?.canonicalPath == projectsRootDir.canonicalPath) {
                cur.setLastModified(System.currentTimeMillis())
                break
            }
            cur = cur.parentFile
        }
    }

    private fun scanDirectory(root: File, current: File): List<ProjectFileNode> {
        val entries = current.listFiles().orEmpty()
            .filterNot { it.name == ".godot" || it.name == ".git" || it.name.startsWith(IMPORT_STAGING_PREFIX) }
            .sortedWith(compareByDescending<File> { it.isDirectory }.thenBy { it.name.lowercase() })

        return entries.map { f ->
            val rel = f.relativeTo(root).invariantSeparatorsPath
            if (f.isDirectory) {
                ProjectFileNode(
                    id = f.absolutePath,
                    name = f.name,
                    relativePath = rel,
                    isDirectory = true,
                    children = scanDirectory(root, f),
                )
            } else {
                ProjectFileNode(
                    id = f.absolutePath,
                    name = f.name,
                    relativePath = rel,
                    isDirectory = false,
                    sizeBytes = f.length(),
                )
            }
        }
    }

    private suspend fun copyDocumentTree(
        srcDir: DocumentFile,
        dstDir: File,
        onFileCopied: (String) -> Unit,
    ) {
        for (child in srcDir.listFiles()) {
            currentCoroutineContext().ensureActive()
            val rawName = child.name ?: continue
            if (rawName in ZipUtils.IMPORT_JUNK_DIRS || rawName.startsWith(IMPORT_STAGING_PREFIX)) continue
            val safeName = validateEntryName(rawName)
            if (child.isDirectory) {
                val sub = requireInsideDir(dstDir, File(dstDir, safeName))
                sub.mkdirs()
                copyDocumentTree(child, sub, onFileCopied)
            } else {
                val outFile = requireInsideDir(dstDir, File(dstDir, safeName))
                context.contentResolver.openInputStream(child.uri)?.use { input ->
                    outFile.outputStream().use { output -> input.copyTo(output) }
                } ?: throw IOException("Could not read '$safeName'.")
                onFileCopied(safeName)
            }
        }
    }

    private fun writeTemplateFiles(dir: File, name: String, template: ProjectTemplate) {
        templateFileMap(name, template).forEach { (relPath, content) ->
            val file = File(dir, relPath)
            file.parentFile?.mkdirs()
            file.writeText(content, Charsets.UTF_8)
        }
    }

    private fun templateFileMap(projectName: String, template: ProjectTemplate): Map<String, String> {
        val dollar = '$'
        val projectGodot = """
            ; Engine configuration file.
            ; Created by GDScript Pad on Android.
            config_version=5

            [application]
            config/name="$projectName"
            config/icon="res://icon.svg"
            run/main_scene="res://main.tscn"
            config/features=PackedStringArray("4.4", "GL Compatibility")

            [display]
            window/size/viewport_width=720
            window/size/viewport_height=1280
            window/stretch/mode="canvas_items"

            [rendering]
            renderer/rendering_method="gl_compatibility"
            renderer/rendering_method.mobile="gl_compatibility"
            environment/defaults/default_clear_color=Color(0.043, 0.055, 0.078, 1)
        """.trimIndent()

        val iconSvg = """
            <svg xmlns="http://www.w3.org/2000/svg" width="128" height="128" viewBox="0 0 128 128">
              <rect width="128" height="128" rx="28" fill="#0B0E14"/>
              <path d="M40 42 L20 64 L40 86" fill="none" stroke="#FF2E63" stroke-width="10" stroke-linecap="round" stroke-linejoin="round"/>
              <path d="M88 42 L108 64 L88 86" fill="none" stroke="#FF2E63" stroke-width="10" stroke-linecap="round" stroke-linejoin="round"/>
              <polygon points="52,42 84,64 52,86" fill="#22C55E"/>
            </svg>
        """.trimIndent()

        val (mainTscn, mainGd) = when (template) {
            ProjectTemplate.EMPTY -> {
                """
                    [gd_scene load_steps=2 format=3]

                    [ext_resource type="Script" path="res://scripts/main.gd" id="1_main"]

                    [node name="Main" type="Node"]
                    script = ExtResource("1_main")
                """.trimIndent() to """
                    extends Node

                    func _ready() -> void:
                        print("[GDScript Pad] Empty project ready: $projectName")
                """.trimIndent()
            }
            ProjectTemplate.SCENE_2D -> {
                """
                    [gd_scene load_steps=2 format=3]

                    [ext_resource type="Script" path="res://scripts/main.gd" id="1_main"]

                    [node name="Main" type="Node2D"]
                    script = ExtResource("1_main")

                    [node name="CanvasLayer" type="CanvasLayer" parent="."]

                    [node name="TitleLabel" type="Label" parent="CanvasLayer"]
                    anchors_preset = 5
                    anchor_left = 0.5
                    anchor_right = 0.5
                    offset_left = -220.0
                    offset_top = 180.0
                    offset_right = 220.0
                    offset_bottom = 260.0
                    text = "$projectName"
                    horizontal_alignment = 1
                    vertical_alignment = 1

                    [node name="PulseButton" type="Button" parent="CanvasLayer"]
                    anchors_preset = 8
                    anchor_left = 0.5
                    anchor_top = 0.5
                    anchor_right = 0.5
                    anchor_bottom = 0.5
                    offset_left = -120.0
                    offset_top = -36.0
                    offset_right = 120.0
                    offset_bottom = 36.0
                    text = "Tap to Pulse"
                """.trimIndent() to """
                    extends Node2D

                    @onready var title_label: Label = ${dollar}CanvasLayer/TitleLabel
                    @onready var pulse_button: Button = ${dollar}CanvasLayer/PulseButton

                    @export var pulse_speed: float = 2.6
                    @export var accent_color: Color = Color("#FF2E63")

                    var tap_count: int = 0
                    var elapsed: float = 0.0

                    func _ready() -> void:
                        print("[GDScript Pad] 2D Scene ready!")
                        pulse_button.pressed.connect(_on_pulse_pressed)
                        _update_title()

                    func _process(delta: float) -> void:
                        elapsed += delta * pulse_speed
                        var wave: float = (sin(elapsed) + 1.0) * 0.5
                        var s: float = lerp(0.95, 1.06, wave)
                        pulse_button.scale = Vector2(s, s)
                        title_label.modulate = Color.WHITE.lerp(accent_color, wave * 0.35)

                    func _on_pulse_pressed() -> void:
                        tap_count += 1
                        print("Pulse tap count: ", tap_count)
                        _update_title()

                    func _update_title() -> void:
                        title_label.text = "$projectName\nTaps: %d" % tap_count
                """.trimIndent()
            }
            ProjectTemplate.CONTROL_UI -> {
                """
                    [gd_scene load_steps=2 format=3]

                    [ext_resource type="Script" path="res://scripts/main.gd" id="1_main"]

                    [node name="Main" type="Control"]
                    layout_mode = 3
                    anchors_preset = 15
                    anchor_right = 1.0
                    anchor_bottom = 1.0
                    script = ExtResource("1_main")

                    [node name="CenterContainer" type="CenterContainer" parent="."]
                    layout_mode = 1
                    anchors_preset = 15
                    anchor_right = 1.0
                    anchor_bottom = 1.0

                    [node name="VBox" type="VBoxContainer" parent="CenterContainer"]
                    layout_mode = 2
                    theme_override_constants/separation = 16

                    [node name="StatusLabel" type="Label" parent="CenterContainer/VBox"]
                    layout_mode = 2
                    text = "$projectName Control UI"
                    horizontal_alignment = 1

                    [node name="ActionButton" type="Button" parent="CenterContainer/VBox"]
                    custom_minimum_size = Vector2(220, 56)
                    layout_mode = 2
                    text = "Press Me"
                """.trimIndent() to """
                    extends Control

                    @onready var status_label: Label = ${dollar}CenterContainer/VBox/StatusLabel
                    @onready var action_button: Button = ${dollar}CenterContainer/VBox/ActionButton

                    var clicks: int = 0

                    func _ready() -> void:
                        print("[GDScript Pad] Control UI ready!")
                        action_button.pressed.connect(_on_action_pressed)

                    func _on_action_pressed() -> void:
                        clicks += 1
                        status_label.text = "Clicked %d times" % clicks
                        print("UI button clicked: ", clicks)
                """.trimIndent()
            }
        }

        return linkedMapOf(
            "project.godot" to projectGodot,
            "icon.svg" to iconSvg,
            "main.tscn" to mainTscn,
            "scripts/main.gd" to mainGd,
        )
    }
}
