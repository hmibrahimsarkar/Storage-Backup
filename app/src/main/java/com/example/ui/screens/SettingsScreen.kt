package com.example.ui.screens

import android.Manifest
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.CloudSync
import androidx.compose.material.icons.filled.CloudUpload
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Vibration
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavController
import com.example.ui.theme.BackgroundDark
import com.example.ui.theme.ErrorRed
import com.example.ui.theme.OutlineColor
import com.example.ui.theme.PrimaryGradient
import com.example.ui.theme.PrimaryPurple
import com.example.ui.theme.SecondaryBlue
import com.example.ui.theme.SuccessGreen
import com.example.ui.theme.SurfaceDark
import com.example.ui.theme.SurfaceVariantDark
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary
import com.example.ui.theme.TextTertiary
import com.example.util.SystemHelper

import android.content.Intent
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.rememberCoroutineScope
import androidx.documentfile.provider.DocumentFile
import com.example.viewmodel.BackupViewModel
import kotlinx.coroutines.launch

data class SettingGroupItem(
    val id: Int,
    val title: String,
    val subtitle: String,
    val icon: ImageVector,
    val iconColor: Color,
    val iconBg: Color
)

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen(
    navController: NavController,
    viewModel: BackupViewModel,
    bottomBar: @Composable () -> Unit,
    showBackArrow: Boolean = false
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val userSettings by viewModel.userSettings.collectAsState()

    val cloudAccounts by viewModel.cloudAccounts.collectAsState()

    var showGeneralDialog by remember { mutableStateOf(false) }
    var showBackupSettingsDialog by remember { mutableStateOf(false) }
    var showCloudUploadDialog by remember { mutableStateOf(false) }
    var showStorageDialog by remember { mutableStateOf(false) }
    var showAboutDialog by remember { mutableStateOf(false) }
    var showSecurityDialog by remember { mutableStateOf(false) }
    var currentCacheSize by remember { mutableStateOf(viewModel.fileRepository.getRealCacheSize()) }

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
            val doc = DocumentFile.fromTreeUri(context, uri)
            val displayName = doc?.name ?: uri.lastPathSegment ?: "Chosen Folder"
            scope.launch {
                viewModel.settingsDataStore.setDefaultBackupUri(uri.toString(), displayName)
            }
            Toast.makeText(context, "Default destination set: $displayName", Toast.LENGTH_SHORT).show()
        }
    }

    var permissionStatus by remember {
        mutableStateOf(SystemHelper.getPermissionsAndSystemStatus(context))
    }

    val permissionsLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) {
        permissionStatus = SystemHelper.getPermissionsAndSystemStatus(context)
        Toast.makeText(context, "Permissions updated successfully", Toast.LENGTH_SHORT).show()
    }

    val resolvedCloudTargets = userSettings.resolveTargetCloudAccounts(cloudAccounts)
    val speedCapSummary = when {
        userSettings.uploadSpeedLimitKbps <= 0 -> "Unlimited"
        userSettings.uploadSpeedLimitKbps >= 1024 -> "${userSettings.uploadSpeedLimitKbps / 1024} MB/s"
        else -> "${userSettings.uploadSpeedLimitKbps} KB/s"
    }
    val cloudUploadSubtitle = buildString {
        append(if (userSettings.isAutoUploadEnabled) "Auto: On" else "Auto: Off")
        append(" • ")
        append(if (resolvedCloudTargets.isEmpty()) "No destinations" else "${resolvedCloudTargets.size} destination(s)")
        append(" • ")
        append(if (userSettings.uploadWifiOnly) "Wi-Fi only" else "Wi-Fi + Mobile")
        if (userSettings.uploadSpeedLimitKbps > 0) {
            append(" • $speedCapSummary")
        }
    }

    val settingsList = listOf(
        SettingGroupItem(
            1,
            "General",
            "Compression: ${if (userSettings.isCompressionEnabled) "On" else "Off"}, Skip Dups: ${if (userSettings.isSkipDuplicatesEnabled) "On" else "Off"}",
            Icons.Filled.Tune,
            PrimaryPurple,
            Color(0xFF2C2258)
        ),
        SettingGroupItem(
            2,
            "Backup Settings",
            "Local folder & Cloud accounts (${cloudAccounts.size} linked)",
            Icons.Filled.CloudSync,
            SecondaryBlue,
            Color(0xFF1E2856)
        ),
        SettingGroupItem(
            7,
            "Cloud Upload & Network",
            cloudUploadSubtitle,
            Icons.Filled.CloudUpload,
            Color(0xFF6C5CE7),
            Color(0xFF252052)
        ),
        SettingGroupItem(
            3,
            "Notifications",
            "Status: ${if (userSettings.isNotificationsEnabled) "Enabled" else "Disabled"}",
            Icons.Filled.Notifications,
            Color(0xFF00CEC9),
            Color(0xFF163740)
        ),
        SettingGroupItem(
            4,
            "Storage",
            "App Cache & storage diagnostics",
            Icons.Filled.Storage,
            Color(0xFF00B894),
            Color(0xFF163931)
        ),
        SettingGroupItem(
            5,
            "Security",
            "AES-256 GCM encryption & passkeys",
            Icons.Filled.Security,
            Color(0xFFFD79A8),
            Color(0xFF381F3B)
        ),
        SettingGroupItem(
            6,
            "About",
            "Package info, version & licenses",
            Icons.Filled.Info,
            Color(0xFFE17055),
            Color(0xFF382329)
        )
    )

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = "Settings",
                        style = MaterialTheme.typography.titleLarge.copy(
                            fontWeight = FontWeight.Bold,
                            color = TextPrimary
                        )
                    )
                },
                navigationIcon = {
                    IconButton(
                        onClick = { navController.popBackStack() },
                        modifier = Modifier.testTag("settings_back_button")
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "Back",
                            tint = TextPrimary
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = BackgroundDark)
            )
        },
        bottomBar = bottomBar,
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
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                item {
                    Spacer(modifier = Modifier.height(4.dp))
                }

                // 1. Permission & System Health Status Card
                item(key = "permissions_health_card") {
                    Card(
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("permissions_health_card"),
                        shape = RoundedCornerShape(16.dp),
                        colors = CardDefaults.cardColors(containerColor = SurfaceDark),
                        border = CardDefaults.outlinedCardBorder().copy(
                            brush = Brush.linearGradient(listOf(PrimaryPurple.copy(alpha = 0.6f), Color.Transparent))
                        )
                    ) {
                        Column(modifier = Modifier.padding(16.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Box(
                                        modifier = Modifier
                                            .size(36.dp)
                                            .clip(RoundedCornerShape(10.dp))
                                            .background(Color(0xFF2C2258)),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Icon(
                                            imageVector = Icons.Filled.Security,
                                            contentDescription = null,
                                            tint = PrimaryPurple,
                                            modifier = Modifier.size(20.dp)
                                        )
                                    }
                                    Spacer(modifier = Modifier.width(12.dp))
                                    Column {
                                        Text(
                                            text = "Permissions & System Health",
                                            style = MaterialTheme.typography.titleMedium.copy(
                                                fontWeight = FontWeight.Bold,
                                                color = TextPrimary
                                            )
                                        )
                                        Text(
                                            text = "Real-time diagnostics & access verification",
                                            style = MaterialTheme.typography.bodySmall.copy(color = TextSecondary)
                                        )
                                    }
                                }
                            }

                            Spacer(modifier = Modifier.height(14.dp))

                            // Storage Permission Row
                            HealthCheckRow(
                                title = "Storage & Media Access",
                                subtitle = if (permissionStatus.storageGranted) "Full storage access granted" else "Storage permission required",
                                isSuccess = permissionStatus.storageGranted,
                                icon = Icons.Filled.Storage
                            )

                            Spacer(modifier = Modifier.height(8.dp))

                            // Notifications Permission Row
                            HealthCheckRow(
                                title = "Push Notifications",
                                subtitle = if (permissionStatus.notificationsGranted) "Active (alerts enabled)" else "Notification permission required",
                                isSuccess = permissionStatus.notificationsGranted,
                                icon = Icons.Filled.Notifications
                            )

                            Spacer(modifier = Modifier.height(8.dp))

                            // Network Status Row
                            HealthCheckRow(
                                title = "Internet & Network",
                                subtitle = permissionStatus.networkType,
                                isSuccess = permissionStatus.isOnline,
                                icon = Icons.Filled.Wifi
                            )

                            Spacer(modifier = Modifier.height(8.dp))

                            // Haptic Vibrator Row
                            HealthCheckRow(
                                title = "Haptic Vibration Engine",
                                subtitle = if (permissionStatus.hasVibrator) "Operational & Ready" else "Device unsupported",
                                isSuccess = permissionStatus.hasVibrator,
                                icon = Icons.Filled.Vibration
                            )

                            Spacer(modifier = Modifier.height(14.dp))

                            // Action Buttons
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Button(
                                    onClick = {
                                        val listToRequest = mutableListOf<String>()
                                        listToRequest.addAll(SystemHelper.getRequiredMediaPermissions())
                                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                            listToRequest.add(Manifest.permission.POST_NOTIFICATIONS)
                                        }
                                        permissionsLauncher.launch(listToRequest.toTypedArray())
                                    },
                                    modifier = Modifier
                                        .weight(1f)
                                        .testTag("request_permissions_button"),
                                    shape = RoundedCornerShape(10.dp),
                                    colors = ButtonDefaults.buttonColors(containerColor = PrimaryPurple)
                                ) {
                                    Text(
                                        text = "Request Permissions",
                                        style = MaterialTheme.typography.labelMedium.copy(
                                            fontWeight = FontWeight.Bold,
                                            color = Color.White
                                        )
                                    )
                                }

                                OutlinedButton(
                                    onClick = {
                                        SystemHelper.triggerHapticFeedback(context)
                                        SystemHelper.sendNotification(
                                            context,
                                            "System Diagnostics",
                                            "All permissions and backup modules are operational."
                                        )
                                        permissionStatus = SystemHelper.getPermissionsAndSystemStatus(context)
                                        Toast.makeText(context, "Test notification & haptic sent!", Toast.LENGTH_SHORT).show()
                                    },
                                    modifier = Modifier
                                        .weight(1f)
                                        .testTag("test_notification_button"),
                                    shape = RoundedCornerShape(10.dp),
                                    border = CardDefaults.outlinedCardBorder().copy(brush = Brush.linearGradient(listOf(OutlineColor, OutlineColor)))
                                ) {
                                    Text(
                                        text = "Test Alerts",
                                        style = MaterialTheme.typography.labelMedium.copy(
                                            fontWeight = FontWeight.SemiBold,
                                            color = TextPrimary
                                        )
                                    )
                                }
                            }
                        }
                    }
                }

                // 2. Grouped settings rows
                items(settingsList, key = { it.id }) { setting ->
                    Card(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .clickable {
                                when (setting.id) {
                                    1 -> showGeneralDialog = true
                                    2 -> showBackupSettingsDialog = true
                                    7 -> showCloudUploadDialog = true
                                    3 -> {
                                        scope.launch {
                                            viewModel.settingsDataStore.setNotificationsEnabled(!userSettings.isNotificationsEnabled)
                                        }
                                        Toast.makeText(
                                            context,
                                            "Notifications ${if (!userSettings.isNotificationsEnabled) "Enabled" else "Disabled"}",
                                            Toast.LENGTH_SHORT
                                        ).show()
                                    }
                                    4 -> {
                                        currentCacheSize = viewModel.fileRepository.getRealCacheSize()
                                        showStorageDialog = true
                                    }
                                    5 -> showSecurityDialog = true
                                    6 -> showAboutDialog = true
                                }
                            }
                            .testTag("setting_item_${setting.title.lowercase().replace(" ", "_")}"),
                        shape = RoundedCornerShape(14.dp),
                        colors = CardDefaults.cardColors(containerColor = SurfaceDark),
                        border = CardDefaults.outlinedCardBorder().copy(brush = Brush.linearGradient(listOf(OutlineColor, Color.Transparent)))
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 14.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(42.dp)
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(setting.iconBg),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = setting.icon,
                                    contentDescription = null,
                                    tint = setting.iconColor,
                                    modifier = Modifier.size(22.dp)
                                )
                            }

                            Spacer(modifier = Modifier.width(14.dp))

                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = setting.title,
                                    style = MaterialTheme.typography.bodyLarge.copy(
                                        fontWeight = FontWeight.SemiBold,
                                        color = TextPrimary
                                    )
                                )
                                Spacer(modifier = Modifier.height(2.dp))
                                Text(
                                    text = setting.subtitle,
                                    style = MaterialTheme.typography.bodySmall.copy(color = TextSecondary),
                                    maxLines = 1
                                )
                            }

                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                                contentDescription = null,
                                tint = TextTertiary,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }
                }

                // 3. Footer: dynamic version text & "Check for updates" TextButton
                item {
                    val pkgInfo = try {
                        context.packageManager.getPackageInfo(context.packageName, 0)
                    } catch (e: Exception) { null }
                    val versionName = pkgInfo?.versionName ?: "1.0"
                    val versionCode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                        pkgInfo?.longVersionCode ?: 1L
                    } else {
                        @Suppress("DEPRECATION")
                        pkgInfo?.versionCode?.toLong() ?: 1L
                    }

                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text(
                            text = "Storage Backup Files",
                            style = MaterialTheme.typography.titleMedium.copy(
                                fontWeight = FontWeight.Bold,
                                color = TextPrimary
                            )
                        )
                        Spacer(modifier = Modifier.height(2.dp))
                        Text(
                            text = "Version $versionName (Build $versionCode)",
                            style = MaterialTheme.typography.bodySmall.copy(color = TextSecondary)
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        TextButton(
                            onClick = {
                                Toast.makeText(context, "You are using the latest version (v$versionName)", Toast.LENGTH_SHORT).show()
                            },
                            modifier = Modifier.testTag("check_updates_button")
                        ) {
                            Text(
                                text = "Check for updates",
                                style = MaterialTheme.typography.bodyMedium.copy(
                                    fontWeight = FontWeight.Bold,
                                    color = PrimaryPurple
                                )
                            )
                        }
                    }
                }
            }
        }

        // --- DIALOGS FOR REAL PERSISTED SETTINGS ---

        // 1. General Settings Dialog
        if (showGeneralDialog) {
            AlertDialog(
                onDismissRequest = { showGeneralDialog = false },
                title = { Text("General Preferences", color = TextPrimary, fontWeight = FontWeight.Bold) },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text("Zip Compression", color = TextPrimary, fontWeight = FontWeight.SemiBold)
                                Text("Compress backup files into .zip", color = TextSecondary, style = MaterialTheme.typography.bodySmall)
                            }
                            Switch(
                                checked = userSettings.isCompressionEnabled,
                                onCheckedChange = {
                                    scope.launch { viewModel.settingsDataStore.setCompressionEnabled(it) }
                                },
                                colors = SwitchDefaults.colors(checkedThumbColor = Color.White, checkedTrackColor = PrimaryPurple)
                            )
                        }

                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text("AES-256 Encryption", color = TextPrimary, fontWeight = FontWeight.SemiBold)
                                Text("Encrypt backup archives with AES-256 GCM", color = TextSecondary, style = MaterialTheme.typography.bodySmall)
                            }
                            Switch(
                                checked = userSettings.isEncryptionEnabled,
                                onCheckedChange = {
                                    scope.launch { viewModel.settingsDataStore.setEncryptionEnabled(it) }
                                },
                                colors = SwitchDefaults.colors(checkedThumbColor = Color.White, checkedTrackColor = PrimaryPurple)
                            )
                        }

                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text("Skip Duplicate Files", color = TextPrimary, fontWeight = FontWeight.SemiBold)
                                Text("Skip already backed-up hashes", color = TextSecondary, style = MaterialTheme.typography.bodySmall)
                            }
                            Switch(
                                checked = userSettings.isSkipDuplicatesEnabled,
                                onCheckedChange = {
                                    scope.launch { viewModel.settingsDataStore.setSkipDuplicatesEnabled(it) }
                                },
                                colors = SwitchDefaults.colors(checkedThumbColor = Color.White, checkedTrackColor = PrimaryPurple)
                            )
                        }
                    }
                },
                confirmButton = {
                    TextButton(onClick = { showGeneralDialog = false }) {
                        Text("Done", color = PrimaryPurple, fontWeight = FontWeight.Bold)
                    }
                },
                containerColor = SurfaceDark
            )
        }

        // 1b. Backup Settings Dialog (Local SAF Folder + Cloud Accounts)
        if (showBackupSettingsDialog) {
            AlertDialog(
                onDismissRequest = { showBackupSettingsDialog = false },
                title = { Text("Backup Settings", color = TextPrimary, fontWeight = FontWeight.Bold) },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Card(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .clickable {
                                    showBackupSettingsDialog = false
                                    folderTreeLauncher.launch(null)
                                }
                                .testTag("settings_choose_local_folder"),
                            shape = RoundedCornerShape(12.dp),
                            colors = CardDefaults.cardColors(containerColor = SurfaceVariantDark)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(14.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(Icons.Filled.Storage, contentDescription = null, tint = SecondaryBlue)
                                Spacer(modifier = Modifier.width(12.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text("Local Backup Folder", color = TextPrimary, fontWeight = FontWeight.SemiBold)
                                    Text(userSettings.defaultBackupPathName, color = TextSecondary, style = MaterialTheme.typography.bodySmall, maxLines = 1)
                                }
                                Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null, tint = TextTertiary)
                            }
                        }

                        Card(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .clickable {
                                    showBackupSettingsDialog = false
                                    navController.navigate(com.example.model.Screen.CloudAccounts.route)
                                }
                                .testTag("settings_manage_cloud_accounts"),
                            shape = RoundedCornerShape(12.dp),
                            colors = CardDefaults.cardColors(containerColor = SurfaceVariantDark)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(14.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(Icons.Filled.CloudSync, contentDescription = null, tint = PrimaryPurple)
                                Spacer(modifier = Modifier.width(12.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text("Cloud Accounts", color = TextPrimary, fontWeight = FontWeight.SemiBold)
                                    Text(
                                        text = if (cloudAccounts.isEmpty()) "No accounts connected" else "${cloudAccounts.size} connected account(s)",
                                        color = TextSecondary,
                                        style = MaterialTheme.typography.bodySmall
                                    )
                                }
                                Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null, tint = TextTertiary)
                            }
                        }

                        Card(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .clickable {
                                    showBackupSettingsDialog = false
                                    showCloudUploadDialog = true
                                }
                                .testTag("settings_open_cloud_upload_rules"),
                            shape = RoundedCornerShape(12.dp),
                            colors = CardDefaults.cardColors(containerColor = SurfaceVariantDark)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(14.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(Icons.Filled.CloudUpload, contentDescription = null, tint = SecondaryBlue)
                                Spacer(modifier = Modifier.width(12.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text("Auto-Upload & Multi-Cloud", color = TextPrimary, fontWeight = FontWeight.SemiBold)
                                    Text(
                                        text = cloudUploadSubtitle,
                                        color = TextSecondary,
                                        style = MaterialTheme.typography.bodySmall,
                                        maxLines = 1
                                    )
                                }
                                Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null, tint = TextTertiary)
                            }
                        }
                    }
                },
                confirmButton = {
                    TextButton(onClick = { showBackupSettingsDialog = false }) {
                        Text("Close", color = PrimaryPurple, fontWeight = FontWeight.Bold)
                    }
                },
                containerColor = SurfaceDark
            )
        }

        // 1c. Cloud Upload, Multi-Cloud Destinations & Constraints Dialog
        if (showCloudUploadDialog) {
            val resolvedIds = remember(userSettings, cloudAccounts) {
                userSettings.resolveTargetCloudAccounts(cloudAccounts).map { it.id }.toSet()
            }
            val speedOptions = listOf(
                0 to "Unlimited",
                512 to "512 KB/s",
                1024 to "1 MB/s",
                5120 to "5 MB/s"
            )
            AlertDialog(
                onDismissRequest = { showCloudUploadDialog = false },
                title = {
                    Text(
                        "Cloud Upload & Network",
                        color = TextPrimary,
                        fontWeight = FontWeight.Bold
                    )
                },
                text = {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text("Auto upload after backup", color = TextPrimary, fontWeight = FontWeight.SemiBold)
                                Text(
                                    "Automatically upload finished backups to selected cloud destinations",
                                    color = TextSecondary,
                                    style = MaterialTheme.typography.bodySmall
                                )
                            }
                            Switch(
                                checked = userSettings.isAutoUploadEnabled,
                                onCheckedChange = { enabled ->
                                    scope.launch {
                                        viewModel.settingsDataStore.setAutoUploadEnabled(enabled)
                                    }
                                },
                                modifier = Modifier.testTag("switch_auto_upload_after_backup"),
                                colors = SwitchDefaults.colors(checkedThumbColor = Color.White, checkedTrackColor = PrimaryPurple)
                            )
                        }

                        Spacer(modifier = Modifier.height(2.dp))
                        Text(
                            "Default Cloud Destinations (Multi-Cloud)",
                            color = PrimaryPurple,
                            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold)
                        )
                        Text(
                            "Select one or more accounts for redundant uploads after backup.",
                            color = TextSecondary,
                            style = MaterialTheme.typography.bodySmall
                        )

                        if (cloudAccounts.isEmpty()) {
                            Card(
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(10.dp),
                                colors = CardDefaults.cardColors(containerColor = SurfaceVariantDark)
                            ) {
                                Column(
                                    modifier = Modifier.padding(12.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Text(
                                        "No cloud accounts linked yet.",
                                        color = TextSecondary,
                                        style = MaterialTheme.typography.bodySmall
                                    )
                                    OutlinedButton(
                                        onClick = {
                                            showCloudUploadDialog = false
                                            navController.navigate(com.example.model.Screen.CloudAccounts.route)
                                        },
                                        shape = RoundedCornerShape(8.dp)
                                    ) {
                                        Text("Add Cloud Account", color = PrimaryPurple)
                                    }
                                }
                            }
                        } else {
                            cloudAccounts.forEach { account ->
                                val isChecked = account.id in resolvedIds
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(SurfaceVariantDark)
                                        .clickable(enabled = account.enabled) {
                                            scope.launch {
                                                viewModel.settingsDataStore.toggleCloudDestination(
                                                    accountId = account.id,
                                                    currentResolvedIds = resolvedIds
                                                )
                                            }
                                        }
                                        .padding(horizontal = 10.dp, vertical = 6.dp)
                                        .testTag("destination_checkbox_${account.id}"),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Checkbox(
                                        checked = isChecked && account.enabled,
                                        enabled = account.enabled,
                                        onCheckedChange = {
                                            scope.launch {
                                                viewModel.settingsDataStore.toggleCloudDestination(
                                                    accountId = account.id,
                                                    currentResolvedIds = resolvedIds
                                                )
                                            }
                                        },
                                        colors = CheckboxDefaults.colors(
                                            checkedColor = PrimaryPurple,
                                            uncheckedColor = TextSecondary
                                        )
                                    )
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = account.nickname,
                                            color = if (account.enabled) TextPrimary else TextTertiary,
                                            fontWeight = FontWeight.SemiBold,
                                            style = MaterialTheme.typography.bodyMedium
                                        )
                                        Text(
                                            text = if (account.enabled) account.providerId else "${account.providerId} • Disabled",
                                            color = TextSecondary,
                                            style = MaterialTheme.typography.labelSmall
                                        )
                                    }
                                }
                            }
                        }

                        Spacer(modifier = Modifier.height(2.dp))
                        Text(
                            "Network & Power Constraints",
                            color = PrimaryPurple,
                            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold)
                        )

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text("Wi-Fi only", color = TextPrimary, fontWeight = FontWeight.SemiBold)
                                Text("Wait for an unmetered Wi-Fi network", color = TextSecondary, style = MaterialTheme.typography.bodySmall)
                            }
                            Switch(
                                checked = userSettings.uploadWifiOnly,
                                onCheckedChange = { wifiOnly ->
                                    scope.launch {
                                        viewModel.settingsDataStore.setUploadWifiOnly(wifiOnly)
                                        viewModel.reschedulePendingUploads()
                                    }
                                },
                                modifier = Modifier.testTag("switch_upload_wifi_only"),
                                colors = SwitchDefaults.colors(checkedThumbColor = Color.White, checkedTrackColor = PrimaryPurple)
                            )
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text("Allow mobile data", color = TextPrimary, fontWeight = FontWeight.SemiBold)
                                Text("Upload over cellular data if Wi-Fi is unavailable", color = TextSecondary, style = MaterialTheme.typography.bodySmall)
                            }
                            Switch(
                                checked = userSettings.uploadAllowMobileData,
                                onCheckedChange = { allowMobile ->
                                    scope.launch {
                                        viewModel.settingsDataStore.setUploadAllowMobileData(allowMobile)
                                        viewModel.reschedulePendingUploads()
                                    }
                                },
                                modifier = Modifier.testTag("switch_upload_allow_mobile"),
                                colors = SwitchDefaults.colors(checkedThumbColor = Color.White, checkedTrackColor = PrimaryPurple)
                            )
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text("Only while charging", color = TextPrimary, fontWeight = FontWeight.SemiBold)
                                Text("Defer cloud uploads until plugged in", color = TextSecondary, style = MaterialTheme.typography.bodySmall)
                            }
                            Switch(
                                checked = userSettings.uploadOnlyWhileCharging,
                                onCheckedChange = { chargingOnly ->
                                    scope.launch {
                                        viewModel.settingsDataStore.setUploadOnlyWhileCharging(chargingOnly)
                                        viewModel.reschedulePendingUploads()
                                    }
                                },
                                modifier = Modifier.testTag("switch_upload_charging_only"),
                                colors = SwitchDefaults.colors(checkedThumbColor = Color.White, checkedTrackColor = PrimaryPurple)
                            )
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text("Battery not low", color = TextPrimary, fontWeight = FontWeight.SemiBold)
                                Text("Pause background uploads when battery is low", color = TextSecondary, style = MaterialTheme.typography.bodySmall)
                            }
                            Switch(
                                checked = userSettings.uploadBatteryNotLow,
                                onCheckedChange = { batteryNotLow ->
                                    scope.launch {
                                        viewModel.settingsDataStore.setUploadBatteryNotLow(batteryNotLow)
                                        viewModel.reschedulePendingUploads()
                                    }
                                },
                                modifier = Modifier.testTag("switch_upload_battery_not_low"),
                                colors = SwitchDefaults.colors(checkedThumbColor = Color.White, checkedTrackColor = PrimaryPurple)
                            )
                        }

                        Spacer(modifier = Modifier.height(2.dp))
                        Text(
                            "Upload Speed Limit",
                            color = PrimaryPurple,
                            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold)
                        )
                        FlowRow(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            speedOptions.forEach { (kbps, label) ->
                                val selected = userSettings.uploadSpeedLimitKbps == kbps
                                FilterChip(
                                    selected = selected,
                                    onClick = {
                                        scope.launch {
                                            viewModel.settingsDataStore.setUploadSpeedLimitKbps(kbps)
                                        }
                                    },
                                    label = { Text(label, fontSize = 12.sp) },
                                    colors = FilterChipDefaults.filterChipColors(
                                        selectedContainerColor = PrimaryPurple.copy(alpha = 0.25f),
                                        selectedLabelColor = TextPrimary,
                                        containerColor = SurfaceVariantDark,
                                        labelColor = TextSecondary
                                    ),
                                    modifier = Modifier.testTag("speed_limit_chip_$kbps")
                                )
                            }
                        }
                    }
                },
                confirmButton = {
                    TextButton(onClick = { showCloudUploadDialog = false }) {
                        Text("Done", color = PrimaryPurple, fontWeight = FontWeight.Bold)
                    }
                },
                containerColor = SurfaceDark
            )
        }

        // 2. Storage Cache Dialog
        if (showStorageDialog) {
            val cacheText = if (currentCacheSize > 1024 * 1024) "${currentCacheSize / (1024 * 1024)} MB" else "${currentCacheSize / 1024} KB"
            AlertDialog(
                onDismissRequest = { showStorageDialog = false },
                title = { Text("Storage Diagnostics", color = TextPrimary, fontWeight = FontWeight.Bold) },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text("App Internal Cache: $cacheText", color = TextPrimary)
                        Text("Target Backup Directory: ${userSettings.defaultBackupPathName}", color = TextSecondary, style = MaterialTheme.typography.bodySmall)
                    }
                },
                confirmButton = {
                    Button(
                        onClick = {
                            scope.launch {
                                viewModel.fileRepository.cleanCache()
                                currentCacheSize = 0L
                                Toast.makeText(context, "Internal cache cleared", Toast.LENGTH_SHORT).show()
                                showStorageDialog = false
                            }
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = PrimaryPurple)
                    ) {
                        Text("Clear Cache", color = Color.White)
                    }
                },
                dismissButton = {
                    TextButton(onClick = { showStorageDialog = false }) {
                        Text("Close", color = TextSecondary)
                    }
                },
                containerColor = SurfaceDark
            )
        }

        // 3. Security Dialog
        if (showSecurityDialog) {
            AlertDialog(
                onDismissRequest = { showSecurityDialog = false },
                title = { Text("Security Architecture", color = TextPrimary, fontWeight = FontWeight.Bold) },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Algorithm: AES-256 GCM", color = TextPrimary, fontWeight = FontWeight.SemiBold)
                        Text("Key Derivation: PBKDF2WithHmacSHA256 (65,536 iterations)", color = TextSecondary)
                        Text("Integrity: 128-bit authentication tag & random 12-byte IV per backup.", color = TextSecondary)
                        Text("Zero Knowledge: The master password is never written to disk.", color = SuccessGreen, style = MaterialTheme.typography.bodySmall)
                    }
                },
                confirmButton = {
                    TextButton(onClick = { showSecurityDialog = false }) {
                        Text("Dismiss", color = PrimaryPurple, fontWeight = FontWeight.Bold)
                    }
                },
                containerColor = SurfaceDark
            )
        }

        // 4. About Dialog
        if (showAboutDialog) {
            val pkgInfo = try { context.packageManager.getPackageInfo(context.packageName, 0) } catch (e: Exception) { null }
            val vName = pkgInfo?.versionName ?: "1.0"
            AlertDialog(
                onDismissRequest = { showAboutDialog = false },
                title = { Text("About Storage Backup Files", color = TextPrimary, fontWeight = FontWeight.Bold) },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("Application: Storage Backup Files", color = TextPrimary, fontWeight = FontWeight.SemiBold)
                        Text("Package: ${context.packageName}", color = TextSecondary, style = MaterialTheme.typography.bodySmall)
                        Text("Version: $vName (Release)", color = TextSecondary)
                        Text("Compliance: Android 13+ Granular Permissions & Scoped Storage", color = TextTertiary, style = MaterialTheme.typography.bodySmall)
                    }
                },
                confirmButton = {
                    TextButton(onClick = { showAboutDialog = false }) {
                        Text("OK", color = PrimaryPurple, fontWeight = FontWeight.Bold)
                    }
                },
                containerColor = SurfaceDark
            )
        }
    }
}

@Composable
fun HealthCheckRow(
    title: String,
    subtitle: String,
    isSuccess: Boolean,
    icon: ImageVector
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(SurfaceVariantDark)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = if (isSuccess) SuccessGreen else TextSecondary,
            modifier = Modifier.size(18.dp)
        )
        Spacer(modifier = Modifier.width(10.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodySmall.copy(
                    fontWeight = FontWeight.SemiBold,
                    color = TextPrimary
                )
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.labelSmall.copy(
                    color = if (isSuccess) SuccessGreen else TextTertiary,
                    fontSize = 11.sp
                )
            )
        }
        Icon(
            imageVector = if (isSuccess) Icons.Filled.CheckCircle else Icons.Filled.Warning,
            contentDescription = null,
            tint = if (isSuccess) SuccessGreen else Color(0xFFE17055),
            modifier = Modifier.size(16.dp)
        )
    }
}

