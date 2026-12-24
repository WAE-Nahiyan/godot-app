package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.FolderZip
import androidx.compose.material.icons.rounded.IosShare
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import kotlinx.coroutines.delay
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.ConsoleLogEntry
import com.example.data.EditorPreferences
import com.example.data.LogLevel
import com.example.data.ProjectFileNode
import com.example.data.ProjectRepository
import com.example.data.ProjectSummary
import com.example.data.ProjectTemplate
import com.example.ui.components.PillButton
import com.example.ui.components.PillButtonVariant
import com.example.ui.components.PillIconButton
import com.example.ui.theme.GDScriptPadTheme
import com.example.ui.theme.JetBrainsMonoFontFamily

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EditorModalsHost(
    state: EditorUiState,
    onDismiss: () -> Unit,
    onImportZip: () -> Unit,
    onImportFolder: () -> Unit,
    onShareExportZip: (ProjectSummary) -> Unit,
    onSaveExportToDownloads: (ProjectSummary) -> Unit,
    onCreateProject: (name: String, template: ProjectTemplate) -> Unit,
    onRenameProject: (ProjectSummary, newName: String) -> Unit,
    onDeleteProject: (ProjectSummary) -> Unit,
    onConfirmRunDespiteMismatch: () -> Unit,
    onCreateFile: (parentRelPath: String, name: String) -> Unit,
    onCreateFolder: (parentRelPath: String, name: String) -> Unit,
    onRenameNode: (ProjectFileNode, newName: String) -> Unit,
    onDeleteNode: (ProjectFileNode) -> Unit,
    onSaveAndCloseTab: (String) -> Unit,
    onDiscardAndCloseTab: (String) -> Unit,
    onClearConsole: () -> Unit,
    onSetAutoSave: (Boolean) -> Unit,
    onSetFontSize: (Float) -> Unit,
    onSetShowLineNumbers: (Boolean) -> Unit,
    onSetWordWrap: (Boolean) -> Unit,
) {
    val tokens = GDScriptPadTheme.tokens

    when (val modal = state.activeModal) {
        EditorModal.None -> Unit

        EditorModal.ImportSourcePicker -> {
            ImportSourceDialog(
                onImportZip = {
                    onDismiss()
                    onImportZip()
                },
                onImportFolder = {
                    onDismiss()
                    onImportFolder()
                },
                onDismiss = onDismiss,
            )
        }

        is EditorModal.ExportOptions -> {
            ExportOptionsDialog(
                project = modal.project,
                onShareZip = { onShareExportZip(modal.project) },
                onSaveToDownloads = { onSaveExportToDownloads(modal.project) },
                onDismiss = onDismiss,
            )
        }

        EditorModal.NewProject -> {
            NewProjectDialog(
                onCreate = onCreateProject,
                onDismiss = onDismiss,
            )
        }

        EditorModal.Console -> {
            ModalBottomSheet(
                onDismissRequest = onDismiss,
                containerColor = tokens.surfaceElevated,
            ) {
                ConsoleLogsSheet(
                    logs = state.consoleLogs,
                    onClear = onClearConsole,
                )
            }
        }

        EditorModal.Settings -> {
            ModalBottomSheet(
                onDismissRequest = onDismiss,
                containerColor = tokens.surfaceElevated,
            ) {
                EditorSettingsSheet(
                    preferences = state.preferences,
                    onSetAutoSave = onSetAutoSave,
                    onSetFontSize = onSetFontSize,
                    onSetShowLineNumbers = onSetShowLineNumbers,
                    onSetWordWrap = onSetWordWrap,
                )
            }
        }

        is EditorModal.NewFile -> {
            PathPromptDialog(
                title = "New File",
                subtitle = if (modal.parentRelativePath.isBlank()) "Create in project root" else "Create inside ${modal.parentRelativePath}/",
                hint = "Use / to create folders, e.g. scripts/ui/ui_styles.gd",
                placeholder = "scripts/ui/ui_styles.gd",
                initialValue = "new_script.gd",
                parentRelativePath = modal.parentRelativePath,
                existingNodes = state.project?.files.orEmpty(),
                confirmLabel = "Create",
                onConfirm = { onCreateFile(modal.parentRelativePath, it) },
                onDismiss = onDismiss,
            )
        }

        is EditorModal.NewFolder -> {
            PathPromptDialog(
                title = "New Folder",
                subtitle = if (modal.parentRelativePath.isBlank()) "Create in project root" else "Create inside ${modal.parentRelativePath}/",
                hint = "Use / to create folders, e.g. scripts/ui/ui_styles.gd",
                placeholder = "scripts/ui/screens",
                initialValue = "scenes",
                parentRelativePath = modal.parentRelativePath,
                existingNodes = state.project?.files.orEmpty(),
                confirmLabel = "Create",
                onConfirm = { onCreateFolder(modal.parentRelativePath, it) },
                onDismiss = onDismiss,
            )
        }

        is EditorModal.RenameNode -> {
            TextPromptDialog(
                title = "Rename",
                subtitle = "Rename '${modal.node.name}'",
                initialValue = modal.node.name,
                confirmLabel = "Rename",
                onConfirm = { onRenameNode(modal.node, it) },
                onDismiss = onDismiss,
            )
        }

        is EditorModal.RenameProject -> {
            TextPromptDialog(
                title = "Rename Project",
                subtitle = "Rename folder '${modal.project.name}'",
                initialValue = modal.project.name,
                confirmLabel = "Rename",
                onConfirm = { onRenameProject(modal.project, it) },
                onDismiss = onDismiss,
            )
        }

        is EditorModal.ConfirmDeleteNode -> {
            AlertDialog(
                onDismissRequest = onDismiss,
                containerColor = tokens.surfaceElevated,
                title = { Text("Delete '${modal.node.name}'?", color = tokens.textPrimary) },
                text = {
                    Text(
                        if (modal.node.isDirectory) "This deletes the folder and all files inside it."
                        else "This file will be permanently removed from your project.",
                        color = tokens.textSecondary,
                    )
                },
                confirmButton = {
                    PillButton(
                        text = "Delete",
                        variant = PillButtonVariant.Danger,
                        onClick = { onDeleteNode(modal.node) },
                    )
                },
                dismissButton = {
                    PillButton(
                        text = "Cancel",
                        variant = PillButtonVariant.Ghost,
                        onClick = onDismiss,
                    )
                },
            )
        }

        is EditorModal.ConfirmDeleteProject -> {
            AlertDialog(
                onDismissRequest = onDismiss,
                containerColor = tokens.surfaceElevated,
                title = { Text("Delete '${modal.project.name}'?", color = tokens.textPrimary) },
                text = {
                    Text(
                        "This permanently deletes the project folder inside app storage. Export a ZIP first if you want a backup.",
                        color = tokens.textSecondary,
                    )
                },
                confirmButton = {
                    PillButton(
                        text = "Delete",
                        variant = PillButtonVariant.Danger,
                        onClick = { onDeleteProject(modal.project) },
                        testTag = "confirm_delete_project_button",
                    )
                },
                dismissButton = {
                    PillButton(
                        text = "Cancel",
                        variant = PillButtonVariant.Ghost,
                        onClick = onDismiss,
                    )
                },
            )
        }

        is EditorModal.VersionMismatchWarning -> {
            AlertDialog(
                onDismissRequest = onDismiss,
                containerColor = tokens.surfaceElevated,
                icon = { Icon(Icons.Rounded.WarningAmber, null, tint = tokens.accentWarning) },
                title = { Text("Godot version mismatch", color = tokens.textPrimary) },
                text = {
                    Text(
                        "This project targets Godot ${modal.detectedVersion}, while the embedded preview runtime is Godot ${modal.embeddedVersion}. Scripts or scenes may fail to load.",
                        color = tokens.textSecondary,
                    )
                },
                confirmButton = {
                    PillButton(
                        text = "Run Anyway",
                        variant = PillButtonVariant.Primary,
                        onClick = onConfirmRunDespiteMismatch,
                        testTag = "run_anyway_button",
                    )
                },
                dismissButton = {
                    PillButton(
                        text = "Cancel",
                        variant = PillButtonVariant.Ghost,
                        onClick = onDismiss,
                    )
                },
            )
        }

        is EditorModal.UnsavedCloseTab -> {
            AlertDialog(
                onDismissRequest = onDismiss,
                containerColor = tokens.surfaceElevated,
                title = { Text("Unsaved changes", color = tokens.textPrimary) },
                text = { Text("Save changes to '${modal.tab.name}' before closing?", color = tokens.textSecondary) },
                confirmButton = {
                    PillButton(
                        text = "Save",
                        variant = PillButtonVariant.Primary,
                        onClick = { onSaveAndCloseTab(modal.tab.id) },
                    )
                },
                dismissButton = {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        PillButton(
                            text = "Discard",
                            variant = PillButtonVariant.Danger,
                            onClick = { onDiscardAndCloseTab(modal.tab.id) },
                        )
                        PillButton(
                            text = "Cancel",
                            variant = PillButtonVariant.Ghost,
                            onClick = onDismiss,
                        )
                    }
                },
            )
        }
    }
}

