package com.ghostshot.app.deletion

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

class DeleteAlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val mediaId = intent.getLongExtra(DeleteScreenshotWorker.KEY_MEDIA_ID, -1L)
        DeletionScheduler.enqueueImmediate(context.applicationContext, mediaId)
    }
}
