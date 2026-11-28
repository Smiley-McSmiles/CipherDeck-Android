package org.cipherdeck.android.core

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.util.UUID

/**
 * Deterministic CBOR encoder/decoder matching `ciborium` + `serde` layout in CipherDeck `vault-core`.
 */
object CborCodec {

    fun encodeVaultSignable(vault: Vault): ByteArray {
        val w = Writer()
        w.writeMapHeader(7)
        w.writeText("format_version"); w.writeUInt(vault.formatVersion.toLong())
        w.writeText("vault_name"); writeLwwField(w, vault.vaultName) { w.writeText(it) }
        w.writeText("device_id"); writeUuid(w, vault.deviceId)
        w.writeText("device_name"); w.writeText(vault.deviceName)
        w.writeText("trusted_devices"); writeTrustedDevices(w, vault.trustedDevices)
        w.writeText("cards"); writeCards(w, vault.cards)
        w.writeText("blobs"); writeBlobs(w, vault.blobs)
        return w.toByteArray()
    }

    fun encodeVault(vault: Vault): ByteArray {
        val w = Writer()
        val syncCfg = vault.syncConfig
        w.writeMapHeader(if (syncCfg != null) 10 else 9)
        w.writeText("format_version"); w.writeUInt(vault.formatVersion.toLong())
        w.writeText("vault_name"); writeLwwField(w, vault.vaultName) { w.writeText(it) }
        w.writeText("device_id"); writeUuid(w, vault.deviceId)
        w.writeText("device_name"); w.writeText(vault.deviceName)
        w.writeText("signing_seed"); writeByteArrayAsIntArray(w, vault.signingSeed)
        w.writeText("trusted_devices"); writeTrustedDevices(w, vault.trustedDevices)
        w.writeText("cards"); writeCards(w, vault.cards)
        w.writeText("blobs"); writeBlobs(w, vault.blobs)
        w.writeText("snapshot_signature")
        val snap = vault.snapshotSignature
        if (snap == null) w.writeNull() else writeSnapshotSignature(w, snap)
        if (syncCfg != null) {
            w.writeText("sync_config")
            writeEmbeddedSyncConfig(w, syncCfg)
        }
        return w.toByteArray()
    }

    fun decodeVault(bytes: ByteArray): Vault {
        val r = Reader(bytes)
        val mapLen = r.readMapHeader()
        var formatVersion = Vault.CURRENT_FORMAT_VERSION
        var vaultName: LwwField<String>? = null
        var deviceId: UUID? = null
        var deviceName = ""
        var signingSeed = ByteArray(32)
        val trustedDevices = linkedMapOf<UUID, DeviceIdentity>()
        val cards = linkedMapOf<UUID, Card>()
        val blobs = linkedMapOf<String, ByteArray>()
        var snapshotSignature: SnapshotSignature? = null
        var syncConfig: EmbeddedSyncConfig? = null

        var i = 0
        while (mapLen == -1 || i < mapLen) {
            if (mapLen == -1 && r.peekBreak()) { r.readBreak(); break }
            when (r.readText()) {
                "format_version" -> formatVersion = r.readUInt().toInt()
                "vault_name" -> vaultName = readLwwField(r) { r.readText() }
                "device_id" -> deviceId = readUuid(r)
                "device_name" -> deviceName = r.readText()
                "signing_seed" -> signingSeed = readIntArrayAsByteArray(r)
                "trusted_devices" -> {
                    val n = r.readMapHeader()
                    var j = 0
                    while (n == -1 || j < n) {
                        if (n == -1 && r.peekBreak()) { r.readBreak(); break }
                        val id = readUuid(r)
                        val dev = readDeviceIdentity(r)
                        trustedDevices[id] = dev
                        j++
                    }
                }
                "cards" -> {
                    val n = r.readMapHeader()
                    var j = 0
                    while (n == -1 || j < n) {
                        if (n == -1 && r.peekBreak()) { r.readBreak(); break }
                        val id = readUuid(r)
                        val card = readCard(r)
                        cards[id] = card
                        j++
                    }
                }
                "blobs" -> {
                    val n = r.readMapHeader()
                    var j = 0
                    while (n == -1 || j < n) {
                        if (n == -1 && r.peekBreak()) { r.readBreak(); break }
                        val hex = r.readText()
                        val data = readIntArrayAsByteArray(r)
                        blobs[hex] = data
                        j++
                    }
                }
                "snapshot_signature" -> {
                    snapshotSignature = if (r.peekNull()) {
                        r.readNull(); null
                    } else {
                        readSnapshotSignature(r)
                    }
                }
                "sync_config" -> {
                    syncConfig = if (r.peekNull()) {
                        r.readNull(); null
                    } else {
                        readEmbeddedSyncConfig(r)
                    }
                }
                else -> r.skipValue()
            }
            i++
        }

        return Vault(
            formatVersion = formatVersion,
            vaultName = vaultName ?: LwwField.emptyString(),
            deviceId = deviceId ?: throw IllegalArgumentException("Missing device_id"),
            deviceName = deviceName,
            signingSeed = signingSeed,
            trustedDevices = trustedDevices,
            cards = cards,
            blobs = blobs,
            snapshotSignature = snapshotSignature,
            syncConfig = syncConfig,
        )
    }

