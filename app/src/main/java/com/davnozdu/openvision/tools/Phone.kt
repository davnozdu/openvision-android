package com.davnozdu.openvision.tools

import android.annotation.SuppressLint
import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import android.os.Bundle
import android.provider.ContactsContract.CommonDataKinds.Phone as Numbers
import android.provider.ContactsContract.PhoneLookup
import android.provider.CallLog.Calls
import android.provider.Telephony.Sms
import android.telecom.TelecomManager
import com.davnozdu.openvision.Settings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject

/** Contacts, calls and messages, for an owner who allowed it. A call is placed only when the owner has named the contact in
 * full or has said «да»: the app checks that, not the model, which may mishear or be talked into it by a message that it reads. */
class Phone(private val context: Context, private val settings: Settings) {
    private data class Call(val number: String, val name: String)
    private var question = ""
    /** Offered in the last answer. */
    private var offered: Call? = null
    /** What the owner has just agreed to. */
    private var agreed: Call? = null
    /** To be dialled as soon as the talk has freed the glasses' microphone. */
    private var dial: Call? = null

    val on get() = Access.PHONE.on(context, settings)

    /** Every question passes here before the model sees it. */
    fun heard(question: String) {
        // «Позвони маме. — По какому номеру? — По чешскому»: the two belong together.
        val clarifies = asksToCall(this.question) && !asksToCall(question) && words(question).let { all -> all.size <= 6 && all.none { it in no } }
        this.question = if (clarifies) this.question + " " + question else question
        agreed = offered?.takeIf { agrees(question) }
        offered = null
        dial = null
    }

    /** The call agreed to in this turn, once. */
    fun takeCall(): Pair<String, String>? = dial?.let { it.number to it.name }.also { dial = null }

    suspend fun run(name: String, args: JSONObject): String = withContext(Dispatchers.IO) {
        if (!on) return@withContext "Доступ к звонкам и SMS выключен. Его включают в настройках «Раи», раздел «Доступ к телефону»"
        when (name) {
            "find_contact" -> contacts(args.optString("name")).ifEmpty { listOf("Такого контакта нет") }.joinToString("\n")
            "call" -> call(args.optString("number"), args.optString("name"))
            "recent_calls" -> calls(args.optBoolean("missed"))
            else -> messages(args.optString("from"), args.optBoolean("unread"), args.optInt("count", 5).coerceIn(1, 10))
        }
    }

    private fun call(text: String, name: String): String {
        val number = number(text) ?: return "Это не номер телефона. Найди его через find_contact"
        // The name comes from the contacts, so that the owner hears who will really be called.
        val known = nameOf(number) ?: name.ifBlank { number }
        if (agreed?.number == number || namedOutright(number)) { agreed = null; dial = Call(number, known); return "Набираю" }
        offered = Call(number, known)
        return "Ещё не набрано. Спроси одной фразой, позвонить ли: $known, номер $number. После согласия вызови call ещё раз с тем же номером"
    }

    @SuppressLint("MissingPermission") // [on] has checked it
    fun place(number: String) = context.getSystemService(TelecomManager::class.java).placeCall(Uri.fromParts("tel", number, null), Bundle())

    private class Entry(val name: String, val number: String, val type: String)

    private fun contacts(name: String): List<String> {
        // «Позвони Маме»: the ending of a name changes, its beginning hardly does.
        val found = find(name.trim()).ifEmpty { words(name).firstNotNullOfOrNull { w -> find(stem(w)).ifEmpty { null } }.orEmpty() }
        return found.take(10).map { "${it.name}: ${it.number} (${it.type})" }
    }

    /** «Позвони маме» is consent enough when it can mean only one number: «Мама» and not «Мама Чехия», which would have been said in full. */
    private fun namedOutright(number: String) = outright(question)?.number == number

    private fun outright(question: String): Entry? {
        if (!asksToCall(question)) return null
        val said = words(question)
        val fit = said.flatMap { find(stem(it)) }.filter { names(it.name, said) }.distinctBy { it.number }
        val longest = fit.maxOfOrNull { words(it.name).size } ?: return null
        val best = fit.filter { words(it.name).size == longest }
        return best.singleOrNull()
            // One person with several numbers: «мобильный», «рабочий».
            ?: best.takeIf { all -> all.distinctBy { it.name }.size == 1 }?.filter { e -> words(e.type).any { t -> said.any { same(t, it) } } }?.singleOrNull()
    }

    fun ordered(question: String) = asksToCall(question)

    /** Number and name, when the phone can tell by itself who is meant. Every word must have its place: «позвони маме, если…» is not simple. */
    suspend fun whom(question: String): Pair<String, String>? = withContext(Dispatchers.IO) {
        if (!on) return@withContext null
        val entry = outright(question) ?: return@withContext null
        val known = words(entry.name) + words(entry.type)
        val rest = words(question).filter { w -> w !in order && w !in polite && known.none { same(it, w) } }
        if (rest.isEmpty()) entry.number to entry.name else null
    }

