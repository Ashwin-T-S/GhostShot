package com.ghostshot.app.data

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

data class ScheduledDeletion(
    val mediaId: Long,
    val mediaUri: String,
    val safTreeUri: String?,
    val displayName: String,
    val sizeBytes: Long,
    val deleteAtMillis: Long
)

/**
 * Lightweight, reboot-safe SQLite store for screenshots waiting to be permanently deleted.
 */
class ScheduledDeletionDb private constructor(context: Context) :
    SQLiteOpenHelper(context.applicationContext, DB_NAME, null, DB_VERSION) {

    private val ioScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _waitingFlow = MutableStateFlow<List<ScheduledDeletion>>(emptyList())
    val waitingFlow: StateFlow<List<ScheduledDeletion>> = _waitingFlow.asStateFlow()

    init {
        ioScope.launch { refreshFlow() }
    }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE $TABLE_NAME (
                $COL_MEDIA_ID INTEGER PRIMARY KEY,
                $COL_MEDIA_URI TEXT NOT NULL,
                $COL_SAF_TREE_URI TEXT,
                $COL_DISPLAY_NAME TEXT NOT NULL,
                $COL_SIZE_BYTES INTEGER NOT NULL,
                $COL_DELETE_AT INTEGER NOT NULL
            )
            """.trimIndent()
        )
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit

    @Synchronized
    fun upsert(item: ScheduledDeletion) {
        val values = ContentValues().apply {
            put(COL_MEDIA_ID, item.mediaId)
            put(COL_MEDIA_URI, item.mediaUri)
            put(COL_SAF_TREE_URI, item.safTreeUri)
            put(COL_DISPLAY_NAME, item.displayName)
            put(COL_SIZE_BYTES, item.sizeBytes)
            put(COL_DELETE_AT, item.deleteAtMillis)
        }
        writableDatabase.insertWithOnConflict(
            TABLE_NAME,
            null,
            values,
            SQLiteDatabase.CONFLICT_REPLACE
        )
        refreshFlow()
    }

    @Synchronized
    fun getByMediaId(mediaId: Long): ScheduledDeletion? {
        readableDatabase.query(
            TABLE_NAME,
            null,
            "$COL_MEDIA_ID = ?",
            arrayOf(mediaId.toString()),
            null,
            null,
            null
        ).use { cursor ->
            if (!cursor.moveToFirst()) return null
            return readRow(cursor)
        }
    }

    @Synchronized
    fun getDueItems(nowMillis: Long): List<ScheduledDeletion> {
        val items = mutableListOf<ScheduledDeletion>()
        readableDatabase.query(
            TABLE_NAME,
            null,
            "$COL_DELETE_AT <= ?",
            arrayOf(nowMillis.toString()),
            null,
            null,
            "$COL_DELETE_AT ASC"
        ).use { cursor ->
            while (cursor.moveToNext()) {
                items.add(readRow(cursor))
            }
        }
        return items
    }

    @Synchronized
    fun getAllWaiting(): List<ScheduledDeletion> {
        val items = mutableListOf<ScheduledDeletion>()
        readableDatabase.query(
            TABLE_NAME,
            null,
            null,
            null,
            null,
            null,
            "$COL_DELETE_AT ASC"
        ).use { cursor ->
            while (cursor.moveToNext()) {
                items.add(readRow(cursor))
            }
        }
        return items
    }

    @Synchronized
    fun deleteByMediaId(mediaId: Long) {
        writableDatabase.delete(
            TABLE_NAME,
            "$COL_MEDIA_ID = ?",
            arrayOf(mediaId.toString())
        )
        refreshFlow()
    }

    private fun refreshFlow() {
        _waitingFlow.value = getAllWaiting()
    }

    private fun readRow(cursor: android.database.Cursor): ScheduledDeletion {
        return ScheduledDeletion(
            mediaId = cursor.getLong(cursor.getColumnIndexOrThrow(COL_MEDIA_ID)),
            mediaUri = cursor.getString(cursor.getColumnIndexOrThrow(COL_MEDIA_URI)),
            safTreeUri = cursor.getString(cursor.getColumnIndexOrThrow(COL_SAF_TREE_URI)),
            displayName = cursor.getString(cursor.getColumnIndexOrThrow(COL_DISPLAY_NAME)),
            sizeBytes = cursor.getLong(cursor.getColumnIndexOrThrow(COL_SIZE_BYTES)),
            deleteAtMillis = cursor.getLong(cursor.getColumnIndexOrThrow(COL_DELETE_AT))
        )
    }

    companion object {
        private const val DB_NAME = "ghostshot_queue.db"
        private const val DB_VERSION = 1
        private const val TABLE_NAME = "scheduled_deletions"

        private const val COL_MEDIA_ID = "media_id"
        private const val COL_MEDIA_URI = "media_uri"
        private const val COL_SAF_TREE_URI = "saf_tree_uri"
        private const val COL_DISPLAY_NAME = "display_name"
        private const val COL_SIZE_BYTES = "size_bytes"
        private const val COL_DELETE_AT = "delete_at"

        @Volatile
        private var instance: ScheduledDeletionDb? = null

        fun getInstance(context: Context): ScheduledDeletionDb {
            return instance ?: synchronized(this) {
                instance ?: ScheduledDeletionDb(context).also { instance = it }
            }
        }
    }
}
