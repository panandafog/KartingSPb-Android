package com.panandafog.karting

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import androidx.core.content.FileProvider
import androidx.core.graphics.createBitmap
import java.io.File
import java.io.IOException
import kotlin.math.min
import kotlin.math.sqrt

class ClubFileProvider : FileProvider()

internal class ClubDocument(val bytes: ByteArray, val type: String, val suffix: String) {
    companion object {
        fun card(bytes: ByteArray): ClubDocument? {
            val info = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, info)
            if (info.outWidth <= 0 || info.outHeight <= 0) return null
            val suffix = when (info.outMimeType) {
                "image/jpeg" -> ".jpg"
                "image/png" -> ".png"
                "image/webp" -> ".webp"
                else -> return null
            }
            return ClubDocument(bytes, info.outMimeType, suffix)
        }
    }

    fun thumbnail(): Bitmap {
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
        options.inJustDecodeBounds = false
        options.inSampleSize = 1
        while (maxOf(options.outWidth, options.outHeight) / options.inSampleSize > 1600) options.inSampleSize *= 2
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options) ?: throw IOException()
    }

    // Only explicit shares enter this provider. The preview and APK directories are outside its scope.
    fun shareIntent(context: Context): Intent {
        val directory = File(context.cacheDir, "club-shares")
        directory.mkdirs()
        removeOldShares(context)
        val file = File.createTempFile("karting-", suffix, directory)
        file.writeBytes(bytes)
        val uri = FileProvider.getUriForFile(context, context.packageName + ".documents", file)
        return Intent(Intent.ACTION_SEND).setType(type).putExtra(Intent.EXTRA_STREAM, uri)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
}

internal fun removeOldShares(context: Context) {
    val cutoff = System.currentTimeMillis() - 3_600_000L
    File(context.cacheDir, "club-shares").listFiles()?.filter { it.lastModified() < cutoff }?.forEach { it.delete() }
}

internal class ReceiptPage(val image: Bitmap, val count: Int)

// Android 9 requires a seekable descriptor. Unlink the temporary file immediately after opening it.
internal fun renderReceipt(context: Context, data: ByteArray, index: Int): ReceiptPage {
    val temp = File.createTempFile("preview-", ".pdf", context.cacheDir)
    val descriptor = try {
        temp.writeBytes(data)
        ParcelFileDescriptor.open(temp, ParcelFileDescriptor.MODE_READ_ONLY)
    } finally { temp.delete() }
    descriptor.use {
        PdfRenderer(it).use { renderer ->
            val count = renderer.pageCount
            renderer.openPage(index).use { page ->
                val w = page.width.toDouble()
                val h = page.height.toDouble()
                if (w <= 0 || h <= 0) throw IOException()
                val scale = min(1440 / w, min(8192 / h, sqrt(3_000_000 / (w * h))))
                val bitmap = createBitmap((w * scale).toInt().coerceAtLeast(1),
                    (h * scale).toInt().coerceAtLeast(1), Bitmap.Config.ARGB_8888)
                bitmap.eraseColor(android.graphics.Color.WHITE)
                page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                return ReceiptPage(bitmap, count)
            }
        }
    }
}
