package org.cipherdeck.android.sync

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.cipherdeck.android.data.SettingsStore
import java.io.File

class VaultBackupWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val settings = SettingsStore(applicationContext)
        val prefs = settings.snapshot()

        val serverUrl = prefs["sync.server_url"].orEmpty().trim()
        val authToken = prefs["sync.auth_token"].orEmpty().trim()
        if (serverUrl.isBlank() || authToken.isBlank()) {
            return@withContext Result.failure()
        }

        val vaultFile = resolveVaultFile(
            explicitPath = inputData.getString(KEY_VAULT_PATH),
            lastFilePath = prefs["vault.last_file"],
        ) ?: return@withContext Result.failure()

        val vaultId = prefs["sync.vault_id"]?.takeIf { it.isNotBlank() }
            ?.let { SyncClient.sanitizeVaultId(it) }
            ?: SyncClient.sanitizeVaultId(vaultFile.nameWithoutExtension)
        val lastSha256 = prefs["sync.last_sha256"].orEmpty().trim()

        try {
            val bytes = vaultFile.readBytes()
            when (val outcome = SyncEngine.syncLockedBackground(serverUrl, authToken, vaultId, lastSha256, bytes)) {
                is LockedSyncOutcome.UpToDate -> {
                    settings.setMany(
                        mapOf(
                            "sync.last_sync_at" to System.currentTimeMillis().toString(),
                            "sync.last_status" to "OK",
                            "sync.last_sha256" to outcome.meta.sha256,
                            "sync.last_revision" to outcome.meta.revision.toString(),
                        ),
                    )
                }
                is LockedSyncOutcome.Uploaded -> {
                    settings.setMany(
                        mapOf(
                            "sync.last_sync_at" to System.currentTimeMillis().toString(),
                            "sync.last_status" to "OK",
                            "sync.last_sha256" to outcome.meta.sha256,
                            "sync.last_revision" to outcome.meta.revision.toString(),
                        ),
                    )
                }
                is LockedSyncOutcome.RemoteChangedNeedsUnlock -> {
                    settings.setMany(
                        mapOf(
                            "sync.last_sync_at" to System.currentTimeMillis().toString(),
                            "sync.last_status" to outcome.message,
                        ),
                    )
                }
            }
            Result.success()
        } catch (e: SyncException) {
            settings.setMany(
                mapOf(
                    "sync.last_sync_at" to System.currentTimeMillis().toString(),
                    "sync.last_status" to "Error: ${e.message}",
                ),
            )
            if (e.retryable && runAttemptCount < 3) Result.retry() else Result.failure()
        } catch (e: Exception) {
            settings.setMany(
                mapOf(
                    "sync.last_sync_at" to System.currentTimeMillis().toString(),
                    "sync.last_status" to "Error: ${e.message ?: "Backup failed"}",
                ),
            )
            Result.failure()
        }
    }

    private fun resolveVaultFile(explicitPath: String?, lastFilePath: String?): File? {
        if (!explicitPath.isNullOrBlank()) {
            val f = File(explicitPath)
            if (f.isFile && f.length() >= 96L) return f
        }
        if (!lastFilePath.isNullOrBlank()) {
            val f = File(lastFilePath)
            if (f.isFile && f.length() >= 96L) return f
        }
        val vaultsDir = File(applicationContext.filesDir, "vaults")
        return vaultsDir.listFiles { f -> f.isFile && f.name.endsWith(".cdeck") && f.length() >= 96L }
            ?.maxByOrNull { it.lastModified() }
    }

    companion object {
        const val KEY_VAULT_PATH = "vault_path"
    }
}
