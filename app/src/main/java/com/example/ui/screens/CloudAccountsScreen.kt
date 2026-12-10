package com.example.ui.screens

import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material.icons.filled.CloudDone
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.CloudQueue
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.NetworkCheck
import androidx.compose.material.icons.filled.Science
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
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
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavController
import com.example.cloud.CloudAccountUiStatus
import com.example.cloud.CloudProviderDescriptor
import com.example.cloud.CloudProviderRegistry
import com.example.cloud.FakeCloudProvider
import com.example.cloud.FtpsCloudProvider
import com.example.cloud.S3CompatibleCloudProvider
import com.example.cloud.SftpCloudProvider
import com.example.cloud.WebDavCloudProvider
import com.example.data.entity.CloudAccount
import com.example.data.entity.defaultCloudRemoteBasePath
import com.example.ui.components.GradientButton
import com.example.ui.components.SectionHeader
import com.example.ui.theme.AccentCyan
import com.example.ui.theme.AccentOrange
import com.example.ui.theme.BackgroundDark
import com.example.ui.theme.CardGradient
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
import com.example.viewmodel.BackupViewModel
import java.text.DecimalFormat

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CloudAccountsScreen(
    navController: NavController,
    viewModel: BackupViewModel
) {
    val context = LocalContext.current
    val accounts by viewModel.cloudAccounts.collectAsState()
    val accountStatuses by viewModel.cloudAccountStatuses.collectAsState()
    val availableProviders = remember { viewModel.getAvailableCloudProviders() }

    var showAddDialog by remember { mutableStateOf(false) }
    var editTarget by remember { mutableStateOf<CloudAccount?>(null) }
    var editInitialConfig by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
    var renameTarget by remember { mutableStateOf<CloudAccount?>(null) }
    var deleteTarget by remember { mutableStateOf<CloudAccount?>(null) }

    LaunchedEffect(editTarget?.id) {
        val target = editTarget
        editInitialConfig = if (target != null) {
            viewModel.loadCloudAccountCredentials(target.id)
        } else {
            emptyMap()
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = "Cloud Accounts",
                        style = MaterialTheme.typography.titleLarge.copy(
                            fontWeight = FontWeight.Bold,
                            color = TextPrimary
                        )
                    )
                },
                navigationIcon = {
                    IconButton(
                        onClick = { navController.popBackStack() },
                        modifier = Modifier.testTag("cloud_accounts_back_button")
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
                        onClick = { showAddDialog = true },
                        modifier = Modifier.testTag("add_cloud_account_top_button")
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Add,
                            contentDescription = "Add Cloud Account",
                            tint = TextPrimary
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = BackgroundDark)
            )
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
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                item {
                    SectionHeader(
                        title = "Connected Destinations (${accounts.size})",
                        actionText = "Add Account",
                        onActionClick = { showAddDialog = true }
                    )
                }

                if (accounts.isEmpty()) {
                    item {
                        Card(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(18.dp),
                            colors = CardDefaults.cardColors(containerColor = SurfaceDark),
                            border = CardDefaults.outlinedCardBorder().copy(
                                brush = Brush.linearGradient(listOf(OutlineColor, Color.Transparent))
                            )
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .background(CardGradient)
                                    .padding(24.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(56.dp)
                                        .clip(RoundedCornerShape(16.dp))
                                        .background(Color(0xFF27214E)),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.CloudQueue,
                                        contentDescription = null,
                                        tint = PrimaryPurple,
                                        modifier = Modifier.size(30.dp)
                                    )
                                }
                                Text(
                                    text = "No Cloud Accounts Linked",
                                    style = MaterialTheme.typography.titleMedium.copy(
                                        fontWeight = FontWeight.Bold,
                                        color = TextPrimary
                                    )
                                )
                                Text(
                                    text = "Connect WebDAV, S3-compatible storage (R2, B2, Wasabi, MinIO), SFTP, or FTPS for encrypted off-device backups.",
                                    style = MaterialTheme.typography.bodySmall.copy(color = TextSecondary),
                                    textAlign = TextAlign.Center
                                )
                                Spacer(modifier = Modifier.height(4.dp))
                                GradientButton(
                                    text = "Add Cloud Account",
                                    leadingIcon = Icons.Filled.Add,
                                    onClick = { showAddDialog = true },
                                    modifier = Modifier.fillMaxWidth(),
                                    testTag = "empty_add_cloud_account_button"
                                )
                            }
                        }
                    }
                } else {
                    items(accounts, key = { it.id }) { account ->
                        val descriptor = CloudProviderRegistry.getDescriptor(account.providerId)
                        val status = accountStatuses[account.id] ?: CloudAccountUiStatus()
                        CloudAccountCard(
                            account = account,
                            providerName = descriptor?.displayName ?: account.providerId,
                            providerIcon = iconForProvider(account.providerId),
                            status = status,
                            onTestConnection = {
                                viewModel.testCloudConnection(account) { _, msg ->
                                    (context as? android.app.Activity)?.runOnUiThread {
                                        Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                                    }
                                }
                            },
                            onEditConnection = { editTarget = account },
                            onRename = { renameTarget = account },
                            onSetDefault = {
                                viewModel.setDefaultCloudAccount(account.id)
                                Toast.makeText(context, "'${account.nickname}' set as default", Toast.LENGTH_SHORT).show()
                            },
                            onToggleEnabled = { enabled ->
                                viewModel.setCloudAccountEnabled(account.id, enabled)
                            },
                            onDelete = { deleteTarget = account }
                        )
                    }
                }

                item {
                    Spacer(modifier = Modifier.height(24.dp))
                }
            }
        }

        // Add Cloud Account Dialog
        if (showAddDialog) {
            CloudAccountFormDialog(
                title = "Add Cloud Account",
                confirmLabel = "Connect",
                providers = availableProviders,
                existingAccount = null,
                initialConfig = emptyMap(),
                onDismiss = { showAddDialog = false },
                onConfirm = { providerId, nickname, remoteBasePath, creds ->
                    viewModel.addCloudAccount(
                        providerId = providerId,
                        nickname = nickname,
                        remoteBasePath = remoteBasePath,
                        credentials = creds
                    ) { success, message ->
                        (context as? android.app.Activity)?.runOnUiThread {
                            Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
                            if (success) showAddDialog = false
                        }
                    }
                }
            )
        }

        // Edit Cloud Account Connection Dialog
        if (editTarget != null) {
            val target = editTarget!!
            val matchingDescriptor = availableProviders.filter { it.id == target.providerId }
                .ifEmpty {
                    listOfNotNull(CloudProviderRegistry.getDescriptor(target.providerId))
                }
            CloudAccountFormDialog(
                title = "Edit ${target.nickname}",
                confirmLabel = "Save & Test",
                providers = matchingDescriptor,
                existingAccount = target,
                initialConfig = editInitialConfig,
                onDismiss = { editTarget = null },
                onConfirm = { _, _, remoteBasePath, updates ->
                    val partialUpdates = updates.mapValues { (k, v) ->
                        // Preserve existing secret fields if left blank while editing
                        if (v.isBlank() && isSecretKey(k)) editInitialConfig[k] else v
                    }
                    viewModel.updateCloudAccountConfig(
                        account = target,
                        remoteBasePath = remoteBasePath,
                        credentialUpdates = partialUpdates
                    ) { success, message ->
                        (context as? android.app.Activity)?.runOnUiThread {
                            Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
                            if (success) editTarget = null
                        }
                    }
                }
            )
        }

        // Rename Dialog
        if (renameTarget != null) {
            val target = renameTarget!!
            var newName by remember(target.id) { mutableStateOf(target.nickname) }
            AlertDialog(
                onDismissRequest = { renameTarget = null },
                title = {
                    Text(
                        text = "Rename Account",
                        color = TextPrimary,
                        fontWeight = FontWeight.Bold
                    )
                },
                text = {
                    OutlinedTextField(
                        value = newName,
                        onValueChange = { newName = it },
                        label = { Text("Account Nickname") },
                        singleLine = true,
                        colors = cloudFieldColors(),
                        modifier = Modifier.fillMaxWidth().testTag("rename_cloud_account_input")
                    )
                },
                confirmButton = {
                    Button(
                        onClick = {
                            viewModel.renameCloudAccount(target.id, newName) { ok, msg ->
                                (context as? android.app.Activity)?.runOnUiThread {
                                    Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                                    if (ok) renameTarget = null
                                }
                            }
                        },
                        enabled = newName.isNotBlank(),
                        colors = ButtonDefaults.buttonColors(containerColor = PrimaryPurple)
                    ) {
                        Text("Save", color = Color.White)
                    }
                },
                dismissButton = {
                    TextButton(onClick = { renameTarget = null }) {
                        Text("Cancel", color = TextSecondary)
                    }
                },
                containerColor = SurfaceDark
            )
        }

        // Disconnect & Delete Confirmation Dialog
        if (deleteTarget != null) {
            val target = deleteTarget!!
            AlertDialog(
                onDismissRequest = { deleteTarget = null },
                title = {
                    Text(
                        text = "Disconnect & Delete?",
                        color = ErrorRed,
                        fontWeight = FontWeight.Bold
                    )
                },
                text = {
                    Text(
                        text = "This will disconnect '${target.nickname}' and securely erase its stored credentials from your device. Existing remote files will not be deleted.",
                        color = TextSecondary
                    )
                },
                confirmButton = {
                    Button(
                        onClick = {
                            viewModel.deleteCloudAccount(target)
                            deleteTarget = null
                            Toast.makeText(context, "Disconnected '${target.nickname}'", Toast.LENGTH_SHORT).show()
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = ErrorRed)
                    ) {
                        Text("Disconnect", color = Color.White)
                    }
                },
                dismissButton = {
                    TextButton(onClick = { deleteTarget = null }) {
                        Text("Cancel", color = TextSecondary)
                    }
                },
                containerColor = SurfaceDark
            )
        }
    }
}

