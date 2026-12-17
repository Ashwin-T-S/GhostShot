package com.ghostshot.app.detector

import android.content.ContentUris
import android.content.Context
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import com.ghostshot.app.data.DetectedScreenshot
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Loads existing screenshots in the user's selected folder for Swipe & Sort triage.
 */
object ScreenshotCatalog {

    suspend fun loadUnsortedScreenshots(
        context: Context,
        folderUriString: String?,
        excludeMediaIds: Set<Long>
    ): List<DetectedScreenshot> = withContext(Dispatchers.IO) {
        val expectedRelativePath = folderUriString
            ?.let { ScreenshotFinder.extractRelativePath(Uri.parse(it)) }
            ?.trimEnd('/')

        val projection = buildList {
            add(MediaStore.Images.Media._ID)
            add(MediaStore.Images.Media.DISPLAY_NAME)
            add(MediaStore.Images.Media.DATE_ADDED)
            add(MediaStore.Images.Media.SIZE)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                add(MediaStore.Images.Media.RELATIVE_PATH)
                add(MediaStore.Images.Media.IS_PENDING)
            } else {
                @Suppress("DEPRECATION")
                add(MediaStore.Images.Media.DATA)
            }
        }.toTypedArray()

        val sortOrder = "${MediaStore.Images.Media.DATE_ADDED} DESC, ${MediaStore.Images.Media._ID} DESC"
        val results = mutableListOf<DetectedScreenshot>()

        runCatching {
            context.contentResolver.query(
                MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                projection,
                null,
                null,
                sortOrder
            )?.use { cursor ->
                val idCol = cursor.getColumnIndexOrThrow(MediaStore.Images.Media._ID)
                val nameCol = cursor.getColumnIndexOrThrow(MediaStore.Images.Media.DISPLAY_NAME)
                val dateCol = cursor.getColumnIndexOrThrow(MediaStore.Images.Media.DATE_ADDED)
                val sizeCol = cursor.getColumnIndexOrThrow(MediaStore.Images.Media.SIZE)
                val relCol = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    cursor.getColumnIndex(MediaStore.Images.Media.RELATIVE_PATH)
                } else -1
                val pendingCol = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    cursor.getColumnIndex(MediaStore.Images.Media.IS_PENDING)
                } else -1
                val dataCol = if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
                    @Suppress("DEPRECATION")
                    cursor.getColumnIndex(MediaStore.Images.Media.DATA)
                } else -1

                while (cursor.moveToNext()) {
                    if (pendingCol >= 0 && cursor.getInt(pendingCol) != 0) continue

                    val id = cursor.getLong(idCol)
                    if (excludeMediaIds.contains(id)) continue

                    val displayName = cursor.getString(nameCol) ?: continue
                    if (displayName.startsWith(".pending", ignoreCase = true)) continue

                    val relPath = when {
                        relCol >= 0 -> cursor.getString(relCol).orEmpty().trimEnd('/')
                        dataCol >= 0 -> cursor.getString(dataCol).orEmpty()
                        else -> ""
                    }

                    val matches = if (!expectedRelativePath.isNullOrBlank()) {
                        relPath.equals(expectedRelativePath, ignoreCase = true) ||
                            relPath.endsWith("/$expectedRelativePath", ignoreCase = true) ||
                            relPath.contains(expectedRelativePath, ignoreCase = true)
                    } else {
                        relPath.contains("Screenshot", ignoreCase = true) ||
                            displayName.startsWith("Screenshot", ignoreCase = true)
                    }

                    if (!matches) continue

                    val mediaUri = ContentUris.withAppendedId(
                        MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                        id
                    )

                    results.add(
                        DetectedScreenshot(
                            mediaId = id,
                            mediaUri = mediaUri,
                            safTreeUri = folderUriString,
                            displayName = displayName,
                            relativePath = relPath,
                            sizeBytes = cursor.getLong(sizeCol),
                            dateAddedSeconds = cursor.getLong(dateCol)
                        )
                    )
                }
            }
        }

        results
    }
}
