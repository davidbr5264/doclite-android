package com.example.doclite

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.Bundle
import android.os.CancellationSignal
import android.os.ParcelFileDescriptor
import android.print.PageRange
import android.print.PrintAttributes
import android.print.PrintDocumentAdapter
import android.print.PrintDocumentInfo
import android.print.PrintManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asExecutor
import java.io.File
import java.io.FileOutputStream
import java.util.UUID
import kotlin.math.max
import kotlin.math.roundToInt

enum class PdfSize(val label: String, val longEdge: Int, val quality: Int) {
    SMALL("Small", 1240, 60),
    STANDARD("Standard", 1754, 75),
    HIGH("High", 2400, 85)
}

private fun tempJpeg(dir: File) = File(dir, "${UUID.randomUUID()}.jpg")

/** Scan pages at the chosen size. New files go into [dir]; pages that need no change are used as they are. */
fun preparePages(files: List<File>, size: PdfSize, dir: File): List<JpegPage> = files.map { file ->
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(file.path, bounds)
    check(bounds.outWidth > 0 && bounds.outHeight > 0) { "Missing page image" }
    // HIGH keeps the stored JPEG when it already fits, avoiding a second round of compression loss.
    if (size == PdfSize.HIGH && max(bounds.outWidth, bounds.outHeight) <= size.longEdge) {
        return@map JpegPage(file, bounds.outWidth, bounds.outHeight)
    }
    val source = checkNotNull(BitmapFactory.decodeFile(file.path)) { "Missing page image" }
    val scale = (size.longEdge.toFloat() / max(source.width, source.height)).coerceAtMost(1f)
    val bitmap = if (scale < 1f) {
        Bitmap.createScaledBitmap(
            source,
            (source.width * scale).roundToInt().coerceAtLeast(1),
            (source.height * scale).roundToInt().coerceAtLeast(1),
            true
        )
    } else source
    if (bitmap !== source) source.recycle()
    val out = tempJpeg(dir)
    saveJpeg(bitmap, out, size.quality)
    JpegPage(out, bitmap.width, bitmap.height).also { bitmap.recycle() }
}

/**
 * Renders pages of an existing PDF to JPEGs (about 200 dpi on A4), keeping their page size.
 * PdfRenderer only produces images, so selectable text and links are not carried over.
 */
fun rasterize(context: Context, uri: Uri, indices: List<Int>?, dir: File): List<JpegPage> {
    val descriptor = checkNotNull(context.contentResolver.openFileDescriptor(uri, "r"))
    descriptor.use {
        PdfRenderer(it).use { renderer ->
            return (indices ?: (0 until renderer.pageCount).toList()).map { index ->
                renderer.openPage(index).use { page ->
                    val scale = minOf(200f / 72f, 2400f / max(page.width, page.height))
                    val bitmap = Bitmap.createBitmap(
                        (page.width * scale).roundToInt().coerceAtLeast(1),
                        (page.height * scale).roundToInt().coerceAtLeast(1),
                        Bitmap.Config.ARGB_8888
                    )
                    bitmap.eraseColor(Color.WHITE)
                    page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_PRINT)
                    val out = tempJpeg(dir)
                    saveJpeg(bitmap, out, 85)
                    JpegPage(out, bitmap.width, bitmap.height, page.width.toFloat(), page.height.toFloat())
                        .also { bitmap.recycle() }
                }
            }
        }
    }
}

/** Hands the original file to Android's print service. [context] must be an Activity. */
fun printPdf(context: Context, uri: Uri, name: String) {
    val adapter = object : PrintDocumentAdapter() {
        override fun onLayout(
            old: PrintAttributes?, new: PrintAttributes, signal: CancellationSignal,
            callback: LayoutResultCallback, extras: Bundle?
        ) {
            if (signal.isCanceled) return callback.onLayoutCancelled()
            val info = PrintDocumentInfo.Builder(name)
                .setContentType(PrintDocumentInfo.CONTENT_TYPE_DOCUMENT)
                .build()
            callback.onLayoutFinished(info, old != new)
        }

        override fun onWrite(
            pages: Array<out PageRange>, destination: ParcelFileDescriptor,
            signal: CancellationSignal, callback: WriteResultCallback
        ) {
            // Called on the main thread; copying a large or cloud-backed file there would freeze the UI.
            Dispatchers.IO.asExecutor().execute {
                try {
                    checkNotNull(context.contentResolver.openInputStream(uri)).use { input ->
                        FileOutputStream(destination.fileDescriptor).use { input.copyTo(it) }
                    }
                    if (signal.isCanceled) callback.onWriteCancelled()
                    else callback.onWriteFinished(arrayOf(PageRange.ALL_PAGES))
                } catch (e: Exception) {
                    callback.onWriteFailed(e.message)
                }
            }
        }
    }
    context.getSystemService(PrintManager::class.java).print(name, adapter, null)
}
