package org.cipherdeck.android.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

class VaultCryptoTest {
    @Test
    fun encryptDecryptSignAndPadding() {
        val vault = Vault.create("Test Vault", "AndroidPhone")
        val card = Card.new(CardKind.Login, vault.deviceId, "AndroidPhone", "GitHub").apply {
            username.set("woosah", vault.deviceId, "AndroidPhone")
            password.set("s3cr3t-pass!", vault.deviceId, "AndroidPhone")
            url.set("https://github.com", vault.deviceId, "AndroidPhone")
            folder.set("Dev", vault.deviceId, "AndroidPhone")
            tags.set(listOf("git", "2fa"), vault.deviceId, "AndroidPhone")
            favorite.set(true, vault.deviceId, "AndroidPhone")
            iconColor.set("blue", vault.deviceId, "AndroidPhone")
            notesMarkdown.set("### Notes\n- [x] Setup 2FA\n- [ ] Rotate key", vault.deviceId, "AndroidPhone")
            customFields["Recovery"] = LwwField(CustomFieldValue("abc-123", true), Hlc.now(vault.deviceId), "AndroidPhone")
        }
        val blobHex = vault.storeBlob("hello-attachment".toByteArray())
        card.attachments["note.txt"] = LwwField(AttachmentRef(blobHex, "note.txt", 16), Hlc.now(vault.deviceId), "AndroidPhone")
        vault.addCard(card)

        val creds = VaultCrypto.Credentials("master-password", "keyfile-bytes".toByteArray())
        val encrypted = VaultCrypto.encryptVault(vault, creds, VaultCrypto.KdfParams.testFast())

        // Verify 128-byte v2 header + 4 KiB-aligned ciphertext + 16-byte AES-GCM tag + 16-byte XChaCha tag
        val ctLen = encrypted.size - VaultCrypto.HEADER_LEN_V2 - 32
        assertEquals(0, ctLen % VaultCrypto.PADDING_BUCKET)

        val dec = VaultCrypto.decryptVault(encrypted, creds)
        assertEquals(VaultCrypto.SignatureVerification.VerifiedTrusted, dec.signature)
        assertTrue(dec.header.keyfileUsed)
        assertEquals("Test Vault", dec.vault.vaultName.value)
        assertEquals(1, dec.vault.activeCards().size)
        val got = dec.vault.cards[card.id]
        assertNotNull(got)
        assertEquals("GitHub", got!!.title.value)
        assertEquals("woosah", got.username.value)
        assertEquals("s3cr3t-pass!", got.password.value)
        assertEquals(listOf("git", "2fa"), got.tags.value)
        assertEquals("abc-123", got.customFields["Recovery"]?.value?.value)
        assertEquals("hello-attachment", String(dec.vault.blobs[blobHex]!!))

        // Verify delete (tombstone) & purge round-trip
        val created = dec.vault.cards[card.id]!!
        created.markDeleted(dec.vault.deviceId)
        assertTrue(created.isDeleted())
        val encDeleted = VaultCrypto.encryptVault(dec.vault, creds, VaultCrypto.KdfParams.testFast())
        val decDeleted = VaultCrypto.decryptVault(encDeleted, creds)
        assertEquals(0, decDeleted.vault.activeCards().size)
        assertEquals(1, decDeleted.vault.trashedCards().size)

        decDeleted.vault.cards.remove(card.id)
        decDeleted.vault.gcBlobs()
        val encPurged = VaultCrypto.encryptVault(decDeleted.vault, creds, VaultCrypto.KdfParams.testFast())
        val decPurged = VaultCrypto.decryptVault(encPurged, creds)
        assertEquals(0, decPurged.vault.cards.size)
        assertEquals(0, decPurged.vault.blobs.size)
    }

    @Test
    fun crdtMergeAndHeuristicDedupe() {
        val v1 = Vault.create("Shared", "Laptop")
        val c1 = Card.new(CardKind.Login, v1.deviceId, "Laptop", "Proton Mail").apply {
            username.set("alice@proton.me", v1.deviceId, "Laptop")
            password.set("old-pw", v1.deviceId, "Laptop")
        }
        v1.addCard(c1)

        val v2 = Vault.create("Shared", "Phone")
        val c2 = Card.new(CardKind.Login, v2.deviceId, "Phone", "Proton Mail").apply {
            username.set("alice@proton.me", v2.deviceId, "Phone")
            password.set("new-pw", v2.deviceId, "Phone")
        }
        v2.addCard(c2)

        val outcome = VaultMerge.mergeVaults(
            listOf(
                VaultMerge.SourceVaultInput("Laptop", v1),
                VaultMerge.SourceVaultInput("Phone", v2),
            ),
            null,
            "Android",
        )
        assertEquals(1, outcome.merged.activeCards().size)
        assertTrue(outcome.changes.any { it.kind == VaultMerge.MergeChangeKind.Deduplicated })
    }

    @Test
    fun passwordGeneratorConstraintsAndEntropy() {
        val cfg = PasswordGen.Config(
            mode = PasswordGen.GeneratorMode.RandomChars,
            length = 24,
            uppercase = true,
            lowercase = true,
            digits = true,
            symbols = true,
            excludeAmbiguous = true,
        )
        val gen = PasswordGen.generate(cfg)
        assertEquals(24, gen.password.length)
        assertTrue(gen.entropyBits > 100.0)
        assertEquals(PasswordGen.StrengthLevel.VeryStrong, gen.strength)

        val pp = PasswordGen.generate(PasswordGen.Config(mode = PasswordGen.GeneratorMode.Passphrase, wordCount = 5))
        assertTrue(pp.password.contains("-"))
        assertTrue(pp.entropyBits > 40.0)
    }

