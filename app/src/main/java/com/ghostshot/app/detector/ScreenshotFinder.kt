package com.ghostshot.app.detector

import android.content.ContentUris
import android.content.Context
import android.net.Uri
import android.os.Build
import android.provider.DocumentsContract
import android.provider.MediaStore
import com.ghostshot.app.data.DetectedScreenshot
import java.util.Collections

/**
 * Fast, zero-directory-scan MediaStore lookup for newly completed screenshots.
 * Avoids slow SAF DocumentFile.findFile() directory listings at pop-up time.
 */
object ScreenshotFinder {

    private const val RECENT_WINDOW_SECONDS = 25L
    private const val MAX_SEEN_CACHE = 64

    private val seenKeys: MutableSet<String> =
        Collections.synchronizedSet(LinkedHashSet())

    fun findLatestUnseenScreenshot(
        context: Context,
        folderUriString: String?,
        preferredFileName: String? = null
    ): DetectedScreenshot? {
        val nowSeconds = System.currentTimeMillis() / 1000L
        val minDateAdded = nowSeconds - RECENT_WINDOW_SECONDS

        val expectedRelativePath = folderUriString
            ?.let { extractRelativePath(Uri.parse(it)) }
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

        val selection = "${MediaStore.Images.Media.DATE_ADDED} >= ?"
        val selectionArgs = arrayOf(minDateAdded.toString())
        val sortOrder = "${MediaStore.Images.Media.DATE_ADDED} DESC, ${MediaStore.Images.Media._ID} DESC"

        context.contentResolver.query(
            MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
            projection,
            selection,
            selectionArgs,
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
                if (pendingCol >= 0 && cursor.getInt(pendingCol) != 0) {
                    continue
                }

                val id = cursor.getLong(idCol)
                val displayName = cursor.getString(nameCol) ?: continue
                if (displayName.startsWith(".pending", ignoreCase = true)) {
                    continue
                }
                if (preferredFileName != null && !displayName.equals(preferredFileName, ignoreCase = true)) {
                    continue
                }

                val dateAdded = cursor.getLong(dateCol)
                val sizeBytes = cursor.getLong(sizeCol)
                val relPath = when {
                    relCol >= 0 -> cursor.getString(relCol).orEmpty().trimEnd('/')
                    dataCol >= 0 -> cursor.getString(dataCol).orEmpty()
                    else -> ""
                }

                if (!matchesTargetFolder(relPath, displayName, expectedRelativePath)) {
                    continue
                }

                val dedupKey = "$id:$displayName"
                if (seenKeys.contains(dedupKey)) {
                    continue
                }

                val mediaUri = ContentUris.withAppendedId(
                    MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                    id
                )

                markSeen(dedupKey)
                return DetectedScreenshot(
                    mediaId = id,
                    mediaUri = mediaUri,
                    safTreeUri = folderUriString,
                    displayName = displayName,
                    relativePath = relPath,
                    sizeBytes = sizeBytes,
                    dateAddedSeconds = dateAdded
                )
            }
        }

        return null
    }

    fun extractRelativePath(treeUri: Uri): String? {
        return runCatching {
            val docId = DocumentsContract.getTreeDocumentId(treeUri)
            val colonIndex = docId.indexOf(':')
            if (colonIndex >= 0 && colonIndex + 1 < docId.length) {
                docId.substring(colonIndex + 1)
            } else {
                docId
            }
        }.getOrNull()
    }

    private fun matchesTargetFolder(
        actualRelativePath: String,
        displayName: String,
        expectedRelativePath: String?
    ): Boolean {
        if (!expectedRelativePath.isNullOrBlank()) {
            return actualRelativePath.equals(expectedRelativePath, ignoreCase = true) ||
                actualRelativePath.endsWith("/$expectedRelativePath", ignoreCase = true) ||
                actualRelativePath.contains(expectedRelativePath, ignoreCase = true)
        }
        return actualRelativePath.contains("Screenshot", ignoreCase = true) ||
            displayName.startsWith("Screenshot", ignoreCase = true)
    }

    private fun markSeen(key: String) {
        synchronized(seenKeys) {
            if (seenKeys.size >= MAX_SEEN_CACHE) {
                val oldest = seenKeys.firstOrNull()
                if (oldest != null) seenKeys.remove(oldest)
            }
            seenKeys.add(key)
        }
    }
}
