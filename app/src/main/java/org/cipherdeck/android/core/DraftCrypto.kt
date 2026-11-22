package org.cipherdeck.android.core

import org.bouncycastle.crypto.digests.SHA512Digest
import org.bouncycastle.crypto.generators.HKDFBytesGenerator
import org.bouncycastle.crypto.params.HKDFParameters
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FileOutputStream
import java.security.SecureRandom
import java.util.Arrays
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Encrypts and persists unsaved card drafts locally using a key derived from the
 * vault's 32-byte signing seed via HKDF-SHA512 + AES-256-GCM.
 */
object DraftCrypto {
    private val MAGIC = "CDRF".toByteArray(Charsets.ISO_8859_1)
    private const val VERSION: Byte = 1
    private const val SALT_LEN = 16
    private const val IV_LEN = 12
    private const val HEADER_LEN = 4 + 1 + SALT_LEN + IV_LEN
    private val HKDF_INFO = "cipherdeck-draft-v1".toByteArray(Charsets.UTF_8)

    private fun deriveKey(signingSeed: ByteArray, salt: ByteArray): ByteArray {
        val hkdf = HKDFBytesGenerator(SHA512Digest())
        hkdf.init(HKDFParameters(signingSeed, salt, HKDF_INFO))
        val key = ByteArray(32)
        hkdf.generateBytes(key, 0, key.size)
        return key
    }

    fun encryptDraft(draft: CardDraft, signingSeed: ByteArray): ByteArray {
        val rng = SecureRandom()
        val salt = ByteArray(SALT_LEN).also { rng.nextBytes(it) }
        val iv = ByteArray(IV_LEN).also { rng.nextBytes(it) }

        val header = ByteArray(HEADER_LEN)
        System.arraycopy(MAGIC, 0, header, 0, MAGIC.size)
        header[4] = VERSION
        System.arraycopy(salt, 0, header, 5, SALT_LEN)
        System.arraycopy(iv, 0, header, 5 + SALT_LEN, IV_LEN)

        val plain = encodeDraft(draft)
        val key = deriveKey(signingSeed, salt)
        try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, iv))
            cipher.updateAAD(header)
            val ct = cipher.doFinal(plain)
            val out = ByteArray(header.size + ct.size)
            System.arraycopy(header, 0, out, 0, header.size)
            System.arraycopy(ct, 0, out, header.size, ct.size)
            return out
        } finally {
            Arrays.fill(plain, 0.toByte())
            Arrays.fill(key, 0.toByte())
        }
    }

    fun decryptDraft(bytes: ByteArray, signingSeed: ByteArray): CardDraft {
        require(bytes.size > HEADER_LEN + 16) { "Draft file too short" }
        val header = bytes.copyOfRange(0, HEADER_LEN)
        for (i in MAGIC.indices) {
            require(header[i] == MAGIC[i]) { "Invalid draft magic" }
        }
        require(header[4] == VERSION) { "Unsupported draft version: ${header[4]}" }
        val salt = header.copyOfRange(5, 5 + SALT_LEN)
        val iv = header.copyOfRange(5 + SALT_LEN, HEADER_LEN)
        val ct = bytes.copyOfRange(HEADER_LEN, bytes.size)

        val key = deriveKey(signingSeed, salt)
        val plain = try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, iv))
            cipher.updateAAD(header)
            cipher.doFinal(ct)
        } finally {
            Arrays.fill(key, 0.toByte())
        }
        return try {
            decodeDraft(plain)
        } finally {
            Arrays.fill(plain, 0.toByte())
        }
    }

    fun saveDraftFile(file: File, draft: CardDraft, signingSeed: ByteArray) {
        val bytes = encryptDraft(draft, signingSeed)
        file.parentFile?.mkdirs()
        val tmp = File(file.parentFile ?: File("."), ".${file.name}.tmp.${UUID.randomUUID()}")
        try {
            FileOutputStream(tmp).use { fos ->
                fos.write(bytes)
                fos.fd.sync()
            }
            if (!tmp.renameTo(file)) {
                tmp.copyTo(file, overwrite = true)
                tmp.delete()
            }
        } catch (e: Exception) {
            tmp.delete()
            throw e
        }
    }

    fun loadDraftFile(file: File, signingSeed: ByteArray): CardDraft? {
        if (!file.isFile) return null
        return runCatching {
            decryptDraft(file.readBytes(), signingSeed)
        }.getOrNull()
    }

    private fun encodeDraft(draft: CardDraft): ByteArray {
        val bos = ByteArrayOutputStream()
        val dos = DataOutputStream(bos)
        dos.writeByte(if (draft.kind == CardKind.Login) 0 else 1)
        writeStr(dos, draft.title)
        writeStr(dos, draft.username)
        writeStr(dos, draft.email)
        writeStr(dos, draft.password)
        writeStr(dos, draft.url)
        writeStr(dos, draft.folder)
        writeStr(dos, draft.tagsText)
        writeStr(dos, draft.iconColor)
        dos.writeBoolean(draft.favorite)
        writeStr(dos, draft.notes)
        dos.writeLong(draft.updatedAtMs)
        dos.writeInt(draft.customFields.size)
        for ((k, v, secret) in draft.customFields) {
            writeStr(dos, k)
            writeStr(dos, v)
            dos.writeBoolean(secret)
        }
        dos.flush()
        return bos.toByteArray()
    }

    private fun decodeDraft(bytes: ByteArray): CardDraft {
        val dis = DataInputStream(ByteArrayInputStream(bytes))
        val kind = if (dis.readByte().toInt() == 0) CardKind.Login else CardKind.Note
        val title = readStr(dis)
        val username = readStr(dis)
        val email = readStr(dis)
        val password = readStr(dis)
        val url = readStr(dis)
        val folder = readStr(dis)
        val tagsText = readStr(dis)
        val iconColor = readStr(dis)
        val favorite = dis.readBoolean()
        val notes = readStr(dis)
        val updatedAtMs = dis.readLong()
        val cfCount = dis.readInt().coerceIn(0, 1024)
        val customFields = ArrayList<Triple<String, String, Boolean>>(cfCount)
        repeat(cfCount) {
            val k = readStr(dis)
            val v = readStr(dis)
            val secret = dis.readBoolean()
            customFields.add(Triple(k, v, secret))
        }
        return CardDraft(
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
            customFields = customFields,
            updatedAtMs = updatedAtMs,
        )
    }

    private fun writeStr(dos: DataOutputStream, s: String) {
        val b = s.toByteArray(Charsets.UTF_8)
        dos.writeInt(b.size)
        dos.write(b)
    }

    private fun readStr(dis: DataInputStream): String {
        val len = dis.readInt()
        require(len in 0..16_777_216) { "Invalid string length: $len" }
        val b = ByteArray(len)
        dis.readFully(b)
        return String(b, Charsets.UTF_8)
    }
}