@Composable
private fun CloudAccountCard(
    account: CloudAccount,
    providerName: String,
    providerIcon: ImageVector,
    status: CloudAccountUiStatus,
    onTestConnection: () -> Unit,
    onEditConnection: () -> Unit,
    onRename: () -> Unit,
    onSetDefault: () -> Unit,
    onToggleEnabled: (Boolean) -> Unit,
    onDelete: () -> Unit
) {
    var menuExpanded by remember { mutableStateOf(false) }

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("cloud_account_card_${account.id}"),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = SurfaceDark),
        border = if (account.isDefault) {
            CardDefaults.outlinedCardBorder().copy(brush = PrimaryGradient, width = 1.5.dp)
        } else {
            CardDefaults.outlinedCardBorder().copy(
                brush = Brush.linearGradient(listOf(OutlineColor, Color.Transparent))
            )
        }
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(44.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(if (account.enabled) Color(0xFF27214E) else SurfaceVariantDark),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = providerIcon,
                        contentDescription = providerName,
                        tint = if (account.enabled) PrimaryPurple else TextTertiary,
                        modifier = Modifier.size(22.dp)
                    )
                }

                Spacer(modifier = Modifier.width(12.dp))

                Column(modifier = Modifier.weight(1f)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = account.nickname,
                            style = MaterialTheme.typography.titleMedium.copy(
                                fontWeight = FontWeight.Bold,
                                color = if (account.enabled) TextPrimary else TextSecondary
                            ),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        if (account.isDefault) {
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(6.dp))
                                    .background(PrimaryPurple.copy(alpha = 0.25f))
                                    .padding(horizontal = 6.dp, vertical = 2.dp)
                            ) {
                                Text(
                                    text = "DEFAULT",
                                    style = MaterialTheme.typography.labelSmall.copy(
                                        color = PrimaryPurple,
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 10.sp
                                    )
                                )
                            }
                        }
                        if (!account.enabled) {
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(6.dp))
                                    .background(SurfaceVariantDark)
                                    .padding(horizontal = 6.dp, vertical = 2.dp)
                            ) {
                                Text(
                                    text = "PAUSED",
                                    style = MaterialTheme.typography.labelSmall.copy(
                                        color = TextTertiary,
                                        fontWeight = FontWeight.SemiBold,
                                        fontSize = 10.sp
                                    )
                                )
                            }
                        }
                    }
                    Text(
                        text = "$providerName • ${account.remoteBasePath}",
                        style = MaterialTheme.typography.bodySmall.copy(color = TextSecondary),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                Box {
                    IconButton(
                        onClick = { menuExpanded = true },
                        modifier = Modifier.testTag("cloud_account_menu_${account.id}")
                    ) {
                        Icon(
                            imageVector = Icons.Filled.MoreVert,
                            contentDescription = "Account Options",
                            tint = TextSecondary
                        )
                    }
                    DropdownMenu(
                        expanded = menuExpanded,
                        onDismissRequest = { menuExpanded = false },
                        modifier = Modifier.background(SurfaceDark)
                    ) {
                        if (!account.isDefault) {
                            DropdownMenuItem(
                                text = { Text("Set as Default", color = TextPrimary) },
                                leadingIcon = {
                                    Icon(Icons.Filled.Star, contentDescription = null, tint = PrimaryPurple)
                                },
                                onClick = {
                                    menuExpanded = false
                                    onSetDefault()
                                }
                            )
                        }
                        DropdownMenuItem(
                            text = { Text("Edit Connection", color = TextPrimary) },
                            leadingIcon = {
                                Icon(Icons.Filled.Tune, contentDescription = null, tint = AccentCyan)
                            },
                            onClick = {
                                menuExpanded = false
                                onEditConnection()
                            }
                        )
                        DropdownMenuItem(
                            text = { Text("Rename", color = TextPrimary) },
                            leadingIcon = {
                                Icon(Icons.Filled.Edit, contentDescription = null, tint = SecondaryBlue)
                            },
                            onClick = {
                                menuExpanded = false
                                onRename()
                            }
                        )
                        DropdownMenuItem(
                            text = { Text(if (account.enabled) "Disable" else "Enable", color = TextPrimary) },
                            leadingIcon = {
                                Icon(
                                    if (account.enabled) Icons.Filled.CloudOff else Icons.Filled.CloudDone,
                                    contentDescription = null,
                                    tint = AccentCyan
                                )
                            },
                            onClick = {
                                menuExpanded = false
                                onToggleEnabled(!account.enabled)
                            }
                        )
                        DropdownMenuItem(
                            text = { Text("Disconnect & Delete", color = ErrorRed) },
                            leadingIcon = {
                                Icon(Icons.Filled.Delete, contentDescription = null, tint = ErrorRed)
                            },
                            onClick = {
                                menuExpanded = false
                                onDelete()
                            }
                        )
                    }
                }
            }

            // Quota bar if available
            val used = status.accountInfo?.quotaUsedBytes
            val total = status.accountInfo?.quotaTotalBytes
            if (used != null && total != null && total > 0L) {
                val fraction = (used.toFloat() / total.toFloat()).coerceIn(0f, 1f)
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = "Cloud Quota",
                            style = MaterialTheme.typography.labelSmall.copy(color = TextSecondary)
                        )
                        Text(
                            text = "${formatCloudBytes(used)} / ${formatCloudBytes(total)}",
                            style = MaterialTheme.typography.labelSmall.copy(
                                color = AccentCyan,
                                fontWeight = FontWeight.SemiBold
                            )
                        )
                    }
                    LinearProgressIndicator(
                        progress = { fraction },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(6.dp)
                            .clip(RoundedCornerShape(3.dp)),
                        color = if (fraction > 0.9f) ErrorRed else AccentCyan,
                        trackColor = Color(0xFF261F44)
                    )
                }
            }

            // Connection Status + Test Connection button
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    val statusIcon = when {
                        status.isTesting -> null
                        status.isConnected == true -> Icons.Filled.CheckCircle
                        status.isConnected == false -> Icons.Filled.ErrorOutline
                        else -> Icons.Filled.Cloud
                    }
                    val statusTint = when {
                        status.isConnected == true -> SuccessGreen
                        status.isConnected == false -> ErrorRed
                        else -> TextSecondary
                    }
                    if (status.isTesting) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            strokeWidth = 2.dp,
                            color = PrimaryPurple
                        )
                    } else if (statusIcon != null) {
                        Icon(
                            imageVector = statusIcon,
                            contentDescription = null,
                            tint = statusTint,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                    Text(
                        text = status.statusMessage,
                        style = MaterialTheme.typography.bodySmall.copy(color = statusTint),
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                Spacer(modifier = Modifier.width(8.dp))

                OutlinedButton(
                    onClick = onTestConnection,
                    enabled = !status.isTesting,
                    shape = RoundedCornerShape(10.dp),
                    border = BorderStroke(1.dp, PrimaryPurple),
                    modifier = Modifier.testTag("test_connection_button_${account.id}")
                ) {
                    Icon(
                        imageVector = Icons.Filled.NetworkCheck,
                        contentDescription = null,
                        tint = PrimaryPurple,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = if (status.isTesting) "Testing..." else "Test",
                        style = MaterialTheme.typography.labelMedium.copy(
                            color = PrimaryPurple,
                            fontWeight = FontWeight.Bold
                        )
                    )
                }
            }
        }
    }
}

