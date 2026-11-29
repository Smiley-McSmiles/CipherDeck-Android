package org.cipherdeck.android.core

import org.bouncycastle.crypto.digests.Blake3Digest
import org.bouncycastle.crypto.generators.Ed25519KeyPairGenerator
import org.bouncycastle.crypto.params.Ed25519KeyGenerationParameters
import org.bouncycastle.crypto.params.Ed25519PrivateKeyParameters
import java.security.SecureRandom
import java.util.UUID

data class Hlc(
    val unixMs: Long,
    val counter: Int,
    val deviceId: UUID,
) : Comparable<Hlc> {
    override fun compareTo(other: Hlc): Int {
        val t = java.lang.Long.compareUnsigned(unixMs, other.unixMs)
        if (t != 0) return t
        val c = java.lang.Integer.compareUnsigned(counter, other.counter)
        if (c != 0) return c
        val msb = java.lang.Long.compareUnsigned(deviceId.mostSignificantBits, other.deviceId.mostSignificantBits)
        if (msb != 0) return msb
        return java.lang.Long.compareUnsigned(deviceId.leastSignificantBits, other.deviceId.leastSignificantBits)
    }

    companion object {
        val ZERO = Hlc(0L, 0, UUID(0L, 0L))

        fun now(deviceId: UUID): Hlc = Hlc(System.currentTimeMillis(), 0, deviceId)

        fun tick(prev: Hlc?, deviceId: UUID): Hlc {
            val physical = System.currentTimeMillis()
            return if (prev != null && java.lang.Long.compareUnsigned(prev.unixMs, physical) >= 0) {
                Hlc(prev.unixMs, if (prev.counter == -1) -1 else prev.counter + 1, deviceId)
            } else {
                Hlc(physical, 0, deviceId)
            }
        }
    }
}

data class FieldRevision<T>(
    val value: T,
    val hlc: Hlc,
    val authorDevice: String,
)

data class LwwField<T>(
    var value: T,
    var hlc: Hlc,
    var authorDevice: String,
    var history: MutableList<FieldRevision<T>> = mutableListOf(),
) {
    fun set(newValue: T, deviceId: UUID, deviceName: String, maxHistory: Int = 16): Boolean {
        if (value == newValue) return false
        val nextHlc = Hlc.tick(hlc, deviceId)
        history.add(0, FieldRevision(value, hlc, authorDevice))
        if (maxHistory > 0 && history.size > maxHistory) {
            history = history.take(maxHistory).toMutableList()
        }
        value = newValue
        hlc = nextHlc
        authorDevice = deviceName
        return true
    }

    fun mergeFrom(other: LwwField<T>, maxHistory: Int = 16): Boolean {
        var changed = false
        val allRevs = ArrayList<FieldRevision<T>>(history.size + other.history.size + 1)
        allRevs.addAll(history)
        allRevs.addAll(other.history)

        if (other.hlc > hlc) {
            if (value != other.value) {
                allRevs.add(FieldRevision(value, hlc, authorDevice))
                changed = true
            }
            value = other.value
            hlc = other.hlc
            authorDevice = other.authorDevice
        } else if (other.hlc < hlc && other.value != value) {
            allRevs.add(FieldRevision(other.value, other.hlc, other.authorDevice))
        }

        allRevs.sortWith { a, b -> b.hlc.compareTo(a.hlc) }
        val deduped = ArrayList<FieldRevision<T>>(allRevs.size)
        for (rev in allRevs) {
            if (rev.hlc == hlc) continue
            val last = deduped.lastOrNull()
            if (last != null && last.hlc == rev.hlc && last.value == rev.value) continue
            deduped.add(rev)
            if (maxHistory > 0 && deduped.size >= maxHistory) break
        }
        history = deduped
        return changed
    }

    fun deepCopy(): LwwField<T> = LwwField(value, hlc, authorDevice, history.toMutableList())

    companion object {
        fun emptyString(): LwwField<String> = LwwField("", Hlc.ZERO, "")
    }
}

