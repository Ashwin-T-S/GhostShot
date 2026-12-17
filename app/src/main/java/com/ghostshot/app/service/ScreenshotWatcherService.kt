package com.ghostshot.app.service

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.database.ContentObserver
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.FileObserver
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.MediaStore
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.ghostshot.app.MainActivity
import com.ghostshot.app.R
import com.ghostshot.app.data.GhostShotSettings
import com.ghostshot.app.data.SettingsRepository
import com.ghostshot.app.detector.ScreenshotFinder
import com.ghostshot.app.overlay.ScreenshotNotificationFallback
import com.ghostshot.app.overlay.ScreenshotOverlayManager
import android.provider.Settings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Lightweight, zero-polling foreground service combining:
 * 1. Linux inotify FileObserver (CLOSE_WRITE / MOVED_TO) on the target Screenshots folder for sub-second detection.
 * 2. MediaStore ContentObserver as a fallback for any OEM storage path.
 */
class ScreenshotWatcherService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val isScanning = AtomicBoolean(false)

    @Volatile
    private var cachedSettings: GhostShotSettings = GhostShotSettings()

    private var mediaObserver: ContentObserver? = null
    private var folderObserver: FileObserver? = null
    private var observedFolderPath: String? = null

    override fun onCreate() {
        super.onCreate()
        startForegroundNotification()
        observeSettings()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        mediaObserver?.let {
            runCatching { contentResolver.unregisterContentObserver(it) }
        }
        mediaObserver = null
        stopFileObserver()
        serviceScope.cancel()
        super.onDestroy()
    }

    private fun observeSettings() {
        val repo = SettingsRepository(applicationContext)
        serviceScope.launch {
            repo.settingsFlow.collect { settings ->
                cachedSettings = settings
                updateFileObserver(settings.screenshotFolderUri)
            }
        }
    }

    private fun updateFileObserver(folderUriString: String?) {
        val relative = folderUriString
            ?.let { ScreenshotFinder.extractRelativePath(Uri.parse(it)) }
            ?.trim('/')
            ?: "Pictures/Screenshots"

        @Suppress("DEPRECATION")
        val targetDir = File(Environment.getExternalStorageDirectory(), relative)
        val targetPath = targetDir.absolutePath
        if (targetPath == observedFolderPath) return

        stopFileObserver()
        if (!targetDir.exists() || !targetDir.isDirectory) {
            registerMediaObserverIfNeeded()
            return
        }

        observedFolderPath = targetPath
        val mask = FileObserver.CLOSE_WRITE or FileObserver.MOVED_TO

        val observer = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            object : FileObserver(targetDir, mask) {
                override fun onEvent(event: Int, path: String?) {
                    handleFileEvent(path)
                }
            }
        } else {
            @Suppress("DEPRECATION")
            object : FileObserver(targetPath, mask) {
                override fun onEvent(event: Int, path: String?) {
                    handleFileEvent(path)
                }
            }
        }
        val started = runCatching {
            observer.startWatching()
            true
        }.getOrDefault(false)

        if (started) {
            folderObserver = observer
            // FileObserver is watching the exact screenshot folder; avoid waking on Camera/WhatsApp images
            unregisterMediaObserver()
        } else {
            registerMediaObserverIfNeeded()
        }
    }

    private fun handleFileEvent(fileName: String?) {
        if (fileName.isNullOrBlank()) return
        if (fileName.startsWith(".pending", ignoreCase = true) || fileName.startsWith(".")) return
        triggerFastScan(preferredFileName = fileName)
    }

    private fun stopFileObserver() {
        runCatching { folderObserver?.stopWatching() }
        folderObserver = null
        observedFolderPath = null
    }

    private fun startForegroundNotification() {
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val channel = NotificationChannel(
            CHANNEL_ID,
            "Screenshot Watcher",
            NotificationManager.IMPORTANCE_MIN
        ).apply {
            description = "Keeps zero-polling screenshot detection active in the background"
            setShowBadge(false)
        }
        manager.createNotificationChannel(channel)

        val openAppIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification_ghostshot)
            .setContentTitle("GhostShot is active")
            .setContentText("Watching for new screenshots (0% idle CPU)")
            .setOngoing(true)
            .setSilent(true)
            .setPriority(NotificationCompat.PRIORITY_MIN)
            .setContentIntent(openAppIntent)
            .build()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun registerMediaObserverIfNeeded() {
        if (mediaObserver != null) return
        val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean, uri: Uri?) {
                super.onChange(selfChange, uri)
                triggerFastScan(preferredFileName = null)
            }
        }
        mediaObserver = observer
        contentResolver.registerContentObserver(
            MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
            true,
            observer
        )
    }

    private fun unregisterMediaObserver() {
        mediaObserver?.let {
            runCatching { contentResolver.unregisterContentObserver(it) }
        }
        mediaObserver = null
    }

    private fun triggerFastScan(preferredFileName: String?) {
        // Never cancel an active scan on subsequent onChange events; let it finish immediately.
        if (!isScanning.compareAndSet(false, true)) return

        serviceScope.launch {
            try {
                val settings = cachedSettings
                // Immediate check (0ms), then short backoffs until IS_PENDING clears
                val retryDelaysMs = longArrayOf(0L, 120L, 220L, 350L, 500L)

                for (waitMs in retryDelaysMs) {
                    if (waitMs > 0L) delay(waitMs)
                    val detected = runCatching {
                        ScreenshotFinder.findLatestUnseenScreenshot(
                            context = applicationContext,
                            folderUriString = settings.screenshotFolderUri,
                            preferredFileName = preferredFileName
                        ) ?: if (preferredFileName != null) {
                            ScreenshotFinder.findLatestUnseenScreenshot(
                                context = applicationContext,
                                folderUriString = settings.screenshotFolderUri,
                                preferredFileName = null
                            )
                        } else {
                            null
                        }
                    }.getOrNull()

                    if (detected != null) {
                        if (Settings.canDrawOverlays(applicationContext)) {
                            ScreenshotOverlayManager.show(
                                context = applicationContext,
                                screenshot = detected,
                                presets = settings.activePresets
                            )
                        } else {
                            ScreenshotNotificationFallback.show(
                                context = applicationContext,
                                screenshot = detected,
                                presets = settings.activePresets
                            )
                        }
                        break
                    }
                }
            } finally {
                isScanning.set(false)
            }
        }
    }

    companion object {
        private const val CHANNEL_ID = "ghostshot_watcher_channel"
        private const val NOTIFICATION_ID = 1001

        fun start(context: Context) {
            val intent = Intent(context, ScreenshotWatcherService::class.java)
            ContextCompat.startForegroundService(context, intent)
        }
    }
}
