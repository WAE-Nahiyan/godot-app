package com.example.ui.screens

import android.app.Application
import android.content.Intent
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.ActiveProject
import com.example.data.ConsoleLogEntry
import com.example.data.EditorPreferences
import com.example.data.EditorTab
import com.example.data.FindReplaceState
import com.example.data.ImportProgress
import com.example.data.LogLevel
import com.example.data.PreferencesStore
import com.example.data.PreviewOrientationMode
import com.example.data.ProjectFileNode
import com.example.data.ProjectRepository
import com.example.data.ProjectSummary
import com.example.data.ProjectTemplate
import com.example.data.SyntaxLanguage
import com.example.data.UndoSnapshot
import com.example.diagnostics.ConsoleDiagnosticsEngine
import com.example.diagnostics.DiagnosticCategory
import com.example.diagnostics.DiagnosticReport
import com.example.diagnostics.DiagnosticRunContext
import com.example.diagnostics.DiagnosticStore
import com.example.editor.CodeEditorUtils
import com.example.editor.OfflineSmartTools
import com.example.editor.ProjectSearchFileGroup
import com.example.godot.GodotPreviewActivity
import com.example.godot.GodotRuntimeManager
import com.example.ui.components.PillSnackbarData
import com.example.ui.components.SnackbarTone
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

sealed interface EditorModal {
    data object None : EditorModal
    data object ImportSourcePicker : EditorModal
    data object NewProject : EditorModal
    data object Settings : EditorModal
    data object Console : EditorModal
    data object SearchProject : EditorModal
    data class NewFile(val parentRelativePath: String) : EditorModal
    data class NewFolder(val parentRelativePath: String) : EditorModal
    data class RenameNode(val node: ProjectFileNode) : EditorModal
    data class ConfirmDeleteNode(val node: ProjectFileNode) : EditorModal
    data class RenameProject(val project: ProjectSummary) : EditorModal
    data class ConfirmDeleteProject(val project: ProjectSummary) : EditorModal
    data class ExportOptions(val project: ProjectSummary) : EditorModal
    data class PickProjectRoot(
        val containerPath: String,
        val projectName: String,
        val candidates: List<String>,
    ) : EditorModal
    data class VersionMismatchWarning(val detectedVersion: String, val embeddedVersion: String) : EditorModal
    data class UnsavedCloseTab(val tab: EditorTab) : EditorModal
}

data class EditorUiState(
    val projects: List<ProjectSummary> = emptyList(),
    val isLoadingProjects: Boolean = false,
    val isLoadingProject: Boolean = false,
    val importProgress: ImportProgress? = null,
    val isExporting: Boolean = false,
    val isPreparingPreview: Boolean = false,
    val isPreviewRunning: Boolean = false,
    val project: ActiveProject? = null,
    val tabs: List<EditorTab> = emptyList(),
    val activeTabId: String? = null,
    val expandedFolderIds: Set<String> = emptySet(),
    val isDrawerOpen: Boolean = false,
    val findReplace: FindReplaceState = FindReplaceState(),
    val consoleLogs: List<ConsoleLogEntry> = emptyList(),
    val diagnosticReports: List<DiagnosticReport> = emptyList(),
    val feedbackWeights: Map<String, Int> = emptyMap(),
    val preferences: EditorPreferences = EditorPreferences(),
    val activeModal: EditorModal = EditorModal.None,
    val snackbar: PillSnackbarData? = null,
) {
    val activeTab: EditorTab? get() = tabs.firstOrNull { it.id == activeTabId }
    val hasDirtyTabs: Boolean get() = tabs.any { it.isDirty }
    val latestDiagnosticReport: DiagnosticReport? get() = diagnosticReports.firstOrNull()
    val lastRunErrorCount: Int get() = latestDiagnosticReport?.totalErrorCount ?: consoleLogs.count { it.level == LogLevel.ERROR }
}

