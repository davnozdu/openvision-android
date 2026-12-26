package com.davnozdu.openvision

import android.content.Context
import android.os.SystemClock
import android.util.Log
import com.davnozdu.openvision.llm.LlmClient
import com.davnozdu.openvision.llm.LlmException
import com.davnozdu.openvision.text.HomeOrder
import com.davnozdu.openvision.text.HomePhrase
import com.davnozdu.openvision.text.Thing
import kotlinx.coroutines.CancellationException
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException
import java.net.URI

/** The things of the smart home, kept on the phone so that an order needs no question to the server first. */
object Things : JsonStore<Thing>("home.json",
    { JSONObject().put("id", it.id).put("name", it.name).put("area", it.area) },
    { Thing(it.getString("id"), it.getString("name"), it.getString("area")) })

/** Home Assistant over its own REST interface. */
class SmartHome(private val context: Context, private val settings: Settings) {

    /** The talk with the server's assistant, so that it knows what its own question was about. */
    private var talk = ""
    private var talkAt = 0L

    /** Carries out what was said; the answer is for the ear, null when a tone is enough. */
    suspend fun order(phrase: String): String? {
        val known = Things.items.value ?: Things.load(context)
        val order = HomePhrase.parse(phrase, known)
        Log.i(TAG, if (order != null) "understood here: ${order.service}, ${order.ids.size}" else "for the home's assistant")
        if (order == null) return ask(phrase)
        carry(order)
        return null
    }

    private suspend fun carry(order: HomeOrder) { call("services/${order.service}", JSONObject().put("entity_id", JSONArray(order.ids))) }

    /** What the phone did not understand: the assistant inside Home Assistant answers in words. */
    private suspend fun ask(phrase: String): String {
        val body = JSONObject().put("text", phrase).put("language", "ru")
        if (settings.homeAgent.isNotEmpty()) body.put("agent_id", settings.homeAgent)
        if (talk.isNotEmpty() && SystemClock.elapsedRealtime() - talkAt < TALK_MS) body.put("conversation_id", talk)
        val whole = JSONObject(call("conversation/process", body))
        talk = if (whole.isNull("conversation_id")) "" else whole.optString("conversation_id")
        talkAt = SystemClock.elapsedRealtime()
        val reply = whole.getJSONObject("response")
        val words = reply.optJSONObject("speech")?.optJSONObject("plain")?.optString("speech").orEmpty()
        return words.ifBlank { if (reply.optString("response_type") == "error") "Умный дом не понял просьбу." else "Готово." }
    }

    /** Names, rooms and scripts anew. */
    suspend fun refresh(): Int {
        val text = call("template", JSONObject().put("template", LIST))
        val rows = text.lines().mapNotNull { line -> try { JSONArray(line) } catch (_: JSONException) { null } }
        val all = rows.map { Thing(it.getString(0), it.getString(1).trim(), it.getString(2)) }
        // Until its owner chooses: the assistant that was used last, its state is the time of that.
        val agents = rows.filter { it.getString(0).startsWith(AGENT) }
        if (agents.none { it.getString(0) == settings.homeAgent })
            settings.homeAgent = agents.filter { it.getString(3).startsWith("20") }.maxByOrNull { it.getString(3) }?.getString(0).orEmpty()
        Things.edit(context) { all }
        settings.homeReadAt = System.currentTimeMillis()
        return all.count { !it.id.startsWith(AGENT) }
    }

    /** After an order, when nobody waits: devices are added and renamed. */
    suspend fun refreshIfOld() {
        if (System.currentTimeMillis() - settings.homeReadAt < OLD_MS) return
        try { refresh() } catch (e: CancellationException) { throw e } catch (e: IOException) { Log.w(TAG, "names not read", e) }
    }

    private suspend fun call(path: String, body: JSONObject): String = try {
        LlmClient.request("${settings.homeUrl}/api/$path", settings.homeToken, body, ::explain, CONNECT_MS, READ_MS) { it.inputStream.bufferedReader().use { r -> r.readText() } }
    } catch (e: LlmException) { throw e } catch (e: IOException) { Log.w(TAG, "no answer", e); throw LlmException("Умный дом не отвечает") }

    private fun explain(code: Int, detail: String) = LlmException(when (code) {
        401, 403 -> "Умный дом не принял ключ"
        404 -> "По этому адресу нет умного дома"
        400 -> "Умный дом не смог это выполнить"
        else -> "Умный дом ответил ошибкой $code"
    })

    companion object {
        private const val TAG = "SmartHome"
        private const val OLD_MS = 6 * 3_600_000L
        private const val CONNECT_MS = 4_000
        private const val READ_MS = 14_000
        private const val TALK_MS = 120_000L
        const val AGENT = "conversation."
        private const val LIST = "{% for s in states if s.domain in ['light','switch','cover','valve','fan','scene','script','climate','lock','media_player','vacuum','input_boolean','input_button','humidifier','conversation'] %}" +
            "{{ [s.entity_id, s.name, area_name(s.entity_id) or '', s.state] | tojson }}\n{% endfor %}"

        /** «https://home.example.org», without what a browser adds; empty when it is no address. */
        fun address(typed: String): String {
            val text = typed.trim().trimEnd('/').let { if ("://" in it || it.isEmpty()) it else "https://$it" }
            val uri = try { URI(text) } catch (_: java.net.URISyntaxException) { return "" }
            return if (uri.host != null && uri.userInfo == null && uri.scheme?.lowercase() in setOf("http", "https")) "${uri.scheme.lowercase()}://${uri.rawAuthority}" else ""
        }

        /** Nothing hides the key on the way: neither https, nor the walls of the home. */
        fun bare(address: String): Boolean {
            if (!address.startsWith("http://")) return false
            val host = URI(address).host
            val part = host.split('.').map { it.toIntOrNull() }
            val near = part.size == 4 && part.all { it in 0..255 } && (part[0] == 10 || part[0] == 127 || part[0] == 192 && part[1] == 168 || part[0] == 172 && part[1] in 16..31)
            return !(near || host.endsWith(".local") || '.' !in host)
        }
    }
}
