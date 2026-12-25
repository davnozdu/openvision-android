package com.davnozdu.openvision

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.util.Log

/** Whom a gesture on the glasses calls. */
enum class Callee(val id: String, val title: String, private val app: String?) {
    PLAYER("player", "Плеер, как обычно", null),
    GEMINI("gemini", "Gemini", "com.google.android.googlequicksearchbox"),
    CHATGPT("chatgpt", "ChatGPT", "com.openai.chatgpt"),
    OCHKI("ochki", "Помощник «Очков»", null);

    /** The others are opened the way a headset's button does it: they listen at once. From a pocket this needs «поверх других приложений». */
    fun call(context: Context) {
        try {
            when {
                app != null -> context.startActivity(Intent(Intent.ACTION_VOICE_COMMAND).setPackage(app).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                this == OCHKI && Assistant.state.value.stage != Stage.OFF -> AssistantService.tap(context)
                this == OCHKI -> AssistantService.start(context, listen = true)
            }
        } catch (e: ActivityNotFoundException) { Log.w("Callee", "no $id", e) } catch (e: RuntimeException) { Log.w("Callee", "$id refused", e) }
    }

    companion object { fun of(id: String) = entries.firstOrNull { it.id == id } ?: PLAYER }
}
