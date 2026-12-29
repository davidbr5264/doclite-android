package com.example.doclite

/** Pure pixel and text helpers, kept free of Android types so they can run on a plain JVM. */

private fun luma(p: Int) = (((p shr 16) and 255) * 77 + ((p shr 8) and 255) * 150 + (p and 255) * 29) shr 8

/**
 * Bradley threshold: a pixel turns black when clearly darker than its neighbourhood, so shadows drop out.
 * Keeps running column sums rather than an integral image, so scratch memory is about one byte per pixel.
 */
fun adaptiveThreshold(pixels: IntArray, w: Int, h: Int) {
    val gray = ByteArray(w * h) { luma(pixels[it]).toByte() }
    val r = maxOf(w, h) / 32 + 1
    val column = IntArray(w) // sum of each column over the rows in the current window
    fun addRow(y: Int, sign: Int) {
        val start = y * w
        for (x in 0 until w) column[x] += sign * (gray[start + x].toInt() and 255)
    }
    for (y in 0 until minOf(h, r)) addRow(y, 1)
    for (y in 0 until h) {
        if (y + r < h) addRow(y + r, 1)
        if (y - r - 1 >= 0) addRow(y - r - 1, -1)
        val rows = minOf(h, y + r + 1) - maxOf(0, y - r)
        var total = 0L
        for (x in 0 until minOf(w, r)) total += column[x]
        for (x in 0 until w) {
            if (x + r < w) total += column[x + r]
            if (x - r - 1 >= 0) total -= column[x - r - 1]
            val count = (minOf(w, x + r + 1) - maxOf(0, x - r)) * rows
            val dark = (gray[y * w + x].toInt() and 255).toLong() * count * 100 < total * 85
            pixels[y * w + x] = if (dark) -0x1000000 else -1
        }
    }
}

/**
 * Finds a bright sheet on a darker background: Otsu threshold, largest bright region,
 * then its four diagonal extremes. Returns TL, TR, BR, BL as 0..1 x,y pairs, or null if unsure.
 */
fun detectCorners(pixels: IntArray, w: Int, h: Int): FloatArray? {
    val gray = IntArray(w * h) { luma(pixels[it]) }
    val hist = IntArray(256).also { a -> gray.forEach { a[it]++ } }
    val all = gray.fold(0L) { s, v -> s + v }
    var below = 0
    var belowSum = 0L
    var best = 0.0
    var threshold = -1
    for (t in 0 until 256) {
        below += hist[t]
        belowSum += t.toLong() * hist[t]
        val above = gray.size - below
        if (below == 0 || above == 0) continue
        val diff = belowSum.toDouble() / below - (all - belowSum).toDouble() / above
        val score = below.toDouble() * above * diff * diff
        if (score > best) {
            best = score
            threshold = t
        }
    }
    if (threshold < 0) return null

    val seen = BooleanArray(w * h)
    val stack = IntArray(w * h)
    var bestSize = 0
    var result: IntArray? = null
    for (start in gray.indices) {
        if (seen[start] || gray[start] <= threshold) continue
        var top = 0
        var size = 0
        val c = IntArray(4) { start } // TL, TR, BR, BL
        fun x(i: Int) = i % w
        fun y(i: Int) = i / w
        fun push(i: Int) {
            if (!seen[i] && gray[i] > threshold) {
                seen[i] = true
                stack[top++] = i
            }
        }
        push(start)
        while (top > 0) {
            val i = stack[--top]
            size++
            val px = x(i)
            val py = y(i)
            if (px + py < x(c[0]) + y(c[0])) c[0] = i
            if (px - py > x(c[1]) - y(c[1])) c[1] = i
            if (px + py > x(c[2]) + y(c[2])) c[2] = i
            if (px - py < x(c[3]) - y(c[3])) c[3] = i
            if (px > 0) push(i - 1)
            if (px < w - 1) push(i + 1)
            if (py > 0) push(i - w)
            if (py < h - 1) push(i + w)
        }
        if (size > bestSize) {
            bestSize = size
            result = c
        }
    }
    val c = result ?: return null
    if (bestSize < w * h * 0.2 || bestSize > w * h * 0.97) return null
    val quad = FloatArray(8) {
        val i = c[it / 2]
        if (it % 2 == 0) (i % w) / (w - 1f) else (i / w) / (h - 1f)
    }
    return quad.takeIf(::isConvexQuad)
}

/** False when the corners cross over or collapse, which would produce a garbled page. */
fun isConvexQuad(c: FloatArray): Boolean = (0 until 4).all { i ->
    val a = i * 2
    val b = (i + 1) % 4 * 2
    val d = (i + 2) % 4 * 2
    (c[b] - c[a]) * (c[d + 1] - c[b + 1]) - (c[b + 1] - c[a + 1]) * (c[d] - c[b]) > 0.0001f
}

/** "1-3, 5" to zero-based page indices in the order written; null if anything is invalid. */
fun parsePageRange(text: String, pageCount: Int): List<Int>? {
    val out = ArrayList<Int>()
    for (part in text.split(',')) {
        val ends = part.split('-').map { it.trim().toIntOrNull() ?: return null }
        if (ends.size > 2 || ends.any { it !in 1..pageCount } || ends.first() > ends.last()) return null
        for (n in ends.first()..ends.last()) out.add(n - 1)
    }
    return out
}

fun safeFileName(name: String, fallback: String): String =
    name.trim().removeSuffix(".pdf").replace(Regex("[\\\\/:*?\"<>|\\p{Cntrl}]"), "_")
        .trim(' ', '.').take(80).ifEmpty { fallback }
