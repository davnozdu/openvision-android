package com.davnozdu.openvision

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.os.Bundle
import android.util.Log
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
import com.meta.wearable.dat.core.selectors.AutoDeviceSelector
import com.meta.wearable.dat.core.types.Permission
import com.meta.wearable.dat.core.types.PermissionStatus
import com.meta.wearable.dat.core.types.RegistrationState
import com.meta.wearable.dat.core.voiceinvocations.VoiceInvocationsStream
import com.meta.wearable.dat.core.voiceinvocations.isVoiceInvocationsIntent
import com.meta.wearable.dat.core.voiceinvocations.startVoiceInvocationsStream
import com.meta.wearable.dat.core.voiceinvocations.types.actions.LaunchApp
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private var glasses by mutableStateOf("Нет разрешения Bluetooth")
    private var glassesReady by mutableStateOf(false)
    private var watching: Job? = null
    private var invocations: VoiceInvocationsStream? = null
    private var listenAtOnce = false

    private val permissions = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        connectSdk()
        if (allowed(Manifest.permission.RECORD_AUDIO)) AssistantService.start(this, listenAtOnce)
        listenAtOnce = false
        if (allowed(Manifest.permission.RECORD_AUDIO)) return@registerForActivityResult
        Assistant.state.value = AssistantState(error = "Без доступа к микрофону помощник не услышит вас.")
    }
    /** «Подключить» needs only Bluetooth and must not switch the assistant on. */
    private val bluetooth = registerForActivityResult(ActivityResultContracts.RequestPermission()) { connectSdk(); if (watching != null) register() }
    private val glassesPermission = registerForActivityResult(Wearables.RequestPermissionContract()) { result ->
        glasses = if (result.getOrDefault(PermissionStatus.Denied) == PermissionStatus.Granted) "Камера очков разрешена" else "Камера очков не разрешена"
    }
    private val soundPermission = registerForActivityResult(Wearables.RequestPermissionContract()) { result ->
        glasses = if (result.getOrDefault(PermissionStatus.Denied) == PermissionStatus.Granted) "Звук с очков разрешён" else "Звук с очков не разрешён"
    }
    private val picker = registerForActivityResult(PickVisualMedia()) { uri -> if (uri != null) AssistantService.show(this, uri) }

    override fun onStart() { super.onStart(); visible.value = true }
    override fun onStop() { visible.value = false; super.onStop() }

    companion object {
        /** On the screen: then the talk is seen here and needs no window of its own. */
        val visible = kotlinx.coroutines.flow.MutableStateFlow(false)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(SystemBarStyle.dark(Color.TRANSPARENT), SystemBarStyle.dark(Color.TRANSPARENT))
        connectSdk()
        Updates.schedule(this)
        Backup.schedule(this)
        if (Settings(this).stay && Assistant.state.value.stage == Stage.OFF && allowed(Manifest.permission.RECORD_AUDIO)) AssistantService.start(this)
        val actions = Actions(::power, { AssistantService.tap(this) }, { picker.launch(PickVisualMediaRequest(PickVisualMedia.ImageOnly)) },
            { AssistantService.record(this) }, { AssistantService.translate(this) }, { AssistantService.camera(this) },
            viewfinder = {
                // Another app will need the microphone and the camera of the glasses.
                AssistantService.stop(this)
                startActivity(Intent(this, ViewfinderActivity::class.java))
            },
            ::register, { glassesPermission.launch(Permission.CAMERA) }, { AssistantService.meeting(this) }, { soundPermission.launch(Permission.MICROPHONE) }, { AssistantService.onAir(this) }, { AssistantService.dictate(this) })
        if (savedInstanceState == null && isVoiceInvocationsIntent(intent)) called()
        setContent {
            AppTheme {
                val state by Assistant.state.collectAsStateWithLifecycle()
                App(state, GlassesStatus(glassesReady, glasses), actions)
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (isVoiceInvocationsIntent(intent)) called()
    }

    override fun onDestroy() { invocations?.close(); super.onDestroy() }

    /** «Hey Meta, open …»: listen right away, without our own wake phrase. */
    private fun called() {
        if (Assistant.state.value.stage != Stage.OFF) { AssistantService.tap(this); return }
        listenAtOnce = true
        power()
    }

    /** Some glasses report the launch here and not by an intent; every report must be answered. */
    private fun listenForInvocations() {
        if (invocations != null) return
        val stream = Wearables.startVoiceInvocationsStream(AutoDeviceSelector()).also { invocations = it }
        lifecycleScope.launch { stream.errors.collect { Log.w("MainActivity", "Hey Meta launch: $it") } }
        lifecycleScope.launch { stream.invocations.collect { if (it is LaunchApp) { it.responseHandle.sendSuccess(null); called() } } }
    }

    private fun allowed(permission: String) = checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED

    private fun power() {
        if (Assistant.state.value.stage != Stage.OFF) { Settings(this).stay = false; AssistantService.stop(this); return }
        val wanted = listOf(Manifest.permission.RECORD_AUDIO, Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.CAMERA, Manifest.permission.POST_NOTIFICATIONS)
        permissions.launch(wanted.filterNot(::allowed).toTypedArray())
    }

    private fun connectSdk() {
        if (watching != null || !allowed(Manifest.permission.BLUETOOTH_CONNECT)) return
        Wearables.initialize(applicationContext)
        SoundService.refresh(this)
        GestureService.refresh(this)
        watching = lifecycleScope.launch {
            Wearables.registrationState.collect {
                glassesReady = it == RegistrationState.REGISTERED
                if (glassesReady) listenForInvocations()
                glasses = if (glassesReady) "Приложение подключено к очкам" else "Приложение не подключено к очкам"
            }
        }
    }

    private fun register() {
        if (watching == null) { bluetooth.launch(Manifest.permission.BLUETOOTH_CONNECT); return }
        Wearables.startRegistration(this)
    }
}