@Composable
private fun ImportSourceDialog(
    onImportZip: () -> Unit,
    onImportFolder: () -> Unit,
    onDismiss: () -> Unit,
) {
    val tokens = GDScriptPadTheme.tokens
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = tokens.surfaceElevated,
        title = { Text("Import Godot Project", color = tokens.textPrimary) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = "Choose how to import your project into app-owned storage.",
                    style = MaterialTheme.typography.bodySmall,
                    color = tokens.textSecondary,
                )
                Spacer(Modifier.height(2.dp))
                PillButton(
                    text = "Import from .zip",
                    icon = Icons.Rounded.FolderZip,
                    variant = PillButtonVariant.Primary,
                    onClick = onImportZip,
                    modifier = Modifier.fillMaxWidth(),
                    testTag = "import_zip_option",
                )
                PillButton(
                    text = "Import from Folder",
                    icon = Icons.Rounded.FolderOpen,
                    variant = PillButtonVariant.Secondary,
                    onClick = onImportFolder,
                    modifier = Modifier.fillMaxWidth(),
                    testTag = "import_folder_option",
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = "ZIP archives are validated against path traversal, stripped of a single wrapper folder, and extracted atomically (max 10,000 entries / 512 MB).",
                    style = MaterialTheme.typography.labelSmall,
                    color = tokens.textSecondary,
                )
            }
        },
        confirmButton = {},
        dismissButton = {
            PillButton(
                text = "Cancel",
                variant = PillButtonVariant.Ghost,
                onClick = onDismiss,
            )
        },
    )
}

