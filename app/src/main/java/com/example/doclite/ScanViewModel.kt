package com.example.doclite

import android.app.Application
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

/**
 * Holds the scan session. Pages live on disk as JPEGs and only their paths are kept,
 * so the queue survives tab switches, rotation and process recreation.
 */
class ScanViewModel(app: Application, private val handle: SavedStateHandle) : AndroidViewModel(app) {
    private val dir = File(app.noBackupFilesDir, "pages").apply { mkdirs() }

    private var pagesState by mutableStateOf(
        handle.get<ArrayList<String>>("pages").orEmpty().filter { File(it).exists() }
    )
    private var pendingState by mutableStateOf(
        handle.get<String>("pending")?.takeIf { File(it).exists() }
    )

    var pages: List<String>
        get() = pagesState
        private set(value) {
            pagesState = value
            handle["pages"] = ArrayList(value)
        }

    /** Captured or imported image waiting to be cropped. */
    var pending: String?
        get() = pendingState
        private set(value) {
            pendingState = value
            handle["pending"] = value
        }

    var busy by mutableStateOf(false)
        private set
    var message by mutableStateOf<String?>(null)
    var savedPdf by mutableStateOf<Uri?>(null)

    init {
        // Sweep files orphaned by sessions that were never restored.
        val cutoff = System.currentTimeMillis() - 7L * 24 * 60 * 60 * 1000
        val keep = (pages + listOfNotNull(pending)).toSet()
        dir.listFiles()?.filter { it.path !in keep && it.lastModified() < cutoff }?.forEach { it.delete() }
    }

    fun newImageFile() = File(dir, "${UUID.randomUUID()}.jpg")

    fun onCaptured(file: File) {
        pending = file.path
    }

    fun importImage(uri: Uri) = work("Failed to load image") {
        val file = newImageFile()
        withContext(Dispatchers.IO) {
            try {
                val input = checkNotNull(getApplication<Application>().contentResolver.openInputStream(uri))
                input.use { source -> file.outputStream().use { source.copyTo(it) } }
            } catch (e: Exception) {
                file.delete()
                throw e
            }
        }
        pending = file.path
    }

    fun discardPending() {
        if (busy) return
        pending?.let { File(it).delete() }
        pending = null
    }

    fun accept(corners: FloatArray, filter: ScanFilter, saveNow: Boolean) {
        val source = pending ?: return
        if (!isConvexQuad(corners)) {
            message = "Corners cross over. Adjust them and try again."
            return
        }
        work("Failed to process page") {
            val page = newImageFile()
            withContext(Dispatchers.Default) {
                val input = loadUpright(File(source))
                val output = warpAndFilter(input, corners, filter)
                input.recycle()
                saveJpeg(output, page, quality = 85)
                output.recycle()
            }
            if (!saveNow) {
                pages = pages + page.path
                File(source).delete()
                pending = null
                message = "Added page ${pages.size}"
            } else if (export(pages + page.path)) {
                File(source).delete()
                pending = null
            } else {
                page.delete() // keep the crop screen so the person can retry
            }
        }
    }

    fun saveQueued() = work("Failed to save PDF") { export(pages) }

    private suspend fun export(paths: List<String>): Boolean {
        val uri = PdfExporter.export(getApplication(), paths.map(::File))
        if (uri == null) {
            message = "Failed to save PDF"
            return false
        }
        paths.forEach { File(it).delete() }
        pages = emptyList()
        message = "Saved ${paths.size}-page PDF to ${PdfExporter.savedLocation}"
        savedPdf = uri
        return true
    }

    /** Runs one operation at a time; repeat taps are ignored while busy. */
    private fun work(failure: String, block: suspend () -> Unit) {
        if (busy) return
        busy = true
        viewModelScope.launch {
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                message = failure
            } catch (_: OutOfMemoryError) {
                message = "Not enough memory for this image"
            } finally {
                busy = false
            }
        }
    }
}
