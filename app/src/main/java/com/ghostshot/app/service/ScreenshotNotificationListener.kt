package com.ghostshot.app.service

import android.app.Notification
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import com.ghostshot.app.data.GhostShotSettings
import com.ghostshot.app.data.SettingsRepository
import com.ghostshot.app.detector.ScreenshotFinder
import com.ghostshot.app.overlay.ScreenshotOverlayManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean

/**
 * OS-bound listener that wakes up strictly on screenshot-related notifications,
 * checks MediaStore/SAF, and opens the floating timer pop-up overlay.
 */
class ScreenshotNotificationListener : NotificationListenerService() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val isScanning = AtomicBoolean(false)

    @Volatile
    private var cachedSettings: GhostShotSettings = GhostShotSettings()

    override fun onCreate() {
        super.onCreate()
        val repo = SettingsRepository(applicationContext)
        serviceScope.launch {
            repo.settingsFlow.collect { settings ->
                cachedSettings = settings
            }
        }
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        if (sbn == null) return
        if (sbn.packageName == packageName) return
        if (!isStrictScreenshotNotification(sbn)) return

        if (!isScanning.compareAndSet(false, true)) {
            return
        }

        serviceScope.launch {
            try {
                val settings = cachedSettings
                val retryDelaysMs = longArrayOf(0L, 150L, 350L)

                for (waitMs in retryDelaysMs) {
                    if (waitMs > 0L) delay(waitMs)
                    val detected = runCatching {
                        ScreenshotFinder.findLatestUnseenScreenshot(
                            context = applicationContext,
                            folderUriString = settings.screenshotFolderUri
                        )
                    }.getOrNull()

                    if (detected != null) {
                        ScreenshotOverlayManager.show(
                            context = applicationContext,
                            screenshot = detected,
                            presets = settings.activePresets
                        )
                        break
                    }
                }
            } finally {
                isScanning.set(false)
            }
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        serviceScope.cancel()
    }

    private fun isStrictScreenshotNotification(sbn: StatusBarNotification): Boolean {
        val pkg = sbn.packageName.orEmpty()
        if (pkg != "com.android.systemui" && !pkg.contains("screenshot", ignoreCase = true)) {
            return false
        }

        val notification = sbn.notification ?: return false
        val extras = notification.extras
        val title = extras?.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
        val text = extras?.getCharSequence(Notification.EXTRA_TEXT)?.toString().orEmpty()
        val bigText = extras?.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString().orEmpty()
        val channel = notification.channelId.orEmpty()
        val tag = sbn.tag.orEmpty()

        return channel.contains("scn", ignoreCase = true) ||
            channel.contains("screenshot", ignoreCase = true) ||
            tag.contains("screenshot", ignoreCase = true) ||
            title.contains("screenshot", ignoreCase = true) ||
            text.contains("screenshot", ignoreCase = true) ||
            bigText.contains("screenshot", ignoreCase = true) ||
            pkg.contains("screenshot", ignoreCase = true)
    }
}
