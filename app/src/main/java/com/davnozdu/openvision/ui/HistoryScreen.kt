package com.davnozdu.openvision.ui

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.Size
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.rememberTransformableState
import androidx.compose.foundation.gestures.transformable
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
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.activity.compose.BackHandler
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.davnozdu.openvision.Conversation
import com.davnozdu.openvision.History
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException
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
            Text("Здесь появятся ваши разговоры. Они хранятся только на этом телефоне. Сколько хранить, выбирается в настройках.", Modifier.padding(32.dp), Palette.Muted, textAlign = TextAlign.Center)
        } else LazyColumn(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(list, { it.startedAt }) { c ->
                Surface(Modifier.fillMaxWidth().clickable { opened = c.startedAt }, RoundedCornerShape(18.dp), Palette.Card) {
                    Column(Modifier.padding(16.dp), Arrangement.spacedBy(4.dp)) {
                        Text((c.lines.firstOrNull { it.fromUser } ?: c.lines.firstOrNull())?.text.orEmpty(), maxLines = 2, overflow = TextOverflow.Ellipsis)
                        val media = c.lines.sumOf { it.media.size }
                        Text(moment(c.startedAt) + if (media > 0) " · снимков и видео: $media" else "", color = Palette.Muted, style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
            item { TextButton({ scope.launch { History.clear(context) } }, Modifier.padding(vertical = 8.dp)) { Text("Удалить все разговоры", color = Palette.Record) } }
        }
    }
}

@Composable
private fun Opened(c: Conversation, onBack: () -> Unit, onDelete: () -> Unit) = Column(Modifier.fillMaxSize().padding(horizontal = 12.dp)) {
    var shown by remember { mutableStateOf<ImageBitmap?>(null) }
    shown?.let { FullScreen(it) { shown = null } }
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
                        Column {
                            for (media in line.media) Media(media) { shown = it }
                            if (line.text.isNotBlank()) Text(linked(line.text.trim()), Modifier.padding(14.dp, 10.dp))
                        }
                    }
                }
            }
        }
    }
}

private class Seen(val image: ImageBitmap?)

private fun load(context: Context, media: String): ImageBitmap? = try {
    if (media.startsWith("content:")) context.contentResolver.loadThumbnail(Uri.parse(media), Size(720, 720), null).asImageBitmap()
    else BitmapFactory.decodeFile(History.folder(context).resolve(media).path)?.asImageBitmap()
} catch (_: IOException) { null } catch (_: SecurityException) { null }

/** A picture opens here, a video in the phone's player. */
@Composable
private fun Media(media: String, onPicture: (ImageBitmap) -> Unit) {
    val context = LocalContext.current
    if ("/audio/" in media) {
        Text("▶  Запись звука", Modifier.clickable {
            try { context.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(Uri.parse(media), "audio/*").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)) } catch (_: ActivityNotFoundException) { }
        }.padding(14.dp, 10.dp), Palette.Accent)
        return
    }
    val video = media.startsWith("content:")
    val seen by produceState<Seen?>(null, media) { value = withContext(Dispatchers.IO) { Seen(load(context, media)) } }
    val image = seen?.image
    if (image == null) { if (seen != null) Text(if (video) "Видео удалено из галереи" else "Снимок не сохранился", Modifier.padding(14.dp, 10.dp), Palette.Muted); return }
    Box(Modifier.clickable {
        if (!video) onPicture(image)
        else try { context.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(Uri.parse(media), "video/*").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)) } catch (_: ActivityNotFoundException) { }
    }, Alignment.Center) {
        Image(image, if (video) "Видео" else "Снимок", Modifier.fillMaxWidth(), contentScale = ContentScale.FillWidth)
        if (video) Surface(shape = RoundedCornerShape(50), color = Color.Black.copy(alpha = 0.6f)) { Text("▶  Видео", Modifier.padding(16.dp, 8.dp), Color.White) }
    }
}

@Composable
private fun FullScreen(image: ImageBitmap, onClose: () -> Unit) = Dialog(onClose, DialogProperties(usePlatformDefaultWidth = false)) {
    var scale by remember { mutableFloatStateOf(1f) }
    var offset by remember { mutableStateOf(Offset.Zero) }
    val moving = rememberTransformableState { zoom, pan, _ ->
        scale = (scale * zoom).coerceIn(1f, 6f)
        offset = if (scale == 1f) Offset.Zero else offset + pan
    }
    Box(Modifier.fillMaxSize().background(Color.Black).pointerInput(Unit) { detectTapGestures { onClose() } }.transformable(moving), Alignment.Center) {
        Image(image, "Снимок", Modifier.fillMaxSize().graphicsLayer { scaleX = scale; scaleY = scale; translationX = offset.x; translationY = offset.y }, contentScale = ContentScale.Fit)
    }
}
