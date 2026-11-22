package org.cipherdeck.android.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.security.SecureRandom
import kotlin.io.path.createTempDirectory

class DraftCryptoTest {

    @Test
    fun hasAnyInputDetectsNonEmptyFields() {
        assertFalse(CardDraft(kind = CardKind.Login).hasAnyInput())
        assertFalse(CardDraft(kind = CardKind.Note, title = "   ", notes = "\n ").hasAnyInput())
        assertFalse(
            CardDraft(
                kind = CardKind.Login,
                customFields = listOf(Triple("  ", " ", true)),
            ).hasAnyInput(),
        )

        assertTrue(CardDraft(kind = CardKind.Login, title = "Bank").hasAnyInput())
        assertTrue(CardDraft(kind = CardKind.Login, password = " ").hasAnyInput())
        assertTrue(CardDraft(kind = CardKind.Note, notes = "hello").hasAnyInput())
        assertTrue(
            CardDraft(
                kind = CardKind.Login,
                customFields = listOf(Triple("PIN", "1234", true)),
            ).hasAnyInput(),
        )
    }

    @Test
    fun encryptDecryptRoundTripIncludingLargeNote() {
        val seed = ByteArray(32).also { SecureRandom().nextBytes(it) }
        val longNote = "Line of markdown text.\n".repeat(4000) // > 80 KB
        val draft = CardDraft(
            kind = CardKind.Login,
            title = "GitHub",
            username = "woosah",
            email = "woosah@example.com",
            password = "s3cr3t-password!",
            url = "https://github.com",
            folder = "Work",
            tagsText = "git, dev",
            iconColor = "purple",
            favorite = true,
            notes = longNote,
            customFields = listOf(
                Triple("Recovery", "code-123", true),
                Triple("Account ID", "998877", false),
            ),
            updatedAtMs = 1_700_000_000_000L,
        )

        val encrypted = DraftCrypto.encryptDraft(draft, seed)
        val decrypted = DraftCrypto.decryptDraft(encrypted, seed)
        assertEquals(draft, decrypted)

        val wrongSeed = ByteArray(32).also { SecureRandom().nextBytes(it) }
        val failed = runCatching { DraftCrypto.decryptDraft(encrypted, wrongSeed) }.isFailure
        assertTrue(failed)
    }

    @Test
    fun saveAndLoadDraftFile() {
        val dir = createTempDirectory("cipherdeck_draft_test").toFile()
        try {
            val seed = ByteArray(32).also { SecureRandom().nextBytes(it) }
            val file = File(dir, "vault.cdeck.draft")
            assertNull(DraftCrypto.loadDraftFile(file, seed))

            val draft = CardDraft(
                kind = CardKind.Note,
                title = "Recovery Codes",
                notes = "- [ ] Store offline",
                updatedAtMs = 1_700_000_001_000L,
            )
            DraftCrypto.saveDraftFile(file, draft, seed)
            val loaded = DraftCrypto.loadDraftFile(file, seed)
            assertNotNull(loaded)
            assertEquals(draft, loaded)

            // Corrupted file returns null safely
            file.writeBytes(byteArrayOf(1, 2, 3, 4))
            assertNull(DraftCrypto.loadDraftFile(file, seed))
        } finally {
            dir.deleteRecursively()
        }
    }
}
