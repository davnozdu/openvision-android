package com.davnozdu.openvision

import android.content.Context
import android.util.AtomicFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException

/** A short list kept in one file inside the app. */
open class JsonStore<T>(private val name: String, private val write: (T) -> JSONObject, private val read: (JSONObject) -> T) {
    private val state = MutableStateFlow<List<T>?>(null)
    /** null until [load] has read the file. */
    val items: StateFlow<List<T>?> = state

    suspend fun load(context: Context): List<T> = edit(context) { it }

    suspend fun edit(context: Context, change: (List<T>) -> List<T>): List<T> = withContext(Dispatchers.IO) {
        synchronized(this@JsonStore) {
            val file = AtomicFile(File(context.filesDir, name))
            val known = state.value ?: open(file)
            val next = change(known)
            if (next != known) save(file, next)
            state.value = next
            next
        }
    }

    private fun open(file: AtomicFile): List<T> = try { parse(file.readFully().decodeToString()) } catch (_: FileNotFoundException) { emptyList() } catch (_: JSONException) { emptyList() }

    private fun save(file: AtomicFile, all: List<T>) {
        val out = file.startWrite()
        try { out.write(format(all).toByteArray()); file.finishWrite(out) } catch (e: IOException) { file.failWrite(out); throw e }
    }

    fun format(all: List<T>): String = JSONArray(all.map(write)).toString()

    fun parse(text: String): List<T> = JSONArray(text).let { all -> List(all.length()) { read(all.getJSONObject(it)) } }
}
