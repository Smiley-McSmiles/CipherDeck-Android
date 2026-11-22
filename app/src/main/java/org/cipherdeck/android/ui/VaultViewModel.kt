package org.cipherdeck.android.ui

import android.app.Application
import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.cipherdeck.android.core.AttachmentRef
import org.cipherdeck.android.core.Card
import org.cipherdeck.android.core.CardDraft
import org.cipherdeck.android.core.CardKind
import org.cipherdeck.android.core.CustomFieldValue
import org.cipherdeck.android.core.DraftCrypto
import org.cipherdeck.android.core.Hlc
import org.cipherdeck.android.core.KdbxImporter
import org.cipherdeck.android.core.LwwField
import org.cipherdeck.android.core.Vault
import org.cipherdeck.android.core.VaultCrypto
import org.cipherdeck.android.core.VaultMerge
import org.cipherdeck.android.data.SettingsStore
import org.cipherdeck.android.util.BiometricStore
import java.io.File
import java.security.SecureRandom
import java.util.UUID

data class KnownVault(
    val file: File,
    val name: String,
    val header: VaultCrypto.VaultHeaderInfo?,
)

data class OpenVaultState(
    val file: File,
    val vault: Vault,
    val creds: VaultCrypto.Credentials,
    val kdf: VaultCrypto.KdfParams,
    val signature: VaultCrypto.SignatureVerification,
    val revision: Long = 0L,
)

class VaultViewModel(app: Application) : AndroidViewModel(app) {
    val settings = SettingsStore(app)

    private val vaultsDir: File = File(app.filesDir, "vaults").apply { mkdirs() }

    private val _knownVaults = MutableStateFlow<List<KnownVault>>(emptyList())
    val knownVaults: StateFlow<List<KnownVault>> = _knownVaults.asStateFlow()

    private val _openVault = MutableStateFlow<OpenVaultState?>(null)
    val openVault: StateFlow<OpenVaultState?> = _openVault.asStateFlow()

    private val _busy = MutableStateFlow(false)
    val busy: StateFlow<Boolean> = _busy.asStateFlow()

    private val _error = MutableStateFlow<String?>(null)
    val error: StateFlow<String?> = _error.asStateFlow()

    private val _draft = MutableStateFlow<CardDraft?>(null)
    val draft: StateFlow<CardDraft?> = _draft.asStateFlow()

    private val saveMutex = Mutex()
    private val draftMutex = Mutex()

    private fun draftFileFor(vaultFile: File): File =
        File(vaultFile.parentFile, "${vaultFile.name}.draft")

    init {
        refreshKnownVaults()
    }

    fun clearError() {
        _error.value = null
    }

    fun refreshKnownVaults() {
        viewModelScope.launch(Dispatchers.IO) {
            val files = vaultsDir.listFiles { f -> f.isFile && f.name.endsWith(".cdeck") }
                ?.sortedByDescending { it.lastModified() }
                ?: emptyList()
            val list = files.map { f ->
                val header = runCatching {
                    VaultCrypto.peekHeader(f.readBytes().copyOfRange(0, minOf(f.length().toInt(), VaultCrypto.HEADER_LEN)))
                }.getOrNull()
                KnownVault(f, f.nameWithoutExtension, header)
            }
            _knownVaults.value = list
        }
    }

    private fun selectedKdf(): VaultCrypto.KdfParams =
        if (settings.get("security.kdf_preset") == "balanced") VaultCrypto.KdfParams.balanced()
        else VaultCrypto.KdfParams.strong()