    private fun writeEmbeddedSyncConfig(w: Writer, cfg: EmbeddedSyncConfig) {
        w.writeMapHeader(4)
        w.writeText("server_url"); w.writeText(cfg.serverUrl)
        w.writeText("vault_id"); w.writeText(cfg.vaultId)
        w.writeText("username"); w.writeText(cfg.username)
        w.writeText("auth_token"); w.writeText(cfg.authToken)
    }

    private fun readEmbeddedSyncConfig(r: Reader): EmbeddedSyncConfig {
        val n = r.readMapHeader()
        var serverUrl = ""
        var vaultId = ""
        var username = ""
        var authToken = ""
        var i = 0
        while (n == -1 || i < n) {
            if (n == -1 && r.peekBreak()) { r.readBreak(); break }
            when (r.readText()) {
                "server_url" -> serverUrl = r.readText()
                "vault_id" -> vaultId = r.readText()
                "username" -> username = r.readText()
                "auth_token" -> authToken = r.readText()
                else -> r.skipValue()
            }
            i++
        }
        return EmbeddedSyncConfig(
            serverUrl = serverUrl,
            vaultId = vaultId,
            username = username,
            authToken = authToken,
        )
    }

    private fun writeTrustedDevices(w: Writer, map: Map<UUID, DeviceIdentity>) {
        val sorted = map.entries.sortedWith { a, b -> compareUuid(a.key, b.key) }
        w.writeMapHeader(sorted.size)
        for ((k, v) in sorted) {
            writeUuid(w, k)
            w.writeMapHeader(4)
            w.writeText("device_id"); writeUuid(w, v.deviceId)
            w.writeText("device_name"); w.writeText(v.deviceName)
            w.writeText("ed25519_pubkey"); writeByteArrayAsIntArray(w, v.ed25519Pubkey)
            w.writeText("first_seen_ms"); w.writeUInt(v.firstSeenMs)
        }
    }

    private fun readDeviceIdentity(r: Reader): DeviceIdentity {
        val n = r.readMapHeader()
        var deviceId: UUID? = null
        var deviceName = ""
        var pubkey = ByteArray(32)
        var firstSeenMs = 0L
        var i = 0
        while (n == -1 || i < n) {
            if (n == -1 && r.peekBreak()) { r.readBreak(); break }
            when (r.readText()) {
                "device_id" -> deviceId = readUuid(r)
                "device_name" -> deviceName = r.readText()
                "ed25519_pubkey" -> pubkey = readIntArrayAsByteArray(r)
                "first_seen_ms" -> firstSeenMs = r.readUInt()
                else -> r.skipValue()
            }
            i++
        }
        return DeviceIdentity(deviceId!!, deviceName, pubkey, firstSeenMs)
    }

