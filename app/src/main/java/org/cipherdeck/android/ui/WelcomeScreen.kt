package org.cipherdeck.android.ui

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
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
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.CloudSync
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.FileOpen
import androidx.compose.material.icons.filled.Fingerprint
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material.icons.filled.UploadFile
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.fragment.app.FragmentActivity
import org.cipherdeck.android.core.PasswordGen
import org.cipherdeck.android.core.VaultCrypto
import org.cipherdeck.android.sync.VaultMeta
import org.cipherdeck.android.util.BiometricStore

@Composable
fun WelcomeScreen(vm: VaultViewModel) {
    val context = LocalContext.current
    val knownVaults by vm.knownVaults.collectAsState()
    val busy by vm.busy.collectAsState()
    val error by vm.error.collectAsState()
    val snackbar = remember { SnackbarHostState() }

    var selectedVault by remember { mutableStateOf<KnownVault?>(null) }
    var showCreateDialog by remember { mutableStateOf(false) }
    var showKdbxDialog by remember { mutableStateOf(false) }
    var showServerSyncDialog by remember { mutableStateOf(false) }
    var kdbxUri by remember { mutableStateOf<Uri?>(null) }

    LaunchedEffect(knownVaults) {
        if (selectedVault == null && knownVaults.isNotEmpty()) {
            val lastPath = vm.settings.get("vault.last_file")
            selectedVault = knownVaults.firstOrNull { it.file.absolutePath == lastPath } ?: knownVaults.first()
        }
    }

    LaunchedEffect(error) {
        error?.let {
            snackbar.showSnackbar(it)
            vm.clearError()
        }
    }

    val openCdeckLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            vm.importExternalCdeck(uri) { importedFile ->
                selectedVault = KnownVault(importedFile, importedFile.nameWithoutExtension, null)
            }
        }
    }

    val openKdbxLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            kdbxUri = uri
            showKdbxDialog = true
        }
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        snackbarHost = { CipherSnackbarHost(snackbar) },
    ) { pad ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(pad)
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(vertical = 18.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Spacer(Modifier.height(12.dp))
            Box(
                modifier = Modifier
                    .size(72.dp)
                    .clip(RoundedCornerShape(22.dp))
                    .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    Icons.Filled.Lock,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(36.dp),
                )
            }
            Spacer(Modifier.height(14.dp))
            Text("CipherDeck", style = MaterialTheme.typography.headlineSmall)
            Text(
                "Offline-first cascade-encrypted vault",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(18.dp))

            if (knownVaults.isNotEmpty()) {
                SettingsGroup("Your Vaults") {
                    knownVaults.forEachIndexed { idx, kv ->
                        if (idx > 0) SettingsDivider(70)
                        val isSelected = selectedVault?.file?.absolutePath == kv.file.absolutePath
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { selectedVault = kv }
                                .background(
                                    if (isSelected) MaterialTheme.colorScheme.primary.copy(alpha = 0.08f)
                                    else Color.Transparent,
                                )
                                .padding(horizontal = 16.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            SettingsIconTile(Icons.Filled.LockOpen, PastelTiles.blue)
                            Spacer(Modifier.width(14.dp))
                            Column(Modifier.weight(1f)) {
                                Text(kv.name, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                                val sub = buildString {
                                    append("${kv.file.length() / 1024} KiB")
                                    kv.header?.let { h ->
                                        append(" • ${h.kdf.mCostKib / 1024} MiB Argon2id")
                                        if (h.keyfileUsed) append(" • Keyfile")
                                    }
                                }
                                Text(sub, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            IconButton(onClick = {
                                if (selectedVault?.file == kv.file) selectedVault = null
                                vm.deleteKnownVault(kv.file)
                            }) {
                                Icon(Icons.Filled.DeleteOutline, contentDescription = "Remove", tint = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
            }

            AnimatedVisibility(
                visible = selectedVault != null,
                enter = expandVertically() + fadeIn(),
                exit = shrinkVertically() + fadeOut(),
            ) {
                selectedVault?.let { kv ->
                    UnlockVaultCard(
                        kv = kv,
                        busy = busy,
                        onUnlock = { pw, kf -> vm.unlockVault(kv.file, pw, kf) },
                        onBiometricUnlock = { kf ->
                            val act = context as? FragmentActivity ?: return@UnlockVaultCard
                            BiometricStore.unlockPassword(
                                activity = act,
                                vaultPath = kv.file.absolutePath,
                                onSuccess = { pw -> vm.unlockVault(kv.file, pw, kf) },
                                onError = { msg -> vm.clearError() },
                            )
                        },
                    )
                }
            }

            SettingsGroup(
                title = if (knownVaults.isEmpty()) "Choose How to Start" else "Sync & Local Vaults",
            ) {
                SettingsRow(
                    icon = Icons.Filled.CloudSync,
                    tileColor = PastelTiles.cyan,
                    title = "Sync to CipherDeck Sync Server",
                    subtitle = "Sign in to list & restore remote vaults, or sync new ones",
                    onClick = { showServerSyncDialog = true },
                )
                SettingsDivider(70)
                SettingsRow(
                    icon = Icons.Filled.Add,
                    tileColor = PastelTiles.green,
                    title = "Use Local .cdeck Files Only — Create Vault",
                    subtitle = "Argon2id + AES-256-GCM + XChaCha20-Poly1305",
                    onClick = { showCreateDialog = true },
                )
                SettingsDivider(70)
                SettingsRow(
                    icon = Icons.Filled.FileOpen,
                    tileColor = PastelTiles.purple,
                    title = "Open Local .cdeck File",
                    subtitle = "Import an existing CipherDeck vault from storage",
                    onClick = { openCdeckLauncher.launch(arrayOf("*/*")) },
                )
                SettingsDivider(70)
                SettingsRow(
                    icon = Icons.Filled.UploadFile,
                    tileColor = PastelTiles.orange,
                    title = "Import KeePass (.kdbx)",
                    subtitle = "Convert KDBX 3/4 database into a CipherDeck vault",
                    onClick = { openKdbxLauncher.launch(arrayOf("*/*")) },
                )
            }
        }
    }

    if (showCreateDialog) {
        CreateVaultDialog(
            busy = busy,
            onDismiss = { showCreateDialog = false },
            onCreate = { name, pw, kf, kdf ->
                vm.createVault(name, pw, kf, kdf) {
                    showCreateDialog = false
                }
            },
            onGenerateKeyfile = { uri, cb -> vm.generateRandomKeyfile(uri, cb) },
        )
    }

    if (showKdbxDialog && kdbxUri != null) {
        ImportKdbxDialog(
            busy = busy,
            onDismiss = { showKdbxDialog = false },
            onImport = { kdbxPw, kdbxKfUri, newPw, newKf ->
                vm.importKdbx(kdbxUri!!, kdbxPw, kdbxKfUri, newPw, newKf) {
                    showKdbxDialog = false
                }
            },
        )
    }

    if (showServerSyncDialog) {
        SyncServerSetupDialog(
            vm = vm,
            onDismiss = { showServerSyncDialog = false },
            onPulled = { importedFile ->
                showServerSyncDialog = false
                selectedVault = KnownVault(importedFile, importedFile.nameWithoutExtension, null)
            },
            onCreateNewSynced = {
                showServerSyncDialog = false
                showCreateDialog = true
            },
        )
    }
}

@Composable
private fun UnlockVaultCard(
    kv: KnownVault,
    busy: Boolean,
    onUnlock: (String, ByteArray?) -> Unit,
    onBiometricUnlock: (ByteArray?) -> Unit,
) {
    val context = LocalContext.current
    var password by remember(kv.file.absolutePath) { mutableStateOf("") }
    var showPassword by remember { mutableStateOf(false) }
    var keyfileBytes by remember(kv.file.absolutePath) { mutableStateOf<ByteArray?>(null) }
    var keyfileLabel by remember(kv.file.absolutePath) { mutableStateOf("") }

    val keyfilePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            keyfileBytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
            keyfileLabel = uri.lastPathSegment ?: "Selected keyfile"
        }
    }

    val hasBio = remember(kv.file.absolutePath) {
        BiometricStore.isAvailable(context) && BiometricStore.hasWrappedPassword(context, kv.file.absolutePath)
    }

    SettingsGroup("Unlock ${kv.name}") {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            OutlinedTextField(
                value = password,
                onValueChange = { password = it },
                label = { Text("Master Password") },
                singleLine = true,
                visualTransformation = if (showPassword) VisualTransformation.None else PasswordVisualTransformation(),
                trailingIcon = {
                    IconButton(onClick = { showPassword = !showPassword }) {
                        Icon(if (showPassword) Icons.Filled.VisibilityOff else Icons.Filled.Visibility, "Toggle password")
                    }
                },
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(14.dp),
            )

            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                OutlinedButton(
                    onClick = { keyfilePicker.launch(arrayOf("*/*")) },
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(12.dp),
                ) {
                    Icon(Icons.Filled.Key, null, Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(if (keyfileBytes != null) "Keyfile Ready" else "Add Keyfile (Optional)", maxLines = 1)
                }
                if (keyfileBytes != null) {
                    TextButton(onClick = { keyfileBytes = null; keyfileLabel = "" }) {
                        Text("Clear")
                    }
                }
            }
            if (keyfileLabel.isNotBlank()) {
                Text(
                    "Keyfile: $keyfileLabel",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Button(
                    onClick = { onUnlock(password, keyfileBytes) },
                    enabled = !busy && (password.isNotEmpty() || keyfileBytes != null),
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(14.dp),
                ) {
                    if (busy) {
                        CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp, color = MaterialTheme.colorScheme.onPrimary)
                        Spacer(Modifier.width(8.dp))
                    }
                    Text("Unlock Vault")
                }
                if (hasBio) {
                    OutlinedButton(
                        onClick = { onBiometricUnlock(keyfileBytes) },
                        enabled = !busy,
                        shape = RoundedCornerShape(14.dp),
                    ) {
                        Icon(Icons.Filled.Fingerprint, "Biometric Unlock")
                    }
                }
            }
        }
    }
}

@Composable
private fun CreateVaultDialog(
    busy: Boolean,
    onDismiss: () -> Unit,
    onCreate: (String, String, ByteArray?, VaultCrypto.KdfParams) -> Unit,
    onGenerateKeyfile: (Uri, (ByteArray) -> Unit) -> Unit,
) {
    val context = LocalContext.current
    var name by remember { mutableStateOf("Personal Vault") }
    var password by remember { mutableStateOf("") }
    var confirm by remember { mutableStateOf("") }
    var showPw by remember { mutableStateOf(false) }
    var keyfileBytes by remember { mutableStateOf<ByteArray?>(null) }
    var strongKdf by remember { mutableStateOf(true) }

    val pickKeyfile = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            keyfileBytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
        }
    }
    val createKeyfile = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        if (uri != null) {
            onGenerateKeyfile(uri) { keyfileBytes = it }
        }
    }

    val entropy = remember(password) { PasswordGen.estimateEntropyBits(password) }
    val strength = remember(entropy) { PasswordGen.strengthFromEntropy(entropy) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Create New Vault") },
        text = {
            Column(
                Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Vault Name") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = password,
                    onValueChange = { password = it },
                    label = { Text("Master Password") },
                    singleLine = true,
                    visualTransformation = if (showPw) VisualTransformation.None else PasswordVisualTransformation(),
                    trailingIcon = {
                        IconButton(onClick = { showPw = !showPw }) {
                            Icon(if (showPw) Icons.Filled.VisibilityOff else Icons.Filled.Visibility, null)
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                )
                if (password.isNotEmpty()) {
                    StrengthBadge(strength, entropy)
                }
                OutlinedTextField(
                    value = confirm,
                    onValueChange = { confirm = it },
                    label = { Text("Confirm Password") },
                    singleLine = true,
                    visualTransformation = if (showPw) VisualTransformation.None else PasswordVisualTransformation(),
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = strongKdf,
                        onClick = { strongKdf = true },
                        label = { Text("Strong (128 MiB)") },
                    )
                    FilterChip(
                        selected = !strongKdf,
                        onClick = { strongKdf = false },
                        label = { Text("Balanced (64 MiB)") },
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = { pickKeyfile.launch(arrayOf("*/*")) },
                        modifier = Modifier.weight(1f),
                    ) { Text(if (keyfileBytes != null) "Keyfile Set" else "Pick Keyfile") }
                    OutlinedButton(
                        onClick = { createKeyfile.launch("cipherdeck.key") },
                        modifier = Modifier.weight(1f),
                    ) { Text("Generate Keyfile") }
                }
            }
        },
        confirmButton = {
            Button(
                enabled = !busy && password.isNotEmpty() && password == confirm,
                onClick = {
                    val kdf = if (strongKdf) VaultCrypto.KdfParams.strong() else VaultCrypto.KdfParams.balanced()
                    onCreate(name, password, keyfileBytes, kdf)
                },
            ) { Text("Create") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        },
    )
}

@Composable
private fun SyncServerSetupDialog(
    vm: VaultViewModel,
    onDismiss: () -> Unit,
    onPulled: (java.io.File) -> Unit,
    onCreateNewSynced: () -> Unit,
) {
    val settingsState by vm.settings.state.collectAsState()
    val syncBusy by vm.syncBusy.collectAsState()

    var serverUrl by remember { mutableStateOf(settingsState["sync.server_url"] ?: "") }
    var username by remember { mutableStateOf(settingsState["sync.username"] ?: "") }
    var syncPassword by remember { mutableStateOf("") }
    var authToken by remember { mutableStateOf(settingsState["sync.auth_token"] ?: "") }
    var showPw by remember { mutableStateOf(false) }
    var statusMsg by remember { mutableStateOf<String?>(null) }
    var remoteVaults by remember { mutableStateOf<List<VaultMeta>?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("CipherDeck Sync Server") },
        text = {
            Column(
                Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                OutlinedTextField(
                    value = serverUrl,
                    onValueChange = { serverUrl = it },
                    label = { Text("Server URL") },
                    placeholder = { Text("https://vault.example.com") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = username,
                    onValueChange = { username = it },
                    label = { Text("Username") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = syncPassword,
                    onValueChange = { syncPassword = it },
                    label = { Text("Sync Password") },
                    singleLine = true,
                    visualTransformation = if (showPw) VisualTransformation.None else PasswordVisualTransformation(),
                    trailingIcon = {
                        IconButton(onClick = { showPw = !showPw }) {
                            Icon(if (showPw) Icons.Filled.VisibilityOff else Icons.Filled.Visibility, null)
                        }
                    },
                    supportingText = {
                        Text("Use a dedicated Sync Password separate from your Vault Master Password.")
                    },
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        enabled = !syncBusy && serverUrl.isNotBlank() && username.isNotBlank() && syncPassword.isNotBlank(),
                        onClick = {
                            statusMsg = null
                            vm.loginToSyncServer(serverUrl, username, syncPassword) { res ->
                                res.onSuccess { login ->
                                    authToken = login.token
                                    username = login.username
                                    syncPassword = ""
                                    statusMsg = "Signed in as ${login.username}. Loading vaults..."
                                    vm.listRemoteVaults(serverUrl, login.token) { listRes ->
                                        listRes.onSuccess { list ->
                                            remoteVaults = list
                                            statusMsg = if (list.isEmpty()) "Signed in. No remote vaults yet." else "Found ${list.size} remote vault(s)."
                                        }.onFailure { err ->
                                            statusMsg = err.message ?: "Failed to list vaults"
                                        }
                                    }
                                }.onFailure { err ->
                                    statusMsg = err.message ?: "Login failed"
                                }
                            }
                        },
                        modifier = Modifier.weight(1f),
                    ) {
                        Text("Sign In")
                    }
                    OutlinedButton(
                        enabled = !syncBusy && serverUrl.isNotBlank() && authToken.isNotBlank(),
                        onClick = {
                            statusMsg = null
                            vm.listRemoteVaults(serverUrl, authToken) { listRes ->
                                listRes.onSuccess { list ->
                                    remoteVaults = list
                                    statusMsg = if (list.isEmpty()) "No remote vaults found." else "Found ${list.size} remote vault(s)."
                                }.onFailure { err ->
                                    statusMsg = err.message ?: "Failed to list vaults"
                                }
                            }
                        },
                        modifier = Modifier.weight(1f),
                    ) {
                        Text("List Vaults")
                    }
                }
                OutlinedTextField(
                    value = authToken,
                    onValueChange = { authToken = it },
                    label = { Text("Or Paste Auth Token") },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    modifier = Modifier.fillMaxWidth(),
                )

                if (syncBusy) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                        Text("Connecting...", style = MaterialTheme.typography.bodySmall)
                    }
                }
                statusMsg?.let { msg ->
                    Text(msg, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }

                remoteVaults?.let { list ->
                    if (list.isNotEmpty()) {
                        Text("Tap a vault to download & unlock:", style = MaterialTheme.typography.titleSmall)
                        for (item in list) {
                            Row(
                                Modifier
                                    .fillMaxWidth()
                                    .clickable(enabled = !syncBusy) {
                                        vm.restoreRemoteVaultAsNew(serverUrl, authToken, item.vaultId, username) { file ->
                                            onPulled(file)
                                        }
                                    }
                                    .padding(vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Column(Modifier.weight(1f)) {
                                    Text(item.vaultId, fontWeight = FontWeight.Medium)
                                    Text(
                                        "rev ${item.revision} • ${item.sizeBytes / 1024} KiB",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                Icon(Icons.Filled.CloudDownload, contentDescription = "Download")
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = !syncBusy,
                onClick = {
                    if (serverUrl.isNotBlank() && authToken.isNotBlank()) {
                        vm.updateSyncSettings(serverUrl, authToken, "", vm.settings.get("sync.mode"), username)
                    }
                    onCreateNewSynced()
                },
            ) {
                Text("Create New Vault")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        },
    )
}

@Composable
private fun ImportKdbxDialog(
    busy: Boolean,
    onDismiss: () -> Unit,
    onImport: (String?, Uri?, String, ByteArray?) -> Unit,
) {
    var kdbxPassword by remember { mutableStateOf("") }
    var kdbxKeyfileUri by remember { mutableStateOf<Uri?>(null) }
    var newPassword by remember { mutableStateOf("") }
    var showPw by remember { mutableStateOf(false) }

    val pickKdbxKf = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        kdbxKeyfileUri = uri
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Import KeePass (.kdbx)") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = kdbxPassword,
                    onValueChange = { kdbxPassword = it },
                    label = { Text("KeePass Password") },
                    singleLine = true,
                    visualTransformation = if (showPw) VisualTransformation.None else PasswordVisualTransformation(),
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedButton(
                    onClick = { pickKdbxKf.launch(arrayOf("*/*")) },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(if (kdbxKeyfileUri != null) "KeePass Keyfile Selected" else "KeePass Keyfile (Optional)")
                }
                OutlinedTextField(
                    value = newPassword,
                    onValueChange = { newPassword = it },
                    label = { Text("New CipherDeck Password") },
                    singleLine = true,
                    visualTransformation = if (showPw) VisualTransformation.None else PasswordVisualTransformation(),
                    trailingIcon = {
                        IconButton(onClick = { showPw = !showPw }) {
                            Icon(if (showPw) Icons.Filled.VisibilityOff else Icons.Filled.Visibility, null)
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            Button(
                enabled = !busy && newPassword.isNotEmpty() && (kdbxPassword.isNotEmpty() || kdbxKeyfileUri != null),
                onClick = { onImport(kdbxPassword.ifEmpty { null }, kdbxKeyfileUri, newPassword, null) },
            ) { Text("Import") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        },
    )
}

