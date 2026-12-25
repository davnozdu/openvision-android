package com.davnozdu.openvision.llm

import android.content.Context
import android.net.Uri
import android.util.Log
import com.davnozdu.openvision.text.ModelAnswer
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.io.IOException
import java.util.concurrent.Executors

internal object NativeCommands {
    init { System.loadLibrary("commands") }
    @JvmStatic external fun nativeOpen(path: String, threads: Int): Long
    @JvmStatic external fun nativeAsk(handle: Long, prompt: ByteArray, most: Int, millis: Int): ByteArray?
    @JvmStatic external fun nativeClose(handle: Long)
}

/** The second stage: a small model on the phone that knows only commands. The first stage is exact and alike wordings,
 * the third the big model in the cloud. What it is asked and may answer is agreed in docs/command-model.md. */
object CommandModel {
    data class Reply(val text: String, val millis: Long)

    private const val TAG = "Commands"
    /** She answers in a tenth of a second. More would cost more than it saves: the cloud answers in a second or two. */
    private const val PATIENCE = 400
    /** The first time she reads the whole list of the commands. */
    private const val WARMING = 5000
    /** What is left for the answer itself after waiting. */
    private const val LEAST = 150
    private const val MOST_TOKENS = 96
    private val thread = Executors.newSingleThreadExecutor { Thread(it, "commands") }.asCoroutineDispatcher()
    private val free = Mutex()
    private var handle = 0L
    private var system = ""

    fun file(context: Context) = File(context.filesDir, "commands.gguf")

    /** Takes the model from a file that its owner chose; the former one stays when the new one does not work. */
    suspend fun take(context: Context, uri: Uri) = withContext(thread) {
        val fresh = File(context.filesDir, "commands.gguf.new")
        try {
            (context.contentResolver.openInputStream(uri) ?: throw IOException("Файл не открылся")).use { from -> fresh.outputStream().use { from.copyTo(it, 1 shl 20) } }
            if (fresh.inputStream().use { s -> ByteArray(4).also { s.read(it) } }.decodeToString() != "GGUF") throw IOException("Это не модель в формате GGUF")
            val opened = NativeCommands.nativeOpen(fresh.path, THREADS)
            if (opened == 0L) throw IOException("Модель не запустилась")
            NativeCommands.nativeClose(opened)
            shut()
            if (!fresh.renameTo(file(context))) throw IOException("Модель не сохранилась")
        } finally { fresh.delete() }
    }

    suspend fun remove(context: Context) = withContext(thread) { shut(); file(context).delete() }

    /** Null when there is no model, or it failed or was too slow. */
    suspend fun ask(context: Context, phrase: String, patience: Int = PATIENCE): Reply? {
        val began = System.nanoTime()
        fun passed() = (System.nanoTime() - began) / 1_000_000
        // She may still be reading the list of the commands: that is not waited for longer than for an answer.
        var got = false
        withTimeoutOrNull(patience.toLong()) { free.lock(); got = true }
        if (!got) { Log.i(TAG, "still busy after ${passed()} ms"); return null }
        return try { withContext(thread) { answer(context, phrase, (patience - passed()).toInt().coerceAtLeast(LEAST), ::passed) } } finally { free.unlock() }
    }

    private fun answer(context: Context, phrase: String, patience: Int, passed: () -> Long): Reply? =
        try {
            if (!open(context)) return null
            if (system.isEmpty()) system = context.assets.open("command_model.txt").bufferedReader().use { it.readText() }
            val text = NativeCommands.nativeAsk(handle, ModelAnswer.prompt(system, phrase).toByteArray(), MOST_TOKENS, patience)?.decodeToString()?.trim()
            val millis = passed()
            Log.i(TAG, if (text == null) "no answer in $millis ms" else "answered in $millis ms")
            text?.let { Reply(it.ifEmpty { "Не команда." }, millis) }
        } catch (e: LinkageError) { Log.w(TAG, "no engine", e); null }

    /** Loads the model before the first phrase. */
    suspend fun warm(context: Context) { ask(context, "привет", WARMING) }

    /** The memory is given back when the assistant is turned off. */
    fun release() = thread.executor.execute(::shut)

    private const val THREADS = 4

    private fun open(context: Context): Boolean {
        if (handle == 0L && file(context).exists()) handle = NativeCommands.nativeOpen(file(context).path, THREADS)
        return handle != 0L
    }

    private fun shut() { if (handle != 0L) NativeCommands.nativeClose(handle); handle = 0L }
}
