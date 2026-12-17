package com.ghostshot.app.data

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.net.Uri
import android.provider.MediaStore
import androidx.documentfile.provider.DocumentFile
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

data class BinItem(
    val id: Long,
    val displayName: String,
    val localPath: String,
    val safTreeUri: String?,
    val sizeBytes: Long,
    val trashedAtMillis: Long
)

/**
 * Stores screenshots moved to the app-managed Bin (`filesDir/bin`) when DeletionMode.BIN is active,
 * allowing silent background removal from Gallery plus 1-tap Restore or Empty Bin.
 */
class BinRepository private constructor(private val context: Context) :
    SQLiteOpenHelper(context.applicationContext, DB_NAME, null, DB_VERSION) {

    private val ioScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _binFlow = MutableStateFlow<List<BinItem>>(emptyList())
    val binFlow: StateFlow<List<BinItem>> = _binFlow.asStateFlow()

    init {
        ioScope.launch { refreshFlow() }
    }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE $TABLE_NAME (
                $COL_ID INTEGER PRIMARY KEY AUTOINCREMENT,
                $COL_DISPLAY_NAME TEXT NOT NULL,
                $COL_LOCAL_PATH TEXT NOT NULL,
                $COL_SAF_TREE_URI TEXT,
                $COL_SIZE_BYTES INTEGER NOT NULL,
                $COL_TRASHED_AT INTEGER NOT NULL
            )
            """.trimIndent()
        )
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit

    @Synchronized
    fun copyUriToBin(
        sourceUri: Uri,
        displayName: String,
        safTreeUri: String?,
        sizeBytes: Long
    ): BinItem? {
        val binDir = File(context.applicationContext.filesDir, "bin").apply { mkdirs() }
        val uniqueFile = File(binDir, "${System.currentTimeMillis()}_$displayName")

        val copied = runCatching {
            context.contentResolver.openInputStream(sourceUri)?.use { input ->
                uniqueFile.outputStream().use { output ->
                    input.copyTo(output)
                }
            } != null
        }.getOrDefault(false)

        if (!copied || !uniqueFile.exists() || uniqueFile.length() == 0L) {
            uniqueFile.delete()
            return null
        }

        val actualSize = uniqueFile.length().takeIf { it > 0L } ?: sizeBytes
        val now = System.currentTimeMillis()
        val values = ContentValues().apply {
            put(COL_DISPLAY_NAME, displayName)
            put(COL_LOCAL_PATH, uniqueFile.absolutePath)
            put(COL_SAF_TREE_URI, safTreeUri)
            put(COL_SIZE_BYTES, actualSize)
            put(COL_TRASHED_AT, now)
        }
        val rowId = writableDatabase.insert(TABLE_NAME, null, values)
        refreshFlow()
        return BinItem(
            id = rowId,
            displayName = displayName,
            localPath = uniqueFile.absolutePath,
            safTreeUri = safTreeUri,
            sizeBytes = actualSize,
            trashedAtMillis = now
        )
    }

    suspend fun restore(item: BinItem, fallbackTreeUri: String?): Boolean = withContext(Dispatchers.IO) {
        val sourceFile = File(item.localPath)
        if (!sourceFile.exists()) {
            removeRecord(item.id)
            return@withContext false
        }

        val treeString = item.safTreeUri ?: fallbackTreeUri
        var restored = false

        if (!treeString.isNullOrBlank()) {
            restored = runCatching {
                val tree = DocumentFile.fromTreeUri(context.applicationContext, Uri.parse(treeString))
                val mime = guessMimeType(item.displayName)
                val targetName = item.displayName.substringBeforeLast('.')
                val created = tree?.createFile(mime, targetName) ?: return@runCatching false
                context.contentResolver.openOutputStream(created.uri)?.use { out ->
                    sourceFile.inputStream().use { input -> input.copyTo(out) }
                } != null
            }.getOrDefault(false)
        }

        if (!restored) {
            // Fallback: insert back via MediaStore Pictures/Screenshots
            restored = runCatching {
                val values = ContentValues().apply {
                    put(MediaStore.Images.Media.DISPLAY_NAME, item.displayName)
                    put(MediaStore.Images.Media.MIME_TYPE, guessMimeType(item.displayName))
                    if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
                        put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/Screenshots")
                    }
                }
                val uri = context.contentResolver.insert(
                    MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                    values
                ) ?: return@runCatching false
                context.contentResolver.openOutputStream(uri)?.use { out ->
                    sourceFile.inputStream().use { input -> input.copyTo(out) }
                } != null
            }.getOrDefault(false)
        }

        if (restored) {
            sourceFile.delete()
            removeRecord(item.id)
        }
        restored
    }

    @Synchronized
    fun deletePermanentlyFromBin(item: BinItem): Long {
        val file = File(item.localPath)
        val freed = if (file.exists()) file.length() else item.sizeBytes
        file.delete()
        removeRecord(item.id)
        return freed
    }

    @Synchronized
    fun emptyBin(): Long {
        val items = getAllItems()
        var totalFreed = 0L
        for (item in items) {
            val file = File(item.localPath)
            totalFreed += if (file.exists()) file.length() else item.sizeBytes
            file.delete()
        }
        writableDatabase.delete(TABLE_NAME, null, null)
        refreshFlow()
        return totalFreed
    }

    @Synchronized
    private fun removeRecord(id: Long) {
        writableDatabase.delete(TABLE_NAME, "$COL_ID = ?", arrayOf(id.toString()))
        refreshFlow()
    }

    @Synchronized
    fun getAllItems(): List<BinItem> {
        val list = mutableListOf<BinItem>()
        readableDatabase.query(
            TABLE_NAME,
            null,
            null,
            null,
            null,
            null,
            "$COL_TRASHED_AT DESC"
        ).use { cursor ->
            while (cursor.moveToNext()) {
                list.add(
                    BinItem(
                        id = cursor.getLong(cursor.getColumnIndexOrThrow(COL_ID)),
                        displayName = cursor.getString(cursor.getColumnIndexOrThrow(COL_DISPLAY_NAME)),
                        localPath = cursor.getString(cursor.getColumnIndexOrThrow(COL_LOCAL_PATH)),
                        safTreeUri = cursor.getString(cursor.getColumnIndexOrThrow(COL_SAF_TREE_URI)),
                        sizeBytes = cursor.getLong(cursor.getColumnIndexOrThrow(COL_SIZE_BYTES)),
                        trashedAtMillis = cursor.getLong(cursor.getColumnIndexOrThrow(COL_TRASHED_AT))
                    )
                )
            }
        }
        return list
    }

    private fun refreshFlow() {
        _binFlow.value = getAllItems()
    }

    private fun guessMimeType(name: String): String {
        return when (name.substringAfterLast('.', "").lowercase()) {
            "jpg", "jpeg" -> "image/jpeg"
            "webp" -> "image/webp"
            else -> "image/png"
        }
    }

    companion object {
        private const val DB_NAME = "ghostshot_bin.db"
        private const val DB_VERSION = 1
        private const val TABLE_NAME = "bin_items"

        private const val COL_ID = "id"
        private const val COL_DISPLAY_NAME = "display_name"
        private const val COL_LOCAL_PATH = "local_path"
        private const val COL_SAF_TREE_URI = "saf_tree_uri"
        private const val COL_SIZE_BYTES = "size_bytes"
        private const val COL_TRASHED_AT = "trashed_at"

        @Volatile
        private var instance: BinRepository? = null

        fun getInstance(context: Context): BinRepository {
            return instance ?: synchronized(this) {
                instance ?: BinRepository(context).also { instance = it }
            }
        }
    }
}
