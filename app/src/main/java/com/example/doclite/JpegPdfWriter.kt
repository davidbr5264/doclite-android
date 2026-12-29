package com.example.doclite

import java.io.File
import java.io.OutputStream
import java.util.Locale

/** A baseline 3-channel JPEG (as written by Bitmap.compress) and its pixel size. */
class JpegPage(
    val file: File,
    val width: Int,
    val height: Int,
    // Default page size: A4 short edge (595pt), long edge following the image's aspect ratio.
    val widthPt: Float = width * 595f / minOf(width, height),
    val heightPt: Float = height * 595f / minOf(width, height)
)

/**
 * Minimal PDF writer that embeds JPEG bytes as-is (DCTDecode): no re-encoding,
 * and JPEGs are streamed, so memory use does not grow with page size.
 */
object JpegPdfWriter {
    fun write(out: OutputStream, pages: List<JpegPage>) {
        var position = 0L
        val offsets = ArrayList<Long>()

        fun raw(bytes: ByteArray) {
            out.write(bytes)
            position += bytes.size
        }
        fun text(s: String) = raw(s.toByteArray(Charsets.ISO_8859_1))
        fun obj(dict: String, stream: (() -> Unit)? = null) {
            offsets.add(position)
            text("${offsets.size} 0 obj\n$dict\n")
            if (stream != null) {
                text("stream\n")
                stream()
                text("\nendstream\n")
            }
            text("endobj\n")
        }

        text("%PDF-1.4\n")
        obj("<< /Type /Catalog /Pages 2 0 R >>")
        val kids = pages.indices.joinToString(" ") { "${3 + it * 3} 0 R" }
        obj("<< /Type /Pages /Count ${pages.size} /Kids [$kids] >>")

        pages.forEachIndexed { i, page ->
            val id = 3 + i * 3
            val w = String.format(Locale.US, "%.2f", page.widthPt)
            val h = String.format(Locale.US, "%.2f", page.heightPt)
            obj(
                "<< /Type /Page /Parent 2 0 R /MediaBox [0 0 $w $h] " +
                    "/Resources << /XObject << /Im ${id + 2} 0 R >> >> /Contents ${id + 1} 0 R >>"
            )
            val content = "q $w 0 0 $h 0 0 cm /Im Do Q".toByteArray()
            obj("<< /Length ${content.size} >>") { raw(content) }
            val length = page.file.length()
            obj(
                "<< /Type /XObject /Subtype /Image /Width ${page.width} /Height ${page.height} " +
                    "/ColorSpace /DeviceRGB /BitsPerComponent 8 /Filter /DCTDecode /Length $length >>"
            ) {
                val copied = page.file.inputStream().use { it.copyTo(out) }
                check(copied == length) { "Page image changed while saving" }
                position += copied
            }
        }

        val xref = position
        text("xref\n0 ${offsets.size + 1}\n0000000000 65535 f \n")
        offsets.forEach { text(String.format(Locale.US, "%010d 00000 n \n", it)) }
        text("trailer\n<< /Size ${offsets.size + 1} /Root 1 0 R >>\nstartxref\n$xref\n%%EOF\n")
        out.flush()
    }
}