    private fun writeCards(w: Writer, cards: Map<UUID, Card>) {
        val sorted = cards.entries.sortedWith { a, b -> compareUuid(a.key, b.key) }
        w.writeMapHeader(sorted.size)
        for ((k, card) in sorted) {
            writeUuid(w, k)
            writeCard(w, card)
        }
    }

    private fun writeCard(w: Writer, c: Card) {
        w.writeMapHeader(16)
        w.writeText("id"); writeUuid(w, c.id)
        w.writeText("kind"); writeLwwField(w, c.kind) { w.writeText(it.name) }
        w.writeText("title"); writeLwwField(w, c.title) { w.writeText(it) }
        w.writeText("username"); writeLwwField(w, c.username) { w.writeText(it) }
        w.writeText("password"); writeLwwField(w, c.password) { w.writeText(it) }
        w.writeText("email"); writeLwwField(w, c.email) { w.writeText(it) }
        w.writeText("url"); writeLwwField(w, c.url) { w.writeText(it) }
        w.writeText("notes_markdown"); writeLwwField(w, c.notesMarkdown) { w.writeText(it) }
        w.writeText("folder"); writeLwwField(w, c.folder) { w.writeText(it) }
        w.writeText("tags"); writeLwwField(w, c.tags) { tags ->
            w.writeArrayHeader(tags.size)
            for (t in tags) w.writeText(t)
        }
        w.writeText("favorite"); writeLwwField(w, c.favorite) { w.writeBool(it) }
        w.writeText("icon_color"); writeLwwField(w, c.iconColor) { w.writeText(it) }
        w.writeText("custom_fields")
        val cfSorted = c.customFields.entries.sortedBy { it.key }
        w.writeMapHeader(cfSorted.size)
        for ((name, field) in cfSorted) {
            w.writeText(name)
            writeLwwField(w, field) { cf ->
                w.writeMapHeader(2)
                w.writeText("value"); w.writeText(cf.value)
                w.writeText("secret"); w.writeBool(cf.secret)
            }
        }
        w.writeText("attachments")
        val attSorted = c.attachments.entries.sortedBy { it.key }
        w.writeMapHeader(attSorted.size)
        for ((name, field) in attSorted) {
            w.writeText(name)
            writeLwwField(w, field) { att ->
                w.writeMapHeader(3)
                w.writeText("blake3_hex"); w.writeText(att.blake3Hex)
                w.writeText("filename"); w.writeText(att.filename)
                w.writeText("size"); w.writeUInt(att.size)
            }
        }
        w.writeText("created_at_ms"); w.writeUInt(c.createdAtMs)
        w.writeText("deleted")
        val del = c.deleted
        if (del == null) w.writeNull() else writeHlc(w, del)
    }

