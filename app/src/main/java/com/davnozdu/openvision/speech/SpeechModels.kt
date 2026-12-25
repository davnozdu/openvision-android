package com.davnozdu.openvision.speech

import android.content.Context
import com.davnozdu.openvision.BuildConfig
import java.io.File

/** The models travel inside the APK; the engines map them from ordinary files, so they are unpacked once per version. */
class SpeechModels(private val context: Context) {
    private val dir = File(context.noBackupFilesDir, "speech")
    val asr get() = File(dir, "en-ru-uk.tzf").path
    val vad get() = File(dir, "silero_vad.onnx").path
    val tts get() = File(dir, "silero_v56_q8.bin").path

    @Synchronized fun unpack() {
        val stamp = File(dir, "version")
        if (stamp.isFile && stamp.readText() == BuildConfig.MODELS_VERSION) return
        dir.mkdirs()
        stamp.delete()
        for (name in listOf("en-ru-uk.tzf", "silero_vad.onnx", "silero_v56_q8.bin")) {
            val part = File(dir, "$name.part")
            context.assets.open(name).use { src -> part.outputStream().use { src.copyTo(it, 1 shl 16) } }
            check(part.renameTo(File(dir, name))) { "Не удалось распаковать $name" }
        }
        stamp.writeText(BuildConfig.MODELS_VERSION)
    }
}