@Composable
private fun ExportOptionsDialog(
    project: ProjectSummary,
    onShareZip: () -> Unit,
    onSaveToDownloads: () -> Unit,
    onDismiss: () -> Unit,
) {
    val tokens = GDScriptPadTheme.tokens
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = tokens.surfaceElevated,
        title = { Text("Export '${project.name}'", color = tokens.textPrimary) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = "Packages project files into a portable ZIP archive (excluding .git and staging dirs).",
                    style = MaterialTheme.typography.bodySmall,
                    color = tokens.textSecondary,
                )
                Spacer(Modifier.height(2.dp))
                PillButton(
                    text = "Share ZIP",
                    icon = Icons.Rounded.IosShare,
                    variant = PillButtonVariant.Primary,
                    onClick = onShareZip,
                    modifier = Modifier.fillMaxWidth(),
                    testTag = "export_share_zip_option",
                )
                PillButton(
                    text = "Save to Downloads",
                    icon = Icons.Rounded.Download,
                    variant = PillButtonVariant.Secondary,
                    onClick = onSaveToDownloads,
                    modifier = Modifier.fillMaxWidth(),
                    testTag = "export_save_downloads_option",
                )
            }
        },
        confirmButton = {},
        dismissButton = {
            PillButton(
                text = "Cancel",
                variant = PillButtonVariant.Ghost,
                onClick = onDismiss,
            )
        },
    )
}

