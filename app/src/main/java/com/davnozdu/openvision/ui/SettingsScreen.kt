package com.davnozdu.openvision.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.davnozdu.openvision.Settings
import com.davnozdu.openvision.llm.LlmClient
import com.davnozdu.openvision.speech.NativeTts
import kotlinx.coroutines.launch
import org.json.JSONException
import java.io.IOException
import kotlin.math.roundToInt

@Composable
fun SettingsScreen(glasses: String, glassesReady: Boolean, onBack: () -> Unit, onRegister: () -> Unit, onCameraAccess: () -> Unit) {
    val context = LocalContext.current
    val settings = remember { Settings(context) }
    Surface(Modifier.fillMaxSize()) {
        Column(Modifier.safeDrawingPadding().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                Text("Настройки", style = MaterialTheme.typography.headlineMedium)
                TextButton(onBack) { Text("Готово") }
            }
            Text("Изменения подействуют при следующем включении помощника.", style = MaterialTheme.typography.bodySmall)

            Title("Очки")
            Text(glasses)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onRegister, enabled = !glassesReady) { Text("Подключить") }
                OutlinedButton(onCameraAccess, enabled = glassesReady) { Text("Доступ к камере") }
            }
            Toggle("Микрофон очков", settings.glassesMic) { settings.glassesMic = it }
            Toggle("Камера очков, иначе камера телефона", settings.glassesCamera) { settings.glassesCamera = it }

            Title("Искусственный интеллект")
            var provider by remember { mutableStateOf(settings.providerId) }
            Row(Modifier.horizontalScroll(rememberScrollState()), Arrangement.spacedBy(8.dp)) {
                for (p in Settings.PROVIDERS) FilterChip(provider == p.id, { settings.providerId = p.id; provider = p.id }, { Text(p.title) })
            }
            key(provider) { ProviderFields(settings) }

            Title("Разговор")
            Toggle("Отвечать только после обращения", settings.wakeRequired) { settings.wakeRequired = it }
            Field("Обращения через запятую", settings.wakePhrases) { settings.wakePhrases = it }
            var follow by remember { mutableIntStateOf(settings.followUpSeconds) }
            Text("Ждать следующий вопрос: $follow с")
            Slider(follow.toFloat(), { follow = it.roundToInt(); settings.followUpSeconds = follow }, valueRange = 4f..60f)
            Field("О вас и ваших пожеланиях", settings.about, lines = 3) { settings.about = it }

            Title("Голос")
            var voice by remember { mutableIntStateOf(settings.voice) }
            Row(Modifier.horizontalScroll(rememberScrollState()), Arrangement.spacedBy(8.dp)) {
                NativeTts.VOICES.forEachIndexed { i, v -> FilterChip(voice == i, { voice = i; settings.voice = i }, { Text(v.second) }) }
            }
            var speed by remember { mutableIntStateOf(settings.speedPercent) }
            Text("Скорость речи: $speed %")
            Slider(speed.toFloat(), { speed = (it / 5).roundToInt() * 5; settings.speedPercent = speed }, valueRange = 70f..160f)
        }
    }
}

@Composable
private fun ProviderFields(settings: Settings) {
    var model by remember { mutableStateOf(settings.model) }
    var models by remember { mutableStateOf<List<String>>(emptyList()) }
    var open by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()
    Field("Ключ API", settings.key, secret = true) { settings.key = it }
    Field("Адрес сервера", settings.url) { settings.url = it }
    OutlinedTextField(model, { model = it; settings.model = it }, Modifier.fillMaxWidth(), label = { Text("Модель") }, singleLine = true)
    OutlinedButton({
        result = "Проверяю…"
        scope.launch {
            result = try {
                models = LlmClient(settings.url, settings.key, settings.model).models()
                open = models.isNotEmpty()
                "Ключ работает, моделей: ${models.size}"
            } catch (e: IOException) { e.message ?: "Нет связи" } catch (e: JSONException) { "Сервер ответил непонятно" }
        }
    }) { Text("Проверить ключ и выбрать модель") }
    DropdownMenu(open, { open = false }) {
        for (m in models) DropdownMenuItem({ Text(m) }, { model = m; settings.model = m; open = false })
    }
    if (result.isNotEmpty()) Text(result, style = MaterialTheme.typography.bodySmall)
}

@Composable private fun Title(text: String) = Text(text, Modifier.padding(top = 12.dp), style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)

@Composable
private fun Toggle(text: String, initial: Boolean, onChange: (Boolean) -> Unit) {
    var on by remember { mutableStateOf(initial) }
    Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
        Text(text, Modifier.weight(1f).padding(end = 12.dp))
        Switch(on, { on = it; onChange(it) })
    }
}

@Composable
private fun Field(label: String, initial: String, secret: Boolean = false, lines: Int = 1, onChange: (String) -> Unit) {
    var value by remember { mutableStateOf(initial) }
    OutlinedTextField(value, { value = it; onChange(it) }, Modifier.fillMaxWidth(), label = { Text(label) }, singleLine = lines == 1, minLines = lines,
        visualTransformation = if (secret) PasswordVisualTransformation() else VisualTransformation.None)
}
