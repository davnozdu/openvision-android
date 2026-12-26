package com.davnozdu.openvision.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.davnozdu.openvision.AssistantState
import com.davnozdu.openvision.Settings
import com.davnozdu.openvision.Stage
import com.davnozdu.openvision.text.Keyword
import kotlinx.coroutines.delay

@Composable
fun VoiceScreen(state: AssistantState, glasses: GlassesStatus, actions: Actions, openSettings: (Page) -> Unit) {
    val context = LocalContext.current
    val settings = remember { Settings(context) }
    val on = state.stage != Stage.OFF
    Column(Modifier.fillMaxSize().padding(horizontal = 20.dp, vertical = 12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
            val ready = settings.ready
            Pill({ openSettings(Page.AI) }) {
                Box(Modifier.size(8.dp).background(if (!ready) Palette.Warn else if (on) Palette.Accent else Palette.Muted, CircleShape))
                Text(if (ready) settings.provider.title else "Укажите ключ ИИ", style = MaterialTheme.typography.labelLarge)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (on) Pill(actions.power) { Icon(Icons.Power, "Выключить помощника", Modifier.size(20.dp), Palette.Muted) }
                Pill({ openSettings(Page.GLASSES) }) {
                    Icon(Icons.Glasses, glasses.text, Modifier.size(22.dp), if (glasses.ready) Palette.Accent else Palette.Muted)
                    if (state.recording || state.cameraOn) Box(Modifier.size(8.dp).background(Palette.Record, CircleShape))
                }
            }
        }
        Spacer(Modifier.weight(.6f))
        Text(title(state), color = Palette.Heading, style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center)
        val warn = state.error.isNotEmpty()
        Text(hint(state, settings), Modifier.padding(top = 6.dp).heightIn(min = 44.dp), if (warn) Palette.Warn else Palette.Muted, textAlign = TextAlign.Center, maxLines = 3, overflow = TextOverflow.Ellipsis)
        Orb(state.stage, Modifier.weight(3f, fill = false).widthForOrb().clickable(remember { MutableInteractionSource() }, null, state.stage != Stage.LOADING,
            if (on) "Слушать или замолчать" else "Включить помощника", Role.Button) { if (on) actions.tap() else actions.power() })
        Spacer(Modifier.weight(.3f))
        if (state.lines.isNotEmpty()) LastWords(state)
        Spacer(Modifier.weight(.3f))
        if (on) Row(Modifier.fillMaxWidth(), Arrangement.SpaceEvenly) {
            val part = Modifier.weight(1f)
            Round(Icons.Camera, "Камера", state.cameraOn, actions.camera, part)
            Round(Icons.Video, "Запись", state.recording, actions.record, part, Palette.Record)
            if (settings.liveReady || state.onAir.isNotEmpty()) {
                // A stray touch must not show the whole world what is in front of the owner.
                var sure by remember { mutableStateOf(false) }
                LaunchedEffect(sure) { if (sure) { delay(3000); sure = false } }
                val live = state.onAir.isNotEmpty()
                Round(Icons.OnAir, if (live) "В эфире" else if (sure) "Начать?" else "Эфир", live || sure, { if (live || sure) { sure = false; actions.onAir() } else sure = true }, part, Palette.Record)
            }
            Round(Icons.Translate, "Перевод", state.translating, actions.translate, part)
            Round(Icons.Picture, "Картинка", false, actions.picture, part)
        } else Pill(actions.viewfinder) {
            Icon(Icons.Viewfinder, null, Modifier.size(20.dp), Palette.Accent)
            Text("Видоискатель для ChatGPT и Gemini", style = MaterialTheme.typography.labelLarge)
        }
    }
}

private fun Modifier.widthForOrb() = fillMaxWidth(.86f).aspectRatio(1f)

private fun title(state: AssistantState) = when {
    state.stage == Stage.OFF -> "Что показать?"
    state.dictating > 0 -> "Записываю звук"
    state.meeting -> "Веду конспект"
    state.translating && state.stage == Stage.LISTENING -> "Перевожу"
    state.stage == Stage.WAITING -> "Я рядом"
    else -> state.stage.title
}

private fun hint(state: AssistantState, settings: Settings): String {
    val call = settings.wakePhrases.substringBefore(',').trim().replaceFirstChar { it.uppercaseChar() }
    return when {
        state.error.isNotEmpty() -> state.error
        state.dictating > 0 -> "Чтобы закончить, скажите «${settings.keywords(Keyword.SOUND_END).substringBefore(',').trim().ifEmpty { Keyword.SOUND_END.usual.substringBefore(',') }}» или коснитесь очков"
        state.live.isNotEmpty() -> state.live
        state.onAir.isNotEmpty() -> state.onAir
        state.meeting -> "Скажите «Закончи конспект», когда закончите"
        state.stage == Stage.OFF -> "Нажмите на сферу, чтобы включить помощника"
        state.stage == Stage.WAITING -> if (settings.alwaysListen) "Скажите «$call» или нажмите на сферу" else "Нажмите на очки или на сферу и спрашивайте"
        state.stage == Stage.THINKING || state.stage == Stage.SPEAKING -> "Скажите «стоп» или нажмите, чтобы прервать"
        state.microphone.isNotEmpty() -> "Микрофон: ${state.microphone}"
        else -> ""
    }
}

/** The last question and answer; the whole conversation is in «История». */
@Composable
private fun LastWords(state: AssistantState) {
    val scroll = rememberScrollState()
    LaunchedEffect(state.lines.lastOrNull()) { scroll.animateScrollTo(scroll.maxValue) }
    Column(Modifier.fillMaxWidth().heightIn(max = 150.dp).clip(RoundedCornerShape(20.dp)).background(Palette.Card).border(1.dp, Palette.Line, RoundedCornerShape(20.dp))
        .verticalScroll(scroll).padding(16.dp), Arrangement.spacedBy(6.dp)) {
        for (line in state.lines.takeLast(2)) Text(linked(line.text), color = if (line.fromUser) Palette.Muted else Color.White)
    }
}

@Composable
private fun Pill(onClick: () -> Unit, content: @Composable () -> Unit) = Row(
    Modifier.clip(CircleShape).background(Palette.Card).border(1.dp, Palette.Line, CircleShape).clickable(role = Role.Button, onClick = onClick)
        .heightIn(min = 44.dp).padding(horizontal = 14.dp),
    Arrangement.spacedBy(8.dp), Alignment.CenterVertically) { content() }

@Composable
private fun Round(icon: ImageVector, title: String, active: Boolean, onClick: () -> Unit, modifier: Modifier, color: Color = Palette.Accent) = Column(
    modifier.clip(RoundedCornerShape(16.dp)).clickable(role = Role.Switch, onClick = onClick).padding(vertical = 6.dp),
    Arrangement.spacedBy(6.dp), Alignment.CenterHorizontally) {
    Box(Modifier.size(52.dp).background(if (active) color else Palette.Card, CircleShape).border(1.dp, if (active) color else Palette.Line, CircleShape), Alignment.Center) {
        Icon(icon, null, tint = if (active) Palette.Back else Palette.Accent)
    }
    Text(title, style = MaterialTheme.typography.labelMedium, color = if (active) color else Palette.Muted)
}
