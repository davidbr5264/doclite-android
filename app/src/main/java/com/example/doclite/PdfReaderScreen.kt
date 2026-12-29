package com.example.doclite

import android.content.ClipData
import android.content.Intent
import androidx.compose.foundation.clickable
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import kotlinx.coroutines.launch
import android.graphics.Bitmap
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.runtime.produceState
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.layout.layout
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlin.math.roundToInt
import kotlinx.coroutines.withContext

private enum class ReaderDialog { JUMP, THUMBNAILS, EXTRACT, MERGE }

private val invert = ColorFilter.colorMatrix(
    ColorMatrix(
        floatArrayOf(
            -1f, 0f, 0f, 0f, 255f,
            0f, -1f, 0f, 0f, 255f,
            0f, 0f, -1f, 0f, 255f,
            0f, 0f, 0f, 1f, 0f
        )
    )
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PdfReaderScreen(
    pdfUri: Uri?,
    tools: ScanViewModel,
    onSelectPdf: (Uri?) -> Unit,
    onSwitchToScanner: () -> Unit
) {
    val context = LocalContext.current
    val openPdfLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) {
            runCatching {
                context.contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
            }
            onSelectPdf(uri)
        }
    }

    val recents = remember { Recents(context.applicationContext) }
    var nightMode by remember { mutableStateOf(recents.nightMode) }
    val initialPage = remember { pdfUri?.let(recents::lastPage) ?: 0 }
    val listState = rememberLazyListState(initialPage)
    val scope = rememberCoroutineScope()
    var menuOpen by remember { mutableStateOf(false) }
    var dialog by remember { mutableStateOf<ReaderDialog?>(null) }
    var mergeUris by remember { mutableStateOf<List<Uri>>(emptyList()) }
    val mergeLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenMultipleDocuments()
    ) { uris ->
        if (uris.isNotEmpty()) {
            mergeUris = uris
            dialog = ReaderDialog.MERGE
        }
    }

    val opened by produceState<Result<PdfSession>?>(null, pdfUri) {
        if (pdfUri == null) return@produceState
        var session: PdfSession? = null
        try {
            withContext(Dispatchers.IO) {
                session = PdfSession.open(context, pdfUri)
                recents.opened(pdfUri)
            }
            value = Result.success(session!!)
            awaitCancellation()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (e is SecurityException || e is java.io.FileNotFoundException) recents.remove(pdfUri)
            value = Result.failure(e)
        } finally {
            session?.closeAsync()
        }
    }
    val session = opened?.getOrNull()
    val errorMessage = opened?.exceptionOrNull()?.let { "Unable to read PDF: ${it.message}" }

    if (session != null && pdfUri != null) {
        LaunchedEffect(session) {
            snapshotFlow { listState.firstVisibleItemIndex }.collect { recents.setPage(pdfUri, it) }
        }
        val close = { dialog = null }
        val jump: (Int) -> Unit = {
            dialog = null
            scope.launch { listState.scrollToItem(it) }
        }
        when (dialog) {
            ReaderDialog.JUMP -> JumpDialog(session.pageCount, close, jump)
            ReaderDialog.THUMBNAILS -> ThumbnailDialog(session, listState.firstVisibleItemIndex, close, jump)
            ReaderDialog.EXTRACT -> NewPdfDialog("Extract pages", "Extract", session.pageCount, close) { name, pages ->
                dialog = null
                tools.extract(pdfUri, pages, name)
            }
            ReaderDialog.MERGE -> NewPdfDialog("Merge after this PDF", "Merged", null, close) { name, _ ->
                dialog = null
                tools.merge(listOf(pdfUri) + mergeUris, name)
            }
            null -> Unit
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        TopAppBar(
            title = { Text("DocLite Reader") },
            actions = {
                OutlinedButton(
                    onClick = { openPdfLauncher.launch(arrayOf("application/pdf")) },
                    modifier = Modifier.padding(end = 4.dp)
                ) {
                    Text("Open")
                }
                if (pdfUri != null && pdfUri.scheme == "content") {
                    IconButton(onClick = {
                        val share = Intent(Intent.ACTION_SEND).apply {
                            type = "application/pdf"
                            putExtra(Intent.EXTRA_STREAM, pdfUri)
                            clipData = ClipData.newRawUri(null, pdfUri)
                            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        }
                        context.startActivity(Intent.createChooser(share, "Share PDF"))
                    }) {
                        Icon(Icons.Default.Share, contentDescription = "Share PDF")
                    }
                }
                if (session != null && pdfUri != null) {
                    Box {
                        IconButton(onClick = { menuOpen = true }) { Icon(Icons.Default.MoreVert, "More") }
                        DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                            @Composable
                            fun item(label: String, action: () -> Unit) = DropdownMenuItem(
                                text = { Text(label) },
                                onClick = {
                                    menuOpen = false
                                    action()
                                }
                            )
                            item("Go to page") { dialog = ReaderDialog.JUMP }
                            item("Page thumbnails") { dialog = ReaderDialog.THUMBNAILS }
                            item(if (nightMode) "Night mode off" else "Night mode on") {
                                nightMode = !nightMode
                                recents.nightMode = nightMode
                            }
                            item("Print") {
                                runCatching { printPdf(context, pdfUri, recents.displayName(pdfUri)) }
                                    .onFailure { tools.message = "Couldn't print" }
                            }
                            item("Extract pages") { dialog = ReaderDialog.EXTRACT }
                            item("Merge with...") { mergeLauncher.launch(arrayOf("application/pdf")) }
                            item("Close file") { onSelectPdf(null) }
                        }
                    }
                }
            }
        )

        if (tools.busy) LinearProgressIndicator(Modifier.fillMaxWidth())

        if (pdfUri == null) {
            val files = remember { recents.list() }
            LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp)) {
                item {
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Button(onClick = { openPdfLauncher.launch(arrayOf("application/pdf")) }) {
                            Text("Open PDF")
                        }
                        OutlinedButton(onClick = onSwitchToScanner) { Text("Scan Document") }
                    }
                    Text(
                        if (files.isEmpty()) "No recent files" else "Recent",
                        style = MaterialTheme.typography.titleMedium,
                        modifier = Modifier.padding(vertical = 16.dp)
                    )
                }
                items(count = files.size) { i ->
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .clickable { onSelectPdf(files[i].uri) }
                            .padding(vertical = 10.dp)
                    ) {
                        Text(files[i].name)
                        Text("Page ${files[i].page + 1}", style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        } else if (errorMessage != null) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(24.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(errorMessage, color = MaterialTheme.colorScheme.error)
            }
        } else if (session == null) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Text("Opening...") }
        } else {
            PdfPages(session, listState, nightMode)
        }
    }
}