@Composable
private fun NewProjectDialog(
    onCreate: (name: String, template: ProjectTemplate) -> Unit,
    onDismiss: () -> Unit,
) {
    val tokens = GDScriptPadTheme.tokens
    var name by remember { mutableStateOf("MyGodotGame") }
    var selectedTemplate by remember { mutableStateOf(ProjectTemplate.SCENE_2D) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = tokens.surfaceElevated,
        title = { Text("New Godot Project", color = tokens.textPrimary) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Project name") },
                    singleLine = true,
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("new_project_name_input"),
                )
                Text(
                    text = "Template",
                    style = MaterialTheme.typography.labelLarge,
                    color = tokens.textSecondary,
                )
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    ProjectTemplate.entries.forEach { template ->
                        val active = template == selectedTemplate
                        Surface(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(50))
                                .clickable { selectedTemplate = template }
                                .testTag("template_${template.name.lowercase()}"),
                            shape = RoundedCornerShape(50),
                            color = if (active) tokens.accentPrimary.copy(alpha = 0.18f) else tokens.surfaceSecondary,
                            border = BorderStroke(1.dp, if (active) tokens.accentPrimary else tokens.borderSubtle),
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = template.label,
                                        style = MaterialTheme.typography.titleSmall,
                                        color = tokens.textPrimary,
                                    )
                                    Text(
                                        text = template.description,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = tokens.textSecondary,
                                    )
                                }
                                if (active) {
                                    Icon(
                                        imageVector = Icons.Rounded.CheckCircle,
                                        contentDescription = null,
                                        tint = tokens.accentPrimary,
                                        modifier = Modifier.size(20.dp),
                                    )
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            PillButton(
                text = "Create",
                enabled = name.isNotBlank(),
                onClick = { onCreate(name.trim(), selectedTemplate) },
                testTag = "confirm_create_project_button",
            )
        },
        dismissButton = {
            PillButton(
                text = "Cancel",
                variant = PillButtonVariant.Ghost,
                onClick = onDismiss,
            )
        },
    )
}

