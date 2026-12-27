package com.example.doclite

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
fun ReviewScreen(viewModel: ScanViewModel) {
    var name by rememberSaveable { mutableStateOf(PdfExporter.defaultName()) }
    var size by rememberSaveable { mutableStateOf(PdfSize.STANDARD) }
    val pages = viewModel.pages
    val idle = !viewModel.busy

    Column(Modifier.fillMaxSize().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(count = pages.size, key = { pages[it] }) { index ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Thumbnail(pages[index])
                    Text("${index + 1}", Modifier.weight(1f).padding(start = 12.dp))
                    IconButton(onClick = { viewModel.move(index, -1) }, enabled = idle && index > 0) {
                        Icon(Icons.Default.KeyboardArrowUp, "Move up")
                    }
                    IconButton(onClick = { viewModel.move(index, 1) }, enabled = idle && index < pages.lastIndex) {
                        Icon(Icons.Default.KeyboardArrowDown, "Move down")
                    }
                    IconButton(onClick = { viewModel.retake(index) }, enabled = idle) {
                        Icon(Icons.Default.Refresh, "Retake")
                    }
                    IconButton(onClick = { viewModel.delete(index) }, enabled = idle) {
                        Icon(Icons.Default.Delete, "Delete")
                    }
                }
            }
        }
        OutlinedTextField(
            value = name,
            onValueChange = { name = it },
            label = { Text("PDF name") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            PdfSize.entries.forEach {
                FilterChip(selected = size == it, onClick = { size = it }, label = { Text(it.label) })
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = viewModel::addMore, enabled = idle, modifier = Modifier.weight(1f)) {
                Text("Add pages")
            }
            Button(onClick = { viewModel.save(name, size) }, enabled = idle, modifier = Modifier.weight(1f)) {
                Text(if (idle) "Save PDF" else "Saving...")
            }
        }
    }
}

@Composable
private fun Thumbnail(path: String) {
    val bitmap by produceState<Bitmap?>(null, path) {
        value = withContext(Dispatchers.IO) {
            BitmapFactory.decodeFile(path, BitmapFactory.Options().apply { inSampleSize = 8 })
        }
    }
    Box(Modifier.size(width = 56.dp, height = 76.dp), contentAlignment = Alignment.Center) {
        bitmap?.let { Image(it.asImageBitmap(), contentDescription = null) }
    }
}
