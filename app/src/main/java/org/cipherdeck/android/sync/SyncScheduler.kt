package org.cipherdeck.android.sync

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.workDataOf
import java.util.concurrent.TimeUnit

object SyncScheduler {
    const val MODE_OFF = "off"
    const val MODE_DAILY = "daily"
    const val MODE_ON_EDIT = "on_edit"

    private const val DAILY_WORK_NAME = "cipherdeck_daily_backup"
    private const val ON_EDIT_WORK_NAME = "cipherdeck_on_edit_backup"

    private val networkConstraints = Constraints.Builder()
        .setRequiredNetworkType(NetworkType.CONNECTED)
        .build()

    fun syncScheduleForMode(
        context: Context,
        mode: String,
        serverUrl: String,
        authToken: String,
    ) {
        val wm = WorkManager.getInstance(context)
        if (mode == MODE_DAILY && serverUrl.isNotBlank() && authToken.isNotBlank()) {
            val request = PeriodicWorkRequestBuilder<VaultBackupWorker>(24, TimeUnit.HOURS)
                .setConstraints(networkConstraints)
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 1, TimeUnit.MINUTES)
                .build()
            wm.enqueueUniquePeriodicWork(
                DAILY_WORK_NAME,
                ExistingPeriodicWorkPolicy.UPDATE,
                request,
            )
        } else {
            wm.cancelUniqueWork(DAILY_WORK_NAME)
        }
    }

    fun enqueueOnEditBackup(context: Context, vaultPath: String) {
        val request = OneTimeWorkRequestBuilder<VaultBackupWorker>()
            .setInitialDelay(3, TimeUnit.SECONDS)
            .setConstraints(networkConstraints)
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
            .setInputData(workDataOf(VaultBackupWorker.KEY_VAULT_PATH to vaultPath))
            .build()
        WorkManager.getInstance(context).enqueueUniqueWork(
            ON_EDIT_WORK_NAME,
            ExistingWorkPolicy.REPLACE,
            request,
        )
    }
}
