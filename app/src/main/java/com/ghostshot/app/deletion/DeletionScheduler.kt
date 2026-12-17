package com.ghostshot.app.deletion

import android.content.Context
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.workDataOf
import com.ghostshot.app.data.DetectedScreenshot
import com.ghostshot.app.data.ScheduledDeletion
import com.ghostshot.app.data.ScheduledDeletionDb
import com.ghostshot.app.data.TimerPreset
import java.util.concurrent.TimeUnit

/**
 * Schedules zero-polling, battery-friendly background deletion using a single
 * WorkManager OneTimeWorkRequest per item (batched cleanly by Android's JobScheduler
 * and persisted across app kills and device reboots).
 */
object DeletionScheduler {

    fun schedule(
        context: Context,
        screenshot: DetectedScreenshot,
        preset: TimerPreset
    ): ScheduledDeletion {
        val appContext = context.applicationContext
        val deleteAtMillis = System.currentTimeMillis() + preset.durationMillis
        val item = ScheduledDeletion(
            mediaId = screenshot.mediaId,
            mediaUri = screenshot.mediaUri.toString(),
            safTreeUri = screenshot.safTreeUri,
            displayName = screenshot.displayName,
            sizeBytes = screenshot.sizeBytes,
            deleteAtMillis = deleteAtMillis
        )
        ScheduledDeletionDb.getInstance(appContext).upsert(item)
        scheduleWork(appContext, item)
        return item
    }

    fun cancel(context: Context, mediaId: Long) {
        val appContext = context.applicationContext
        ScheduledDeletionDb.getInstance(appContext).deleteByMediaId(mediaId)
        WorkManager.getInstance(appContext).cancelUniqueWork(workName(mediaId))
    }

    fun deleteNow(context: Context, item: ScheduledDeletion) {
        val appContext = context.applicationContext
        val request = OneTimeWorkRequestBuilder<DeleteScreenshotWorker>()
            .setInputData(
                workDataOf(
                    DeleteScreenshotWorker.KEY_MEDIA_ID to item.mediaId,
                    DeleteScreenshotWorker.KEY_FORCE_NOW to true
                )
            )
            .build()
        WorkManager.getInstance(appContext).enqueueUniqueWork(
            workName(item.mediaId),
            ExistingWorkPolicy.REPLACE,
            request
        )
    }

    fun enqueueImmediate(context: Context, mediaId: Long) {
        val appContext = context.applicationContext
        val request = OneTimeWorkRequestBuilder<DeleteScreenshotWorker>()
            .setInputData(workDataOf(DeleteScreenshotWorker.KEY_MEDIA_ID to mediaId))
            .build()
        val uniqueName = if (mediaId > 0L) workName(mediaId) else "due_sweep"
        WorkManager.getInstance(appContext).enqueueUniqueWork(
            uniqueName,
            ExistingWorkPolicy.REPLACE,
            request
        )
    }

    fun processOverdueOnly(context: Context) {
        val appContext = context.applicationContext
        val overdue = ScheduledDeletionDb.getInstance(appContext)
            .getDueItems(System.currentTimeMillis())
        if (overdue.isNotEmpty()) {
            enqueueImmediate(appContext, -1L)
        }
    }

    fun rescheduleAllPending(context: Context) {
        val appContext = context.applicationContext
        val pending = ScheduledDeletionDb.getInstance(appContext).getAllWaiting()
        val now = System.currentTimeMillis()
        var hasOverdue = false

        for (item in pending) {
            if (item.deleteAtMillis <= now) {
                hasOverdue = true
            } else {
                scheduleWork(appContext, item)
            }
        }
        if (hasOverdue) {
            enqueueImmediate(appContext, -1L)
        }
    }

    private fun scheduleWork(context: Context, item: ScheduledDeletion) {
        val delayMs = (item.deleteAtMillis - System.currentTimeMillis()).coerceAtLeast(1_000L)
        val request = OneTimeWorkRequestBuilder<DeleteScreenshotWorker>()
            .setInitialDelay(delayMs, TimeUnit.MILLISECONDS)
            .setInputData(workDataOf(DeleteScreenshotWorker.KEY_MEDIA_ID to item.mediaId))
            .build()

        WorkManager.getInstance(context).enqueueUniqueWork(
            workName(item.mediaId),
            ExistingWorkPolicy.REPLACE,
            request
        )
    }

    private fun workName(mediaId: Long) = "delete_screenshot_$mediaId"
}
