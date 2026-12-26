package com.davnozdu.openvision.ui

import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.davnozdu.openvision.Note
import com.davnozdu.openvision.Notes
import com.davnozdu.openvision.speech.NativeAsr
import com.davnozdu.openvision.text.Term
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException
import java.time.LocalDateTime
import java.time.ZoneId

/** What she was told to keep in mind: how it sounded, how it was understood, and for how long. */
@Composable
fun MemoryScreen() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val all by Notes.items.collectAsStateWithLifecycle()
    var opened by rememberSaveable { mutableStateOf<Long?>(null) }
    val sound = remember { Sound() }
    LaunchedEffect(Unit) { Notes.fresh(context) }
    DisposableEffect(Unit) { onDispose { sound.stop() } }
    val list = (all ?: return).filter { it.kept }
    Column(Modifier.fillMaxSize().padding(horizontal = 20.dp), Arrangement.spacedBy(10.dp)) {
        Heading("Память")
        if (list.isEmpty()) Box(Modifier.fillMaxSize(), Alignment.Center) {
            Text("Скажите «Запомни, что машина на третьем этаже» или «Запиши в память» и после сигнала диктуйте. Сохранятся и звук, и текст.\n\nСрок можно назвать сразу: «до вечера», «на неделю», «навсегда». Потом спросите: «Где моя машина?»",
                color = Palette.Muted, textAlign = TextAlign.Center)
        } else LazyColumn(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(list, { it.at }) { n ->
                Surface(Modifier.fillMaxWidth().clickable { opened = if (opened == n.at) null else n.at }, RoundedCornerShape(18.dp), Palette.Card) {
                    Column(Modifier.padding(16.dp), Arrangement.spacedBy(6.dp)) {
                        if (opened != n.at) Text(n.text) else Opened(n, { scope.launch { sound.play(context, n) } }) { changed ->
                            scope.launch { if (changed == null) Notes.delete(context, n.at) else Notes.save(context, changed) }
                        }
                        Text(moment(n.at) + if (n.until == Note.FOREVER) " · всегда" else " · до " + moment(n.until), color = Palette.Muted, style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }
    }
}

@Composable
private fun Opened(n: Note, onPlay: () -> Unit, onChange: (Note?) -> Unit) {
    val context = LocalContext.current
    var text by remember(n.at) { mutableStateOf(n.text) }
    OutlinedTextField(text, { text = it }, Modifier.fillMaxWidth(), shape = RoundedCornerShape(14.dp))
    if (text != n.text && text.isNotBlank()) TextButton({ onChange(n.copy(text = text.trim(), title = text.trim().take(60))) }) { Text("Сохранить исправление") }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        if (Notes.sound(context, n.at).exists()) TextButton(onPlay, Modifier.weight(1f)) { Text("Прослушать") } else Box(Modifier.weight(1f))
        IconButton({ context.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, n.text), null)) }) { Icon(Icons.Share, "Поделиться", tint = Palette.Accent) }
        IconButton({ onChange(null) }) { Icon(Icons.Delete, "Забыть", tint = Palette.Muted) }
    }
    Text("Помнить ещё", color = Palette.Muted, style = MaterialTheme.typography.bodySmall)
    Row {
        for ((title, term) in listOf("День" to Term.DAY, "Неделю" to Term(days = 7), "Месяц" to Term.MONTH, "Всегда" to Term(forever = true)))
            TextButton({ onChange(n.copy(until = term.until(LocalDateTime.now())?.atZone(ZoneId.systemDefault())?.toInstant()?.toEpochMilli() ?: Note.FOREVER)) }) { Text(title) }
    }
}

private class Sound {
    private var track: AudioTrack? = null

    suspend fun play(context: Context, n: Note) {
        stop()
        val pcm = withContext(Dispatchers.IO) { try { Notes.sound(context, n.at).readBytes() } catch (_: IOException) { ByteArray(0) } }
        if (pcm.isEmpty()) return
        track = AudioTrack.Builder().setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
            .setAudioFormat(AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT).setSampleRate(NativeAsr.RATE).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
            .setBufferSizeInBytes(pcm.size).setTransferMode(AudioTrack.MODE_STATIC).build().apply { write(pcm, 0, pcm.size); play() }
    }

    fun stop() { track?.release(); track = null }
}
