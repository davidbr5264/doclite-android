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
import kotlin.reflect.KProperty

/** Compose state mirrored into [SavedStateHandle]. */
class Saved<T>(private val handle: SavedStateHandle, private val key: String, initial: T) {
    private val state = mutableStateOf(handle.get<T>(key) ?: initial)
    operator fun getValue(owner: Any?, property: KProperty<*>): T = state.value
    operator fun setValue(owner: Any?, property: KProperty<*>, value: T) {
        state.value = value
        handle[key] = value
    }
}

/**
 * Holds the scan session and runs file operations. Images live on disk and only their
 * paths are kept, so the session survives tab switches, rotation and process recreation.
 */
class ScanViewModel(app: Application, handle: SavedStateHandle) : AndroidViewModel(app) {
    private val dir = File(app.noBackupFilesDir, "pages").apply { mkdirs() }

    /** Finished pages, in PDF order. */
    var pages by Saved(handle, "pages", ArrayList<String>())
        private set

    /** Captured or imported images not yet cropped. */
    var raw by Saved(handle, "raw", ArrayList<String>())
        private set
    var cropping by Saved(handle, "cropping", false)
    var reviewing by Saved(handle, "reviewing", false)
    var batch by Saved(handle, "batch", false)

    var filter by mutableStateOf(ScanFilter.ENHANCED)

    /** Index a retaken page goes back to, or -1 to append. */
    private var replaceAt by Saved(handle, "replaceAt", -1)

    var busy by mutableStateOf(false)
        private set
    var message by mutableStateOf<String?>(null)
    var savedPdf by mutableStateOf<Uri?>(null)

    init {
        pages = ArrayList(pages.filter { File(it).exists() })
        raw = ArrayList(raw.filter { File(it).exists() })
        val cutoff = System.currentTimeMillis() - 7L * 24 * 60 * 60 * 1000
        val keep = (pages + raw).toSet()
        dir.listFiles()?.filter { it.path !in keep && it.lastModified() < cutoff }?.forEach { it.delete() }
    }

    fun newImageFile() = File(dir, "${UUID.randomUUID()}.jpg")

    fun onCaptured(file: File) {
        raw = ArrayList(if (replaceAt >= 0) listOf(file.path) + raw else raw + file.path)
        if (!batch || replaceAt >= 0) cropping = true
    }

    fun importImages(uris: List<Uri>) {
        if (uris.isEmpty()) return
        work("Failed to load images") {
            val files = withContext(Dispatchers.IO) {
                uris.map { uri ->
                    val file = newImageFile()
                    checkNotNull(getApplication<Application>().contentResolver.openInputStream(uri)).use { input ->
                        file.outputStream().use { input.copyTo(it) }
                    }
                    file.path
                }
            }
            raw = ArrayList(raw + files)
            cropping = true
        }
    }

    fun discardCurrent() {
        if (busy) return
        raw.firstOrNull()?.let { File(it).delete() }
        raw = ArrayList(raw.drop(1))
        if (raw.isEmpty()) cropping = false
    }

    fun rotateCurrent() {
        val source = raw.firstOrNull() ?: return
        work("Failed to rotate") {
            val out = newImageFile()
            withContext(Dispatchers.Default) { rotateImage(File(source), out) }
            raw = ArrayList(listOf(out.path) + raw.drop(1))
            File(source).delete()
        }
    }

    fun accept(corners: FloatArray, filter: ScanFilter, done: Boolean) {
        val source = raw.firstOrNull() ?: return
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
                saveJpeg(output, page, quality = 90)
                output.recycle()
            }
            val retake = replaceAt >= 0
            val at = if (retake) replaceAt.coerceAtMost(pages.size) else pages.size
            pages = ArrayList(pages).apply { add(at, page.path) }
            replaceAt = -1
            File(source).delete()
            raw = ArrayList(raw.drop(1))
            if (raw.isEmpty()) {
                cropping = false
                reviewing = done || retake
            }
        }
    }

    fun move(index: Int, by: Int) {
        val to = index + by
        if (busy || index !in pages.indices || to !in pages.indices) return
        pages = ArrayList(pages).apply { add(to, removeAt(index)) }
    }

    fun delete(index: Int) {
        if (busy || index !in pages.indices) return
        File(pages[index]).delete()
        pages = ArrayList(pages).apply { removeAt(index) }
        if (pages.isEmpty()) reviewing = false
    }

    fun retake(index: Int) {
        if (busy) return
        delete(index)
        replaceAt = index
        reviewing = false
    }

    fun review() {
        replaceAt = -1
        reviewing = true
    }

    fun addMore() {
        replaceAt = -1
        reviewing = false
    }

    fun save(name: String, size: PdfSize) {
        val paths = pages.toList()
        if (paths.isEmpty()) return
        writePdf(name, { preparePages(paths.map(::File), size, it) }) {
            paths.forEach { File(it).delete() }
            pages = ArrayList()
            reviewing = false
            replaceAt = -1
        }
    }

    fun extract(uri: Uri, indices: List<Int>, name: String) =
        writePdf(name, { rasterize(getApplication(), uri, indices, it) })

    fun merge(uris: List<Uri>, name: String) =
        writePdf(name, { temp -> uris.flatMap { rasterize(getApplication(), it, null, temp) } })

    private fun writePdf(name: String, build: (File) -> List<JpegPage>, onSaved: () -> Unit = {}) =
        work("Failed to save PDF") {
            val (uri, count) = withContext(Dispatchers.IO) {
                val temp = File(getApplication<Application>().cacheDir, "export_${UUID.randomUUID()}")
                check(temp.mkdirs())
                try {
                    val built = build(temp)
                    PdfExporter.save(getApplication(), name, built) to built.size
                } finally {
                    temp.deleteRecursively()
                }
            }
            onSaved()
            message = "Saved $count-page PDF to ${PdfExporter.savedLocation}"
            savedPdf = uri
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
                message = "Not enough memory"
            } finally {
                busy = false
            }
        }
    }
}
