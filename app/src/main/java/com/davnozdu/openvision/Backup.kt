package com.davnozdu.openvision

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import android.util.Log
import androidx.core.app.NotificationCompat
import com.davnozdu.openvision.tools.Reminders
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/** The insides of a copy: names and bytes, nothing of Android. */
object Archive {
    private const val MOST = 512L * 1024 * 1024

    fun write(out: OutputStream, parts: Map<String, ByteArray>) = ZipOutputStream(out).use { zip ->
        for ((name, bytes) in parts) { zip.putNextEntry(ZipEntry(name)); zip.write(bytes); zip.closeEntry() }
    }

    /** Whoever made the file, nothing in it may reach out of its folder or fill the memory. */
    fun read(from: InputStream): Map<String, ByteArray> {
        val parts = LinkedHashMap<String, ByteArray>()
        var left = MOST
        ZipInputStream(from).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                if (entry.isDirectory || !NAME.matches(entry.name)) continue
                val bytes = java.io.ByteArrayOutputStream()
                val buffer = ByteArray(1 shl 16)
                while (true) {
                    val n = zip.read(buffer)
                    if (n < 0) break
                    left -= n
                    if (left < 0) throw IOException("Файл слишком большой")
                    bytes.write(buffer, 0, n)
                }
                parts[entry.name] = bytes.toByteArray()
            }
        }
        if ("settings.json" !in parts) throw IOException("Это не копия «Раи»")
        return parts
    }

    private val FILE = Regex("Рая (\\d{4})-(\\d\\d)-(\\d\\d) (\\d\\d)-(\\d\\d)(?:-\\d\\d)?(?: ?\\(\\d+\\))?\\.zip")
    /** «Рая 2026-12-26 14-05-09.zip»: in the order of the alphabet they stand in the order of time. */
    fun name(at: Date): String = "Рая " + SimpleDateFormat("yyyy-MM-dd HH-mm-ss", Locale.ROOT).format(at) + ".zip"
    /** «26.12.2026, 14:05»; null for a file that is not a copy of hers: such a one is never touched. */
    fun title(name: String): String? = FILE.matchEntire(name)?.destructured?.let { (y, m, d, h, min) -> "$d.$m.$y, $h:$min" }

    /** Any player opens it. */
    fun wav(pcm: ByteArray): ByteArray = ByteBuffer.allocate(44 + pcm.size).order(ByteOrder.LITTLE_ENDIAN).put("RIFF".toByteArray()).putInt(36 + pcm.size).put("WAVEfmt ".toByteArray())
        .putInt(16).putShort(1).putShort(1).putInt(16_000).putInt(32_000).putShort(2).putShort(16).put("data".toByteArray()).putInt(pcm.size).put(pcm).array()
    fun pcm(wav: ByteArray): ByteArray = if (wav.size >= 44) wav.copyOfRange(44, wav.size) else ByteArray(0)

    private val NAME = Regex("(?:[a-z]+\\.json)|(?:history|kept)/[A-Za-z0-9_-][A-Za-z0-9._-]*")

    /** The same as long as nothing in it has changed. */
    fun mark(parts: Map<String, ByteArray>): String = CRC32().also { crc -> for ((name, bytes) in parts.toSortedMap()) { crc.update(name.toByteArray()); crc.update(bytes) } }.value.toString(16) + "-" + parts.size
}

/** A folder, chosen by the owner once, on Google Drive or anywhere else that Android can write to. Once a day a new file is put there
 * when something has changed, and the oldest beyond [Settings.backupKeep] goes. */
object Backup {
    private const val TAG = "Backup"
    private const val JOB = 8
    private val lock = Mutex()

    /** A copy in the folder; its time stands in its name. */
    data class Copy(val uri: Uri, val name: String) { val title get() = Archive.title(name) }

