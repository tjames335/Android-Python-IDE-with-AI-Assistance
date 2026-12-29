package com.example.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.CreateNewFolder
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.DriveFileRenameOutline
import androidx.compose.material.icons.filled.FileCopy
import androidx.compose.material.icons.filled.FileDownload
import androidx.compose.material.icons.filled.FileUpload
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.NoteAdd
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.WorkspaceEntry
import com.example.ui.theme.JetBrainsMonoFamily
import com.example.ui.theme.LocalSyntaxPalette

@Composable
fun FileExplorerPanel(
    entries: List<WorkspaceEntry>,
    activeFilePath: String,
    dirtyPaths: Set<String>,
    searchQuery: String,
    onSearchChange: (String) -> Unit,
    onOpenFile: (WorkspaceEntry) -> Unit,
    onNewFileClick: (parentFolder: String) -> Unit,
    onNewFolderClick: () -> Unit,
    onImportClick: () -> Unit,
    onRenameRequest: (WorkspaceEntry) -> Unit,
    onDuplicateClick: (WorkspaceEntry) -> Unit,
    onExportClick: (WorkspaceEntry) -> Unit,
    onShareClick: (WorkspaceEntry) -> Unit,
    onDeleteRequest: (WorkspaceEntry) -> Unit,
    modifier: Modifier = Modifier
) {
    val palette = LocalSyntaxPalette.current
    val filtered = remember(entries, searchQuery) {
        if (searchQuery.isBlank()) entries
        else entries.filter { it.name.contains(searchQuery, ignoreCase = true) || it.relativePath.contains(searchQuery, ignoreCase = true) }
    }

    Column(
        modifier = modifier
            .fillMaxHeight()
            .background(MaterialTheme.colorScheme.surface)
    ) {
        // Header
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp)
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "WORKSPACE",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = "Offline Storage",
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface
                )
            }
            IconButton(
                onClick = { onNewFileClick("") },
                modifier = Modifier.testTag("explorer_new_file_button")
            ) {
                Icon(Icons.Default.NoteAdd, contentDescription = "New script", tint = MaterialTheme.colorScheme.primary)
            }
            IconButton(
                onClick = onNewFolderClick,
                modifier = Modifier.testTag("explorer_new_folder_button")
            ) {
                Icon(Icons.Default.CreateNewFolder, contentDescription = "New folder", tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            IconButton(
                onClick = onImportClick,
                modifier = Modifier.testTag("explorer_import_button")
            ) {
                Icon(Icons.Default.FileUpload, contentDescription = "Import file", tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }

        // Search box
        OutlinedTextField(
            value = searchQuery,
            onValueChange = onSearchChange,
            placeholder = { Text("Filter scripts...", style = MaterialTheme.typography.bodyMedium) },
            leadingIcon = { Icon(Icons.Default.Search, contentDescription = null, modifier = Modifier.size(18.dp)) },
            singleLine = true,
            shape = RoundedCornerShape(10.dp),
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 4.dp)
                .testTag("explorer_search_input")
        )

        Spacer(Modifier.height(6.dp))
        HorizontalDivider(color = palette.border)

        if (filtered.isEmpty()) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .padding(24.dp)
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Icon(
                        imageVector = Icons.Default.Description,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f),
                        modifier = Modifier.size(40.dp)
                    )
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = if (searchQuery.isBlank()) "No offline scripts yet.\nTap + to create main.py" else "No matching files",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        } else {
            LazyColumn(
                contentPadding = PaddingValues(vertical = 8.dp, horizontal = 8.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .testTag("explorer_file_list")
            ) {
                items(filtered, key = { it.relativePath }) { entry ->
                    val depth = entry.relativePath.count { it == '/' }
                    val isSelected = !entry.isDirectory && entry.relativePath == activeFilePath
                    val isDirty = entry.relativePath in dirtyPaths
                    var menuOpen by remember { mutableStateOf(false) }

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .background(
                                if (isSelected) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f)
                                else MaterialTheme.colorScheme.surface
                            )
                            .clickable {
                                if (entry.isDirectory) {
                                    onNewFileClick(entry.relativePath)
                                } else {
                                    onOpenFile(entry)
                                }
                            }
                            .padding(start = (10 + depth * 14).dp, end = 4.dp, top = 8.dp, bottom = 8.dp)
                            .testTag("file_item_${entry.relativePath}")
                    ) {
                        Icon(
                            imageVector = when {
                                entry.isDirectory -> Icons.Default.Folder
                                entry.isPythonFile -> Icons.Default.Code
                                else -> Icons.Default.Description
                            },
                            contentDescription = null,
                            tint = when {
                                entry.isDirectory -> MaterialTheme.colorScheme.secondary
                                entry.isPythonFile -> MaterialTheme.colorScheme.primary
                                else -> MaterialTheme.colorScheme.onSurfaceVariant
                            },
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(Modifier.width(10.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    text = entry.name,
                                    fontFamily = JetBrainsMonoFamily,
                                    fontSize = 13.sp,
                                    fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                                    color = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                if (isDirty) {
                                    Spacer(Modifier.width(6.dp))
                                    Text(
                                        text = "●",
                                        fontSize = 10.sp,
                                        color = MaterialTheme.colorScheme.secondary
                                    )
                                }
                            }
                            if (!entry.isDirectory) {
                                Text(
                                    text = formatBytes(entry.sizeBytes),
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            } else {
                                Text(
                                    text = "Tap to add script here",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }

                        Box {
                            IconButton(
                                onClick = { menuOpen = true },
                                modifier = Modifier.size(48.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.MoreVert,
                                    contentDescription = "File options",
                                    modifier = Modifier.size(18.dp),
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            DropdownMenu(
                                expanded = menuOpen,
                                onDismissRequest = { menuOpen = false }
                            ) {
                                if (!entry.isDirectory) {
                                    DropdownMenuItem(
                                        text = { Text("Rename") },
                                        leadingIcon = { Icon(Icons.Default.DriveFileRenameOutline, null) },
                                        onClick = { menuOpen = false; onRenameRequest(entry) }
                                    )
                                    DropdownMenuItem(
                                        text = { Text("Duplicate") },
                                        leadingIcon = { Icon(Icons.Default.FileCopy, null) },
                                        onClick = { menuOpen = false; onDuplicateClick(entry) }
                                    )
                                    DropdownMenuItem(
                                        text = { Text("Export file") },
                                        leadingIcon = { Icon(Icons.Default.FileDownload, null) },
                                        onClick = { menuOpen = false; onExportClick(entry) }
                                    )
                                    DropdownMenuItem(
                                        text = { Text("Share code") },
                                        leadingIcon = { Icon(Icons.Default.Share, null) },
                                        onClick = { menuOpen = false; onShareClick(entry) }
                                    )
                                } else {
                                    DropdownMenuItem(
                                        text = { Text("New script inside") },
                                        leadingIcon = { Icon(Icons.Default.NoteAdd, null) },
                                        onClick = { menuOpen = false; onNewFileClick(entry.relativePath) }
                                    )
                                    DropdownMenuItem(
                                        text = { Text("Rename folder") },
                                        leadingIcon = { Icon(Icons.Default.DriveFileRenameOutline, null) },
                                        onClick = { menuOpen = false; onRenameRequest(entry) }
                                    )
                                }
                                DropdownMenuItem(
                                    text = { Text("Delete", color = MaterialTheme.colorScheme.error) },
                                    leadingIcon = { Icon(Icons.Default.DeleteOutline, null, tint = MaterialTheme.colorScheme.error) },
                                    onClick = { menuOpen = false; onDeleteRequest(entry) }
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun formatBytes(bytes: Long): String = when {
    bytes < 1024 -> "$bytes B"
    bytes < 1024 * 1024 -> "${bytes / 1024} KB"
    else -> "${bytes / (1024 * 1024)} MB"
}