    suspend fun missedAloud(): String = withContext(Dispatchers.IO) {
        val out = mutableListOf<String>()
        val order = Bundle().apply {
            putString(ContentResolver.QUERY_ARG_SQL_SORT_ORDER, "${Calls.DATE} DESC")
            putInt(ContentResolver.QUERY_ARG_LIMIT, 5)
            putString(ContentResolver.QUERY_ARG_SQL_SELECTION, "${Calls.TYPE} = ${Calls.MISSED_TYPE}")
        }
        context.contentResolver.query(Calls.CONTENT_URI, arrayOf(Calls.NUMBER, Calls.CACHED_NAME, Calls.DATE), order, null)?.use {
            while (it.moveToNext() && out.size < 5)
                out += "${it.getString(1).orEmpty().ifEmpty { it.getString(0).orEmpty().ifEmpty { "номер скрыт" } }}, ${Device.whenAloud(it.getLong(2))}"
        }
        if (out.isEmpty()) "Пропущенных звонков нет." else "Последние пропущенные: ${out.joinToString("; ")}."
    }

    /** Read on the phone, so nothing of it goes to the AI. */
    suspend fun newMessagesAloud(): String = withContext(Dispatchers.IO) {
        val out = mutableListOf<String>()
        val order = Bundle().apply {
            putString(ContentResolver.QUERY_ARG_SQL_SORT_ORDER, "${Sms.DATE} DESC")
            putInt(ContentResolver.QUERY_ARG_LIMIT, 3)
            putString(ContentResolver.QUERY_ARG_SQL_SELECTION, "${Sms.READ} = 0")
        }
        context.contentResolver.query(Sms.Inbox.CONTENT_URI, arrayOf(Sms.ADDRESS, Sms.DATE, Sms.BODY), order, null)?.use {
            while (it.moveToNext() && out.size < 3) {
                val address = it.getString(0).orEmpty()
                val sender = if (address.any(Char::isLetter)) address else nameOf(address) ?: address
                out += "От $sender, ${Device.whenAloud(it.getLong(1))}: ${it.getString(2).orEmpty().take(400)}"
            }
        }
        out.joinToString("\n").ifEmpty { "Новых SMS нет." }
    }

    private fun find(text: String): List<Entry> {
        if (text.isEmpty()) return emptyList()
        val out = LinkedHashMap<String, Entry>()
        context.contentResolver.query(Uri.withAppendedPath(Numbers.CONTENT_FILTER_URI, Uri.encode(text)),
            arrayOf(Numbers.DISPLAY_NAME, Numbers.NUMBER, Numbers.TYPE, Numbers.LABEL), null, null, null)?.use {
            while (it.moveToNext() && out.size < 300) {
                val number = number(it.getString(1).orEmpty()) ?: continue
                out.putIfAbsent(number, Entry(it.getString(0).orEmpty(), number, Numbers.getTypeLabel(context.resources, it.getInt(2), it.getString(3)).toString()))
            }
        }
        return out.values.toList()
    }

    private fun calls(missed: Boolean): String {
        val out = mutableListOf<String>()
        val order = Bundle().apply {
            putString(ContentResolver.QUERY_ARG_SQL_SORT_ORDER, "${Calls.DATE} DESC")
            putInt(ContentResolver.QUERY_ARG_LIMIT, 10)
            if (missed) putString(ContentResolver.QUERY_ARG_SQL_SELECTION, "${Calls.TYPE} = ${Calls.MISSED_TYPE}")
        }
        context.contentResolver.query(Calls.CONTENT_URI, arrayOf(Calls.NUMBER, Calls.CACHED_NAME, Calls.DATE, Calls.TYPE), order, null)?.use {
            while (it.moveToNext() && out.size < 10) {
                val kind = when (it.getInt(3)) { Calls.MISSED_TYPE -> "пропущенный"; Calls.OUTGOING_TYPE -> "исходящий"; Calls.REJECTED_TYPE -> "отклонённый"; else -> "входящий" }
                val number = it.getString(0).orEmpty().ifEmpty { "номер скрыт" }
                out += "${Device.time(it.getLong(2))}, $kind: ${it.getString(1).orEmpty().ifEmpty { "нет в контактах" }}, $number"
            }
        }
        return out.joinToString("\n").ifEmpty { "Таких звонков нет" }
    }

