package org.cipherdeck.android.ui

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.Crossfade
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AttachFile
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.OpenInBrowser
import androidx.compose.material.icons.filled.Password
import androidx.compose.material.icons.filled.RestoreFromTrash
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.StarBorder
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.launch
import org.cipherdeck.android.core.AttachmentRef
import org.cipherdeck.android.core.Card
import org.cipherdeck.android.core.CardDraft
import org.cipherdeck.android.core.CardKind
import org.cipherdeck.android.core.PasswordGen
import org.cipherdeck.android.util.ClipboardUtil
import java.text.DateFormat
import java.util.Date
import java.util.UUID

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun CardDetailScreen(
    vm: VaultViewModel,
    state: OpenVaultState,
    cardId: UUID?,
    initialKind: CardKind,
    startInEdit: Boolean,
    isDraft: Boolean = false,
    initialDraft: CardDraft? = null,
    onBack: () -> Unit,
    onNavigateToCardByTitle: (String) -> Unit,
) {
    val context = LocalContext.current
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val clearSeconds = vm.settings.int("security.clipboard_clear_seconds", 30)

    val existing: Card? = remember(cardId, state.revision) {
        cardId?.let { state.vault.cards[it] }
    }

    var editing by remember(cardId) { mutableStateOf(startInEdit || existing == null) }
    var showGenSheet by remember { mutableStateOf(false) }
    var showHistoryDialog by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    var pendingExportAtt by remember { mutableStateOf<AttachmentRef?>(null) }

    val vmError by vm.error.collectAsState()
    LaunchedEffect(vmError) {
        val msg = vmError ?: return@LaunchedEffect
        snackbar.showSnackbar(msg)
        vm.clearError()
    }

    val attachLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null && existing != null) {
            vm.addAttachment(
                cardId = existing.id,
                uri = uri,
                onSuccess = { att ->
                    scope.launch { snackbar.showSnackbar("Attached ${att.filename}") }
                },
                onError = { msg ->
                    scope.launch { snackbar.showSnackbar(msg) }
                },
            )
        }
    }

    val exportAttLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("*/*")) { uri ->
        val att = pendingExportAtt
        if (uri != null && att != null) {
            vm.exportAttachment(att, uri) {
                scope.launch { snackbar.showSnackbar("Exported ${att.filename}") }
            }
        }
        pendingExportAtt = null
    }

    // Editable state
    var kind by remember(cardId, isDraft) { mutableStateOf(existing?.kind?.value ?: initialDraft?.kind ?: initialKind) }
    var title by remember(cardId, isDraft) { mutableStateOf(existing?.title?.value ?: initialDraft?.title ?: "") }
    var username by remember(cardId, isDraft) { mutableStateOf(existing?.username?.value ?: initialDraft?.username ?: "") }
    var email by remember(cardId, isDraft) { mutableStateOf(existing?.email?.value ?: initialDraft?.email ?: "") }
    var password by remember(cardId, isDraft) { mutableStateOf(existing?.password?.value ?: initialDraft?.password ?: "") }
    var url by remember(cardId, isDraft) { mutableStateOf(existing?.url?.value ?: initialDraft?.url ?: "") }
    var folder by remember(cardId, isDraft) { mutableStateOf(existing?.folder?.value ?: initialDraft?.folder ?: "") }
    var tagsText by remember(cardId, isDraft) { mutableStateOf(existing?.tags?.value?.joinToString(", ") ?: initialDraft?.tagsText ?: "") }
    var iconColor by remember(cardId, isDraft) { mutableStateOf(existing?.iconColor?.value ?: initialDraft?.iconColor ?: "blue") }
    var favorite by remember(cardId, isDraft) { mutableStateOf(existing?.favorite?.value ?: initialDraft?.favorite ?: false) }
    var notes by remember(cardId, isDraft) { mutableStateOf(existing?.notesMarkdown?.value ?: initialDraft?.notes ?: "") }
    var totpInput by remember(cardId, isDraft) { mutableStateOf(existing?.totp?.value?.secret ?: "") }
    val customFields = remember(cardId, isDraft) {
        mutableStateListOf<Triple<String, String, Boolean>>().apply {
            if (existing != null) {
                existing.customFields.forEach { (k, v) -> add(Triple(k, v.value.value, v.value.secret)) }
            } else if (initialDraft != null) {
                addAll(initialDraft.customFields)
            }
        }
    }

    val buildDraft: () -> CardDraft = {
        CardDraft(
            kind = kind,
            title = title,
            username = username,
            email = email,
            password = password,
            url = url,
            folder = folder,
            tagsText = tagsText,
            iconColor = iconColor,
            favorite = favorite,
            notes = notes,
            customFields = customFields.toList(),
        )
    }

    val lifecycleOwner = LocalLifecycleOwner.current
    val latestBuildDraft by rememberUpdatedState(buildDraft)
    val shouldAutoSaveDraft by rememberUpdatedState(existing == null && editing)

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP && shouldAutoSaveDraft) {
                val draftSnapshot = latestBuildDraft()
                if (draftSnapshot.hasAnyInput()) {
                    vm.saveDraft(draftSnapshot)
                } else if (isDraft) {
                    vm.clearDraft()
                }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        snackbarHost = { CipherSnackbarHost(snackbar) },
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
                navigationIcon = {
                    CipherBackButton {
                        if (isDraft && existing == null && editing) {
                            val draftSnapshot = buildDraft()
                            if (draftSnapshot.hasAnyInput()) vm.saveDraft(draftSnapshot)
                            else vm.clearDraft()
                        }
                        onBack()
                    }
                },
                title = {
                    Text(
                        if (editing) {
                            when {
                                existing != null -> "Edit Card"
                                isDraft -> "Draft"
                                else -> "New Card"
                            }
                        } else {
                            existing?.title?.value?.ifBlank { "Untitled" } ?: "Card"
                        },
                        maxLines = 1,
                    )
                },
                actions = {
                    if (!editing && existing != null) {
                        IconButton(onClick = { vm.toggleFavorite(existing.id) }) {
                            Icon(
                                if (existing.favorite.value) Icons.Filled.Star else Icons.Filled.StarBorder,
                                "Favorite",
                                tint = if (existing.favorite.value) Color(0xFFE5A50A) else MaterialTheme.colorScheme.onSurface,
                            )
                        }
                        IconButton(onClick = { editing = true }) {
                            Icon(Icons.Filled.Edit, "Edit")
                        }
                        if (existing.isDeleted()) {
                            IconButton(onClick = {
                                vm.restoreCard(existing.id)
                                scope.launch { snackbar.showSnackbar("Restored card") }
                            }) { Icon(Icons.Filled.RestoreFromTrash, "Restore") }
                        }
                        IconButton(onClick = { confirmDelete = true }) {
                            Icon(Icons.Filled.Delete, "Delete")
                        }
                    } else if (editing) {
                        var savingNew by remember(cardId) { mutableStateOf(false) }
                        Button(
                            enabled = !savingNew,
                            onClick = {
                                if (existing == null) savingNew = true
                                val parsedTags = tagsText.split(',').map { it.trim() }.filter { it.isNotEmpty() }
                                vm.saveCardEdits(
                                    cardId = existing?.id,
                                    kind = kind,
                                    title = title,
                                    username = username,
                                    password = password,
                                    email = email,
                                    url = url,
                                    folder = folder,
                                    tags = parsedTags,
                                    iconColor = iconColor,
                                    favorite = favorite,
                                    notesMarkdown = notes,
                                    customFields = customFields.toList(),
                                    totp = org.cipherdeck.android.core.TotpGenerator.parseInput(totpInput),
                                )
                                if (existing == null) onBack() else editing = false
                            },
                            shape = RoundedCornerShape(999.dp),
                        ) {
                            Icon(Icons.Filled.Check, null, Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Save")
                        }
                    }
                },
            )
        },
    ) { pad ->
        Crossfade(targetState = editing, label = "card_mode") { isEditing ->
            if (isEditing) {
                var notesPreviewTab by remember { mutableStateOf(false) }
                Column(
                    Modifier
                        .fillMaxSize()
                        .padding(pad)
                        .imePadding()
                        .verticalScroll(rememberScrollState())
                        .padding(bottom = 32.dp),
                ) {
                    Row(
                        Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        FilterChip(
                            selected = kind == CardKind.Login,
                            onClick = { kind = CardKind.Login },
                            label = { Text("Login") },
                        )
                        FilterChip(
                            selected = kind == CardKind.Note,
                            onClick = { kind = CardKind.Note },
                            label = { Text("Secure Note") },
                        )
                    }

                    SettingsGroup("Details") {
                        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            OutlinedTextField(
                                value = title,
                                onValueChange = { title = it },
                                label = { Text("Title") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth(),
                            )
                            if (kind == CardKind.Login) {
                                OutlinedTextField(
                                    value = username,
                                    onValueChange = { username = it },
                                    label = { Text("Username") },
                                    singleLine = true,
                                    modifier = Modifier.fillMaxWidth(),
                                )
                                OutlinedTextField(
                                    value = email,
                                    onValueChange = { email = it },
                                    label = { Text("Email") },
                                    singleLine = true,
                                    modifier = Modifier.fillMaxWidth(),
                                )
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    OutlinedTextField(
                                        value = password,
                                        onValueChange = { password = it },
                                        label = { Text("Password") },
                                        singleLine = true,
                                        modifier = Modifier.weight(1f),
                                    )
                                    Spacer(Modifier.width(6.dp))
                                    IconButton(onClick = { showGenSheet = true }) {
                                        Icon(Icons.Filled.Password, "Generate Password", tint = MaterialTheme.colorScheme.primary)
                                    }
                                }
                                if (password.isNotEmpty()) {
                                    val ent = PasswordGen.estimateEntropyBits(password)
                                    StrengthBadge(PasswordGen.strengthFromEntropy(ent), ent)
                                }
                                OutlinedTextField(
                                    value = url,
                                    onValueChange = { url = it },
                                    label = { Text("URL") },
                                    singleLine = true,
                                    modifier = Modifier.fillMaxWidth(),
                                )
                            }
                            OutlinedTextField(
                                value = folder,
                                onValueChange = { folder = it },
                                label = { Text("Folder") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth(),
                            )
                            OutlinedTextField(
                                value = tagsText,
                                onValueChange = { tagsText = it },
                                label = { Text("Tags (comma separated)") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth(),
                            )
                            if (kind == CardKind.Login) {
                                OutlinedTextField(
                                    value = totpInput,
                                    onValueChange = { totpInput = it },
                                    label = { Text("2FA / TOTP Secret or otpauth:// URI") },
                                    singleLine = true,
                                    modifier = Modifier.fillMaxWidth(),
                                )
                            }
                            Row(
                                Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Text("Favorite", style = MaterialTheme.typography.bodyLarge)
                                Switch(checked = favorite, onCheckedChange = { favorite = it })
                            }
                            Row(
                                Modifier
                                    .fillMaxWidth()
                                    .horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                for ((key, col) in CardColorPalette) {
                                    Box(
                                        Modifier
                                            .size(30.dp)
                                            .clip(CircleShape)
                                            .background(col)
                                            .then(
                                                if (iconColor == key) Modifier.border(3.dp, MaterialTheme.colorScheme.onSurface, CircleShape)
                                                else Modifier,
                                            )
                                            .clickable { iconColor = key },
                                    )
                                }
                            }
                        }
                    }

                    SettingsGroup("Custom Fields") {
                        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            customFields.forEachIndexed { idx, (k, v, secret) ->
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    OutlinedTextField(
                                        value = k,
                                        onValueChange = { customFields[idx] = Triple(it, v, secret) },
                                        label = { Text("Name") },
                                        singleLine = true,
                                        modifier = Modifier.weight(1f),
                                    )
                                    OutlinedTextField(
                                        value = v,
                                        onValueChange = { customFields[idx] = Triple(k, it, secret) },
                                        label = { Text("Value") },
                                        singleLine = true,
                                        modifier = Modifier.weight(1f),
                                    )
                                    IconButton(onClick = { customFields[idx] = Triple(k, v, !secret) }) {
                                        Icon(
                                            if (secret) Icons.Filled.VisibilityOff else Icons.Filled.Visibility,
                                            "Toggle secret",
                                        )
                                    }
                                    IconButton(onClick = { customFields.removeAt(idx) }) {
                                        Icon(Icons.Filled.Delete, "Remove")
                                    }
                                }
                            }
                            OutlinedButton(
                                onClick = { customFields.add(Triple("", "", false)) },
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Icon(Icons.Filled.Add, null, Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Add Custom Field")
                            }
                        }
                    }

                    SettingsGroup("Markdown Notes") {
                        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                FilterChip(
                                    selected = !notesPreviewTab,
                                    onClick = { notesPreviewTab = false },
                                    label = { Text("Edit Markdown") },
                                )
                                FilterChip(
                                    selected = notesPreviewTab,
                                    onClick = { notesPreviewTab = true },
                                    label = { Text("Preview") },
                                )
                            }
                            if (notesPreviewTab) {
                                CipherMarkdownText(
                                    text = notes,
                                    onCopyCode = { lbl, txt ->
                                        ClipboardUtil.copy(context, lbl, txt, false, clearSeconds)
                                        scope.launch { snackbar.showSnackbar("$lbl copied") }
                                    },
                                )
                            } else {
                                OutlinedTextField(
                                    value = notes,
                                    onValueChange = { notes = it },
                                    label = { Text("Markdown") },
                                    minLines = 6,
                                    textStyle = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace),
                                    modifier = Modifier.fillMaxWidth(),
                                )
                            }
                        }
                    }

                    if (existing != null) {
                        AttachmentsGroup(
                            attachments = existing.activeAttachments(),
                            onAttachClick = { attachLauncher.launch(arrayOf("*/*")) },
                            onExportClick = { att ->
                                pendingExportAtt = att
                                exportAttLauncher.launch(att.filename)
                            },
                            onRemoveClick = { key -> vm.removeAttachment(existing.id, key) },
                        )
                    } else {
                        SettingsGroup("Attachments (< 1 MB)") {
                            Text(
                                "Save card first to attach files (< 1 MB).",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(16.dp),
                            )
                        }
                    }
                }
            } else if (existing != null) {
                var revealPassword by remember { mutableStateOf(false) }
                Column(
                    Modifier
                        .fillMaxSize()
                        .padding(pad)
                        .verticalScroll(rememberScrollState())
                        .padding(bottom = 32.dp),
                ) {
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 18.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        CardBadge(existing.kind.value, existing.iconColor.value, existing.title.value, size = 56)
                        Spacer(Modifier.width(16.dp))
                        Column(Modifier.weight(1f)) {
                            Text(
                                existing.title.value.ifBlank { "Untitled" },
                                style = MaterialTheme.typography.titleLarge,
                            )
                            if (existing.folder.value.isNotBlank()) {
                                Text(
                                    existing.folder.value,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.primary,
                                    fontWeight = FontWeight.Medium,
                                )
                            }
                        }
                    }

                    if (existing.tags.value.isNotEmpty()) {
                        FlowRow(
                            Modifier.padding(horizontal = 18.dp, vertical = 4.dp),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            for (tag in existing.tags.value) {
                                AssistChip(onClick = {}, label = { Text("#$tag") })
                            }
                        }
                    }

                    if (existing.kind.value == CardKind.Login) {
                        val totpCfg = existing.totp.value
                        if (totpCfg != null) {
                            var nowSec by remember(totpCfg) { mutableStateOf(System.currentTimeMillis() / 1000L) }
                            androidx.compose.runtime.LaunchedEffect(totpCfg) {
                                while (true) {
                                    nowSec = System.currentTimeMillis() / 1000L
                                    kotlinx.coroutines.delay(1000L)
                                }
                            }
                            val totpCode = remember(totpCfg, nowSec) {
                                runCatching { org.cipherdeck.android.core.TotpGenerator.generate(totpCfg, nowSec) }.getOrNull()
                            }
                            if (totpCode != null) {
                                SettingsGroup("Two-Factor Auth (TOTP)") {
                                    Row(
                                        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Column(Modifier.weight(1f)) {
                                            Text(
                                                totpCode.code,
                                                style = MaterialTheme.typography.headlineSmall,
                                                fontFamily = FontFamily.Monospace,
                                                fontWeight = FontWeight.Bold,
                                            )
                                            Text(
                                                "Expires in ${totpCode.remainingSeconds}s",
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            )
                                        }
                                        IconButton(onClick = {
                                            ClipboardUtil.copy(context, "TOTP code", totpCode.code, true, clearSeconds)
                                            scope.launch { snackbar.showSnackbar("TOTP code copied") }
                                        }) {
                                            Icon(Icons.Filled.ContentCopy, "Copy TOTP")
                                        }
                                    }
                                }
                            }
                        }
                        SettingsGroup("Credentials") {
                            if (existing.username.value.isNotBlank()) {
                                CopyableFieldRow("Username", existing.username.value) {
                                    ClipboardUtil.copy(context, "Username", existing.username.value, false, clearSeconds)
                                    scope.launch { snackbar.showSnackbar("Username copied") }
                                }
                                SettingsDivider(16)
                            }
                            if (existing.email.value.isNotBlank()) {
                                CopyableFieldRow("Email", existing.email.value) {
                                    ClipboardUtil.copy(context, "Email", existing.email.value, false, clearSeconds)
                                    scope.launch { snackbar.showSnackbar("Email copied") }
                                }
                                SettingsDivider(16)
                            }
                            if (existing.password.value.isNotBlank()) {
                                Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Column(Modifier.weight(1f)) {
                                            Text("Password", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                            Spacer(Modifier.height(2.dp))
                                            Text(
                                                if (revealPassword) existing.password.value else "•".repeat(minOf(existing.password.value.length, 16)),
                                                fontFamily = FontFamily.Monospace,
                                                fontSize = 15.sp,
                                            )
                                        }
                                        IconButton(onClick = { revealPassword = !revealPassword }) {
                                            Icon(if (revealPassword) Icons.Filled.VisibilityOff else Icons.Filled.Visibility, "Reveal")
                                        }
                                        IconButton(onClick = {
                                            ClipboardUtil.copy(context, "Password", existing.password.value, true, clearSeconds)
                                            scope.launch { snackbar.showSnackbar("Password copied") }
                                        }) { Icon(Icons.Filled.ContentCopy, "Copy") }
                                    }
                                    Spacer(Modifier.height(4.dp))
                                    val ent = PasswordGen.estimateEntropyBits(existing.password.value)
                                    StrengthBadge(PasswordGen.strengthFromEntropy(ent), ent)
                                }
                            }
                            if (existing.url.value.isNotBlank()) {
                                SettingsDivider(16)
                                Row(
                                    Modifier
                                        .fillMaxWidth()
                                        .clickable {
                                            ClipboardUtil.copy(context, "URL", existing.url.value, false, clearSeconds)
                                            scope.launch { snackbar.showSnackbar("URL copied") }
                                        }
                                        .padding(horizontal = 16.dp, vertical = 12.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Column(Modifier.weight(1f)) {
                                        Text("URL", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                        Text(existing.url.value, color = MaterialTheme.colorScheme.primary)
                                    }
                                    IconButton(onClick = {
                                        val raw = existing.url.value.trim()
                                        val full = if (raw.contains("://")) raw else "https://$raw"
                                        runCatching {
                                            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(full)))
                                        }
                                    }) { Icon(Icons.Filled.OpenInBrowser, "Open URL") }
                                }
                            }
                        }
                    }

                    if (existing.customFields.isNotEmpty()) {
                        SettingsGroup("Custom Fields") {
                            existing.customFields.entries.forEachIndexed { idx, (name, field) ->
                                if (idx > 0) SettingsDivider(16)
                                var reveal by remember(name) { mutableStateOf(!field.value.secret) }
                                Row(
                                    Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 16.dp, vertical = 12.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Column(Modifier.weight(1f)) {
                                        Text(name, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                        Text(
                                            if (reveal) field.value.value else "••••••••",
                                            fontFamily = if (field.value.secret) FontFamily.Monospace else FontFamily.Default,
                                        )
                                    }
                                    if (field.value.secret) {
                                        IconButton(onClick = { reveal = !reveal }) {
                                            Icon(if (reveal) Icons.Filled.VisibilityOff else Icons.Filled.Visibility, "Reveal")
                                        }
                                    }
                                    IconButton(onClick = {
                                        ClipboardUtil.copy(context, name, field.value.value, field.value.secret, clearSeconds)
                                        scope.launch { snackbar.showSnackbar("$name copied") }
                                    }) { Icon(Icons.Filled.ContentCopy, "Copy") }
                                }
                            }
                        }
                    }

                    if (existing.kind.value == CardKind.Note || existing.notesMarkdown.value.isNotBlank()) {
                        SettingsGroup("Notes") {
                            CipherMarkdownText(
                                text = existing.notesMarkdown.value,
                                modifier = Modifier.padding(16.dp),
                                onCopyCode = { lbl, txt ->
                                    ClipboardUtil.copy(context, lbl, txt, false, clearSeconds)
                                    scope.launch { snackbar.showSnackbar("$lbl copied") }
                                },
                                onToggleTask = { idx, checked ->
                                    vm.toggleTaskInCard(existing.id, idx, checked)
                                },
                                onCardLinkClick = onNavigateToCardByTitle,
                            )
                        }
                    }

                    AttachmentsGroup(
                        attachments = existing.activeAttachments(),
                        onAttachClick = { attachLauncher.launch(arrayOf("*/*")) },
                        onExportClick = { att ->
                            pendingExportAtt = att
                            exportAttLauncher.launch(att.filename)
                        },
                        onRemoveClick = { key -> vm.removeAttachment(existing.id, key) },
                    )

                    SettingsGroup("Metadata & History") {
                        SettingsRow(
                            icon = Icons.Filled.History,
                            tileColor = PastelTiles.teal,
                            title = "Revision History",
                            subtitle = "${existing.totalRevisions()} saved field revisions • Last edited by ${existing.title.authorDevice}",
                            onClick = { showHistoryDialog = true },
                        )
                    }
                }
            }
        }
    }

    if (showGenSheet) {
        ModalBottomSheet(onDismissRequest = { showGenSheet = false }) {
            Box(Modifier.height(560.dp)) {
                PasswordGenScreen(
                    onBack = { showGenSheet = false },
                    onUsePassword = { pw ->
                        password = pw
                        showGenSheet = false
                    },
                    clearClipboardSeconds = clearSeconds,
                )
            }
        }
    }

    if (confirmDelete && existing != null) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text(if (existing.isDeleted()) "Permanently Delete?" else "Move to Trash?") },
            text = {
                Text(
                    if (existing.isDeleted()) "This permanently removes \"${existing.title.value}\" from the vault."
                    else "Move \"${existing.title.value}\" to Trash? You can restore it later.",
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    confirmDelete = false
                    if (existing.isDeleted()) vm.purgeCard(existing.id) else vm.deleteCard(existing.id)
                    onBack()
                }) { Text("Delete", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { confirmDelete = false }) { Text("Cancel") }
            },
        )
    }

    if (showHistoryDialog && existing != null) {
        val df = remember { DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT) }
        AlertDialog(
            onDismissRequest = { showHistoryDialog = false },
            title = { Text("Field Revision History") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    val sections = listOf(
                        "Title" to existing.title.history.map { "${it.value} (${it.authorDevice}, ${df.format(Date(it.hlc.unixMs))})" },
                        "Username" to existing.username.history.map { "${it.value} (${it.authorDevice}, ${df.format(Date(it.hlc.unixMs))})" },
                        "Password" to existing.password.history.map { "•••• (${it.authorDevice}, ${df.format(Date(it.hlc.unixMs))})" },
                        "Notes" to existing.notesMarkdown.history.map { "${it.value.take(40)}… (${it.authorDevice}, ${df.format(Date(it.hlc.unixMs))})" },
                    ).filter { it.second.isNotEmpty() }
                    if (sections.isEmpty()) {
                        Text("No prior revisions recorded yet.")
                    } else {
                        for ((label, items) in sections) {
                            Text(label, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.primary)
                            items.forEach { Text("• $it", style = MaterialTheme.typography.bodySmall) }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showHistoryDialog = false }) { Text("Close") }
            },
        )
    }
}

