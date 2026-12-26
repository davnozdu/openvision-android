package com.davnozdu.openvision.tools

import android.app.NotificationManager
import android.content.Context
import android.net.wifi.WifiManager
import android.provider.Settings
import com.davnozdu.openvision.AssistantService
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull

/** What Android lets only itself switch: the root module does it at a word, see service.sh. What to say, or null when it is done. */
object Switches {
    private const val OLD = "Не вышло: для этого нужен модуль «Раи» версии 0.15 и перезагрузка телефона."

    fun calm(context: Context, on: Boolean): String? {
        if (NotificationReader.calm(on)) return null
        val manager = context.getSystemService(NotificationManager::class.java)
        if (!manager.isNotificationPolicyAccessGranted) return "Для этого включите доступ «Уведомления» в настройках «Раи»."
        manager.setInterruptionFilter(if (on) NotificationManager.INTERRUPTION_FILTER_PRIORITY else NotificationManager.INTERRUPTION_FILTER_ALL)
        return null
    }

    suspend fun wifi(context: Context, on: Boolean): String? {
        val wifi = context.getSystemService(WifiManager::class.java)
        if (wifi.isWifiEnabled == on) return if (on) "Вай-фай уже включён." else "Вай-фай уже выключен."
        AssistantService.word(context, if (on) "wifi-on" else "wifi-off")
        return if (seen { wifi.isWifiEnabled == on }) null else OLD
    }

    /** [word]: bright-50, brighter or darker. */
    suspend fun bright(context: Context, word: String): String? {
        fun now() = Settings.System.getString(context.contentResolver, Settings.System.SCREEN_BRIGHTNESS)
        val before = now()
        AssistantService.word(context, word)
        // At the very end of the scale nothing changes, and that is no fault.
        return if (seen { now() != before } || word != "brighter" && word != "darker") null else OLD
    }

    private suspend fun seen(done: () -> Boolean) = withTimeoutOrNull(3_000) { while (!done()) delay(100); true } == true
}
