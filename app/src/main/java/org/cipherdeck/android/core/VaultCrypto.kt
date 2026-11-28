package org.cipherdeck.android.core

import com.github.luben.zstd.Zstd
import org.bouncycastle.crypto.digests.SHA512Digest
import org.bouncycastle.crypto.generators.Argon2BytesGenerator
import org.bouncycastle.crypto.generators.HKDFBytesGenerator
import org.bouncycastle.crypto.modes.ChaCha20Poly1305
import org.bouncycastle.crypto.params.AEADParameters
import org.bouncycastle.crypto.params.Argon2Parameters
import org.bouncycastle.crypto.params.Ed25519PrivateKeyParameters
import org.bouncycastle.crypto.params.Ed25519PublicKeyParameters
import org.bouncycastle.crypto.params.HKDFParameters
import org.bouncycastle.crypto.params.KeyParameter
import org.bouncycastle.crypto.signers.Ed25519Signer
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.SecureRandom
import java.util.Arrays
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

object VaultCrypto {
    val FILE_MAGIC = "CDECK\u0000\u0001\u0000".toByteArray(Charsets.ISO_8859_1)
    val LEGACY_FILE_MAGIC = "WSAFE\u0000\u0001\u0000".toByteArray(Charsets.ISO_8859_1)
    const val HEADER_LEN = 96
    const val PADDING_BUCKET = 4096
    const val FLAG_KEYFILE_USED = 1

    private val HKDF_INFO = "wsafe-v1-aes256gcm-xchacha20poly1305".toByteArray(Charsets.UTF_8)

    data class KdfParams(
        val mCostKib: Int = 131_072,
        val tCost: Int = 3,
        val pCost: Int = 4,
    ) {
        fun validate() {
            require(mCostKib in 8..1_048_576) { "Out-of-bounds Argon2id m_cost: $mCostKib" }
            require(tCost in 1..64) { "Out-of-bounds Argon2id t_cost: $tCost" }
            require(pCost in 1..64) { "Out-of-bounds Argon2id p_cost: $pCost" }
        }

        companion object {
            fun strong() = KdfParams(131_072, 3, 4)
            fun balanced() = KdfParams(65_536, 3, 4)
            fun testFast() = KdfParams(1024, 1, 1)
        }
    }

    data class Credentials(
        val password: String,
        val keyfileBytes: ByteArray? = null,
    ) {
        override fun equals(other: Any?): Boolean {
            if (this === other) return true
            if (other !is Credentials) return false
            return password == other.password &&
                ((keyfileBytes == null && other.keyfileBytes == null) ||
                    (keyfileBytes != null && other.keyfileBytes != null && keyfileBytes.contentEquals(other.keyfileBytes)))
        }

        override fun hashCode(): Int {
            var r = password.hashCode()
            r = 31 * r + (keyfileBytes?.contentHashCode() ?: 0)
            return r
        }
    }

    enum class SignatureVerification {
        VerifiedTrusted,
        VerifiedUnknownDevice,
        InvalidSignature,
        Unsigned,
    }

    data class VaultHeaderInfo(
        val version: Int,
        val kdf: KdfParams,
        val keyfileUsed: Boolean,
    )

    data class DecryptedVault(
        val vault: Vault,
        val header: VaultHeaderInfo,
        val signature: SignatureVerification,
    )

    private data class DerivedKeys(
        val aesKey: ByteArray,
        val chachaKey: ByteArray,
    )

