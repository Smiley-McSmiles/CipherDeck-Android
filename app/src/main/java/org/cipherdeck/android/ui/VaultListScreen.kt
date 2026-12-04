package org.cipherdeck.android.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.MergeType
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Password
import androidx.compose.material.icons.filled.RestoreFromTrash
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Key
import androidx.compose.material.icons.outlined.MergeType
import androidx.compose.material.icons.outlined.Password
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.ScaffoldDefaults
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.TextButton
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import org.cipherdeck.android.core.Card
import org.cipherdeck.android.core.CardDraft
import org.cipherdeck.android.core.CardKind
import org.cipherdeck.android.core.VaultCrypto
import org.cipherdeck.android.util.ClipboardUtil
import java.util.UUID

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun VaultListScreen(
    vm: VaultViewModel,
    state: OpenVaultState,
    draft: CardDraft? = null,
    onOpenCard: (UUID) -> Unit,
    onCreateCard: (CardKind) -> Unit,
    onOpenDraft: (CardDraft) -> Unit = {},
    onDiscardDraft: () -> Unit = {},
    onOpenGenerator: () -> Unit,
    onOpenMerge: () -> Unit,
    onOpenSettings: () -> Unit,
) {
    val context = LocalContext.current
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()

    var searchMode by remember { mutableStateOf(false) }
    var search by remember { mutableStateOf("") }
    var filter by remember { mutableStateOf("all") } // all, logins, notes, favorites, weak, trash
    var sortBy by remember { mutableStateOf("title") } // title, modified, strength
    var folderFilter by remember { mutableStateOf<String?>(null) }
    var showFolderSheet by remember { mutableStateOf(false) }
    var overflowMenu by remember { mutableStateOf(false) }
    var addSheet by remember { mutableStateOf(false) }
    var selectedIds by remember { mutableStateOf<Set<UUID>>(emptySet()) }
    var confirmBulkDelete by remember { mutableStateOf(false) }
    val selectionMode = selectedIds.isNotEmpty()

    val clearSeconds = vm.settings.int("security.clipboard_clear_seconds", 30)

    val folders = remember(state.revision, state.vault.cards.size) { state.vault.folders() }

    val cards = remember(state.revision, state.vault.cards.size, filter, sortBy, folderFilter, search) {
        val base = if (filter == "trash") state.vault.trashedCards() else state.vault.activeCards()
        base.filter { c ->
            val typeMatch = when (filter) {
                "logins" -> c.kind.value == CardKind.Login
                "notes" -> c.kind.value == CardKind.Note
                "favorites" -> c.favorite.value
                "weak" -> c.kind.value == CardKind.Login && c.password.value.isNotEmpty() &&
                    org.cipherdeck.android.core.PasswordGen.estimateEntropyBits(c.password.value) < 50.0
                else -> true
            }
            val folderMatch = folderFilter == null || c.folder.value.trim() == folderFilter
            val q = search.trim()
            val searchMatch = q.isEmpty() ||
                c.title.value.contains(q, true) ||
                c.username.value.contains(q, true) ||
                c.email.value.contains(q, true) ||
                c.url.value.contains(q, true) ||
                c.folder.value.contains(q, true) ||
                c.tags.value.any { it.contains(q, true) } ||
                c.notesMarkdown.value.contains(q, true)
            typeMatch && folderMatch && searchMatch
        }.sortedWith(
            when (sortBy) {
                "modified" -> compareByDescending<Card> { it.favorite.value }.thenByDescending { it.maxHlc().unixMs }
                "strength" -> compareByDescending<Card> { it.favorite.value }.thenBy {
                    if (it.kind.value == CardKind.Login) org.cipherdeck.android.core.PasswordGen.estimateEntropyBits(it.password.value) else 999.0
                }
                else -> compareByDescending<Card> { it.favorite.value }.thenBy { it.title.value.lowercase() }
            }
        )
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        contentWindowInsets = ScaffoldDefaults.contentWindowInsets.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Top),
        snackbarHost = { CipherSnackbarHost(snackbar) },
        topBar = {
            if (selectionMode) {
                TopAppBar(
                    colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
                    navigationIcon = {
                        IconButton(onClick = { selectedIds = emptySet() }) {
                            Icon(Icons.Filled.Close, "Clear selection")
                        }
                    },
                    title = { Text("${selectedIds.size} selected", fontWeight = FontWeight.SemiBold) },
                    actions = {
                        if (filter == "trash") {
                            IconButton(onClick = {
                                val ids = selectedIds.toList()
                                vm.restoreCards(ids)
                                selectedIds = emptySet()
                            }) { Icon(Icons.Filled.RestoreFromTrash, "Restore") }
                        } else {
                            IconButton(onClick = {
                                val ids = selectedIds.toList()
                                vm.toggleFavorites(ids)
                                selectedIds = emptySet()
                            }) { Icon(Icons.Filled.Star, "Toggle favorite") }
                        }
                        IconButton(onClick = {
                            confirmBulkDelete = true
                        }) { Icon(Icons.Filled.Delete, "Delete") }
                    },
                )
            } else {
                TopAppBar(
                    colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
                    title = {
                        Column {
                            Text(
                                state.vault.vaultName.value.ifBlank { "CipherDeck" },
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            val (sigLabel, sigColor) = when (state.signature) {
                                VaultCrypto.SignatureVerification.VerifiedTrusted ->
                                    (if (state.vault.formatVersion >= 2) "PQ Hybrid Verified" else "Ed25519 Verified") to Color(0xFF2EC27E)
                                VaultCrypto.SignatureVerification.VerifiedUnknownDevice ->
                                    "New Device Signature" to Color(0xFFE5A50A)
                                VaultCrypto.SignatureVerification.InvalidSignature ->
                                    "INVALID SIGNATURE" to Color(0xFFE01B24)
                                VaultCrypto.SignatureVerification.Unsigned ->
                                    "Unsigned" to MaterialTheme.colorScheme.onSurfaceVariant
                            }
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Filled.VerifiedUser, null, Modifier.size(12.dp), tint = sigColor)
                                Spacer(Modifier.width(4.dp))
                                Text(sigLabel, fontSize = 11.sp, color = sigColor, fontWeight = FontWeight.Medium)
                            }
                        }
                    },
                    actions = {
                        IconButton(onClick = {
                            searchMode = !searchMode
                            if (!searchMode) search = ""
                        }) { Icon(Icons.Filled.Search, "Search") }
                        IconButton(onClick = { vm.lockVault() }) {
                            Icon(Icons.Filled.Lock, "Lock Vault")
                        }
                        Box {
                            IconButton(onClick = { overflowMenu = true }) {
                                Icon(Icons.Filled.MoreVert, "Menu")
                            }
                            DropdownMenu(expanded = overflowMenu, onDismissRequest = { overflowMenu = false }) {
                                DropdownMenuItem(
                                    text = { Text("Password Generator") },
                                    leadingIcon = { Icon(Icons.Filled.Password, null) },
                                    onClick = { overflowMenu = false; onOpenGenerator() },
                                )
                                DropdownMenuItem(
                                    text = { Text("Merge Vaults") },
                                    leadingIcon = { Icon(Icons.Filled.MergeType, null) },
                                    onClick = { overflowMenu = false; onOpenMerge() },
                                )
                                DropdownMenuItem(
                                    text = { Text("Settings & About") },
                                    leadingIcon = { Icon(Icons.Filled.Settings, null) },
                                    onClick = { overflowMenu = false; onOpenSettings() },
                                )
                            }
                        }
                    },
                )
            }
        },
        floatingActionButton = {
            if (!selectionMode) {
                FloatingActionButton(
                    onClick = { addSheet = true },
                    modifier = Modifier.navigationBarsPadding(),
                    shape = CircleShape,
                    containerColor = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary,
                ) {
                    Icon(Icons.Filled.Add, "New Entry")
                }
            }
        },
    ) { pad ->
        Column(
            Modifier
                .fillMaxSize()
                .padding(pad),
        ) {
            AnimatedVisibility(
                visible = searchMode,
                enter = expandVertically() + fadeIn(),
                exit = shrinkVertically() + fadeOut(),
            ) {
                Box(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp)) {
                    OutlinedTextField(
                        value = search,
                        onValueChange = { search = it },
                        placeholder = { Text("Search cards, usernames, tags, notes…") },
                        leadingIcon = { Icon(Icons.Filled.Search, null) },
                        trailingIcon = {
                            IconButton(onClick = { searchMode = false; search = "" }) {
                                Icon(Icons.Filled.Close, "Close search")
                            }
                        },
                        singleLine = true,
                        shape = CircleShape,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }

            Row(
                Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 12.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val chips = listOf(
                    "all" to "All",
                    "logins" to "Logins",
                    "notes" to "Notes",
                    "favorites" to "Favorites",
                    "weak" to "Weak",
                    "trash" to "Trash",
                )
                for ((k, label) in chips) {
                    FilterChip(
                        selected = filter == k,
                        onClick = { filter = k },
                        label = { Text(label) },
                    )
                }
                FilterChip(
                    selected = sortBy != "title",
                    onClick = {
                        sortBy = when (sortBy) {
                            "title" -> "modified"
                            "modified" -> "strength"
                            else -> "title"
                        }
                    },
                    label = {
                        Text(
                            when (sortBy) {
                                "modified" -> "Sort: Modified"
                                "strength" -> "Sort: Strength"
                                else -> "Sort: Title"
                            },
                        )
                    },
                )
                if (folders.isNotEmpty()) {
                    FilterChip(
                        selected = folderFilter != null,
                        onClick = { showFolderSheet = true },
                        leadingIcon = { Icon(Icons.Filled.Folder, null, Modifier.size(16.dp)) },
                        label = { Text(folderFilter ?: "Folders") },
                    )
                }
            }

            val showDraft = draft != null &&
                filter != "trash" &&
                filter != "favorites" &&
                folderFilter == null &&
                (filter == "all" ||
                    (filter == "logins" && draft.kind == CardKind.Login) ||
                    (filter == "notes" && draft.kind == CardKind.Note)) &&
                (search.isBlank() ||
                    draft.title.contains(search.trim(), true) ||
                    draft.username.contains(search.trim(), true) ||
                    draft.email.contains(search.trim(), true) ||
                    draft.notes.contains(search.trim(), true))

            if (cards.isEmpty() && !showDraft) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(24.dp)) {
                        Icon(
                            if (filter == "trash") Icons.Filled.DeleteOutline else Icons.Filled.Key,
                            null,
                            Modifier.size(48.dp),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f),
                        )
                        Spacer(Modifier.height(10.dp))
                        Text(
                            if (filter == "trash") "Trash is empty" else "No cards yet",
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        if (filter != "trash" && search.isBlank()) {
                            Spacer(Modifier.height(4.dp))
                            Text(
                                "Tap + to add a login or Markdown note.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            } else {
                val navBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(top = 4.dp, bottom = 88.dp + navBottom),
                ) {
                    if (showDraft) {
                        val activeDraft = draft!!
                        item(key = "draft_card") {
                            DraftCardRow(
                                draft = activeDraft,
                                onClick = { onOpenDraft(activeDraft) },
                                onDiscard = onDiscardDraft,
                            )
                        }
                    }
                    items(cards, key = { it.id }) { card ->
                        CardListRow(
                            card = card,
                            selected = card.id in selectedIds,
                            onClick = {
                                if (selectionMode) {
                                    selectedIds = if (card.id in selectedIds) selectedIds - card.id else selectedIds + card.id
                                } else {
                                    onOpenCard(card.id)
                                }
                            },
                            onLongClick = {
                                selectedIds = if (card.id in selectedIds) selectedIds - card.id else selectedIds + card.id
                            },
                            onCopyUsername = {
                                val user = card.username.value.ifBlank { card.email.value }
                                if (user.isNotEmpty()) {
                                    ClipboardUtil.copy(context, "Username", user, false, clearSeconds)
                                    scope.launch { snackbar.showSnackbar("Username copied for ${card.title.value}") }
                                }
                            },
                            onCopyPassword = {
                                val pw = card.password.value
                                if (pw.isNotEmpty()) {
                                    ClipboardUtil.copy(context, "Password", pw, true, clearSeconds)
                                    scope.launch { snackbar.showSnackbar("Password copied for ${card.title.value}") }
                                }
                            },
                            onCopyNote = {
                                val note = card.notesMarkdown.value
                                if (note.isNotEmpty()) {
                                    ClipboardUtil.copy(context, "Note", note, false, clearSeconds)
                                    scope.launch { snackbar.showSnackbar("Note copied for ${card.title.value}") }
                                }
                            },
                        )
                    }
                }
            }
        }
    }

    if (addSheet) {
        ModalBottomSheet(
            onDismissRequest = { addSheet = false },
            dragHandle = { BottomSheetDefaults.DragHandle() },
        ) {
            Column(Modifier.padding(start = 20.dp, end = 20.dp, top = 4.dp, bottom = 28.dp)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    AddActionTile(Icons.Outlined.Key, "New Login", Modifier.weight(1f)) {
                        addSheet = false; onCreateCard(CardKind.Login)
                    }
                    AddActionTile(Icons.Outlined.Description, "New Note", Modifier.weight(1f)) {
                        addSheet = false; onCreateCard(CardKind.Note)
                    }
                }
                Spacer(Modifier.height(14.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    AddActionTile(Icons.Outlined.Password, "Generator", Modifier.weight(1f)) {
                        addSheet = false; onOpenGenerator()
                    }
                    AddActionTile(Icons.Outlined.MergeType, "Merge Vaults", Modifier.weight(1f)) {
                        addSheet = false; onOpenMerge()
                    }
                }
            }
        }
    }

    if (showFolderSheet) {
        ModalBottomSheet(onDismissRequest = { showFolderSheet = false }) {
            Column(Modifier.padding(bottom = 24.dp)) {
                Text(
                    "Filter by Folder",
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 10.dp),
                )
                SettingsGroup {
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("All Folders", Modifier.weight(1f))
                        if (folderFilter == null) Icon(Icons.Filled.Check, null, tint = MaterialTheme.colorScheme.primary)
                    }
                    Surface(
                        onClick = { folderFilter = null; showFolderSheet = false },
                        color = Color.Transparent,
                    ) {
                        Spacer(Modifier.fillMaxWidth().height(0.dp))
                    }
                }
                SettingsGroup {
                    Surface(onClick = { folderFilter = null; showFolderSheet = false }, color = Color.Transparent) {
                        Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text("All Folders", Modifier.weight(1f), fontWeight = FontWeight.Medium)
                            if (folderFilter == null) Icon(Icons.Filled.Check, null, tint = MaterialTheme.colorScheme.primary)
                        }
                    }
                    folders.forEach { folder ->
                        SettingsDivider(16)
                        Surface(onClick = { folderFilter = folder; showFolderSheet = false }, color = Color.Transparent) {
                            Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Filled.Folder, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.primary)
                                Spacer(Modifier.width(12.dp))
                                Text(folder, Modifier.weight(1f))
                                if (folderFilter == folder) Icon(Icons.Filled.Check, null, tint = MaterialTheme.colorScheme.primary)
                            }
                        }
                    }
                }
            }
        }
    }

    if (confirmBulkDelete && selectedIds.isNotEmpty()) {
        val count = selectedIds.size
        val inTrash = filter == "trash"
        AlertDialog(
            onDismissRequest = { confirmBulkDelete = false },
            title = { Text(if (inTrash) "Permanently Delete $count Cards?" else "Move $count Cards to Trash?") },
            text = {
                Text(
                    if (inTrash) "This permanently removes $count selected card(s) and propagates deletion across synced devices."
                    else "Move $count selected card(s) to Trash? You can restore them later.",
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    val ids = selectedIds.toList()
                    if (inTrash) vm.purgeCards(ids) else vm.deleteCards(ids)
                    selectedIds = emptySet()
                    confirmBulkDelete = false
                }) {
                    Text(if (inTrash) "Delete Permanently" else "Move to Trash", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmBulkDelete = false }) { Text("Cancel") }
            },
        )
    }
}

