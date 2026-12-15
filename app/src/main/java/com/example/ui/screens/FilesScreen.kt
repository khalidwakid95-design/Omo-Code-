package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.AlternateEmail
import androidx.compose.material.icons.outlined.CreateNewFolder
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.NoteAdd
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Save
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.local.WorkspaceEntity
import com.example.data.workspace.WorkspaceFileItem
import com.example.ui.FileViewerState
import com.example.ui.theme.CyanAgent
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.ui.theme.TerracottaPrimary

@Composable
fun FilesScreen(
    workspace: WorkspaceEntity?,
    fileViewer: FileViewerState,
    onRefresh: () -> Unit,
    onOpenFile: (String) -> Unit,
    onCloseFile: () -> Unit,
    onSetEditing: (Boolean) -> Unit,
    onSaveFile: (String, String) -> Unit,
    onCreateFile: (String, String) -> Unit,
    onCreateFolder: (String) -> Unit,
    onDeleteFile: (String) -> Unit,
    onLinkSafFolder: () -> Unit,
    onAttachToAgent: (String) -> Unit
) {
    var showNewFileDialog by remember { mutableStateOf(false) }
    var showNewFolderDialog by remember { mutableStateOf(false) }
    var newEntryName by remember { mutableStateOf("") }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
    ) {
        // Top Files Toolbar
        Surface(color = MaterialTheme.colorScheme.surface, tonalElevation = 2.dp) {
            Column {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Icon(
                        imageVector = Icons.Outlined.FolderOpen,
                        contentDescription = null,
                        tint = TerracottaPrimary,
                        modifier = Modifier.size(20.dp)
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = workspace?.name ?: "Workspace Files",
                            style = MaterialTheme.typography.titleMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = if (workspace?.isSafTree == true) "Linked Phone Folder" else (workspace?.pathOrUri ?: ""),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    IconButton(onClick = { showNewFileDialog = true }, modifier = Modifier.testTag("new_file_btn")) {
                        Icon(Icons.Outlined.NoteAdd, contentDescription = "New File")
                    }
                    IconButton(onClick = { showNewFolderDialog = true }, modifier = Modifier.testTag("new_folder_btn")) {
                        Icon(Icons.Outlined.CreateNewFolder, contentDescription = "New Folder")
                    }
                    IconButton(onClick = onRefresh) {
                        Icon(Icons.Outlined.Refresh, contentDescription = "Refresh files")
                    }
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp)
                        .padding(bottom = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedButton(
                        onClick = onLinkSafFolder,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Outlined.FolderOpen, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Open Phone Folder (SAF)")
                    }
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            }
        }

        // Responsive List-Detail on Tablets vs Single-Pane Drill-in on Phones
        BoxWithConstraints(modifier = Modifier.weight(1f).fillMaxWidth()) {
            val isWide = maxWidth >= 680.dp
            if (isWide) {
                Row(modifier = Modifier.fillMaxSize()) {
                    FileTreePane(
                        files = fileViewer.files,
                        selectedPath = fileViewer.selectedPath,
                        onOpenFile = onOpenFile,
                        onDeleteFile = onDeleteFile,
                        modifier = Modifier
                            .width(280.dp)
                            .fillMaxHeight()
                    )
                    HorizontalDivider(
                        modifier = Modifier.fillMaxHeight().width(1.dp),
                        color = MaterialTheme.colorScheme.outlineVariant
                    )
                    Box(modifier = Modifier.weight(1f).fillMaxHeight()) {
                        if (fileViewer.selectedPath != null) {
                            FileCodeViewerPane(
                                path = fileViewer.selectedPath,
                                content = fileViewer.selectedContent,
                                isEditing = fileViewer.isEditing,
                                showBackButton = false,
                                onBack = onCloseFile,
                                onToggleEdit = { onSetEditing(!fileViewer.isEditing) },
                                onSave = { onSaveFile(fileViewer.selectedPath, it) },
                                onAttachToAgent = { onAttachToAgent(fileViewer.selectedPath) }
                            )
                        } else {
                            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                Text(
                                    "Select a file to view or edit",
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
            } else {
                if (fileViewer.selectedPath != null) {
                    FileCodeViewerPane(
                        path = fileViewer.selectedPath,
                        content = fileViewer.selectedContent,
                        isEditing = fileViewer.isEditing,
                        showBackButton = true,
                        onBack = onCloseFile,
                        onToggleEdit = { onSetEditing(!fileViewer.isEditing) },
                        onSave = { onSaveFile(fileViewer.selectedPath, it) },
                        onAttachToAgent = { onAttachToAgent(fileViewer.selectedPath) }
                    )
                } else {
                    FileTreePane(
                        files = fileViewer.files,
                        selectedPath = null,
                        onOpenFile = onOpenFile,
                        onDeleteFile = onDeleteFile,
                        modifier = Modifier.fillMaxSize()
                    )
                }
            }
        }
    }

    if (showNewFileDialog) {
        AlertDialog(
            onDismissRequest = { showNewFileDialog = false },
            title = { Text("Create File on Device") },
            text = {
                OutlinedTextField(
                    value = newEntryName,
                    onValueChange = { newEntryName = it },
                    label = { Text("Relative path (e.g. src/app.py)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                Button(onClick = {
                    if (newEntryName.isNotBlank()) {
                        onCreateFile(newEntryName.trim(), "")
                        newEntryName = ""
                        showNewFileDialog = false
                    }
                }) { Text("Create") }
            },
            dismissButton = {
                TextButton(onClick = { showNewFileDialog = false }) { Text("Cancel") }
            }
        )
    }

    if (showNewFolderDialog) {
        AlertDialog(
            onDismissRequest = { showNewFolderDialog = false },
            title = { Text("Create Folder") },
            text = {
                OutlinedTextField(
                    value = newEntryName,
                    onValueChange = { newEntryName = it },
                    label = { Text("Folder name (e.g. scripts)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                Button(onClick = {
                    if (newEntryName.isNotBlank()) {
                        onCreateFolder(newEntryName.trim())
                        newEntryName = ""
                        showNewFolderDialog = false
                    }
                }) { Text("Create") }
            },
            dismissButton = {
                TextButton(onClick = { showNewFolderDialog = false }) { Text("Cancel") }
            }
        )
    }
}

@Composable
private fun FileTreePane(
    files: List<WorkspaceFileItem>,
    selectedPath: String?,
    onOpenFile: (String) -> Unit,
    onDeleteFile: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    if (files.isEmpty()) {
        Box(modifier = modifier.padding(24.dp), contentAlignment = Alignment.Center) {
            Text(
                "Workspace is empty. Create a file or ask Agent Mode to build something.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        return
    }
    LazyColumn(
        modifier = modifier,
        contentPadding = PaddingValues(10.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        items(files, key = { it.relativePath }) { item ->
            val selected = item.relativePath == selectedPath
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = if (selected) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.5f)
                else MaterialTheme.colorScheme.surfaceContainerLow,
                border = BorderStroke(
                    1.dp,
                    if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(enabled = !item.isDirectory) { onOpenFile(item.relativePath) }
            ) {
                Row(
                    modifier = Modifier
                        .padding(start = (12 + item.depth * 14).dp, end = 6.dp, top = 8.dp, bottom = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = if (item.isDirectory) Icons.Outlined.Folder else Icons.Outlined.Description,
                        contentDescription = null,
                        tint = if (item.isDirectory) TerracottaPrimary else CyanAgent,
                        modifier = Modifier.size(18.dp)
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = item.name,
                            style = MaterialTheme.typography.bodyMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        if (!item.isDirectory) {
                            Text(
                                text = "${item.sizeBytes} B",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    IconButton(
                        onClick = { onDeleteFile(item.relativePath) },
                        modifier = Modifier.size(34.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.DeleteOutline,
                            contentDescription = "Delete ${item.name}",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(17.dp)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun FileCodeViewerPane(
    path: String,
    content: String,
    isEditing: Boolean,
    showBackButton: Boolean,
    onBack: () -> Unit,
    onToggleEdit: () -> Unit,
    onSave: (String) -> Unit,
    onAttachToAgent: () -> Unit
) {
    var draft by remember(path, content) { mutableStateOf(content) }

    Column(modifier = Modifier.fillMaxSize()) {
        Surface(color = MaterialTheme.colorScheme.surfaceContainer) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                if (showBackButton) {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "Back to file tree")
                    }
                }
                Text(
                    text = path,
                    style = MaterialTheme.typography.labelMedium,
                    color = CyanAgent,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                IconButton(onClick = onAttachToAgent) {
                    Icon(Icons.Outlined.AlternateEmail, contentDescription = "Ask Agent about file", tint = TerracottaPrimary)
                }
                if (isEditing) {
                    IconButton(onClick = { onSave(draft) }) {
                        Icon(Icons.Outlined.Save, contentDescription = "Save file", tint = MaterialTheme.colorScheme.primary)
                    }
                } else {
                    IconButton(onClick = onToggleEdit) {
                        Icon(Icons.Outlined.Edit, contentDescription = "Edit file")
                    }
                }
            }
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

        if (isEditing) {
            OutlinedTextField(
                value = draft,
                onValueChange = { draft = it },
                textStyle = MaterialTheme.typography.bodySmall.copy(
                    fontFamily = JetBrainsMonoFontFamily,
                    fontSize = 12.sp,
                    lineHeight = 18.sp
                ),
                modifier = Modifier
                    .fillMaxSize()
                    .padding(8.dp)
            )
        } else {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(MaterialTheme.colorScheme.surfaceContainerLowest)
                    .verticalScroll(rememberScrollState())
                    .horizontalScroll(rememberScrollState())
                    .padding(12.dp)
            ) {
                Text(
                    text = content.ifEmpty { "(empty file)" },
                    fontFamily = JetBrainsMonoFontFamily,
                    fontSize = 12.sp,
                    lineHeight = 18.sp,
                    color = MaterialTheme.colorScheme.onSurface
                )
            }
        }
    }
}
