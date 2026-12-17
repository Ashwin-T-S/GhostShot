package com.ghostshot.app.overlay

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.core.app.NotificationCompat
import com.ghostshot.app.MainActivity
import com.ghostshot.app.R
import com.ghostshot.app.data.DetectedScreenshot
import com.ghostshot.app.data.DurationUnit
import com.ghostshot.app.data.TimerPreset
import com.ghostshot.app.deletion.DeletionScheduler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * Fallback prompt used when Overlay Permission is not yet unlocked (e.g., Android Restricted Settings).
 * Posts an actionable notification with quick timer buttons so GhostShot works out of the box.
 */
object ScreenshotNotificationFallback {

    private const val CHANNEL_ID = "ghostshot_prompt_channel"

    fun show(
        context: Context,
        screenshot: DetectedScreenshot,
        presets: List<TimerPreset>
    ) {
        val appContext = context.applicationContext
        val manager = appContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

        val channel = NotificationChannel(
            CHANNEL_ID,
            "Screenshot Timer Prompt",
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = "Quick timer actions when floating overlay permission is off"
        }
        manager.createNotificationChannel(channel)

        val notifId = (screenshot.mediaId.toInt() and 0x7FFFFFFF).coerceAtLeast(2000)

        val openAppIntent = PendingIntent.getActivity(
            appContext,
            notifId,
            Intent(appContext, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val builder = NotificationCompat.Builder(appContext, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification_ghostshot)
            .setContentTitle("Screenshot captured")
            .setContentText("Choose when to delete ${screenshot.displayName}")
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setContentIntent(openAppIntent)

        // Android notifications support up to 3 action buttons: add first 2 timers + Keep
        presets.take(2).forEachIndexed { idx, preset ->
            val actionIntent = Intent(appContext, NotificationPromptReceiver::class.java).apply {
                action = NotificationPromptReceiver.ACTION_SCHEDULE
                putExtra(NotificationPromptReceiver.EXTRA_NOTIF_ID, notifId)
                putExtra(NotificationPromptReceiver.EXTRA_MEDIA_ID, screenshot.mediaId)
                putExtra(NotificationPromptReceiver.EXTRA_MEDIA_URI, screenshot.mediaUri.toString())
                putExtra(NotificationPromptReceiver.EXTRA_SAF_TREE_URI, screenshot.safTreeUri)
                putExtra(NotificationPromptReceiver.EXTRA_DISPLAY_NAME, screenshot.displayName)
                putExtra(NotificationPromptReceiver.EXTRA_SIZE_BYTES, screenshot.sizeBytes)
                putExtra(NotificationPromptReceiver.EXTRA_VALUE, preset.value)
                putExtra(NotificationPromptReceiver.EXTRA_UNIT, preset.unit.name)
            }
            val pi = PendingIntent.getBroadcast(
                appContext,
                notifId * 10 + idx,
                actionIntent,
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )
            builder.addAction(0, preset.shortLabel, pi)
        }

        val keepIntent = Intent(appContext, NotificationPromptReceiver::class.java).apply {
            action = NotificationPromptReceiver.ACTION_KEEP
            putExtra(NotificationPromptReceiver.EXTRA_NOTIF_ID, notifId)
        }
        val keepPi = PendingIntent.getBroadcast(
            appContext,
            notifId * 10 + 9,
            keepIntent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        builder.addAction(0, "Keep", keepPi)

        runCatching {
            manager.notify(notifId, builder.build())
        }
    }
}

class NotificationPromptReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val appContext = context.applicationContext
        val notifId = intent.getIntExtra(EXTRA_NOTIF_ID, -1)
        if (notifId > 0) {
            val manager = appContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            manager.cancel(notifId)
        }

        if (intent.action != ACTION_SCHEDULE) return

        val mediaId = intent.getLongExtra(EXTRA_MEDIA_ID, -1L)
        val mediaUri = intent.getStringExtra(EXTRA_MEDIA_URI) ?: return
        val safTreeUri = intent.getStringExtra(EXTRA_SAF_TREE_URI)
        val displayName = intent.getStringExtra(EXTRA_DISPLAY_NAME) ?: "Screenshot"
        val sizeBytes = intent.getLongExtra(EXTRA_SIZE_BYTES, 0L)
        val value = intent.getIntExtra(EXTRA_VALUE, 45)
        val unitName = intent.getStringExtra(EXTRA_UNIT) ?: DurationUnit.MINUTES.name
        val unit = runCatching { DurationUnit.valueOf(unitName) }.getOrDefault(DurationUnit.MINUTES)

        val screenshot = DetectedScreenshot(
            mediaId = mediaId,
            mediaUri = Uri.parse(mediaUri),
            safTreeUri = safTreeUri,
            displayName = displayName,
            relativePath = "",
            sizeBytes = sizeBytes,
            dateAddedSeconds = System.currentTimeMillis() / 1000L
        )
        val preset = TimerPreset(id = 0, value = value, unit = unit, enabled = true)

        val pendingResult = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                DeletionScheduler.schedule(appContext, screenshot, preset)
            } finally {
                pendingResult.finish()
            }
        }
        Toast.makeText(
            appContext,
            "Scheduled to delete in ${preset.shortLabel}",
            Toast.LENGTH_SHORT
        ).show()
    }

    companion object {
        const val ACTION_SCHEDULE = "com.ghostshot.app.ACTION_SCHEDULE_FROM_NOTIFICATION"
        const val ACTION_KEEP = "com.ghostshot.app.ACTION_KEEP_FROM_NOTIFICATION"

        const val EXTRA_NOTIF_ID = "notif_id"
        const val EXTRA_MEDIA_ID = "media_id"
        const val EXTRA_MEDIA_URI = "media_uri"
        const val EXTRA_SAF_TREE_URI = "saf_tree_uri"
        const val EXTRA_DISPLAY_NAME = "display_name"
        const val EXTRA_SIZE_BYTES = "size_bytes"
        const val EXTRA_VALUE = "value"
        const val EXTRA_UNIT = "unit"
    }
}