@Composable
private fun PdfPages(session: PdfSession, listState: LazyListState, nightMode: Boolean) {
    var scale by remember { mutableFloatStateOf(1f) }
    var offsetX by remember { mutableFloatStateOf(0f) }

    fun pan(dx: Float, width: Int) {
        val max = width * (scale - 1f) / 2f
        offsetX = (offsetX + dx).coerceIn(-max, max)
    }

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .clipToBounds()
            .background(Color(0xFF202124))
            .pointerInput(Unit) {
                detectTapGestures(
                    onDoubleTap = {
                        scale = if (scale > 1.2f) 1f else 2.2f
                        offsetX = 0f
                    }
                )
            }
            // Initial pass, so a pinch is claimed before the list can treat it as a scroll.
            .pointerInput(Unit) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                    do {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        if (event.changes.count { it.pressed } > 1) {
                            scale = (scale * event.calculateZoom()).coerceIn(1f, 4f)
                            pan(event.calculatePan().x, size.width)
                            event.changes.forEach { it.consume() }
                        } else if (scale > 1f) {
                            pan(event.calculatePan().x, size.width) // list still scrolls vertically
                        }
                    } while (event.changes.any { it.pressed })
                }
            }
    ) {
        val renderWidth = (constraints.maxWidth * 5 / 4).coerceIn(720, 2048)

        LazyColumn(
            state = listState,
            contentPadding = PaddingValues(12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            // Lay out 1/scale as tall, so that after scaling the list exactly fills the
            // viewport and the top of the first and bottom of the last page stay reachable.
            modifier = Modifier.layout { measurable, c ->
                val height = (c.maxHeight / scale).roundToInt()
                val list = measurable.measure(c.copy(minHeight = height, maxHeight = height))
                layout(c.maxWidth, c.maxHeight) {
                    list.placeWithLayer(0, (c.maxHeight - height) / 2) {
                        scaleX = scale
                        scaleY = scale
                        translationX = offsetX
                    }
                }
            }
        ) {
            items(count = session.pageCount, key = { it }) { PdfPageItem(session, it, renderWidth, nightMode) }
        }

        val currentPage by remember { derivedStateOf { listState.firstVisibleItemIndex + 1 } }
        Surface(
            color = Color.Black.copy(alpha = 0.65f),
            shape = RoundedCornerShape(16.dp),
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = 16.dp)
        ) {
            Text(
                text = "Page $currentPage of ${session.pageCount}",
                color = Color.White,
                style = MaterialTheme.typography.labelMedium,
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp)
            )
        }
    }
}

@Composable
private fun PdfPageItem(session: PdfSession, pageIndex: Int, width: Int, nightMode: Boolean) {
    // Starting from the cache avoids a "Loading" flash and a height jump when scrolling back.
    val cached = remember(session, pageIndex, width) { session.cached(pageIndex, width)?.let { Result.success(it) } }
    val result by produceState(cached, session, pageIndex, width) {
        value = session.load(pageIndex, width)
    }
    val bitmap = result?.getOrNull()

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .aspectRatio(bitmap?.let { it.width.toFloat() / it.height } ?: 0.707f)
            .background(Color.White),
        contentAlignment = Alignment.Center
    ) {
        if (bitmap != null) {
            Image(
                bitmap = bitmap.asImageBitmap(),
                contentDescription = "PDF page ${pageIndex + 1}",
                contentScale = ContentScale.Fit,
                colorFilter = if (nightMode) invert else null,
                modifier = Modifier.fillMaxSize()
            )
        } else {
            Text(
                text = if (result == null) "Loading page ${pageIndex + 1}..." else "Couldn't render this page",
                color = Color.Gray,
                style = MaterialTheme.typography.bodySmall
            )
        }
    }
}