class EditorViewModel(
    application: Application,
) : AndroidViewModel(application) {

    val repository = ProjectRepository(application.applicationContext)
    val diagnosticStore = DiagnosticStore(application.applicationContext)
    private val preferencesStore = PreferencesStore(application.applicationContext)

    private val _uiState = MutableStateFlow(EditorUiState())
    val uiState: StateFlow<EditorUiState> = _uiState.asStateFlow()

    private var autoSaveJob: Job? = null
    private var snackbarJob: Job? = null
    private var importJob: Job? = null
    private var pendingExportProject: ProjectSummary? = null
    private var activeRunContext: DiagnosticRunContext? = null

    init {
        viewModelScope.launch {
            preferencesStore.preferencesFlow.collect { prefs ->
                _uiState.update { it.copy(preferences = prefs) }
            }
        }
        viewModelScope.launch(Dispatchers.IO) {
            val savedReports = diagnosticStore.loadReports()
            val savedWeights = diagnosticStore.loadFeedbackWeights()
            _uiState.update {
                it.copy(
                    diagnosticReports = if (savedReports.isNotEmpty()) savedReports else it.diagnosticReports,
                    feedbackWeights = savedWeights,
                )
            }
        }
        refreshProjectsList()
    }

    fun refreshProjectsList() {
        viewModelScope.launch {
            _uiState.update { it.copy(isLoadingProjects = true) }
            val list = repository.listProjects()
            _uiState.update { it.copy(projects = list, isLoadingProjects = false) }
        }
    }

    fun importFromZipUri(uri: Uri) {
        if (importJob?.isActive == true) return
        importJob = viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isLoadingProject = true,
                    importProgress = ImportProgress("ZIP Archive", 0, "Validating archive…"),
                )
            }
            repository.importFromZipUri(uri) { progress ->
                _uiState.update { it.copy(importProgress = progress) }
            }.onSuccess { imported ->
                handleImportSuccess(imported, defaultSuccessMessage = "Imported '${imported.name}' from ZIP")
            }.onFailure { err ->
                _uiState.update { it.copy(isLoadingProject = false, importProgress = null) }
                if (err is kotlinx.coroutines.CancellationException) {
                    showSnackbar("ZIP import cancelled", SnackbarTone.Info)
                } else {
                    showSnackbar(err.message ?: "ZIP import failed.", SnackbarTone.Error)
                }
            }
        }
    }

    fun importFromSafTree(uri: Uri) {
        if (importJob?.isActive == true) return
        importJob = viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isLoadingProject = true,
                    importProgress = ImportProgress("Importing…", 0, "Scanning folder…"),
                )
            }
            repository.importFromSafTree(uri) { progress ->
                _uiState.update { it.copy(importProgress = progress) }
            }.onSuccess { imported ->
                handleImportSuccess(imported, defaultSuccessMessage = "Imported '${imported.name}' into app storage")
            }.onFailure { err ->
                _uiState.update { it.copy(isLoadingProject = false, importProgress = null) }
                if (err is kotlinx.coroutines.CancellationException) {
                    showSnackbar("Import cancelled", SnackbarTone.Info)
                } else {
                    showSnackbar(err.message ?: "Import failed.", SnackbarTone.Error)
                }
            }
        }
    }

    private fun handleImportSuccess(imported: ActiveProject, defaultSuccessMessage: String) {
        _uiState.update { it.copy(importProgress = null) }
        refreshProjectsList()
        openProject(imported.path, showMissingGodotWarning = false)
        when {
            imported.candidateProjectRoots.size > 1 -> {
                showModal(
                    EditorModal.PickProjectRoot(
                        containerPath = imported.path,
                        projectName = imported.name,
                        candidates = imported.candidateProjectRoots,
                    ),
                )
            }
            !imported.hasProjectGodot -> {
                showSnackbar("No project.godot found in '${imported.name}'.", SnackbarTone.Error)
            }
            imported.detectedRootName != null -> {
                showSnackbar("Project root: ${imported.detectedRootName.trimEnd('/')}/", SnackbarTone.Success)
            }
            else -> {
                showSnackbar(defaultSuccessMessage, SnackbarTone.Success)
            }
        }
    }

    fun selectProjectRoot(containerPath: String, rootRelativePath: String) {
        viewModelScope.launch {
            dismissModal()
            repository.setProjectRoot(containerPath, rootRelativePath)
                .onSuccess { updated ->
                    refreshProjectsList()
                    openProject(updated.path, showMissingGodotWarning = false)
                    showSnackbar("Project root: ${rootRelativePath.trimEnd('/')}/", SnackbarTone.Success)
                }
                .onFailure { err ->
                    showSnackbar(err.message ?: "Failed to set project root.", SnackbarTone.Error)
                }
        }
    }

    fun cancelImport() {
        importJob?.cancel()
        importJob = null
    }

    fun createNewProject(name: String, template: ProjectTemplate) {
        viewModelScope.launch {
            dismissModal()
            _uiState.update { it.copy(isLoadingProject = true) }
            repository.createNewProject(name, template)
                .onSuccess { created ->
                    refreshProjectsList()
                    openProject(created.path)
                    showSnackbar("Created '${created.name}'", SnackbarTone.Success)
                }
                .onFailure { err ->
                    _uiState.update { it.copy(isLoadingProject = false) }
                    showSnackbar(err.message ?: "Failed to create project.", SnackbarTone.Error)
                }
        }
    }

    fun openProject(projectPath: String, showMissingGodotWarning: Boolean = true) {
        viewModelScope.launch {
            _uiState.update { it.copy(isLoadingProject = true) }
            repository.openProject(projectPath)
                .onSuccess { project ->
                    val rootExpanded = project.files.filter { it.isDirectory }.map { it.id }.toSet()
                    _uiState.update {
                        it.copy(
                            isLoadingProject = false,
                            project = project,
                            tabs = emptyList(),
                            activeTabId = null,
                            expandedFolderIds = rootExpanded,
                            isDrawerOpen = false,
                            findReplace = FindReplaceState(),
                        )
                    }
                    val firstFile = repository.flattenFiles(project.files)
                        .firstOrNull { it.name.endsWith(".gd") }
                        ?: repository.flattenFiles(project.files).firstOrNull { it.name == "project.godot" }
                        ?: repository.flattenFiles(project.files).firstOrNull { it.isTextEditable }
                    if (firstFile != null) {
                        openFile(firstFile)
                    }
                    if (showMissingGodotWarning && !project.hasProjectGodot) {
                        showSnackbar("No project.godot found in '${project.name}'.", SnackbarTone.Error)
                    }
                }
                .onFailure { err ->
                    _uiState.update { it.copy(isLoadingProject = false) }
                    showSnackbar(err.message ?: "Failed to open project.", SnackbarTone.Error)
                }
        }
    }

    fun renameProject(project: ProjectSummary, newName: String) {
        viewModelScope.launch {
            dismissModal()
            repository.renameProject(project, newName)
                .onSuccess { renamed ->
                    refreshProjectsList()
                    showSnackbar("Renamed to '${renamed.name}'", SnackbarTone.Success)
                }
                .onFailure { err ->
                    showSnackbar(err.message ?: "Rename failed.", SnackbarTone.Error)
                }
        }
    }

    fun duplicateProject(project: ProjectSummary) {
        viewModelScope.launch {
            _uiState.update { it.copy(isLoadingProjects = true) }
            repository.duplicateProject(project)
                .onSuccess { copy ->
                    refreshProjectsList()
                    showSnackbar("Duplicated as '${copy.name}'", SnackbarTone.Success)
                }
                .onFailure { err ->
                    _uiState.update { it.copy(isLoadingProjects = false) }
                    showSnackbar(err.message ?: "Duplicate failed.", SnackbarTone.Error)
                }
        }
    }

    fun deleteProject(project: ProjectSummary) {
        viewModelScope.launch {
            dismissModal()
            repository.deleteProject(project.path)
                .onSuccess {
                    if (_uiState.value.project?.path == project.path) {
                        _uiState.update {
                            it.copy(
                                project = null,
                                tabs = emptyList(),
                                activeTabId = null,
                                isDrawerOpen = false,
                                findReplace = FindReplaceState(),
                            )
                        }
                    }
                    refreshProjectsList()
                    showSnackbar("Deleted '${project.name}'", SnackbarTone.Info)
                }
                .onFailure { err ->
                    showSnackbar(err.message ?: "Failed to delete project.", SnackbarTone.Error)
                }
        }
    }

    fun exportProject(project: ProjectSummary, onShareIntent: (Intent) -> Unit) {
        dismissModal()
        viewModelScope.launch {
            _uiState.update { it.copy(isExporting = true) }
            repository.exportProjectZip(project)
                .onSuccess { zipFile ->
                    _uiState.update { it.copy(isExporting = false) }
                    val shareIntent = GodotRuntimeManager.buildShareZipIntent(getApplication(), zipFile, project.name)
                    onShareIntent(shareIntent)
                    showSnackbar("Ready to share ${zipFile.name}", SnackbarTone.Success)
                }
                .onFailure { err ->
                    _uiState.update { it.copy(isExporting = false) }
                    showSnackbar(err.message ?: "Export failed.", SnackbarTone.Error)
                }
        }
    }

    fun saveProjectToDownloads(project: ProjectSummary, onFallbackCreateDocument: (String) -> Unit) {
        dismissModal()
        if (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.Q) {
            pendingExportProject = project
            val safeName = project.name.replace(Regex("[^a-zA-Z0-9._-]"), "_")
            onFallbackCreateDocument("$safeName.zip")
            return
        }
        viewModelScope.launch {
            _uiState.update { it.copy(isExporting = true) }
            repository.saveProjectZipToDownloads(project)
                .onSuccess { savedPath ->
                    _uiState.update { it.copy(isExporting = false) }
                    showSnackbar("Saved $savedPath", SnackbarTone.Success)
                }
                .onFailure { err ->
                    _uiState.update { it.copy(isExporting = false) }
                    showSnackbar(err.message ?: "Failed to save ZIP to Downloads.", SnackbarTone.Error)
                }
        }
    }

    fun exportPendingProjectToUri(targetUri: Uri) {
        val project = pendingExportProject ?: return
        pendingExportProject = null
        viewModelScope.launch {
            _uiState.update { it.copy(isExporting = true) }
            repository.exportProjectZipToUri(project, targetUri)
                .onSuccess {
                    _uiState.update { it.copy(isExporting = false) }
                    showSnackbar("Exported ${project.name}.zip", SnackbarTone.Success)
                }
                .onFailure { err ->
                    _uiState.update { it.copy(isExporting = false) }
                    showSnackbar(err.message ?: "Failed to export ZIP.", SnackbarTone.Error)
                }
        }
    }

    fun returnToProjectHome() {
        viewModelScope.launch {
            val flushResult = flushAllDirtyTabs()
            if (flushResult.isFailure) {
                showSnackbar(
                    flushResult.exceptionOrNull()?.message ?: "Could not save all edits before closing.",
                    SnackbarTone.Error,
                )
                return@launch
            }
            _uiState.update {
                it.copy(
                    project = null,
                    tabs = emptyList(),
                    activeTabId = null,
                    isDrawerOpen = false,
                    findReplace = FindReplaceState(),
                )
            }
            refreshProjectsList()
        }
    }

    fun initializeTemplateInCurrentFolder() {
        val project = _uiState.value.project ?: return
        viewModelScope.launch {
            _uiState.update { it.copy(isLoadingProject = true) }
            repository.initializeProjectTemplate(project, ProjectTemplate.SCENE_2D)
                .onSuccess { refreshed ->
                    _uiState.update {
                        it.copy(
                            isLoadingProject = false,
                            project = refreshed,
                            expandedFolderIds = refreshed.files.filter { f -> f.isDirectory }.map { f -> f.id }.toSet(),
                        )
                    }
                    refreshProjectsList()
                    showSnackbar("Initialized Godot 4 starter files", SnackbarTone.Success)
                    repository.flattenFiles(refreshed.files)
                        .firstOrNull { it.name.endsWith(".gd") }
                        ?.let(::openFile)
                }
                .onFailure { err ->
                    _uiState.update { it.copy(isLoadingProject = false) }
                    showSnackbar(err.message ?: "Failed to initialize template.", SnackbarTone.Error)
                }
        }
    }

    fun refreshProjectTree() {
        val project = _uiState.value.project ?: return
        viewModelScope.launch {
            repository.openProject(project.path)
                .onSuccess { refreshed ->
                    _uiState.update { it.copy(project = refreshed) }
                }
        }
    }

    fun toggleDrawer() {
        _uiState.update { it.copy(isDrawerOpen = !it.isDrawerOpen) }
    }

    fun setDrawerOpen(open: Boolean) {
        _uiState.update { it.copy(isDrawerOpen = open) }
    }

    fun toggleFolderExpanded(folderId: String) {
        _uiState.update { state ->
            val next = state.expandedFolderIds.toMutableSet()
            if (!next.add(folderId)) next.remove(folderId)
            state.copy(expandedFolderIds = next)
        }
    }

    fun openFile(node: ProjectFileNode, closeDrawerOnOpen: Boolean = false) {
        if (node.isDirectory) {
            toggleFolderExpanded(node.id)
            return
        }
        if (!node.isTextEditable) {
            showSnackbar("Binary file '${node.name}' cannot be edited as text.", SnackbarTone.Info)
            return
        }
        val existing = _uiState.value.tabs.firstOrNull { it.id == node.id }
        if (existing != null) {
            _uiState.update { state ->
                state.copy(
                    activeTabId = existing.id,
                    isDrawerOpen = if (closeDrawerOnOpen) false else state.isDrawerOpen,
                )
            }
            refreshFindMatches()
            return
        }

        viewModelScope.launch {
            repository.readFileText(node.id)
                .onSuccess { content ->
                    val newTab = EditorTab(
                        id = node.id,
                        name = node.name,
                        relativePath = node.relativePath,
                        content = content,
                        savedContent = content,
                        language = node.language,
                    )
                    _uiState.update { state ->
                        state.copy(
                            tabs = state.tabs + newTab,
                            activeTabId = newTab.id,
                            isDrawerOpen = if (closeDrawerOnOpen) false else state.isDrawerOpen,
                        )
                    }
                    refreshFindMatches()
                }
                .onFailure { err ->
                    showSnackbar(err.message ?: "Unable to read ${node.name}.", SnackbarTone.Error)
                }
        }
    }

    fun openFileByPath(filePathOrRelative: String, lineNumber: Int = 1) {
        val project = _uiState.value.project ?: return
        dismissModal()
        val clean = filePathOrRelative.trim().removePrefix("res://")
        val targetFile = if (File(clean).isAbsolute) File(clean) else File(project.path, clean)
        val matchedNode = repository.flattenFiles(project.files).firstOrNull {
            it.id == targetFile.absolutePath || it.relativePath == clean
        } ?: if (targetFile.isFile) {
            val rel = runCatching {
                targetFile.canonicalFile.relativeTo(File(project.path).canonicalFile).invariantSeparatorsPath
            }.getOrNull() ?: clean
            ProjectFileNode(
                id = targetFile.absolutePath,
                name = targetFile.name,
                relativePath = rel,
                isDirectory = false,
                sizeBytes = targetFile.length(),
            )
        } else {
            showSnackbar("File not found: $clean", SnackbarTone.Warning)
            return
        }

        val existing = _uiState.value.tabs.firstOrNull { it.id == matchedNode.id }
        if (existing != null) {
            val offset = OfflineSmartTools.offsetForLine(existing.content, lineNumber)
            _uiState.update { state ->
                state.copy(
                    activeTabId = existing.id,
                    isDrawerOpen = false,
                    tabs = state.tabs.map {
                        if (it.id == existing.id) it.copy(cursorIndex = offset, selectionEnd = offset) else it
                    },
                )
            }
            return
        }

        if (!matchedNode.isTextEditable) {
            showSnackbar("Binary file '${matchedNode.name}' cannot be edited as text.", SnackbarTone.Info)
            return
        }

        viewModelScope.launch {
            repository.readFileText(matchedNode.id)
                .onSuccess { content ->
                    val offset = OfflineSmartTools.offsetForLine(content, lineNumber)
                    val newTab = EditorTab(
                        id = matchedNode.id,
                        name = matchedNode.name,
                        relativePath = matchedNode.relativePath,
                        content = content,
                        savedContent = content,
                        cursorIndex = offset,
                        selectionEnd = offset,
                        language = matchedNode.language,
                    )
                    _uiState.update { state ->
                        state.copy(
                            tabs = state.tabs + newTab,
                            activeTabId = newTab.id,
                            isDrawerOpen = false,
                        )
                    }
                    refreshFindMatches()
                }
                .onFailure { err ->
                    showSnackbar(err.message ?: "Unable to read ${matchedNode.name}.", SnackbarTone.Error)
                }
        }
    }

    fun jumpToLineInActiveTab(lineNumber: Int) {
        val active = _uiState.value.activeTab ?: return
        val offset = OfflineSmartTools.offsetForLine(active.content, lineNumber)
        _uiState.update { state ->
            state.copy(
                tabs = state.tabs.map {
                    if (it.id == active.id) it.copy(cursorIndex = offset, selectionEnd = offset) else it
                },
            )
        }
    }

    suspend fun searchProjectText(
        query: String,
        useRegex: Boolean,
        caseSensitive: Boolean,
    ): Pair<List<ProjectSearchFileGroup>, String?> = withContext(Dispatchers.IO) {
        val project = _uiState.value.project ?: return@withContext emptyList<ProjectSearchFileGroup>() to null
        OfflineSmartTools.searchProjectFiles(
            projectRoot = File(project.path),
            query = query,
            useRegex = useRegex,
            caseSensitive = caseSensitive,
        )
    }

    fun selectTab(tabId: String) {
        _uiState.update { it.copy(activeTabId = tabId) }
        refreshFindMatches()
    }

    fun requestCloseTab(tabId: String) {
        val tab = _uiState.value.tabs.firstOrNull { it.id == tabId } ?: return
        if (tab.isDirty) {
            _uiState.update { it.copy(activeModal = EditorModal.UnsavedCloseTab(tab)) }
        } else {
            forceCloseTab(tabId)
        }
    }

    fun forceCloseTab(tabId: String) {
        _uiState.update { state ->
            val idx = state.tabs.indexOfFirst { it.id == tabId }
            val nextTabs = state.tabs.filterNot { it.id == tabId }
            val nextActive = when {
                state.activeTabId != tabId -> state.activeTabId
                nextTabs.isEmpty() -> null
                idx >= nextTabs.size -> nextTabs.last().id
                else -> nextTabs[idx].id
            }
            state.copy(
                tabs = nextTabs,
                activeTabId = nextActive,
                activeModal = EditorModal.None,
            )
        }
    }

    fun onEditorTextChanged(newText: String, newCursor: Int, newSelectionEnd: Int = newCursor) {
        val active = _uiState.value.activeTab ?: return
        val (smartText, smartCursor) = if (newCursor == newSelectionEnd) {
            CodeEditorUtils.applySmartEdit(active.content, newText, newCursor)
        } else {
            newText to newCursor
        }
        val textChanged = smartText != active.content
        val updatedUndo = if (textChanged) {
            (active.undoStack + UndoSnapshot(active.content, active.cursorIndex)).takeLast(40)
        } else {
            active.undoStack
        }
        val updatedTab = active.copy(
            content = smartText,
            cursorIndex = smartCursor.coerceIn(0, smartText.length),
            selectionEnd = (if (smartText != newText) smartCursor else newSelectionEnd).coerceIn(0, smartText.length),
            undoStack = updatedUndo,
            redoStack = if (textChanged) emptyList() else active.redoStack,
        )

        _uiState.update { state ->
            state.copy(tabs = state.tabs.map { if (it.id == updatedTab.id) updatedTab else it })
        }

        if (textChanged) {
            if (_uiState.value.findReplace.visible) refreshFindMatches()
            if (_uiState.value.preferences.autoSaveEnabled) {
                scheduleAutoSave(updatedTab.id)
            }
        }
    }

    fun undo() {
        val active = _uiState.value.activeTab ?: return
        val snapshot = active.undoStack.lastOrNull() ?: return
        val updatedTab = active.copy(
            content = snapshot.text,
            cursorIndex = snapshot.cursorIndex.coerceIn(0, snapshot.text.length),
            selectionEnd = snapshot.cursorIndex.coerceIn(0, snapshot.text.length),
            undoStack = active.undoStack.dropLast(1),
            redoStack = (active.redoStack + UndoSnapshot(active.content, active.cursorIndex)).takeLast(40),
        )
        _uiState.update { state ->
            state.copy(tabs = state.tabs.map { if (it.id == updatedTab.id) updatedTab else it })
        }
    }

    fun redo() {
        val active = _uiState.value.activeTab ?: return
        val snapshot = active.redoStack.lastOrNull() ?: return
        val updatedTab = active.copy(
            content = snapshot.text,
            cursorIndex = snapshot.cursorIndex.coerceIn(0, snapshot.text.length),
            selectionEnd = snapshot.cursorIndex.coerceIn(0, snapshot.text.length),
            undoStack = (active.undoStack + UndoSnapshot(active.content, active.cursorIndex)).takeLast(40),
            redoStack = active.redoStack.dropLast(1),
        )
        _uiState.update { state ->
            state.copy(tabs = state.tabs.map { if (it.id == updatedTab.id) updatedTab else it })
        }
    }

    fun saveActiveTab(closeAfterSave: Boolean = false) {
        val tab = _uiState.value.activeTab ?: return
        saveTab(tab.id, showToast = true, closeAfterSave = closeAfterSave)
    }

    fun saveTab(tabId: String, showToast: Boolean = false, closeAfterSave: Boolean = false) {
        val tab = _uiState.value.tabs.firstOrNull { it.id == tabId } ?: return
        val contentToSave = tab.content
        viewModelScope.launch {
            repository.writeFileText(tab.id, contentToSave)
                .onSuccess {
                    _uiState.update { state ->
                        val updated = state.tabs.map {
                            if (it.id == tabId) it.copy(savedContent = contentToSave) else it
                        }
                        state.copy(tabs = updated)
                    }
                    if (tab.name == "project.godot") {
                        refreshProjectTree()
                    }
                    if (showToast) showSnackbar("Saved ${tab.name}", SnackbarTone.Success)
                    if (closeAfterSave) {
                        val latest = _uiState.value.tabs.firstOrNull { it.id == tabId }
                        if (latest == null || !latest.isDirty) {
                            forceCloseTab(tabId)
                        } else {
                            showSnackbar("New edits were made during save; tab kept open.", SnackbarTone.Info)
                        }
                    }
                }
                .onFailure { err ->
                    showSnackbar(err.message ?: "Failed to save ${tab.name}.", SnackbarTone.Error)
                }
        }
    }

    private suspend fun flushAllDirtyTabs(): Result<Unit> {
        autoSaveJob?.cancel()
        val failed = mutableListOf<String>()
        _uiState.value.tabs.filter { it.isDirty }.forEach { tab ->
            val snapshot = tab.content
            repository.writeFileText(tab.id, snapshot)
                .onSuccess {
                    _uiState.update { state ->
                        state.copy(
                            tabs = state.tabs.map { if (it.id == tab.id) it.copy(savedContent = snapshot) else it },
                        )
                    }
                }
                .onFailure { failed.add(tab.name) }
        }
        return if (failed.isEmpty()) {
            Result.success(Unit)
        } else {
            Result.failure(java.io.IOException("Failed to save: ${failed.joinToString(", ")}"))
        }
    }

    private fun scheduleAutoSave(tabId: String) {
        autoSaveJob?.cancel()
        autoSaveJob = viewModelScope.launch {
            delay(1200)
            saveTab(tabId, showToast = false)
        }
    }

    // File CRUD directly on real filesystem (supports nested relative paths; classified by final segment extension)
    fun createNewFile(parentRelativePath: String, filePath: String, openAfterCreate: Boolean = true) {
        createEntry(parentRelativePath, filePath, openIfFile = openAfterCreate)
    }

    fun createNewFolder(parentRelativePath: String, folderPath: String) {
        createEntry(parentRelativePath, folderPath, openIfFile = true)
    }

    private fun createEntry(parentRelativePath: String, entryPath: String, openIfFile: Boolean) {
        val project = _uiState.value.project ?: return
        viewModelScope.launch {
            repository.createEntryAtPath(project, parentRelativePath, entryPath)
                .onSuccess { node ->
                    dismissModal()
                    val ancestorIds = ancestorFolderIds(
                        projectPath = project.path,
                        relativePath = node.relativePath,
                        includeSelf = node.isDirectory,
                    )
                    _uiState.update { state ->
                        state.copy(expandedFolderIds = state.expandedFolderIds + ancestorIds)
                    }
                    refreshProjectTree()
                    if (node.isDirectory) {
                        showSnackbar("Created folder ${node.relativePath}", SnackbarTone.Success)
                    } else {
                        if (openIfFile && node.isTextEditable) openFile(node)
                        showSnackbar("Created ${node.relativePath}", SnackbarTone.Success)
                    }
                }
                .onFailure { err ->
                    val tone = if (err is com.example.data.EntryAlreadyExistsException) {
                        SnackbarTone.Warning
                    } else {
                        SnackbarTone.Error
                    }
                    showSnackbar(err.message ?: "Failed to create entry.", tone)
                }
        }
    }

    private fun ancestorFolderIds(projectPath: String, relativePath: String, includeSelf: Boolean): Set<String> {
        val segments = relativePath.split('/').filter { it.isNotEmpty() }
        val limit = if (includeSelf) segments.size else segments.size - 1
        if (limit <= 0) return emptySet()
        val ids = linkedSetOf<String>()
        var current = File(projectPath)
        for (i in 0 until limit) {
            current = File(current, segments[i])
            ids.add(current.absolutePath)
        }
        return ids
    }

    fun renameNode(node: ProjectFileNode, newName: String) {
        viewModelScope.launch {
            repository.renameNode(node, newName)
                .onSuccess { newId ->
                    dismissModal()
                    val cleanName = newName.trim()
                    val oldPrefix = node.id.trimEnd(File.separatorChar) + File.separatorChar
                    val newPrefix = newId.trimEnd(File.separatorChar) + File.separatorChar
                    val projectRoot = _uiState.value.project?.let { File(it.path) }
                    _uiState.update { state ->
                        val updatedTabs = state.tabs.map { tab ->
                            when {
                                tab.id == node.id -> {
                                    val newRel = projectRoot?.let {
                                        runCatching { File(newId).relativeTo(it).invariantSeparatorsPath }.getOrNull()
                                    } ?: tab.relativePath
                                    tab.copy(
                                        id = newId,
                                        name = cleanName,
                                        relativePath = newRel,
                                        language = SyntaxLanguage.fromFileName(cleanName),
                                    )
                                }
                                node.isDirectory && tab.id.startsWith(oldPrefix) -> {
                                    val childNewId = newPrefix + tab.id.removePrefix(oldPrefix)
                                    val newRel = projectRoot?.let {
                                        runCatching { File(childNewId).relativeTo(it).invariantSeparatorsPath }.getOrNull()
                                    } ?: tab.relativePath
                                    tab.copy(id = childNewId, relativePath = newRel)
                                }
                                else -> tab
                            }
                        }
                        val nextActiveId = when {
                            state.activeTabId == node.id -> newId
                            node.isDirectory && state.activeTabId?.startsWith(oldPrefix) == true ->
                                newPrefix + state.activeTabId.removePrefix(oldPrefix)
                            else -> state.activeTabId
                        }
                        val nextExpanded = state.expandedFolderIds.map { id ->
                            when {
                                id == node.id -> newId
                                node.isDirectory && id.startsWith(oldPrefix) -> newPrefix + id.removePrefix(oldPrefix)
                                else -> id
                            }
                        }.toSet()
                        state.copy(
                            tabs = updatedTabs,
                            activeTabId = nextActiveId,
                            expandedFolderIds = nextExpanded,
                        )
                    }
                    refreshProjectTree()
                    showSnackbar("Renamed to $cleanName", SnackbarTone.Success)
                }
                .onFailure { err ->
                    showSnackbar(err.message ?: "Rename failed.", SnackbarTone.Error)
                }
        }
    }

    fun deleteNode(node: ProjectFileNode) {
        viewModelScope.launch {
            repository.deleteNode(node)
                .onSuccess {
                    dismissModal()
                    val dirPrefix = node.id.trimEnd(File.separatorChar) + File.separatorChar
                    _uiState.update { state ->
                        val nextTabs = state.tabs.filterNot { tab ->
                            tab.id == node.id || (node.isDirectory && tab.id.startsWith(dirPrefix))
                        }
                        val activeRemoved = state.activeTabId != null && nextTabs.none { it.id == state.activeTabId }
                        val nextActive = if (activeRemoved) nextTabs.lastOrNull()?.id else state.activeTabId
                        val nextExpanded = state.expandedFolderIds.filterNot { id ->
                            id == node.id || (node.isDirectory && id.startsWith(dirPrefix))
                        }.toSet()
                        state.copy(
                            tabs = nextTabs,
                            activeTabId = nextActive,
                            expandedFolderIds = nextExpanded,
                        )
                    }
                    refreshProjectTree()
                    showSnackbar("Deleted ${node.name}", SnackbarTone.Info)
                }
                .onFailure { err ->
                    showSnackbar(err.message ?: "Delete failed.", SnackbarTone.Error)
                }
        }
    }

    // Find & Replace within active file
    fun toggleFindReplace() {
        _uiState.update {
            it.copy(findReplace = it.findReplace.copy(visible = !it.findReplace.visible))
        }
        refreshFindMatches()
    }

    fun updateFindState(
        query: String = _uiState.value.findReplace.query,
        replacement: String = _uiState.value.findReplace.replacement,
        useRegex: Boolean = _uiState.value.findReplace.useRegex,
        caseSensitive: Boolean = _uiState.value.findReplace.caseSensitive,
    ) {
        _uiState.update {
            it.copy(
                findReplace = it.findReplace.copy(
                    query = query,
                    replacement = replacement,
                    useRegex = useRegex,
                    caseSensitive = caseSensitive,
                    activeMatchIndex = 0,
                ),
            )
        }
        refreshFindMatches()
    }

    private fun refreshFindMatches() {
        val tab = _uiState.value.activeTab ?: return
        val fr = _uiState.value.findReplace
        val (matches, error) = CodeEditorUtils.findAllMatches(tab.content, fr.query, fr.useRegex, fr.caseSensitive)
        val safeIdx = if (matches.isEmpty()) 0 else fr.activeMatchIndex.coerceIn(0, matches.lastIndex)
        _uiState.update {
            it.copy(findReplace = it.findReplace.copy(matches = matches, activeMatchIndex = safeIdx, regexError = error))
        }
    }

    fun stepFindMatch(delta: Int) {
        val fr = _uiState.value.findReplace
        if (fr.matches.isEmpty()) return
        val next = (fr.activeMatchIndex + delta + fr.matches.size) % fr.matches.size
        val range = fr.matches[next]
        _uiState.update { state ->
            state.copy(
                findReplace = state.findReplace.copy(activeMatchIndex = next),
                tabs = state.tabs.map { tab ->
                    if (tab.id == state.activeTabId) tab.copy(cursorIndex = range.first, selectionEnd = range.last + 1)
                    else tab
                },
            )
        }
    }

    fun replaceAllInActiveTab() {
        val tab = _uiState.value.activeTab ?: return
        val fr = _uiState.value.findReplace
        if (fr.query.isEmpty() || fr.regexError != null) return
        val updated = CodeEditorUtils.replaceAllMatches(tab.content, fr.query, fr.replacement, fr.useRegex, fr.caseSensitive)
        if (updated != tab.content) {
            onEditorTextChanged(updated, 0, 0)
            refreshFindMatches()
            showSnackbar("Replaced ${fr.matches.size} occurrences", SnackbarTone.Success)
        }
    }

    /**
     * Checks Godot engine version compatibility first, then flushes open tabs and launches directly from real path.
     */
    fun requestRunGodotPreview(onLaunchIntent: (Intent) -> Unit) {
        val current = _uiState.value
        val project = current.project ?: return
        if (current.isPreparingPreview || current.isPreviewRunning) return
        viewModelScope.launch {
            _uiState.update { it.copy(isPreparingPreview = true) }
            val flushResult = flushAllDirtyTabs()
            if (flushResult.isFailure) {
                _uiState.update { it.copy(isPreparingPreview = false) }
                showSnackbar(flushResult.exceptionOrNull()?.message ?: "Save failed; preview aborted.", SnackbarTone.Error)
                return@launch
            }
            val godotFile = File(project.path, "project.godot")
            val detected = if (godotFile.exists()) {
                runCatching { CodeEditorUtils.detectGodotVersion(godotFile.readText(Charsets.UTF_8)) }.getOrNull()
            } else {
                null
            }
            if (!CodeEditorUtils.isVersionCompatible(detected, GodotRuntimeManager.EMBEDDED_GODOT_VERSION)) {
                _uiState.update {
                    it.copy(
                        isPreparingPreview = false,
                        activeModal = EditorModal.VersionMismatchWarning(
                            detectedVersion = detected.orEmpty(),
                            embeddedVersion = GodotRuntimeManager.EMBEDDED_GODOT_VERSION,
                        ),
                    )
                }
                return@launch
            }
            startPreviewActivity(project, onLaunchIntent)
        }
    }

    fun launchGodotPreviewNow(onLaunchIntent: (Intent) -> Unit) {
        val current = _uiState.value
        val project = current.project ?: return
        if (current.isPreparingPreview || current.isPreviewRunning) return
        dismissModal()
        viewModelScope.launch {
            _uiState.update { it.copy(isPreparingPreview = true) }
            val flushResult = flushAllDirtyTabs()
            if (flushResult.isFailure) {
                _uiState.update { it.copy(isPreparingPreview = false) }
                showSnackbar(flushResult.exceptionOrNull()?.message ?: "Save failed; preview aborted.", SnackbarTone.Error)
                return@launch
            }
            startPreviewActivity(project, onLaunchIntent)
        }
    }

    private fun startPreviewActivity(project: ActiveProject, onLaunchIntent: (Intent) -> Unit) {
        val projectDir = File(project.path)
        val godotFile = File(projectDir, "project.godot")
        val godotText = if (godotFile.isFile) runCatching { godotFile.readText(Charsets.UTF_8) }.getOrNull() else null
        val pckFile = GodotRuntimeManager.runtimePackFile(getApplication(), project.name)
        val cmdLine = runCatching {
            GodotRuntimeManager.buildCommandLine(projectDir.absolutePath, pckFile.absolutePath).joinToString(" ")
        }.getOrNull()
        val now = System.currentTimeMillis()
        activeRunContext = DiagnosticRunContext(
            runId = "run_$now",
            timestampMillis = now,
            projectName = project.name,
            projectRootPath = projectDir.absolutePath,
            hasProjectGodot = godotFile.isFile,
            hasMainScene = godotText?.let { CodeEditorUtils.parseMainScenePath(it) != null } ?: false,
            hasGodotCache = File(projectDir, ".godot").isDirectory,
            pckPath = pckFile.absolutePath,
            pckSizeBytes = if (pckFile.isFile) pckFile.length() else null,
            commandLine = cmdLine,
            activeTabPath = _uiState.value.activeTab?.relativePath,
        )
        _uiState.update { it.copy(isPreparingPreview = false, isPreviewRunning = true) }
        appendConsoleLog(LogLevel.INFO, "Runner", "Launching '${project.name}' from ${projectDir.absolutePath}")
        val intent = GodotRuntimeManager.buildPreviewIntent(getApplication(), projectDir, project.name).apply {
            putExtra(GodotPreviewActivity.EXTRA_PREVIEW_ORIENTATION, _uiState.value.preferences.previewOrientation.id)
        }
        onLaunchIntent(intent)
    }

    fun onReturnedFromPreview() {
        _uiState.update { it.copy(isPreviewRunning = false) }
        val capturedContext = activeRunContext
        viewModelScope.launch {
            val persisted = GodotRuntimeManager.readPersistedLogs(getApplication())
            val logsToAnalyze = if (persisted.isNotEmpty()) persisted else _uiState.value.consoleLogs
            if (logsToAnalyze.isNotEmpty()) {
                val report = withContext(Dispatchers.IO) {
                    val weights = diagnosticStore.loadFeedbackWeights()
                    val refreshedContext = capturedContext?.let { ctx ->
                        val pck = ctx.pckPath?.let { File(it) }
                        ctx.copy(pckSizeBytes = if (pck != null && pck.isFile) pck.length() else ctx.pckSizeBytes)
                    }
                    val built = ConsoleDiagnosticsEngine.analyze(logsToAnalyze, refreshedContext, weights)
                    diagnosticStore.saveReport(built)
                    built
                }
                val allReports = withContext(Dispatchers.IO) { diagnosticStore.loadReports() }
                _uiState.update {
                    it.copy(
                        consoleLogs = if (persisted.isNotEmpty()) persisted else it.consoleLogs,
                        diagnosticReports = allReports.ifEmpty { listOf(report) },
                    )
                }
            }
        }
    }

    fun recordDiagnosticFeedback(category: DiagnosticCategory, helpful: Boolean) {
        viewModelScope.launch(Dispatchers.IO) {
            diagnosticStore.recordFeedback(category, helpful)
            val weights = diagnosticStore.loadFeedbackWeights()
            val logs = _uiState.value.consoleLogs
            if (logs.isNotEmpty()) {
                val ctx = _uiState.value.latestDiagnosticReport?.context ?: activeRunContext
                val rebuilt = ConsoleDiagnosticsEngine.analyze(logs, ctx, weights)
                diagnosticStore.saveReport(rebuilt)
                val allReports = diagnosticStore.loadReports()
                _uiState.update { it.copy(diagnosticReports = allReports, feedbackWeights = weights) }
            } else {
                _uiState.update { it.copy(feedbackWeights = weights) }
            }
        }
        showSnackbar(
            if (helpful) "Marked diagnostic as helpful (saved locally)" else "Marked diagnostic as wrong (saved locally)",
            SnackbarTone.Info,
        )
    }

    fun saveDiagnosticReportToDownloads(report: DiagnosticReport, asJson: Boolean) {
        viewModelScope.launch {
            diagnosticStore.saveReportToDownloads(report, asJson)
                .onSuccess { path -> showSnackbar("Saved $path", SnackbarTone.Success) }
                .onFailure { err -> showSnackbar(err.message ?: "Failed to export diagnostic report.", SnackbarTone.Error) }
        }
    }

    fun shareDiagnosticReport(report: DiagnosticReport, asJson: Boolean, onShareIntent: (Intent) -> Unit) {
        val text = if (asJson) {
            ConsoleDiagnosticsEngine.toJson(report).toString(2)
        } else {
            ConsoleDiagnosticsEngine.toPlainText(report)
        }
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, "Diagnostic Report · ${report.runId}")
            putExtra(Intent.EXTRA_TEXT, text)
        }
        onShareIntent(Intent.createChooser(intent, "Share Diagnostic Report"))
    }

    fun stopPreviewFallback() {
        _uiState.update { it.copy(isPreviewRunning = false) }
        showSnackbar("Preview stopped", SnackbarTone.Info)
    }

    fun clearConsoleLogs() {
        GodotRuntimeManager.clearRunLog(getApplication())
        _uiState.update { it.copy(consoleLogs = emptyList()) }
    }

    private fun appendConsoleLog(level: LogLevel, tag: String, message: String) {
        val entry = ConsoleLogEntry(
            timestamp = GodotRuntimeManager.currentTimestamp(),
            level = level,
            tag = tag,
            message = message,
        )
        _uiState.update { it.copy(consoleLogs = (it.consoleLogs + entry).takeLast(250)) }
    }

    // Preferences
    fun setAutoSave(enabled: Boolean) {
        viewModelScope.launch { preferencesStore.setAutoSave(enabled) }
    }

    fun setFontSize(sizeSp: Float) {
        viewModelScope.launch { preferencesStore.setFontSize(sizeSp.coerceIn(10f, 24f)) }
    }

    fun setShowLineNumbers(show: Boolean) {
        viewModelScope.launch { preferencesStore.setShowLineNumbers(show) }
    }

    fun setWordWrap(wrap: Boolean) {
        viewModelScope.launch { preferencesStore.setWordWrap(wrap) }
    }

    fun setPreviewOrientation(mode: PreviewOrientationMode) {
        viewModelScope.launch { preferencesStore.setPreviewOrientation(mode) }
    }

    // Modals & Snackbar
    fun showModal(modal: EditorModal) {
        _uiState.update { it.copy(activeModal = modal) }
    }

    fun dismissModal() {
        _uiState.update { it.copy(activeModal = EditorModal.None) }
    }

    fun showSnackbar(message: String, tone: SnackbarTone = SnackbarTone.Info) {
        snackbarJob?.cancel()
        val data = PillSnackbarData(message = message, tone = tone)
        _uiState.update { it.copy(snackbar = data) }
        snackbarJob = viewModelScope.launch {
            delay(2800)
            _uiState.update { state ->
                if (state.snackbar?.id == data.id) state.copy(snackbar = null) else state
            }
        }
    }

    fun dismissSnackbar() {
        _uiState.update { it.copy(snackbar = null) }
    }
}
