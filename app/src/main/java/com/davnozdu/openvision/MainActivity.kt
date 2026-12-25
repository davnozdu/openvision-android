package com.davnozdu.openvision

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import com.davnozdu.openvision.ui.Actions
import com.davnozdu.openvision.ui.App
import com.davnozdu.openvision.ui.AppTheme
import com.davnozdu.openvision.ui.GlassesStatus
import com.meta.wearable.dat.core.Wearables
import com.meta.wearable.dat.core.types.Permission
import com.meta.wearable.dat.core.types.PermissionStatus
import com.meta.wearable.dat.core.types.RegistrationState
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private var glasses by mutableStateOf("Нет разрешения Bluetooth")
    private var glassesReady by mutableStateOf(false)
    private var watching: Job? = null

    private val permissions = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        connectSdk()
        if (allowed(Manifest.permission.RECORD_AUDIO)) AssistantService.start(this)
        else Assistant.state.value = AssistantState(error = "Без доступа к микрофону помощник не услышит вас.")
    }
    /** «Подключить» needs only Bluetooth and must not switch the assistant on. */
    private val bluetooth = registerForActivityResult(ActivityResultContracts.RequestPermission()) { connectSdk(); if (watching != null) register() }
    private val glassesPermission = registerForActivityResult(Wearables.RequestPermissionContract()) { result ->
        glasses = if (result.getOrDefault(PermissionStatus.Denied) == PermissionStatus.Granted) "Камера очков разрешена" else "Камера очков не разрешена"
    }
    private val picker = registerForActivityResult(PickVisualMedia()) { uri -> if (uri != null) AssistantService.show(this, uri) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(SystemBarStyle.dark(Color.TRANSPARENT), SystemBarStyle.dark(Color.TRANSPARENT))
        connectSdk()
        val actions = Actions(::power, { AssistantService.tap(this) }, { picker.launch(PickVisualMediaRequest(PickVisualMedia.ImageOnly)) },
            { AssistantService.record(this) }, { AssistantService.translate(this) }, { AssistantService.camera(this) },
            viewfinder = {
                // Another app will need the microphone and the camera of the glasses.
                AssistantService.stop(this)
                startActivity(Intent(this, ViewfinderActivity::class.java))
            },
            ::register, { glassesPermission.launch(Permission.CAMERA) })
        setContent {
            AppTheme {
                val state by Assistant.state.collectAsStateWithLifecycle()
                App(state, GlassesStatus(glassesReady, glasses), actions)
            }
        }
    }

    private fun allowed(permission: String) = checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED

    private fun power() {
        if (Assistant.state.value.stage != Stage.OFF) { AssistantService.stop(this); return }
        val wanted = listOf(Manifest.permission.RECORD_AUDIO, Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.CAMERA, Manifest.permission.POST_NOTIFICATIONS)
        permissions.launch(wanted.filterNot(::allowed).toTypedArray())
    }

    private fun connectSdk() {
        if (watching != null || !allowed(Manifest.permission.BLUETOOTH_CONNECT)) return
        Wearables.initialize(applicationContext)
        watching = lifecycleScope.launch {
            Wearables.registrationState.collect {
                glassesReady = it == RegistrationState.REGISTERED
                glasses = if (glassesReady) "Приложение подключено к очкам" else "Приложение не подключено к очкам"
            }
        }
    }

    private fun register() {
        if (watching == null) { bluetooth.launch(Manifest.permission.BLUETOOTH_CONNECT); return }
        Wearables.startRegistration(this)
    }
}
