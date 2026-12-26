package com.davnozdu.openvision

import com.davnozdu.openvision.llm.Chain
import com.davnozdu.openvision.llm.ChatGptPlan
import com.davnozdu.openvision.llm.Health
import com.davnozdu.openvision.llm.LlmClient
import com.davnozdu.openvision.llm.Model
import com.davnozdu.openvision.llm.PlanClient
import com.davnozdu.openvision.llm.Responses
import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import com.davnozdu.openvision.text.Keyword
import com.davnozdu.openvision.text.WakePhrase
import java.security.KeyStore
import org.json.JSONObject
import org.json.JSONArray
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

data class Provider(val id: String, val title: String, val url: String, val model: String, val note: String)

class Settings(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("settings", Context.MODE_PRIVATE)

    var providerId by text("provider", PROVIDERS.first().id)
    val provider get() = PROVIDERS.firstOrNull { it.id == providerId } ?: PROVIDERS.first()
    /** Address, model and key are kept separately for every provider. */
    var url: String
        get() = url(providerId)
        set(v) = prefs.edit().putString("url_$providerId", v.trim()).apply()
    var model: String
        get() = model(providerId)
        set(v) = prefs.edit().putString("model_$providerId", v.trim()).apply()
    var key: String
        get() = key(providerId)
        set(v) { keep("key_$providerId", v); health.well(providerId) }
    private fun url(id: String) = prefs.getString("url_$id", null)?.ifBlank { null } ?: PROVIDERS.first { it.id == id }.url
    private fun model(id: String) = prefs.getString("model_$id", null)?.ifBlank { null } ?: PROVIDERS.first { it.id == id }.model
    private fun key(id: String) = pasted(secret("key_$id"))
    /** The sign-in to ChatGPT, see [ChatGptPlan]. */
    var chatGpt: String
        get() = secret("chatgpt")
        set(v) = keep("chatgpt", v)
    /** Whether there is somebody to answer. */
    val ready get() = providerId == "custom" || answers(providerId) || spares.isNotEmpty()
    /** Whether this one is set up. */
    fun answers(id: String) = when (id) { "custom" -> url(id).isNotBlank(); "chatgpt" -> ChatGptPlan(this).signedIn; else -> key(id).isNotBlank() }
    /** Who answers when the chosen one does not, in this order. Until the owner says otherwise it is everyone who is set up. */
    var spares: List<String>
        get() = (prefs.getString("spares", null)?.split(',') ?: PROVIDERS.map { it.id }).filter { id -> id != providerId && PROVIDERS.any { it.id == id } && answers(id) }
        set(v) = prefs.edit().putString("spares", v.joinToString(",")).apply()
    val health = Health({ prefs.getString("resting", null).orEmpty() }, { prefs.edit().putString("resting", it).apply() })
    private fun client(id: String): Model = if (id == "chatgpt") PlanClient(ChatGptPlan(this), model(id), thinking) else LlmClient(url(id), key(id), model(id))
    /** Of one service the quick model for a [deep] = false question and the clever one for the rest. What has only one model, answers with it. */
    private fun client(id: String, deep: Boolean): Model {
        val mine = model(id)
        if (id == "chatgpt") return if (deep) PlanClient(ChatGptPlan(this), if (Responses.light(mine)) "" else mine, if (thinking == "high") thinking else "medium", true)
            else PlanClient(ChatGptPlan(this), if (Responses.light(mine)) mine else "", "none")
        val name = if (deep) prefs.getString("deep_$id", null)?.ifBlank { null } ?: if (id == "gemini" && "lite" in mine) "gemini-flash-latest" else mine
            else if (id == "claude" && ("sonnet" in mine || "opus" in mine)) "claude-haiku-5-5" else mine
        return LlmClient(url(id), key(id), name)
    }
    /** The owner's own choice for hard questions; empty: the usual one. */
    var deepModel: String
        get() = prefs.getString("deep_$providerId", null).orEmpty()
        set(v) = prefs.edit().putString("deep_$providerId", v.trim()).apply()
    /** The model is chosen for each question, see [com.davnozdu.openvision.text.Weight]. */
    var byWeight by flag("by_weight", true)
    /** The chosen one alone, for its own page in the settings. */
    fun chosen(): Model = client(providerId)
    /** A hard question goes first to ChatGPT's plan, when it is among those who answer: it is paid for already, and the others cost by the word. */
    fun client(deep: Boolean? = null): Model {
        val weighed = deep?.takeIf { byWeight }
        val row = ((if (providerId == "custom" || answers(providerId)) listOf(providerId) else emptyList()) + spares).ifEmpty { listOf(providerId) }
        return Chain((if (weighed == true) row.sortedBy { it != "chatgpt" } else row).map { Chain.Link(it, if (weighed == null) client(it) else client(it, weighed)) },
            health, if (weighed == true) Chain.DEEP_MS else Chain.PATIENCE_MS) { android.util.Log.i("Chain", it) }
    }
    /** How long ChatGPT thinks before it answers: none, low, medium or high. */
    var thinking by text("thinking", "low")
    /** The small model for commands, when there is one, see [com.davnozdu.openvision.llm.CommandModel]. */
    var ownModel by flag("own_model", true)
    /** «Верно?» after a command that the small model understood, until it is learnt. */
    var askRight by flag("ask_right", true)
    /** Whether a question about something fresh goes to Google by the Gemini key: ChatGPT looks things up itself, within its plan. */
    val googles: Boolean get() = searchKey.isEmpty() && googleKey.isNotBlank() && (health.rest(GOOGLE) == null || health.due(GOOGLE)) &&
        !(providerId == "chatgpt" && answers("chatgpt") && health.rest("chatgpt") == null)
    val googleKey get() = key("gemini")
    /** ChatGPT's plan when it is there but another AI answers: its search is paid for already. */
    fun planned(): Model? = if (answers("chatgpt") && health.rest("chatgpt") == null) client("chatgpt") else null
    var searchKey: String
        get() = pasted(secret("search_key"))
        set(v) = keep("search_key", v)

    /** false while the folder has older copies that may have to be restored first: nothing may push them out. */
    var backupOn: Boolean
        get() = prefs.getBoolean("backup_on", false)
        set(v) = prefs.edit().putBoolean("backup_on", v).apply()
    /** So many of the newest copies stay. */
    var backupKeep: Int
        get() = prefs.getInt("backup_keep", 5)
        set(v) = prefs.edit().putInt("backup_keep", v).apply()
    /** The folder of the daily copies, see [Backup]. */
    var backupUri: String
        get() = prefs.getString("backup_uri", null).orEmpty()
        set(v) = prefs.edit().putString("backup_uri", v).putString("backup_mark", null).putString("backup_error", null).putLong("backup_at", 0).putBoolean("backup_on", false).apply()
    var backupMark: String
        get() = prefs.getString("backup_mark", null).orEmpty()
        set(v) = prefs.edit().putString("backup_mark", v).apply()
    var backupError: String
        get() = prefs.getString("backup_error", null).orEmpty()
        set(v) = prefs.edit().putString("backup_error", v).apply()
    var backupAt: Long
        get() = prefs.getLong("backup_at", 0)
        set(v) = prefs.edit().putLong("backup_at", v).apply()
    /** Whether the keys go into the copy too, readable to whoever can open it. Only when the owner says so. */
    var backupKeys: Boolean
        get() = prefs.getBoolean("backup_keys", false)
        set(v) = prefs.edit().putBoolean("backup_keys", v).apply()

    private fun hidden(name: String) = name == "chatgpt" || name == "search_key" || name == "home_token" || name.startsWith("key_") || name.startsWith("live_key_")
    /** Of this phone and this moment only. */
    private fun passing(name: String) = name.startsWith("backup_") || name == "resting" || name == "home_read_at"

    fun export() = JSONObject().also { all ->
        for ((name, v) in prefs.all.toSortedMap()) if (!hidden(name) && !passing(name)) when (v) {
            is String -> all.put(name, JSONObject().put("s", v)); is Boolean -> all.put(name, JSONObject().put("b", v))
            is Int -> all.put(name, JSONObject().put("i", v)); is Long -> all.put(name, JSONObject().put("l", v)); is Float -> all.put(name, JSONObject().put("f", v.toDouble()))
            is Set<*> -> all.put(name, JSONObject().put("set", JSONArray(v.map { it.toString() }.sorted())))
        }
    }

    fun import(all: JSONObject) = prefs.edit().also { e ->
        for (name in all.keys()) if (!hidden(name) && !passing(name)) all.getJSONObject(name).let { v ->
            when {
                v.has("s") -> e.putString(name, v.getString("s")); v.has("b") -> e.putBoolean(name, v.getBoolean("b"))
                v.has("i") -> e.putInt(name, v.getInt("i")); v.has("l") -> e.putLong(name, v.getLong("l")); v.has("f") -> e.putFloat(name, v.getDouble("f").toFloat())
                v.has("set") -> e.putStringSet(name, v.getJSONArray("set").let { s -> (0 until s.length()).map { s.getString(it) }.toSet() })
            }
        }
    }.apply()

    /** Sealed on the phone by a key that never leaves it, so in the copy they stand open. */
    fun exportKeys() = JSONObject().also { all -> for (name in prefs.all.keys.sorted()) if (hidden(name)) secret(name).let { if (it.isNotEmpty()) all.put(name, it) } }
    fun importKeys(all: JSONObject) { for (name in all.keys()) if (hidden(name)) keep(name, all.getString(name)) }

    private fun secret(name: String) = prefs.getString(name, null)?.let { runCatching { Secret.open(it) }.getOrNull() }.orEmpty()
    private fun keep(name: String, v: String) = prefs.edit().putString(name, if (v.isBlank()) null else Secret.seal(v.trim())).apply()

    /** The first words by which she knows what is wanted, through commas, see [Keyword]. */
    fun keywords(of: Keyword) = prefs.getString("words_${of.name}", null)?.ifBlank { null } ?: of.usual
    fun keywords(of: Keyword, words: String) { prefs.edit().putString("words_${of.name}", words).apply(); of.set(words) }
    fun applyKeywords() = Keyword.entries.forEach { it.set(keywords(it)) }
    var wakePhrases by text("wake", WakePhrase.DEFAULT)
    var wakeRequired by flag("wake_required", true)
    /** Off: the microphone opens only at a tap. On: it is always open for the wake phrase, at the cost of both batteries. */
    var alwaysListen by flag("always_listen", false)
    /** Any words of the owner end an answer, not only «стоп» and the name. */
    var bargeIn by flag("barge_in", true)
    /** After an answer the next question needs no call. */
    var goOn by flag("go_on", true)
    var goOnSeconds by number("go_on_seconds", 12)
    /** The talk is seen in a small window over the other apps. */
    var panel by flag("panel", true)
    var glassesMic by flag("glasses_mic", true)
    /** Packages that get the glasses instead of the phone's camera. The root module reads this file when such an app starts. */
    private val cameraFile = java.io.File(context.applicationContext.filesDir, "camera_apps")
    var cameraApps: Set<String>
        get() = if (cameraFile.exists()) cameraFile.readLines().filter { it.isNotBlank() }.toSet() else CAMERA_APPS.first().second.toSet()
        set(v) = cameraFile.writeText(v.joinToString("\n", postfix = "\n"))
    /** ChatGPT and Gemini get the sharp video over Wi-Fi from the first frame, which then comes some seconds later; otherwise the Bluetooth one first. */
    var sharpAtOnce by flag("sharp_at_once", true)
    /** Photos show the lower middle of what the wide lens sees; otherwise all of it. */
    var closePhoto by flag("close_photo", false)
    val photoCloser get() = if (closePhoto) 1.5f else 1f
    /** Recordings in 1080×1920 at 24 frames instead of 720×1280 at 30. */
    var sharpVideo by flag("sharp_video", false)
    /** Where a live broadcast goes, see [LIVE]. Each service has a key of its own. */
    var liveService by text("live_service", LIVE.first().id)
    var liveAddress by text("live_address", "")
    var liveKey: String
        get() = pasted(secret("live_key_$liveService"))
        set(v) = keep("live_key_$liveService", v)
    val liveUrl get() = LIVE.firstOrNull { it.id == liveService }?.url.orEmpty().ifEmpty { liveAddress }
    val liveReady get() = liveKey.isNotEmpty() && com.davnozdu.openvision.live.Rtmp.server(liveUrl) != null
    /** The broadcast is recorded into the gallery as well. */
    var liveKeep by flag("live_keep", true)
    /** HEVC as it comes from the glasses, without turning it into H.264. */
    var liveHevc by flag("live_hevc", false)
    /** Home Assistant: its address and a long-lived key, see [SmartHome]. */
    var homeAddress by text("home_address", "")
    var homeToken: String
        get() = pasted(secret("home_token"))
        set(v) { keep("home_token", v); homeReadAt = 0 }
    /** Which of the server's assistants gets what the phone does not understand, «conversation.…». */
    var homeAgent by text("home_agent", "")
    /** Its owner has agreed that the key goes over the internet unprotected. */
    var homeBare by flag("home_bare", false)
    var homeReadAt: Long
        get() = prefs.getLong("home_read_at", 0)
        set(v) = prefs.edit().putLong("home_read_at", v).apply()
    val homeUrl get() = SmartHome.address(homeAddress)
    val homeReady get() = homeUrl.isNotEmpty() && homeToken.isNotEmpty() && (homeBare || !SmartHome.bare(homeUrl))
    /** Whom two and three taps on the temple call, see [GestureService]. */
    var twoTaps by text("two_taps", "player")
    var threeTaps by text("three_taps", "gemini")
    /** Names of the headphones from which she can be called too, see [Headphones]; their taps have a choice of their own. */
    var headphones: Set<String>
        get() = prefs.getString("headphones", null).orEmpty().lines().filter { it.isNotEmpty() }.toSet()
        set(v) = prefs.edit().putString("headphones", v.joinToString("\n")).apply()
    var twoPresses by text("two_presses", "ochki")
    var threePresses by text("three_presses", "player")
    /** The glasses themselves wait for the phrase; the root module sees that they heard it. */
    var heyMeta by text("hey_meta", "ochki")
    /** Its owner turned the assistant on and has not turned it off: it comes back by itself. */
    var stay by flag("stay", false)
    /** How the sound of other apps is shaped while it plays in the glasses, see [SoundService]. */
    var sound by text("sound", "off")
    fun allows(access: com.davnozdu.openvision.tools.Access) = prefs.getBoolean(access.word, false)
    fun allow(access: com.davnozdu.openvision.tools.Access, on: Boolean) = prefs.edit().putBoolean(access.word, on).apply()
    /** How many talks the history keeps; 0 keeps none. */
    var keepTalks by number("keep_talks", 100)
    var keepPictures by flag("keep_pictures", true)
    var autoUpdate by flag("auto_update", true)
    /** The root module reads it: what the button of the glasses takes comes to the phone at once. */
    var takeCaptures by flag("take_captures", true)
    var glassesCamera by flag("glasses_camera", true)
    var voice by number("voice", 4)
    var speedPercent by number("speed", 100)
    /** After an answer she listens on without being called; otherwise only when she has asked something herself. */
    var talkOn by flag("talk_on", false)
    var followUpSeconds by number("follow_up", 8)
    var about by text("about", "")

    private fun text(name: String, default: String) = Pref({ prefs.getString(name, null)?.ifBlank { null } ?: default }, { prefs.edit().putString(name, it).apply() })
    private fun flag(name: String, default: Boolean) = Pref({ prefs.getBoolean(name, default) }, { prefs.edit().putBoolean(name, it).apply() })
    private fun number(name: String, default: Int) = Pref({ prefs.getInt(name, default) }, { prefs.edit().putInt(name, it).apply() })

    class Pref<T>(private val get: () -> T, private val set: (T) -> Unit) {
        operator fun getValue(owner: Any?, property: kotlin.reflect.KProperty<*>) = get()
        operator fun setValue(owner: Any?, property: kotlin.reflect.KProperty<*>, value: T) = set(value)
    }

    companion object {
        /** A key as it was meant: copied from a page or a message, it may be broken into lines, which no request can carry. */
        fun pasted(key: String) = key.filter { it in '!'..'~' }

        val CAMERA_APPS = listOf("ChatGPT" to listOf("com.openai.chatgpt"), "Gemini" to listOf("com.google.android.apps.bard", "com.google.android.googlequicksearchbox"),
            // Video calls: off until they are chosen.
            "Telegram" to listOf("org.telegram.messenger"), "WhatsApp" to listOf("com.whatsapp", "com.whatsapp.w4b"), "Google Meet" to listOf("com.google.android.apps.tachyon"), "Instagram" to listOf("com.instagram.android"))
        /** Services for a live broadcast; an empty address is the owner's own server. */
        class Live(val id: String, val title: String, val url: String)
        val LIVE = listOf(Live("youtube", "YouTube", "rtmps://a.rtmps.youtube.com:443/live2"), Live("twitch", "Twitch", "rtmps://ingest.global-contribute.live-video.net:443/app"), Live("own", "Свой сервер", ""))
        /** The search of Google among those that may rest, see [Health]. */
        const val GOOGLE = "google"
        val PROVIDERS = listOf(
            Provider("gemini", "Gemini", "https://generativelanguage.googleapis.com/v1beta/openai", "gemini-flash-latest", "Быстрый, есть бесплатный лимит"),
            Provider("claude", "Claude", "https://api.anthropic.com/v1", "claude-sonnet-5-6", "Ключ из Claude Console"),
            Provider("chatgpt", "ChatGPT по подписке", ChatGptPlan.API, "", "Ваш план Plus или Pro, без ключа"),
            Provider("openai", "OpenAI", "https://api.openai.com/v1", "gpt-4o-mini", "Ключ API, подписка ChatGPT не действует"),
            Provider("openrouter", "OpenRouter", "https://openrouter.ai/api/v1", "google/gemini-2.5-flash", "Сотни моделей по одному ключу"),
            Provider("custom", "Свой сервер", "", "", "Любой адрес, совместимый с OpenAI"),
        )
    }
}

/** API keys are encrypted with a key that never leaves the Android Keystore. */
private object Secret {
    private const val ALIAS = "api-keys"

    private fun key(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply {
            init(KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build())
        }.generateKey()
    }

    fun seal(text: String): String {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, key()) }
        return Base64.encodeToString(cipher.iv + cipher.doFinal(text.toByteArray()), Base64.NO_WRAP)
    }

    fun open(sealed: String): String {
        val bytes = Base64.decode(sealed, Base64.NO_WRAP)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, bytes, 0, 12)) }
        return String(cipher.doFinal(bytes, 12, bytes.size - 12))
    }
}
