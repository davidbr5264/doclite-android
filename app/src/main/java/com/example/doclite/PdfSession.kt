package com.example.doclite

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.util.LruCache
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asExecutor
import kotlin.math.roundToInt

/**
 * One open document. PdfRenderer is not thread-safe and allows one open page, so
 * rendering and closing share a lock. Bitmaps are cached and left to the GC:
 * recycling one that Compose may still draw would crash.
 */
class PdfSession private constructor(
    private val descriptor: ParcelFileDescriptor,
    private val renderer: PdfRenderer
) {
    val pageCount = renderer.pageCount
    private var closed = false
    private val cache = object : LruCache<String, Bitmap>(
        (Runtime.getRuntime().maxMemory() / 6).coerceAtMost(96L shl 20).toInt()
    ) {
        override fun sizeOf(key: String, value: Bitmap) = value.allocationByteCount
    }

    @Synchronized
    fun render(index: Int, width: Int, stillWanted: () -> Boolean): Result<Bitmap>? {
        if (closed || !stillWanted()) return null
        val key = "$index@$width"
        cache.get(key)?.let { return Result.success(it) }
        return try {
            renderer.openPage(index).use { page ->
                // Cap the height too, so very tall pages can't exhaust memory.
                val scale = minOf(width.toFloat() / page.width, 4096f / page.height)
                val bitmap = Bitmap.createBitmap(
                    (page.width * scale).roundToInt().coerceAtLeast(1),
                    (page.height * scale).roundToInt().coerceAtLeast(1),
                    Bitmap.Config.ARGB_8888
                )
                bitmap.eraseColor(Color.WHITE)
                page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                cache.put(key, bitmap)
                Result.success(bitmap)
            }
        } catch (e: Exception) {
            Result.failure(e)
        } catch (e: OutOfMemoryError) {
            cache.evictAll()
            Result.failure(e)
        }
    }

    /** Off the main thread, because it waits for any render in progress. */
    fun closeAsync() {
        Dispatchers.IO.asExecutor().execute {
            synchronized(this) {
                closed = true
                cache.evictAll()
                runCatching { renderer.close() }
                runCatching { descriptor.close() }
            }
        }
    }

    companion object {
        fun open(context: Context, uri: Uri): PdfSession {
            val descriptor = checkNotNull(context.contentResolver.openFileDescriptor(uri, "r")) {
                "Could not open the file"
            }
            return try {
                PdfSession(descriptor, PdfRenderer(descriptor))
            } catch (e: Exception) {
                descriptor.close()
                throw e
            }
        }
    }
}
