package com.example.data

import androidx.compose.runtime.Immutable

enum class SyntaxLanguage(val label: String) {
    GDSCRIPT("GDScript"),
    TSCN("TSCN Scene"),
    TRES("TRES Resource"),
    JSON("JSON"),
    INI("Config / INI"),
    SHADER("GDShader"),
    TEXT("Plain Text");

    companion object {
        fun fromFileName(name: String): SyntaxLanguage {
            val lower = name.lowercase()
            return when {
                lower == "project.godot" || lower.endsWith(".cfg") || lower.endsWith(".ini") || lower.endsWith(".import") -> INI
                lower.endsWith(".gd") -> GDSCRIPT
                lower.endsWith(".tscn") -> TSCN
                lower.endsWith(".tres") -> TRES
                lower.endsWith(".json") -> JSON
                lower.endsWith(".gdshader") || lower.endsWith(".shader") -> SHADER
                else -> TEXT
            }
        }

        fun isEditableText(name: String): Boolean {
            val lower = name.lowercase()
            val binaryExtensions = listOf(
                ".png", ".jpg", ".jpeg", ".webp", ".bmp", ".ico", ".gif", ".tga", ".ktx", ".dds",
                ".ogg", ".wav", ".mp3", ".flac", ".sample", ".mp4", ".webm", ".ogv",
                ".ttf", ".otf", ".woff", ".woff2",
                ".glb", ".gltf", ".obj", ".fbx", ".blend", ".mesh",
                ".ctex", ".res", ".scn", ".pck", ".zip", ".rar", ".7z",
                ".apk", ".aab", ".so", ".dll", ".exe", ".dylib", ".wasm", ".dex", ".jar",
                ".bin", ".exr", ".hdr", ".pdf",
            )
            return binaryExtensions.none { lower.endsWith(it) }
        }
    }
}

@Immutable
data class ProjectFileNode(
    val id: String,
    val name: String,
    val relativePath: String,
    val isDirectory: Boolean,
    val children: List<ProjectFileNode> = emptyList(),
    val language: SyntaxLanguage = SyntaxLanguage.fromFileName(name),
    val isTextEditable: Boolean = !isDirectory && SyntaxLanguage.isEditableText(name),
    val sizeBytes: Long = 0L,
)

@Immutable
data class ProjectSummary(
    val name: String,
    val path: String,
    val lastModifiedMillis: Long,
    val hasProjectGodot: Boolean,
    val engineVersion: String? = null,
    val rootRelativePath: String? = null,
)

@Immutable
data class ActiveProject(
    val name: String,
    val path: String,
    val hasProjectGodot: Boolean,
    val engineVersion: String?,
    val files: List<ProjectFileNode>,
    val resolvedRootRelativePath: String? = null,
    val detectedRootName: String? = null,
    val candidateProjectRoots: List<String> = emptyList(),
)

@Immutable
data class ImportProgress(
    val projectName: String,
    val copiedFiles: Int,
    val currentFile: String,
)

@Immutable
data class UndoSnapshot(
    val text: String,
    val cursorIndex: Int,
)

@Immutable
data class EditorTab(
    val id: String,
    val name: String,
    val relativePath: String,
    val content: String,
    val savedContent: String,
    val cursorIndex: Int = 0,
    val selectionEnd: Int = 0,
    val language: SyntaxLanguage = SyntaxLanguage.fromFileName(name),
    val undoStack: List<UndoSnapshot> = emptyList(),
    val redoStack: List<UndoSnapshot> = emptyList(),
) {
    val isDirty: Boolean get() = content != savedContent
    val canUndo: Boolean get() = undoStack.isNotEmpty()
    val canRedo: Boolean get() = redoStack.isNotEmpty()
}

enum class ProjectTemplate(val label: String, val description: String) {
    EMPTY("Empty", "Bare project.godot + root Node"),
    SCENE_2D("2D Scene", "Pulsing Node2D with CanvasLayer UI"),
    CONTROL_UI("Control UI", "Responsive touch-friendly UI layout"),
}

@Immutable
data class FindReplaceState(
    val visible: Boolean = false,
    val query: String = "",
    val replacement: String = "",
    val useRegex: Boolean = false,
    val caseSensitive: Boolean = false,
    val activeMatchIndex: Int = 0,
    val matches: List<IntRange> = emptyList(),
    val regexError: String? = null,
)

enum class LogLevel { INFO, WARNING, ERROR, STDOUT }

@Immutable
data class ConsoleLogEntry(
    val id: Long = System.nanoTime(),
    val timestamp: String,
    val level: LogLevel,
    val tag: String,
    val message: String,
)

enum class PreviewOrientationMode(val id: String, val label: String) {
    PORTRAIT("portrait", "Portrait"),
    FOLLOW_PROJECT("follow_project", "Follow project"),
    AUTO_ROTATE("auto_rotate", "Auto-rotate");

    companion object {
        fun fromId(id: String?): PreviewOrientationMode =
            entries.firstOrNull { it.id == id } ?: PORTRAIT
    }
}

@Immutable
data class EditorPreferences(
    val autoSaveEnabled: Boolean = false,
    val fontSizeSp: Float = 14f,
    val showLineNumbers: Boolean = true,
    val wordWrap: Boolean = false,
    val previewOrientation: PreviewOrientationMode = PreviewOrientationMode.PORTRAIT,
)