    fun createVault(
        vaultName: String,
        password: String,
        keyfileBytes: ByteArray?,
        kdf: VaultCrypto.KdfParams = selectedKdf(),
        onDone: () -> Unit = {},
    ) {
        viewModelScope.launch {
            _busy.value = true
            _error.value = null
            try {
                val safeName = vaultName.trim().ifBlank { "My Vault" }
                    .replace(Regex("[^A-Za-z0-9._-]"), "_")
                var target = File(vaultsDir, "$safeName.cdeck")
                var n = 2
                while (target.exists()) {
                    target = File(vaultsDir, "${safeName}_$n.cdeck")
                    n++
                }
                val deviceName = settings.get("general.device_name").ifBlank { "Android" }
                val creds = VaultCrypto.Credentials(password, keyfileBytes)
                val vault = withContext(Dispatchers.IO) {
                    val v = Vault.create(vaultName.trim().ifBlank { "My Vault" }, deviceName)
                    VaultCrypto.saveVaultFile(target, v, creds, kdf)
                    v
                }
                settings.set("vault.last_file", target.absolutePath)
                _draft.value = null
                _openVault.value = OpenVaultState(
                    file = target,
                    vault = vault,
                    creds = creds,
                    kdf = kdf,
                    signature = VaultCrypto.SignatureVerification.VerifiedTrusted,
                )
                refreshKnownVaults()
                onDone()
            } catch (e: Exception) {
                _error.value = e.message ?: "Failed to create vault"
            } finally {
                _busy.value = false
            }
        }
    }

    fun unlockVault(file: File, password: String, keyfileBytes: ByteArray?, onDone: () -> Unit = {}) {
        viewModelScope.launch {
            _busy.value = true
            _error.value = null
            try {
                val creds = VaultCrypto.Credentials(password, keyfileBytes)
                val (dec, loadedDraft) = withContext(Dispatchers.IO) {
                    val d = VaultCrypto.decryptVault(file.readBytes(), creds)
                    val dr = DraftCrypto.loadDraftFile(draftFileFor(file), d.vault.signingSeed)
                    d to dr
                }
                settings.set("vault.last_file", file.absolutePath)
                _draft.value = loadedDraft
                _openVault.value = OpenVaultState(
                    file = file,
                    vault = dec.vault,
                    creds = creds,
                    kdf = dec.header.kdf,
                    signature = dec.signature,
                )
                onDone()
            } catch (e: Exception) {
                _error.value = e.message ?: "Failed to unlock vault"
            } finally {
                _busy.value = false
            }
        }
    }

    fun importExternalCdeck(uri: Uri, onImported: (File) -> Unit) {
        viewModelScope.launch {
            _busy.value = true
            _error.value = null
            try {
                val ctx = getApplication<Application>()
                val name = queryDisplayName(ctx, uri)
                    ?.let { if (it.endsWith(".cdeck", true)) it else "$it.cdeck" }
                    ?: "imported_${System.currentTimeMillis()}.cdeck"
                val dest = uniqueVaultFile(name)
                withContext(Dispatchers.IO) {
                    ctx.contentResolver.openInputStream(uri)?.use { inp ->
                        dest.outputStream().use { out -> inp.copyTo(out) }
                    } ?: error("Cannot read selected file")
                    val bytes = dest.readBytes()
                    VaultCrypto.peekHeader(bytes)
                }
                refreshKnownVaults()
                onImported(dest)
            } catch (e: Exception) {
                _error.value = e.message ?: "Invalid .cdeck file"
            } finally {
                _busy.value = false
            }
        }
    }

    fun importKdbx(
        kdbxUri: Uri,
        kdbxPassword: String?,
        kdbxKeyfileUri: Uri?,
        newVaultPassword: String,
        newVaultKeyfile: ByteArray?,
        onDone: () -> Unit,
    ) {
        viewModelScope.launch {
            _busy.value = true
            _error.value = null
            try {
                val ctx = getApplication<Application>()
                val deviceName = settings.get("general.device_name").ifBlank { "Android" }
                val kdf = selectedKdf()
                val creds = VaultCrypto.Credentials(newVaultPassword, newVaultKeyfile)
                val (target, vault) = withContext(Dispatchers.IO) {
                    val kfBytes = kdbxKeyfileUri?.let { u ->
                        ctx.contentResolver.openInputStream(u)?.use { it.readBytes() }
                    }
                    val displayName = queryDisplayName(ctx, kdbxUri)?.substringBeforeLast('.') ?: "KeePass Import"
                    val v = ctx.contentResolver.openInputStream(kdbxUri)?.use { stream ->
                        KdbxImporter.importKdbx(stream, displayName, kdbxPassword, kfBytes, deviceName)
                    } ?: error("Cannot open KDBX file")
                    val dest = uniqueVaultFile("${displayName.replace(Regex("[^A-Za-z0-9._-]"), "_")}.cdeck")
                    VaultCrypto.saveVaultFile(dest, v, creds, kdf)
                    dest to v
                }
                settings.set("vault.last_file", target.absolutePath)
                _draft.value = null
                _openVault.value = OpenVaultState(
                    file = target,
                    vault = vault,
                    creds = creds,
                    kdf = kdf,
                    signature = VaultCrypto.SignatureVerification.VerifiedTrusted,
                )
                refreshKnownVaults()
                onDone()
            } catch (e: Exception) {
                _error.value = e.message ?: "KeePass import failed"
            } finally {
                _busy.value = false
            }
        }
    }

