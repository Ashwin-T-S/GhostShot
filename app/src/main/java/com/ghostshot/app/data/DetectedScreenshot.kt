package com.ghostshot.app.data

import android.net.Uri

data class DetectedScreenshot(
    val mediaId: Long,
    val mediaUri: Uri,
    val safTreeUri: String?,
    val displayName: String,
    val relativePath: String,
    val sizeBytes: Long,
    val dateAddedSeconds: Long
)
