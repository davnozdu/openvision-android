package com.davnozdu.openvision.ui

import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.davnozdu.openvision.AssistantState
import com.davnozdu.openvision.Note
import com.davnozdu.openvision.Notes
import com.davnozdu.openvision.Stage
import kotlinx.coroutines.launch

@Composable
fun NotesScreen(state: AssistantState, onMeeting: () -> Unit, onSound: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val all by Notes.items.collectAsStateWithLifecycle()
    var opened by rememberSaveable { mutableStateOf<Long?>(null) }
    LaunchedEffect(Unit) { Notes.fresh(context) }
    val list = (all ?: return).filter { !it.kept }
    val current = list.firstOrNull { it.at == opened }
    BackHandler(current != null) { opened = null }
    if (current != null) Opened(current, { opened = null }) { scope.launch { Notes.delete(context, current.at) }; opened = null }
    else Column(Modifier.fillMaxSize().padding(horizontal = 20.dp), Arrangement.spacedBy(10.dp)) {
        Heading("Заметки")
        Button(onMeeting, Modifier.fillMaxWidth(), enabled = state.stage != Stage.OFF && state.stage != Stage.LOADING) { Text(if (state.meeting) "Закончить конспект" else "Начать конспект встречи") }
        OutlinedButton(onSound, Modifier.fillMaxWidth(), enabled = state.stage != Stage.OFF && state.stage != Stage.LOADING) { Text(if (state.dictating > 0) "Остановить диктофон" else "Записать звук") }
        if (state.stage == Stage.OFF) Text("Чтобы вести конспект или записать звук, включите помощника на вкладке «Голос».", color = Palette.Muted, style = MaterialTheme.typography.bodySmall)
        if (list.isEmpty()) Box(Modifier.fillMaxSize(), Alignment.Center) {
            Text("Скажите «Запиши: …» или «Начни конспект». «Диктофон» записывает звук без ограничения времени, файлы лежат в папке Recordings/Очки. Заметки хранятся на телефоне, для сводки текст встречи уходит в ИИ.", Modifier.padding(32.dp), Palette.Muted, textAlign = TextAlign.Center)
        } else LazyColumn(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(list, { it.at }) { n ->
                Surface(Modifier.fillMaxWidth().clickable { opened = n.at }, RoundedCornerShape(18.dp), Palette.Card) {
                    Column(Modifier.padding(16.dp), Arrangement.spacedBy(4.dp)) {
                        Text(n.title, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Text(moment(n.at), color = Palette.Muted, style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }
    }
}

@Composable
private fun Opened(n: Note, onBack: () -> Unit, onDelete: () -> Unit) = Column(Modifier.fillMaxSize().padding(horizontal = 12.dp)) {
    val context = LocalContext.current
    Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        IconButton(onBack) { Icon(Icons.Back, "Назад") }
        Text(moment(n.at), Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
        IconButton({
            val text = listOf(n.title, n.text, n.transcript).filter { it.isNotBlank() }.joinToString("\n\n")
            context.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text), null))
        }) { Icon(Icons.Share, "Поделиться", tint = Palette.Accent) }
        IconButton(onDelete) { Icon(Icons.Delete, "Удалить заметку", tint = Palette.Muted) }
    }
    SelectionContainer {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 8.dp).padding(bottom = 24.dp), Arrangement.spacedBy(12.dp)) {
            Text(n.title, style = MaterialTheme.typography.titleLarge)
            if (n.text.isNotBlank()) Text(n.text)
            if (n.transcript.isNotBlank()) {
                Text("Что говорили", color = Palette.Muted, style = MaterialTheme.typography.labelLarge)
                Text(n.transcript, color = Palette.Muted)
            }
        }
    }
}
