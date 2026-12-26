package com.davnozdu.openvision

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

data class Conversation(val startedAt: Long, val lines: List<Line>)

/** Past conversations, newest first. */
object History : JsonStore<Conversation>("history.json",
    { c -> JSONObject().put("at", c.startedAt).put("lines", JSONArray(c.lines.map { JSONObject().put("me", it.fromUser).put("text", it.text).apply { if (it.media.isNotEmpty()) put("media", JSONArray(it.media)) } })) },
    { o -> Conversation(o.getLong("at"), o.getJSONArray("lines").let { l -> List(l.length()) { i -> l.getJSONObject(i).let { Line(it.getBoolean("me"), it.getString("text"), it.optJSONArray("media")?.let { m -> List(m.length(), m::getString) }.orEmpty()) } } }) }) {
    fun folder(context: Context) = File(context.filesDir, "history").apply { mkdirs() }

    suspend fun save(context: Context, conversation: Conversation, keep: Int) = change(context) { all ->
        (all.filter { it.startedAt != conversation.startedAt } + conversation).sortedByDescending { it.startedAt }.take(keep)
    }

    suspend fun trim(context: Context, keep: Int) = change(context) { it.take(keep) }

    suspend fun delete(context: Context, startedAt: Long) = change(context) { all -> all.filter { it.startedAt != startedAt } }

    suspend fun clear(context: Context) = change(context) { emptyList() }

    /** Pictures go together with their talk. Videos stay in the gallery: they are the owner's own. */
    private suspend fun change(context: Context, change: (List<Conversation>) -> List<Conversation>) {
        var before = emptyList<Conversation>()
        val after = edit(context) { before = it; change(it) }
        val kept = after.names()
        withContext(Dispatchers.IO) { for (name in before.names() - kept) File(folder(context), name).delete() }
    }

    private fun List<Conversation>.names() = flatMap { it.lines }.flatMap { it.media }.filterNot { it.startsWith("content:") }.toSet()
}

/** A note, or a meeting: then [text] is the summary and [transcript] is what was said. */
data class Note(val at: Long, val title: String, val text: String, val transcript: String = "",
    /** Of what she was told to keep in mind: when it is forgotten. 0 for an ordinary note. */ val until: Long = 0) {
    val kept get() = until != 0L
    companion object { const val FOREVER = Long.MAX_VALUE }
}

object Notes : JsonStore<Note>("notes.json",
    { JSONObject().put("at", it.at).put("title", it.title).put("text", it.text).put("transcript", it.transcript).apply { if (it.kept) put("until", it.until) } },
    { Note(it.getLong("at"), it.getString("title"), it.getString("text"), it.getString("transcript"), it.optLong("until")) }) {

    suspend fun save(context: Context, note: Note) = change(context) { all -> (all.filter { it.at != note.at } + note).sortedByDescending { it.at } }

    suspend fun delete(context: Context, at: Long) = change(context) { all -> all.filter { it.at != at } }

    /** All but what is out of date: that goes now, when somebody looks, and needs no alarm. */
    suspend fun fresh(context: Context) = change(context) { it }

    /** How it was said: mono, 16 kHz. */
    fun sound(context: Context, at: Long) = File(File(context.filesDir, "kept").apply { mkdirs() }, "$at.pcm")

    private suspend fun change(context: Context, change: (List<Note>) -> List<Note>): List<Note> {
        var before = emptyList<Note>()
        val now = System.currentTimeMillis()
        val after = edit(context) { all -> before = all; change(all).filter { !it.kept || it.until > now } }
        val gone = before.filter { it.kept }.map { it.at } - after.map { it.at }.toSet()
        if (gone.isNotEmpty()) withContext(Dispatchers.IO) { gone.forEach { sound(context, it).delete() } }
        return after
    }
}
