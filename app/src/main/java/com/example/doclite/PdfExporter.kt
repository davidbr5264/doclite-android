package com.example.doclite

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.core.content.FileProvider
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object PdfExporter {

    val savedLocation: String =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) "Downloads/DocLite" else "DocLite app storage"

    fun defaultName(prefix: String = "Scan"): String =
        "${prefix}_${SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())}"

    /** Writes [pages] as "[name].pdf". Blocking; throws on failure and leaves no partial file. */
    fun save(context: Context, name: String, pages: List<JpegPage>): Uri {
        val base = safeFileName(name, defaultName())
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val resolver = context.contentResolver
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, "$base.pdf")
                put(MediaStore.Downloads.MIME_TYPE, "application/pdf")
                put(MediaStore.Downloads.RELATIVE_PATH, "${Environment.DIRECTORY_DOWNLOADS}/DocLite")
                put(MediaStore.Downloads.IS_PENDING, 1)
            }
            val uri = checkNotNull(resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values))
            try {
                checkNotNull(resolver.openOutputStream(uri)).buffered().use { JpegPdfWriter.write(it, pages) }
                values.clear()
                values.put(MediaStore.Downloads.IS_PENDING, 0)
                resolver.update(uri, values, null, null)
                return uri
            } catch (e: Throwable) {
                resolver.delete(uri, null, null)
                throw e
            }
        }
        val dir = File(context.getExternalFilesDir(Environment.DIRECTORY_DOCUMENTS), "DocLite")
        dir.mkdirs()
        var file = File(dir, "$base.pdf")
        var n = 1
        while (file.exists()) file = File(dir, "$base (${n++}).pdf")
        try {
            file.outputStream().buffered().use { JpegPdfWriter.write(it, pages) }
        } catch (e: Throwable) {
            file.delete()
            throw e
        }
        return FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
    }
}
