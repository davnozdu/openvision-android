package com.davnozdu.openvision.tools

import android.content.Context
import com.davnozdu.openvision.Note
import com.davnozdu.openvision.Notes
import com.davnozdu.openvision.Settings
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** What the model can do besides looking. Every call answers with words for the model. */
class Tools(private val context: Context, private val settings: Settings) {
    val phone = Phone(context, settings)
    val device = Device(context, settings)
    /** The model is not told about what its owner has not allowed. */
    fun list(): JSONArray {
        val all = JSONArray(LIST.toString())
        if (phone.on) JSONArray(Phone.LIST).let { for (i in 0 until it.length()) all.put(it.get(i)) }
        device.list().forEach(all::put)
        return all
    }

    suspend fun run(name: String, args: JSONObject): String = when (name) {
        "web_search" -> WebSearch.search(args.optString("query"), settings.searchKey)
        "set_reminder" -> remind(args)
        "list_reminders" -> Reminders.load(context).sortedBy { it.at }.joinToString("\n") { "№${it.id}, ${time(it.at)}: ${it.text}" }.ifEmpty { "Напоминаний нет" }
        "cancel_reminder" -> if (Reminders.remove(context, args.optInt("id"))) "Отменено" else "Такого напоминания нет"
        "add_note" -> {
            val text = args.optString("text").trim()
            if (text.isEmpty()) "Пустая заметка не сохранена"
            else { Notes.save(context, Note(System.currentTimeMillis(), args.optString("title").trim().ifEmpty { text.take(60) }, text)); "Записано" }
        }
        "find_notes" -> find(args.optString("query"))
        "find_contact", "call", "read_sms", "recent_calls" -> phone.run(name, args)
        "read_calendar", "add_event", "read_notifications", "where_am_i", "battery" -> device.run(name, args)
        else -> "Нет такого инструмента"
    }

    private suspend fun remind(args: JSONObject): String {
        val at = Reminders.moment(args, LocalDateTime.now()) ?: return "Не удалось: время не указано или уже прошло. Сейчас ${LocalDateTime.now()}"
        val text = args.optString("text").trim().ifEmpty { "Время вышло" }
        return "Поставлено на ${time(Reminders.add(context, at.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli(), text).at)}"
    }

    private suspend fun find(query: String): String {
        val words = Regex("[\\p{L}\\p{N}]{3,}").findAll(query.lowercase()).map { it.value.take(5) }.toList()
        // Best matches first, then the newest: «что решили на встрече» rarely repeats the words of the note.
        return Notes.load(context).sortedByDescending { n -> val t = (n.title + " " + n.text + " " + n.transcript).lowercase(); words.count { it in t } }
            .take(5).joinToString("\n\n") { "${time(it.at)}. ${it.title}\n${it.text.ifEmpty { it.transcript }.take(1500)}" }.ifEmpty { "Заметок нет" }
    }

    private fun time(at: Long) = Instant.ofEpochMilli(at).atZone(ZoneId.systemDefault()).format(DateTimeFormatter.ofPattern("dd.MM.yyyy HH:mm"))

    companion object {
        val LIST = JSONArray("""[
{"type":"function","function":{"name":"take_photo","description":"Сделать снимок и увидеть то, на что смотрит пользователь. Снимают очки, а если они не подключены, телефон.","parameters":{"type":"object","properties":{"camera":{"type":"string","enum":["phone"],"description":"Только если пользователь сам попросил снять телефоном"},"save":{"type":"boolean","description":"Сохранить снимок в галерею телефона"},"detail":{"type":"boolean","description":"Снять в полном качестве, на несколько секунд дольше. Включай для мелкого текста: меню, документ, ценник, далёкая вывеска"}},"required":[]}}},
{"type":"function","function":{"name":"web_search","description":"Найти в интернете свежие сведения: новости, погоду, цены, часы работы, отзывы.","parameters":{"type":"object","properties":{"query":{"type":"string"}},"required":["query"]}}},
{"type":"function","function":{"name":"set_reminder","description":"Поставить таймер или напоминание. Укажи in_minutes для «через…» или at для точного времени.","parameters":{"type":"object","properties":{"text":{"type":"string","description":"О чём напомнить, фразой для произнесения вслух"},"in_minutes":{"type":"number"},"at":{"type":"string","description":"Местное время, 2026-01-31T18:00:00"}},"required":["text"]}}},
{"type":"function","function":{"name":"list_reminders","description":"Перечислить поставленные таймеры и напоминания.","parameters":{"type":"object","properties":{}}}},
{"type":"function","function":{"name":"cancel_reminder","description":"Отменить напоминание по номеру из list_reminders.","parameters":{"type":"object","properties":{"id":{"type":"integer"}},"required":["id"]}}},
{"type":"function","function":{"name":"add_note","description":"Записать заметку, когда просят записать или запомнить.","parameters":{"type":"object","properties":{"title":{"type":"string"},"text":{"type":"string"}},"required":["text"]}}},
{"type":"function","function":{"name":"find_notes","description":"Найти заметки и конспекты встреч пользователя.","parameters":{"type":"object","properties":{"query":{"type":"string"}},"required":["query"]}}}
]""")
    }
}