    fun lockVault() {
        _openVault.value = null
        _draft.value = null
    }

    fun deleteKnownVault(file: File) {
        BiometricStore.clearWrappedPassword(getApplication(), file.absolutePath)
        file.delete()
        draftFileFor(file).delete()
        if (_openVault.value?.file == file) {
            _openVault.value = null
            _draft.value = null
        }
        refreshKnownVaults()
    }

    fun saveDraft(draft: CardDraft) {
        val cur = _openVault.value ?: return
        if (!draft.hasAnyInput()) return
        _draft.value = draft
        val file = draftFileFor(cur.file)
        val seed = cur.vault.signingSeed.copyOf()
        viewModelScope.launch(Dispatchers.IO) {
            draftMutex.withLock {
                runCatching {
                    DraftCrypto.saveDraftFile(file, draft, seed)
                }
            }
        }
    }

    fun clearDraft() {
        val cur = _openVault.value
        _draft.value = null
        if (cur != null) {
            val file = draftFileFor(cur.file)
            viewModelScope.launch(Dispatchers.IO) {
                draftMutex.withLock {
                    file.delete()
                }
            }
        }
    }

    fun mutateVault(action: (Vault) -> Unit) {
        val cur = _openVault.value ?: return
        action(cur.vault)
        val snapshot = cur.vault.deepCopy()
        val nextRev = cur.revision + 1
        _openVault.value = cur.copy(
            signature = VaultCrypto.SignatureVerification.VerifiedTrusted,
            revision = nextRev,
        )
        viewModelScope.launch(Dispatchers.IO) {
            saveMutex.withLock {
                try {
                    VaultCrypto.saveVaultFile(cur.file, snapshot, cur.creds, cur.kdf)
                } catch (e: Exception) {
                    _error.value = "Failed to save vault: ${e.message}"
                }
            }
        }
    }

    fun saveCardEdits(
        cardId: UUID?,
        kind: CardKind,
        title: String,
        username: String,
        password: String,
        email: String,
        url: String,
        folder: String,
        tags: List<String>,
        iconColor: String,
        favorite: Boolean,
        notesMarkdown: String,
        customFields: List<Triple<String, String, Boolean>>,
    ): UUID? {
        var resultId: UUID? = cardId
        mutateVault { vault ->
            val devId = vault.deviceId
            val devName = vault.deviceName
            val card = if (cardId != null) {
                vault.cards[cardId] ?: Card.new(kind, devId, devName, title).also {
                    vault.cards[it.id] = it
                    resultId = it.id
                }
            } else {
                Card.new(kind, devId, devName, title).also {
                    vault.cards[it.id] = it
                    resultId = it.id
                }
            }
            card.kind.set(kind, devId, devName)
            card.title.set(title.ifBlank { "Untitled" }, devId, devName)
            card.username.set(username, devId, devName)
            card.password.set(password, devId, devName)
            card.email.set(email, devId, devName)
            card.url.set(url, devId, devName)
            card.folder.set(folder.trim(), devId, devName)
            card.tags.set(tags.map { it.trim() }.filter { it.isNotEmpty() }.distinct(), devId, devName)
            card.iconColor.set(iconColor, devId, devName)
            card.favorite.set(favorite, devId, devName)
            card.notesMarkdown.set(notesMarkdown, devId, devName)

            val newKeys = customFields.map { it.first.trim() }.filter { it.isNotEmpty() }.toSet()
            card.customFields.keys.retainAll(newKeys)
            for ((k, v, secret) in customFields) {
                val key = k.trim()
                if (key.isEmpty()) continue
                val existing = card.customFields[key]
                val cfVal = CustomFieldValue(v, secret)
                if (existing != null) {
                    existing.set(cfVal, devId, devName)
                } else {
                    card.customFields[key] = LwwField(cfVal, Hlc.now(devId), devName)
                }
            }
        }
        if (cardId == null) {
            clearDraft()
        }
        return resultId
    }