    private fun deriveKeys(creds: Credentials, salt: ByteArray, kdf: KdfParams): DerivedKeys {
        require(creds.password.isNotEmpty() || creds.keyfileBytes != null) {
            "Password or keyfile is required"
        }
        kdf.validate()

        val argonParams = Argon2Parameters.Builder(Argon2Parameters.ARGON2_id)
            .withVersion(Argon2Parameters.ARGON2_VERSION_13)
            .withMemoryAsKB(kdf.mCostKib)
            .withIterations(kdf.tCost)
            .withParallelism(kdf.pCost)
            .withSalt(salt)
            .build()
        val gen = Argon2BytesGenerator()
        gen.init(argonParams)
        val argonOut = ByteArray(32)
        val pwBytes = creds.password.toByteArray(Charsets.UTF_8)
        gen.generateBytes(pwBytes, argonOut)
        Arrays.fill(pwBytes, 0.toByte())

        val hkdfSalt = creds.keyfileBytes?.let { blake3Bytes(it) }
        val hkdf = HKDFBytesGenerator(SHA512Digest())
        hkdf.init(HKDFParameters(argonOut, hkdfSalt, HKDF_INFO))
        val okm = ByteArray(64)
        hkdf.generateBytes(okm, 0, 64)
        Arrays.fill(argonOut, 0.toByte())
        if (hkdfSalt != null) Arrays.fill(hkdfSalt, 0.toByte())

        val aesKey = okm.copyOfRange(0, 32)
        val chachaKey = okm.copyOfRange(32, 64)
        Arrays.fill(okm, 0.toByte())
        return DerivedKeys(aesKey, chachaKey)
    }

    fun signVault(vault: Vault) {
        val priv = Ed25519PrivateKeyParameters(vault.signingSeed, 0)
        val pub = priv.generatePublicKey().encoded
        val payload = CborCodec.encodeVaultSignable(vault)
        val signer = Ed25519Signer()
        signer.init(true, priv)
        signer.update(payload, 0, payload.size)
        val sig = signer.generateSignature()
        vault.snapshotSignature = SnapshotSignature(
            signerDeviceId = vault.deviceId,
            signerName = vault.deviceName,
            signerPubkey = pub,
            signedAtMs = System.currentTimeMillis(),
            signature = sig,
        )
    }

    fun verifyVaultSignature(vault: Vault): SignatureVerification {
        val snap = vault.snapshotSignature ?: return SignatureVerification.Unsigned
        if (snap.signerPubkey.size != 32 || snap.signature.size != 64) {
            return SignatureVerification.InvalidSignature
        }
        return try {
            val pub = Ed25519PublicKeyParameters(snap.signerPubkey, 0)
            val payload = CborCodec.encodeVaultSignable(vault)
            val verifier = Ed25519Signer()
            verifier.init(false, pub)
            verifier.update(payload, 0, payload.size)
            if (!verifier.verifySignature(snap.signature)) {
                return SignatureVerification.InvalidSignature
            }
            val trusted = vault.trustedDevices[snap.signerDeviceId]
            if (trusted != null && trusted.ed25519Pubkey.contentEquals(snap.signerPubkey)) {
                SignatureVerification.VerifiedTrusted
            } else {
                SignatureVerification.VerifiedUnknownDevice
            }
        } catch (_: Exception) {
            SignatureVerification.InvalidSignature
        }
    }

    fun peekHeader(bytes: ByteArray): VaultHeaderInfo {
        require(bytes.size >= HEADER_LEN) { "File too short for header" }
        val magic = bytes.copyOfRange(0, 8)
        require(magic.contentEquals(FILE_MAGIC) || magic.contentEquals(LEGACY_FILE_MAGIC)) {
            "Not a .cdeck vault file"
        }
        val buf = ByteBuffer.wrap(bytes, 8, 20).order(ByteOrder.LITTLE_ENDIAN)
        val version = buf.int
        require(version == Vault.CURRENT_FORMAT_VERSION) { "Unsupported vault version: $version" }
        val mCost = buf.int
        val tCost = buf.int
        val pCost = buf.int
        val flags = buf.int
        val kdf = KdfParams(mCost, tCost, pCost)
        kdf.validate()
        return VaultHeaderInfo(version, kdf, (flags and FLAG_KEYFILE_USED) != 0)
    }

    private fun padToBucket(compressed: ByteArray): ByteArray {
        val rawLen = compressed.size
        val totalNeeded = 4 + rawLen
        val paddedLen = ((totalNeeded + PADDING_BUCKET - 1) / PADDING_BUCKET) * PADDING_BUCKET
        val out = ByteArray(paddedLen)
        ByteBuffer.wrap(out, 0, 4).order(ByteOrder.LITTLE_ENDIAN).putInt(rawLen)
        System.arraycopy(compressed, 0, out, 4, rawLen)
        if (paddedLen > totalNeeded) {
            val rand = ByteArray(paddedLen - totalNeeded)
            SecureRandom().nextBytes(rand)
            System.arraycopy(rand, 0, out, totalNeeded, rand.size)
        }
        return out
    }

