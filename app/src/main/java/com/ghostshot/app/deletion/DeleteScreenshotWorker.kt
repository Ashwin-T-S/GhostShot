package com.ghostshot.app.deletion

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.ghostshot.app.data.DeletionMode
import com.ghostshot.app.data.ScheduledDeletion
import com.ghostshot.app.data.ScheduledDeletionDb
import com.ghostshot.app.data.SettingsRepository
import kotlinx.coroutines.flow.first

/**
 * Executes due screenshot removals in the background according to the configured DeletionMode.
 */
class DeleteScreenshotWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val db = ScheduledDeletionDb.getInstance(applicationContext)
        val settingsRepo = SettingsRepository(applicationContext)
        val settings = settingsRepo.settingsFlow.first()

        val targetMediaId = inputData.getLong(KEY_MEDIA_ID, -1L)
        val forceNow = inputData.getBoolean(KEY_FORCE_NOW, false)
        val now = System.currentTimeMillis()

        val itemsToProcess = if (targetMediaId > 0L) {
            listOfNotNull(db.getByMediaId(targetMediaId))
        } else {
            db.getDueItems(now)
        }

        var hadRetryableFailure = false
        for (item in itemsToProcess) {
            if (!forceNow && item.deleteAtMillis > now + 2_000L) {
                continue
            }
            if (!processItem(db, settingsRepo, item, settings.deletionMode)) {
                hadRetryableFailure = true
            }
        }

        for (due in db.getDueItems(System.currentTimeMillis())) {
            if (!processItem(db, settingsRepo, due, settings.deletionMode)) {
                hadRetryableFailure = true
            }
        }

        return if (hadRetryableFailure) Result.retry() else Result.success()
    }

    private suspend fun processItem(
        db: ScheduledDeletionDb,
        settingsRepo: SettingsRepository,
        item: ScheduledDeletion,
        mode: DeletionMode
    ): Boolean {
        return when (ScreenshotDeleter.executeRemoval(applicationContext, item, mode)) {
            DeletionOutcome.DELETED -> {
                db.deleteByMediaId(item.mediaId)
                settingsRepo.recordDeletion(item.sizeBytes)
                true
            }
            DeletionOutcome.MOVED_TO_BIN -> {
                db.deleteByMediaId(item.mediaId)
                true
            }
            DeletionOutcome.ALREADY_GONE -> {
                db.deleteByMediaId(item.mediaId)
                true
            }
            DeletionOutcome.FAILED -> false
        }
    }

    companion object {
        const val KEY_MEDIA_ID = "media_id"
        const val KEY_FORCE_NOW = "force_now"
    }
}
