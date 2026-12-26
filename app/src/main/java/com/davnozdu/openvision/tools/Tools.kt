package com.davnozdu.openvision.tools

import android.content.Context
import com.davnozdu.openvision.Note
import com.davnozdu.openvision.Notes
import com.davnozdu.openvision.Settings
import com.davnozdu.openvision.text.Facts
import com.davnozdu.openvision.text.Learned
import com.davnozdu.openvision.text.LocalCommand
import com.davnozdu.openvision.text.Slots
import com.davnozdu.openvision.text.Sums
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withTimeoutOrNull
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
    /** Without [camera] when the picture is there already, or a second one would be taken. */
    fun list(camera: Boolean = true): JSONArray {
        val all = JSONArray()
        JSONArray(LIST.toString()).let { for (i in 0 until it.length()) if (camera || it.getJSONObject(i).getJSONObject("function").getString("name") != "take_photo") all.put(it.get(i)) }
        if (camera) all.put(JSONObject(COMMAND))
        if (phone.on) JSONArray(Phone.LIST).let { for (i in 0 until it.length()) all.put(it.get(i)) }
        device.list().forEach(all::put)
        return all
    }

    suspend fun run(name: String, args: JSONObject): String = when (name) {
        "web_search" -> (if (settings.searchKey.isEmpty()) byGoogle(args.optString("query")) ?: byPlan(args.optString("query")) else null) ?: WebSearch.search(args.optString("query"), settings.searchKey)
        "calculate" -> try { Sums.count(args.optString("expression")).let { Sums.aloud(it)?.removeSuffix(".") ?: it.round(java.math.MathContext(15)).toString() } } catch (e: ArithmeticException) { "Не посчитано: ${e.message}" }
        "set_reminder" -> remind(args)
        "list_reminders" -> Reminders.load(context).sortedBy { it.at }.joinToString("\n") { "№${it.id}, ${time(it.at)}: ${it.text}" }.ifEmpty { "Напоминаний нет" }
        "cancel_reminder" -> if (Reminders.remove(context, args.optInt("id"))) "Отменено" else "Такого напоминания нет"
        "add_note" -> {
            val text = args.optString("text").trim()
            if (text.isEmpty()) "Пустая заметка не сохранена"
            else {
                val now = System.currentTimeMillis()
                val days = args.optDouble("keep_days", -1.0)
                Notes.save(context, Note(now, args.optString("title").trim().ifEmpty { text.take(60) }, text, until = if (days < 0) 0 else if (days == 0.0) Note.FOREVER else now + (days * 86_400_000).toLong()))
                "Записано"
            }
        }
        "open_app" -> args.optString("name").let { Actions.open(context, Slots.app(it) ?: it) } ?: "Такого приложения на телефоне нет"
        "find_notes" -> find(args.optString("query"))
        "find_contact", "call", "read_sms", "recent_calls" -> phone.run(name, args)
        "read_calendar", "add_event", "read_notifications", "where_am_i", "battery" -> device.run(name, args)
        else -> "Нет такого инструмента"
    }

    /** For the AI, which goes on with it. */
    private suspend fun byGoogle(query: String): String? {
        if (!settings.googles) return null
        return try {
            GoogleSearch.ask(settings.googleKey, FIND, emptyList(), query) {}.also { settings.health.well(Settings.GOOGLE) }.text
        } catch (e: java.io.IOException) {
            android.util.Log.i("Tools", "Google did not look it up: ${e.message}")
            if (e is com.davnozdu.openvision.llm.LlmException) settings.health.ill(Settings.GOOGLE, 60 * 60_000L, e.message.orEmpty())
            null
        }
    }

    /** Looked up by ChatGPT within its plan; null when there is none, or it does not answer. */
    private suspend fun byPlan(query: String): String? {
        val plan = settings.planned() ?: return null
        val search = JSONArray(LIST.toString()).let { all -> (0 until all.length()).map(all::getJSONObject).filter { it.getJSONObject("function").getString("name") == "web_search" } }
        val asked = listOf(JSONObject().put("role", "system").put("content", FIND), JSONObject().put("role", "user").put("content", query))
        return try { withTimeoutOrNull(PLAN_MS) { plan.reply(asked, JSONArray(search)) {}.content.trim().ifEmpty { null } } } catch (e: java.io.IOException) { android.util.Log.i("Tools", "ChatGPT did not look it up: ${e.message}"); null }
    }

    /** What the question is about, got ready before the AI asks for it. Empty when there is nothing, or it takes too long. */
    suspend fun facts(question: String): String = coroutineScope {
        Facts.of(question).map { kind ->
            async {
                val (title, tool, args) = when (kind) {
                    Facts.CALENDAR -> Triple("Календарь, дней от сегодня: ${Facts.days(question)}", "read_calendar", JSONObject().put("days", Facts.days(question)))
                    Facts.PLACE -> Triple("Где пользователь", "where_am_i", JSONObject().put("quick", true))
                    Facts.NOTES -> Triple("Заметки", "find_notes", JSONObject().put("query", question))
                    Facts.REMINDERS -> Triple("Напоминания и таймеры", "list_reminders", JSONObject())
                    Facts.MESSAGES -> Triple("Уведомления", "read_notifications", JSONObject())
                }
                if (device.allowed(tool)) withTimeoutOrNull(FACTS_MS) { run(tool, args) }?.let { "$title:\n$it" } else null
            }
        }.awaitAll().filterNotNull().joinToString("\n\n")
    }

    /** null: it is not clear which one is meant, or there is no such one, and the AI may find out. */
    suspend fun cancel(command: LocalCommand.Cancel): String? {
        val timers = command.kind == LocalCommand.Kind.TIMER
        val all = Reminders.load(context).filter { it.timer == timers }
        if (all.isEmpty()) return if (timers) "Таймеров нет." else "Напоминаний нет."
        val words = stems(command.about)
        val meant = if (command.all) all else all.filter { r -> val t = r.text.lowercase().replace('ё', 'е'); words.all { it in t } }
        if (meant.isEmpty() || meant.size > 1 && !command.all) return null
        meant.forEach { Reminders.remove(context, it.id) }
        return if (command.all) (if (timers) "Все таймеры отменены." else "Все напоминания отменены.") else if (timers) "Таймер отменён." else "Отменила: ${meant.single().text}."
    }

    suspend fun remindersAloud(): String = Reminders.load(context).sortedBy { it.at }.let { all ->
        if (all.isEmpty()) "Напоминаний нет." else all.take(6).joinToString("; ") { "${soon(it.at)}, ${if (it.timer) "таймер" else it.text}" }.replaceFirstChar { it.uppercaseChar() } + (if (all.size > 6) "; и ещё ${all.size - 6}." else ".")
    }

    /** null when no note has all the words: the AI looks more freely. */
    suspend fun noteAloud(about: String): String? {
        val all = Notes.fresh(context).sortedByDescending { it.at }
        if (all.isEmpty()) return "Заметок пока нет."
        val words = stems(about)
        if (about.isNotEmpty() && words.isEmpty()) return null
        val found = all.firstOrNull { n -> val t = (n.title + " " + n.text).lowercase().replace('ё', 'е'); words.all { it in t } } ?: return null
        val text = found.text.ifBlank { return null }
        // A long one is better told in short, which is for the AI.
        return if (text.length > 400) null else text.trimEnd('.', ' ') + "."
    }

    private fun stems(text: String) = Regex("[а-яa-z0-9]{3,}").findAll(text.lowercase().replace('ё', 'е')).map { it.value.take(5) }.toList()

    private fun soon(at: Long): String {
        val t = Instant.ofEpochMilli(at).atZone(ZoneId.systemDefault())
        val today = java.time.LocalDate.now()
        val day = when (t.toLocalDate()) { today -> "сегодня"; today.plusDays(1) -> "завтра"; else -> com.davnozdu.openvision.text.Aloud.date(t.toLocalDate()) }
        return day + t.format(DateTimeFormatter.ofPattern(" в HH:mm"))
    }

    private suspend fun remind(args: JSONObject): String {
        val at = Reminders.moment(args, LocalDateTime.now()) ?: return "Не удалось: время не указано или уже прошло. Сейчас ${LocalDateTime.now()}"
        val text = args.optString("text").trim().ifEmpty { "Время вышло" }
        return "Поставлено на ${time(Reminders.add(context, at.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli(), text).at)}"
    }

    private suspend fun find(query: String): String {
        val words = Regex("[\\p{L}\\p{N}]{3,}").findAll(query.lowercase()).map { it.value.take(5) }.toList()
        // Best matches first, then the newest: «что решили на встрече» rarely repeats the words of the note.
        return Notes.fresh(context).sortedByDescending { n -> val t = (n.title + " " + n.text + " " + n.transcript).lowercase(); words.count { it in t } }
            .take(5).joinToString("\n\n") { "${time(it.at)}. ${it.title}\n${it.text.ifEmpty { it.transcript }.take(1500)}" }.ifEmpty { "Заметок нет" }
    }

    private fun time(at: Long) = Instant.ofEpochMilli(at).atZone(ZoneId.systemDefault()).format(DateTimeFormatter.ofPattern("dd.MM.yyyy HH:mm"))

    companion object {
        private const val FACTS_MS = 1500L
        private const val FIND = "Найди в интернете и коротко перечисли найденное по-русски. Не отвечай по памяти."
        private const val PLAN_MS = 12_000L
        /** What the phone does alone, for a phrase that it did not understand itself: then it learns this phrase. */
        private val COMMAND = JSONObject().put("type", "function").put("function", JSONObject().put("name", "phone_command")
            .put("description", "Выполнить простую команду телефона. Вызывай один и сразу, если вся просьба означает ровно одну из этих команд и больше ничего: " +
                Learned.choice.filter { !it.first.startsWith("PHOTO") }.joinToString("; ") { "${it.first} ${it.second}" })
            .put("parameters", JSONObject().put("type", "object").put("properties", JSONObject().put("name", JSONObject().put("type", "string")
                .put("enum", JSONArray(Learned.choice.map { it.first }.filter { !it.startsWith("PHOTO") })))).put("required", JSONArray(listOf("name"))))).toString()
        /** Only for the quick AI: with this it hands a question on. */
        const val DEEPER = "think_deeper"
        val HANDING: JSONObject get() = JSONObject("""{"type":"function","function":{"name":"$DEEPER","description":"Передать вопрос более умной модели, которая размышляет и ищет в нескольких источниках. Вызывай сразу и молча, если нужен разбор, сравнение, анализ, редкие знания, или ты не уверен в ответе. Для простых вопросов и команд не вызывай.","parameters":{"type":"object","properties":{}}}}""")
        val LIST = JSONArray("""[
{"type":"function","function":{"name":"take_photo","description":"Сделать снимок и увидеть то, на что смотрит пользователь. Снимают очки, а если они не подключены, телефон.","parameters":{"type":"object","properties":{"camera":{"type":"string","enum":["phone"],"description":"Только если пользователь сам попросил снять телефоном"},"save":{"type":"boolean","description":"Сохранить снимок в галерею телефона"}},"required":[]}}},
{"type":"function","function":{"name":"open_app","description":"Открыть приложение на экране телефона. Только если пользователь просит открыть или запустить его.","parameters":{"type":"object","properties":{"name":{"type":"string","description":"Название, как оно подписано на телефоне: Telegram, WhatsApp, Discord"}},"required":["name"]}}},
{"type":"function","function":{"name":"web_search","description":"Найти в интернете свежие сведения: новости, погоду, цены, часы работы, отзывы.","parameters":{"type":"object","properties":{"query":{"type":"string"}},"required":["query"]}}},
{"type":"function","function":{"name":"calculate","description":"Точно посчитать. Вызывай для любого счёта сложнее таблицы умножения, не считай в уме.","parameters":{"type":"object","properties":{"expression":{"type":"string","description":"Только числа и знаки + - * / ^ ( ) sqrt, например (1200+350)*1.21"}},"required":["expression"]}}},
{"type":"function","function":{"name":"set_reminder","description":"Поставить таймер или напоминание. Укажи in_minutes для «через…» или at для точного времени.","parameters":{"type":"object","properties":{"text":{"type":"string","description":"О чём напомнить, фразой для произнесения вслух"},"in_minutes":{"type":"number"},"at":{"type":"string","description":"Местное время, 2026-01-31T18:00:00"}},"required":["text"]}}},
{"type":"function","function":{"name":"list_reminders","description":"Перечислить поставленные таймеры и напоминания.","parameters":{"type":"object","properties":{}}}},
{"type":"function","function":{"name":"cancel_reminder","description":"Отменить напоминание по номеру из list_reminders.","parameters":{"type":"object","properties":{"id":{"type":"integer"}},"required":["id"]}}},
{"type":"function","function":{"name":"add_note","description":"Записать заметку, когда просят записать или запомнить.","parameters":{"type":"object","properties":{"title":{"type":"string"},"text":{"type":"string"},"keep_days":{"type":"number","description":"Только для просьбы «запомни»: сколько дней помнить, 0 навсегда. Где стоит машина: 1"}},"required":["text"]}}},
{"type":"function","function":{"name":"find_notes","description":"Найти заметки и конспекты встреч пользователя.","parameters":{"type":"object","properties":{"query":{"type":"string"}},"required":["query"]}}}
]""")
    }
}
