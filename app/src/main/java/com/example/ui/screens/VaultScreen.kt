package com.example.ui.screens

import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.material.icons.filled.CloudUpload
import androidx.compose.material.icons.filled.DeleteForever
import androidx.compose.material.icons.filled.EnhancedEncryption
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material.icons.filled.Pin
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.crypto.EncryptionScheme
import com.example.data.local.AppPreferences
import com.example.data.model.LocalFileItem
import com.example.ui.FileManagerViewModel
import com.example.ui.components.EncryptToVaultDialog
import com.example.ui.components.PassphrasePromptDialog
import com.example.ui.components.VaultPinDialog
import com.example.ui.components.formatByteSize
import com.example.ui.theme.AccentVault

@Composable
fun VaultScreen(
    viewModel: FileManagerViewModel,
    vaultItems: List<LocalFileItem>,
    prefs: AppPreferences,
    vaultUnlocked: Boolean,
    onShowMessage: (String) -> Unit
) {
    val context = LocalContext.current
    val isLocked = prefs.hasVaultPin && !vaultUnlocked

    var showPinUnlockDialog by remember { mutableStateOf(false) }
    var showSetPinDialog by remember { mutableStateOf(false) }
    var pendingEncryptUri by remember { mutableStateOf<android.net.Uri?>(null) }
    var pendingDecryptTarget by remember { mutableStateOf<Pair<LocalFileItem, Boolean>?>(null) } // Boolean = previewOnly

    val pickForVaultLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) pendingEncryptUri = uri
    }

    if (isLocked) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(24.dp),
            contentAlignment = Alignment.Center
        ) {
            Card(
                shape = RoundedCornerShape(28.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                elevation = CardDefaults.cardElevation(defaultElevation = 3.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(28.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Box(
                        modifier = Modifier
                            .size(72.dp)
                            .clip(RoundedCornerShape(22.dp))
                            .background(MaterialTheme.colorScheme.tertiaryContainer),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Lock,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onTertiaryContainer,
                            modifier = Modifier.size(34.dp)
                        )
                    }
                    Spacer(modifier = Modifier.height(16.dp))
                    Text(
                        text = stringResource(R.string.vault_locked_title),
                        style = MaterialTheme.typography.headlineSmall
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = stringResource(R.string.vault_locked_subtitle),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(modifier = Modifier.height(22.dp))
                    Button(
                        onClick = { showPinUnlockDialog = true },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(50.dp)
                            .testTag("unlock_vault_button")
                    ) {
                        Icon(Icons.Filled.Pin, contentDescription = null)
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Enter Vault PIN")
                    }
                }
            }
        }
    } else {
        Box(modifier = Modifier.fillMaxSize()) {
            LazyColumn(
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 96.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.fillMaxSize()
            ) {
                item {
                    Card(
                        shape = RoundedCornerShape(24.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(
                                    Brush.linearGradient(
                                        listOf(
                                            MaterialTheme.colorScheme.tertiaryContainer,
                                            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.7f)
                                        )
                                    )
                                )
                                .padding(20.dp)
                        ) {
                            Column {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Icon(
                                        imageVector = Icons.Filled.Shield,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.onTertiaryContainer,
                                        modifier = Modifier.size(26.dp)
                                    )
                                    Spacer(modifier = Modifier.width(10.dp))
                                    Text(
                                        text = "AES-256-GCM Secure Vault",
                                        style = MaterialTheme.typography.titleLarge,
                                        color = MaterialTheme.colorScheme.onTertiaryContainer
                                    )
                                }
                                Spacer(modifier = Modifier.height(8.dp))
                                Text(
                                    text = "${vaultItems.size} encrypted file(s) protected with Hardware Keystore & PBKDF2-HMAC-SHA256.",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onTertiaryContainer.copy(alpha = 0.85f)
                                )
                                Spacer(modifier = Modifier.height(14.dp))
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    if (prefs.hasVaultPin) {
                                        Button(onClick = { viewModel.lockVault() }) {
                                            Icon(Icons.Filled.Lock, contentDescription = null, modifier = Modifier.size(16.dp))
                                            Spacer(modifier = Modifier.width(6.dp))
                                            Text("Lock Now")
                                        }
                                        OutlinedButton(onClick = { viewModel.removeVaultPin() }) {
                                            Text("Remove PIN")
                                        }
                                    } else {
                                        Button(onClick = { showSetPinDialog = true }) {
                                            Icon(Icons.Filled.Pin, contentDescription = null, modifier = Modifier.size(16.dp))
                                            Spacer(modifier = Modifier.width(6.dp))
                                            Text("Set Vault PIN")
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                if (vaultItems.isEmpty()) {
                    item {
                        Surface(
                            color = MaterialTheme.colorScheme.surface,
                            shape = RoundedCornerShape(20.dp),
                            tonalElevation = 1.dp,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier.padding(24.dp),
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.EnhancedEncryption,
                                    contentDescription = null,
                                    tint = AccentVault,
                                    modifier = Modifier.size(44.dp)
                                )
                                Spacer(modifier = Modifier.height(12.dp))
                                Text("Your Vault is Empty", style = MaterialTheme.typography.titleMedium)
                                Spacer(modifier = Modifier.height(6.dp))
                                Text(
                                    text = "Tap the + button below to import and encrypt any document or photo, or encrypt files from your Workspace.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                } else {
                    items(vaultItems, key = { it.absolutePath }) { item ->
                        val scheme = remember(item.absolutePath, item.lastModifiedMs) {
                            viewModel.getEncryptionScheme(item)
                        }
                        VaultFileCard(
                            item = item,
                            scheme = scheme,
                            onPreview = {
                                if (scheme == EncryptionScheme.PASSPHRASE_PBKDF2) {
                                    pendingDecryptTarget = item to true
                                } else {
                                    viewModel.previewDecryptedVaultItem(item, null)
                                }
                            },
                            onDecrypt = {
                                if (scheme == EncryptionScheme.PASSPHRASE_PBKDF2) {
                                    pendingDecryptTarget = item to false
                                } else {
                                    viewModel.decryptVaultItem(item, null)
                                }
                            },
                            onSyncCloud = { viewModel.syncItemToCloud(item) },
                            onShare = {
                                runCatching {
                                    context.startActivity(Intent.createChooser(viewModel.buildShareIntent(item), "Share Encrypted File"))
                                }.onFailure { onShowMessage("Unable to share file") }
                            },
                            onDelete = { viewModel.deletePermanently(item) }
                        )
                    }
                }
            }

            FloatingActionButton(
                onClick = { pickForVaultLauncher.launch(arrayOf("*/*")) },
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(16.dp)
                    .testTag("vault_encrypt_fab")
            ) {
                Icon(Icons.Filled.EnhancedEncryption, contentDescription = "Encrypt file into Vault")
            }
        }
    }

    if (showPinUnlockDialog) {
        VaultPinDialog(
            title = "Unlock Encryption Vault",
            subtitle = "Enter your PIN to access encrypted vault files.",
            confirmLabel = "Unlock",
            onDismiss = { showPinUnlockDialog = false },
            onConfirm = { pin ->
                if (viewModel.unlockVault(pin)) {
                    showPinUnlockDialog = false
                }
            }
        )
    }

    if (showSetPinDialog) {
        VaultPinDialog(
            title = "Set Vault PIN",
            subtitle = "Choose a PIN (4+ digits) to lock your AES-256-GCM vault.",
            confirmLabel = "Save PIN",
            onDismiss = { showSetPinDialog = false },
            onConfirm = { pin ->
                showSetPinDialog = false
                viewModel.setVaultPin(pin)
            }
        )
    }

    pendingEncryptUri?.let { uri ->
        EncryptToVaultDialog(
            itemCount = 1,
            onDismiss = { pendingEncryptUri = null },
            onConfirm = { passphrase, _ ->
                pendingEncryptUri = null
                viewModel.encryptUriDirectlyToVault(uri, passphrase)
            }
        )
    }

    pendingDecryptTarget?.let { (item, previewOnly) ->
        PassphrasePromptDialog(
            title = if (previewOnly) "Unlock Preview" else "Decrypt '${item.name}'",
            subtitle = "Enter the PBKDF2 passphrase used to encrypt this file.",
            confirmLabel = if (previewOnly) "Preview" else "Decrypt",
            onDismiss = { pendingDecryptTarget = null },
            onConfirm = { pass ->
                pendingDecryptTarget = null
                if (previewOnly) {
                    viewModel.previewDecryptedVaultItem(item, pass)
                } else {
                    viewModel.decryptVaultItem(item, pass)
                }
            }
        )
    }
}

@Composable
private fun VaultFileCard(
    item: LocalFileItem,
    scheme: EncryptionScheme,
    onPreview: () -> Unit,
    onDecrypt: () -> Unit,
    onSyncCloud: () -> Unit,
    onShare: () -> Unit,
    onDelete: () -> Unit
) {
    Card(
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp)
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(44.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(AccentVault.copy(alpha = 0.14f)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(Icons.Filled.Lock, contentDescription = null, tint = AccentVault)
                }
                Spacer(modifier = Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(item.name, style = MaterialTheme.typography.titleMedium)
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Surface(
                            color = MaterialTheme.colorScheme.secondaryContainer,
                            shape = RoundedCornerShape(8.dp)
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(Icons.Filled.Key, contentDescription = null, modifier = Modifier.size(12.dp))
                                Spacer(modifier = Modifier.width(4.dp))
                                Text(
                                    text = if (scheme == EncryptionScheme.PASSPHRASE_PBKDF2) "Passphrase" else "Keystore",
                                    style = MaterialTheme.typography.labelSmall
                                )
                            }
                        }
                        Text(
                            text = formatByteSize(item.sizeBytes),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
            Spacer(modifier = Modifier.height(10.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    TextButton(onClick = onPreview) {
                        Icon(Icons.Filled.Visibility, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Preview")
                    }
                    TextButton(onClick = onDecrypt) {
                        Icon(Icons.Filled.LockOpen, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Decrypt")
                    }
                }
                Row {
                    IconButton(onClick = onSyncCloud) {
                        Icon(Icons.Filled.CloudUpload, contentDescription = "Sync encrypted file to cloud")
                    }
                    IconButton(onClick = onDelete) {
                        Icon(Icons.Filled.DeleteForever, contentDescription = "Delete from vault", tint = MaterialTheme.colorScheme.error)
                    }
                }
            }
        }
    }
}
