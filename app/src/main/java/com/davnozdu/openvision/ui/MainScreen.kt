package com.davnozdu.openvision.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import com.davnozdu.openvision.AssistantState
import com.davnozdu.openvision.Line
import com.davnozdu.openvision.Stage

@Composable
fun MainScreen(state: AssistantState, onPower: () -> Unit, onTap: () -> Unit, onSettings: () -> Unit, onPicture: () -> Unit, onTranslate: () -> Unit, onRecord: () -> Unit, onViewfinder: () -> Unit) {
    val on = state.stage != Stage.OFF
    Surface(Modifier.fillMaxSize()) {
        Column(Modifier.safeDrawingPadding().padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                Text("Очки", style = MaterialTheme.typography.headlineMedium)
                TextButton(onSettings) { Text("Настройки") }
            }
            StatusCard(state, on, onTap)
            Conversation(state.lines, Modifier.weight(1f))
            if (on) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onPicture, Modifier.weight(1f)) { Text("Картинка") }
                OutlinedButton(onRecord, Modifier.weight(1f)) { Text(if (state.recording) "Стоп видео" else "Видео") }
                OutlinedButton(onTranslate, Modifier.weight(1f)) { Text(if (state.translating) "Стоп" else "Перевод") }
            }
            else OutlinedButton(onViewfinder, Modifier.fillMaxWidth()) { Text("Видоискатель для ChatGPT и Gemini") }
            Button(onPower, Modifier.fillMaxWidth().padding(bottom = 12.dp)) { Text(if (on) "Выключить помощника" else "Включить помощника") }
        }
    }
}

@Composable
private fun StatusCard(state: AssistantState, on: Boolean, onTap: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val active = state.stage in setOf(Stage.LISTENING, Stage.THINKING, Stage.SPEAKING)
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(if (active) colors.primaryContainer else colors.surfaceVariant)
            .clickable(enabled = on && state.stage != Stage.LOADING, onClickLabel = "Слушать или замолчать", onClick = onTap).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        val content = if (active) colors.onPrimaryContainer else colors.onSurfaceVariant
        Text(state.stage.title, color = content, style = MaterialTheme.typography.titleLarge)
        val hint = when {
            state.live.isNotEmpty() -> state.live
            state.stage == Stage.WAITING -> "Скажите «Окей, очки» или нажмите сюда"
            state.stage == Stage.THINKING || state.stage == Stage.SPEAKING -> "Скажите «стоп» или нажмите, чтобы прервать"
            else -> ""
        }
        if (hint.isNotEmpty()) Text(hint, color = content)
        if (state.microphone.isNotEmpty()) Text("Микрофон: ${state.microphone}" + (if (state.cameraOn) " · камера включена" else "") + (if (state.recording) " · идёт запись" else "",
            color = content, style = MaterialTheme.typography.bodySmall)
        if (state.error.isNotEmpty()) Text(state.error, color = if (active) content else colors.error)
    }
}

@Composable
private fun Conversation(lines: List<Line>, modifier: Modifier) {
    val list = rememberLazyListState()
    LaunchedEffect(lines.size, lines.lastOrNull()?.text?.length) { if (lines.isNotEmpty()) list.scrollToItem(lines.lastIndex, Int.MAX_VALUE) }
    if (lines.isEmpty()) {
        Column(modifier.fillMaxWidth(), Arrangement.spacedBy(6.dp, Alignment.CenterVertically)) {
            for (example in listOf("«Окей, очки, что передо мной?»", "«Переведи эту вывеску»", "«Сфотографируй на память»", "«Начни запись»", "«Включи камеру»", "«Включи переводчик»", "«Новый разговор»"))
                Text(example, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        return
    }
    LazyColumn(modifier.fillMaxWidth(), list, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        items(lines) { line ->
            Box(Modifier.fillMaxWidth(), if (line.fromUser) Alignment.CenterEnd else Alignment.CenterStart) {
                Surface(Modifier.widthIn(max = 320.dp), RoundedCornerShape(16.dp),
                    if (line.fromUser) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant) {
                    Text(line.text, Modifier.padding(14.dp, 10.dp))
                }
            }
        }
    }
}