enum class CardKind {
    Login,
    Note,
}

data class CustomFieldValue(
    val value: String = "",
    val secret: Boolean = false,
)

data class AttachmentRef(
    val blake3Hex: String = "",
    val filename: String = "",
    val size: Long = 0L,
)

data class Card(
    val id: UUID,
    var kind: LwwField<CardKind>,
    var title: LwwField<String>,
    var username: LwwField<String>,
    var password: LwwField<String>,
    var email: LwwField<String>,
    var url: LwwField<String>,
    var notesMarkdown: LwwField<String>,
    var folder: LwwField<String>,
    var tags: LwwField<List<String>>,
    var favorite: LwwField<Boolean>,
    var iconColor: LwwField<String>,
    val customFields: MutableMap<String, LwwField<CustomFieldValue>> = linkedMapOf(),
    val attachments: MutableMap<String, LwwField<AttachmentRef>> = linkedMapOf(),
    var createdAtMs: Long,
    var deleted: Hlc? = null,
) {
    fun maxFieldHlc(): Hlc {
        var maxHlc = listOf(
            kind.hlc,
            title.hlc,
            username.hlc,
            password.hlc,
            email.hlc,
            url.hlc,
            notesMarkdown.hlc,
            folder.hlc,
            tags.hlc,
            favorite.hlc,
            iconColor.hlc,
        ).max()
        for (f in customFields.values) {
            if (f.hlc > maxHlc) maxHlc = f.hlc
        }
        for (a in attachments.values) {
            if (a.hlc > maxHlc) maxHlc = a.hlc
        }
        return maxHlc
    }

    fun maxHlc(): Hlc {
        val m = maxFieldHlc()
        val d = deleted
        return if (d != null && d > m) d else m
    }

    fun isDeleted(): Boolean {
        val d = deleted ?: return false
        return d >= maxFieldHlc()
    }

    fun markDeleted(deviceId: UUID) {
        deleted = Hlc.tick(maxHlc(), deviceId)
    }

    fun restore(deviceId: UUID, deviceName: String) {
        deleted = null
        val next = Hlc.tick(maxHlc(), deviceId)
        title.hlc = next
        title.authorDevice = deviceName
    }

    fun totalRevisions(): Int =
        title.history.size +
            username.history.size +
            password.history.size +
            email.history.size +
            url.history.size +
            notesMarkdown.history.size +
            folder.history.size +
            tags.history.size

    fun activeAttachments(): List<Pair<String, AttachmentRef>> =
        attachments.entries
            .filter { it.value.value.blake3Hex.isNotEmpty() }
            .map { it.key to it.value.value }

    fun deepCopy(): Card = Card(
        id = id,
        kind = kind.deepCopy(),
        title = title.deepCopy(),
        username = username.deepCopy(),
        password = password.deepCopy(),
        email = email.deepCopy(),
        url = url.deepCopy(),
        notesMarkdown = notesMarkdown.deepCopy(),
        folder = folder.deepCopy(),
        tags = tags.deepCopy(),
        favorite = favorite.deepCopy(),
        iconColor = iconColor.deepCopy(),
        customFields = customFields.mapValuesTo(linkedMapOf()) { it.value.deepCopy() },
        attachments = attachments.mapValuesTo(linkedMapOf()) { it.value.deepCopy() },
        createdAtMs = createdAtMs,
        deleted = deleted,
    )

    companion object {
        fun new(
            kind: CardKind,
            deviceId: UUID,
            deviceName: String,
            title: String,
        ): Card {
            val hlc = Hlc.now(deviceId)
            return Card(
                id = UUID.randomUUID(),
                kind = LwwField(kind, hlc, deviceName),
                title = LwwField(title, hlc, deviceName),
                username = LwwField("", hlc, deviceName),
                password = LwwField("", hlc, deviceName),
                email = LwwField("", hlc, deviceName),
                url = LwwField("", hlc, deviceName),
                notesMarkdown = LwwField("", hlc, deviceName),
                folder = LwwField("", hlc, deviceName),
                tags = LwwField(emptyList(), hlc, deviceName),
                favorite = LwwField(false, hlc, deviceName),
                iconColor = LwwField("", hlc, deviceName),
                createdAtMs = hlc.unixMs,
                deleted = null,
            )
        }
    }
}