    private fun nameOf(number: String): String? = context.contentResolver.query(Uri.withAppendedPath(PhoneLookup.CONTENT_FILTER_URI, Uri.encode(number)),
        arrayOf(PhoneLookup.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null }

    private fun messages(from: String, unread: Boolean, count: Int): String {
        val names = HashMap<String, String>()
        val wanted = words(from)
        val out = mutableListOf<String>()
        val order = Bundle().apply {
            putString(ContentResolver.QUERY_ARG_SQL_SORT_ORDER, "${Sms.DATE} DESC")
            putInt(ContentResolver.QUERY_ARG_LIMIT, 300)
            if (unread) putString(ContentResolver.QUERY_ARG_SQL_SELECTION, "${Sms.READ} = 0")
        }
        context.contentResolver.query(Sms.Inbox.CONTENT_URI, arrayOf(Sms.ADDRESS, Sms.DATE, Sms.BODY), order, null)?.use {
            while (it.moveToNext() && out.size < count) {
                val address = it.getString(0).orEmpty()
                val sender = names.getOrPut(address) { if (address.any(Char::isLetter)) address else nameOf(address) ?: address }
                if (wanted.any { w -> words(sender).none { same(it, w) } && w !in address }) continue
                out += "${Device.time(it.getLong(1))}, $sender: ${withoutCodes(it.getString(2).orEmpty()).take(600)}"
            }
        }
        if (out.isEmpty()) return if (unread) "Непрочитанных SMS нет" else "Таких SMS нет"
        return Device.FOREIGN + out.joinToString("\n\n")
    }

    companion object {
        private val yes = setOf("да", "ага", "угу", "давай", "звони", "позвони", "набирай", "набери", "конечно", "верно", "подтверждаю", "yes")
        private val no = setOf("нет", "не", "отмена", "отмени", "стоп", "подожди", "погоди", "другой", "другому", "другая")
        internal fun agrees(text: String): Boolean {
            val words = Regex("\\p{L}+").findAll(text.lowercase()).map { it.value }.toList()
            return words.size <= 6 && words.any { it in yes } && words.none { it in no }
        }

        /** Digits only: codes with * and # do things to the phone and the bill. */
        internal fun number(text: String): String? = text.filterNot { it.isWhitespace() || it in "-().\u00a0" }.takeIf { Regex("\\+?\\d{3,15}").matches(it) }

        internal fun words(text: String) = Regex("[\\p{L}\\p{N}]{2,}").findAll(text.lowercase().replace('ё', 'е')).map { it.value }.toList()
        internal fun stem(word: String) = word.take(maxOf(2, word.length - 2))

        /** Whether [said] is the [name] in some case: «мама» and «маме», «чехия» and «чехию». */
        internal fun same(name: String, said: String): Boolean {
            if (name == said) return true
            val common = name.commonPrefixWith(said).length
            return common >= maxOf(2, name.length - 2, minOf(3, name.length - 1)) && said.length <= name.length + if (name.length <= 3) 0 else 2
        }
        internal fun names(name: String, said: List<String>) = words(name).let { all -> all.isNotEmpty() && all.all { w -> said.any { same(w, it) } } }

        private val order = setOf("позвони", "позвоните", "позвонить", "звони", "набери", "наберите", "набрать", "вызови", "соедини", "звякни", "дозвонись", "перезвони")
        private val polite = setOf("рая", "пожалуйста", "мне", "ну", "давай", "окей", "на", "по", "номер", "сейчас")
        internal fun asksToCall(text: String) = words(text).let { all -> all.size <= 12 && all.any { it in order } && all.none { it in no } }

        /** Codes from banks and sites open accounts: they do not leave the phone. */
        internal fun withoutCodes(text: String): String {
            if (!secret.containsMatchIn(text)) return text
            return Regex("(?<![\\p{L}\\p{N}])(?=[A-Z0-9-]*\\d)[A-Z0-9]{2,}(?:[- ]?\\d{2,})*(?![\\p{L}\\p{N}])").replace(text, "[скрыто]")
        }
        private val secret = Regex("код|парол|\\bcode\\b|passw|\\bOTP\\b|\\bPIN\\b|пин|kód|heslo|verif", RegexOption.IGNORE_CASE)

        val LIST = """[
{"type":"function","function":{"name":"find_contact","description":"Найти номер телефона в контактах.","parameters":{"type":"object","properties":{"name":{"type":"string","description":"Имя в именительном падеже"}},"required":["name"]}}},
{"type":"function","function":{"name":"call","description":"Позвонить по номеру из find_contact или продиктованному пользователем. Если пользователь назвал контакт точно, звонок начнётся сразу, иначе инструмент попросит согласие.","parameters":{"type":"object","properties":{"number":{"type":"string"},"name":{"type":"string"}},"required":["number"]}}},
{"type":"function","function":{"name":"read_sms","description":"Прочитать полученные SMS, новые первыми.","parameters":{"type":"object","properties":{"from":{"type":"string","description":"От кого: имя или номер. Пусто: от всех"},"unread":{"type":"boolean","description":"Только непрочитанные"},"count":{"type":"integer"}}}}},
{"type":"function","function":{"name":"recent_calls","description":"Последние звонки: кто звонил, кому звонили, пропущенные.","parameters":{"type":"object","properties":{"missed":{"type":"boolean","description":"Только пропущенные"}}}}}
]"""
    }
}
