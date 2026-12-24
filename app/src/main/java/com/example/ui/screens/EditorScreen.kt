package com.example.ui.screens

import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.Redo
import androidx.compose.material.icons.automirrored.rounded.Undo
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.IosShare
import androidx.compose.material.icons.rounded.Menu
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Save
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.LogLevel
import com.example.data.ProjectSummary
import com.example.editor.CodeEditorUtils
import com.example.ui.components.AnimatedDirtyDot
import com.example.ui.components.AnimatedDrawer
import com.example.ui.components.AnimatedPillTabs
import com.example.ui.components.FloatingPillSnackbar
import com.example.ui.components.PillButton
import com.example.ui.components.PillButtonVariant
import com.example.ui.components.PillIconButton
import com.example.ui.components.RunStopMorphButton
import com.example.ui.theme.GDScriptPadTheme
import com.example.ui.theme.JetBrainsMonoFontFamily

@Composable
fun EditorScreen(
    state: EditorUiState,
    onImportZip: () -> Unit,
    onImportFolder: () -> Unit,
    onCreateExportZipDocument: (String) -> Unit,
    onShareIntent: (Intent) -> Unit,
    onLaunchPreviewIntent: (Intent) -> Unit,
    viewModel: EditorViewModel,
) {
    val tokens = GDScriptPadTheme.tokens
    var overflowOpen by remember { mutableStateOf(false) }

    BackHandler(enabled = state.project != null && state.activeModal is EditorModal.None) {
        if (state.isDrawerOpen) {
            viewModel.setDrawerOpen(false)
        } else {
            viewModel.returnToProjectHome()
        }
    }

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .background(tokens.bgBase),
    ) {
        val isSplitPane = maxWidth >= 680.dp
        val isCompact = maxWidth < 380.dp

        Box(
            modifier = Modifier
                .fillMaxSize()
                .windowInsetsPadding(WindowInsets.safeDrawing.union(WindowInsets.ime)),
        ) {
            AnimatedContent(
                targetState = state.project == null,
                transitionSpec = {
                    (fadeIn(tween(220)) + scaleIn(initialScale = 0.98f, animationSpec = tween(220)))
                        .togetherWith(fadeOut(tween(150)))
                },
                label = "home_editor_transition",
            ) { isHome ->
                if (isHome) {
                    ProjectHomeScreen(
                        projects = state.projects,
                        isLoading = state.isLoadingProject,
                        importProgress = state.importProgress,
                        isExporting = state.isExporting,
                        onImportProject = { viewModel.showModal(EditorModal.ImportSourcePicker) },
                        onCancelImport = { viewModel.cancelImport() },
                        onNewProject = { viewModel.showModal(EditorModal.NewProject) },
                        onOpenProject = { viewModel.openProject(it.path) },
                        onRenameProject = { viewModel.showModal(EditorModal.RenameProject(it)) },
                        onDuplicateProject = { viewModel.duplicateProject(it) },
                        onDeleteProject = { viewModel.showModal(EditorModal.ConfirmDeleteProject(it)) },
                        onExportProject = { viewModel.showModal(EditorModal.ExportOptions(it)) },
                    )
                } else {
                    Column(modifier = Modifier.fillMaxSize()) {
                        // 1. Top App Bar
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            color = tokens.surfaceElevated,
                            tonalElevation = 3.dp,
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(60.dp)
                                    .padding(horizontal = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                PillIconButton(
                                    icon = Icons.Rounded.Menu,
                                    contentDescription = stringResource(R.string.toggle_file_tree),
                                    highlighted = state.isDrawerOpen,
                                    onClick = { viewModel.toggleDrawer() },
                                    testTag = "toggle_drawer_button",
                                )

                                Spacer(Modifier.width(6.dp))

                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = state.project?.name ?: stringResource(R.string.app_name),
                                        style = MaterialTheme.typography.titleMedium,
                                        color = tokens.textPrimary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Text(
                                            text = state.activeTab?.name ?: "Select a file",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = tokens.textSecondary,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                        Spacer(Modifier.width(6.dp))
                                        AnimatedDirtyDot(visible = state.activeTab?.isDirty == true, size = 7.dp)
                                    }
                                }

                                PillIconButton(
                                    icon = Icons.Rounded.Save,
                                    contentDescription = stringResource(R.string.save_file),
                                    enabled = state.activeTab?.isDirty == true,
                                    highlighted = state.activeTab?.isDirty == true,
                                    onClick = { viewModel.saveActiveTab() },
                                    testTag = "save_file_button",
                                )

                                Spacer(Modifier.width(4.dp))

                                RunStopMorphButton(
                                    isRunning = state.isPreviewRunning,
                                    isPreparing = state.isPreparingPreview,
                                    enabled = state.project != null,
                                    compact = isCompact,
                                    onRun = { viewModel.requestRunGodotPreview(onLaunchPreviewIntent) },
                                    onStop = { viewModel.stopPreviewFallback() },
                                    testTag = "run_stop_button",
                                )

                                Box {
                                    PillIconButton(
                                        icon = Icons.Rounded.MoreVert,
                                        contentDescription = stringResource(R.string.more_options),
                                        showBadgeDot = state.lastRunErrorCount > 0,
                                        badgeColor = tokens.accentError,
                                        onClick = { overflowOpen = true },
                                        testTag = "overflow_menu_button",
                                    )
                                    DropdownMenu(
                                        expanded = overflowOpen,
                                        onDismissRequest = { overflowOpen = false },
                                        containerColor = tokens.surfaceSecondary,
                                    ) {
                                        DropdownMenuItem(
                                            text = { Text("Projects Home", color = tokens.textPrimary) },
                                            leadingIcon = { Icon(Icons.Rounded.Home, null, tint = tokens.accentPrimary) },
                                            onClick = {
                                                overflowOpen = false
                                                viewModel.returnToProjectHome()
                                            },
                                        )
                                        DropdownMenuItem(
                                            text = { Text("Export / Share ZIP", color = tokens.textPrimary) },
                                            leadingIcon = { Icon(Icons.Rounded.IosShare, null, tint = tokens.accentSuccess) },
                                            onClick = {
                                                overflowOpen = false
                                                state.project?.let { p ->
                                                    viewModel.showModal(
                                                        EditorModal.ExportOptions(
                                                            ProjectSummary(p.name, p.path, System.currentTimeMillis(), p.hasProjectGodot, p.engineVersion, p.resolvedRootRelativePath),
                                                        ),
                                                    )
                                                }
                                            },
                                        )
                                        DropdownMenuItem(
                                            text = { Text("Import Project", color = tokens.textPrimary) },
                                            leadingIcon = { Icon(Icons.Rounded.FolderOpen, null, tint = tokens.accentInfo) },
                                            onClick = {
                                                overflowOpen = false
                                                viewModel.showModal(EditorModal.ImportSourcePicker)
                                            },
                                        )
                                        DropdownMenuItem(
                                            text = {
                                                val errCount = state.lastRunErrorCount
                                                val label = if (errCount > 0) "Godot Console ($errCount)" else "Godot Console"
                                                Text(label, color = if (errCount > 0) tokens.accentError else tokens.textPrimary)
                                            },
                                            leadingIcon = {
                                                Icon(
                                                    Icons.Rounded.Terminal,
                                                    null,
                                                    tint = if (state.lastRunErrorCount > 0) tokens.accentError else tokens.accentSuccess,
                                                )
                                            },
                                            onClick = {
                                                overflowOpen = false
                                                viewModel.showModal(EditorModal.Console)
                                            },
                                        )
                                        DropdownMenuItem(
                                            text = { Text("Editor Settings", color = tokens.textPrimary) },
                                            leadingIcon = { Icon(Icons.Rounded.Tune, null, tint = tokens.textSecondary) },
                                            onClick = {
                                                overflowOpen = false
                                                viewModel.showModal(EditorModal.Settings)
                                            },
                                        )
                                    }
                                }
                            }
                        }
                        HorizontalDivider(color = tokens.borderSubtle, thickness = 1.dp)

                        // 2. Workspace
                        Box(modifier = Modifier.weight(1f)) {
                            AnimatedDrawer(
                                isOpen = state.isDrawerOpen,
                                isSplitPane = isSplitPane,
                                onDismiss = { viewModel.setDrawerOpen(false) },
                                drawerContent = {
                                    FileTreePanel(
                                        project = state.project,
                                        activeFileId = state.activeTabId,
                                        expandedFolderIds = state.expandedFolderIds,
                                        onFileClick = { viewModel.openFile(it, closeDrawerOnOpen = !isSplitPane) },
                                        onToggleFolder = { viewModel.toggleFolderExpanded(it) },
                                        onNewFile = { viewModel.showModal(EditorModal.NewFile(it)) },
                                        onNewFolder = { viewModel.showModal(EditorModal.NewFolder(it)) },
                                        onRenameNode = { viewModel.showModal(EditorModal.RenameNode(it)) },
                                        onDeleteNode = { viewModel.showModal(EditorModal.ConfirmDeleteNode(it)) },
                                        onRefresh = { viewModel.refreshProjectTree() },
                                        onOpenSearch = { viewModel.showModal(EditorModal.SearchProject) },
                                        onOpenOtherProject = {
                                            viewModel.setDrawerOpen(false)
                                            viewModel.showModal(EditorModal.ImportSourcePicker)
                                        },
                                        onInitTemplate = { viewModel.initializeTemplateInCurrentFolder() },
                                    )
                                },
                            ) {
                                Column(modifier = Modifier.fillMaxSize()) {
                                    AnimatedPillTabs(
                                        tabs = state.tabs,
                                        activeTabId = state.activeTabId,
                                        onSelectTab = { viewModel.selectTab(it) },
                                        onCloseTab = { viewModel.requestCloseTab(it) },
                                    )
                                    val active = state.activeTab
                                    if (active == null) {
                                        Box(
                                            modifier = Modifier
                                                .weight(1f)
                                                .fillMaxWidth()
                                                .background(tokens.editorSurface)
                                                .padding(24.dp),
                                            contentAlignment = Alignment.Center,
                                        ) {
                                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                                Text(
                                                    "No file open",
                                                    style = MaterialTheme.typography.titleMedium,
                                                    color = tokens.textPrimary,
                                                )
                                                Spacer(Modifier.height(6.dp))
                                                Text(
                                                    "Open the file tree drawer to pick or create a script.",
                                                    style = MaterialTheme.typography.bodySmall,
                                                    color = tokens.textSecondary,
                                                )
                                                Spacer(Modifier.height(16.dp))
                                                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                                    PillButton(
                                                        text = "Files",
                                                        icon = Icons.Rounded.Menu,
                                                        variant = PillButtonVariant.Primary,
                                                        onClick = { viewModel.setDrawerOpen(true) },
                                                    )
                                                    PillButton(
                                                        text = "Projects",
                                                        icon = Icons.AutoMirrored.Rounded.ArrowBack,
                                                        variant = PillButtonVariant.Secondary,
                                                        onClick = { viewModel.returnToProjectHome() },
                                                    )
                                                }
                                            }
                                        }
                                    } else {
                                        CodeEditorPane(
                                            tab = active,
                                            fontSizeSp = state.preferences.fontSizeSp,
                                            showLineNumbers = state.preferences.showLineNumbers,
                                            wordWrap = state.preferences.wordWrap,
                                            findReplace = state.findReplace,
                                            onTextChanged = { t, c, s -> viewModel.onEditorTextChanged(t, c, s) },
                                            onUpdateFind = { q, r, rx, cs -> viewModel.updateFindState(q, r, rx, cs) },
                                            onStepFind = { viewModel.stepFindMatch(it) },
                                            onReplaceAll = { viewModel.replaceAllInActiveTab() },
                                            onCloseFind = { viewModel.toggleFindReplace() },
                                            onJumpToLine = { viewModel.jumpToLineInActiveTab(it) },
                                            modifier = Modifier.weight(1f),
                                        )
                                    }
                                }
                            }
                        }

                        // 3. Bottom Status Bar
                        HorizontalDivider(color = tokens.borderSubtle, thickness = 1.dp)
                        val activeTab = state.activeTab
                        val (line, col) = remember(activeTab?.content, activeTab?.cursorIndex) {
                            if (activeTab == null) 1 to 1 else CodeEditorUtils.cursorLineAndColumn(activeTab.content, activeTab.cursorIndex)
                        }
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            color = tokens.surfaceElevated,
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(50.dp)
                                    .padding(horizontal = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Surface(
                                    shape = RoundedCornerShape(50),
                                    color = tokens.surfaceSecondary,
                                    border = BorderStroke(1.dp, tokens.borderSubtle),
                                ) {
                                    Text(
                                        text = if (activeTab != null) "Ln $line, Col $col · UTF-8 · ${activeTab.language.label}" else "UTF-8 · Ready",
                                        fontFamily = JetBrainsMonoFontFamily,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = tokens.textSecondary,
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                Spacer(Modifier.weight(1f))
                                PillIconButton(
                                    icon = Icons.AutoMirrored.Rounded.Undo,
                                    contentDescription = stringResource(R.string.undo_action),
                                    enabled = activeTab?.canUndo == true,
                                    visualSize = 34.dp,
                                    iconSize = 18.dp,
                                    onClick = { viewModel.undo() },
                                    testTag = "undo_button",
                                )
                                PillIconButton(
                                    icon = Icons.AutoMirrored.Rounded.Redo,
                                    contentDescription = stringResource(R.string.redo_action),
                                    enabled = activeTab?.canRedo == true,
                                    visualSize = 34.dp,
                                    iconSize = 18.dp,
                                    onClick = { viewModel.redo() },
                                    testTag = "redo_button",
                                )
                                PillIconButton(
                                    icon = Icons.Rounded.Search,
                                    contentDescription = stringResource(R.string.find_replace),
                                    enabled = activeTab != null,
                                    highlighted = state.findReplace.visible,
                                    visualSize = 34.dp,
                                    iconSize = 18.dp,
                                    onClick = { viewModel.toggleFindReplace() },
                                    testTag = "find_replace_button",
                                )
                            }
                        }
                    }
                }
            }

            FloatingPillSnackbar(
                data = state.snackbar,
                onDismiss = { viewModel.dismissSnackbar() },
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = if (state.project != null) 62.dp else 18.dp),
            )
        }
    }

    EditorModalsHost(
        state = state,
        onDismiss = { viewModel.dismissModal() },
        onImportZip = onImportZip,
        onImportFolder = onImportFolder,
        onShareExportZip = { proj -> viewModel.exportProject(proj, onShareIntent) },
        onSaveExportToDownloads = { proj -> viewModel.saveProjectToDownloads(proj, onCreateExportZipDocument) },
        onSelectProjectRoot = { containerPath, rootRel -> viewModel.selectProjectRoot(containerPath, rootRel) },
        onCreateProject = { name, template -> viewModel.createNewProject(name, template) },
        onRenameProject = { proj, name -> viewModel.renameProject(proj, name) },
        onDeleteProject = { proj -> viewModel.deleteProject(proj) },
        onConfirmRunDespiteMismatch = { viewModel.launchGodotPreviewNow(onLaunchPreviewIntent) },
        onCreateFile = { parent, name -> viewModel.createNewFile(parent, name) },
        onCreateFolder = { parent, name -> viewModel.createNewFolder(parent, name) },
        onRenameNode = { node, name -> viewModel.renameNode(node, name) },
        onDeleteNode = { node -> viewModel.deleteNode(node) },
        onSaveAndCloseTab = { viewModel.saveTab(it, showToast = true, closeAfterSave = true) },
        onDiscardAndCloseTab = { viewModel.forceCloseTab(it) },
        onClearConsole = { viewModel.clearConsoleLogs() },
        onDiagnosticFeedback = { cat, helpful -> viewModel.recordDiagnosticFeedback(cat, helpful) },
        onSaveDiagnosticReport = { report, asJson -> viewModel.saveDiagnosticReportToDownloads(report, asJson) },
        onShareDiagnosticReport = { report, asJson -> viewModel.shareDiagnosticReport(report, asJson, onShareIntent) },
        onOpenFileAtLine = { path, line -> viewModel.openFileByPath(path, line) },
        onSearchProjectText = { q, rx, cs -> viewModel.searchProjectText(q, rx, cs) },
        onSetAutoSave = { viewModel.setAutoSave(it) },
        onSetFontSize = { viewModel.setFontSize(it) },
        onSetShowLineNumbers = { viewModel.setShowLineNumbers(it) },
        onSetWordWrap = { viewModel.setWordWrap(it) },
        onSetPreviewOrientation = { viewModel.setPreviewOrientation(it) },
    )
}
