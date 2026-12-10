package com.example.ui.screens

import android.widget.Toast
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.NetworkCheck
import androidx.compose.material.icons.filled.Science
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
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
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavController
import com.example.cloud.CloudAccountUiStatus
import com.example.cloud.CloudAuthType
import com.example.cloud.CloudProviderDescriptor
import com.example.cloud.CloudProviderRegistry
import com.example.cloud.FakeCloudProvider
import com.example.data.entity.CloudAccount
import com.example.data.entity.defaultCloudRemoteBasePath
import com.example.ui.components.GradientButton
import com.example.ui.components.SectionHeader
import com.example.ui.theme.AccentCyan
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
    var renameTarget by remember { mutableStateOf<CloudAccount?>(null) }
    var deleteTarget by remember { mutableStateOf<CloudAccount?>(null) }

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
                                    text = "Add a cloud storage account to enable encrypted off-device backup targets and quota monitoring.",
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
            AddCloudAccountDialog(
                providers = availableProviders,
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
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = PrimaryPurple,
                            unfocusedBorderColor = OutlineColor,
                            focusedTextColor = TextPrimary,
                            unfocusedTextColor = TextPrimary
                        ),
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
            // Header row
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
                        maxLines = 2,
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
private fun AddCloudAccountDialog(
    providers: List<CloudProviderDescriptor>,
    onDismiss: () -> Unit,
    onConfirm: (providerId: String, nickname: String, remoteBasePath: String, credentials: Map<String, String>) -> Unit
) {
    var selectedProvider by remember(providers) { mutableStateOf(providers.firstOrNull()) }
    var nickname by remember { mutableStateOf("") }
    var remoteBasePath by remember { mutableStateOf(defaultCloudRemoteBasePath()) }
    var secretInput by remember { mutableStateOf("") }
    var showSecret by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                text = "Add Cloud Account",
                color = TextPrimary,
                fontWeight = FontWeight.Bold
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (providers.isEmpty()) {
                    Text(
                        text = "No cloud storage providers are registered in this release build yet. Providers will appear here automatically once configured.",
                        style = MaterialTheme.typography.bodySmall.copy(color = TextSecondary)
                    )
                } else {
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
                                    text = "${if (provider.authType == CloudAuthType.OAUTH) "OAuth 2.0" else "Credentials"} • ${provider.description}",
                                    style = MaterialTheme.typography.labelSmall.copy(color = TextSecondary),
                                    maxLines = 2
                                )
                            }
                        }
                    }

                    OutlinedTextField(
                        value = nickname,
                        onValueChange = { nickname = it },
                        label = { Text("Account Nickname (e.g. Personal Cloud)") },
                        singleLine = true,
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = PrimaryPurple,
                            unfocusedBorderColor = OutlineColor,
                            focusedTextColor = TextPrimary,
                            unfocusedTextColor = TextPrimary
                        ),
                        modifier = Modifier.fillMaxWidth().testTag("cloud_nickname_input")
                    )

                    OutlinedTextField(
                        value = remoteBasePath,
                        onValueChange = { remoteBasePath = it },
                        label = { Text("Remote Base Folder") },
                        singleLine = true,
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = PrimaryPurple,
                            unfocusedBorderColor = OutlineColor,
                            focusedTextColor = TextPrimary,
                            unfocusedTextColor = TextPrimary
                        ),
                        modifier = Modifier.fillMaxWidth().testTag("cloud_remote_path_input")
                    )

                    OutlinedTextField(
                        value = secretInput,
                        onValueChange = { secretInput = it },
                        label = {
                            Text(
                                if (selectedProvider?.authType == CloudAuthType.OAUTH)
                                    "Access Token / Key (Optional)"
                                else
                                    "Secret / API Credential (Keystore-Encrypted)"
                            )
                        },
                        singleLine = true,
                        visualTransformation = if (showSecret) VisualTransformation.None else PasswordVisualTransformation(),
                        leadingIcon = {
                            Icon(Icons.Filled.Key, contentDescription = null, tint = PrimaryPurple)
                        },
                        trailingIcon = {
                            IconButton(onClick = { showSecret = !showSecret }) {
                                Icon(
                                    imageVector = if (showSecret) Icons.Filled.VisibilityOff else Icons.Filled.Visibility,
                                    contentDescription = if (showSecret) "Hide secret" else "Show secret",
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
                        modifier = Modifier.fillMaxWidth().testTag("cloud_secret_input")
                    )
                }
            }
        },
        confirmButton = {
            if (providers.isNotEmpty()) {
                Button(
                    onClick = {
                        val chosen = selectedProvider ?: return@Button
                        val creds = if (secretInput.isNotBlank()) {
                            mapOf("token" to secretInput)
                        } else emptyMap()
                        onConfirm(chosen.id, nickname, remoteBasePath, creds)
                    },
                    enabled = selectedProvider != null && nickname.isNotBlank(),
                    colors = ButtonDefaults.buttonColors(containerColor = PrimaryPurple)
                ) {
                    Text("Connect", color = Color.White)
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

private fun iconForProvider(providerId: String): ImageVector {
    return when (providerId) {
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