    private fun unpadFromBucket(padded: ByteArray): ByteArray {
        require(padded.size >= 4) { "Truncated padded payload" }
        val rawLen = ByteBuffer.wrap(padded, 0, 4).order(ByteOrder.LITTLE_ENDIAN).int
        require(rawLen >= 0 && 4 + rawLen <= padded.size) { "Invalid padded payload length" }
        return padded.copyOfRange(4, 4 + rawLen)
    }

    fun encryptVault(vault: Vault, creds: Credentials, kdf: KdfParams = KdfParams.strong()): ByteArray {
        signVault(vault)

        val cbor = CborCodec.encodeVault(vault)
        val compressed = Zstd.compress(cbor, 3)
        Arrays.fill(cbor, 0.toByte())
        val padded = padToBucket(compressed)
        Arrays.fill(compressed, 0.toByte())

        val rng = SecureRandom()
        val salt = ByteArray(32).also { rng.nextBytes(it) }
        val innerNonce = ByteArray(12).also { rng.nextBytes(it) }
        val outerNonce = ByteArray(24).also { rng.nextBytes(it) }
        val flags = if (creds.keyfileBytes != null) FLAG_KEYFILE_USED else 0

        val header = ByteArray(HEADER_LEN)
        System.arraycopy(FILE_MAGIC, 0, header, 0, 8)
        ByteBuffer.wrap(header, 8, 20).order(ByteOrder.LITTLE_ENDIAN)
            .putInt(Vault.CURRENT_FORMAT_VERSION)
            .putInt(kdf.mCostKib)
            .putInt(kdf.tCost)
            .putInt(kdf.pCost)
            .putInt(flags)
        System.arraycopy(salt, 0, header, 28, 32)
        System.arraycopy(innerNonce, 0, header, 60, 12)
        System.arraycopy(outerNonce, 0, header, 72, 24)

        val keys = deriveKeys(creds, salt, kdf)
        try {
            val aesCipher = Cipher.getInstance("AES/GCM/NoPadding")
            aesCipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(keys.aesKey, "AES"), GCMParameterSpec(128, innerNonce))
            aesCipher.updateAAD(header)
            val innerCt = aesCipher.doFinal(padded)
            Arrays.fill(padded, 0.toByte())

            val outerCt = xchacha20Poly1305(true, keys.chachaKey, outerNonce, innerCt, header)
            Arrays.fill(innerCt, 0.toByte())

            val out = ByteArray(HEADER_LEN + outerCt.size)
            System.arraycopy(header, 0, out, 0, HEADER_LEN)
            System.arraycopy(outerCt, 0, out, HEADER_LEN, outerCt.size)
            return out
        } finally {
            Arrays.fill(keys.aesKey, 0.toByte())
            Arrays.fill(keys.chachaKey, 0.toByte())
        }
    }

    fun decryptVault(bytes: ByteArray, creds: Credentials): DecryptedVault {
        val headerInfo = peekHeader(bytes)
        val header = bytes.copyOfRange(0, HEADER_LEN)
        val outerCt = bytes.copyOfRange(HEADER_LEN, bytes.size)
        val salt = header.copyOfRange(28, 60)
        val innerNonce = header.copyOfRange(60, 72)
        val outerNonce = header.copyOfRange(72, 96)

        val keys = deriveKeys(creds, salt, headerInfo.kdf)
        try {
            val innerCt = try {
                xchacha20Poly1305(false, keys.chachaKey, outerNonce, outerCt, header)
            } catch (e: Exception) {
                throw SecurityException("Authentication failed (wrong password or keyfile)", e)
            }

            val padded = try {
                val aesCipher = Cipher.getInstance("AES/GCM/NoPadding")
                aesCipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(keys.aesKey, "AES"), GCMParameterSpec(128, innerNonce))
                aesCipher.updateAAD(header)
                aesCipher.doFinal(innerCt)
            } catch (e: Exception) {
                throw SecurityException("Authentication failed (wrong password or keyfile)", e)
            } finally {
                Arrays.fill(innerCt, 0.toByte())
            }

            val compressed = unpadFromBucket(padded)
            Arrays.fill(padded, 0.toByte())
            val cbor = com.github.luben.zstd.ZstdInputStream(java.io.ByteArrayInputStream(compressed)).use {
                it.readBytes()
            }
            val vault = CborCodec.decodeVault(cbor)
            Arrays.fill(cbor, 0.toByte())

            val sig = verifyVaultSignature(vault)
            return DecryptedVault(vault, headerInfo, sig)
        } finally {
            Arrays.fill(keys.aesKey, 0.toByte())
            Arrays.fill(keys.chachaKey, 0.toByte())
        }
    }

    fun saveVaultFile(file: File, vault: Vault, creds: Credentials, kdf: KdfParams = KdfParams.strong()) {
        val bytes = encryptVault(vault, creds, kdf)
        saveVaultBytes(file, bytes)
    }

    fun saveVaultBytes(file: File, bytes: ByteArray) {
        file.parentFile?.mkdirs()
        val tmp = File(file.parentFile ?: File("."), ".${file.name}.tmp.${java.util.UUID.randomUUID()}")
        try {
            FileOutputStream(tmp).use { fos ->
                fos.write(bytes)
                fos.fd.sync()
            }
            tmp.setReadable(false, false)
            tmp.setReadable(true, true)
            tmp.setWritable(false, false)
            tmp.setWritable(true, true)
            if (!tmp.renameTo(file)) {
                tmp.copyTo(file, overwrite = true)
                tmp.delete()
            }
        } catch (t: Throwable) {
            tmp.delete()
            throw t
        }
    }

    // ---- XChaCha20-Poly1305 (HChaCha20 + RFC 8439 ChaCha20-Poly1305) ----

    private fun xchacha20Poly1305(
        encrypt: Boolean,
        key: ByteArray,
        nonce24: ByteArray,
        input: ByteArray,
        aad: ByteArray,
    ): ByteArray {
        val subkey = hchacha20(key, nonce24.copyOfRange(0, 16))
        val subNonce = ByteArray(12)
        System.arraycopy(nonce24, 16, subNonce, 4, 8)
        val aead = ChaCha20Poly1305()
        aead.init(encrypt, AEADParameters(KeyParameter(subkey), 128, subNonce, aad))
        val out = ByteArray(aead.getOutputSize(input.size))
        val len = aead.processBytes(input, 0, input.size, out, 0)
        val fin = aead.doFinal(out, len)
        Arrays.fill(subkey, 0.toByte())
        return if (len + fin == out.size) out else out.copyOf(len + fin)
    }

    private fun hchacha20(key: ByteArray, nonce16: ByteArray): ByteArray {
        val state = IntArray(16)
        state[0] = 0x61707865
        state[1] = 0x3320646e
        state[2] = 0x79622d32
        state[3] = 0x6b206574
        val kb = ByteBuffer.wrap(key).order(ByteOrder.LITTLE_ENDIAN)
        for (i in 0 until 8) state[4 + i] = kb.int
        val nb = ByteBuffer.wrap(nonce16).order(ByteOrder.LITTLE_ENDIAN)
        for (i in 0 until 4) state[12 + i] = nb.int

        repeat(10) {
            quarterRound(state, 0, 4, 8, 12)
            quarterRound(state, 1, 5, 9, 13)
            quarterRound(state, 2, 6, 10, 14)
            quarterRound(state, 3, 7, 11, 15)
            quarterRound(state, 0, 5, 10, 15)
            quarterRound(state, 1, 6, 11, 12)
            quarterRound(state, 2, 7, 8, 13)
            quarterRound(state, 3, 4, 9, 14)
        }

        val out = ByteBuffer.allocate(32).order(ByteOrder.LITTLE_ENDIAN)
        for (i in 0..3) out.putInt(state[i])
        for (i in 12..15) out.putInt(state[i])
        return out.array()
    }

    private fun quarterRound(s: IntArray, a: Int, b: Int, c: Int, d: Int) {
        s[a] += s[b]; s[d] = Integer.rotateLeft(s[d] xor s[a], 16)
        s[c] += s[d]; s[b] = Integer.rotateLeft(s[b] xor s[c], 12)
        s[a] += s[b]; s[d] = Integer.rotateLeft(s[d] xor s[a], 8)
        s[c] += s[d]; s[b] = Integer.rotateLeft(s[b] xor s[c], 7)
    }
}
