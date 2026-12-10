package com.example.ui.screens

import android.content.Intent
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.InsertDriveFile
import androidx.compose.material.icons.filled.AddCircleOutline
import androidx.compose.material.icons.filled.Android
import androidx.compose.material.icons.filled.Audiotrack
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.documentfile.provider.DocumentFile
import androidx.navigation.NavController
import com.example.model.CategoryType
import com.example.model.Screen
import com.example.ui.components.GradientButton
import com.example.ui.components.SectionHeader
import com.example.ui.theme.BackgroundDark
import com.example.ui.theme.OutlineColor
import com.example.ui.theme.PrimaryGradient
import com.example.ui.theme.PrimaryPurple
import com.example.ui.theme.SecondaryBlue
import com.example.ui.theme.SurfaceDark
import com.example.ui.theme.SurfaceVariantDark
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary
import com.example.ui.theme.TextTertiary
import com.example.viewmodel.BackupViewModel
import kotlinx.coroutines.launch

data class BackupTypeItem(
    val title: String,
    val icon: ImageVector
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BackupTypeScreen(
    navController: NavController,
    viewModel: BackupViewModel
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var selectedType by remember { mutableStateOf("Full Backup") }
    val categories by viewModel.categories.collectAsState()
    val backupOptions by viewModel.backupOptions.collectAsState()
    val selectedFiles by viewModel.selectedSheetFiles.collectAsState()
    val userSettings by viewModel.userSettings.collectAsState()
    val isPasswordValid by viewModel.isPasswordValid.collectAsState()
    val confirmPassword by viewModel.confirmBackupPassword.collectAsState()
    val selectedFolderUri by viewModel.selectedFolderUri.collectAsState()
    val selectedFolderName by viewModel.selectedFolderName.collectAsState()

    val sourceFolderTreeLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree()
    ) { uri ->
        if (uri != null) {
            val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION
            try {
                context.contentResolver.takePersistableUriPermission(uri, flags)
            } catch (_: Exception) {}
            val docFile = DocumentFile.fromTreeUri(context, uri)
            val displayName = docFile?.name ?: uri.lastPathSegment ?: "Chosen Folder"
            viewModel.setSelectedFolder(uri.toString(), displayName)
            Toast.makeText(context, "Selected folder to back up: $displayName", Toast.LENGTH_SHORT).show()
        }
    }

    val folderTreeLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree()
    ) { uri ->
        if (uri != null) {
            val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            try {
                context.contentResolver.takePersistableUriPermission(uri, flags)
            } catch (e: Exception) {
                // Ignore
            }
            val docFile = DocumentFile.fromTreeUri(context, uri)
            val displayName = docFile?.name ?: uri.lastPathSegment ?: "Chosen Folder"
            scope.launch {
                viewModel.settingsDataStore.setDefaultBackupUri(uri.toString(), displayName)
            }
            Toast.makeText(context, "Destination folder set: $displayName", Toast.LENGTH_SHORT).show()
        }
    }

    val filePickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments()
    ) { uris ->
        if (uris.isNotEmpty()) {
            val pickedList = uris.mapIndexed { index, uri ->
                try {
                    context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                } catch (_: Exception) {}
                var name = "File_${index + 1}"
                var size = "Unknown"
                var bytes = 0L
                context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
                    val nameIdx = cursor.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
                    val sizeIdx = cursor.getColumnIndex(android.provider.OpenableColumns.SIZE)
                    if (cursor.moveToFirst()) {
                        if (nameIdx != -1) name = cursor.getString(nameIdx) ?: name
                        if (sizeIdx != -1) {
                            bytes = cursor.getLong(sizeIdx).coerceAtLeast(0L)
                            size = when {
                                bytes >= 1024L * 1024L -> "${bytes / (1024L * 1024L)} MB"
                                bytes >= 1024L -> "${bytes / 1024L} KB"
                                else -> "$bytes B"
                            }
                        }
                    }
                }
                val mime = context.contentResolver.getType(uri) ?: "*/*"
                com.example.model.FileItem(
                    id = (System.currentTimeMillis() % 100000).toInt() + index,
                    name = name,
                    size = size,
                    date = "Today",
                    path = uri.toString(),
                    isSelected = true,
                    type = "SelectedFiles",
                    uriString = uri.toString(),
                    sizeBytes = bytes,
                    mimeType = mime,
                    lastModified = System.currentTimeMillis(),
                    relativePath = "SelectedFiles/$name"
                )
            }
            viewModel.addPickedFiles(pickedList)
            Toast.makeText(context, "Added ${uris.size} device file(s)", Toast.LENGTH_SHORT).show()
        }
    }

    val backupTypes = listOf(
        BackupTypeItem("Full Backup", Icons.Filled.Storage),
        BackupTypeItem("Selected Files", Icons.AutoMirrored.Filled.InsertDriveFile),
        BackupTypeItem("Selected Folder", Icons.Filled.Folder),
        BackupTypeItem("Smart Backup", Icons.Filled.AutoAwesome)
    )

    val allSelected = categories.all { it.isSelected }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = "Backup",
                        style = MaterialTheme.typography.titleLarge.copy(
                            fontWeight = FontWeight.Bold,
                            color = TextPrimary
                        )
                    )
                },
                navigationIcon = {
                    IconButton(
                        onClick = { navController.popBackStack() },
                        modifier = Modifier.testTag("backup_back_button")
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "Back",
                            tint = TextPrimary
                        )
                    }
                },
                actions = {
                    IconButton(
                        onClick = {
                            Toast.makeText(context, "Sharing backup configuration...", Toast.LENGTH_SHORT).show()
                        },
                        modifier = Modifier.testTag("backup_share_button")
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Share,
                            contentDescription = "Share",
                            tint = TextPrimary
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = BackgroundDark)
            )
        },
        bottomBar = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(BackgroundDark)
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                if (!isPasswordValid) {
                    Text(
                        text = "Enter a matching master password (minimum 8 characters) to proceed with encryption.",
                        style = MaterialTheme.typography.bodySmall.copy(color = Color(0xFFE17055), fontSize = 12.sp),
                        textAlign = TextAlign.Center,
                        modifier = Modifier.padding(bottom = 8.dp)
                    )
                }
                GradientButton(
                    text = "Start Backup",
                    enabled = isPasswordValid,
                    onClick = {
                        if (selectedType == "Selected Folder" && selectedFolderUri.isNullOrBlank()) {
                            Toast.makeText(context, "Please choose a folder to back up first", Toast.LENGTH_SHORT).show()
                            sourceFolderTreeLauncher.launch(null)
                            return@GradientButton
                        }
                        if (selectedType == "Selected Files" && selectedFiles.none { it.isSelected }) {
                            Toast.makeText(context, "Please select at least one file to back up", Toast.LENGTH_SHORT).show()
                            filePickerLauncher.launch(arrayOf("*/*"))
                            return@GradientButton
                        }
                        viewModel.setBackupType(selectedType)
                        viewModel.startRealBackup(context)
                        navController.navigate(Screen.BackupProgress.route)
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .widthIn(max = 680.dp),
                    testTag = "start_backup_button"
                )
            }
        },
        containerColor = BackgroundDark
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            contentAlignment = Alignment.TopCenter
        ) {
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .widthIn(max = 680.dp)
                    .padding(horizontal = 16.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                // 1. Backup Type Section
                item(key = "backup_type_header") {
                    SectionHeader(title = "Backup Type")
                }

                item(key = "backup_type_row") {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        backupTypes.forEach { typeItem ->
                            val isSelected = selectedType == typeItem.title
                            Card(
                                modifier = Modifier
                                    .weight(1f)
                                    .clip(RoundedCornerShape(14.dp))
                                    .clickable { selectedType = typeItem.title }
                                    .testTag("backup_type_${typeItem.title.lowercase().replace(" ", "_")}"),
                                shape = RoundedCornerShape(14.dp),
                                colors = CardDefaults.cardColors(
                                    containerColor = if (isSelected) Color(0xFF2C2258) else SurfaceDark
                                ),
                                border = if (isSelected) {
                                    CardDefaults.outlinedCardBorder().copy(brush = PrimaryGradient, width = 1.5.dp)
                                } else {
                                    CardDefaults.outlinedCardBorder().copy(brush = androidx.compose.ui.graphics.Brush.linearGradient(listOf(OutlineColor, Color.Transparent)))
                                }
                            ) {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(vertical = 12.dp, horizontal = 6.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.Center
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(36.dp)
                                            .clip(RoundedCornerShape(10.dp))
                                            .background(if (isSelected) PrimaryPurple else Color(0xFF231D42)),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Icon(
                                            imageVector = typeItem.icon,
                                            contentDescription = typeItem.title,
                                            tint = if (isSelected) Color.White else TextSecondary,
                                            modifier = Modifier.size(20.dp)
                                        )
                                    }
                                    Spacer(modifier = Modifier.height(8.dp))
                                    Text(
                                        text = typeItem.title,
                                        style = MaterialTheme.typography.labelSmall.copy(
                                            fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                                            color = if (isSelected) TextPrimary else TextSecondary,
                                            fontSize = 11.sp
                                        ),
                                        textAlign = TextAlign.Center,
                                        maxLines = 2
                                    )
                                }
                            }
                        }
                    }
                }

                // 2. Select Data Section
                item(key = "select_data_header") {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = "Select Data",
                            style = MaterialTheme.typography.titleMedium.copy(
                                fontWeight = FontWeight.Bold,
                                color = TextPrimary
                            )
                        )
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.clickable {
                                viewModel.toggleSelectAllCategories(!allSelected)
                            }
                        ) {
                            Text(
                                text = if (allSelected) "Deselect All" else "Select All",
                                style = MaterialTheme.typography.bodySmall.copy(
                                    color = PrimaryPurple,
                                    fontWeight = FontWeight.SemiBold
                                )
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Checkbox(
                                checked = allSelected,
                                onCheckedChange = { viewModel.toggleSelectAllCategories(it) },
                                colors = CheckboxDefaults.colors(
                                    checkedColor = PrimaryPurple,
                                    uncheckedColor = OutlineColor,
                                    checkmarkColor = Color.White
                                ),
                                modifier = Modifier.size(32.dp)
                            )
                        }
                    }
                }

                if (selectedType == "Selected Files") {
                    item(key = "pick_custom_files_card") {
                        Card(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(14.dp))
                                .clickable {
                                    filePickerLauncher.launch(arrayOf("*/*"))
                                }
                                .testTag("pick_device_files_card"),
                            shape = RoundedCornerShape(14.dp),
                            colors = CardDefaults.cardColors(containerColor = SurfaceDark),
                            border = CardDefaults.outlinedCardBorder().copy(
                                brush = PrimaryGradient
                            )
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 16.dp, vertical = 14.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Box(
                                        modifier = Modifier
                                            .size(40.dp)
                                            .clip(RoundedCornerShape(12.dp))
                                            .background(PrimaryPurple.copy(alpha = 0.2f)),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Icon(
                                            imageVector = Icons.Filled.AddCircleOutline,
                                            contentDescription = null,
                                            tint = PrimaryPurple,
                                            modifier = Modifier.size(22.dp)
                                        )
                                    }
                                    Spacer(modifier = Modifier.width(14.dp))
                                    Column {
                                        Text(
                                            text = "Choose Files From Device",
                                            style = MaterialTheme.typography.bodyMedium.copy(
                                                fontWeight = FontWeight.Bold,
                                                color = TextPrimary
                                            )
                                        )
                                        Text(
                                            text = if (selectedFiles.isNotEmpty()) "${selectedFiles.size} custom items selected" else "Tap to open system file picker",
                                            style = MaterialTheme.typography.bodySmall.copy(color = TextSecondary)
                                        )
                                    }
                                }
                                Icon(
                                    imageVector = Icons.AutoMirrored.Filled.InsertDriveFile,
                                    contentDescription = null,
                                    tint = PrimaryPurple,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                        }
                    }
                }

                if (selectedType == "Selected Folder") {
                    item(key = "pick_custom_folder_card") {
                        Card(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(14.dp))
                                .clickable {
                                    sourceFolderTreeLauncher.launch(null)
                                }
                                .testTag("pick_device_folder_card"),
                            shape = RoundedCornerShape(14.dp),
                            colors = CardDefaults.cardColors(containerColor = SurfaceDark),
                            border = CardDefaults.outlinedCardBorder().copy(
                                brush = PrimaryGradient
                            )
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 16.dp, vertical = 14.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Box(
                                        modifier = Modifier
                                            .size(40.dp)
                                            .clip(RoundedCornerShape(12.dp))
                                            .background(PrimaryPurple.copy(alpha = 0.2f)),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Icon(
                                            imageVector = Icons.Filled.FolderOpen,
                                            contentDescription = null,
                                            tint = PrimaryPurple,
                                            modifier = Modifier.size(22.dp)
                                        )
                                    }
                                    Spacer(modifier = Modifier.width(14.dp))
                                    Column {
                                        Text(
                                            text = "Choose Folder to Back Up",
                                            style = MaterialTheme.typography.bodyMedium.copy(
                                                fontWeight = FontWeight.Bold,
                                                color = TextPrimary
                                            )
                                        )
                                        Text(
                                            text = if (!selectedFolderUri.isNullOrBlank()) "Folder: $selectedFolderName" else "Tap to select directory (SAF)",
                                            style = MaterialTheme.typography.bodySmall.copy(color = TextSecondary)
                                        )
                                    }
                                }
                                TextButton(onClick = { sourceFolderTreeLauncher.launch(null) }) {
                                    Text("Browse", color = PrimaryPurple, fontWeight = FontWeight.Bold)
                                }
                            }
                        }
                    }
                }

                if (selectedType == "Smart Backup") {
                    item(key = "smart_backup_info_card") {
                        Card(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(14.dp),
                            colors = CardDefaults.cardColors(containerColor = SurfaceDark),
                            border = CardDefaults.outlinedCardBorder().copy(
                                brush = androidx.compose.ui.graphics.Brush.linearGradient(
                                    listOf(com.example.ui.theme.AccentCyan.copy(alpha = 0.7f), Color.Transparent)
                                )
                            )
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(14.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(38.dp)
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(Color(0xFF163740)),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.AutoAwesome,
                                        contentDescription = null,
                                        tint = com.example.ui.theme.AccentCyan,
                                        modifier = Modifier.size(20.dp)
                                    )
                                }
                                Spacer(modifier = Modifier.width(12.dp))
                                Column {
                                    Text(
                                        text = "Smart Incremental Backup",
                                        style = MaterialTheme.typography.bodyMedium.copy(
                                            fontWeight = FontWeight.Bold,
                                            color = TextPrimary
                                        )
                                    )
                                    Text(
                                        text = "Only backs up new or changed files since your last successful backup.",
                                        style = MaterialTheme.typography.bodySmall.copy(color = TextSecondary)
                                    )
                                }
                            }
                        }
                    }
                }

                // Data categories list
                items(categories, key = { it.id }) { category ->
                    val (icon, iconColor, bgColor) = when (category.categoryType) {
                        CategoryType.PHOTOS -> Triple(Icons.Filled.Image, PrimaryPurple, Color(0xFF2C2258))
                        CategoryType.VIDEOS -> Triple(Icons.Filled.Videocam, SecondaryBlue, Color(0xFF1E2856))
                        CategoryType.MUSIC -> Triple(Icons.Filled.Audiotrack, Color(0xFF00CEC9), Color(0xFF173842))
                        CategoryType.DOCUMENTS -> Triple(Icons.Filled.Description, Color(0xFF00B894), Color(0xFF173934))
                        CategoryType.DOWNLOADS -> Triple(Icons.Filled.Download, Color(0xFFE17055), Color(0xFF382329))
                        CategoryType.APK -> Triple(Icons.Filled.Android, Color(0xFFFD79A8), Color(0xFF381F3B))
                        else -> Triple(Icons.Filled.Storage, PrimaryPurple, Color(0xFF2C2258))
                    }

                    Card(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .clickable { viewModel.toggleCategory(category.id) }
                            .testTag("category_item_${category.id}"),
                        shape = RoundedCornerShape(14.dp),
                        colors = CardDefaults.cardColors(containerColor = SurfaceDark),
                        border = CardDefaults.outlinedCardBorder().copy(brush = androidx.compose.ui.graphics.Brush.linearGradient(listOf(OutlineColor, Color.Transparent)))
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Box(
                                    modifier = Modifier
                                        .size(40.dp)
                                        .clip(RoundedCornerShape(12.dp))
                                        .background(bgColor),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        imageVector = icon,
                                        contentDescription = category.name,
                                        tint = iconColor,
                                        modifier = Modifier.size(20.dp)
                                    )
                                }
                                Spacer(modifier = Modifier.width(14.dp))
                                Column {
                                    Text(
                                        text = category.name,
                                        style = MaterialTheme.typography.bodyLarge.copy(
                                            fontWeight = FontWeight.SemiBold,
                                            color = TextPrimary
                                        )
                                    )
                                    Text(
                                        text = category.size,
                                        style = MaterialTheme.typography.bodySmall.copy(color = TextSecondary)
                                    )
                                }
                            }
                            Checkbox(
                                checked = category.isSelected,
                                onCheckedChange = { viewModel.toggleCategory(category.id) },
                                colors = CheckboxDefaults.colors(
                                    checkedColor = PrimaryPurple,
                                    uncheckedColor = OutlineColor,
                                    checkmarkColor = Color.White
                                )
                            )
                        }
                    }
                }

                // 3. Backup Options Section
                item(key = "backup_options_header") {
                    SectionHeader(title = "Backup Options")
                }

                item(key = "backup_options_card") {
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(16.dp),
                        colors = CardDefaults.cardColors(containerColor = SurfaceDark),
                        border = CardDefaults.outlinedCardBorder().copy(brush = androidx.compose.ui.graphics.Brush.linearGradient(listOf(OutlineColor, Color.Transparent)))
                    ) {
                        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                            BackupOptionRow(
                                label = "Compress backup",
                                description = "Reduces size up to 40%",
                                checked = backupOptions.compress,
                                onCheckedChange = { viewModel.updateBackupOptions(compress = it) }
                            )
                            BackupOptionRow(
                                label = "Encrypt backup",
                                description = "AES-256 cloud encryption",
                                checked = backupOptions.encrypt,
                                onCheckedChange = { viewModel.updateBackupOptions(encrypt = it) }
                            )
                            BackupOptionRow(
                                label = "Password protect",
                                description = "Require master PIN to restore",
                                checked = backupOptions.passwordProtect,
                                onCheckedChange = { viewModel.updateBackupOptions(passwordProtect = it) }
                            )
                            BackupOptionRow(
                                label = "Skip duplicate files",
                                description = "Faster backups and saves space",
                                checked = backupOptions.skipDuplicates,
                                onCheckedChange = { viewModel.updateBackupOptions(skipDuplicates = it) }
                            )
                        }
                    }
                }

                // 4. Destination Folder Card
                item(key = "destination_folder_header") {
                    SectionHeader(title = "Backup Destination")
                }

                item(key = "destination_folder_card") {
                    Card(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(16.dp))
                            .clickable {
                                folderTreeLauncher.launch(null)
                            },
                        shape = RoundedCornerShape(16.dp),
                        colors = CardDefaults.cardColors(containerColor = SurfaceDark),
                        border = CardDefaults.outlinedCardBorder().copy(brush = androidx.compose.ui.graphics.Brush.linearGradient(listOf(OutlineColor, Color.Transparent)))
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(16.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(42.dp)
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(Color(0xFF2C2250)),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.FolderOpen,
                                    contentDescription = null,
                                    tint = PrimaryPurple,
                                    modifier = Modifier.size(22.dp)
                                )
                            }
                            Spacer(modifier = Modifier.width(14.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "Target Folder (SAF)",
                                    style = MaterialTheme.typography.bodyLarge.copy(
                                        fontWeight = FontWeight.SemiBold,
                                        color = TextPrimary
                                    )
                                )
                                Text(
                                    text = userSettings.defaultBackupPathName,
                                    style = MaterialTheme.typography.bodySmall.copy(color = TextSecondary),
                                    maxLines = 1
                                )
                            }
                            TextButton(onClick = { folderTreeLauncher.launch(null) }) {
                                Text("Choose", color = PrimaryPurple, fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }

                // Password protect input if encryption or password protect is toggled
                if (backupOptions.encrypt || backupOptions.passwordProtect) {
                    item(key = "password_input_card") {
                        val passwordVal by viewModel.backupPassword.collectAsState()
                        var showPassword by remember { mutableStateOf(false) }
                        Card(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(16.dp),
                            colors = CardDefaults.cardColors(containerColor = SurfaceDark),
                            border = CardDefaults.outlinedCardBorder().copy(brush = androidx.compose.ui.graphics.Brush.linearGradient(listOf(OutlineColor, Color.Transparent)))
                        ) {
                            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Icon(Icons.Filled.Lock, contentDescription = null, tint = PrimaryPurple, modifier = Modifier.size(20.dp))
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text(
                                        text = "Master Password (AES-256 GCM)",
                                        style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Bold, color = TextPrimary)
                                    )
                                }
                                Text(
                                    text = "Your password is kept in memory during encryption and never saved to disk. Minimum 8 characters required.",
                                    style = MaterialTheme.typography.bodySmall.copy(color = TextSecondary)
                                )

                                OutlinedTextField(
                                    value = passwordVal,
                                    onValueChange = { viewModel.backupPassword.value = it },
                                    label = { Text("Master Password") },
                                    singleLine = true,
                                    visualTransformation = if (showPassword) VisualTransformation.None else PasswordVisualTransformation(),
                                    trailingIcon = {
                                        IconButton(onClick = { showPassword = !showPassword }) {
                                            Icon(
                                                imageVector = if (showPassword) Icons.Filled.VisibilityOff else Icons.Filled.Visibility,
                                                contentDescription = if (showPassword) "Hide password" else "Show password",
                                                tint = TextSecondary
                                            )
                                        }
                                    },
                                    colors = OutlinedTextFieldDefaults.colors(
                                        focusedBorderColor = PrimaryPurple,
                                        unfocusedBorderColor = OutlineColor,
                                        focusedTextColor = TextPrimary,
                                        unfocusedTextColor = TextPrimary
                                    ),
                                    modifier = Modifier.fillMaxWidth().testTag("backup_password_input")
                                )

                                OutlinedTextField(
                                    value = confirmPassword,
                                    onValueChange = { viewModel.confirmBackupPassword.value = it },
                                    label = { Text("Confirm Master Password") },
                                    singleLine = true,
                                    visualTransformation = if (showPassword) VisualTransformation.None else PasswordVisualTransformation(),
                                    colors = OutlinedTextFieldDefaults.colors(
                                        focusedBorderColor = PrimaryPurple,
                                        unfocusedBorderColor = OutlineColor,
                                        focusedTextColor = TextPrimary,
                                        unfocusedTextColor = TextPrimary
                                    ),
                                    modifier = Modifier.fillMaxWidth().testTag("backup_confirm_password_input")
                                )

                                if (passwordVal.isNotEmpty() && passwordVal.length < 8) {
                                    Text(
                                        text = "⚠️ Password must be at least 8 characters long",
                                        style = MaterialTheme.typography.bodySmall.copy(color = Color(0xFFE17055))
                                    )
                                } else if (confirmPassword.isNotEmpty() && passwordVal != confirmPassword) {
                                    Text(
                                        text = "⚠️ Passwords do not match",
                                        style = MaterialTheme.typography.bodySmall.copy(color = Color(0xFFE17055))
                                    )
                                } else if (passwordVal.length >= 8 && passwordVal == confirmPassword) {
                                    Text(
                                        text = "✓ Password verified & ready",
                                        style = MaterialTheme.typography.bodySmall.copy(color = com.example.ui.theme.SuccessGreen)
                                    )
                                }
                            }
                        }
                    }
                }

                item(key = "bottom_space") {
                    Spacer(modifier = Modifier.height(24.dp))
                }
            }
        }
    }
}

@Composable
fun BackupOptionRow(
    label: String,
    description: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = label,
                style = MaterialTheme.typography.bodyMedium.copy(
                    fontWeight = FontWeight.SemiBold,
                    color = TextPrimary
                )
            )
            Text(
                text = description,
                style = MaterialTheme.typography.bodySmall.copy(color = TextSecondary)
            )
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = Color.White,
                checkedTrackColor = PrimaryPurple,
                uncheckedThumbColor = TextTertiary,
                uncheckedTrackColor = SurfaceVariantDark
            )
        )
    }
}