    @Test
    fun desktopAndroidInteropRoundTrip() {
        val desktopFile = java.io.File("/tmp/opencode/desktop_test.cdeck")
        if (desktopFile.exists()) {
            val dec = VaultCrypto.decryptVault(
                desktopFile.readBytes(),
                VaultCrypto.Credentials("interop-secret"),
            )
            assertEquals("Desktop Interop", dec.vault.vaultName.value)
            assertEquals(VaultCrypto.SignatureVerification.VerifiedTrusted, dec.signature)
        }

        val androidVault = Vault.create("Android Interop", "Pixel")
        val login = Card.new(CardKind.Login, androidVault.deviceId, "Pixel", "GitHub").apply {
            username.set("smiley", androidVault.deviceId, "Pixel")
            password.set("v9\$Kp!mQ7#xL2", androidVault.deviceId, "Pixel")
            tags.set(listOf("git", "ssh"), androidVault.deviceId, "Pixel")
        }
        androidVault.addCard(login)
        val androidFile = java.io.File("/tmp/opencode/android_test.cdeck")
        VaultCrypto.saveVaultFile(
            androidFile,
            androidVault,
            VaultCrypto.Credentials("interop-secret"),
            VaultCrypto.KdfParams.balanced(),
        )
        assertTrue(androidFile.exists())
    }

    @Test
    fun attachmentSizeLimitTombstoneGcAndMerge() {
        val v1 = Vault.create("Work", "Pixel")
        val note = Card.new(CardKind.Note, v1.deviceId, "Pixel", "Recovery Keys")
        v1.addCard(note)

        // Exactly 1 MiB (1_048_576 bytes) must be rejected
        var rejected = false
        try {
            v1.addAttachment(note.id, "too_big.bin", ByteArray(Vault.MAX_ATTACHMENT_BYTES))
        } catch (_: IllegalArgumentException) {
            rejected = true
        }
        assertTrue("1 MiB attachment should be rejected", rejected)

        // < 1 MiB accepted
        val payload = "backup-seed-phrase".toByteArray()
        val ref = v1.addAttachment(note.id, "seed.txt", payload)
        assertEquals("seed.txt", ref.filename)
        assertEquals(payload.size.toLong(), ref.size)
        assertEquals(1, note.activeAttachments().size)
        assertEquals(1, v1.blobs.size)

        // Clone to second device before removal
        val v2 = v1.deepCopy()

        // Remove on v1 creates CRDT tombstone and GCs blob
        val key = note.activeAttachments().first().first
        assertTrue(v1.removeAttachment(note.id, key))
        assertEquals(0, note.activeAttachments().size)
        assertEquals("", note.attachments[key]?.value?.blake3Hex)
        assertEquals(0, v1.blobs.size)

        // Merge v1 (tombstone) and v2 (still has active attachment): tombstone wins
        val outcome = VaultMerge.mergeVaults(
            listOf(
                VaultMerge.SourceVaultInput("v1", v1),
                VaultMerge.SourceVaultInput("v2", v2),
            ),
            null,
            "Pixel",
        )
        val mergedNote = outcome.merged.cards[note.id]!!
        assertEquals(0, mergedNote.activeAttachments().size)
        assertEquals(0, outcome.merged.blobs.size)
    }

    @Test
    fun purgedCardsCrdtTombstoneRoundTripAndMerge() {
        val v1 = Vault.create("Work", "Pixel")
        val card = Card.new(CardKind.Login, v1.deviceId, "Pixel", "Old Account").apply {
            username.set("alice", v1.deviceId, "Pixel")
            password.set("s3cr3t", v1.deviceId, "Pixel")
            url.set("https://old.example", v1.deviceId, "Pixel")
        }
        v1.addCard(card)

        // Clone to second device before permanent deletion
        val v2 = v1.deepCopy()

        // Purge on v1 records a CRDT tombstone
        assertTrue(v1.purgeCard(card.id))
        assertFalse(v1.cards.containsKey(card.id))
        assertTrue(v1.purgedCards.containsKey(card.id))

        // CBOR + crypto round-trip preserves purgedCards
        val creds = VaultCrypto.Credentials("pw")
        val enc = VaultCrypto.encryptVault(v1, creds, VaultCrypto.KdfParams.testFast())
        val (dec, _) = VaultCrypto.decryptVault(enc, creds)
        assertTrue(dec.purgedCards.containsKey(card.id))
        assertFalse(dec.cards.containsKey(card.id))

        // Merging dec (purged) with v2 (still has card) keeps the card purged
        val outcome = VaultMerge.mergeVaults(
            listOf(
                VaultMerge.SourceVaultInput("v1", dec),
                VaultMerge.SourceVaultInput("v2", v2),
            ),
            null,
            "Pixel",
        )
        assertFalse(outcome.merged.cards.containsKey(card.id))
        assertTrue(outcome.merged.purgedCards.containsKey(card.id))
    }
}