@Composable
private fun CloudAccountFormDialog(
    title: String,
    confirmLabel: String,
    providers: List<CloudProviderDescriptor>,
    existingAccount: CloudAccount?,
    initialConfig: Map<String, String>,
    onDismiss: () -> Unit,
    onConfirm: (providerId: String, nickname: String, remoteBasePath: String, credentials: Map<String, String>) -> Unit
) {
    val isEditing = existingAccount != null
    var selectedProvider by remember(providers, existingAccount?.id) {
        mutableStateOf(
            if (existingAccount != null) {
                providers.firstOrNull { it.id == existingAccount.providerId } ?: providers.firstOrNull()
            } else {
                providers.firstOrNull()
            }
        )
    }

    var nickname by remember(existingAccount?.id) {
        mutableStateOf(existingAccount?.nickname.orEmpty())
    }
    var remoteBasePath by remember(existingAccount?.id) {
        mutableStateOf(existingAccount?.remoteBasePath ?: defaultCloudRemoteBasePath())
    }

    // WebDAV fields
    var davServerUrl by remember(initialConfig) {
        mutableStateOf(initialConfig[WebDavCloudProvider.KEY_SERVER_URL].orEmpty())
    }
    var davUsername by remember(initialConfig) {
        mutableStateOf(initialConfig[WebDavCloudProvider.KEY_USERNAME].orEmpty())
    }
    var davPassword by remember { mutableStateOf("") }
    var davAllowSelfSigned by remember(initialConfig) {
        mutableStateOf(initialConfig[WebDavCloudProvider.KEY_ALLOW_SELF_SIGNED] == "true")
    }

    // S3 fields
    var s3Endpoint by remember(initialConfig) {
        mutableStateOf(initialConfig[S3CompatibleCloudProvider.KEY_ENDPOINT].orEmpty())
    }
    var s3Region by remember(initialConfig) {
        mutableStateOf(initialConfig[S3CompatibleCloudProvider.KEY_REGION]?.ifBlank { "us-east-1" } ?: "us-east-1")
    }
    var s3Bucket by remember(initialConfig) {
        mutableStateOf(initialConfig[S3CompatibleCloudProvider.KEY_BUCKET].orEmpty())
    }
    var s3AccessKey by remember(initialConfig) {
        mutableStateOf(initialConfig[S3CompatibleCloudProvider.KEY_ACCESS_KEY].orEmpty())
    }
    var s3SecretKey by remember { mutableStateOf("") }
    var s3PathStyle by remember(initialConfig) {
        mutableStateOf(initialConfig[S3CompatibleCloudProvider.KEY_PATH_STYLE] == "true")
    }

    // SFTP fields
    var sftpHost by remember(initialConfig) {
        mutableStateOf(initialConfig[SftpCloudProvider.KEY_HOST].orEmpty())
    }
    var sftpPort by remember(initialConfig) {
        mutableStateOf(initialConfig[SftpCloudProvider.KEY_PORT]?.ifBlank { "22" } ?: "22")
    }
    var sftpUsername by remember(initialConfig) {
        mutableStateOf(initialConfig[SftpCloudProvider.KEY_USERNAME].orEmpty())
    }
    var sftpUsePrivateKey by remember(initialConfig) {
        mutableStateOf(!initialConfig[SftpCloudProvider.KEY_PRIVATE_KEY].isNullOrBlank())
    }
    var sftpPassword by remember { mutableStateOf("") }
    var sftpPrivateKey by remember { mutableStateOf("") }
    var sftpPassphrase by remember { mutableStateOf("") }

    // FTPS fields
    var ftpsHost by remember(initialConfig) {
        mutableStateOf(initialConfig[FtpsCloudProvider.KEY_HOST].orEmpty())
    }
    var ftpsImplicitMode by remember(initialConfig) {
        mutableStateOf(initialConfig[FtpsCloudProvider.KEY_FTPS_MODE] == "implicit")
    }
    var ftpsPort by remember(initialConfig) {
        mutableStateOf(
            initialConfig[FtpsCloudProvider.KEY_PORT]?.ifBlank {
                if (initialConfig[FtpsCloudProvider.KEY_FTPS_MODE] == "implicit") "990" else "21"
            } ?: "21"
        )
    }
    var ftpsUsername by remember(initialConfig) {
        mutableStateOf(initialConfig[FtpsCloudProvider.KEY_USERNAME].orEmpty())
    }
    var ftpsPassword by remember { mutableStateOf("") }
    var ftpsAllowSelfSigned by remember(initialConfig) {
        mutableStateOf(initialConfig[FtpsCloudProvider.KEY_ALLOW_SELF_SIGNED] == "true")
    }

    // Sandbox debug field
    var sandboxSecret by remember { mutableStateOf("") }

    // Validation
    val activeProviderId = selectedProvider?.id
    val isFormValid = remember(
        activeProviderId, isEditing, nickname,
        davServerUrl, davUsername, davPassword,
        s3Endpoint, s3Region, s3Bucket, s3AccessKey, s3SecretKey,
        sftpHost, sftpPort, sftpUsername, sftpUsePrivateKey, sftpPassword, sftpPrivateKey,
        ftpsHost, ftpsPort, ftpsUsername, ftpsPassword
    ) {
        if (nickname.isBlank() || activeProviderId == null) return@remember false
        when (activeProviderId) {
            WebDavCloudProvider.PROVIDER_ID -> {
                val hasSecret = isEditing || davPassword.isNotBlank()
                davServerUrl.isNotBlank() && davUsername.isNotBlank() && hasSecret
            }
            S3CompatibleCloudProvider.PROVIDER_ID -> {
                val hasSecret = isEditing || s3SecretKey.isNotBlank()
                s3Endpoint.isNotBlank() && s3Region.isNotBlank() && s3Bucket.isNotBlank() &&
                    s3AccessKey.isNotBlank() && hasSecret
            }
            SftpCloudProvider.PROVIDER_ID -> {
                val portOk = (sftpPort.toIntOrNull() ?: -1) in 1..65535
                val hasAuth = isEditing || (if (sftpUsePrivateKey) sftpPrivateKey.isNotBlank() else sftpPassword.isNotBlank())
                sftpHost.isNotBlank() && portOk && sftpUsername.isNotBlank() && hasAuth
            }
            FtpsCloudProvider.PROVIDER_ID -> {
                val portOk = (ftpsPort.toIntOrNull() ?: -1) in 1..65535
                val hasSecret = isEditing || ftpsPassword.isNotBlank()
                ftpsHost.isNotBlank() && portOk && ftpsUsername.isNotBlank() && hasSecret
            }
            else -> true
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                text = title,
                color = TextPrimary,
                fontWeight = FontWeight.Bold
            )
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 460.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                if (providers.isEmpty()) {
                    Text(
                        text = "No cloud storage providers are registered.",
                        style = MaterialTheme.typography.bodySmall.copy(color = TextSecondary)
                    )
                } else {
                    if (!isEditing) {
                        Text(
                            text = "Choose Provider",
                            style = MaterialTheme.typography.labelMedium.copy(
                                color = TextPrimary,
                                fontWeight = FontWeight.SemiBold
                            )
                        )
                        providers.forEach { provider ->
                            val isSelected = selectedProvider?.id == provider.id
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(if (isSelected) Color(0xFF2C2258) else SurfaceVariantDark)
                                    .clickable { selectedProvider = provider }
                                    .padding(horizontal = 10.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                RadioButton(
                                    selected = isSelected,
                                    onClick = { selectedProvider = provider },
                                    colors = RadioButtonDefaults.colors(selectedColor = PrimaryPurple)
                                )
                                Icon(
                                    imageVector = iconForProvider(provider.id),
                                    contentDescription = null,
                                    tint = PrimaryPurple,
                                    modifier = Modifier.size(20.dp)
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = provider.displayName,
                                        style = MaterialTheme.typography.bodyMedium.copy(
                                            fontWeight = FontWeight.SemiBold,
                                            color = TextPrimary
                                        )
                                    )
                                    Text(
                                        text = provider.description,
                                        style = MaterialTheme.typography.labelSmall.copy(color = TextSecondary),
                                        maxLines = 2
                                    )
                                }
                            }
                        }

                        OutlinedTextField(
                            value = nickname,
                            onValueChange = { nickname = it },
                            label = { Text("Account Nickname (e.g. Home NAS)") },
                            singleLine = true,
                            colors = cloudFieldColors(),
                            modifier = Modifier.fillMaxWidth().testTag("cloud_nickname_input")
                        )
                    }

                    // Dynamic provider-specific credential fields
                    when (activeProviderId) {
                        WebDavCloudProvider.PROVIDER_ID -> {
                            OutlinedTextField(
                                value = davServerUrl,
                                onValueChange = { davServerUrl = it },
                                label = { Text("Server URL (https://...)") },
                                placeholder = { Text("https://cloud.example.com/remote.php/dav/files/user") },
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                                colors = cloudFieldColors(),
                                modifier = Modifier.fillMaxWidth().testTag("cloud_webdav_url_input")
                            )
                            OutlinedTextField(
                                value = davUsername,
                                onValueChange = { davUsername = it },
                                label = { Text("Username") },
                                singleLine = true,
                                colors = cloudFieldColors(),
                                modifier = Modifier.fillMaxWidth().testTag("cloud_webdav_username_input")
                            )
                            MaskedSecretField(
                                value = davPassword,
                                onValueChange = { davPassword = it },
                                label = if (isEditing) "New Password (leave blank to keep current)" else "Password / App Password",
                                testTag = "cloud_webdav_password_input"
                            )
                            SelfSignedTlsToggle(
                                checked = davAllowSelfSigned,
                                onCheckedChange = { davAllowSelfSigned = it }
                            )
                        }

                        S3CompatibleCloudProvider.PROVIDER_ID -> {
                            OutlinedTextField(
                                value = s3Endpoint,
                                onValueChange = { s3Endpoint = it },
                                label = { Text("Endpoint URL") },
                                placeholder = { Text("https://s3.us-east-1.amazonaws.com") },
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                                colors = cloudFieldColors(),
                                modifier = Modifier.fillMaxWidth().testTag("cloud_s3_endpoint_input")
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                OutlinedTextField(
                                    value = s3Region,
                                    onValueChange = { s3Region = it },
                                    label = { Text("Region") },
                                    placeholder = { Text("us-east-1 / auto") },
                                    singleLine = true,
                                    colors = cloudFieldColors(),
                                    modifier = Modifier.weight(1f).testTag("cloud_s3_region_input")
                                )
                                OutlinedTextField(
                                    value = s3Bucket,
                                    onValueChange = { s3Bucket = it },
                                    label = { Text("Bucket") },
                                    singleLine = true,
                                    colors = cloudFieldColors(),
                                    modifier = Modifier.weight(1.2f).testTag("cloud_s3_bucket_input")
                                )
                            }
                            OutlinedTextField(
                                value = s3AccessKey,
                                onValueChange = { s3AccessKey = it },
                                label = { Text("Access Key ID") },
                                singleLine = true,
                                colors = cloudFieldColors(),
                                modifier = Modifier.fillMaxWidth().testTag("cloud_s3_access_key_input")
                            )
                            MaskedSecretField(
                                value = s3SecretKey,
                                onValueChange = { s3SecretKey = it },
                                label = if (isEditing) "New Secret Key (leave blank to keep current)" else "Secret Access Key",
                                testTag = "cloud_s3_secret_key_input"
                            )
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(SurfaceVariantDark)
                                    .clickable { s3PathStyle = !s3PathStyle }
                                    .padding(horizontal = 12.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = "Path-style addressing",
                                        style = MaterialTheme.typography.bodyMedium.copy(
                                            color = TextPrimary,
                                            fontWeight = FontWeight.Medium
                                        )
                                    )
                                    Text(
                                        text = "Recommended for MinIO & self-hosted S3",
                                        style = MaterialTheme.typography.labelSmall.copy(color = TextSecondary)
                                    )
                                }
                                Switch(
                                    checked = s3PathStyle,
                                    onCheckedChange = { s3PathStyle = it },
                                    colors = SwitchDefaults.colors(checkedThumbColor = Color.White, checkedTrackColor = PrimaryPurple)
                                )
                            }
                        }

                        SftpCloudProvider.PROVIDER_ID -> {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                OutlinedTextField(
                                    value = sftpHost,
                                    onValueChange = { sftpHost = it },
                                    label = { Text("Server Host / IP") },
                                    singleLine = true,
                                    colors = cloudFieldColors(),
                                    modifier = Modifier.weight(2f).testTag("cloud_sftp_host_input")
                                )
                                OutlinedTextField(
                                    value = sftpPort,
                                    onValueChange = { sftpPort = it.filter { ch -> ch.isDigit() } },
                                    label = { Text("Port") },
                                    singleLine = true,
                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                    colors = cloudFieldColors(),
                                    modifier = Modifier.weight(1f).testTag("cloud_sftp_port_input")
                                )
                            }
                            OutlinedTextField(
                                value = sftpUsername,
                                onValueChange = { sftpUsername = it },
                                label = { Text("SSH Username") },
                                singleLine = true,
                                colors = cloudFieldColors(),
                                modifier = Modifier.fillMaxWidth().testTag("cloud_sftp_username_input")
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                FilterChip(
                                    selected = !sftpUsePrivateKey,
                                    onClick = { sftpUsePrivateKey = false },
                                    label = { Text("Password") },
                                    colors = FilterChipDefaults.filterChipColors(
                                        selectedContainerColor = PrimaryPurple,
                                        selectedLabelColor = Color.White
                                    )
                                )
                                FilterChip(
                                    selected = sftpUsePrivateKey,
                                    onClick = { sftpUsePrivateKey = true },
                                    label = { Text("Private Key") },
                                    colors = FilterChipDefaults.filterChipColors(
                                        selectedContainerColor = PrimaryPurple,
                                        selectedLabelColor = Color.White
                                    )
                                )
                            }
                            if (!sftpUsePrivateKey) {
                                MaskedSecretField(
                                    value = sftpPassword,
                                    onValueChange = { sftpPassword = it },
                                    label = if (isEditing) "New SSH Password (optional)" else "SSH Password",
                                    testTag = "cloud_sftp_password_input"
                                )
                            } else {
                                OutlinedTextField(
                                    value = sftpPrivateKey,
                                    onValueChange = { sftpPrivateKey = it },
                                    label = { Text(if (isEditing) "New Private Key (optional)" else "SSH Private Key (PEM / OpenSSH)") },
                                    placeholder = { Text("-----BEGIN OPENSSH PRIVATE KEY-----") },
                                    minLines = 3,
                                    maxLines = 5,
                                    colors = cloudFieldColors(),
                                    modifier = Modifier.fillMaxWidth().testTag("cloud_sftp_key_input")
                                )
                                MaskedSecretField(
                                    value = sftpPassphrase,
                                    onValueChange = { sftpPassphrase = it },
                                    label = "Key Passphrase (if encrypted)",
                                    testTag = "cloud_sftp_passphrase_input"
                                )
                            }
                            Card(
                                colors = CardDefaults.cardColors(containerColor = Color(0xFF1B2446)),
                                shape = RoundedCornerShape(10.dp)
                            ) {
                                Row(
                                    modifier = Modifier.padding(10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.Security,
                                        contentDescription = null,
                                        tint = AccentCyan,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Text(
                                        text = "TOFU verification: Server host key fingerprint is trusted on first connect and verified on every future session.",
                                        style = MaterialTheme.typography.labelSmall.copy(color = TextSecondary)
                                    )
                                }
                            }
                        }

                        FtpsCloudProvider.PROVIDER_ID -> {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                FilterChip(
                                    selected = !ftpsImplicitMode,
                                    onClick = {
                                        ftpsImplicitMode = false
                                        if (ftpsPort == "990") ftpsPort = "21"
                                    },
                                    label = { Text("Explicit TLS (21)") },
                                    colors = FilterChipDefaults.filterChipColors(
                                        selectedContainerColor = PrimaryPurple,
                                        selectedLabelColor = Color.White
                                    )
                                )
                                FilterChip(
                                    selected = ftpsImplicitMode,
                                    onClick = {
                                        ftpsImplicitMode = true
                                        if (ftpsPort == "21") ftpsPort = "990"
                                    },
                                    label = { Text("Implicit TLS (990)") },
                                    colors = FilterChipDefaults.filterChipColors(
                                        selectedContainerColor = PrimaryPurple,
                                        selectedLabelColor = Color.White
                                    )
                                )
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                OutlinedTextField(
                                    value = ftpsHost,
                                    onValueChange = { ftpsHost = it },
                                    label = { Text("FTPS Host / IP") },
                                    singleLine = true,
                                    colors = cloudFieldColors(),
                                    modifier = Modifier.weight(2f).testTag("cloud_ftps_host_input")
                                )
                                OutlinedTextField(
                                    value = ftpsPort,
                                    onValueChange = { ftpsPort = it.filter { ch -> ch.isDigit() } },
                                    label = { Text("Port") },
                                    singleLine = true,
                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                    colors = cloudFieldColors(),
                                    modifier = Modifier.weight(1f).testTag("cloud_ftps_port_input")
                                )
                            }
                            OutlinedTextField(
                                value = ftpsUsername,
                                onValueChange = { ftpsUsername = it },
                                label = { Text("Username") },
                                singleLine = true,
                                colors = cloudFieldColors(),
                                modifier = Modifier.fillMaxWidth().testTag("cloud_ftps_username_input")
                            )
                            MaskedSecretField(
                                value = ftpsPassword,
                                onValueChange = { ftpsPassword = it },
                                label = if (isEditing) "New Password (optional)" else "Password",
                                testTag = "cloud_ftps_password_input"
                            )
                            SelfSignedTlsToggle(
                                checked = ftpsAllowSelfSigned,
                                onCheckedChange = { ftpsAllowSelfSigned = it }
                            )
                        }

                        else -> {
                            MaskedSecretField(
                                value = sandboxSecret,
                                onValueChange = { sandboxSecret = it },
                                label = "Test Credential (Optional)",
                                testTag = "cloud_secret_input"
                            )
                        }
                    }

                    OutlinedTextField(
                        value = remoteBasePath,
                        onValueChange = { remoteBasePath = it },
                        label = { Text("Remote Base Folder") },
                        singleLine = true,
                        colors = cloudFieldColors(),
                        modifier = Modifier.fillMaxWidth().testTag("cloud_remote_path_input")
                    )
                }
            }
        },
        confirmButton = {
            if (providers.isNotEmpty()) {
                Button(
                    onClick = {
                        val chosen = selectedProvider ?: return@Button
                        val creds = when (chosen.id) {
                            WebDavCloudProvider.PROVIDER_ID -> buildMap {
                                put(WebDavCloudProvider.KEY_SERVER_URL, davServerUrl.trim())
                                put(WebDavCloudProvider.KEY_USERNAME, davUsername.trim())
                                put(WebDavCloudProvider.KEY_PASSWORD, davPassword)
                                put(WebDavCloudProvider.KEY_ALLOW_SELF_SIGNED, davAllowSelfSigned.toString())
                            }
                            S3CompatibleCloudProvider.PROVIDER_ID -> buildMap {
                                put(S3CompatibleCloudProvider.KEY_ENDPOINT, s3Endpoint.trim())
                                put(S3CompatibleCloudProvider.KEY_REGION, s3Region.trim())
                                put(S3CompatibleCloudProvider.KEY_BUCKET, s3Bucket.trim())
                                put(S3CompatibleCloudProvider.KEY_ACCESS_KEY, s3AccessKey.trim())
                                put(S3CompatibleCloudProvider.KEY_SECRET_KEY, s3SecretKey)
                                put(S3CompatibleCloudProvider.KEY_PATH_STYLE, s3PathStyle.toString())
                            }
                            SftpCloudProvider.PROVIDER_ID -> buildMap {
                                put(SftpCloudProvider.KEY_HOST, sftpHost.trim())
                                put(SftpCloudProvider.KEY_PORT, sftpPort.ifBlank { "22" })
                                put(SftpCloudProvider.KEY_USERNAME, sftpUsername.trim())
                                if (sftpUsePrivateKey) {
                                    put(SftpCloudProvider.KEY_PRIVATE_KEY, sftpPrivateKey.trim())
                                    put(SftpCloudProvider.KEY_PASSPHRASE, sftpPassphrase)
                                    put(SftpCloudProvider.KEY_PASSWORD, "")
                                } else {
                                    put(SftpCloudProvider.KEY_PASSWORD, sftpPassword)
                                    put(SftpCloudProvider.KEY_PRIVATE_KEY, "")
                                    put(SftpCloudProvider.KEY_PASSPHRASE, "")
                                }
                            }
                            FtpsCloudProvider.PROVIDER_ID -> buildMap {
                                put(FtpsCloudProvider.KEY_HOST, ftpsHost.trim())
                                put(FtpsCloudProvider.KEY_PORT, ftpsPort.ifBlank { if (ftpsImplicitMode) "990" else "21" })
                                put(FtpsCloudProvider.KEY_USERNAME, ftpsUsername.trim())
                                put(FtpsCloudProvider.KEY_PASSWORD, ftpsPassword)
                                put(FtpsCloudProvider.KEY_FTPS_MODE, if (ftpsImplicitMode) "implicit" else "explicit")
                                put(FtpsCloudProvider.KEY_ALLOW_SELF_SIGNED, ftpsAllowSelfSigned.toString())
                            }
                            else -> if (sandboxSecret.isNotBlank()) mapOf("token" to sandboxSecret) else emptyMap()
                        }
                        onConfirm(chosen.id, nickname, remoteBasePath, creds)
                    },
                    enabled = isFormValid,
                    colors = ButtonDefaults.buttonColors(containerColor = PrimaryPurple),
                    modifier = Modifier.testTag("cloud_dialog_confirm_button")
                ) {
                    Text(confirmLabel, color = Color.White)
                }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(if (providers.isEmpty()) "Close" else "Cancel", color = TextSecondary)
            }
        },
        containerColor = SurfaceDark
    )
}

