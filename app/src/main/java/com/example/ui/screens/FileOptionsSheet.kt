package com.example.ui.screens

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.InsertDriveFile
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CloudUpload
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DriveFileMove
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.OpenInNew
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.SheetState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.ui.theme.ErrorRed
import com.example.ui.theme.OutlineColor
import com.example.ui.theme.PrimaryPurple
import com.example.ui.theme.SecondaryBlue
import com.example.util.SystemHelper
import com.example.ui.theme.SurfaceDark
import com.example.ui.theme.SurfaceVariantDark
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary
import com.example.ui.theme.TextTertiary
import com.example.viewmodel.BackupViewModel

data class SheetActionItem(
    val label: String,
    val icon: ImageVector,
    val isDestructive: Boolean = false
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FileOptionsSheet(
    sheetState: SheetState,
    onDismiss: () -> Unit,
    viewModel: BackupViewModel
) {
    val context = LocalContext.current
    val selectedFiles by viewModel.selectedSheetFiles.collectAsState()
    val selectedCount = selectedFiles.count { it.isSelected }
    val firstSelectedFile = selectedFiles.firstOrNull { it.isSelected }

    var showRenameDialog by remember { mutableStateOf(false) }
    var renameText by remember { mutableStateOf(firstSelectedFile?.name ?: "") }
    var showDetailsDialog by remember { mutableStateOf(false) }
    var showDeleteConfirmDialog by remember { mutableStateOf(false) }

    val row1Actions = listOf(
        SheetActionItem("Open", Icons.Filled.OpenInNew),
        SheetActionItem("Share", Icons.Filled.Share),
        SheetActionItem("Move", Icons.Filled.DriveFileMove),
        SheetActionItem("Copy", Icons.Filled.ContentCopy)
    )

    val row2Actions = listOf(
        SheetActionItem("Rename", Icons.Filled.Edit),
        SheetActionItem("Backup", Icons.Filled.CloudUpload),
        SheetActionItem("Details", Icons.Filled.Info),
        SheetActionItem("Delete", Icons.Filled.Delete, isDestructive = true)
    )

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = SurfaceDark,
        dragHandle = {
            Box(
                modifier = Modifier
                    .padding(vertical = 10.dp)
                    .width(40.dp)
                    .height(4.dp)
                    .clip(RoundedCornerShape(2.dp))
                    .background(OutlineColor)
            )
        }
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 18.dp)
                .padding(bottom = 32.dp)
        ) {
            // 1. Header row: "Selected N items" text, trailing Close, Share, MoreVert
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = "Selected $selectedCount items",
                    style = MaterialTheme.typography.titleMedium.copy(
                        fontWeight = FontWeight.Bold,
                        color = TextPrimary
                    )
                )

                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(
                        onClick = {
                            Toast.makeText(context, "Sharing $selectedCount items...", Toast.LENGTH_SHORT).show()
                        },
                        modifier = Modifier.size(36.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Share,
                            contentDescription = "Share",
                            tint = TextSecondary,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                    IconButton(
                        onClick = {
                            Toast.makeText(context, "More actions", Toast.LENGTH_SHORT).show()
                        },
                        modifier = Modifier.size(36.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Filled.MoreVert,
                            contentDescription = "More",
                            tint = TextSecondary,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                    IconButton(
                        onClick = onDismiss,
                        modifier = Modifier
                            .size(36.dp)
                            .testTag("sheet_close_button")
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Close,
                            contentDescription = "Close",
                            tint = TextSecondary,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
            }

            // 2. LazyColumn preview of selected files
            if (selectedFiles.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(100.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "No files selected. Use the Import button (+) to choose files.",
                        style = MaterialTheme.typography.bodySmall.copy(
                            color = TextSecondary,
                            textAlign = TextAlign.Center
                        ),
                        modifier = Modifier.padding(horizontal = 24.dp)
                    )
                }
            } else {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(150.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(selectedFiles, key = { it.id }) { file ->
                        Card(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .clickable { viewModel.toggleSheetFileSelection(file.id) },
                            shape = RoundedCornerShape(12.dp),
                            colors = CardDefaults.cardColors(containerColor = SurfaceVariantDark)
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(36.dp)
                                        .clip(RoundedCornerShape(8.dp))
                                        .background(Color(0xFF2E2458)),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        imageVector = if (file.type == "Image") Icons.Filled.Image else Icons.AutoMirrored.Filled.InsertDriveFile,
                                        contentDescription = null,
                                        tint = PrimaryPurple,
                                        modifier = Modifier.size(20.dp)
                                    )
                                }

                                Spacer(modifier = Modifier.width(12.dp))

                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = file.name,
                                        style = MaterialTheme.typography.bodyMedium.copy(
                                            fontWeight = FontWeight.SemiBold,
                                            color = TextPrimary
                                        ),
                                        maxLines = 1
                                    )
                                    Text(
                                        text = "${file.size} • ${file.date}",
                                        style = MaterialTheme.typography.bodySmall.copy(color = TextSecondary)
                                    )
                                }

                                Checkbox(
                                    checked = file.isSelected,
                                    onCheckedChange = { viewModel.toggleSheetFileSelection(file.id) },
                                    colors = CheckboxDefaults.colors(
                                        checkedColor = PrimaryPurple,
                                        uncheckedColor = OutlineColor,
                                        checkmarkColor = Color.White
                                    )
                                )
                            }
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(18.dp))

            // 3. Grid of action items (2 rows x 4 columns)
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    row1Actions.forEach { action ->
                        ActionGridButton(
                            action = action,
                            onClick = {
                                when (action.label) {
                                    "Open" -> {
                                        if (firstSelectedFile != null) {
                                            try {
                                                val intent = viewModel.fileRepository.openFileIntent(firstSelectedFile)
                                                context.startActivity(intent)
                                                onDismiss()
                                            } catch (e: Exception) {
                                                Toast.makeText(context, "No app found to open this file", Toast.LENGTH_SHORT).show()
                                            }
                                        } else {
                                            Toast.makeText(context, "Select a file to open", Toast.LENGTH_SHORT).show()
                                        }
                                    }
                                    "Share" -> {
                                        if (firstSelectedFile != null) {
                                            try {
                                                val intent = viewModel.fileRepository.shareFileIntent(firstSelectedFile)
                                                context.startActivity(intent)
                                                onDismiss()
                                            } catch (e: Exception) {
                                                val names = selectedFiles.filter { it.isSelected }.joinToString(", ") { it.name }
                                                SystemHelper.shareText(
                                                    context,
                                                    "Share Backup Files",
                                                    "Selected files from Storage Backup Files: $names"
                                                )
                                                onDismiss()
                                            }
                                        } else {
                                            Toast.makeText(context, "No file selected to share", Toast.LENGTH_SHORT).show()
                                        }
                                    }
                                    "Move" -> {
                                        Toast.makeText(context, "Moving $selectedCount file(s)...", Toast.LENGTH_SHORT).show()
                                        onDismiss()
                                    }
                                    "Copy" -> {
                                        Toast.makeText(context, "Copied $selectedCount file(s) to clipboard buffer", Toast.LENGTH_SHORT).show()
                                        onDismiss()
                                    }
                                    else -> {
                                        Toast.makeText(context, "${action.label} $selectedCount item(s)", Toast.LENGTH_SHORT).show()
                                        onDismiss()
                                    }
                                }
                            },
                            modifier = Modifier.weight(1f)
                        )
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    row2Actions.forEach { action ->
                        ActionGridButton(
                            action = action,
                            onClick = {
                                when (action.label) {
                                    "Delete" -> {
                                        if (selectedCount > 0) {
                                            showDeleteConfirmDialog = true
                                        } else {
                                            Toast.makeText(context, "No files selected", Toast.LENGTH_SHORT).show()
                                        }
                                    }
                                    "Rename" -> {
                                        if (firstSelectedFile != null) {
                                            renameText = firstSelectedFile.name
                                            showRenameDialog = true
                                        } else {
                                            Toast.makeText(context, "Select a file to rename", Toast.LENGTH_SHORT).show()
                                        }
                                    }
                                    "Details" -> {
                                        if (firstSelectedFile != null) {
                                            showDetailsDialog = true
                                        } else {
                                            Toast.makeText(context, "No file selected", Toast.LENGTH_SHORT).show()
                                        }
                                    }
                                    "Backup" -> {
                                        viewModel.setBackupType("Selected Files")
                                        Toast.makeText(context, "Selected $selectedCount file(s) for backup.", Toast.LENGTH_SHORT).show()
                                        onDismiss()
                                    }
                                    else -> {
                                        Toast.makeText(context, "${action.label} $selectedCount item(s)", Toast.LENGTH_SHORT).show()
                                        onDismiss()
                                    }
                                }
                            },
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }
        }
    }

    // Rename Dialog
    if (showRenameDialog && firstSelectedFile != null) {
        AlertDialog(
            onDismissRequest = { showRenameDialog = false },
            title = {
                Text(
                    text = "Rename File",
                    style = MaterialTheme.typography.titleMedium.copy(
                        fontWeight = FontWeight.Bold,
                        color = TextPrimary
                    )
                )
            },
            text = {
                OutlinedTextField(
                    value = renameText,
                    onValueChange = { renameText = it },
                    label = { Text("File Name") },
                    singleLine = true,
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = PrimaryPurple,
                        unfocusedBorderColor = OutlineColor,
                        focusedTextColor = TextPrimary,
                        unfocusedTextColor = TextPrimary
                    ),
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        if (renameText.isNotBlank()) {
                            viewModel.renameFile(firstSelectedFile.id, renameText.trim())
                            Toast.makeText(context, "Renamed to $renameText", Toast.LENGTH_SHORT).show()
                        }
                        showRenameDialog = false
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = PrimaryPurple)
                ) {
                    Text("Save", color = Color.White)
                }
            },
            dismissButton = {
                TextButton(onClick = { showRenameDialog = false }) {
                    Text("Cancel", color = TextSecondary)
                }
            },
            containerColor = SurfaceDark
        )
    }

    // Details Dialog
    if (showDetailsDialog && firstSelectedFile != null) {
        AlertDialog(
            onDismissRequest = { showDetailsDialog = false },
            title = {
                Text(
                    text = "File Details",
                    style = MaterialTheme.typography.titleMedium.copy(
                        fontWeight = FontWeight.Bold,
                        color = TextPrimary
                    )
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Name: ${firstSelectedFile.name}", style = MaterialTheme.typography.bodyMedium.copy(color = TextPrimary))
                    Text("Size: ${firstSelectedFile.size}", style = MaterialTheme.typography.bodyMedium.copy(color = TextSecondary))
                    Text("Path: ${firstSelectedFile.path}", style = MaterialTheme.typography.bodySmall.copy(color = TextTertiary))
                    Text("Type: ${firstSelectedFile.type}", style = MaterialTheme.typography.bodySmall.copy(color = PrimaryPurple))
                    Text("Modified: ${firstSelectedFile.date}", style = MaterialTheme.typography.bodySmall.copy(color = TextSecondary))
                }
            },
            confirmButton = {
                Button(
                    onClick = { showDetailsDialog = false },
                    colors = ButtonDefaults.buttonColors(containerColor = PrimaryPurple)
                ) {
                    Text("Close", color = Color.White)
                }
            },
            containerColor = SurfaceDark
        )
    }

    // Delete Confirmation Dialog
    if (showDeleteConfirmDialog) {
        val itemsToDelete = selectedFiles.filter { it.isSelected }
        AlertDialog(
            onDismissRequest = { showDeleteConfirmDialog = false },
            title = {
                Text(
                    text = "Confirm Deletion",
                    style = MaterialTheme.typography.titleMedium.copy(
                        fontWeight = FontWeight.Bold,
                        color = ErrorRed
                    )
                )
            },
            text = {
                Text(
                    text = "Are you sure you want to delete ${itemsToDelete.size} selected file(s)? This will permanently remove them from disk.",
                    style = MaterialTheme.typography.bodyMedium.copy(color = TextSecondary)
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        itemsToDelete.forEach { viewModel.deleteFile(it.id) }
                        Toast.makeText(context, "Deleted ${itemsToDelete.size} file(s)", Toast.LENGTH_SHORT).show()
                        showDeleteConfirmDialog = false
                        onDismiss()
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = ErrorRed)
                ) {
                    Text("Delete", color = Color.White)
                }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteConfirmDialog = false }) {
                    Text("Cancel", color = TextSecondary)
                }
            },
            containerColor = SurfaceDark
        )
    }
}

@Composable
fun ActionGridButton(
    action: SheetActionItem,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Box(
            modifier = Modifier
                .size(44.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(if (action.isDestructive) Color(0xFF381F26) else SurfaceVariantDark),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = action.icon,
                contentDescription = action.label,
                tint = if (action.isDestructive) ErrorRed else PrimaryPurple,
                modifier = Modifier.size(22.dp)
            )
        }
        Spacer(modifier = Modifier.height(6.dp))
        Text(
            text = action.label,
            style = MaterialTheme.typography.labelSmall.copy(
                fontWeight = FontWeight.Medium,
                color = if (action.isDestructive) ErrorRed else TextPrimary,
                fontSize = 11.sp
            ),
            textAlign = TextAlign.Center
        )
    }
}
