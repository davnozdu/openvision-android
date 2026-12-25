package com.davnozdu.openvision

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat

/** Keeps the app awake while the owner is on the sign-in page: the browser answers to a port that the app listens on. */
class SignInService : Service() {
    override fun onBind(intent: Intent?) = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        getSystemService(NotificationManager::class.java).createNotificationChannel(NotificationChannel("signin", "Вход в аккаунт", NotificationManager.IMPORTANCE_LOW))
        val note = NotificationCompat.Builder(this, "signin").setSmallIcon(R.drawable.ic_glasses).setContentTitle("Ждём вход в ChatGPT").setOngoing(true).build()
        val type = if (android.os.Build.VERSION.SDK_INT >= 34) ServiceInfo.FOREGROUND_SERVICE_TYPE_SHORT_SERVICE else 0
        try { ServiceCompat.startForeground(this, 6, note, type) } catch (e: RuntimeException) { Log.w("SignInService", "cannot start", e); stopSelf() }
        return START_NOT_STICKY
    }

    // About three minutes. After that the answer waits until the owner comes back to the app.
    override fun onTimeout(startId: Int) = stopSelf()

    companion object {
        fun during(context: Context, on: Boolean) {
            val intent = Intent(context, SignInService::class.java)
            if (!on) { context.stopService(intent); return }
            try { ContextCompat.startForegroundService(context, intent) } catch (e: RuntimeException) { Log.w("SignInService", "not now", e) }
        }
    }
}