@Composable
private fun ConsoleLogsSheet(
    logs: List<ConsoleLogEntry>,
    onClear: () -> Unit,
) {
    val tokens = GDScriptPadTheme.tokens
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
            .padding(bottom = 24.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier
                    .size(8.dp)
                    .background(
                        if (logs.any { it.level == LogLevel.ERROR }) tokens.accentError else tokens.accentSuccess,
                        CircleShape,
                    ),
            )
            Spacer(Modifier.width(8.dp))
            Text("Godot Console (${logs.size})", style = MaterialTheme.typography.titleMedium, color = tokens.textPrimary, modifier = Modifier.weight(1f))
            PillIconButton(
                icon = Icons.Rounded.DeleteSweep,
                contentDescription = "Clear console logs",
                visualSize = 36.dp,
                iconSize = 18.dp,
                onClick = onClear,
            )
        }
        Spacer(Modifier.height(10.dp))
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 160.dp, max = 320.dp),
            shape = RoundedCornerShape(16.dp),
            color = tokens.editorGutter,
            border = BorderStroke(1.dp, tokens.borderSubtle),
        ) {
            LazyColumn(
                modifier = Modifier.padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                if (logs.isEmpty()) {
                    item {
                        Text(
                            "No runtime logs captured yet. Tap Run to preview your project.",
                            fontFamily = JetBrainsMonoFontFamily,
                            fontSize = 12.sp,
                            color = tokens.textSecondary,
                        )
                    }
                } else {
                    items(logs, key = { it.id }) { log ->
                        val color = when (log.level) {
                            LogLevel.ERROR -> tokens.accentError
                            LogLevel.WARNING -> tokens.accentWarning
                            LogLevel.INFO -> tokens.accentInfo
                            LogLevel.STDOUT -> tokens.textPrimary
                        }
                        Text(
                            text = "[${log.timestamp}] ${log.tag}: ${log.message}",
                            fontFamily = JetBrainsMonoFontFamily,
                            fontSize = 11.sp,
                            lineHeight = 16.sp,
                            color = color,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun EditorSettingsSheet(
    preferences: EditorPreferences,
    onSetAutoSave: (Boolean) -> Unit,
    onSetFontSize: (Float) -> Unit,
    onSetShowLineNumbers: (Boolean) -> Unit,
    onSetWordWrap: (Boolean) -> Unit,
) {
    val tokens = GDScriptPadTheme.tokens
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp)
            .padding(bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Text("Editor Preferences", style = MaterialTheme.typography.titleMedium, color = tokens.textPrimary)

        Column {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("Font size", style = MaterialTheme.typography.bodyMedium, color = tokens.textPrimary)
                Text(
                    "${preferences.fontSizeSp.toInt()} sp",
                    style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
                    color = tokens.accentPrimary,
                )
            }
            Slider(
                value = preferences.fontSizeSp,
                onValueChange = onSetFontSize,
                valueRange = 10f..22f,
                colors = SliderDefaults.colors(
                    thumbColor = tokens.accentPrimary,
                    activeTrackColor = tokens.accentPrimary,
                ),
            )
        }

        PreferenceSwitchRow("Auto-save (debounced 1.2s)", preferences.autoSaveEnabled, onSetAutoSave)
        PreferenceSwitchRow("Show line numbers", preferences.showLineNumbers, onSetShowLineNumbers)
        PreferenceSwitchRow("Word wrap", preferences.wordWrap, onSetWordWrap)
    }
}

@Composable
private fun PreferenceSwitchRow(
    label: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    val tokens = GDScriptPadTheme.tokens
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, style = MaterialTheme.typography.bodyMedium, color = tokens.textPrimary, modifier = Modifier.weight(1f))
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = tokens.textPrimary,
                checkedTrackColor = tokens.accentPrimary,
            ),
        )
    }
}

@Composable
private fun TextPromptDialog(
    title: String,
    subtitle: String,
    initialValue: String,
    confirmLabel: String,
    onConfirm: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val tokens = GDScriptPadTheme.tokens
    var value by remember { mutableStateOf(initialValue) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = tokens.surfaceElevated,
        title = { Text(title, color = tokens.textPrimary) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(subtitle, style = MaterialTheme.typography.bodySmall, color = tokens.textSecondary)
                OutlinedTextField(
                    value = value,
                    onValueChange = { value = it },
                    singleLine = true,
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("prompt_dialog_input"),
                )
            }
        },
        confirmButton = {
            PillButton(
                text = confirmLabel,
                enabled = value.isNotBlank(),
                onClick = { onConfirm(value.trim()) },
                testTag = "prompt_dialog_confirm",
            )
        },
        dismissButton = {
            PillButton(
                text = "Cancel",
                variant = PillButtonVariant.Ghost,
                onClick = onDismiss,
            )
        },
    )
}

