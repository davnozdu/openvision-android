package com.davnozdu.openvision

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.net.Uri
import android.util.Log

/** Whom a gesture on the glasses calls. */
enum class Callee(val id: String, val title: String, private val open: Intent?) {
    PLAYER("player", "Плеер, как обычно", null),
    /** Called by [HeadsetCall]. */
    GEMINI("gemini", "Gemini", null),
    /** Its own entry for headsets closes at once unless ChatGPT is the phone's assistant; this link starts the voice talk. */
    CHATGPT("chatgpt", "ChatGPT", Intent(Intent.ACTION_VIEW, Uri.parse("https://chatgpt.com/voice")).setPackage("com.openai.chatgpt")),
    OCHKI("ochki", "Помощник «Рая»", null);

    /** Opening another app from a pocket needs «поверх других приложений». */
    fun call(context: Context) {
        if (this != PLAYER && onThePhone(context)) { Log.i("Callee", "a call is on, not now"); return }
        try {
            when {
                open != null -> context.startActivity(Intent(open).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                this == OCHKI && Assistant.state.value.stage != Stage.OFF -> AssistantService.call(context)
                this == OCHKI -> AssistantService.wake(context, listen = true)
            }
        } catch (e: ActivityNotFoundException) { Log.w("Callee", "no $id", e) } catch (e: RuntimeException) { Log.w("Callee", "$id refused", e) }
    }

    companion object {
        fun of(id: String) = entries.firstOrNull { it.id == id } ?: PLAYER

        /** People are talking, or the phone rings: taps are for taking the call and hanging up. Her own talk looks like a call too, but then her microphone is open. */
        fun onThePhone(context: Context) = when (context.getSystemService(AudioManager::class.java).mode) {
            AudioManager.MODE_NORMAL -> false
            AudioManager.MODE_IN_COMMUNICATION -> Assistant.state.value.stage.let { it == Stage.OFF || it == Stage.WAITING }
            else -> true
        }
    }
}
