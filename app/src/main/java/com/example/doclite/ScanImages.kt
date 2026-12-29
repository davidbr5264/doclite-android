package com.example.doclite

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.graphics.Paint
import android.media.ExifInterface
import android.os.Build
import java.io.File
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.roundToInt

/** About 200 dpi on the long edge of an A4 page. */
private const val MAX_DIMENSION = 2400

enum class ScanFilter(val label: String) {
    ORIGINAL("Original"),
    ENHANCED("Enhanced"),
    GRAYSCALE("Gray"),
    BW_DOC("B&W");

    fun colorMatrix(): ColorMatrix? = when (this) {
        ORIGINAL -> null
        ENHANCED -> contrast(1.18f, 12f)
        GRAYSCALE -> ColorMatrix().apply { setSaturation(0f) }
        BW_DOC -> ColorMatrix().apply {
            setSaturation(0f)
            postConcat(contrast(2.1f, -140f))
        }
    }

    private fun contrast(scale: Float, shift: Float) = ColorMatrix(
        floatArrayOf(
            scale, 0f, 0f, 0f, shift,
            0f, scale, 0f, 0f, shift,
            0f, 0f, scale, 0f, shift,
            0f, 0f, 0f, 1f, 0f
        )
    )
}

/** Decodes upright (EXIF applied) with the long edge at most [MAX_DIMENSION]. Throws on failure. */
fun loadUpright(file: File): Bitmap {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
        return ImageDecoder.decodeBitmap(ImageDecoder.createSource(file)) { decoder, info, _ ->
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            val longest = max(info.size.width, info.size.height)
            if (longest > MAX_DIMENSION) {
                val s = MAX_DIMENSION.toFloat() / longest
                decoder.setTargetSize(
                    (info.size.width * s).roundToInt().coerceAtLeast(1),
                    (info.size.height * s).roundToInt().coerceAtLeast(1)
                )
            }
        }
    }
    val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(file.path, opts)
    val longest = max(opts.outWidth, opts.outHeight)
    var sample = 1
    while (longest / (sample * 2) >= MAX_DIMENSION) sample *= 2
    val raw = checkNotNull(
        BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inSampleSize = sample })
    )
    val matrix = Matrix()
    val s = (MAX_DIMENSION.toFloat() / max(raw.width, raw.height)).coerceAtMost(1f)
    matrix.postScale(s, s)
    when (ExifInterface(file.path).getAttributeInt(ExifInterface.TAG_ORIENTATION, 1)) {
        ExifInterface.ORIENTATION_ROTATE_90 -> matrix.postRotate(90f)
        ExifInterface.ORIENTATION_ROTATE_180 -> matrix.postRotate(180f)
        ExifInterface.ORIENTATION_ROTATE_270 -> matrix.postRotate(270f)
    }
    val upright = Bitmap.createBitmap(raw, 0, 0, raw.width, raw.height, matrix, true)
    if (upright !== raw) raw.recycle()
    return upright
}

fun saveJpeg(bitmap: Bitmap, file: File, quality: Int) {
    file.outputStream().use { check(bitmap.compress(Bitmap.CompressFormat.JPEG, quality, it)) }
}

/**
 * Perspective crop using Matrix.setPolyToPoly. [corners] is x,y pairs in 0..1,
 * ordered TL, TR, BR, BL.
 */
fun warpAndFilter(src: Bitmap, corners: FloatArray, filter: ScanFilter): Bitmap {
    val p = FloatArray(8) { corners[it] * if (it % 2 == 0) src.width else src.height }
    fun side(a: Int, b: Int) = hypot(p[b * 2] - p[a * 2], p[b * 2 + 1] - p[a * 2 + 1])
    val w = max(side(0, 1), side(3, 2)).roundToInt().coerceIn(1, 3400)
    val h = max(side(0, 3), side(1, 2)).roundToInt().coerceIn(1, 3400)
    val dst = floatArrayOf(0f, 0f, w.toFloat(), 0f, w.toFloat(), h.toFloat(), 0f, h.toFloat())
    val matrix = Matrix()
    check(matrix.setPolyToPoly(p, 0, dst, 0, 4))

    val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
    val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    // B&W is thresholded per pixel below; its colour matrix only approximates it for the preview.
    if (filter != ScanFilter.BW_DOC) filter.colorMatrix()?.let { paint.colorFilter = ColorMatrixColorFilter(it) }
    Canvas(out).apply {
        drawColor(Color.WHITE)
        drawBitmap(src, matrix, paint)
    }
    if (filter == ScanFilter.BW_DOC) {
        val pixels = IntArray(w * h)
        out.getPixels(pixels, 0, w, 0, 0, w, h)
        adaptiveThreshold(pixels, w, h)
        out.setPixels(pixels, 0, w, 0, 0, w, h)
    }
    return out
}

fun suggestCorners(bitmap: Bitmap): FloatArray? {
    val s = 400f / max(bitmap.width, bitmap.height)
    val w = (bitmap.width * s).roundToInt().coerceAtLeast(2)
    val h = (bitmap.height * s).roundToInt().coerceAtLeast(2)
    val small = Bitmap.createScaledBitmap(bitmap, w, h, true)
    val pixels = IntArray(w * h)
    small.getPixels(pixels, 0, w, 0, 0, w, h)
    if (small !== bitmap) small.recycle()
    return detectCorners(pixels, w, h)
}

fun rotateImage(source: File, out: File) {
    val bitmap = loadUpright(source)
    val turned = Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, Matrix().apply { postRotate(90f) }, true)
    if (turned !== bitmap) bitmap.recycle()
    saveJpeg(turned, out, 95)
    turned.recycle()
}