@Composable
private fun PathPromptDialog(
    title: String,
    subtitle: String,
    hint: String,
    placeholder: String,
    initialValue: String,
    parentRelativePath: String,
    existingNodes: List<ProjectFileNode>,
    confirmLabel: String,
    onConfirm: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val tokens = GDScriptPadTheme.tokens
    var value by remember { mutableStateOf(initialValue) }
    var debouncedValue by remember { mutableStateOf(initialValue) }
    LaunchedEffect(value) {
        delay(120)
        debouncedValue = value
    }
    val existingPaths = remember(existingNodes) {
        val dirs = mutableSetOf<String>()
        val files = mutableSetOf<String>()
        fun walk(list: List<ProjectFileNode>) {
            for (node in list) {
                if (node.isDirectory) {
                    dirs.add(node.relativePath)
                    walk(node.children)
                } else {
                    files.add(node.relativePath)
                }
            }
        }
        walk(existingNodes)
        dirs to files
    }
    val validation = remember(debouncedValue, parentRelativePath) {
        runCatching {
            ProjectRepository.resolveRelativeProjectPath(parentRelativePath, debouncedValue)
        }
    }
    val resolvedPath = validation.getOrNull()
    val errorText = validation.exceptionOrNull()?.message

    val targetIsFile = remember(resolvedPath) {
        resolvedPath != null && ProjectRepository.isFileRelativePath(resolvedPath)
    }

    val (missingChain, conflictWarning) = remember(resolvedPath, existingPaths, targetIsFile) {
        if (resolvedPath == null) {
            emptyList<String>() to null
        } else {
            val (dirs, files) = existingPaths
            val segments = resolvedPath.split('/').filter { it.isNotEmpty() }
            val chain = mutableListOf<String>()
            var running = ""
            val folderLimit = if (targetIsFile) segments.size - 1 else segments.size
            for (i in 0 until folderLimit) {
                running = if (running.isEmpty()) segments[i] else "$running/${segments[i]}"
                if (running !in dirs) {
                    chain.add("$running/")
                }
            }
            if (targetIsFile && segments.isNotEmpty()) {
                chain.add(segments.last())
            }
            var ancestorFileConflict: String? = null
            var ancestorRunning = ""
            for (i in 0 until (segments.size - 1)) {
                ancestorRunning = if (ancestorRunning.isEmpty()) segments[i] else "$ancestorRunning/${segments[i]}"
                if (ancestorRunning in files) {
                    ancestorFileConflict = "Cannot create inside '$ancestorRunning' — it is a file, not a folder."
                    break
                }
            }
            val conflict = when {
                ancestorFileConflict != null -> ancestorFileConflict
                targetIsFile && resolvedPath in dirs -> "Cannot create file '$resolvedPath': a folder with that name already exists."
                resolvedPath in files -> "Already exists as a file — will not overwrite."
                resolvedPath in dirs -> "Folder '$resolvedPath/' already exists."
                else -> null
            }
            chain to conflict
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = tokens.surfaceElevated,
        title = { Text(title, color = tokens.textPrimary) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(subtitle, style = MaterialTheme.typography.bodySmall, color = tokens.textSecondary)
                OutlinedTextField(
                    value = value,
                    onValueChange = { value = it },
                    singleLine = true,
                    isError = debouncedValue.isNotBlank() && errorText != null,
                    placeholder = { Text(placeholder, color = tokens.textSecondary.copy(alpha = 0.6f)) },
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("prompt_dialog_input"),
                )
                Text(
                    text = hint,
                    style = MaterialTheme.typography.labelSmall,
                    color = tokens.textSecondary,
                )
                if (debouncedValue.isNotBlank() && errorText != null) {
                    Text(
                        text = errorText,
                        style = MaterialTheme.typography.labelSmall,
                        color = tokens.accentError,
                    )
                } else if (conflictWarning != null) {
                    Text(
                        text = conflictWarning,
                        style = MaterialTheme.typography.labelSmall,
                        color = tokens.accentWarning,
                    )
                } else if (resolvedPath != null && missingChain.isNotEmpty()) {
                    val previewKind = if (targetIsFile) "file" else "folder"
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = tokens.surfaceSecondary,
                        border = BorderStroke(1.dp, tokens.borderSubtle),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            text = "Will create $previewKind: ${missingChain.joinToString(" → ")}",
                            fontFamily = JetBrainsMonoFontFamily,
                            style = MaterialTheme.typography.labelSmall,
                            color = tokens.accentInfo,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                        )
                    }
                }
            }
        },
        confirmButton = {
            PillButton(
                text = confirmLabel,
                enabled = value == debouncedValue && resolvedPath != null && conflictWarning == null,
                onClick = { onConfirm(value.trim()) },
                testTag = "prompt_dialog_confirm",
            )
        },
        dismissButton = {
            PillButton(
                text = "Cancel",
                variant = PillButtonVariant.Ghost,
                onClick = onDismiss,
            )
        },
    )
}
