package org.cipherdeck.android.ui

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.MergeType
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.cipherdeck.android.core.VaultCrypto
import org.cipherdeck.android.core.VaultMerge

private data class MergeSourceDraft(
    val label: String,
    val bytes: ByteArray,
    var password: String = "",
    var keyfileBytes: ByteArray? = null,
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MergeScreen(
    vm: VaultViewModel,
    currentState: OpenVaultState,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()

    val sources = remember { mutableStateListOf<MergeSourceDraft>() }
    var includeCurrent by remember { mutableStateOf(true) }
    var dedupeEnabled by remember { mutableStateOf(true) }
    var matchTitle by remember { mutableStateOf(true) }
    var matchUsername by remember { mutableStateOf(true) }
    var matchUrl by remember { mutableStateOf(false) }
    var caseSensitive by remember { mutableStateOf(false) }

    var previewOutcome by remember { mutableStateOf<VaultMerge.MergeOutcome?>(null) }
    var mergedPassword by remember { mutableStateOf(currentState.creds.password) }
    var mergedVaultName by remember { mutableStateOf(currentState.vault.vaultName.value) }
    var replaceCurrent by remember { mutableStateOf(true) }
    var pendingKeyfileIdx by remember { mutableStateOf<Int?>(null) }

    val pickVaultLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) {
            val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
            if (bytes != null) {
                sources.add(MergeSourceDraft(uri.lastPathSegment ?: "Vault ${sources.size + 1}", bytes))
                previewOutcome = null
            }
        }
    }

    val pickKfLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        val idx = pendingKeyfileIdx
        if (uri != null && idx != null && idx in sources.indices) {
            val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
            if (bytes != null) {
                sources[idx] = sources[idx].copy(keyfileBytes = bytes)
            }
        }
        pendingKeyfileIdx = null
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        snackbarHost = { CipherSnackbarHost(snackbar) },
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
                navigationIcon = { CipherBackButton(onBack) },
                title = { Text("Merge Vaults", fontWeight = FontWeight.SemiBold) },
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
            SettingsGroup("Source Vaults") {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("Include Current Vault", fontWeight = FontWeight.Medium)
                        Text(currentState.vault.vaultName.value, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Switch(checked = includeCurrent, onCheckedChange = { includeCurrent = it; previewOutcome = null })
                }

                sources.forEachIndexed { idx, src ->
                    SettingsDivider(16)
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Text(src.label, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
                            IconButton(onClick = { sources.removeAt(idx); previewOutcome = null }) {
                                Icon(Icons.Filled.Delete, "Remove")
                            }
                        }
                        OutlinedTextField(
                            value = src.password,
                            onValueChange = { sources[idx] = src.copy(password = it); previewOutcome = null },
                            label = { Text("Vault Password") },
                            singleLine = true,
                            visualTransformation = PasswordVisualTransformation(),
                            modifier = Modifier.fillMaxWidth(),
                        )
                        OutlinedButton(
                            onClick = { pendingKeyfileIdx = idx; pickKfLauncher.launch(arrayOf("*/*")) },
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(if (src.keyfileBytes != null) "Keyfile Selected" else "Keyfile (Optional)")
                        }
                    }
                }

                SettingsDivider(16)
                OutlinedButton(
                    onClick = { pickVaultLauncher.launch(arrayOf("*/*")) },
                    modifier = Modifier.fillMaxWidth().padding(16.dp),
                    shape = RoundedCornerShape(14.dp),
                ) {
                    Icon(Icons.Filled.Add, null)
                    Spacer(Modifier.width(8.dp))
                    Text("Add .cdeck File to Merge")
                }
            }

            SettingsGroup("Deduplication Options") {
                MergeSwitchRow("Heuristic Dedupe", dedupeEnabled) { dedupeEnabled = it; previewOutcome = null }
                SettingsDivider(16)
                MergeSwitchRow("Match Title", matchTitle) { matchTitle = it; previewOutcome = null }
                SettingsDivider(16)
                MergeSwitchRow("Match Username", matchUsername) { matchUsername = it; previewOutcome = null }
                SettingsDivider(16)
                MergeSwitchRow("Match URL", matchUrl) { matchUrl = it; previewOutcome = null }
                SettingsDivider(16)
                MergeSwitchRow("Case Sensitive", caseSensitive) { caseSensitive = it; previewOutcome = null }
            }

            Button(
                onClick = {
                    scope.launch {
                        try {
                            val inputs = mutableListOf<VaultMerge.SourceVaultInput>()
                            if (includeCurrent) {
                                inputs += VaultMerge.SourceVaultInput("Current (${currentState.vault.vaultName.value})", currentState.vault)
                            }
                            withContext(Dispatchers.IO) {
                                for (src in sources) {
                                    val dec = VaultCrypto.decryptVault(
                                        src.bytes,
                                        VaultCrypto.Credentials(src.password, src.keyfileBytes),
                                    )
                                    inputs += VaultMerge.SourceVaultInput(src.label, dec.vault)
                                }
                            }
                            if (inputs.size < 2) {
                                snackbar.showSnackbar("Select at least 2 vaults to merge")
                                return@launch
                            }
                            val opts = VaultMerge.MergeOptions(
                                dedupeEnabled = dedupeEnabled,
                                matchTitle = matchTitle,
                                matchUsername = matchUsername,
                                matchUrl = matchUrl,
                                caseSensitive = caseSensitive,
                            )
                            previewOutcome = VaultMerge.mergeVaults(
                                inputs,
                                mergedVaultName,
                                vm.settings.get("general.device_name").ifBlank { "Android" },
                                opts,
                            )
                        } catch (e: Exception) {
                            snackbar.showSnackbar(e.message ?: "Merge preview failed")
                        }
                    }
                },
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                shape = RoundedCornerShape(14.dp),
            ) {
                Icon(Icons.Filled.MergeType, null)
                Spacer(Modifier.width(8.dp))
                Text("Preview CRDT Merge")
            }

            previewOutcome?.let { outcome ->
                SettingsGroup("Merge Summary (${outcome.changes.size} changes)") {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        for (src in outcome.sources) {
                            Text(
                                "${src.label}: ${src.cardCount} cards • ${src.signature.name}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        outcome.changes.take(25).forEach { ch ->
                            val badgeColor = when (ch.kind) {
                                VaultMerge.MergeChangeKind.Added -> Color(0xFF2EC27E)
                                VaultMerge.MergeChangeKind.Updated -> Color(0xFF3584E4)
                                VaultMerge.MergeChangeKind.Deduplicated -> Color(0xFF9141AC)
                                VaultMerge.MergeChangeKind.Deleted -> Color(0xFFE01B24)
                            }
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text("[${ch.kind.name}] ", color = badgeColor, fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.bodySmall)
                                Text("${ch.title.ifBlank { "Untitled" }} — ${ch.details}", style = MaterialTheme.typography.bodySmall)
                            }
                        }
                        if (outcome.changes.size > 25) {
                            Text("…and ${outcome.changes.size - 25} more changes", style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }

                SettingsGroup("Save Merged Vault") {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        OutlinedTextField(
                            value = mergedVaultName,
                            onValueChange = { mergedVaultName = it },
                            label = { Text("Merged Vault Name") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        OutlinedTextField(
                            value = mergedPassword,
                            onValueChange = { mergedPassword = it },
                            label = { Text("Master Password for Merged Vault") },
                            singleLine = true,
                            visualTransformation = PasswordVisualTransformation(),
                            modifier = Modifier.fillMaxWidth(),
                        )
                        MergeSwitchRow("Replace Current Vault File", replaceCurrent) { replaceCurrent = it }
                        Button(
                            enabled = mergedPassword.isNotEmpty(),
                            onClick = {
                                outcome.merged.vaultName.set(
                                    mergedVaultName.ifBlank { "Merged Vault" },
                                    outcome.merged.deviceId,
                                    outcome.merged.deviceName,
                                )
                                vm.saveMergedVault(
                                    outcome = outcome,
                                    password = mergedPassword,
                                    keyfileBytes = if (replaceCurrent) currentState.creds.keyfileBytes else null,
                                    replaceCurrent = replaceCurrent,
                                ) {
                                    onBack()
                                }
                            },
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(14.dp),
                        ) {
                            Text("Save Merged Vault")
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun MergeSwitchRow(label: String, checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(label, style = MaterialTheme.typography.bodyLarge)
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}