data class CardDraft(
    val kind: CardKind,
    val title: String = "",
    val username: String = "",
    val email: String = "",
    val password: String = "",
    val url: String = "",
    val folder: String = "",
    val tagsText: String = "",
    val iconColor: String = "blue",
    val favorite: Boolean = false,
    val notes: String = "",
    val customFields: List<Triple<String, String, Boolean>> = emptyList(),
    val updatedAtMs: Long = System.currentTimeMillis(),
) {
    fun hasAnyInput(): Boolean =
        title.isNotBlank() ||
            username.isNotBlank() ||
            email.isNotBlank() ||
            password.isNotEmpty() ||
            url.isNotBlank() ||
            folder.isNotBlank() ||
            tagsText.isNotBlank() ||
            notes.isNotBlank() ||
            customFields.any { it.first.isNotBlank() || it.second.isNotBlank() }
}

data class DeviceIdentity(
    val deviceId: UUID,
    val deviceName: String,
    val ed25519Pubkey: ByteArray,
    val firstSeenMs: Long,
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is DeviceIdentity) return false
        return deviceId == other.deviceId &&
            deviceName == other.deviceName &&
            ed25519Pubkey.contentEquals(other.ed25519Pubkey) &&
            firstSeenMs == other.firstSeenMs
    }

    override fun hashCode(): Int {
        var result = deviceId.hashCode()
        result = 31 * result + deviceName.hashCode()
        result = 31 * result + ed25519Pubkey.contentHashCode()
        result = 31 * result + firstSeenMs.hashCode()
        return result
    }
}

data class SnapshotSignature(
    val signerDeviceId: UUID,
    val signerName: String,
    val signerPubkey: ByteArray,
    val signedAtMs: Long,
    val signature: ByteArray,
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is SnapshotSignature) return false
        return signerDeviceId == other.signerDeviceId &&
            signerName == other.signerName &&
            signerPubkey.contentEquals(other.signerPubkey) &&
            signedAtMs == other.signedAtMs &&
            signature.contentEquals(other.signature)
    }

    override fun hashCode(): Int {
        var result = signerDeviceId.hashCode()
        result = 31 * result + signerName.hashCode()
        result = 31 * result + signerPubkey.contentHashCode()
        result = 31 * result + signedAtMs.hashCode()
        result = 31 * result + signature.contentHashCode()
        return result
    }
}

data class EmbeddedSyncConfig(
    val serverUrl: String = "",
    val vaultId: String = "",
    val username: String = "",
    val authToken: String = "",
)