    fun toggleTaskInCard(cardId: UUID, taskIdx: Int, checked: Boolean) {
        mutateVault { vault ->
            val card = vault.cards[cardId] ?: return@mutateVault
            val updated = toggleMarkdownTaskAtIndex(card.notesMarkdown.value, taskIdx, checked)
            if (updated != card.notesMarkdown.value) {
                card.notesMarkdown.set(updated, vault.deviceId, vault.deviceName)
            }
        }
    }

    fun toggleFavorite(cardId: UUID) = toggleFavorites(listOf(cardId))

    fun toggleFavorites(cardIds: List<UUID>) {
        if (cardIds.isEmpty()) return
        mutateVault { vault ->
            for (id in cardIds) {
                val card = vault.cards[id] ?: continue
                card.favorite.set(!card.favorite.value, vault.deviceId, vault.deviceName)
            }
        }
    }

    fun deleteCard(cardId: UUID) = deleteCards(listOf(cardId))

    fun deleteCards(cardIds: List<UUID>) {
        if (cardIds.isEmpty()) return
        mutateVault { vault ->
            for (id in cardIds) {
                vault.cards[id]?.markDeleted(vault.deviceId)
            }
        }
    }

    fun restoreCard(cardId: UUID) = restoreCards(listOf(cardId))

    fun restoreCards(cardIds: List<UUID>) {
        if (cardIds.isEmpty()) return
        mutateVault { vault ->
            for (id in cardIds) {
                vault.cards[id]?.restore(vault.deviceId, vault.deviceName)
            }
        }
    }

    fun purgeCard(cardId: UUID) = purgeCards(listOf(cardId))

    fun purgeCards(cardIds: List<UUID>) {
        if (cardIds.isEmpty()) return
        mutateVault { vault ->
            for (id in cardIds) {
                vault.cards.remove(id)
            }
            vault.gcBlobs()
        }
    }

    fun addAttachment(cardId: UUID, uri: Uri) {
        viewModelScope.launch {
            try {
                val ctx = getApplication<Application>()
                val (name, bytes) = withContext(Dispatchers.IO) {
                    val fn = queryDisplayName(ctx, uri) ?: "attachment.bin"
                    val data = ctx.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                        ?: error("Unable to read attachment")
                    fn to data
                }
                mutateVault { vault ->
                    val card = vault.cards[cardId] ?: return@mutateVault
                    val hex = vault.storeBlob(bytes)
                    val ref = AttachmentRef(hex, name, bytes.size.toLong())
                    val existing = card.attachments[name]
                    if (existing != null) {
                        existing.set(ref, vault.deviceId, vault.deviceName)
                    } else {
                        card.attachments[name] = LwwField(ref, Hlc.now(vault.deviceId), vault.deviceName)
                    }
                }
            } catch (e: Exception) {
                _error.value = e.message ?: "Failed to attach file"
            }
        }
    }

    fun removeAttachment(cardId: UUID, key: String) {
        mutateVault { vault ->
            vault.cards[cardId]?.attachments?.remove(key)
            vault.gcBlobs()
        }
    }