    private fun readCard(r: Reader): Card {
        val n = r.readMapHeader()
        var id: UUID? = null
        var kind: LwwField<CardKind>? = null
        var title: LwwField<String>? = null
        var username: LwwField<String>? = null
        var password: LwwField<String>? = null
        var email: LwwField<String>? = null
        var url: LwwField<String>? = null
        var notes: LwwField<String>? = null
        var folder: LwwField<String>? = null
        var tags: LwwField<List<String>>? = null
        var favorite: LwwField<Boolean>? = null
        var iconColor: LwwField<String>? = null
        val customFields = linkedMapOf<String, LwwField<CustomFieldValue>>()
        val attachments = linkedMapOf<String, LwwField<AttachmentRef>>()
        var createdAtMs = 0L
        var deleted: Hlc? = null

        var i = 0
        while (n == -1 || i < n) {
            if (n == -1 && r.peekBreak()) { r.readBreak(); break }
            when (r.readText()) {
                "id" -> id = readUuid(r)
                "kind" -> kind = readLwwField(r) {
                    if (r.readText() == "Note") CardKind.Note else CardKind.Login
                }
                "title" -> title = readLwwField(r) { r.readText() }
                "username" -> username = readLwwField(r) { r.readText() }
                "password" -> password = readLwwField(r) { r.readText() }
                "email" -> email = readLwwField(r) { r.readText() }
                "url" -> url = readLwwField(r) { r.readText() }
                "notes_markdown" -> notes = readLwwField(r) { r.readText() }
                "folder" -> folder = readLwwField(r) { r.readText() }
                "tags" -> tags = readLwwField(r) {
                    val len = r.readArrayHeader()
                    val list = mutableListOf<String>()
                    var j = 0
                    while (len == -1 || j < len) {
                        if (len == -1 && r.peekBreak()) { r.readBreak(); break }
                        list.add(r.readText())
                        j++
                    }
                    list
                }
                "favorite" -> favorite = readLwwField(r) { r.readBool() }
                "icon_color" -> iconColor = readLwwField(r) { r.readText() }
                "custom_fields" -> {
                    val len = r.readMapHeader()
                    var j = 0
                    while (len == -1 || j < len) {
                        if (len == -1 && r.peekBreak()) { r.readBreak(); break }
                        val key = r.readText()
                        customFields[key] = readLwwField(r) { readCustomFieldValue(r) }
                        j++
                    }
                }
                "attachments" -> {
                    val len = r.readMapHeader()
                    var j = 0
                    while (len == -1 || j < len) {
                        if (len == -1 && r.peekBreak()) { r.readBreak(); break }
                        val key = r.readText()
                        attachments[key] = readLwwField(r) { readAttachmentRef(r) }
                        j++
                    }
                }
                "created_at_ms" -> createdAtMs = r.readUInt()
                "deleted" -> deleted = if (r.peekNull()) { r.readNull(); null } else readHlc(r)
                else -> r.skipValue()
            }
            i++
        }
        return Card(
            id = id!!,
            kind = kind!!,
            title = title ?: LwwField.emptyString(),
            username = username ?: LwwField.emptyString(),
            password = password ?: LwwField.emptyString(),
            email = email ?: LwwField.emptyString(),
            url = url ?: LwwField.emptyString(),
            notesMarkdown = notes ?: LwwField.emptyString(),
            folder = folder ?: LwwField.emptyString(),
            tags = tags ?: LwwField(emptyList(), Hlc.ZERO, ""),
            favorite = favorite ?: LwwField(false, Hlc.ZERO, ""),
            iconColor = iconColor ?: LwwField.emptyString(),
            customFields = customFields,
            attachments = attachments,
            createdAtMs = createdAtMs,
            deleted = deleted,
        )
    }

    private fun readCustomFieldValue(r: Reader): CustomFieldValue {
        val n = r.readMapHeader()
        var value = ""
        var secret = false
        var i = 0
        while (n == -1 || i < n) {
            if (n == -1 && r.peekBreak()) { r.readBreak(); break }
            when (r.readText()) {
                "value" -> value = r.readText()
                "secret" -> secret = r.readBool()
                else -> r.skipValue()
            }
            i++
        }
        return CustomFieldValue(value, secret)
    }

    private fun readAttachmentRef(r: Reader): AttachmentRef {
        val n = r.readMapHeader()
        var hex = ""
        var filename = ""
        var size = 0L
        var i = 0
        while (n == -1 || i < n) {
            if (n == -1 && r.peekBreak()) { r.readBreak(); break }
            when (r.readText()) {
                "blake3_hex" -> hex = r.readText()
                "filename" -> filename = r.readText()
                "size" -> size = r.readUInt()
                else -> r.skipValue()
            }
            i++
        }
        return AttachmentRef(hex, filename, size)
    }

    private fun writeBlobs(w: Writer, blobs: Map<String, ByteArray>) {
        val sorted = blobs.entries.sortedBy { it.key }
        w.writeMapHeader(sorted.size)
        for ((k, v) in sorted) {
            w.writeText(k)
            writeByteArrayAsIntArray(w, v)
        }
    }

