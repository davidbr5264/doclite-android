package com.example.doclite

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext

@Composable
fun JumpDialog(pageCount: Int, onDismiss: () -> Unit, onJump: (Int) -> Unit) {
    var text by remember { mutableStateOf("") }
    val page = text.toIntOrNull()?.takeIf { it in 1..pageCount }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Go to page") },
        text = {
            OutlinedTextField(
                value = text,
                onValueChange = { text = it },
                label = { Text("1 to $pageCount") },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                singleLine = true
            )
        },
        confirmButton = { TextButton(onClick = { onJump(page!! - 1) }, enabled = page != null) { Text("Go") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}

/** Name for a new PDF, plus a page range when [pageCount] is given (extract). */
@Composable
fun NewPdfDialog(
    title: String,
    prefix: String,
    pageCount: Int?,
    onDismiss: () -> Unit,
    onConfirm: (String, List<Int>) -> Unit
) {
    var name by remember { mutableStateOf(PdfExporter.defaultName(prefix)) }
    var range by remember { mutableStateOf("1") }
    val pages = if (pageCount == null) emptyList() else parsePageRange(range, pageCount)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (pageCount != null) {
                    OutlinedTextField(
                        value = range,
                        onValueChange = { range = it },
                        label = { Text("Pages, e.g. 1-3, 5") },
                        isError = pages == null,
                        singleLine = true
                    )
                }
                OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text("Name") }, singleLine = true)
                Text("The new PDF stores pages as images, so text in it can't be selected.")
            }
        },
        confirmButton = {
            TextButton(onClick = { onConfirm(name, pages!!) }, enabled = pages != null) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}

@Composable
fun ThumbnailDialog(session: PdfSession, current: Int, onDismiss: () -> Unit, onPick: (Int) -> Unit) {
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize()) {
            Column {
                TextButton(onClick = onDismiss) { Text("Close") }
                LazyVerticalGrid(
                    columns = GridCells.Adaptive(104.dp),
                    state = rememberLazyGridState(current),
                    contentPadding = PaddingValues(8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(count = session.pageCount, key = { it }) { index ->
                        val bitmap by produceState<Bitmap?>(null) {
                            value = withContext(Dispatchers.IO) {
                                session.render(index, 240) { isActive }?.getOrNull()
                            }
                        }
                        Column(Modifier.clickable { onPick(index) }, horizontalAlignment = Alignment.CenterHorizontally) {
                            Box(Modifier.fillMaxWidth().aspectRatio(0.707f).background(Color.White)) {
                                bitmap?.let {
                                    Image(it.asImageBitmap(), contentDescription = null, Modifier.fillMaxSize())
                                }
                            }
                            Text("${index + 1}")
                        }
                    }
                }
            }
        }
    }
}
