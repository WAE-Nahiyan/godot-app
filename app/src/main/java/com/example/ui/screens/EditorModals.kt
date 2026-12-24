package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.FolderZip
import androidx.compose.material.icons.rounded.IosShare
import androidx.compose.material.icons.rounded.Search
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
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.ConsoleLogEntry
import com.example.data.EditorPreferences
import com.example.data.PreviewOrientationMode
import com.example.data.ProjectFileNode
import com.example.data.ProjectRepository
import com.example.data.ProjectSummary
import com.example.data.ProjectTemplate
import com.example.diagnostics.ConsoleDiagnosticsEngine
import com.example.diagnostics.DiagnosticCategory
import com.example.diagnostics.DiagnosticItem
import com.example.diagnostics.DiagnosticReport
import com.example.diagnostics.DiagnosticRunContext
import com.example.diagnostics.NormalizedSeverity
import com.example.editor.OfflineSmartTools
import com.example.editor.ProjectSearchFileGroup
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
    onSelectProjectRoot: (containerPath: String, rootRelativePath: String) -> Unit,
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
    onDiagnosticFeedback: (category: DiagnosticCategory, helpful: Boolean) -> Unit = { _, _ -> },
    onSaveDiagnosticReport: (report: DiagnosticReport, asJson: Boolean) -> Unit = { _, _ -> },
    onShareDiagnosticReport: (report: DiagnosticReport, asJson: Boolean) -> Unit = { _, _ -> },
    onOpenFileAtLine: (filePath: String, lineNumber: Int) -> Unit = { _, _ -> },
    onSearchProjectText: suspend (query: String, useRegex: Boolean, caseSensitive: Boolean) -> Pair<List<ProjectSearchFileGroup>, String?> = { _, _, _ -> emptyList<ProjectSearchFileGroup>() to null },
    onSetAutoSave: (Boolean) -> Unit,
    onSetFontSize: (Float) -> Unit,
    onSetShowLineNumbers: (Boolean) -> Unit,
    onSetWordWrap: (Boolean) -> Unit,
    onSetPreviewOrientation: (PreviewOrientationMode) -> Unit,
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

        is EditorModal.PickProjectRoot -> {
            PickProjectRootDialog(
                projectName = modal.projectName,
                candidates = modal.candidates,
                onSelect = { relRoot -> onSelectProjectRoot(modal.containerPath, relRoot) },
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
                    persistedReports = state.diagnosticReports,
                    feedbackWeights = state.feedbackWeights,
                    onClear = onClearConsole,
                    onJumpToFileLine = onOpenFileAtLine,
                    onFeedback = onDiagnosticFeedback,
                    onSaveReport = onSaveDiagnosticReport,
                    onShareReport = onShareDiagnosticReport,
                )
            }
        }

        EditorModal.SearchProject -> {
            ModalBottomSheet(
                onDismissRequest = onDismiss,
                containerColor = tokens.surfaceElevated,
            ) {
                ProjectSearchSheet(
                    files = state.project?.files.orEmpty(),
                    onOpenFileAtLine = onOpenFileAtLine,
                    onSearchText = onSearchProjectText,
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
                    onSetPreviewOrientation = onSetPreviewOrientation,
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
private fun PickProjectRootDialog(
    projectName: String,
    candidates: List<String>,
    onSelect: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val tokens = GDScriptPadTheme.tokens
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = tokens.surfaceElevated,
        title = { Text("Select Godot Project Root", color = tokens.textPrimary) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = "Multiple project.godot files were found in '$projectName'. Choose which folder to use as the project root.",
                    style = MaterialTheme.typography.bodySmall,
                    color = tokens.textSecondary,
                )
                candidates.forEachIndexed { idx, relPath ->
                    val label = if (idx == 0 && candidates.size > 1) {
                        "${relPath.trimEnd('/')}/  (Recommended)"
                    } else {
                        "${relPath.trimEnd('/')}/"
                    }
                    PillButton(
                        text = label,
                        icon = Icons.Rounded.FolderOpen,
                        variant = if (idx == 0) PillButtonVariant.Primary else PillButtonVariant.Secondary,
                        onClick = { onSelect(relPath) },
                        modifier = Modifier.fillMaxWidth(),
                        testTag = "pick_root_${relPath.replace('/', '_')}",
                    )
                }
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

private enum class ConsoleFilterTab(val label: String) {
    ALL("All"),
    ERRORS("Errors"),
    WARNINGS("Warnings"),
    INFO("Info"),
    SYSTEM("System"),
    DIAGNOSTICS("Diagnostics"),
}

@Composable
private fun ConsoleLogsSheet(
    logs: List<ConsoleLogEntry>,
    persistedReports: List<DiagnosticReport>,
    feedbackWeights: Map<String, Int>,
    onClear: () -> Unit,
    onJumpToFileLine: (filePath: String, lineNumber: Int) -> Unit,
    onFeedback: (category: DiagnosticCategory, helpful: Boolean) -> Unit,
    onSaveReport: (report: DiagnosticReport, asJson: Boolean) -> Unit,
    onShareReport: (report: DiagnosticReport, asJson: Boolean) -> Unit,
) {
    val tokens = GDScriptPadTheme.tokens
    val clipboard = LocalClipboardManager.current
    var activeTab by remember { mutableStateOf(ConsoleFilterTab.ALL) }
    var expandedDiagId by remember { mutableStateOf<String?>(null) }

    // Live analysis for active logs, falling back to latest persisted report after app restart
    val activeReport = remember(logs, persistedReports, feedbackWeights) {
        if (logs.isNotEmpty()) {
            val baseCtx = persistedReports.firstOrNull()?.context
            ConsoleDiagnosticsEngine.analyze(logs, baseCtx, feedbackWeights)
        } else {
            persistedReports.firstOrNull()
        }
    }
    val allNormalized = activeReport?.normalizedLines.orEmpty()
    val filteredLines = remember(allNormalized, activeTab) {
        when (activeTab) {
            ConsoleFilterTab.ALL -> allNormalized.filter { it.severity != NormalizedSeverity.SYSTEM_NOISE }
            ConsoleFilterTab.ERRORS -> allNormalized.filter { it.severity == NormalizedSeverity.ERROR }
            ConsoleFilterTab.WARNINGS -> allNormalized.filter { it.severity == NormalizedSeverity.WARNING }
            ConsoleFilterTab.INFO -> allNormalized.filter { it.severity == NormalizedSeverity.INFO }
            ConsoleFilterTab.SYSTEM -> allNormalized.filter { it.severity == NormalizedSeverity.SYSTEM_NOISE }
            ConsoleFilterTab.DIAGNOSTICS -> emptyList()
        }
    }
    val rootCause = activeReport?.likelyRootCause

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
            .padding(bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        // Header
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier
                    .size(8.dp)
                    .background(
                        if ((activeReport?.totalErrorCount ?: 0) > 0) tokens.accentError else tokens.accentSuccess,
                        CircleShape,
                    ),
            )
            Spacer(Modifier.width(8.dp))
            Text(
                text = "Godot Console (${activeReport?.totalErrorCount ?: 0} err)",
                style = MaterialTheme.typography.titleMedium,
                color = tokens.textPrimary,
                modifier = Modifier.weight(1f),
            )
            if (activeReport != null) {
                PillIconButton(
                    icon = Icons.Rounded.IosShare,
                    contentDescription = "Share diagnostic report",
                    visualSize = 34.dp,
                    iconSize = 17.dp,
                    onClick = { onShareReport(activeReport, false) },
                )
                PillIconButton(
                    icon = Icons.Rounded.Download,
                    contentDescription = "Save diagnostic JSON",
                    visualSize = 34.dp,
                    iconSize = 17.dp,
                    onClick = { onSaveReport(activeReport, true) },
                )
            }
            PillIconButton(
                icon = Icons.Rounded.DeleteSweep,
                contentDescription = "Clear console logs",
                visualSize = 34.dp,
                iconSize = 17.dp,
                onClick = onClear,
            )
        }

        // Top summary card: Likely cause + confidence
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .clickable(enabled = rootCause != null) {
                    activeTab = ConsoleFilterTab.DIAGNOSTICS
                    expandedDiagId = rootCause?.id
                },
            shape = RoundedCornerShape(14.dp),
            color = if (rootCause != null) tokens.accentWarning.copy(alpha = 0.14f) else tokens.surfaceSecondary,
            border = BorderStroke(
                1.dp,
                if (rootCause != null) tokens.accentWarning.copy(alpha = 0.5f) else tokens.borderSubtle,
            ),
        ) {
            Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
                Text(
                    text = if (rootCause != null) {
                        "Likely cause: ${rootCause.category.label} (confidence ${rootCause.confidenceLabel})"
                    } else {
                        "Likely cause: None — no errors detected"
                    },
                    style = MaterialTheme.typography.labelLarge,
                    color = if (rootCause != null) tokens.accentWarning else tokens.accentSuccess,
                )
                if (rootCause != null) {
                    Text(
                        text = rootCause.fix,
                        style = MaterialTheme.typography.labelSmall,
                        color = tokens.textSecondary,
                    )
                }
            }
        }

        // Filter tabs: All | Errors | Warnings | Info | System | Diagnostics
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            ConsoleFilterTab.entries.forEach { tab ->
                val count = when (tab) {
                    ConsoleFilterTab.ALL -> allNormalized.count { it.severity != NormalizedSeverity.SYSTEM_NOISE }
                    ConsoleFilterTab.ERRORS -> activeReport?.totalErrorCount ?: 0
                    ConsoleFilterTab.WARNINGS -> activeReport?.totalWarningCount ?: 0
                    ConsoleFilterTab.INFO -> allNormalized.count { it.severity == NormalizedSeverity.INFO }
                    ConsoleFilterTab.SYSTEM -> activeReport?.systemNoiseCount ?: 0
                    ConsoleFilterTab.DIAGNOSTICS -> activeReport?.diagnostics?.size ?: 0
                }
                val selected = tab == activeTab
                Surface(
                    modifier = Modifier
                        .clip(RoundedCornerShape(50))
                        .clickable { activeTab = tab },
                    shape = RoundedCornerShape(50),
                    color = if (selected) tokens.accentPrimary.copy(alpha = 0.22f) else tokens.surfaceSecondary,
                    border = BorderStroke(1.dp, if (selected) tokens.accentPrimary else tokens.borderSubtle),
                ) {
                    Text(
                        text = "${tab.label} ($count)",
                        style = MaterialTheme.typography.labelSmall,
                        color = if (selected) tokens.accentPrimary else tokens.textSecondary,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                    )
                }
            }
        }

        // Content list
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 180.dp, max = 360.dp),
            shape = RoundedCornerShape(16.dp),
            color = tokens.editorGutter,
            border = BorderStroke(1.dp, tokens.borderSubtle),
        ) {
            LazyColumn(
                modifier = Modifier.padding(10.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                if (activeTab == ConsoleFilterTab.DIAGNOSTICS) {
                    val items = activeReport?.diagnostics.orEmpty()
                    if (items.isEmpty()) {
                        item {
                            Text(
                                "No diagnostics recorded yet. Tap Run to capture and analyze logs.",
                                fontFamily = JetBrainsMonoFontFamily,
                                fontSize = 12.sp,
                                color = tokens.textSecondary,
                            )
                        }
                    } else {
                        items(items, key = { it.id }) { diag ->
                            DiagnosticDetailCard(
                                diag = diag,
                                context = activeReport?.context,
                                expanded = expandedDiagId == diag.id,
                                onToggle = { expandedDiagId = if (expandedDiagId == diag.id) null else diag.id },
                                onCopy = {
                                    val txt = buildString {
                                        appendLine("${diag.category.label} (confidence ${diag.confidenceLabel}, score ${String.format(java.util.Locale.US, "%.2f", diag.score)})")
                                        if (diag.matchedPatterns.isNotEmpty()) {
                                            appendLine("Matched: ${diag.matchedPatterns.joinToString(", ")}")
                                        }
                                        appendLine("Cause: ${diag.cause}")
                                        appendLine("Fix: ${diag.fix}")
                                        appendLine("Raw: ${diag.rawSample}")
                                        activeReport?.context?.let { ctx ->
                                            appendLine("Run: ${ctx.runId} @ ${ctx.timestampMillis}")
                                            appendLine("Project: ${ctx.projectName} (${ctx.projectRootPath})")
                                            appendLine("project.godot=${ctx.hasProjectGodot}, main_scene=${ctx.hasMainScene}, .godot=${ctx.hasGodotCache}")
                                            ctx.pckPath?.let { appendLine("PCK: $it (${ctx.pckSizeBytes ?: -1} bytes)") }
                                            ctx.activeTabPath?.let { appendLine("Active tab: $it") }
                                            ctx.commandLine?.let { appendLine("Command: $it") }
                                        }
                                        if (diag.contextLines.isNotEmpty()) {
                                            appendLine("Before error:\n${diag.contextLines.joinToString("\n")}")
                                        }
                                    }
                                    clipboard.setText(AnnotatedString(txt))
                                },
                                onSaveText = activeReport?.let { r -> { onSaveReport(r, false) } },
                                onShareJson = activeReport?.let { r -> { onShareReport(r, true) } },
                                onFeedback = { helpful -> onFeedback(diag.category, helpful) },
                                onJumpToFileLine = onJumpToFileLine,
                            )
                        }
                    }
                } else if (filteredLines.isEmpty()) {
                    item {
                        Text(
                            if (logs.isEmpty() && persistedReports.isEmpty()) {
                                "No runtime logs captured yet. Tap Run to preview your project."
                            } else {
                                "No entries in ${activeTab.label}."
                            },
                            fontFamily = JetBrainsMonoFontFamily,
                            fontSize = 12.sp,
                            color = tokens.textSecondary,
                        )
                    }
                } else {
                    items(filteredLines.size, key = { "${activeTab.name}_${it}_${filteredLines[it].firstIndex}" }) { idx ->
                        val line = filteredLines[idx]
                        val color = when (line.severity) {
                            NormalizedSeverity.ERROR -> tokens.accentError
                            NormalizedSeverity.WARNING -> tokens.accentWarning
                            NormalizedSeverity.INFO -> tokens.textPrimary
                            NormalizedSeverity.SYSTEM_NOISE -> tokens.textSecondary.copy(alpha = 0.7f)
                        }
                        val hint = remember(line.rawMessage, line.severity) {
                            if (line.severity == NormalizedSeverity.ERROR) OfflineSmartTools.mapConsoleErrorHint(line.rawMessage)
                            else null
                        }
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            if (hint != null) {
                                Surface(
                                    shape = RoundedCornerShape(10.dp),
                                    color = tokens.accentWarning.copy(alpha = 0.14f),
                                    border = BorderStroke(1.dp, tokens.accentWarning.copy(alpha = 0.45f)),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .then(
                                            if (hint.filePath != null) {
                                                Modifier
                                                    .clip(RoundedCornerShape(10.dp))
                                                    .clickable { onJumpToFileLine(hint.filePath, hint.lineNumber ?: 1) }
                                            } else {
                                                Modifier
                                            },
                                        ),
                                ) {
                                    Text(
                                        text = "Hint: ${hint.hint}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = tokens.accentWarning,
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                    )
                                }
                            }
                            val countSuffix = if (line.count > 1) " (×${line.count})" else ""
                            Text(
                                text = "[${line.timestamp}] ${line.tag}: ${line.rawMessage}$countSuffix",
                                fontFamily = JetBrainsMonoFontFamily,
                                fontSize = 11.sp,
                                lineHeight = 16.sp,
                                color = color,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable(enabled = line.severity == NormalizedSeverity.ERROR) {
                                        val match = activeReport?.diagnostics?.firstOrNull {
                                            it.groupedSamples.contains(line.rawMessage)
                                        }
                                        activeTab = ConsoleFilterTab.DIAGNOSTICS
                                        expandedDiagId = match?.id
                                    },
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DiagnosticDetailCard(
    diag: DiagnosticItem,
    context: DiagnosticRunContext?,
    expanded: Boolean,
    onToggle: () -> Unit,
    onCopy: () -> Unit,
    onSaveText: (() -> Unit)?,
    onShareJson: (() -> Unit)?,
    onFeedback: (helpful: Boolean) -> Unit,
    onJumpToFileLine: (filePath: String, lineNumber: Int) -> Unit,
) {
    val tokens = GDScriptPadTheme.tokens
    val badgeLabel = when {
        diag.isLikelyRootCause -> "ROOT"
        diag.isCascading -> "CASCADE"
        else -> "ISSUE"
    }
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onToggle),
        shape = RoundedCornerShape(12.dp),
        color = tokens.surfaceSecondary,
        border = BorderStroke(
            1.dp,
            if (diag.isLikelyRootCause) tokens.accentError.copy(alpha = 0.65f) else tokens.borderSubtle,
        ),
    ) {
        Column(
            modifier = Modifier.padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = badgeLabel,
                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                    color = if (diag.isLikelyRootCause) tokens.accentError else tokens.textSecondary,
                )
                Text(
                    text = "${diag.category.label} (×${diag.occurrenceCount})",
                    style = MaterialTheme.typography.bodyMedium,
                    color = tokens.textPrimary,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    text = diag.confidenceLabel,
                    fontFamily = JetBrainsMonoFontFamily,
                    style = MaterialTheme.typography.labelSmall,
                    color = tokens.accentWarning,
                )
            }
            Text(text = diag.cause, style = MaterialTheme.typography.bodySmall, color = tokens.textSecondary)

            if (expanded) {
                Text(text = "Fix: ${diag.fix}", style = MaterialTheme.typography.labelSmall, color = tokens.accentSuccess)
                Text(
                    text = "Score: ${String.format(java.util.Locale.US, "%.2f", diag.score)}" +
                        if (diag.matchedPatterns.isNotEmpty()) " · Patterns: ${diag.matchedPatterns.joinToString(", ")}" else "",
                    fontFamily = JetBrainsMonoFontFamily,
                    style = MaterialTheme.typography.labelSmall,
                    color = tokens.accentWarning,
                )
                Text(
                    text = "Raw: ${diag.rawSample}",
                    fontFamily = JetBrainsMonoFontFamily,
                    style = MaterialTheme.typography.labelSmall,
                    color = tokens.textPrimary,
                )
                if (diag.groupedSamples.size > 1) {
                    Text(
                        text = "Grouped (${diag.groupedSamples.size}):\n" +
                            diag.groupedSamples.drop(1).take(4).joinToString("\n") { "• $it" },
                        fontFamily = JetBrainsMonoFontFamily,
                        style = MaterialTheme.typography.labelSmall,
                        color = tokens.textSecondary,
                    )
                }
                if (diag.filePath != null) {
                    Text(
                        text = "Open ${diag.filePath}${diag.lineNumber?.let { ":$it" }.orEmpty()}",
                        style = MaterialTheme.typography.labelSmall,
                        color = tokens.accentInfo,
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .clickable { onJumpToFileLine(diag.filePath, diag.lineNumber ?: 1) }
                            .padding(vertical = 2.dp),
                    )
                }
                if (context != null) {
                    val formattedTime = remember(context.timestampMillis) {
                        java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss", java.util.Locale.US)
                            .format(java.util.Date(context.timestampMillis))
                    }
                    Text(
                        text = "Run: ${context.runId} · $formattedTime",
                        fontFamily = JetBrainsMonoFontFamily,
                        style = MaterialTheme.typography.labelSmall,
                        color = tokens.textSecondary,
                    )
                    Text(
                        text = "Project: ${context.projectName} (${context.projectRootPath})\n" +
                            "godot=${context.hasProjectGodot} · main=${context.hasMainScene} · cache=${context.hasGodotCache}" +
                            (context.pckSizeBytes?.let { " · pck=${it}B" } ?: ""),
                        fontFamily = JetBrainsMonoFontFamily,
                        style = MaterialTheme.typography.labelSmall,
                        color = tokens.textSecondary,
                    )
                    context.pckPath?.let {
                        Text(
                            text = "PCK: $it",
                            fontFamily = JetBrainsMonoFontFamily,
                            style = MaterialTheme.typography.labelSmall,
                            color = tokens.textSecondary,
                        )
                    }
                    context.activeTabPath?.let {
                        Text(
                            text = "Active tab: $it",
                            fontFamily = JetBrainsMonoFontFamily,
                            style = MaterialTheme.typography.labelSmall,
                            color = tokens.textSecondary,
                        )
                    }
                    context.commandLine?.let {
                        Text(
                            text = "Cmd: $it",
                            fontFamily = JetBrainsMonoFontFamily,
                            style = MaterialTheme.typography.labelSmall,
                            color = tokens.textSecondary,
                        )
                    }
                }
                if (diag.contextLines.isNotEmpty()) {
                    Text(
                        text = "Before error:\n" + diag.contextLines.joinToString("\n"),
                        fontFamily = JetBrainsMonoFontFamily,
                        style = MaterialTheme.typography.labelSmall,
                        color = tokens.textSecondary,
                    )
                }
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    PillButton(text = "Copy", variant = PillButtonVariant.Secondary, onClick = onCopy)
                    if (onSaveText != null) {
                        PillButton(text = "Save TXT", variant = PillButtonVariant.Secondary, onClick = onSaveText)
                    }
                    if (onShareJson != null) {
                        PillButton(text = "Share JSON", variant = PillButtonVariant.Ghost, onClick = onShareJson)
                    }
                    PillButton(text = "Helpful", variant = PillButtonVariant.Secondary, onClick = { onFeedback(true) })
                    PillButton(text = "Wrong", variant = PillButtonVariant.Ghost, onClick = { onFeedback(false) })
                }
            }
        }
    }
}

@Composable
private fun ProjectSearchSheet(
    files: List<ProjectFileNode>,
    onOpenFileAtLine: (filePath: String, lineNumber: Int) -> Unit,
    onSearchText: suspend (query: String, useRegex: Boolean, caseSensitive: Boolean) -> Pair<List<ProjectSearchFileGroup>, String?>,
) {
    val tokens = GDScriptPadTheme.tokens
    var mode by remember { mutableStateOf(0) } // 0 = Files (Quick Open), 1 = Text
    var query by remember { mutableStateOf("") }
    var useRegex by remember { mutableStateOf(false) }
    var caseSensitive by remember { mutableStateOf(false) }
    var textGroups by remember { mutableStateOf<List<ProjectSearchFileGroup>>(emptyList()) }
    var regexError by remember { mutableStateOf<String?>(null) }

    val fileMatches = remember(files, query, mode) {
        if (mode == 0) OfflineSmartTools.fuzzySearchFiles(files, query) else emptyList()
    }

    LaunchedEffect(mode, query, useRegex, caseSensitive) {
        if (mode == 1) {
            delay(150)
            val (groups, err) = onSearchText(query, useRegex, caseSensitive)
            textGroups = groups
            regexError = err
        }
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
            .padding(bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(Icons.Rounded.Search, null, tint = tokens.accentPrimary)
            Text(
                text = if (mode == 0) "Quick Open" else "Search in Project",
                style = MaterialTheme.typography.titleMedium,
                color = tokens.textPrimary,
                modifier = Modifier.weight(1f),
            )
            PillButton(
                text = "Files",
                variant = if (mode == 0) PillButtonVariant.Primary else PillButtonVariant.Secondary,
                onClick = { mode = 0 },
                testTag = "project_search_files_tab",
            )
            PillButton(
                text = "Text",
                variant = if (mode == 1) PillButtonVariant.Primary else PillButtonVariant.Secondary,
                onClick = { mode = 1 },
                testTag = "project_search_text_tab",
            )
        }

        OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            singleLine = true,
            isError = mode == 1 && regexError != null,
            placeholder = {
                Text(
                    if (mode == 0) "Type file name or path (fuzzy)…" else "Search text in .gd, .json, .tscn, .cfg, project.godot…",
                    color = tokens.textSecondary.copy(alpha = 0.65f),
                )
            },
            shape = RoundedCornerShape(16.dp),
            modifier = Modifier
                .fillMaxWidth()
                .testTag("project_search_input"),
        )

        if (mode == 1) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PillButton(
                    text = "Regex .*",
                    variant = if (useRegex) PillButtonVariant.Primary else PillButtonVariant.Secondary,
                    onClick = { useRegex = !useRegex },
                )
                PillButton(
                    text = "Case Aa",
                    variant = if (caseSensitive) PillButtonVariant.Primary else PillButtonVariant.Secondary,
                    onClick = { caseSensitive = !caseSensitive },
                )
            }
            if (regexError != null) {
                Text(regexError.orEmpty(), style = MaterialTheme.typography.labelSmall, color = tokens.accentError)
            }
        }

        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 160.dp, max = 340.dp),
            shape = RoundedCornerShape(16.dp),
            color = tokens.editorGutter,
            border = BorderStroke(1.dp, tokens.borderSubtle),
        ) {
            LazyColumn(
                modifier = Modifier.padding(10.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                if (mode == 0) {
                    if (fileMatches.isEmpty()) {
                        item {
                            Text("No matching files.", style = MaterialTheme.typography.bodySmall, color = tokens.textSecondary)
                        }
                    } else {
                        items(fileMatches, key = { it.node.id }) { match ->
                            Surface(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(12.dp))
                                    .clickable { onOpenFileAtLine(match.node.id, 1) },
                                shape = RoundedCornerShape(12.dp),
                                color = tokens.surfaceSecondary,
                                border = BorderStroke(1.dp, tokens.borderSubtle),
                            ) {
                                Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
                                    Text(match.node.name, style = MaterialTheme.typography.bodyMedium, color = tokens.textPrimary)
                                    Text(
                                        match.node.relativePath,
                                        fontFamily = JetBrainsMonoFontFamily,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = tokens.textSecondary,
                                    )
                                }
                            }
                        }
                    }
                } else {
                    if (query.isEmpty()) {
                        item {
                            Text("Enter text to search across project files.", style = MaterialTheme.typography.bodySmall, color = tokens.textSecondary)
                        }
                    } else if (textGroups.isEmpty()) {
                        item {
                            Text("No matches found.", style = MaterialTheme.typography.bodySmall, color = tokens.textSecondary)
                        }
                    } else {
                        items(textGroups, key = { it.filePath }) { group ->
                            Surface(
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(12.dp),
                                color = tokens.surfaceSecondary,
                                border = BorderStroke(1.dp, tokens.borderSubtle),
                            ) {
                                Column(
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                                    verticalArrangement = Arrangement.spacedBy(4.dp),
                                ) {
                                    Text(
                                        "${group.relativePath} (${group.matches.size})",
                                        style = MaterialTheme.typography.labelLarge,
                                        color = tokens.accentInfo,
                                    )
                                    group.matches.forEach { m ->
                                        Text(
                                            text = "L${m.lineNumber}: ${m.lineText}",
                                            fontFamily = JetBrainsMonoFontFamily,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = tokens.textPrimary,
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .clip(RoundedCornerShape(8.dp))
                                                .clickable { onOpenFileAtLine(group.filePath, m.lineNumber) }
                                                .padding(horizontal = 6.dp, vertical = 4.dp),
                                        )
                                    }
                                }
                            }
                        }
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
    onSetPreviewOrientation: (PreviewOrientationMode) -> Unit,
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

        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Preview orientation", style = MaterialTheme.typography.bodyMedium, color = tokens.textPrimary)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                PreviewOrientationMode.entries.forEach { mode ->
                    val selected = preferences.previewOrientation == mode
                    Surface(
                        modifier = Modifier
                            .clip(RoundedCornerShape(50))
                            .clickable { onSetPreviewOrientation(mode) },
                        shape = RoundedCornerShape(50),
                        color = if (selected) tokens.accentPrimary.copy(alpha = 0.22f) else tokens.surfaceSecondary,
                        border = BorderStroke(1.dp, if (selected) tokens.accentPrimary else tokens.borderSubtle),
                    ) {
                        Text(
                            text = if (mode == PreviewOrientationMode.PORTRAIT) "${mode.label} (default)" else mode.label,
                            style = MaterialTheme.typography.labelMedium,
                            color = if (selected) tokens.accentPrimary else tokens.textSecondary,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                        )
                    }
                }
            }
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
                val pathSuggestions = remember(value, existingPaths) {
                    OfflineSmartTools.suggestPathCompletions(value, existingPaths.first)
                }
                if (pathSuggestions.isNotEmpty()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        pathSuggestions.forEach { suggestion ->
                            Surface(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(50))
                                    .clickable { value = suggestion },
                                shape = RoundedCornerShape(50),
                                color = tokens.surfaceSecondary,
                                border = BorderStroke(1.dp, tokens.borderSubtle),
                            ) {
                                Text(
                                    text = suggestion,
                                    fontFamily = JetBrainsMonoFontFamily,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = tokens.accentInfo,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                                )
                            }
                        }
                    }
                }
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