    private fun writeSnapshotSignature(w: Writer, s: SnapshotSignature) {
        w.writeMapHeader(5)
        w.writeText("signer_device_id"); writeUuid(w, s.signerDeviceId)
        w.writeText("signer_name"); w.writeText(s.signerName)
        w.writeText("signer_pubkey"); writeByteArrayAsIntArray(w, s.signerPubkey)
        w.writeText("signed_at_ms"); w.writeUInt(s.signedAtMs)
        w.writeText("signature"); writeByteArrayAsIntArray(w, s.signature)
    }

    private fun readSnapshotSignature(r: Reader): SnapshotSignature {
        val n = r.readMapHeader()
        var devId: UUID? = null
        var name = ""
        var pubkey = ByteArray(32)
        var signedAt = 0L
        var sig = ByteArray(64)
        var i = 0
        while (n == -1 || i < n) {
            if (n == -1 && r.peekBreak()) { r.readBreak(); break }
            when (r.readText()) {
                "signer_device_id" -> devId = readUuid(r)
                "signer_name" -> name = r.readText()
                "signer_pubkey" -> pubkey = readIntArrayAsByteArray(r)
                "signed_at_ms" -> signedAt = r.readUInt()
                "signature" -> sig = readIntArrayAsByteArray(r)
                else -> r.skipValue()
            }
            i++
        }
        return SnapshotSignature(devId!!, name, pubkey, signedAt, sig)
    }

    private inline fun <T> writeLwwField(w: Writer, field: LwwField<T>, writeVal: (T) -> Unit) {
        w.writeMapHeader(4)
        w.writeText("value"); writeVal(field.value)
        w.writeText("hlc"); writeHlc(w, field.hlc)
        w.writeText("author_device"); w.writeText(field.authorDevice)
        w.writeText("history")
        w.writeArrayHeader(field.history.size)
        for (rev in field.history) {
            w.writeMapHeader(3)
            w.writeText("value"); writeVal(rev.value)
            w.writeText("hlc"); writeHlc(w, rev.hlc)
            w.writeText("author_device"); w.writeText(rev.authorDevice)
        }
    }

    private inline fun <T> readLwwField(r: Reader, readVal: () -> T): LwwField<T> {
        val n = r.readMapHeader()
        var value: T? = null
        var hlc = Hlc.ZERO
        var author = ""
        val history = mutableListOf<FieldRevision<T>>()
        var i = 0
        while (n == -1 || i < n) {
            if (n == -1 && r.peekBreak()) { r.readBreak(); break }
            when (r.readText()) {
                "value" -> value = readVal()
                "hlc" -> hlc = readHlc(r)
                "author_device" -> author = r.readText()
                "history" -> {
                    val len = r.readArrayHeader()
                    var j = 0
                    while (len == -1 || j < len) {
                        if (len == -1 && r.peekBreak()) { r.readBreak(); break }
                        val rn = r.readMapHeader()
                        var rv: T? = null
                        var rhlc = Hlc.ZERO
                        var rauth = ""
                        var k = 0
                        while (rn == -1 || k < rn) {
                            if (rn == -1 && r.peekBreak()) { r.readBreak(); break }
                            when (r.readText()) {
                                "value" -> rv = readVal()
                                "hlc" -> rhlc = readHlc(r)
                                "author_device" -> rauth = r.readText()
                                else -> r.skipValue()
                            }
                            k++
                        }
                        if (rv != null) history.add(FieldRevision(rv, rhlc, rauth))
                        j++
                    }
                }
                else -> r.skipValue()
            }
            i++
        }
        return LwwField(value!!, hlc, author, history)
    }

    private fun writeHlc(w: Writer, hlc: Hlc) {
        w.writeMapHeader(3)
        w.writeText("unix_ms"); w.writeUInt(hlc.unixMs)
        w.writeText("counter"); w.writeUInt(hlc.counter.toLong() and 0xFFFFFFFFL)
        w.writeText("device_id"); writeUuid(w, hlc.deviceId)
    }