@Composable
private fun MaskedSecretField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    testTag: String
) {
    var visible by remember { mutableStateOf(false) }
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        label = { Text(label) },
        singleLine = true,
        visualTransformation = if (visible) VisualTransformation.None else PasswordVisualTransformation(),
        leadingIcon = {
            Icon(Icons.Filled.Key, contentDescription = null, tint = PrimaryPurple)
        },
        trailingIcon = {
            IconButton(onClick = { visible = !visible }) {
                Icon(
                    imageVector = if (visible) Icons.Filled.VisibilityOff else Icons.Filled.Visibility,
                    contentDescription = if (visible) "Hide secret" else "Show secret",
                    tint = TextSecondary
                )
            }
        },
        colors = cloudFieldColors(),
        modifier = Modifier.fillMaxWidth().testTag(testTag)
    )
}

@Composable
private fun SelfSignedTlsToggle(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(10.dp))
                .background(SurfaceVariantDark)
                .clickable { onCheckedChange(!checked) }
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Allow self-signed certificate",
                    style = MaterialTheme.typography.bodyMedium.copy(
                        color = TextPrimary,
                        fontWeight = FontWeight.Medium
                    )
                )
                Text(
                    text = "Off by default (strict TLS validation)",
                    style = MaterialTheme.typography.labelSmall.copy(color = TextSecondary)
                )
            }
            Switch(
                checked = checked,
                onCheckedChange = onCheckedChange,
                modifier = Modifier.testTag("cloud_allow_self_signed_switch"),
                colors = SwitchDefaults.colors(
                    checkedThumbColor = Color.White,
                    checkedTrackColor = AccentOrange
                )
            )
        }
        AnimatedVisibility(visible = checked) {
            Card(
                colors = CardDefaults.cardColors(containerColor = Color(0xFF3A221A)),
                border = BorderStroke(1.dp, AccentOrange.copy(alpha = 0.6f)),
                shape = RoundedCornerShape(10.dp)
            ) {
                Row(
                    modifier = Modifier.padding(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Filled.WarningAmber,
                        contentDescription = "TLS warning",
                        tint = AccentOrange,
                        modifier = Modifier.size(18.dp)
                    )
                    Text(
                        text = "Unsafe for public networks: TLS certificate and hostname verification are disabled for this account only. Only enable for trusted self-hosted NAS servers.",
                        style = MaterialTheme.typography.labelSmall.copy(color = Color(0xFFFFD8C7))
                    )
                }
            }
        }
    }
}

