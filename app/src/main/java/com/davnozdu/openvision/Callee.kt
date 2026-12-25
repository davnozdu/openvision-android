package com.davnozdu.openvision

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.util.Log

/** Whom a touch of the glasses calls. */
enum class Callee(val id: String, val title: String, private val intent: () -> Intent?) {
    OCHKI("ochki", "Помощник «Очков»", { null }),
    /** What a long press on a headset's button does: whatever assistant the phone has, listening at once, even on a locked phone. */
    GEMINI("gemini", "Gemini", { Intent(Intent.ACTION_VOICE_COMMAND).setPackage("com.google.android.googlequicksearchbox") }),
    CHATGPT("chatgpt", "ChatGPT", { Intent(Intent.ACTION_ASSIST).setPackage("com.openai.chatgpt") });

    /** false: it is our own assistant's turn, or the other one did not open. Opening it from the background needs «поверх других приложений». */
    fun call(context: Context): Boolean {
        val intent = intent() ?: return false
        return try { context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); true }
        catch (e: ActivityNotFoundException) { Log.w("Callee", "no $id", e); false }
        catch (e: SecurityException) { Log.w("Callee", "$id refused", e); false }
    }

    companion object { fun of(settings: Settings) = entries.firstOrNull { it.id == settings.callee } ?: OCHKI }
}
