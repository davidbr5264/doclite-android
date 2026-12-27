package com.example.doclite

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import org.json.JSONArray
import org.json.JSONObject

data class RecentFile(val uri: Uri, val name: String, val page: Int)

/** Recently opened PDFs with the last page read, plus the night-mode preference. */
class Recents(private val context: Context) {
    private val prefs = context.getSharedPreferences("reader", Context.MODE_PRIVATE)

    var nightMode: Boolean
        get() = prefs.getBoolean("night", false)
        set(value) = prefs.edit().putBoolean("night", value).apply()

    fun list(): List<RecentFile> = runCatching {
        val array = JSONArray(prefs.getString("recent", "[]"))
        List(array.length()) {
            val o = array.getJSONObject(it)
            RecentFile(Uri.parse(o.getString("uri")), o.getString("name"), o.getInt("page"))
        }
    }.getOrDefault(emptyList())

    fun lastPage(uri: Uri): Int = list().firstOrNull { it.uri == uri }?.page ?: 0

    fun opened(uri: Uri) = write(listOf(RecentFile(uri, displayName(uri), lastPage(uri))) + list().filter { it.uri != uri })

    fun setPage(uri: Uri, page: Int) = write(list().map { if (it.uri == uri) it.copy(page = page) else it })

    fun remove(uri: Uri) = write(list().filter { it.uri != uri })

    fun displayName(uri: Uri): String = runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
            if (it.moveToFirst()) it.getString(0) else null
        }
    }.getOrNull() ?: uri.lastPathSegment ?: "Document.pdf"

    private fun write(files: List<RecentFile>) {
        val array = JSONArray()
        files.take(15).forEach {
            array.put(JSONObject().put("uri", it.uri.toString()).put("name", it.name).put("page", it.page))
        }
        prefs.edit().putString("recent", array.toString()).apply()
    }
}
