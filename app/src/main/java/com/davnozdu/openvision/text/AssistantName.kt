package com.davnozdu.openvision.text

/** Another assistant called by name and by nothing else: «позови Джемини», «чат». The spellings are what the recogniser really writes. */
enum class AssistantName(private val names: String) {
    GEMINI("джемини|джимини|джимине|джемени|джеминай|гемини|gemini"),
    CHATGPT("чат|чата|чат ?gpt|чат ?гпт|чат джипити|чак ?gpt|chat ?gpt");

    companion object {
        fun of(utterance: String): AssistantName? {
            val text = Regex("[\\p{L}]+").findAll(utterance.lowercase()).joinToString(" ") { it.value }
            return entries.firstOrNull { Regex("^((позови|вызови|открой|запусти|включи|дай) )?(${it.names})$").matches(text) }
        }
    }
}
