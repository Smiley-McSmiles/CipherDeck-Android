package org.cipherdeck.android.core

import java.util.UUID

object VaultMerge {
    enum class DedupeScope {
        Global,
        Folder,
    }

    data class MergeOptions(
        val dedupeEnabled: Boolean = true,
        val matchTitle: Boolean = true,
        val matchUsername: Boolean = true,
        val matchUrl: Boolean = false,
        val caseSensitive: Boolean = false,
        val scope: DedupeScope = DedupeScope.Global,
        val maxFieldHistory: Int = 16,
    )

    enum class MergeChangeKind {
        Added,
        Updated,
        Deduplicated,
        Deleted,
    }

    data class MergeChange(
        val kind: MergeChangeKind,
        val cardId: UUID,
        val cardKind: CardKind,
        val title: String,
        val username: String,
        val folder: String,
        val sourceLabel: String,
        val changedFields: List<String>,
        val details: String,
    )

    data class SourceVaultInput(
        val label: String,
        val vault: Vault,
    )

    data class SourceSummary(
        val label: String,
        val deviceName: String,
        val cardCount: Int,
        val signature: VaultCrypto.SignatureVerification,
    )

    data class MergeOutcome(
        val merged: Vault,
        val sources: List<SourceSummary>,
        val changes: List<MergeChange>,
    )

    private fun norm(s: String, caseSensitive: Boolean): String {
        val t = s.trim()
        return if (caseSensitive) t else t.lowercase()
    }

    private fun dedupeKey(card: Card, opts: MergeOptions): String? {
        if (!opts.dedupeEnabled || card.isDeleted()) return null
        val title = norm(card.title.value, opts.caseSensitive)
        if (title.isEmpty() && opts.matchTitle) return null
        val parts = mutableListOf(if (card.kind.value == CardKind.Login) "L" else "N")
        if (opts.scope == DedupeScope.Folder) parts += norm(card.folder.value, opts.caseSensitive)
        if (opts.matchTitle) parts += title
        if (opts.matchUsername) parts += norm(card.username.value, opts.caseSensitive)
        if (opts.matchUrl) parts += norm(card.url.value, opts.caseSensitive)
        return parts.joinToString("\u001F")
    }

    private fun mergeCardFields(target: Card, incoming: Card, maxHistory: Int): List<String> {
        val changed = mutableListOf<String>()
        if (target.kind.mergeFrom(incoming.kind, maxHistory)) changed += "Type"
        if (target.title.mergeFrom(incoming.title, maxHistory)) changed += "Title"
        if (target.username.mergeFrom(incoming.username, maxHistory)) changed += "Username"
        if (target.password.mergeFrom(incoming.password, maxHistory)) changed += "Password"
        if (target.email.mergeFrom(incoming.email, maxHistory)) changed += "Email"
        if (target.url.mergeFrom(incoming.url, maxHistory)) changed += "URL"
        if (target.notesMarkdown.mergeFrom(incoming.notesMarkdown, maxHistory)) changed += "Notes"
        if (target.folder.mergeFrom(incoming.folder, maxHistory)) changed += "Folder"
        if (target.tags.mergeFrom(incoming.tags, maxHistory)) changed += "Tags"
        if (target.favorite.mergeFrom(incoming.favorite, maxHistory)) changed += "Favorite"
        if (target.iconColor.mergeFrom(incoming.iconColor, maxHistory)) changed += "Icon Color"
        if (target.totp.mergeFrom(incoming.totp, maxHistory)) changed += "TOTP"
        if (target.passkeys.mergeFrom(incoming.passkeys, maxHistory)) changed += "Passkeys"

        for ((k, incField) in incoming.customFields) {
            val existing = target.customFields[k]
            if (existing != null) {
                if (existing.mergeFrom(incField, maxHistory)) changed += "Field:$k"
            } else {
                target.customFields[k] = incField.deepCopy()
                changed += "Field:$k"
            }
        }

        for ((k, incAtt) in incoming.attachments) {
            val existing = target.attachments[k]
            if (existing != null) {
                if (existing.mergeFrom(incAtt, maxHistory)) changed += "Attachment:$k"
            } else {
                target.attachments[k] = incAtt.deepCopy()
                changed += "Attachment:$k"
            }
        }

        val tDel = target.deleted
        val iDel = incoming.deleted
        if (tDel != null && iDel != null) {
            target.deleted = if (tDel >= iDel) tDel else iDel
        } else if (tDel == null && iDel != null) {
            target.deleted = iDel
        }

        if (incoming.createdAtMs > 0 && (target.createdAtMs == 0L || incoming.createdAtMs < target.createdAtMs)) {
            target.createdAtMs = incoming.createdAtMs
        }

        return changed
    }

