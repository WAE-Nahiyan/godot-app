package com.example.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.NoteAdd
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.CreateNewFolder
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.DriveFileRenameOutline
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.ActiveProject
import com.example.data.ProjectFileNode
import com.example.ui.components.PillButton
import com.example.ui.components.PillButtonVariant
import com.example.ui.components.PillIconButton
import com.example.ui.components.fileLanguageIconAndTint
import com.example.ui.theme.GDScriptPadTheme

@Composable
fun FileTreePanel(
    project: ActiveProject?,
    activeFileId: String?,
    expandedFolderIds: Set<String>,
    onFileClick: (ProjectFileNode) -> Unit,
    onToggleFolder: (String) -> Unit,
    onNewFile: (parentRelPath: String) -> Unit,
    onNewFolder: (parentRelPath: String) -> Unit,
    onRenameNode: (ProjectFileNode) -> Unit,
    onDeleteNode: (ProjectFileNode) -> Unit,
    onRefresh: () -> Unit,
    onOpenSearch: () -> Unit = {},
    onOpenOtherProject: () -> Unit,
    onInitTemplate: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val tokens = GDScriptPadTheme.tokens

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(tokens.surfaceElevated)
            .padding(top = 8.dp),
    ) {
        // Header row
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = project?.name ?: "Workspace",
                    style = MaterialTheme.typography.titleMedium,
                    color = tokens.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = when {
                        project == null -> "No project open"
                        !project.hasProjectGodot -> "Missing project.godot"
                        project.engineVersion != null -> "Godot ${project.engineVersion} · Local"
                        else -> "Godot 4 · Local"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = if (project?.hasProjectGodot == false) tokens.accentWarning else tokens.textSecondary,
                )
            }
            PillIconButton(
                icon = Icons.AutoMirrored.Rounded.NoteAdd,
                contentDescription = "New file",
                enabled = project != null,
                visualSize = 36.dp,
                iconSize = 18.dp,
                onClick = { onNewFile("") },
                testTag = "tree_new_file_button",
            )
            PillIconButton(
                icon = Icons.Rounded.CreateNewFolder,
                contentDescription = "New folder",
                enabled = project != null,
                visualSize = 36.dp,
                iconSize = 18.dp,
                onClick = { onNewFolder("") },
                testTag = "tree_new_folder_button",
            )
            PillIconButton(
                icon = Icons.Rounded.Search,
                contentDescription = "Quick Open & Search",
                enabled = project != null,
                visualSize = 36.dp,
                iconSize = 18.dp,
                onClick = onOpenSearch,
                testTag = "tree_search_button",
            )
            PillIconButton(
                icon = Icons.Rounded.Refresh,
                contentDescription = "Refresh tree",
                enabled = project != null,
                visualSize = 36.dp,
                iconSize = 18.dp,
                onClick = onRefresh,
            )
        }

        HorizontalDivider(color = tokens.borderSubtle, thickness = 1.dp)

        if (project == null) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(20.dp),
                contentAlignment = Alignment.Center,
            ) {
                PillButton(
                    text = "Open Folder",
                    icon = Icons.Rounded.FolderOpen,
                    onClick = onOpenOtherProject,
                )
            }
        } else {
            if (!project.hasProjectGodot) {
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(12.dp),
                    shape = RoundedCornerShape(16.dp),
                    color = tokens.surfaceSecondary,
                ) {
                    Column(modifier = Modifier.padding(12.dp)) {
                        Text(
                            text = "No project.godot found",
                            style = MaterialTheme.typography.titleSmall,
                            color = tokens.accentWarning,
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = "Create minimal Godot 4 config & starter scene inside this folder.",
                            style = MaterialTheme.typography.bodySmall,
                            color = tokens.textSecondary,
                        )
                        Spacer(Modifier.height(10.dp))
                        PillButton(
                            text = "Init Template",
                            icon = Icons.Rounded.Add,
                            variant = PillButtonVariant.Secondary,
                            onClick = onInitTemplate,
                        )
                    }
                }
            }

            LazyColumn(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 6.dp)
                    .testTag("file_tree_list"),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                items(project.files, key = { it.id }) { node ->
                    FileTreeNodeRow(
                        node = node,
                        depth = 0,
                        activeFileId = activeFileId,
                        expandedFolderIds = expandedFolderIds,
                        onFileClick = onFileClick,
                        onToggleFolder = onToggleFolder,
                        onNewFile = onNewFile,
                        onNewFolder = onNewFolder,
                        onRenameNode = onRenameNode,
                        onDeleteNode = onDeleteNode,
                    )
                }
            }
        }

        HorizontalDivider(color = tokens.borderSubtle, thickness = 1.dp)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            PillButton(
                text = "Open Folder",
                icon = Icons.Rounded.FolderOpen,
                variant = PillButtonVariant.Secondary,
                onClick = onOpenOtherProject,
                modifier = Modifier.fillMaxWidth(),
                testTag = "drawer_open_project_button",
            )
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun FileTreeNodeRow(
    node: ProjectFileNode,
    depth: Int,
    activeFileId: String?,
    expandedFolderIds: Set<String>,
    onFileClick: (ProjectFileNode) -> Unit,
    onToggleFolder: (String) -> Unit,
    onNewFile: (parentRelPath: String) -> Unit,
    onNewFolder: (parentRelPath: String) -> Unit,
    onRenameNode: (ProjectFileNode) -> Unit,
    onDeleteNode: (ProjectFileNode) -> Unit,
) {
    val tokens = GDScriptPadTheme.tokens
    val isExpanded = node.id in expandedFolderIds
    val isSelected = node.id == activeFileId
    var menuOpen by remember { mutableStateOf(false) }

    val chevronRotation by animateFloatAsState(
        targetValue = if (isExpanded) 90f else 0f,
        animationSpec = tween(160),
        label = "folder_chevron",
    )

    Column {
        Box(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(50))
                    .background(if (isSelected) tokens.accentPrimary.copy(alpha = 0.16f) else androidx.compose.ui.graphics.Color.Transparent)
                    .combinedClickable(
                        onClick = { if (node.isDirectory) onToggleFolder(node.id) else onFileClick(node) },
                        onLongClick = { menuOpen = true },
                    )
                    .padding(start = (10 + depth * 16).dp, end = 4.dp, top = 6.dp, bottom = 6.dp)
                    .testTag("tree_node_${node.name}"),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (node.isDirectory) {
                    Icon(
                        imageVector = Icons.Rounded.ChevronRight,
                        contentDescription = null,
                        tint = tokens.textSecondary,
                        modifier = Modifier
                            .size(18.dp)
                            .rotate(chevronRotation),
                    )
                    Spacer(Modifier.width(4.dp))
                    Icon(
                        imageVector = if (isExpanded) Icons.Rounded.FolderOpen else Icons.Rounded.Folder,
                        contentDescription = null,
                        tint = tokens.accentConfigTintCompat(),
                        modifier = Modifier.size(18.dp),
                    )
                } else {
                    Spacer(Modifier.width(22.dp))
                    val (icon, tint) = fileLanguageIconAndTint(node.language)
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        tint = tint,
                        modifier = Modifier.size(17.dp),
                    )
                }
                Spacer(Modifier.width(8.dp))
                Text(
                    text = node.name,
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (isSelected) tokens.textPrimary else tokens.textPrimary.copy(alpha = 0.88f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                PillIconButton(
                    icon = Icons.Rounded.MoreVert,
                    contentDescription = "Actions for ${node.name}",
                    containerColor = androidx.compose.ui.graphics.Color.Transparent,
                    iconTint = tokens.textSecondary,
                    visualSize = 32.dp,
                    iconSize = 16.dp,
                    onClick = { menuOpen = true },
                )
            }

            DropdownMenu(
                expanded = menuOpen,
                onDismissRequest = { menuOpen = false },
                containerColor = tokens.surfaceSecondary,
            ) {
                if (node.isDirectory) {
                    DropdownMenuItem(
                        text = { Text("New File", color = tokens.textPrimary) },
                        leadingIcon = { Icon(Icons.AutoMirrored.Rounded.NoteAdd, null, tint = tokens.accentInfo) },
                        onClick = {
                            menuOpen = false
                            onNewFile(node.relativePath)
                        },
                    )
                    DropdownMenuItem(
                        text = { Text("New Folder", color = tokens.textPrimary) },
                        leadingIcon = { Icon(Icons.Rounded.CreateNewFolder, null, tint = tokens.tintConfig) },
                        onClick = {
                            menuOpen = false
                            onNewFolder(node.relativePath)
                        },
                    )
                }
                DropdownMenuItem(
                    text = { Text("Rename", color = tokens.textPrimary) },
                    leadingIcon = { Icon(Icons.Rounded.DriveFileRenameOutline, null, tint = tokens.textPrimary) },
                    onClick = {
                        menuOpen = false
                        onRenameNode(node)
                    },
                )
                DropdownMenuItem(
                    text = { Text("Delete", color = tokens.accentError) },
                    leadingIcon = { Icon(Icons.Rounded.DeleteOutline, null, tint = tokens.accentError) },
                    onClick = {
                        menuOpen = false
                        onDeleteNode(node)
                    },
                )
            }
        }

        if (node.isDirectory) {
            AnimatedVisibility(
                visible = isExpanded,
                enter = expandVertically(tween(180)) + fadeIn(tween(150)),
                exit = shrinkVertically(tween(160)) + fadeOut(tween(120)),
            ) {
                Column {
                    node.children.forEach { child ->
                        FileTreeNodeRow(
                            node = child,
                            depth = depth + 1,
                            activeFileId = activeFileId,
                            expandedFolderIds = expandedFolderIds,
                            onFileClick = onFileClick,
                            onToggleFolder = onToggleFolder,
                            onNewFile = onNewFile,
                            onNewFolder = onNewFolder,
                            onRenameNode = onRenameNode,
                            onDeleteNode = onDeleteNode,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun com.example.ui.theme.AppTokens.accentConfigTintCompat() = tintConfig