    private suspend fun gather(context: Context, settings: Settings): Map<String, ByteArray> {
        val parts = LinkedHashMap<String, ByteArray>()
        val notes = Notes.fresh(context)
        parts["settings.json"] = settings.export().toString(2).toByteArray()
        if (settings.backupKeys) parts["keys.json"] = settings.exportKeys().toString(2).toByteArray()
        parts["notes.json"] = pretty(Notes.format(notes))
        parts["history.json"] = pretty(History.format(History.load(context)))
        parts["lessons.json"] = pretty(Lessons.format(Lessons.load(context)))
        parts["reminders.json"] = pretty(Reminders.format(Reminders.load(context)))
        // For people: the same without the app.
        val time = SimpleDateFormat("dd.MM.yyyy HH:mm", Locale.ROOT)
        fun plain(all: List<Note>) = all.joinToString("\n\n") { n -> time.format(Date(n.at)) + (if (n.title.isBlank() || n.text.startsWith(n.title)) "" else "\n" + n.title) + "\n" + n.text + (if (n.kept) "\nЗвук: kept/${n.at}.wav" else "") + (if (n.transcript.isBlank()) "" else "\nЧто говорили: " + n.transcript) }
        parts["Память.txt"] = plain(notes.filter { it.kept }).toByteArray()
        parts["Заметки.txt"] = plain(notes.filter { !it.kept }).toByteArray()
        withContext(Dispatchers.IO) {
            File(context.filesDir, "history").listFiles().orEmpty().filter { it.isFile }.sortedBy { it.name }.forEach { parts["history/${it.name}"] = it.readBytes() }
            File(context.filesDir, "kept").listFiles().orEmpty().filter { it.extension == "pcm" }.sortedBy { it.name }.forEach { parts["kept/${it.nameWithoutExtension}.wav"] = Archive.wav(it.readBytes()) }
        }
        return parts
    }

    private fun pretty(list: String) = JSONArray(list).toString(2).toByteArray()