class Vault(
    var formatVersion: Int = CURRENT_FORMAT_VERSION,
    var vaultName: LwwField<String>,
    val deviceId: UUID,
    var deviceName: String,
    val signingSeed: ByteArray,
    val trustedDevices: MutableMap<UUID, DeviceIdentity> = linkedMapOf(),
    val cards: MutableMap<UUID, Card> = linkedMapOf(),
    val blobs: MutableMap<String, ByteArray> = linkedMapOf(),
    var snapshotSignature: SnapshotSignature? = null,
    var syncConfig: EmbeddedSyncConfig? = null,
) {
    fun activeCards(): List<Card> = cards.values.filter { !it.isDeleted() }

    fun trashedCards(): List<Card> = cards.values.filter { it.isDeleted() }

    fun addCard(card: Card): UUID {
        cards[card.id] = card
        return card.id
    }

    fun storeBlob(data: ByteArray): String {
        val hex = blake3Hex(data)
        if (!blobs.containsKey(hex)) {
            blobs[hex] = data.copyOf()
        }
        return hex
    }

    fun addAttachment(cardId: UUID, filename: String, bytes: ByteArray): AttachmentRef {
        val cleanName = filename.trim()
        require(cleanName.isNotEmpty()) { "Attachment filename cannot be empty" }
        require(bytes.size < MAX_ATTACHMENT_BYTES) {
            "Attachment exceeds 1 MB limit (${bytes.size} bytes; must be < $MAX_ATTACHMENT_BYTES bytes)"
        }
        val card = cards[cardId] ?: throw IllegalArgumentException("Card not found")
        val hex = storeBlob(bytes)
        val ref = AttachmentRef(hex, cleanName, bytes.size.toLong())
        val key = UUID.randomUUID().toString()
        card.attachments[key] = LwwField(ref, Hlc.now(deviceId), deviceName)
        return ref
    }

    fun removeAttachment(cardId: UUID, attachmentKey: String): Boolean {
        val card = cards[cardId] ?: return false
        val field = card.attachments[attachmentKey] ?: return false
        if (field.value.blake3Hex.isEmpty()) return false
        field.set(AttachmentRef("", "", 0L), deviceId, deviceName)
        gcBlobs()
        return true
    }

    fun gcBlobs() {
        val referenced = HashSet<String>()
        for (card in cards.values) {
            for (att in card.attachments.values) {
                val hex = att.value.blake3Hex
                if (hex.isNotEmpty()) {
                    referenced.add(hex)
                }
            }
        }
        blobs.keys.retainAll(referenced)
    }

    fun folders(): List<String> = activeCards()
        .map { it.folder.value.trim() }
        .filter { it.isNotEmpty() }
        .distinct()
        .sorted()

    fun tags(): List<String> = activeCards()
        .flatMap { it.tags.value }
        .map { it.trim() }
        .filter { it.isNotEmpty() }
        .distinct()
        .sorted()

    fun deepCopy(): Vault = Vault(
        formatVersion = formatVersion,
        vaultName = vaultName.deepCopy(),
        deviceId = deviceId,
        deviceName = deviceName,
        signingSeed = signingSeed.copyOf(),
        trustedDevices = trustedDevices.mapValuesTo(linkedMapOf()) { (_, d) ->
            d.copy(ed25519Pubkey = d.ed25519Pubkey.copyOf())
        },
        cards = cards.mapValuesTo(linkedMapOf()) { it.value.deepCopy() },
        blobs = blobs.mapValuesTo(linkedMapOf()) { it.value.copyOf() },
        snapshotSignature = snapshotSignature?.let {
            it.copy(
                signerPubkey = it.signerPubkey.copyOf(),
                signature = it.signature.copyOf(),
            )
        },
        syncConfig = syncConfig?.copy(),
    )

    companion object {
        const val CURRENT_FORMAT_VERSION = 1
        const val MAX_ATTACHMENT_BYTES = 1024 * 1024 // 1 MiB (strictly < 1_048_576 bytes)

        fun create(vaultName: String, deviceName: String): Vault {
            val rng = SecureRandom()
            val deviceId = UUID.randomUUID()
            val seed = ByteArray(32).also { rng.nextBytes(it) }
            val priv = Ed25519PrivateKeyParameters(seed, 0)
            val pub = priv.generatePublicKey().encoded
            val hlc = Hlc.now(deviceId)
            val trusted = linkedMapOf(
                deviceId to DeviceIdentity(
                    deviceId = deviceId,
                    deviceName = deviceName,
                    ed25519Pubkey = pub,
                    firstSeenMs = hlc.unixMs,
                )
            )
            return Vault(
                formatVersion = CURRENT_FORMAT_VERSION,
                vaultName = LwwField(vaultName, hlc, deviceName),
                deviceId = deviceId,
                deviceName = deviceName,
                signingSeed = seed,
                trustedDevices = trusted,
            )
        }
    }
}

fun blake3Bytes(input: ByteArray): ByteArray {
    val digest = Blake3Digest(256)
    digest.update(input, 0, input.size)
    val out = ByteArray(32)
    digest.doFinal(out, 0)
    return out
}

fun blake3Hex(input: ByteArray): String =
    blake3Bytes(input).joinToString("") { "%02x".format(it) }
