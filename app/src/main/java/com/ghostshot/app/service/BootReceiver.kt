package com.ghostshot.app.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.ghostshot.app.data.SettingsRepository
import com.ghostshot.app.deletion.DeletionScheduler
import com.ghostshot.app.permissions.PermissionManager
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED) return

        val appContext = context.applicationContext
        DeletionScheduler.rescheduleAllPending(appContext)

        val settings = runBlocking {
            SettingsRepository(appContext).settingsFlow.first()
        }
        val status = PermissionManager.checkStatus(
            context = appContext,
            savedFolderUri = settings.screenshotFolderUri,
            savedFolderDisplay = settings.screenshotFolderDisplay
        )
        if (status.hasReadMediaPermission && status.hasOverlayPermission) {
            ScreenshotWatcherService.start(appContext)
        }
    }
}