    /** The newest first. */
    suspend fun copies(context: Context): List<Copy> = withContext(Dispatchers.IO) {
        val folder = Uri.parse(Settings(context).backupUri.ifEmpty { return@withContext emptyList() })
        val children = DocumentsContract.buildChildDocumentsUriUsingTree(folder, DocumentsContract.getTreeDocumentId(folder))
        val found = mutableListOf<Copy>()
        for (turn in 1..8) {
            found.clear()
            val more = (context.contentResolver.query(children, arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME), null, null, null) ?: throw IOException("Папка не открылась")).use { c ->
                while (c.moveToNext()) { val name = c.getString(1).orEmpty(); if (Archive.title(name) != null) found += Copy(DocumentsContract.buildDocumentUriUsingTree(folder, c.getString(0)), name) }
                c.extras?.getBoolean(DocumentsContract.EXTRA_LOADING) == true
            }
            // A cloud gives at once what it knows and fetches the rest.
            if (!more) break
            delay(1000)
        }
        found.sortedByDescending { it.name }
    }

    /** Words for the owner. [always]: also when nothing has changed. */
    suspend fun save(context: Context, always: Boolean = false): String = lock.withLock {
        val settings = Settings(context)
        if (settings.backupUri.isEmpty()) return "Папка не выбрана"
        try {
            val parts = gather(context, settings)
            val mark = Archive.mark(parts)
            if (always || mark != settings.backupMark) withContext(Dispatchers.IO) {
                val folder = Uri.parse(settings.backupUri)
                val parent = DocumentsContract.buildDocumentUriUsingTree(folder, DocumentsContract.getTreeDocumentId(folder))
                val file = DocumentsContract.createDocument(context.contentResolver, parent, "application/zip", Archive.name(Date())) ?: throw IOException("Файл не создался")
                try { (context.contentResolver.openOutputStream(file, "w") ?: throw IOException("Файл не открылся")).use { Archive.write(it, parts) }
                } catch (e: Exception) { delete(context, file); throw e }
                settings.backupMark = mark
                Log.i(TAG, "written: ${parts.size} parts")
                // Only now, when the new one is there.
                try { copies(context).drop(settings.backupKeep).forEach { delete(context, it.uri) } } catch (e: IOException) { Log.w(TAG, "the old ones stay", e) }
            }
            settings.backupAt = System.currentTimeMillis()
            settings.backupError = ""
            settings.backupOn = true
            "Копия сохранена"
        } catch (e: CancellationException) { throw e } catch (e: Exception) {
            Log.w(TAG, "not written", e)
            settings.backupError = "Копия не сохранилась. Проверьте интернет или выберите папку ещё раз."
            settings.backupError
        }.also { schedule(context) }
    }

    private fun delete(context: Context, file: Uri) { try { DocumentsContract.deleteDocument(context.contentResolver, file) } catch (e: Exception) { Log.w(TAG, "not deleted", e) } }

    /** The newest one of the folder. */
    suspend fun restoreLast(context: Context): String {
        val last = try { copies(context).firstOrNull() } catch (e: CancellationException) { throw e } catch (e: Exception) { Log.w(TAG, "no folder", e); return "Папка не открылась. Проверьте интернет или выберите её ещё раз." }
        return if (last == null) "В папке нет копий «Раи»" else restore(context, last.uri)
    }

    /** What is newer than the copy stays; what is in both, and the settings, are taken from the copy. */
    suspend fun restore(context: Context, uri: Uri): String = lock.withLock {
        try {
            val parts = withContext(Dispatchers.IO) { Archive.read((context.contentResolver.openInputStream(uri) ?: throw IOException("Файл не открылся"))) }
            fun text(name: String) = parts[name]?.decodeToString() ?: "[]"
            // All of it is read before anything is changed.
            val notes = Notes.parse(text("notes.json")); val talks = History.parse(text("history.json"))
            val lessons = Lessons.parse(text("lessons.json")); val reminders = Reminders.parse(text("reminders.json"))
            val options = JSONObject(text("settings.json")); val keys = parts["keys.json"]?.let { JSONObject(it.decodeToString()) }
            withContext(Dispatchers.IO) {
                for ((name, bytes) in parts) if ('/' in name) {
                    val sound = name.startsWith("kept/")
                    File(context.filesDir, if (sound) name.removeSuffix(".wav") + ".pcm" else name).let { f -> f.parentFile?.mkdirs(); if (!f.exists()) f.writeBytes(if (sound) Archive.pcm(bytes) else bytes) }
                }
            }
            Notes.edit(context) { all -> (notes + all).distinctBy { it.at }.sortedByDescending { it.at } }
            Notes.fresh(context)
            History.edit(context) { all -> (talks + all).distinctBy { it.startedAt }.sortedByDescending { it.startedAt } }
            Lessons.edit(context) { all -> (lessons + all).distinctBy { it.phrase } }
            val known = Reminders.load(context)
            for (r in reminders) if (r.at > System.currentTimeMillis() && known.none { it.at == r.at && it.text == r.text }) Reminders.add(context, r.at, r.text)
            val settings = Settings(context)
            settings.import(options)
            keys?.let { settings.importKeys(it) }
            settings.applyKeywords()
            settings.backupOn = true
            schedule(context)
            "Восстановлено: записей ${notes.size}, разговоров ${talks.size}" + (if (keys == null) ". Ключей в копии нет, введите их заново" else ", ключи на месте") + ". Закройте и откройте «Раю»."
        } catch (e: IOException) { Log.w(TAG, "not restored", e); e.message?.takeIf { "опи" in it || "айл" in it } ?: "Файл не прочитался" }
        catch (e: JSONException) { Log.w(TAG, "not restored", e); "Копия повреждена" } catch (e: SecurityException) { Log.w(TAG, "not restored", e); "Нет доступа к файлу" }
    }

    fun schedule(context: Context) {
        val jobs = context.getSystemService(JobScheduler::class.java)
        if (Settings(context).run { backupUri.isEmpty() || !backupOn }) { jobs.cancel(JOB); return }
        if (jobs.getPendingJob(JOB) != null) return
        // Android chooses the moment itself, when the phone is awake for other things anyway.
        jobs.schedule(JobInfo.Builder(JOB, ComponentName(context, BackupJob::class.java)).setPeriodic(24 * 3600_000L)
            .setRequiredNetworkType(JobInfo.NETWORK_TYPE_UNMETERED).setRequiresBatteryNotLow(true).setPersisted(true).build())
    }

    internal fun complain(context: Context, text: String) {
        val manager = context.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel("backup", "Резервная копия", NotificationManager.IMPORTANCE_DEFAULT))
        manager.notify(JOB, NotificationCompat.Builder(context, "backup").setSmallIcon(R.drawable.ic_glasses).setContentTitle("Резервная копия").setContentText(text).setAutoCancel(true)
            .setContentIntent(PendingIntent.getActivity(context, 0, Intent(context, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)).build())
    }
}

class BackupJob : JobService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var work: Job? = null

    override fun onStartJob(params: JobParameters): Boolean {
        work = scope.launch {
            val before = Settings(applicationContext).backupError
            Backup.save(applicationContext)
            // Once, not every day.
            Settings(applicationContext).backupError.let { if (it.isNotEmpty() && before.isEmpty()) Backup.complain(applicationContext, it) }
            jobFinished(params, false)
        }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean { work?.cancel(); return true }
}
