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
import java.io.IOException

data class Conversation(val startedAt: Long, val lines: List<Line>)

/** Past conversations, newest first, in one file inside the app. */
object History {
    private const val KEEP = 100
    private val items = MutableStateFlow<List<Conversation>?>(null)
    /** null until [load] has read the file. */
    val conversations: StateFlow<List<Conversation>?> = items

    suspend fun load(context: Context) = edit(context) { null }

    suspend fun save(context: Context, conversation: Conversation) = edit(context) { all ->
        (listOf(conversation) + all.filter { it.startedAt != conversation.startedAt }).sortedByDescending { it.startedAt }.take(KEEP)
    }

    suspend fun delete(context: Context, startedAt: Long) = edit(context) { all -> all.filter { it.startedAt != startedAt } }

    suspend fun clear(context: Context) = edit(context) { emptyList() }

    private suspend fun edit(context: Context, change: (List<Conversation>) -> List<Conversation>?) = withContext(Dispatchers.IO) {
        synchronized(this@History) {
            val file = AtomicFile(File(context.filesDir, "history.json"))
            val known = items.value ?: read(file)
            val next = change(known)
            if (next != null) write(file, next)
            items.value = next ?: known
        }
    }

    private fun read(file: AtomicFile): List<Conversation> = try { parse(file.readFully().decodeToString()) } catch (_: IOException) { emptyList() } catch (_: JSONException) { emptyList() }

    private fun write(file: AtomicFile, all: List<Conversation>) {
        val out = file.startWrite()
        try { out.write(format(all).toByteArray()); file.finishWrite(out) } catch (e: IOException) { file.failWrite(out); throw e }
    }

    fun format(all: List<Conversation>): String = JSONArray(all.map { c ->
        JSONObject().put("at", c.startedAt).put("lines", JSONArray(c.lines.map { JSONObject().put("me", it.fromUser).put("text", it.text) }))
    }).toString()

    fun parse(text: String): List<Conversation> {
        val all = JSONArray(text)
        return List(all.length()) { i ->
            val c = all.getJSONObject(i)
            val lines = c.getJSONArray("lines")
            Conversation(c.getLong("at"), List(lines.length()) { k -> lines.getJSONObject(k).let { Line(it.getBoolean("me"), it.getString("text")) } })
        }
    }
}