@Composable
private fun CopyableFieldRow(label: String, value: String, onCopy: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(onClick = onCopy)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(2.dp))
            Text(value, style = MaterialTheme.typography.bodyLarge)
        }
        IconButton(onClick = onCopy) {
            Icon(Icons.Filled.ContentCopy, "Copy $label")
        }
    }
}

@Composable
private fun AttachmentsGroup(
    attachments: List<Pair<String, AttachmentRef>>,
    onAttachClick: () -> Unit,
    onExportClick: (AttachmentRef) -> Unit,
    onRemoveClick: (String) -> Unit,
) {
    SettingsGroup("Attachments (< 1 MB)") {
        attachments.forEachIndexed { idx, (key, att) ->
            if (idx > 0) SettingsDivider(16)
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Filled.AttachFile, null, tint = MaterialTheme.colorScheme.primary)
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(att.filename, fontWeight = FontWeight.Medium)
                    Text(
                        formatAttachmentSize(att.size),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                IconButton(onClick = { onExportClick(att) }) {
                    Icon(Icons.Filled.Download, "Save / Export")
                }
                IconButton(onClick = { onRemoveClick(key) }) {
                    Icon(Icons.Filled.Delete, "Remove")
                }
            }
        }
        if (attachments.isNotEmpty()) SettingsDivider(16)
        Row(
            Modifier
                .fillMaxWidth()
                .clickable(onClick = onAttachClick)
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Filled.Add, null, tint = MaterialTheme.colorScheme.primary)
            Spacer(Modifier.width(10.dp))
            Text("Attach File", color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Medium)
        }
    }
}

private fun formatAttachmentSize(bytes: Long): String = when {
    bytes < 1024L -> "$bytes B"
    else -> String.format(java.util.Locale.US, "%.1f KB", bytes / 1024.0)
}
