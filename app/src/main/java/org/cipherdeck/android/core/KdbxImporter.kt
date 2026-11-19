package org.cipherdeck.android.core

import app.keemobile.kotpass.cryptography.EncryptedValue
import app.keemobile.kotpass.database.Credentials as KdbxCredentials
import app.keemobile.kotpass.database.KeePassDatabase
import app.keemobile.kotpass.database.decode
import app.keemobile.kotpass.models.Entry
import app.keemobile.kotpass.models.EntryValue
import app.keemobile.kotpass.models.Group
import java.io.InputStream
import java.util.UUID

object KdbxImporter {
    fun importKdbx(
        stream: InputStream,
        fallbackName: String,
        password: String?,
        keyfileBytes: ByteArray?,
        deviceName: String,
    ): Vault {
        val creds = when {
            !password.isNullOrEmpty() && keyfileBytes != null ->
                KdbxCredentials.from(EncryptedValue.fromString(password), keyfileBytes)
            !password.isNullOrEmpty() ->
                KdbxCredentials.from(EncryptedValue.fromString(password))
            keyfileBytes != null ->
                KdbxCredentials.from(keyfileBytes)
            else -> throw IllegalArgumentException("Password or keyfile required for KDBX import")
        }

        val db = KeePassDatabase.decode(stream, creds)
        val dbName = db.content.meta.name.takeIf { it.isNotBlank() } ?: fallbackName.ifBlank { "Imported Vault" }
        val vault = Vault.create(dbName, deviceName)
        val devId = vault.deviceId
        val recycleBinUuid = db.content.meta.recycleBinUuid

        val root = db.content.group
        for (entry in root.entries) {
            val card = convertEntry(entry, "", devId, deviceName)
            vault.cards[card.id] = card
        }
        for (sub in root.groups) {
            importGroup(sub, listOf(sub.name), devId, deviceName, recycleBinUuid, vault)
        }
        return vault
    }

    private fun importGroup(
        group: Group,
        path: List<String>,
        deviceId: UUID,
        deviceName: String,
        recycleBinUuid: UUID?,
        vault: Vault,
    ) {
        if (recycleBinUuid != null && group.uuid == recycleBinUuid) {
            for (entry in group.entries) {
                val card = convertEntry(entry, "", deviceId, deviceName)
                val mtime = entry.times?.lastModificationTime?.toEpochMilli() ?: System.currentTimeMillis()
                card.deleted = Hlc(mtime, 0, deviceId)
                vault.cards[card.id] = card
            }
            return
        }
        val folderStr = path.joinToString("/")
        for (entry in group.entries) {
            val card = convertEntry(entry, folderStr, deviceId, deviceName)
            vault.cards[card.id] = card
        }
        for (sub in group.groups) {
            importGroup(sub, path + sub.name, deviceId, deviceName, recycleBinUuid, vault)
        }
    }

    private fun convertEntry(
        entry: Entry,
        folderStr: String,
        deviceId: UUID,
        deviceName: String,
    ): Card {
        val mtime = entry.times?.lastModificationTime?.toEpochMilli() ?: System.currentTimeMillis()
        val ctime = entry.times?.creationTime?.toEpochMilli() ?: mtime
        val hlc = Hlc(mtime, 0, deviceId)

        val title = entry.fields.title?.content ?: ""
        val username = entry.fields.userName?.content ?: ""
        val password = entry.fields.password?.content ?: ""
        val url = entry.fields.url?.content ?: ""
        val notes = entry.fields.notes?.content ?: ""

        val kind = if (username.isEmpty() && password.isEmpty() && url.isEmpty() && notes.isNotEmpty()) {
            CardKind.Note
        } else {
            CardKind.Login
        }

        val card = Card(
            id = entry.uuid,
            kind = LwwField(kind, hlc, deviceName),
            title = LwwField(title, hlc, deviceName),
            username = LwwField(username, hlc, deviceName),
            password = LwwField(password, hlc, deviceName),
            email = LwwField("", hlc, deviceName),
            url = LwwField(url, hlc, deviceName),
            notesMarkdown = LwwField(notes, hlc, deviceName),
            folder = LwwField(folderStr, hlc, deviceName),
            tags = LwwField(entry.tags.toList(), hlc, deviceName),
            favorite = LwwField(false, hlc, deviceName),
            iconColor = LwwField("", hlc, deviceName),
            createdAtMs = ctime,
            deleted = null,
        )

        val standard = setOf("Title", "UserName", "Password", "URL", "Notes")
        for ((k, v) in entry.fields) {
            if (k in standard) continue
            val norm = k.trim().lowercase()
            if ((norm == "email" || norm == "e-mail" || norm == "e_mail") && card.email.value.isEmpty()) {
                card.email = LwwField(v.content, hlc, deviceName)
                continue
            }
            val secret = v is EntryValue.Encrypted
            card.customFields[k] = LwwField(CustomFieldValue(v.content, secret), hlc, deviceName)
        }
        return card
    }
}
