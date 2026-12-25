package com.davnozdu.openvision

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.Log

/** Whom a gesture on the glasses calls. */
enum class Callee(val id: String, val title: String, private val open: Intent?) {
    PLAYER("player", "Плеер, как обычно", null),
    /** The way a headset's button does it: listens at once. */
    GEMINI("gemini", "Gemini", Intent(Intent.ACTION_VOICE_COMMAND).setPackage("com.google.android.googlequicksearchbox")),
    /** Its own entry for headsets closes at once unless ChatGPT is the phone's assistant; this link starts the voice talk. */
    CHATGPT("chatgpt", "ChatGPT", Intent(Intent.ACTION_VIEW, Uri.parse("https://chatgpt.com/voice")).setPackage("com.openai.chatgpt")),
    OCHKI("ochki", "Помощник «Очков»", null);

    /** Opening another app from a pocket needs «поверх других приложений». */
    fun call(context: Context) {
        try {
            when {
                open != null -> {
                    if (open.`package` in Settings(context).cameraApps) FeedService.warm(context)
                    context.startActivity(Intent(open).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                }
                this == OCHKI && Assistant.state.value.stage != Stage.OFF -> AssistantService.tap(context)
                this == OCHKI -> AssistantService.start(context, listen = true)
            }
        } catch (e: ActivityNotFoundException) { Log.w("Callee", "no $id", e) } catch (e: RuntimeException) { Log.w("Callee", "$id refused", e) }
    }

    companion object { fun of(id: String) = entries.firstOrNull { it.id == id } ?: PLAYER }
}
