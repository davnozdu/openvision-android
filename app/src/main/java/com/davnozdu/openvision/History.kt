package com.davnozdu.openvision

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

data class Conversation(val startedAt: Long, val lines: List<Line>)

/** Past conversations, newest first. */
object History : JsonStore<Conversation>("history.json",
    { c -> JSONObject().put("at", c.startedAt).put("lines", JSONArray(c.lines.map { JSONObject().put("me", it.fromUser).put("text", it.text) })) },
    { o -> Conversation(o.getLong("at"), o.getJSONArray("lines").let { l -> List(l.length()) { i -> l.getJSONObject(i).let { Line(it.getBoolean("me"), it.getString("text")) } } }) }) {
    private const val KEEP = 100

    suspend fun save(context: Context, conversation: Conversation) = edit(context) { all ->
        (all.filter { it.startedAt != conversation.startedAt } + conversation).sortedByDescending { it.startedAt }.take(KEEP)
    }

    suspend fun delete(context: Context, startedAt: Long) = edit(context) { all -> all.filter { it.startedAt != startedAt } }
}

/** A note, or a meeting: then [text] is the summary and [transcript] is what was said. */
data class Note(val at: Long, val title: String, val text: String, val transcript: String = "")

object Notes : JsonStore<Note>("notes.json",
    { JSONObject().put("at", it.at).put("title", it.title).put("text", it.text).put("transcript", it.transcript) },
    { Note(it.getLong("at"), it.getString("title"), it.getString("text"), it.getString("transcript")) }) {

    suspend fun save(context: Context, note: Note) = edit(context) { all -> (all.filter { it.at != note.at } + note).sortedByDescending { it.at } }

    suspend fun delete(context: Context, at: Long) = edit(context) { all -> all.filter { it.at != at } }
}
