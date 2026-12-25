package com.davnozdu.openvision.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.activity.compose.BackHandler
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.davnozdu.openvision.Conversation
import com.davnozdu.openvision.History
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val RU = Locale.forLanguageTag("ru")
fun moment(at: Long) = SimpleDateFormat("d MMMM, HH:mm", RU).format(Date(at))

@Composable
fun HistoryScreen() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val all by History.items.collectAsStateWithLifecycle()
    var opened by rememberSaveable { mutableStateOf<Long?>(null) }
    LaunchedEffect(Unit) { History.load(context) }
    val list = all ?: return
    val current = list.firstOrNull { it.startedAt == opened }
    BackHandler(current != null) { opened = null }
    if (current != null) Opened(current, { opened = null }) { scope.launch { History.delete(context, current.startedAt) }; opened = null }
    else Column(Modifier.fillMaxSize().padding(horizontal = 20.dp)) {
        Heading("История")
        if (list.isEmpty()) Box(Modifier.fillMaxSize(), Alignment.Center) {
            Text("Здесь появятся ваши разговоры. Они хранятся только на этом телефоне.", Modifier.padding(32.dp), Palette.Muted, textAlign = TextAlign.Center)
        } else LazyColumn(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(list, { it.startedAt }) { c ->
                Surface(Modifier.fillMaxWidth().clickable { opened = c.startedAt }, RoundedCornerShape(18.dp), Palette.Card) {
                    Column(Modifier.padding(16.dp), Arrangement.spacedBy(4.dp)) {
                        Text((c.lines.firstOrNull { it.fromUser } ?: c.lines.first()).text, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Text(moment(c.startedAt), color = Palette.Muted, style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
            item { TextButton({ scope.launch { History.edit(context) { emptyList() } } }, Modifier.padding(vertical = 8.dp)) { Text("Удалить все разговоры", color = Palette.Record) } }
        }
    }
}

@Composable
private fun Opened(c: Conversation, onBack: () -> Unit, onDelete: () -> Unit) = Column(Modifier.fillMaxSize().padding(horizontal = 12.dp)) {
    Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        IconButton(onBack) { Icon(Icons.Back, "Назад") }
        Text(moment(c.startedAt), Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
        IconButton(onDelete) { Icon(Icons.Delete, "Удалить разговор", tint = Palette.Muted) }
    }
    SelectionContainer {
        LazyColumn(Modifier.fillMaxSize().padding(horizontal = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(c.lines) { line ->
                Box(Modifier.fillMaxWidth(), if (line.fromUser) Alignment.CenterEnd else Alignment.CenterStart) {
                    Surface(Modifier.widthIn(max = 320.dp), RoundedCornerShape(18.dp), if (line.fromUser) MaterialTheme.colorScheme.primaryContainer else Palette.Card) {
                        Text(line.text, Modifier.padding(14.dp, 10.dp))
                    }
                }
            }
        }
    }
}