    private fun readHlc(r: Reader): Hlc {
        val n = r.readMapHeader()
        var unixMs = 0L
        var counter = 0
        var deviceId = UUID(0L, 0L)
        var i = 0
        while (n == -1 || i < n) {
            if (n == -1 && r.peekBreak()) { r.readBreak(); break }
            when (r.readText()) {
                "unix_ms" -> unixMs = r.readUInt()
                "counter" -> counter = r.readUInt().toInt()
                "device_id" -> deviceId = readUuid(r)
                else -> r.skipValue()
            }
            i++
        }
        return Hlc(unixMs, counter, deviceId)
    }

    private fun writeUuid(w: Writer, uuid: UUID) {
        val buf = ByteBuffer.allocate(16)
        buf.putLong(uuid.mostSignificantBits)
        buf.putLong(uuid.leastSignificantBits)
        w.writeBytes(buf.array())
    }

    private fun readUuid(r: Reader): UUID {
        val b = r.readBytes()
        require(b.size == 16) { "Expected 16-byte UUID, got ${b.size}" }
        val buf = ByteBuffer.wrap(b)
        return UUID(buf.long, buf.long)
    }

    private fun writeByteArrayAsIntArray(w: Writer, bytes: ByteArray) {
        w.writeArrayHeader(bytes.size)
        for (b in bytes) {
            w.writeUInt((b.toInt() and 0xFF).toLong())
        }
    }

    private fun readIntArrayAsByteArray(r: Reader): ByteArray {
        val len = r.readArrayHeader()
        if (len >= 0) {
            val out = ByteArray(len)
            for (i in 0 until len) {
                out[i] = r.readUInt().toByte()
            }
            return out
        }
        val out = ByteArrayOutputStream()
        while (!r.peekBreak()) {
            out.write(r.readUInt().toInt())
        }
        r.readBreak()
        return out.toByteArray()
    }

    private fun compareUuid(a: UUID, b: UUID): Int {
        val m = java.lang.Long.compareUnsigned(a.mostSignificantBits, b.mostSignificantBits)
        return if (m != 0) m else java.lang.Long.compareUnsigned(a.leastSignificantBits, b.leastSignificantBits)
    }

    private class Writer {
        private val out = ByteArrayOutputStream()

        fun writeUInt(v: Long) = writeTypeAndArg(0, v)

        fun writeBytes(b: ByteArray) {
            writeTypeAndArg(2, b.size.toLong())
            out.write(b)
        }

        fun writeText(s: String) {
            val utf8 = s.toByteArray(Charsets.UTF_8)
            writeTypeAndArg(3, utf8.size.toLong())
            out.write(utf8)
        }

        fun writeArrayHeader(len: Int) = writeTypeAndArg(4, len.toLong())

        fun writeMapHeader(len: Int) = writeTypeAndArg(5, len.toLong())

        fun writeBool(b: Boolean) {
            out.write(if (b) 0xF5 else 0xF4)
        }

        fun writeNull() {
            out.write(0xF6)
        }

        private fun writeTypeAndArg(major: Int, arg: Long) {
            val mt = major shl 5
            when {
                arg in 0..23 -> out.write(mt or arg.toInt())
                arg in 24..0xFF -> {
                    out.write(mt or 24)
                    out.write(arg.toInt())
                }
                arg in 0x100..0xFFFF -> {
                    out.write(mt or 25)
                    out.write((arg ushr 8).toInt())
                    out.write(arg.toInt())
                }
                arg in 0x10000..0xFFFFFFFFL -> {
                    out.write(mt or 26)
                    out.write((arg ushr 24).toInt())
                    out.write((arg ushr 16).toInt())
                    out.write((arg ushr 8).toInt())
                    out.write(arg.toInt())
                }
                else -> {
                    out.write(mt or 27)
                    for (shift in 56 downTo 0 step 8) {
                        out.write((arg ushr shift).toInt())
                    }
                }
            }
        }

        fun toByteArray(): ByteArray = out.toByteArray()
    }

    private class Reader(private val data: ByteArray) {
        private var pos = 0

        private fun peekByte(): Int {
            if (pos >= data.size) throw IllegalStateException("Unexpected EOF in CBOR")
            return data[pos].toInt() and 0xFF
        }