    fun exportAttachment(att: AttachmentRef, destUri: Uri, onDone: () -> Unit) {
        val cur = _openVault.value ?: return
        val bytes = cur.vault.blobs[att.blake3Hex] ?: return
        viewModelScope.launch(Dispatchers.IO) {
            try {
                getApplication<Application>().contentResolver.openOutputStream(destUri)?.use {
                    it.write(bytes)
                }
                withContext(Dispatchers.Main) { onDone() }
            } catch (e: Exception) {
                _error.value = e.message ?: "Export failed"
            }
        }
    }

    fun exportVaultBackup(destUri: Uri, onDone: () -> Unit) {
        val cur = _openVault.value ?: return
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val bytes = VaultCrypto.encryptVault(cur.vault, cur.creds, cur.kdf)
                getApplication<Application>().contentResolver.openOutputStream(destUri)?.use {
                    it.write(bytes)
                }
                withContext(Dispatchers.Main) { onDone() }
            } catch (e: Exception) {
                _error.value = e.message ?: "Backup export failed"
            }
        }
    }

    fun changeMasterCredentials(newPassword: String, newKeyfile: ByteArray?, newKdf: VaultCrypto.KdfParams, onDone: () -> Unit) {
        val cur = _openVault.value ?: return
        viewModelScope.launch {
            _busy.value = true
            try {
                val newCreds = VaultCrypto.Credentials(newPassword, newKeyfile)
                withContext(Dispatchers.IO) {
                    VaultCrypto.saveVaultFile(cur.file, cur.vault, newCreds, newKdf)
                }
                BiometricStore.clearWrappedPassword(getApplication(), cur.file.absolutePath)
                _openVault.value = cur.copy(creds = newCreds, kdf = newKdf, revision = cur.revision + 1)
                onDone()
            } catch (e: Exception) {
                _error.value = e.message ?: "Failed to update credentials"
            } finally {
                _busy.value = false
            }
        }
    }

    fun saveMergedVault(
        outcome: VaultMerge.MergeOutcome,
        password: String,
        keyfileBytes: ByteArray?,
        replaceCurrent: Boolean,
        onDone: () -> Unit,
    ) {
        viewModelScope.launch {
            _busy.value = true
            try {
                val kdf = selectedKdf()
                val creds = VaultCrypto.Credentials(password, keyfileBytes)
                val target = if (replaceCurrent && _openVault.value != null) {
                    _openVault.value!!.file
                } else {
                    uniqueVaultFile("${outcome.merged.vaultName.value.replace(Regex("[^A-Za-z0-9._-]"), "_")}.cdeck")
                }
                withContext(Dispatchers.IO) {
                    VaultCrypto.saveVaultFile(target, outcome.merged, creds, kdf)
                }
                settings.set("vault.last_file", target.absolutePath)
                _draft.value = null
                _openVault.value = OpenVaultState(
                    file = target,
                    vault = outcome.merged,
                    creds = creds,
                    kdf = kdf,
                    signature = VaultCrypto.SignatureVerification.VerifiedTrusted,
                )
                refreshKnownVaults()
                onDone()
            } catch (e: Exception) {
                _error.value = e.message ?: "Failed to save merged vault"
            } finally {
                _busy.value = false
            }
        }
    }

    fun generateRandomKeyfile(destUri: Uri, onGenerated: (ByteArray) -> Unit) {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val bytes = ByteArray(64).also { SecureRandom().nextBytes(it) }
                getApplication<Application>().contentResolver.openOutputStream(destUri)?.use {
                    it.write(bytes)
                }
                withContext(Dispatchers.Main) { onGenerated(bytes) }
            } catch (e: Exception) {
                _error.value = e.message ?: "Failed to generate keyfile"
            }
        }
    }

    private fun uniqueVaultFile(name: String): File {
        val base = name.removeSuffix(".cdeck").ifBlank { "vault" }
        var f = File(vaultsDir, "$base.cdeck")
        var n = 2
        while (f.exists()) {
            f = File(vaultsDir, "${base}_$n.cdeck")
            n++
        }
        return f
    }

    private fun queryDisplayName(ctx: Context, uri: Uri): String? =
        ctx.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        }
}