    fun mergeVaults(
        inputs: List<SourceVaultInput>,
        mergedVaultName: String?,
        localDeviceName: String,
        opts: MergeOptions = MergeOptions(),
    ): MergeOutcome {
        val baseName = mergedVaultName?.takeIf { it.isNotBlank() }
            ?: inputs.firstOrNull()?.vault?.vaultName?.value?.takeIf { it.isNotBlank() }
            ?: "Merged Vault"

        val merged = Vault.create(baseName, localDeviceName)
        val sources = mutableListOf<SourceSummary>()
        val changes = mutableListOf<MergeChange>()
        val dedupeIndex = HashMap<String, UUID>()

        for (src in inputs) {
            val sig = VaultCrypto.verifyVaultSignature(src.vault)
            sources += SourceSummary(
                label = src.label,
                deviceName = src.vault.deviceName,
                cardCount = src.vault.activeCards().size,
                signature = sig,
            )

            for ((devId, devInfo) in src.vault.trustedDevices) {
                val existing = merged.trustedDevices[devId]
                if (existing == null) {
                    merged.trustedDevices[devId] = devInfo
                } else if (
                    (existing.mlDsaPubkey.isEmpty() && devInfo.mlDsaPubkey.isNotEmpty()) ||
                    (existing.pqKemPubkey.isEmpty() && devInfo.pqKemPubkey.isNotEmpty())
                ) {
                    merged.trustedDevices[devId] = existing.copy(
                        mlDsaPubkey = if (existing.mlDsaPubkey.isEmpty()) devInfo.mlDsaPubkey else existing.mlDsaPubkey,
                        pqKemPubkey = if (existing.pqKemPubkey.isEmpty()) devInfo.pqKemPubkey else existing.pqKemPubkey,
                    )
                }
            }
            for (slot in src.vault.recoverySlots) {
                if (merged.recoverySlots.none { it.slotId == slot.slotId }) {
                    merged.recoverySlots.add(slot)
                }
            }
            for ((hex, bytes) in src.vault.blobs) {
                merged.blobs.putIfAbsent(hex, bytes.copyOf())
            }
            for ((cardId, purgeHlc) in src.vault.purgedCards) {
                val cur = merged.purgedCards[cardId]
                if (cur == null || purgeHlc > cur) {
                    merged.purgedCards[cardId] = purgeHlc
                }
            }
            merged.vaultName.mergeFrom(src.vault.vaultName, opts.maxFieldHistory)

            for (card in src.vault.cards.values) {
                val existing = merged.cards[card.id]
                if (existing != null) {
                    val wasDeleted = existing.isDeleted()
                    val changedFields = mergeCardFields(existing, card, opts.maxFieldHistory)
                    val nowDeleted = existing.isDeleted()
                    if (!wasDeleted && nowDeleted) {
                        changes += MergeChange(
                            kind = MergeChangeKind.Deleted,
                            cardId = existing.id,
                            cardKind = existing.kind.value,
                            title = existing.title.value,
                            username = existing.username.value,
                            folder = existing.folder.value,
                            sourceLabel = src.label,
                            changedFields = changedFields,
                            details = "Marked deleted by newer tombstone",
                        )
                    } else if (changedFields.isNotEmpty()) {
                        changes += MergeChange(
                            kind = MergeChangeKind.Updated,
                            cardId = existing.id,
                            cardKind = existing.kind.value,
                            title = existing.title.value,
                            username = existing.username.value,
                            folder = existing.folder.value,
                            sourceLabel = src.label,
                            changedFields = changedFields,
                            details = "Updated ${changedFields.joinToString(", ")}",
                        )
                    }
                    continue
                }

                val key = dedupeKey(card, opts)
                val targetId = if (key != null) dedupeIndex[key] else null
                if (targetId != null) {
                    val target = merged.cards[targetId]
                    if (target != null) {
                        val changedFields = mergeCardFields(target, card, opts.maxFieldHistory)
                        changes += MergeChange(
                            kind = MergeChangeKind.Deduplicated,
                            cardId = target.id,
                            cardKind = target.kind.value,
                            title = target.title.value,
                            username = target.username.value,
                            folder = target.folder.value,
                            sourceLabel = src.label,
                            changedFields = changedFields,
                            details = "Merged matching duplicate from ${src.label}",
                        )
                        continue
                    }
                }

                val copy = card.deepCopy()
                merged.cards[copy.id] = copy
                if (key != null) dedupeIndex[key] = copy.id
                if (!copy.isDeleted()) {
                    changes += MergeChange(
                        kind = MergeChangeKind.Added,
                        cardId = copy.id,
                        cardKind = copy.kind.value,
                        title = copy.title.value,
                        username = copy.username.value,
                        folder = copy.folder.value,
                        sourceLabel = src.label,
                        changedFields = emptyList(),
                        details = "New card from ${src.label}",
                    )
                }
            }
        }

        // Reconcile purge tombstones against merged cards
        val survivingPurges = linkedMapOf<UUID, Hlc>()
        for ((cardId, purgeHlc) in merged.purgedCards) {
            val card = merged.cards[cardId]
            if (card != null) {
                if (purgeHlc >= card.maxHlc()) {
                    val removed = merged.cards.remove(cardId)
                    if (removed != null) {
                        changes += MergeChange(
                            kind = MergeChangeKind.Deleted,
                            cardId = removed.id,
                            cardKind = removed.kind.value,
                            title = removed.title.value,
                            username = removed.username.value,
                            folder = removed.folder.value,
                            sourceLabel = "Purge tombstone",
                            changedFields = emptyList(),
                            details = "Permanently deleted by newer purge tombstone",
                        )
                    }
                    survivingPurges[cardId] = purgeHlc
                }
            } else {
                survivingPurges[cardId] = purgeHlc
            }
        }
        merged.purgedCards.clear()
        merged.purgedCards.putAll(survivingPurges)

        merged.gcBlobs()
        return MergeOutcome(merged, sources, changes)
    }
}
