package org.cipherdeck.android.sync

import org.cipherdeck.android.core.Vault
import org.cipherdeck.android.core.VaultCrypto
import org.cipherdeck.android.core.VaultMerge

data class LocalVaultSnapshot(
    val vault: Vault,
    val bytes: ByteArray,
)

sealed class UnlockedSyncOutcome {
    data class UpToDate(
        val meta: VaultMeta,
    ) : UnlockedSyncOutcome()

    data class Uploaded(
        val meta: VaultMeta,
        val created: Boolean,
    ) : UnlockedSyncOutcome()

    data class MergedAndUploaded(
        val meta: VaultMeta,
        val mergedVault: Vault,
        val changeCount: Int,
    ) : UnlockedSyncOutcome()
}

sealed class LockedSyncOutcome {
    data class UpToDate(
        val meta: VaultMeta,
    ) : LockedSyncOutcome()

    data class Uploaded(
        val meta: VaultMeta,
        val created: Boolean,
    ) : LockedSyncOutcome()

    data class RemoteChangedNeedsUnlock(
        val message: String = STATUS_NEEDS_UNLOCK,
    ) : LockedSyncOutcome()

    companion object {
        const val STATUS_NEEDS_UNLOCK = "Remote vault updated — open & unlock app to merge"
    }
}

object SyncEngine {
    suspend fun syncUnlocked(
        serverUrl: String,
        token: String,
        vaultId: String,
        lastSha256: String,
        creds: VaultCrypto.Credentials,
        kdf: VaultCrypto.KdfParams,
        readLocalState: suspend () -> LocalVaultSnapshot,
        saveMergedLocally: suspend (mergedVault: Vault, mergedBytes: ByteArray) -> Unit,
        maxConflictRetries: Int = 2,
    ): UnlockedSyncOutcome {
        val totalAttempts = maxConflictRetries + 1
        var lastConflict: SyncException? = null

        for (attempt in 1..totalAttempts) {
            val local = readLocalState()
            val localSha = SyncClient.sha256Hex(local.bytes)

            val remoteMeta = try {
                SyncClient.getMeta(serverUrl, token, vaultId)
            } catch (e: SyncException) {
                if (e.statusCode == 404) null else throw e
            }

            if (remoteMeta == null) {
                try {
                    val uploaded = SyncClient.uploadVault(
                        rawBaseUrl = serverUrl,
                        token = token,
                        vaultId = vaultId,
                        bytes = local.bytes,
                        ifNoneMatchStar = true,
                    )
                    return UnlockedSyncOutcome.Uploaded(meta = uploaded, created = true)
                } catch (e: SyncException) {
                    if (e.statusCode == 409 && attempt < totalAttempts) {
                        lastConflict = e
                        continue
                    }
                    throw e
                }
            }

            if (localSha == remoteMeta.sha256) {
                return UnlockedSyncOutcome.UpToDate(meta = remoteMeta)
            }

            if (lastSha256.isNotBlank() && remoteMeta.sha256 == lastSha256) {
                try {
                    val uploaded = SyncClient.uploadVault(
                        rawBaseUrl = serverUrl,
                        token = token,
                        vaultId = vaultId,
                        bytes = local.bytes,
                        ifMatchSha256 = remoteMeta.sha256,
                    )
                    return UnlockedSyncOutcome.Uploaded(meta = uploaded, created = false)
                } catch (e: SyncException) {
                    if (e.statusCode == 409 && attempt < totalAttempts) {
                        lastConflict = e
                        continue
                    }
                    throw e
                }
            }

            val outcome = SyncClient.downloadVault(serverUrl, token, vaultId)
            val downloaded = when (outcome) {
                is DownloadOutcome.Downloaded -> outcome
                is DownloadOutcome.NotModified -> return UnlockedSyncOutcome.UpToDate(meta = remoteMeta)
            }

            val remoteDec = try {
                VaultCrypto.peekHeader(downloaded.bytes)
                VaultCrypto.decryptVault(downloaded.bytes, creds)
            } catch (e: Exception) {
                throw SyncException(
                    statusCode = 0,
                    errorCode = "decrypt_failed",
                    message = "Remote vault could not be decrypted with current master credentials",
                    retryable = false,
                )
            }

            val latestLocal = readLocalState()
            val mergeOutcome = VaultMerge.mergeVaults(
                inputs = listOf(
                    VaultMerge.SourceVaultInput("Local", latestLocal.vault),
                    VaultMerge.SourceVaultInput("Remote", remoteDec.vault),
                ),
                mergedVaultName = latestLocal.vault.vaultName.value,
                localDeviceName = latestLocal.vault.deviceName,
            )
            mergeOutcome.merged.syncConfig =
                latestLocal.vault.syncConfig?.copy() ?: remoteDec.vault.syncConfig?.copy()

            val mergedBytes = VaultCrypto.encryptVault(mergeOutcome.merged, creds, kdf)
            saveMergedLocally(mergeOutcome.merged, mergedBytes)

            try {
                val uploaded = SyncClient.uploadVault(
                    rawBaseUrl = serverUrl,
                    token = token,
                    vaultId = vaultId,
                    bytes = mergedBytes,
                    ifMatchSha256 = downloaded.sha256,
                )
                return UnlockedSyncOutcome.MergedAndUploaded(
                    meta = uploaded,
                    mergedVault = mergeOutcome.merged,
                    changeCount = mergeOutcome.changes.size,
                )
            } catch (e: SyncException) {
                if (e.statusCode == 409 && attempt < totalAttempts) {
                    lastConflict = e
                    continue
                }
                throw e
            }
        }

        throw lastConflict ?: SyncException(409, "conflict", "Sync conflict after retries", retryable = true)
    }

    fun syncLockedBackground(
        serverUrl: String,
        token: String,
        vaultId: String,
        lastSha256: String,
        localBytes: ByteArray,
    ): LockedSyncOutcome {
        val localSha = SyncClient.sha256Hex(localBytes)
        val remoteMeta = try {
            SyncClient.getMeta(serverUrl, token, vaultId)
        } catch (e: SyncException) {
            if (e.statusCode == 404) null else throw e
        }

        if (remoteMeta == null) {
            return try {
                val uploaded = SyncClient.uploadVault(
                    rawBaseUrl = serverUrl,
                    token = token,
                    vaultId = vaultId,
                    bytes = localBytes,
                    ifNoneMatchStar = true,
                )
                LockedSyncOutcome.Uploaded(meta = uploaded, created = true)
            } catch (e: SyncException) {
                if (e.statusCode == 409) {
                    LockedSyncOutcome.RemoteChangedNeedsUnlock()
                } else {
                    throw e
                }
            }
        }

        if (localSha == remoteMeta.sha256) {
            return LockedSyncOutcome.UpToDate(meta = remoteMeta)
        }

        if (lastSha256.isBlank() || remoteMeta.sha256 != lastSha256) {
            return LockedSyncOutcome.RemoteChangedNeedsUnlock()
        }

        return try {
            val uploaded = SyncClient.uploadVault(
                rawBaseUrl = serverUrl,
                token = token,
                vaultId = vaultId,
                bytes = localBytes,
                ifMatchSha256 = lastSha256,
            )
            LockedSyncOutcome.Uploaded(meta = uploaded, created = false)
        } catch (e: SyncException) {
            if (e.statusCode == 409) {
                LockedSyncOutcome.RemoteChangedNeedsUnlock()
            } else {
                throw e
            }
        }
    }
}
