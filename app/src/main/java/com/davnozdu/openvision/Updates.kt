package com.davnozdu.openvision

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.media.AudioManager
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.content.IntentCompat
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONException
import org.json.JSONObject

/** Newer builds from the project's own releases. Android itself refuses one signed with another key. */
object Updates {
    private const val TAG = "Updates"
    private const val BASE = "https://github.com/davnozdu/raya/releases/download/apk"
    private const val JOB = 7
    private val lock = Mutex()
    /** What is going on, for the settings; empty when nothing is known yet. */
    val state = MutableStateFlow("")

    class Build(val code: Int, val sha256: String)

    /** The newer build, or null. */
    suspend fun check(): Build? = withContext(Dispatchers.IO) {
        state.value = "Проверяю…"
        try {
            val json = JSONObject(open("$BASE/raya.json").run { try { inputStream.bufferedReader().use { it.readText() } } finally { disconnect() } })
            val build = Build(json.getInt("code"), json.getString("sha256"))
            if (build.code > BuildConfig.VERSION_CODE) build.also { state.value = "Есть сборка ${it.code}" } else null.also { state.value = "Установлена последняя" }
        } catch (e: IOException) { Log.i(TAG, "no check: $e"); state.value = "Нет связи с GitHub"; null }
        catch (e: JSONException) { Log.w(TAG, "bad description", e); state.value = "GitHub ответил непонятно"; null }
    }

    /** Fetches the build and gives it to Android. The app is closed by a successful installation. */
    suspend fun install(context: Context, build: Build) = lock.withLock {
        withContext(Dispatchers.IO) {
            val file = File(context.cacheDir, "update.apk")
            try {
                fetch(build, file)
                state.value = "Устанавливаю…"
                val installer = context.packageManager.packageInstaller
                val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
                    setAppPackageName(context.packageName)
                    setSize(file.length())
                    setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
                }
                val id = installer.createSession(params)
                installer.openSession(id).use { session ->
                    session.openWrite("raya", 0, file.length()).use { out -> file.inputStream().use { it.copyTo(out) }; session.fsync(out) }
                    val result = Intent(context, UpdateReceiver::class.java).setAction(UpdateReceiver.RESULT)
                    session.commit(PendingIntent.getBroadcast(context, id, result, PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT).intentSender)
                }
            } catch (e: IOException) { Log.w(TAG, "not installed", e); state.value = e.message?.takeIf { it.startsWith("Обновление") } ?: "Обновление не скачалось" }
            catch (e: RuntimeException) { Log.w(TAG, "not installed", e); state.value = "Android не принял обновление" }
            finally { file.delete() }
        }
    }

    private suspend fun fetch(build: Build, file: File) {
        val connection = open("$BASE/raya.apk")
        val digest = MessageDigest.getInstance("SHA-256")
        try {
            val all = connection.contentLengthLong
            var done = 0L
            var shown = -1L
            connection.inputStream.use { from -> file.outputStream().use { to ->
                val buffer = ByteArray(1 shl 16)
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val n = from.read(buffer)
                    if (n < 0) break
                    to.write(buffer, 0, n); digest.update(buffer, 0, n); done += n
                    if (all > 0 && done * 100 / all != shown) { shown = done * 100 / all; state.value = "Скачиваю: $shown %" }
                }
            } }
        } finally { connection.disconnect() }
        // Also so when a newer build is being published at this very moment.
        if (digest.digest().joinToString("") { "%02x".format(it) } != build.sha256) throw IOException("Обновление скачалось с ошибкой, попробуйте позже")
    }

    private fun open(url: String) = (URL(url).openConnection() as HttpURLConnection).apply {
        connectTimeout = 15_000; readTimeout = 30_000
        useCaches = false
        if (responseCode != 200) { disconnect(); throw IOException("HTTP $responseCode") }
    }

    /** Once a day by itself, on the charger and an unmetered network. */
    fun schedule(context: Context) {
        val jobs = context.getSystemService(JobScheduler::class.java)
        if (!Settings(context).autoUpdate) { jobs.cancel(JOB); return }
        if (jobs.getPendingJob(JOB) != null) return
        jobs.schedule(JobInfo.Builder(JOB, ComponentName(context, UpdateJob::class.java)).setPeriodic(24 * 3600_000L)
            .setRequiredNetworkType(JobInfo.NETWORK_TYPE_UNMETERED).setRequiresCharging(true).setPersisted(true).build())
    }
}

class UpdateJob : JobService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var work: Job? = null

    override fun onStartJob(params: JobParameters): Boolean {
        work = scope.launch {
            // An installation closes the app: never in the middle of a talk or with the glasses on.
            val build = if (busy()) null else Updates.check()
            if (build != null && !busy()) Updates.install(applicationContext, build)
            jobFinished(params, false)
        }
        return true
    }

    private fun busy() = Assistant.state.value.stage != Stage.OFF || SoundService.glasses(getSystemService(AudioManager::class.java))

    override fun onStopJob(params: JobParameters): Boolean { work?.cancel(); return true }
}

class UpdateReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == Intent.ACTION_MY_PACKAGE_REPLACED || intent.action == Intent.ACTION_BOOT_COMPLETED) {
            // Goes on where it was closed by a new version or a restart of the phone.
            GestureService.refresh(context)
            SoundService.refresh(context)
            Updates.schedule(context)
            Backup.schedule(context)
            return
        }
        if (intent.action != RESULT) return
        val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
        if (status == PackageInstaller.STATUS_SUCCESS) return
        val confirm = IntentCompat.getParcelableExtra(intent, Intent.EXTRA_INTENT, Intent::class.java).takeIf { status == PackageInstaller.STATUS_PENDING_USER_ACTION }
        if (confirm == null) {
            Log.w("Updates", "refused: $status ${intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)}")
            Updates.state.value = if (status == PackageInstaller.STATUS_FAILURE_ABORTED) "Обновление отменено" else "Android не принял обновление"
            return
        }
        Updates.state.value = "Подтвердите установку"
        val manager = context.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel("updates", "Обновления", NotificationManager.IMPORTANCE_DEFAULT))
        val tap = PendingIntent.getActivity(context, 7, confirm, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        manager.notify(7, NotificationCompat.Builder(context, "updates").setSmallIcon(R.drawable.ic_glasses).setContentTitle("Обновление готово")
            .setContentText("Коснитесь, чтобы установить").setAutoCancel(true).setContentIntent(tap).build())
        try { context.startActivity(confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } catch (e: RuntimeException) { Log.i("Updates", "only by the notification", e) }
    }

    companion object { const val RESULT = "com.davnozdu.openvision.UPDATE_RESULT" }
}
