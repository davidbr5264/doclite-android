package com.example.doclite

import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.runtime.toMutableStateList
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import kotlin.math.hypot

@Composable
fun CropAndFilterScreen(
    imageKey: String,
    sourceBitmap: Bitmap,
    suggestedCorners: FloatArray?,
    remaining: Int,
    busy: Boolean,
    selectedFilter: ScanFilter,
    onFilter: (ScanFilter) -> Unit,
    onRetake: () -> Unit,
    onRotate: () -> Unit,
    onAccept: (FloatArray, ScanFilter, Boolean) -> Unit
) {
    var activeCornerIndex by remember { mutableIntStateOf(-1) }

    // Normalized corner coordinates [0..1] inside the displayed image rectangle:
    // 0 = TL, 1 = TR, 2 = BR, 3 = BL
    val corners = rememberSaveable(
        imageKey,
        saver = listSaver<SnapshotStateList<Offset>, Float>(
            save = { list -> list.flatMap { listOf(it.x, it.y) } },
            restore = { v -> v.chunked(2).map { Offset(it[0], it[1]) }.toMutableStateList() }
        )
    ) {
        val c = suggestedCorners ?: floatArrayOf(0.08f, 0.08f, 0.92f, 0.08f, 0.92f, 0.92f, 0.08f, 0.92f)
        List(4) { Offset(c[it * 2], c[it * 2 + 1]) }.toMutableStateList()
    }
    val previewFilter = remember(selectedFilter) {
        selectedFilter.colorMatrix()?.let { ColorFilter.colorMatrix(ColorMatrix(it.array)) }
    }
    fun flatCorners() = FloatArray(8) { if (it % 2 == 0) corners[it / 2].x else corners[it / 2].y }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
    ) {
        // Filter chips bar
        Surface(color = Color(0xFF1A1A1A)) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                ScanFilter.entries.forEach { filter ->
                    FilterChip(
                        selected = selectedFilter == filter,
                        onClick = { onFilter(filter) },
                        label = { Text(filter.label) }
                    )
                }
            }
        }

        // Image + draggable 4-corner quad overlay
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .pointerInput(corners, sourceBitmap) {
                    detectDragGestures(
                        onDragStart = { startOffset ->
                            val rect = computeFitRect(
                                sourceBitmap.width,
                                sourceBitmap.height,
                                size.width,
                                size.height
                            )
                            var bestIdx = -1
                            var bestDist = 48.dp.toPx()
                            corners.forEachIndexed { idx, norm ->
                                val px = rect.left + norm.x * rect.width
                                val py = rect.top + norm.y * rect.height
                                val dist = hypot(startOffset.x - px, startOffset.y - py)
                                if (dist < bestDist) {
                                    bestDist = dist
                                    bestIdx = idx
                                }
                            }
                            activeCornerIndex = bestIdx
                        },
                        onDragEnd = { activeCornerIndex = -1 },
                        onDragCancel = { activeCornerIndex = -1 },
                        onDrag = { change, dragAmount ->
                            change.consume()
                            val idx = activeCornerIndex
                            if (idx in 0..3 && size.width > 0 && size.height > 0) {
                                val rect = computeFitRect(
                                    sourceBitmap.width,
                                    sourceBitmap.height,
                                    size.width,
                                    size.height
                                )
                                val current = corners[idx]
                                val nx = (current.x + dragAmount.x / rect.width).coerceIn(0f, 1f)
                                val ny = (current.y + dragAmount.y / rect.height).coerceIn(0f, 1f)
                                corners[idx] = Offset(nx, ny)
                            }
                        }
                    )
                }
        ) {
            Image(
                bitmap = sourceBitmap.asImageBitmap(),
                contentDescription = "Scan preview",
                colorFilter = previewFilter,
                contentScale = ContentScale.Fit,
                modifier = Modifier.fillMaxSize()
            )

            Canvas(modifier = Modifier.fillMaxSize()) {
                val rect = computeFitRect(
                    sourceBitmap.width,
                    sourceBitmap.height,
                    size.width.toInt(),
                    size.height.toInt()
                )
                val pts = corners.map { norm ->
                    Offset(rect.left + norm.x * rect.width, rect.top + norm.y * rect.height)
                }

                val path = Path().apply {
                    moveTo(pts[0].x, pts[0].y)
                    lineTo(pts[1].x, pts[1].y)
                    lineTo(pts[2].x, pts[2].y)
                    lineTo(pts[3].x, pts[3].y)
                    close()
                }
                drawPath(
                    path = path,
                    color = Color(0xFF4FC3F7),
                    style = Stroke(width = 5f)
                )
                pts.forEachIndexed { idx, p ->
                    drawCircle(
                        color = if (idx == activeCornerIndex) Color(0xFFFFD54F) else Color(0xFF4FC3F7),
                        radius = 22f,
                        center = p
                    )
                    drawCircle(
                        color = Color.White,
                        radius = 12f,
                        center = p
                    )
                }
            }
        }

        // Bottom actions
        Surface(color = Color(0xFF1A1A1A)) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedButton(onClick = onRetake, enabled = !busy) {
                    Text("Discard", color = Color.White)
                }
                OutlinedButton(onClick = onRotate, enabled = !busy) {
                    Text("Rotate", color = Color.White)
                }
                OutlinedButton(
                    onClick = { onAccept(flatCorners(), selectedFilter, false) },
                    enabled = !busy,
                    modifier = Modifier.weight(1f)
                ) {
                    Text(if (remaining > 1) "Next (${remaining - 1})" else "+ Page", color = Color.White)
                }
                if (remaining <= 1) {
                    Button(
                        onClick = { onAccept(flatCorners(), selectedFilter, true) },
                        enabled = !busy,
                        modifier = Modifier.weight(1f)
                    ) {
                        Text(if (busy) "..." else "Done")
                    }
                }
            }
        }
    }
}

private data class FitRect(val left: Float, val top: Float, val width: Float, val height: Float)

private fun computeFitRect(imgW: Int, imgH: Int, viewW: Int, viewH: Int): FitRect {
    if (imgW <= 0 || imgH <= 0 || viewW <= 0 || viewH <= 0) {
        return FitRect(0f, 0f, viewW.toFloat(), viewH.toFloat())
    }
    val imgRatio = imgW.toFloat() / imgH.toFloat()
    val viewRatio = viewW.toFloat() / viewH.toFloat()
    return if (imgRatio > viewRatio) {
        val w = viewW.toFloat()
        val h = w / imgRatio
        FitRect(0f, (viewH - h) / 2f, w, h)
    } else {
        val h = viewH.toFloat()
        val w = h * imgRatio
        FitRect((viewW - w) / 2f, 0f, w, h)
    }
}

