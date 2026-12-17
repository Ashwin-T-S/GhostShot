package com.ghostshot.app.deletion

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.MediaStore
import androidx.documentfile.provider.DocumentFile
import com.ghostshot.app.data.BinRepository
import com.ghostshot.app.data.DeletionMode
import com.ghostshot.app.data.ScheduledDeletion

enum class DeletionOutcome {
    DELETED,
    MOVED_TO_BIN,
    ALREADY_GONE,
    FAILED
}

/**
 * Removes expired screenshots either permanently (bypassing Gallery Trash) or by archiving
 * them into GhostShot's internal Bin first so they disappear from Gallery while remaining restorable.
 */
object ScreenshotDeleter {

    fun executeRemoval(
        context: Context,
        item: ScheduledDeletion,
        mode: DeletionMode
    ): DeletionOutcome {
        val mediaUri = Uri.parse(item.mediaUri)
        if (!mediaStoreExists(context, mediaUri)) {
            return DeletionOutcome.ALREADY_GONE
        }

        if (mode == DeletionMode.BIN) {
            val archived = BinRepository.getInstance(context).copyUriToBin(
                sourceUri = mediaUri,
                displayName = item.displayName,
                safTreeUri = item.safTreeUri,
                sizeBytes = item.sizeBytes
            ) ?: return DeletionOutcome.FAILED

            val removedOriginal = deleteOriginalFile(context, mediaUri, item.safTreeUri, item.displayName)
            return if (removedOriginal) {
                DeletionOutcome.MOVED_TO_BIN
            } else {
                // Roll back bin copy if we couldn't delete the original
                BinRepository.getInstance(context).deletePermanentlyFromBin(archived)
                DeletionOutcome.FAILED
            }
        }

        return if (deleteOriginalFile(context, mediaUri, item.safTreeUri, item.displayName)) {
            DeletionOutcome.DELETED
        } else if (!mediaStoreExists(context, mediaUri)) {
            DeletionOutcome.ALREADY_GONE
        } else {
            DeletionOutcome.FAILED
        }
    }

    fun deleteOriginalFile(
        context: Context,
        mediaUri: Uri,
        safTreeUri: String?,
        displayName: String
    ): Boolean {
        if (!safTreeUri.isNullOrBlank()) {
            val treeUri = Uri.parse(safTreeUri)
            val deletedDirect = runCatching {
                val treeDocId = DocumentsContract.getTreeDocumentId(treeUri)
                val targetDocId = "$treeDocId/$displayName"
                val docUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, targetDocId)
                DocumentsContract.deleteDocument(context.contentResolver, docUri)
            }.getOrDefault(false)

            if (deletedDirect) return true

            val deletedViaTree = runCatching {
                val root = DocumentFile.fromTreeUri(context, treeUri)
                root?.findFile(displayName)?.delete() == true
            }.getOrDefault(false)

            if (deletedViaTree) return true
        }

        val deletedMediaRows = runCatching {
            context.contentResolver.delete(mediaUri, null, null)
        }.getOrDefault(0)

        return deletedMediaRows > 0
    }

    private fun mediaStoreExists(context: Context, uri: Uri): Boolean {
        return runCatching {
            context.contentResolver.query(
                uri,
                arrayOf(MediaStore.Images.Media._ID),
                null,
                null,
                null
            )?.use { cursor ->
                cursor.moveToFirst()
            } ?: false
        }.getOrDefault(false)
    }
}