@Composable
private fun DraftCardRow(
    draft: CardDraft,
    onClick: () -> Unit,
    onDiscard: () -> Unit,
) {
    val draftRed = Color(0xFFE01B24)
    val kindLabel = if (draft.kind == CardKind.Login) "Login" else "Secure Note"
    val preview = when (draft.kind) {
        CardKind.Login -> draft.username.ifBlank { draft.email }.ifBlank { draft.url }
        CardKind.Note -> draft.notes.lineSequence().firstOrNull { it.isNotBlank() }
            ?.trim()?.removePrefix("#")?.trim() ?: ""
    }
    val subtitle = buildString {
        if (draft.title.isNotBlank()) {
            append(draft.title.trim())
            append(" • ")
        }
        append(kindLabel)
        if (preview.isNotBlank()) {
            append(" • ")
            append(preview)
        }
    }

    Surface(
        shape = RoundedCornerShape(20.dp),
        color = draftRed.copy(alpha = 0.12f),
        border = BorderStroke(1.dp, draftRed.copy(alpha = 0.45f)),
        tonalElevation = 0.dp,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 10.dp, vertical = 4.dp)
            .clickable(onClick = onClick),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = draftRed,
                modifier = Modifier.size(44.dp),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = if (draft.kind == CardKind.Login) Icons.Outlined.Key else Icons.Outlined.Description,
                        contentDescription = null,
                        tint = Color.White,
                        modifier = Modifier.size(22.dp),
                    )
                }
            }
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    text = "Draft",
                    color = draftRed,
                    fontWeight = FontWeight.Bold,
                    fontSize = 16.sp,
                    maxLines = 1,
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = draftRed.copy(alpha = 0.85f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            IconButton(onClick = onDiscard, modifier = Modifier.size(36.dp)) {
                Icon(
                    Icons.Filled.Close,
                    contentDescription = "Discard draft",
                    tint = draftRed.copy(alpha = 0.85f),
                    modifier = Modifier.size(19.dp),
                )
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun CardListRow(
    card: Card,
    selected: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    onCopyUsername: () -> Unit,
    onCopyPassword: () -> Unit,
    onCopyNote: () -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(20.dp),
        color = if (selected) MaterialTheme.colorScheme.primaryContainer else panelColor(),
        tonalElevation = 0.dp,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 10.dp, vertical = 3.dp)
            .combinedClickable(onClick = onClick, onLongClick = onLongClick),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            CardBadge(card.kind.value, card.iconColor.value, card.title.value, size = 44)
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = card.title.value.ifBlank { "Untitled" },
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 16.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    if (card.favorite.value) {
                        Spacer(Modifier.width(6.dp))
                        Icon(Icons.Filled.Star, null, Modifier.size(14.dp), tint = Color(0xFFE5A50A))
                    }
                }
                val sub = when (card.kind.value) {
                    CardKind.Login -> card.username.value.ifBlank { card.email.value }.ifBlank { card.url.value }
                    CardKind.Note -> card.notesMarkdown.value.lineSequence().firstOrNull { it.isNotBlank() }
                        ?.trim()?.removePrefix("#")?.trim() ?: ""
                }
                val folderPrefix = card.folder.value.trim().takeIf { it.isNotEmpty() }?.let { "[$it] " } ?: ""
                val displaySub = (folderPrefix + sub).ifBlank {
                    if (card.kind.value == CardKind.Login) "Login" else "Secure Note"
                }
                Text(
                    text = displaySub,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (card.kind.value == CardKind.Login) {
                val hasUsername = card.username.value.isNotBlank() || card.email.value.isNotBlank()
                val hasPassword = card.password.value.isNotEmpty()
                if (hasUsername) {
                    IconButton(onClick = onCopyUsername, modifier = Modifier.size(36.dp)) {
                        Icon(
                            Icons.Outlined.Person,
                            contentDescription = "Copy username",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(19.dp),
                        )
                    }
                }
                if (hasPassword) {
                    IconButton(onClick = onCopyPassword, modifier = Modifier.size(36.dp)) {
                        Icon(
                            Icons.Outlined.Key,
                            contentDescription = "Copy password",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(19.dp),
                        )
                    }
                }
            } else if (card.notesMarkdown.value.isNotEmpty()) {
                IconButton(onClick = onCopyNote, modifier = Modifier.size(36.dp)) {
                    Icon(
                        Icons.Filled.ContentCopy,
                        contentDescription = "Copy note",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(19.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun AddActionTile(
    icon: ImageVector,
    label: String,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(28.dp),
        color = panelColor(),
        tonalElevation = 0.dp,
        modifier = modifier.aspectRatio(1.25f),
    ) {
        Column(
            Modifier.fillMaxSize().padding(12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Icon(icon, null, Modifier.size(32.dp), tint = MaterialTheme.colorScheme.primary)
            Spacer(Modifier.height(10.dp))
            Text(
                label,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Medium,
                textAlign = TextAlign.Center,
            )
        }
    }
}
