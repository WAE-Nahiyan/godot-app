package com.example.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.DriveFileRenameOutline
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.IosShare
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.example.R
import com.example.data.ImportProgress
import com.example.data.ProjectSummary
import com.example.editor.CodeEditorUtils
import com.example.ui.components.PillButton
import com.example.ui.components.PillButtonVariant
import com.example.ui.components.PillIconButton
import com.example.ui.theme.GDScriptPadTheme

/**
 * Project Home launch screen: reads all project folders directly from app-owned `projects/` directory.
 * Provides Import (copy from SAF), Create New Project, Rename, Duplicate, Delete, and Export/Share ZIP.
 */
@Composable
fun ProjectHomeScreen(
    projects: List<ProjectSummary>,
    isLoading: Boolean,
    importProgress: ImportProgress?,
    isExporting: Boolean,
    onImportProject: () -> Unit,
    onCancelImport: () -> Unit,
    onNewProject: () -> Unit,
    onOpenProject: (ProjectSummary) -> Unit,
    onRenameProject: (ProjectSummary) -> Unit,
    onDuplicateProject: (ProjectSummary) -> Unit,
    onDeleteProject: (ProjectSummary) -> Unit,
    onExportProject: (ProjectSummary) -> Unit,
    modifier: Modifier = Modifier,
) {
    val tokens = GDScriptPadTheme.tokens
    val logoPlaceholder = if (LocalInspectionMode.current) painterResource(R.drawable.ic_app_logo) else null
    val heroPlaceholder = if (LocalInspectionMode.current) painterResource(R.drawable.img_empty_project) else null

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(tokens.bgBase)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 20.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Column(
            modifier = Modifier
                .widthIn(max = 520.dp)
                .fillMaxWidth(),
        ) {
            // App Header: Logo + Title
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.padding(bottom = 18.dp),
            ) {
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = tokens.surfaceElevated,
                    border = BorderStroke(1.dp, tokens.borderSubtle),
                    modifier = Modifier.size(48.dp),
                ) {
                    AsyncImage(
                        model = R.drawable.ic_app_logo,
                        contentDescription = "GDScript Pad logo",
                        placeholder = logoPlaceholder,
                        error = logoPlaceholder,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
                Spacer(Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.app_name),
                        style = MaterialTheme.typography.headlineSmall,
                        color = tokens.textPrimary,
                    )
                    Text(
                        text = "Local Godot 4 editor · On-device storage",
                        style = MaterialTheme.typography.bodySmall,
                        color = tokens.textSecondary,
                    )
                }
                if (isExporting) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(20.dp),
                        strokeWidth = 2.dp,
                        color = tokens.accentInfo,
                    )
                }
            }

            // Hero banner
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(16f / 9f),
                shape = RoundedCornerShape(24.dp),
                color = tokens.surfaceElevated,
                border = BorderStroke(1.dp, tokens.borderSubtle),
            ) {
                AsyncImage(
                    model = R.drawable.img_empty_project,
                    contentDescription = "GDScript Pad workspace banner",
                    placeholder = heroPlaceholder,
                    error = heroPlaceholder,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            }

            Spacer(Modifier.height(18.dp))

            // Animated import copy progress pill
            AnimatedVisibility(
                visible = importProgress != null,
                enter = fadeIn(),
                exit = fadeOut(),
            ) {
                importProgress?.let { progress ->
                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(bottom = 14.dp),
                        shape = RoundedCornerShape(50),
                        color = tokens.surfaceSecondary,
                        border = BorderStroke(1.dp, tokens.accentInfo.copy(alpha = 0.6f)),
                    ) {
                        Row(
                            modifier = Modifier.padding(start = 16.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(16.dp),
                                strokeWidth = 2.dp,
                                color = tokens.accentInfo,
                            )
                            Spacer(Modifier.width(10.dp))
                            Text(
                                text = "Copying ${progress.projectName} · ${progress.copiedFiles} files (${progress.currentFile})",
                                style = MaterialTheme.typography.bodySmall,
                                color = tokens.textPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            PillIconButton(
                                icon = Icons.Rounded.Close,
                                contentDescription = "Cancel import",
                                containerColor = Color.Transparent,
                                iconTint = tokens.textSecondary,
                                visualSize = 32.dp,
                                iconSize = 18.dp,
                                onClick = onCancelImport,
                                testTag = "cancel_import_button",
                            )
                        }
                    }
                }
            }

            // Two prominent pill CTAs: Import Project + New Project
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                PillButton(
                    text = "Import Project",
                    icon = Icons.Rounded.FolderOpen,
                    variant = PillButtonVariant.Secondary,
                    loading = importProgress != null,
                    enabled = !isLoading,
                    onClick = onImportProject,
                    modifier = Modifier.weight(1f),
                    testTag = "import_project_button",
                )
                PillButton(
                    text = "New Project",
                    icon = Icons.Rounded.Add,
                    variant = PillButtonVariant.Primary,
                    enabled = !isLoading && importProgress == null,
                    onClick = onNewProject,
                    modifier = Modifier.weight(1f),
                    testTag = "new_project_button",
                )
            }

            Spacer(Modifier.height(26.dp))

            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.padding(bottom = 10.dp),
            ) {
                Icon(
                    imageVector = Icons.Rounded.History,
                    contentDescription = null,
                    tint = tokens.textSecondary,
                    modifier = Modifier.size(16.dp),
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    text = "Projects (${projects.size})",
                    style = MaterialTheme.typography.titleSmall,
                    color = tokens.textSecondary,
                )
            }

            if (projects.isEmpty()) {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(20.dp),
                    color = tokens.surfaceElevated,
                    border = BorderStroke(1.dp, tokens.borderSubtle),
                ) {
                    Column(
                        modifier = Modifier.padding(20.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Text(
                            text = "No local projects yet",
                            style = MaterialTheme.typography.titleSmall,
                            color = tokens.textPrimary,
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = "Import a Godot folder (copied into app storage) or create a new Empty, 2D Scene, or Control UI project.",
                            style = MaterialTheme.typography.bodySmall,
                            color = tokens.textSecondary,
                        )
                    }
                }
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    projects.forEach { proj ->
                        ProjectSummaryCard(
                            project = proj,
                            onOpen = { onOpenProject(proj) },
                            onRename = { onRenameProject(proj) },
                            onDuplicate = { onDuplicateProject(proj) },
                            onExport = { onExportProject(proj) },
                            onDelete = { onDeleteProject(proj) },
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ProjectSummaryCard(
    project: ProjectSummary,
    onOpen: () -> Unit,
    onRename: () -> Unit,
    onDuplicate: () -> Unit,
    onExport: () -> Unit,
    onDelete: () -> Unit,
) {
    val tokens = GDScriptPadTheme.tokens
    var menuOpen by remember { mutableStateOf(false) }
    val relativeTime = remember(project.lastModifiedMillis) {
        CodeEditorUtils.formatRelativeTime(project.lastModifiedMillis)
    }

    Box(modifier = Modifier.fillMaxWidth()) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(18.dp))
                .combinedClickable(
                    onClick = onOpen,
                    onLongClick = { menuOpen = true },
                ),
            shape = RoundedCornerShape(18.dp),
            color = tokens.surfaceElevated,
            border = BorderStroke(1.dp, tokens.borderSubtle),
        ) {
            Row(
                modifier = Modifier.padding(start = 14.dp, end = 4.dp, top = 10.dp, bottom = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = if (project.hasProjectGodot) tokens.accentSuccess.copy(alpha = 0.14f) else tokens.accentWarning.copy(alpha = 0.14f),
                    modifier = Modifier.size(42.dp),
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Rounded.FolderOpen,
                            contentDescription = null,
                            tint = if (project.hasProjectGodot) tokens.accentSuccess else tokens.accentWarning,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                }
                Spacer(Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = project.name,
                            style = MaterialTheme.typography.titleSmall,
                            color = tokens.textPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = relativeTime,
                            style = MaterialTheme.typography.labelSmall,
                            color = tokens.textSecondary,
                        )
                    }
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = when {
                            !project.hasProjectGodot -> "Missing project.godot"
                            project.engineVersion != null -> "Godot ${project.engineVersion} · projects/${project.name}"
                            else -> "projects/${project.name}"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = if (!project.hasProjectGodot) tokens.accentWarning else tokens.textSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                PillIconButton(
                    icon = Icons.Rounded.MoreVert,
                    contentDescription = "Options for ${project.name}",
                    containerColor = Color.Transparent,
                    iconTint = tokens.textSecondary,
                    visualSize = 36.dp,
                    iconSize = 18.dp,
                    onClick = { menuOpen = true },
                )
            }
        }

        DropdownMenu(
            expanded = menuOpen,
            onDismissRequest = { menuOpen = false },
            containerColor = tokens.surfaceSecondary,
        ) {
            DropdownMenuItem(
                text = { Text("Rename", color = tokens.textPrimary) },
                leadingIcon = { Icon(Icons.Rounded.DriveFileRenameOutline, null, tint = tokens.textPrimary) },
                onClick = {
                    menuOpen = false
                    onRename()
                },
            )
            DropdownMenuItem(
                text = { Text("Duplicate", color = tokens.textPrimary) },
                leadingIcon = { Icon(Icons.Rounded.ContentCopy, null, tint = tokens.accentInfo) },
                onClick = {
                    menuOpen = false
                    onDuplicate()
                },
            )
            DropdownMenuItem(
                text = { Text("Export / Share ZIP", color = tokens.textPrimary) },
                leadingIcon = { Icon(Icons.Rounded.IosShare, null, tint = tokens.accentSuccess) },
                onClick = {
                    menuOpen = false
                    onExport()
                },
            )
            DropdownMenuItem(
                text = { Text("Delete", color = tokens.accentError) },
                leadingIcon = { Icon(Icons.Rounded.DeleteOutline, null, tint = tokens.accentError) },
                onClick = {
                    menuOpen = false
                    onDelete()
                },
            )
        }
    }
}
