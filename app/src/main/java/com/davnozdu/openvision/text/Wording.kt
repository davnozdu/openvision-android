package com.davnozdu.openvision.text

import android.content.Context

/** The first stage: a command is known at once by its wording, without any model. */
object Wording {
    private var matcher: Matcher? = null

    /** [taught]: what the owner has confirmed often enough. */
    fun understand(context: Context, text: String, taught: List<Lesson> = emptyList()): Understood {
        VoiceCommand.of(text)?.let { return Understood(voice = it) }
        LocalCommand.of(text)?.let { return Understood(local = it) }
        Learned.find(taught, text)?.let { return it }
        val known = matcher ?: Matcher(context.assets.open("commands.txt").bufferedReader().use { it.readText() }).also { matcher = it }
        val (rest, phone) = LocalCommand.lens(text)
        if (phone != null && known.find(rest) == "PHOTO") return Understood(local = LocalCommand.Photo(phone))
        val alike = known.find(text)
        return Understood(VoiceCommand.alike(alike), LocalCommand.alike(alike))
    }
}
