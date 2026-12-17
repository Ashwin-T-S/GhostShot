package com.ghostshot.app.export

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.pdf.PdfDocument
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Converts a screenshot image Uri into a crisp single-page PDF in Downloads/GhostShot
 * using Android's built-in PdfDocument API.
 */
object PdfExporter {

    suspend fun saveScreenshotAsPdf(
        context: Context,
        imageUri: Uri,
        sourceDisplayName: String
    ): Uri? = withContext(Dispatchers.IO) {
        val bitmap = decodeScaledBitmap(context, imageUri, maxDimension = 2160) ?: return@withContext null

        val pdf = PdfDocument()
        try {
            val pageInfo = PdfDocument.PageInfo.Builder(bitmap.width, bitmap.height, 1).create()
            val page = pdf.startPage(pageInfo)
            page.canvas.drawBitmap(bitmap, 0f, 0f, null)
            pdf.finishPage(page)

            val baseName = sourceDisplayName.substringBeforeLast('.').ifBlank { "Screenshot" }
            val pdfFileName = "${baseName}_${System.currentTimeMillis() / 1000L}.pdf"

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val values = ContentValues().apply {
                    put(MediaStore.Downloads.DISPLAY_NAME, pdfFileName)
                    put(MediaStore.Downloads.MIME_TYPE, "application/pdf")
                    put(
                        MediaStore.Downloads.RELATIVE_PATH,
                        "${Environment.DIRECTORY_DOWNLOADS}/GhostShot"
                    )
                    put(MediaStore.Downloads.IS_PENDING, 1)
                }

                val resolver = context.contentResolver
                val destUri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                    ?: return@withContext null

                val wrote = runCatching {
                    resolver.openOutputStream(destUri)?.use { out ->
                        pdf.writeTo(out)
                    } != null
                }.getOrDefault(false)

                if (!wrote) {
                    runCatching { resolver.delete(destUri, null, null) }
                    return@withContext null
                }

                values.clear()
                values.put(MediaStore.Downloads.IS_PENDING, 0)
                resolver.update(destUri, values, null, null)
                destUri
            } else {
                @Suppress("DEPRECATION")
                val dir = File(
                    Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
                    "GhostShot"
                ).apply { mkdirs() }
                val outFile = File(dir, pdfFileName)
                outFile.outputStream().use { out -> pdf.writeTo(out) }
                Uri.fromFile(outFile)
            }
        } finally {
            pdf.close()
            bitmap.recycle()
        }
    }

    private fun decodeScaledBitmap(context: Context, uri: Uri, maxDimension: Int): Bitmap? {
        val resolver = context.contentResolver
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        resolver.openInputStream(uri)?.use { stream ->
            BitmapFactory.decodeStream(stream, null, bounds)
        }
        val width = bounds.outWidth
        val height = bounds.outHeight
        if (width <= 0 || height <= 0) return null

        var sampleSize = 1
        while (width / sampleSize > maxDimension || height / sampleSize > maxDimension) {
            sampleSize *= 2
        }

        val decodeOpts = BitmapFactory.Options().apply { inSampleSize = sampleSize }
        return resolver.openInputStream(uri)?.use { stream ->
            BitmapFactory.decodeStream(stream, null, decodeOpts)
        }
    }
}
