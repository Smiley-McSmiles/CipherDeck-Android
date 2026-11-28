package org.cipherdeck.android.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Backup
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.CloudSync
import androidx.compose.material.icons.filled.CloudUpload
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Devices
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.Fingerprint
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.fragment.app.FragmentActivity
import kotlinx.coroutines.launch
import org.cipherdeck.android.BuildConfig
import org.cipherdeck.android.core.VaultCrypto
import org.cipherdeck.android.sync.SyncScheduler
import org.cipherdeck.android.sync.VaultMeta
import org.cipherdeck.android.util.BiometricStore
import org.cipherdeck.android.util.ClipboardUtil
import java.text.DateFormat
import java.util.Date

private val DONATION_OPTIONS = listOf(
    "BTC" to "bc1qy2gtdhnfxp9dcs6v9jda748npmsjx3jgwp99mx",
    "XMR" to "82xtMVSmesuLjPtgHfBCEhM5Fpqh1SLLNf9pzHRRNPqQZsvrnmoM1ZGC7AiLyPfsufdyrMWHrWYV2hsC8jc5rEBVLMHWTLy",
    "CashApp" to "\$SmileyMcSmiles",
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    vm: VaultViewModel,
    state: OpenVaultState,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val uriHandler = LocalUriHandler.current
    val settingsState by vm.settings.state.collectAsState()
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()

    val style = settingsState["appearance.style"] ?: "system"
    val accent = settingsState["appearance.accent"] ?: "blue"
    val textScale = (settingsState["appearance.text_scale"]?.toFloatOrNull() ?: 100f)
    val autoLock = settingsState["security.auto_lock_seconds"]?.toIntOrNull() ?: 60
    val clipClear = settingsState["security.clipboard_clear_seconds"]?.toIntOrNull() ?: 30
    val kdfPreset = settingsState["security.kdf_preset"] ?: "strong"

    var bioEnabled by remember(state.file.absolutePath) {
        mutableStateOf(BiometricStore.hasWrappedPassword(context, state.file.absolutePath))
    }
    var showChangePwDialog by remember { mutableStateOf(false) }
    var showRestoreConfirmDialog by remember { mutableStateOf(false) }
    var remoteVaultsList by remember { mutableStateOf<List<VaultMeta>?>(null) }

    val syncBusy by vm.syncBusy.collectAsState()
    val storedServerUrl = settingsState["sync.server_url"] ?: ""
    val storedUsername = settingsState["sync.username"] ?: ""
    val storedAuthToken = settingsState["sync.auth_token"] ?: ""
    val storedVaultId = settingsState["sync.vault_id"] ?: ""
    val syncMode = settingsState["sync.mode"] ?: SyncScheduler.MODE_OFF
    val lastSyncAt = settingsState["sync.last_sync_at"]?.toLongOrNull()
    val lastSyncStatus = settingsState["sync.last_status"] ?: ""
    val lastSyncRev = settingsState["sync.last_revision"] ?: ""

    var serverUrlInput by remember(storedServerUrl) { mutableStateOf(storedServerUrl) }
    var usernameInput by remember(storedUsername) { mutableStateOf(storedUsername) }
    var syncPasswordInput by remember { mutableStateOf("") }
    var authTokenInput by remember(storedAuthToken) { mutableStateOf(storedAuthToken) }
    var vaultIdInput by remember(storedVaultId) { mutableStateOf(storedVaultId) }
    var showSyncToken by remember { mutableStateOf(false) }
    var showSyncPassword by remember { mutableStateOf(false) }
    var embedSyncInVault by remember(state.vault.syncConfig != null) {
        mutableStateOf(state.vault.syncConfig != null)
    }

    val exportBackupLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/octet-stream"),
    ) { uri ->
        if (uri != null) {
            vm.exportVaultBackup(uri) {
                scope.launch { snackbar.showSnackbar("Encrypted .cdeck backup exported") }
            }
        }
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        snackbarHost = { CipherSnackbarHost(snackbar) },
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
                navigationIcon = { CipherBackButton(onBack) },
                title = { Text("Settings & About", fontWeight = FontWeight.SemiBold) },
            )
        },
    ) { pad ->
        Column(
            Modifier
                .fillMaxSize()
                .padding(pad)
                .verticalScroll(rememberScrollState())
                .padding(bottom = 32.dp),
        ) {
            SettingsGroup("Appearance") {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        SettingsIconTile(Icons.Filled.Palette, PastelTiles.purple)
                        Text("Theme", style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf("system" to "System", "light" to "Light", "dark" to "Dark").forEach { (k, lbl) ->
                            FilterChip(
                                selected = style == k,
                                onClick = { vm.settings.set("appearance.style", k) },
                                label = { Text(lbl) },
                            )
                        }
                    }

                    Text("Accent Color", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Row(
                        Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        for ((key, color) in AdwaitaAccents) {
                            Box(
                                Modifier
                                    .size(32.dp)
                                    .clip(CircleShape)
                                    .background(color)
                                    .then(
                                        if (accent == key) Modifier.border(3.dp, MaterialTheme.colorScheme.onSurface, CircleShape)
                                        else Modifier,
                                    )
                                    .clickable { vm.settings.set("appearance.accent", key) },
                            )
                        }
                    }

                    var pendingTextScale by remember { mutableFloatStateOf(textScale) }
                    LaunchedEffect(textScale) {
                        pendingTextScale = textScale
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("Text Scale", style = MaterialTheme.typography.bodyMedium)
                        Text("${pendingTextScale.toInt()}%", color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.SemiBold)
                    }
                    Slider(
                        value = pendingTextScale,
                        onValueChange = { pendingTextScale = it },
                        onValueChangeFinished = {
                            vm.settings.set("appearance.text_scale", pendingTextScale.toInt().toString())
                        },
                        valueRange = 80f..140f,
                    )
                }
            }

            SettingsGroup("Security & Backup") {
                if (BiometricStore.isAvailable(context)) {
                    SettingsRow(
                        icon = Icons.Filled.Fingerprint,
                        tileColor = PastelTiles.blue,
                        title = "Biometric Unlock",
                        subtitle = "Store key in Android Keystore for this vault",
                        trailing = {
                            Switch(
                                checked = bioEnabled,
                                onCheckedChange = { enable ->
                                    if (enable) {
                                        val act = context as? FragmentActivity ?: return@Switch
                                        BiometricStore.enrollPassword(
                                            activity = act,
                                            vaultPath = state.file.absolutePath,
                                            password = state.creds.password,
                                            onSuccess = {
                                                bioEnabled = true
                                                scope.launch { snackbar.showSnackbar("Biometric unlock enabled") }
                                            },
                                            onError = { msg ->
                                                scope.launch { snackbar.showSnackbar(msg) }
                                            },
                                        )
                                    } else {
                                        BiometricStore.clearWrappedPassword(context, state.file.absolutePath)
                                        bioEnabled = false
                                    }
                                },
                            )
                        },
                    )
                    SettingsDivider(70)
                }

                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        SettingsIconTile(Icons.Filled.Timer, PastelTiles.orange)
                        Text("Auto-Lock Delay", fontWeight = FontWeight.Medium)
                    }
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(0 to "Immediate", 60 to "1 min", 300 to "5 min", 900 to "15 min", -1 to "Never").forEach { (sec, lbl) ->
                            FilterChip(
                                selected = autoLock == sec,
                                onClick = { vm.settings.set("security.auto_lock_seconds", sec.toString()) },
                                label = { Text(lbl) },
                            )
                        }
                    }
                    Text("Clipboard Auto-Clear", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(15 to "15s", 30 to "30s", 60 to "60s", 0 to "Never").forEach { (sec, lbl) ->
                            FilterChip(
                                selected = clipClear == sec,
                                onClick = { vm.settings.set("security.clipboard_clear_seconds", sec.toString()) },
                                label = { Text(lbl) },
                            )
                        }
                    }
                    Text("Argon2id KDF Preset (New Vaults)", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(
                            selected = kdfPreset == "strong",
                            onClick = { vm.settings.set("security.kdf_preset", "strong") },
                            label = { Text("Strong (128 MiB)") },
                        )
                        FilterChip(
                            selected = kdfPreset == "balanced",
                            onClick = { vm.settings.set("security.kdf_preset", "balanced") },
                            label = { Text("Balanced (64 MiB)") },
                        )
                    }
                }
                SettingsDivider(70)
                SettingsRow(
                    icon = Icons.Filled.Key,
                    tileColor = PastelTiles.red,
                    title = "Change Master Password",
                    subtitle = "Re-encrypts the vault with fresh salt & nonces",
                    onClick = { showChangePwDialog = true },
                )
                SettingsDivider(70)
                SettingsRow(
                    icon = Icons.Filled.Backup,
                    tileColor = PastelTiles.green,
                    title = "Export .cdeck Backup",
                    subtitle = "Save an encrypted copy to Downloads or external storage",
                    onClick = { exportBackupLauncher.launch(state.file.name) },
                )
            }

            SettingsGroup(
                title = "Cloud Sync & Backup",
                supporting = "Syncs the encrypted .cdeck vault file to your Cipherdeck-Server.",
            ) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        SettingsIconTile(Icons.Filled.CloudSync, PastelTiles.cyan)
                        Column(Modifier.weight(1f)) {
                            Text("Cipherdeck-Server", style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                            val defaultId = vm.resolveVaultId(state.file, "")
                            Text(
                                "Vault ID: ${vaultIdInput.trim().ifEmpty { defaultId }}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        if (syncBusy) {
                            CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                        }
                    }

                    OutlinedTextField(
                        value = serverUrlInput,
                        onValueChange = {
                            serverUrlInput = it
                            vm.updateSyncSettings(it, authTokenInput, vaultIdInput, syncMode, usernameInput)
                        },
                        label = { Text("Server URL") },
                        placeholder = { Text("https://vault.example.com") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )

                    OutlinedTextField(
                        value = usernameInput,
                        onValueChange = {
                            usernameInput = it
                            vm.updateSyncSettings(serverUrlInput, authTokenInput, vaultIdInput, syncMode, it)
                        },
                        label = { Text("Username (for login)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )

                    OutlinedTextField(
                        value = syncPasswordInput,
                        onValueChange = { syncPasswordInput = it },
                        label = { Text("Sync Password (never stored)") },
                        singleLine = true,
                        visualTransformation = if (showSyncPassword) VisualTransformation.None else PasswordVisualTransformation(),
                        trailingIcon = {
                            IconButton(onClick = { showSyncPassword = !showSyncPassword }) {
                                Icon(
                                    if (showSyncPassword) Icons.Filled.VisibilityOff else Icons.Filled.Visibility,
                                    contentDescription = if (showSyncPassword) "Hide password" else "Show password",
                                )
                            }
                        },
                        supportingText = {
                            Text("Use a dedicated Sync Password separate from your Vault Master Password.")
                        },
                        modifier = Modifier.fillMaxWidth(),
                    )

                    OutlinedButton(
                        enabled = !syncBusy && serverUrlInput.isNotBlank() && usernameInput.isNotBlank() && syncPasswordInput.isNotBlank(),
                        onClick = {
                            vm.loginToSyncServer(serverUrlInput, usernameInput, syncPasswordInput) { res ->
                                res.onSuccess { loginResp ->
                                    authTokenInput = loginResp.token
                                    usernameInput = loginResp.username
                                    syncPasswordInput = ""
                                    scope.launch { snackbar.showSnackbar("Signed in as ${loginResp.username}") }
                                }.onFailure { err ->
                                    scope.launch { snackbar.showSnackbar(err.message ?: "Login failed") }
                                }
                            }
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text("Sign In & Get Token")
                    }

                    OutlinedTextField(
                        value = authTokenInput,
                        onValueChange = {
                            authTokenInput = it
                            vm.updateSyncSettings(serverUrlInput, it, vaultIdInput, syncMode, usernameInput)
                        },
                        label = { Text("Auth Token") },
                        singleLine = true,
                        visualTransformation = if (showSyncToken) VisualTransformation.None else PasswordVisualTransformation(),
                        trailingIcon = {
                            IconButton(onClick = { showSyncToken = !showSyncToken }) {
                                Icon(
                                    if (showSyncToken) Icons.Filled.VisibilityOff else Icons.Filled.Visibility,
                                    contentDescription = if (showSyncToken) "Hide token" else "Show token",
                                )
                            }
                        },
                        modifier = Modifier.fillMaxWidth(),
                    )

                    OutlinedTextField(
                        value = vaultIdInput,
                        onValueChange = {
                            vaultIdInput = it
                            vm.updateSyncSettings(serverUrlInput, authTokenInput, it, syncMode, usernameInput)
                        },
                        label = { Text("Remote Vault ID (optional)") },
                        placeholder = { Text(vm.resolveVaultId(state.file, "")) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )

                    Row(
                        Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Column(Modifier.weight(1f).padding(end = 12.dp)) {
                            Text("Embed Sync Config in .cdeck", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                            Text(
                                "Encrypted inside vault payload (excludes sync password)",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Switch(
                            checked = embedSyncInVault,
                            onCheckedChange = { enable ->
                                embedSyncInVault = enable
                                vm.embedSyncConfigInVault(
                                    enabled = enable,
                                    serverUrl = serverUrlInput,
                                    vaultId = vaultIdInput,
                                    username = usernameInput,
                                    authToken = authTokenInput,
                                )
                                scope.launch {
                                    snackbar.showSnackbar(
                                        if (enable) "Sync config embedded in .cdeck" else "Sync config removed from .cdeck",
                                    )
                                }
                            },
                        )
                    }

                    Text("Automatic Backup", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(
                            SyncScheduler.MODE_OFF to "Off / Manual",
                            SyncScheduler.MODE_DAILY to "Daily",
                            SyncScheduler.MODE_ON_EDIT to "After Edits",
                        ).forEach { (modeKey, label) ->
                            FilterChip(
                                selected = syncMode == modeKey,
                                onClick = {
                                    vm.updateSyncSettings(serverUrlInput, authTokenInput, vaultIdInput, modeKey)
                                },
                                label = { Text(label) },
                            )
                        }
                    }

                    val canSync = !syncBusy && serverUrlInput.isNotBlank() && authTokenInput.isNotBlank()
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Button(
                            enabled = canSync,
                            onClick = {
                                vm.updateSyncSettings(serverUrlInput, authTokenInput, vaultIdInput, syncMode)
                                vm.backupNow { res ->
                                    scope.launch {
                                        snackbar.showSnackbar(res.getOrElse { it.message ?: "Backup failed" })
                                    }
                                }
                            },
                            modifier = Modifier.weight(1f),
                        ) {
                            Icon(Icons.Filled.CloudUpload, null, Modifier.size(18.dp))
                            Spacer(Modifier.size(6.dp))
                            Text("Sync / Backup Now")
                        }
                        OutlinedButton(
                            enabled = canSync,
                            onClick = {
                                vm.updateSyncSettings(serverUrlInput, authTokenInput, vaultIdInput, syncMode)
                                showRestoreConfirmDialog = true
                            },
                            modifier = Modifier.weight(1f),
                        ) {
                            Icon(Icons.Filled.CloudDownload, null, Modifier.size(18.dp))
                            Spacer(Modifier.size(6.dp))
                            Text("Restore / Pull")
                        }
                    }

                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        OutlinedButton(
                            enabled = !syncBusy && serverUrlInput.isNotBlank(),
                            onClick = {
                                vm.updateSyncSettings(serverUrlInput, authTokenInput, vaultIdInput, syncMode, usernameInput)
                                vm.testSyncConnection(serverUrlInput, authTokenInput, vaultIdInput) { res ->
                                    scope.launch {
                                        snackbar.showSnackbar(res.getOrElse { it.message ?: "Connection failed" })
                                    }
                                }
                            },
                            modifier = Modifier.weight(1f),
                        ) {
                            Text("Test Connection")
                        }
                        OutlinedButton(
                            enabled = canSync,
                            onClick = {
                                vm.updateSyncSettings(serverUrlInput, authTokenInput, vaultIdInput, syncMode, usernameInput)
                                vm.listRemoteVaults(serverUrlInput, authTokenInput) { res ->
                                    res.onSuccess { list ->
                                        remoteVaultsList = list
                                    }.onFailure { err ->
                                        scope.launch { snackbar.showSnackbar(err.message ?: "Failed to list vaults") }
                                    }
                                }
                            },
                            modifier = Modifier.weight(1f),
                        ) {
                            Text("Browse Vaults")
                        }
                    }

                    val statusLine = buildString {
                        if (lastSyncStatus.isBlank()) {
                            append("No sync recorded yet")
                        } else {
                            append("Last sync: ")
                            append(lastSyncStatus)
                            if (lastSyncRev.isNotBlank() && !lastSyncStatus.startsWith("Error")) {
                                append(" (rev ")
                                append(lastSyncRev)
                                append(")")
                            }
                            if (lastSyncAt != null) {
                                append(" • ")
                                append(DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(lastSyncAt)))
                            }
                        }
                    }
                    Text(
                        statusLine,
                        style = MaterialTheme.typography.bodySmall,
                        color = if (lastSyncStatus.startsWith("Error")) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            SettingsGroup("Vault & Trusted Devices") {
                SettingsRow(
                    icon = Icons.Filled.Devices,
                    tileColor = PastelTiles.teal,
                    title = "This Device: ${state.vault.deviceName}",
                    subtitle = "UUID: ${state.vault.deviceId}\n${state.vault.trustedDevices.size} trusted device(s) • ${state.vault.activeCards().size} active cards",
                )
            }

            SettingsGroup("Donate", supporting = "Tap an option to copy it to the clipboard.") {
                DONATION_OPTIONS.forEachIndexed { idx, (label, addr) ->
                    if (idx > 0) SettingsDivider(70)
                    val short = if (addr.length < 36) addr else "${addr.take(16)}…${addr.takeLast(10)}"
                    SettingsRow(
                        icon = Icons.Filled.Favorite,
                        tileColor = PastelTiles.pink,
                        title = label,
                        subtitle = short,
                        onClick = {
                            ClipboardUtil.copy(context, label, addr, false, 0)
                            scope.launch { snackbar.showSnackbar("$label copied to clipboard") }
                        },
                        trailing = { Icon(Icons.Filled.ContentCopy, "Copy", Modifier.size(18.dp)) },
                    )
                }
            }

            SettingsGroup("About") {
                SettingsRow(
                    icon = Icons.Filled.Info,
                    tileColor = PastelTiles.grey,
                    title = "CipherDeck for Android",
                    subtitle = "Version ${BuildConfig.VERSION_NAME} • MIT License\nArgon2id + BLAKE3 + HKDF-SHA512 + AES-256-GCM + XChaCha20-Poly1305 + Ed25519",
                    onClick = {
                        try {
                            uriHandler.openUri("https://github.com/Smiley-McSmiles/CipherDeck-Android")
                        } catch (_: Exception) {
                        }
                    },
                )
            }
        }
    }

    if (showChangePwDialog) {
        var newPw by remember { mutableStateOf("") }
        var confirmPw by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showChangePwDialog = false },
            title = { Text("Change Master Password") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        value = newPw,
                        onValueChange = { newPw = it },
                        label = { Text("New Password") },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                    )
                    OutlinedTextField(
                        value = confirmPw,
                        onValueChange = { confirmPw = it },
                        label = { Text("Confirm Password") },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                    )
                }
            },
            confirmButton = {
                Button(
                    enabled = newPw.isNotEmpty() && newPw == confirmPw,
                    onClick = {
                        vm.changeMasterCredentials(newPw, state.creds.keyfileBytes, state.kdf) {
                            bioEnabled = false
                            showChangePwDialog = false
                            scope.launch { snackbar.showSnackbar("Master password updated") }
                        }
                    },
                ) { Text("Update") }
            },
            dismissButton = {
                TextButton(onClick = { showChangePwDialog = false }) { Text("Cancel") }
            },
        )
    }

    if (showRestoreConfirmDialog) {
        AlertDialog(
            onDismissRequest = { showRestoreConfirmDialog = false },
            title = { Text("Sync & Merge from Server?") },
            text = {
                Text(
                    "This will download the remote .cdeck vault and merge it with your local copy (${state.file.name}), " +
                        "preserving both local and remote edits.",
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        showRestoreConfirmDialog = false
                        vm.restoreFromServer { res ->
                            scope.launch {
                                snackbar.showSnackbar(res.getOrElse { it.message ?: "Restore failed" })
                            }
                        }
                    },
                ) { Text("Restore / Pull") }
            },
            dismissButton = {
                TextButton(onClick = { showRestoreConfirmDialog = false }) { Text("Cancel") }
            },
        )
    }

    remoteVaultsList?.let { list ->
        AlertDialog(
            onDismissRequest = { remoteVaultsList = null },
            title = { Text("Server Vaults") },
            text = {
                if (list.isEmpty()) {
                    Text("No vaults found on the server for this account yet.")
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        for (item in list) {
                            Row(
                                Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        vaultIdInput = item.vaultId
                                        vm.updateSyncSettings(serverUrlInput, authTokenInput, item.vaultId, syncMode, usernameInput)
                                        remoteVaultsList = null
                                        scope.launch { snackbar.showSnackbar("Selected remote vault: ${item.vaultId}") }
                                    }
                                    .padding(vertical = 6.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(Modifier.weight(1f)) {
                                    Text(item.vaultId, fontWeight = FontWeight.Medium)
                                    Text(
                                        "rev ${item.revision} • ${item.sizeBytes / 1024} KiB",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                Text("Select", color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelLarge)
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { remoteVaultsList = null }) { Text("Close") }
            },
        )
    }
}
