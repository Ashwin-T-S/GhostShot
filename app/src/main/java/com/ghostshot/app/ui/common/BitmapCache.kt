package com.ghostshot.app.ui.common

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.util.LruCache
import android.util.Size
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Shared in-memory LRU cache for decoded screenshot previews & thumbnails.
 * Eliminates repeated disk decoding during 120Hz swiping, list scrolling, and Undo.
 */
object BitmapCache {

    private val maxCacheBytes: Int =
        (Runtime.getRuntime().maxMemory().coerceAtMost(256L * 1024L * 1024L) / 8L).toInt()
            .coerceIn(8 * 1024 * 1024, 32 * 1024 * 1024)

    private val cache = object : LruCache<String, Bitmap>(maxCacheBytes) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount
    }

    fun getCached(key: String): Bitmap? = cache.get(key)

    fun clear() {
        cache.evictAll()
    }

    suspend fun loadUriBitmap(
        context: Context,
        uri: Uri,
        maxWidth: Int,
        maxHeight: Int
    ): Bitmap? {
        val key = "uri:${uri}:${maxWidth}x${maxHeight}"
        cache.get(key)?.let { return it }

        return withContext(Dispatchers.IO) {
            cache.get(key)?.let { return@withContext it }
            val decoded = runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    context.contentResolver.loadThumbnail(uri, Size(maxWidth, maxHeight), null)
                } else {
                    decodeSampledStream(context, uri, maxWidth.coerceAtLeast(maxHeight))
                }
            }.getOrNull()

            if (decoded != null) {
                decoded.prepareToDraw()
                cache.put(key, decoded)
            }
            decoded
        }
    }

    suspend fun loadFileBitmap(
        filePath: String,
        sampleSize: Int = 6
    ): Bitmap? {
        val key = "file:$filePath:$sampleSize"
        cache.get(key)?.let { return it }

        return withContext(Dispatchers.IO) {
            cache.get(key)?.let { return@withContext it }
            val decoded = runCatching {
                val file = File(filePath)
                if (!file.exists()) return@runCatching null
                val opts = BitmapFactory.Options().apply { inSampleSize = sampleSize }
                BitmapFactory.decodeFile(file.absolutePath, opts)
            }.getOrNull()

            if (decoded != null) {
                decoded.prepareToDraw()
                cache.put(key, decoded)
            }
            decoded
        }
    }

    private fun decodeSampledStream(context: Context, uri: Uri, maxDim: Int): Bitmap? {
        val resolver = context.contentResolver
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        resolver.openInputStream(uri)?.use { stream ->
            BitmapFactory.decodeStream(stream, null, bounds)
        }
        val w = bounds.outWidth
        val h = bounds.outHeight
        if (w <= 0 || h <= 0) return null

        var sample = 1
        while (w / sample > maxDim || h / sample > maxDim) {
            sample *= 2
        }
        val opts = BitmapFactory.Options().apply { inSampleSize = sample }
        return resolver.openInputStream(uri)?.use { stream ->
            BitmapFactory.decodeStream(stream, null, opts)
        }
    }
}