@Composable
private fun cloudFieldColors() = OutlinedTextFieldDefaults.colors(
    focusedBorderColor = PrimaryPurple,
    unfocusedBorderColor = OutlineColor,
    focusedTextColor = TextPrimary,
    unfocusedTextColor = TextPrimary
)

private fun isSecretKey(key: String): Boolean {
    return key == WebDavCloudProvider.KEY_PASSWORD ||
        key == S3CompatibleCloudProvider.KEY_SECRET_KEY ||
        key == SftpCloudProvider.KEY_PASSWORD ||
        key == SftpCloudProvider.KEY_PRIVATE_KEY ||
        key == SftpCloudProvider.KEY_PASSPHRASE ||
        key == FtpsCloudProvider.KEY_PASSWORD
}

private fun iconForProvider(providerId: String): ImageVector {
    return when (providerId) {
        WebDavCloudProvider.PROVIDER_ID -> Icons.Filled.Cloud
        S3CompatibleCloudProvider.PROVIDER_ID -> Icons.Filled.Storage
        SftpCloudProvider.PROVIDER_ID -> Icons.Filled.Terminal
        FtpsCloudProvider.PROVIDER_ID -> Icons.Filled.Lock
        FakeCloudProvider.PROVIDER_ID -> Icons.Filled.Science
        else -> Icons.Filled.CloudQueue
    }
}

private fun formatCloudBytes(bytes: Long): String {
    if (bytes <= 0L) return "0 B"
    val df = DecimalFormat("#.#")
    return when {
        bytes >= 1024L * 1024L * 1024L -> "${df.format(bytes.toDouble() / (1024L * 1024L * 1024L))} GB"
        bytes >= 1024L * 1024L -> "${df.format(bytes.toDouble() / (1024L * 1024L))} MB"
        bytes >= 1024L -> "${df.format(bytes.toDouble() / 1024L)} KB"
        else -> "$bytes B"
    }
}