        private fun readByte(): Int {
            val b = peekByte()
            pos++
            return b
        }

        fun peekBreak(): Boolean = pos < data.size && (data[pos].toInt() and 0xFF) == 0xFF
        fun readBreak() { require(readByte() == 0xFF) }

        fun peekNull(): Boolean = pos < data.size && (data[pos].toInt() and 0xFF) == 0xF6
        fun readNull() { require(readByte() == 0xF6) }

        private fun readArg(ai: Int): Long = when {
            ai < 24 -> ai.toLong()
            ai == 24 -> readByte().toLong()
            ai == 25 -> ((readByte().toLong() shl 8) or readByte().toLong())
            ai == 26 -> {
                var v = 0L
                repeat(4) { v = (v shl 8) or readByte().toLong() }
                v
            }
            ai == 27 -> {
                var v = 0L
                repeat(8) { v = (v shl 8) or readByte().toLong() }
                v
            }
            ai == 31 -> -1L
            else -> throw IllegalArgumentException("Unsupported CBOR additional info: $ai")
        }

        fun readUInt(): Long {
            val b = readByte()
            require((b ushr 5) == 0) { "Expected CBOR uint, got major ${b ushr 5}" }
            return readArg(b and 0x1F)
        }

        fun readBytes(): ByteArray {
            val b = readByte()
            require((b ushr 5) == 2) { "Expected CBOR bytes, got major ${b ushr 5}" }
            val ai = b and 0x1F
            if (ai == 31) {
                val out = ByteArrayOutputStream()
                while (!peekBreak()) out.write(readBytes())
                readBreak()
                return out.toByteArray()
            }
            val len = readArg(ai).toInt()
            val slice = data.copyOfRange(pos, pos + len)
            pos += len
            return slice
        }

        fun readText(): String {
            val b = readByte()
            require((b ushr 5) == 3) { "Expected CBOR text, got major ${b ushr 5}" }
            val ai = b and 0x1F
            if (ai == 31) {
                val out = ByteArrayOutputStream()
                while (!peekBreak()) out.write(readText().toByteArray(Charsets.UTF_8))
                readBreak()
                return out.toString(Charsets.UTF_8.name())
            }
            val len = readArg(ai).toInt()
            val s = String(data, pos, len, Charsets.UTF_8)
            pos += len
            return s
        }

        fun readArrayHeader(): Int {
            val b = readByte()
            require((b ushr 5) == 4) { "Expected CBOR array, got major ${b ushr 5}" }
            return readArg(b and 0x1F).toInt()
        }

        fun readMapHeader(): Int {
            val b = readByte()
            require((b ushr 5) == 5) { "Expected CBOR map, got major ${b ushr 5}" }
            return readArg(b and 0x1F).toInt()
        }

        fun readBool(): Boolean = when (val b = readByte()) {
            0xF4 -> false
            0xF5 -> true
            else -> throw IllegalArgumentException("Expected CBOR bool, got 0x${b.toString(16)}")
        }

        fun skipValue() {
            val b = readByte()
            val major = b ushr 5
            val ai = b and 0x1F
            when (major) {
                0, 1 -> if (ai >= 24) readArg(ai)
                2, 3 -> {
                    if (ai == 31) {
                        while (!peekBreak()) skipValue()
                        readBreak()
                    } else {
                        pos += readArg(ai).toInt()
                    }
                }
                4 -> {
                    val len = readArg(ai).toInt()
                    if (len == -1) {
                        while (!peekBreak()) skipValue()
                        readBreak()
                    } else repeat(len) { skipValue() }
                }
                5 -> {
                    val len = readArg(ai).toInt()
                    if (len == -1) {
                        while (!peekBreak()) { skipValue(); skipValue() }
                        readBreak()
                    } else repeat(len * 2) { skipValue() }
                }
                6 -> skipValue()
                7 -> if (ai == 24) readByte() else if (ai == 25) pos += 2 else if (ai == 26) pos += 4 else if (ai == 27) pos += 8
            }
        }
    }
}
