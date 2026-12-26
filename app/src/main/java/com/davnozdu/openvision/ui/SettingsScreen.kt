package com.davnozdu.openvision.ui

import kotlinx.coroutines.Job
import android.content.ActivityNotFoundException
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import android.content.Intent
import android.net.Uri
import com.davnozdu.openvision.Backup
import com.davnozdu.openvision.Assistant
import com.davnozdu.openvision.BuildConfig
import com.davnozdu.openvision.AssistantService
import com.davnozdu.openvision.Callee
import com.davnozdu.openvision.GestureService
import com.davnozdu.openvision.Headphones
import com.davnozdu.openvision.History
import com.davnozdu.openvision.Lessons
import com.davnozdu.openvision.Settings
import com.davnozdu.openvision.SignInService
import com.davnozdu.openvision.SmartHome
import com.davnozdu.openvision.SoundService
import com.davnozdu.openvision.Things
import com.davnozdu.openvision.Updates
import com.davnozdu.openvision.llm.ChatGptPlan
import com.davnozdu.openvision.llm.CommandModel
import com.davnozdu.openvision.text.HomePhrase
import com.davnozdu.openvision.text.Keyword
import com.davnozdu.openvision.text.Learned
import com.davnozdu.openvision.text.Lesson
import com.davnozdu.openvision.text.ModelAnswer
import com.davnozdu.openvision.text.Wording
import com.davnozdu.openvision.speech.NativeTts
import com.davnozdu.openvision.tools.Access
import java.io.IOException
import kotlin.math.roundToInt
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import org.json.JSONException

enum class Page(val title: String) { ROOT("Настройки"), AI("Искусственный интеллект"), GLASSES("Очки"), LIVE("Прямой эфир"), HOME("Умный дом"), TALK("Разговор"), SOUND("Музыка и передачи"), GESTURES("Вызов касанием"), VOICE("Голос помощника"), SEARCH("Поиск в интернете"), PHONE("Доступ к телефону"), COMMANDS("Быстрые команды"), HISTORY("История разговоров"), ABOUT_ME("О вас"), BACKUP("Резервная копия") }

@Composable
fun SettingsScreen(page: Page, open: (Page) -> Unit, glasses: GlassesStatus, actions: Actions) {
    val context = LocalContext.current
    val settings = remember { Settings(context) }
    key(page) {
        Column(Modifier.fillMaxSize().imePadding().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).padding(bottom = 24.dp), Arrangement.spacedBy(10.dp)) {
            if (page == Page.ROOT) Heading(page.title) else Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton({ open(Page.ROOT) }, Modifier.offset(x = (-12).dp)) { Icon(Icons.Back, "Назад") }
                Text(page.title, style = MaterialTheme.typography.titleLarge)
            }
            when (page) {
                Page.ROOT -> Root(settings, glasses, open, actions)
                Page.AI -> Ai(settings)
                Page.GLASSES -> Glasses(settings, glasses, actions)
                Page.LIVE -> Live(settings)
                Page.HOME -> Home(settings)
                Page.TALK -> Talk(settings)
                Page.SOUND -> Sound(settings)
                Page.GESTURES -> Gestures(settings)
                Page.VOICE -> Voice(settings)
                Page.PHONE -> PhoneAccess(settings)
                Page.COMMANDS -> QuickCommands(settings)
                Page.HISTORY -> KeepTalks(settings)
                Page.SEARCH -> {
                    if (settings.providerId == "chatgpt") Note("Сейчас отвечает ChatGPT по подписке: он ищет в интернете сам, ключ не нужен. Ключ пригодится для других ИИ.")
                    Note("Если вписан ключ Gemini, помощник ищет через Google этим же ключом: у Google есть бесплатные запросы на каждый день. Источники видны в разговоре на экране.")
                    Note("Вместо Google можно вписать ключ Exa (exa.ai) или Tavily (tavily.com), тогда поиск пойдёт через них. Совсем без ключей помощник находит только справочные факты.")
                    Field("Ключ Exa или Tavily", settings.searchKey, secret = true) { settings.searchKey = it }
                }
                Page.BACKUP -> Copies(settings)
                Page.ABOUT_ME -> {
                    Note("Что помощнику стоит знать: город, языки, аллергии, как к вам обращаться. Отправляется вместе с каждым вопросом.")
                    Field("О вас и ваших пожеланиях", settings.about, lines = 6) { settings.about = it }
                }
            }
            if (page != Page.ROOT && page != Page.SOUND && page != Page.GESTURES && page != Page.COMMANDS && page != Page.LIVE && page != Page.HOME && page != Page.BACKUP) Note("Изменения подействуют при следующем включении помощника.")
        }
    }
}

@Composable
private fun Root(settings: Settings, glasses: GlassesStatus, open: (Page) -> Unit, actions: Actions) {
    val ready = settings.ready
    Title("ИИ")
    Card {
        Item(Icons.Chip, "Искусственный интеллект", if (ready) settings.provider.title else "Нет ключа", !ready) { open(Page.AI) }
        Divider()
        Item(Icons.Search, "Поиск в интернете", if (settings.providerId == "chatgpt") "Ищет ChatGPT" else if (settings.searchKey.isEmpty()) (if (settings.googleKey.isNotBlank()) "Google по ключу Gemini" else "Только справка") else if (settings.searchKey.startsWith("tvly-")) "Tavily" else "Exa") { open(Page.SEARCH) }
        Divider()
        Item(Icons.Note, "Доступ к телефону", Access.entries.count(settings::allows).let { if (it == 0) "Выключен" else "$it из ${Access.entries.size}" }) { open(Page.PHONE) }
        Divider()
        Item(Icons.Chip, "Быстрые команды", if (!CommandModel.file(LocalContext.current).exists()) "Без модели" else if (settings.ownModel) "Своя модель" else "Модель выключена") { open(Page.COMMANDS) }
        Divider()
        Item(Icons.History, "История разговоров", if (settings.keepTalks == 0) "Не хранится" else "Последние ${settings.keepTalks}") { open(Page.HISTORY) }
        Divider()
        Item(Icons.Person, "О вас", if (settings.about.isBlank()) "" else "Заполнено") { open(Page.ABOUT_ME) }
    }
    Title("Устройства")
    Card {
        Item(Icons.Glasses, "Очки", if (glasses.ready) "Подключены" else "Не подключены", !glasses.ready) { open(Page.GLASSES) }
        Divider()
        Item(Icons.OnAir, "Прямой эфир", if (settings.liveReady) Settings.LIVE.first { it.id == settings.liveService }.title else "Нет ключа") { open(Page.LIVE) }
        Divider()
        Item(Icons.Viewfinder, "Видоискатель", "ChatGPT, Gemini", onClick = actions.viewfinder)
    }
    Title("Речь")
    Card {
        Item(Icons.Mic, "Разговор", if (settings.wakeRequired) settings.wakePhrases.substringBefore(',').trim().replaceFirstChar { it.uppercaseChar() } else "Без обращения") { open(Page.TALK) }
        Divider()
        Item(Icons.Speaker, "Голос помощника", NativeTts.VOICES.getOrNull(settings.voice)?.second.orEmpty()) { open(Page.VOICE) }
    }
    Title("Управление и звук")
    Card { Item(Icons.Glasses, "Вызов касанием", if (settings.headphones.isEmpty()) "Очки" else "Очки и наушники") { open(Page.GESTURES) } }
    Card { Item(Icons.Home, "Умный дом", if (!settings.homeReady) "Не подключён" else if (settings.homeReadAt > 0) "Подключён" else "Не проверен") { open(Page.HOME) } }
    Card { Item(Icons.Speaker, "Музыка и передачи", SoundService.mode(settings).title) { open(Page.SOUND) } }
    Title("О приложении")
    Card { Item(Icons.Memory, "Резервная копия", if (settings.backupUri.isEmpty()) "Выключена" else if (settings.backupError.isNotEmpty()) "Не сохраняется" else "Раз в день", settings.backupError.isNotEmpty()) { open(Page.BACKUP) } }
    Update(settings)
    Support()
    Note("Речь распознаётся и озвучивается на телефоне. В ИИ уходят текст вопроса и снимки.")
}

@Composable
private fun Support() {
    val context = LocalContext.current
    Title("Поддержать проект")
    Card {
        listOf("GitHub Sponsors" to "https://github.com/sponsors/davnozdu", "PayPal" to "https://paypal.me/davnozdu", "ЮMoney" to "https://yoomoney.ru/to/41001241988579").forEachIndexed { i, (name, url) ->
            if (i > 0) Divider()
            Item(Icons.Heart, name, "") {
                try { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) } catch (_: ActivityNotFoundException) { }
            }
        }
    }
    Note("«Рая» бесплатна и останется открытой. Поддержка по желанию.")
}

@Composable
private fun Update(settings: Settings) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val state by Updates.state.collectAsState()
    var build by remember { mutableStateOf<Updates.Build?>(null) }
    var job by remember { mutableStateOf<Job?>(null) }
    Card {
        Item(Icons.Info, "Версия", BuildConfig.VERSION_NAME, onClick = null)
        Divider()
        Toggle("Обновлять автоматически", settings.autoUpdate) { settings.autoUpdate = it; Updates.schedule(context) }
        Divider()
        Item(Icons.Info, if (build == null) "Проверить обновление" else "Установить обновление", state) {
            if (job?.isActive != true) job = scope.launch {
                val found = build
                when {
                    found == null -> build = Updates.check()
                    context.packageManager.canRequestPackageInstalls() -> { Updates.install(context.applicationContext, found); build = null }
                    // Android asks once for the right to install.
                    else -> context.startActivity(Intent(android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + context.packageName)))
                }
            }
        }
    }
    Note("Новая сборка ставится сама раз в сутки: на зарядке, по Wi-Fi и когда очки не подключены. Первую установку Android попросит подтвердить.")
}

@Composable
private fun Live(settings: Settings) {
    var service by remember { mutableStateOf(settings.liveService) }
    Card {
        Settings.LIVE.forEachIndexed { i, s ->
            if (i > 0) Divider()
            Row(Modifier.fillMaxWidth().selectable(service == s.id, role = Role.RadioButton) { settings.liveService = s.id; service = s.id }.heightIn(min = 60.dp).padding(horizontal = 16.dp),
                Arrangement.SpaceBetween, Alignment.CenterVertically) {
                Text(s.title)
                if (service == s.id) Icon(Icons.Check, null, tint = Palette.Accent)
            }
        }
    }
    key(service) {
        if (service == "own") Field("Адрес, например rtmp://сервер/live", settings.liveAddress) { settings.liveAddress = it.trim() }
        Field("Ключ трансляции", settings.liveKey, secret = true) { settings.liveKey = it }
    }
    Note(when (service) {
        "youtube" -> "Ключ: YouTube Studio → Создать → Начать трансляцию. Там же выбирается, кто её увидит. Первое включение трансляций YouTube может разрешить только через сутки."
        "twitch" -> "Ключ: Twitch → Панель управления автора → Настройки → Трансляция. Эфир сразу виден всем."
        else -> "Подойдёт любой сервер RTMP или RTMPS. Без RTMPS видео и ключ идут по сети открыто."
    })
    Card {
        Toggle("Сохранять эфир в галерею", settings.liveKeep) { settings.liveKeep = it }
        Divider()
        Toggle("Отправлять HEVC без перекодирования", settings.liveHevc) { settings.liveHevc = it }
    }
    Note("HEVC: картинка лучше при том же потоке, и телефон меньше греется. YouTube его принимает, Twitch и многие серверы нет: для них оставьте выключенным.")
    Note("Скажите «Начни эфир» и «Закончи эфир» или дважды нажмите кнопку «Эфир» на главном экране. «Рая» скажет «Вы в эфире», когда сервер примет видео. Всё, что видят и слышат очки, уходит зрителям, и её голос тоже может быть слышен. Размер картинки такой же, как у записи: Очки → «Чёткое видео».")
}

/** Home Assistant. */
@Composable
private fun Home(settings: Settings) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var address by remember { mutableStateOf(settings.homeAddress) }
    var result by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    val things by Things.items.collectAsState()
    LaunchedEffect(Unit) { try { Things.load(context) } catch (e: IOException) { result = "Список устройств не прочитался" } }
    Field("Адрес Home Assistant", address) { address = it; settings.homeAddress = it.trim(); settings.homeBare = false; settings.homeReadAt = 0 }
    Field("Ключ доступа", settings.homeToken, secret = true) { settings.homeToken = it }
    Note("Ключ: Home Assistant → ваш профиль → Безопасность → Долгосрочные токены доступа → Создать токен. На телефоне он хранится зашифрованным.")
    val bare = SmartHome.address(address).let { it.isNotEmpty() && SmartHome.bare(it) }
    if (bare) {
        key(address) { Card { Toggle("Разрешить без защиты", settings.homeBare) { settings.homeBare = it } } }
        Note("Этот адрес начинается с http, и ключ пойдёт через интернет открыто. Кто его перехватит, сможет управлять домом. Надёжнее настроить вход по https.")
    }
    Button({
        scope.launch {
            busy = true
            result = if (settings.homeUrl.isEmpty()) "Проверьте адрес" else if (settings.homeToken.isEmpty()) "Нужен ключ доступа" else if (!settings.homeReady) "Сначала разрешите вход без защиты или укажите адрес с https"
                else try { "Подключено, устройств и сценариев: ${SmartHome(context, settings).refresh()}" } catch (e: IOException) { e.message ?: "Умный дом не отвечает" }
            busy = false
        }
    }, Modifier.fillMaxWidth(), enabled = !busy) { Text("Проверить и обновить список") }
    if (result.isNotEmpty()) Text(result, Modifier.padding(horizontal = 4.dp))
    val agents = things.orEmpty().filter { it.id.startsWith(SmartHome.AGENT) }
    if (agents.isNotEmpty()) {
        Title("Ассистент на сервере")
        // The choice is made at the first reading of the list.
        var agent by remember(things) { mutableStateOf(settings.homeAgent) }
        Card {
            agents.forEachIndexed { i, a ->
                if (i > 0) Divider()
                Row(Modifier.fillMaxWidth().selectable(agent == a.id, role = Role.RadioButton) { settings.homeAgent = a.id; agent = a.id }.heightIn(min = 60.dp).padding(horizontal = 16.dp),
                    Arrangement.SpaceBetween, Alignment.CenterVertically) {
                    Text(a.name, Modifier.weight(1f))
                    if (agent == a.id) Icon(Icons.Check, null, tint = Palette.Accent)
                }
            }
        }
        Note("Ему «Рая» передаёт то, что не поняла сама: вопросы и сложные просьбы.")
    }
    Title("Проверка фразы")
    var phrase by remember { mutableStateOf("") }
    OutlinedTextField(phrase, { phrase = it }, Modifier.fillMaxWidth(), label = { Text("Например «выключи свет на кухне»") }, shape = RoundedCornerShape(16.dp), singleLine = true)
    if (phrase.isNotBlank()) Text(HomePhrase.parse(phrase, things.orEmpty())?.let { "Выполнит сразу: ${it.title}, ${it.service.substringAfter('/')}" } ?: "Спросит ассистента на сервере", Modifier.padding(horizontal = 4.dp))
    Note("Здесь ничего не включается, видно только, как «Рая» поняла фразу.")
    Note("Скажите «Дом, выключи свет на кухне» или «Дом, запусти» и название сценария. Простые просьбы «Рая» понимает сама и сразу отправляет серверу, остальное передаёт ассистенту на сервере. Про замки, двери, ворота, сигнализацию, газ и плиту она сначала переспросит. Слово «дом» меняется в «Быстрых командах».")
}

@Composable
private fun Copies(settings: Settings) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var folder by remember { mutableStateOf(settings.backupUri) }
    var busy by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf(settings.backupError) }
    var copies by remember { mutableStateOf(emptyList<Backup.Copy>()) }
    var keep by remember { mutableStateOf(settings.backupKeep) }
    // What the button wanted before there was a folder.
    var wanted by rememberSaveable { mutableStateOf("") }
    suspend fun look() { copies = try { Backup.copies(context) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { result = "Папка не открылась. Проверьте интернет или выберите её ещё раз."; emptyList() } }
    fun work(words: String, act: suspend () -> String) = scope.launch { busy = true; result = words; result = act(); if (settings.backupUri.isNotEmpty()) look(); busy = false }
    val choose = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        try {
            context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
            settings.backupUri = uri.toString(); folder = uri.toString()
            work("Смотрю папку…") {
                look()
                when {
                    wanted == "restore" -> Backup.restoreLast(context)
                    wanted == "save" || copies.isEmpty() -> Backup.save(context, true)
                    else -> "В папке уже есть копии. Нажмите «Восстановить копию» или «Сделать копию», после этого копии пойдут каждый день."
                }
            }
        } catch (_: SecurityException) { result = "Эту папку нельзя запомнить, выберите другую." }
    }
    val import = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> if (uri != null) work("Восстанавливаю…") { Backup.restore(context, uri) } }
    LaunchedEffect(Unit) { if (folder.isNotEmpty()) look() }
    Note("Раз в день «Рая» сама кладёт в папку новую копию, если что-то изменилось: память со звуком, заметки, разговоры со снимками, выученные фразы, напоминания и настройки. Создайте для неё папку на Google Диске, тогда копии переживут и поломку телефона. Записи диктофона, фото и видео из галереи в копию не входят.")
    if (folder.isNotEmpty()) Note(if (settings.backupAt > 0) "Последняя проверка: ${moment(settings.backupAt)}" else "Копии ещё не было")
    Button({ if (folder.isEmpty()) { wanted = "save"; choose.launch(null) } else work("Сохраняю…") { Backup.save(context, true) } }, Modifier.fillMaxWidth(), enabled = !busy) { Text("Сделать копию") }
    OutlinedButton({ if (folder.isEmpty()) { wanted = "restore"; choose.launch(null) } else work("Восстанавливаю последнюю…") { Backup.restoreLast(context) } }, Modifier.fillMaxWidth(), enabled = !busy) { Text("Восстановить копию") }
    OutlinedButton({ import.launch(arrayOf("*/*")) }, Modifier.fillMaxWidth(), enabled = !busy) { Text("Импортировать копию") }
    if (result.isNotEmpty()) Note(result)
    Note("«Восстановить» берёт из папки последнюю копию, «Импортировать» открывает файл, который вы укажете. То, что появилось после копии, останется.")
    if (copies.isNotEmpty()) {
        Title("Копии в папке")
        Card { copies.forEachIndexed { i, c -> if (i > 0) Divider(); Item(Icons.Memory, c.title.orEmpty(), "Восстановить", onClick = if (busy) null else ({ work("Восстанавливаю…") { Backup.restore(context, c.uri) } })) } }
    }
    Title("Сколько копий хранить")
    Row { for (n in listOf(3, 5, 10, 30)) TextButton({ settings.backupKeep = n; keep = n }) { Text(if (n == keep) "✓ $n" else "$n") } }
    Card { Toggle("Хранить ключи", settings.backupKeys) { settings.backupKeys = it } }
    Note("Ключи ИИ, поиска, эфира и умного дома и вход в ChatGPT лягут в файл открыто: их прочтёт любой, кто его откроет. Выключено: после восстановления ключи нужно ввести заново.")
    OutlinedButton({ wanted = ""; choose.launch(null) }, enabled = !busy) { Text(if (folder.isEmpty()) "Выбрать папку" else "Выбрать другую папку") }
    if (folder.isNotEmpty()) TextButton({
        try { context.contentResolver.releasePersistableUriPermission(android.net.Uri.parse(folder), Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION) } catch (_: SecurityException) { }
        settings.backupUri = ""; folder = ""; copies = emptyList(); result = "Выключено. Сделанные копии остались в папке."; Backup.schedule(context)
    }, enabled = !busy) { Text("Больше не сохранять") }
}

@Composable
private fun Ai(settings: Settings) {
    var provider by remember { mutableStateOf(settings.providerId) }
    Card {
        Settings.PROVIDERS.forEachIndexed { i, p ->
            if (i > 0) Divider()
            Row(Modifier.fillMaxWidth().selectable(provider == p.id, role = Role.RadioButton) { settings.providerId = p.id; provider = p.id }.heightIn(min = 60.dp).padding(horizontal = 16.dp, vertical = 10.dp),
                Arrangement.SpaceBetween, Alignment.CenterVertically) {
                Column {
                    Text(p.title)
                    Text(p.note, color = Palette.Muted, style = MaterialTheme.typography.bodySmall)
                }
                if (provider == p.id) Icon(Icons.Check, null, tint = Palette.Accent)
            }
        }
    }
    Card { Toggle("Подбирать модель под вопрос", settings.byWeight) { settings.byWeight = it } }
    Note("Простой вопрос сразу идёт быстрой модели, сложный: умной, она размышляет и ищет в нескольких источниках. Быстрая сама передаст вопрос умной, если не справляется. Сложное сначала получает ChatGPT по подписке, если он выбран или включён в запасных: он уже оплачен. Выключено: на всё отвечает выбранная модель.")
    key(provider) { if (provider == "chatgpt") PlanFields(settings) else ProviderFields(settings) }
    key(provider) { Spares(settings) }
}

/** Who answers when the chosen one refuses. Turned off and on again, one goes to the end of the row. */
@Composable
private fun Spares(settings: Settings) {
    val others = remember { Settings.PROVIDERS.filter { it.id != settings.providerId && settings.answers(it.id) } }
    var spares by remember { mutableStateOf(settings.spares) }
    Title("Запасные")
    settings.health.rest(settings.providerId)?.let { if (spares.isNotEmpty()) Note("${settings.provider.title} сейчас не отвечает: ${it.why}. Пока отвечает запасной.") }
    if (others.isEmpty()) { Note("Здесь появятся другие ИИ, для которых вы ввели ключ. Если выбранный откажет, сразу ответит следующий."); return }
    Card {
        others.sortedBy { spares.indexOf(it.id).let { n -> if (n < 0) others.size else n } }.forEachIndexed { i, p ->
            if (i > 0) Divider()
            val place = spares.indexOf(p.id)
            key(p.id) { Toggle(if (place < 0) p.title else "${place + 1}. ${p.title}", place >= 0) { on -> spares = if (on) spares + p.id else spares - p.id; settings.spares = spares } }
        }
    }
    Note("Если выбранный ИИ отказал или молчит, сразу ответит следующий по номеру, без сообщений вслух. «Рая» это запомнит и вернётся к первому, когда он снова заработает. Чтобы поменять порядок, выключите и включите ИИ: он встанет в конец. Вопрос и снимок при этом уходят запасному.")
}

@Composable
private fun Glasses(settings: Settings, glasses: GlassesStatus, actions: Actions) {
    Card {
        Column(Modifier.fillMaxWidth().padding(20.dp), Arrangement.spacedBy(14.dp), Alignment.CenterHorizontally) {
            Icon(Icons.Glasses, null, Modifier.size(64.dp), if (glasses.ready) Palette.Accent else Palette.Muted)
            Text(glasses.text, textAlign = TextAlign.Center)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(actions.register, enabled = !glasses.ready) { Text("Подключить") }
                OutlinedButton(actions.cameraAccess, enabled = glasses.ready) { Text("Доступ к камере") }
            }
        }
    }
    Title("Камера очков в других приложениях")
    Card {
        Settings.CAMERA_APPS.forEachIndexed { i, (name, packages) ->
            if (i > 0) Divider()
            Toggle(name, settings.cameraApps.containsAll(packages)) { on -> settings.cameraApps = if (on) settings.cameraApps + packages else settings.cameraApps - packages.toSet() }
        }
    }
    Note("Пока очки надеты, эти приложения видят через них вместо задней камеры телефона. Очки сняты: работает обычная камера. После переключения перезапустите приложение. Нужен root и модуль «Рая: камера для ИИ».")
    Card { Toggle("ИИ сразу видит чётко", settings.sharpAtOnce) { settings.sharpAtOnce = it } }
    Note("ChatGPT и Gemini получают видео 1080×1920 с первого кадра, но картинка появится на несколько секунд позже: сначала включается Wi-Fi очков. Выключено: картинка быстрее, но сначала размытая.")
    OutlinedButton(actions.soundAccess, Modifier.fillMaxWidth(), enabled = glasses.ready) { Text("Чистый звук для видео") }
    Note("Разрешает брать звук видео прямо с микрофонов очков, 48 кГц. Без этого звук идёт как в телефонном звонке.")
    Card { Toggle("Снимок ближе", settings.closePhoto) { settings.closePhoto = it } }
    Note("Объектив очков очень широкий, и предметы на фото кажутся далёкими. Включено: остаётся нижняя часть кадра, в полтора раза крупнее. Выключено: весь кадр.")
    Card { Toggle("Чёткое видео", settings.sharpVideo) { settings.sharpVideo = it } }
    Note("Запись 1080×1920, до 24 кадров в секунду: лучше видны детали и текст. Выключено: 720×1280 и 30 кадров, движение плавнее. Нужен Wi-Fi между очками и телефоном, приложение включает его само на время записи.")
    Card { Toggle("Забирать снятое кнопкой сразу", settings.takeCaptures) { settings.takeCaptures = it } }
    Note("Кнопка на дужке пишет в память очков. Через несколько секунд после съёмки приложение Meta AI само перенесёт новые фото и видео на телефон, в папку Download/Meta AI. На время переноса включается Wi-Fi очков. Нужен модуль «Рая».")
    if (!glasses.ready) Note("Сначала включите режим разработчика для очков в приложении Meta AI, затем нажмите «Подключить».")
    Card {
        Toggle("Микрофон очков", settings.glassesMic) { settings.glassesMic = it }
        Divider()
        Toggle("Камера очков", settings.glassesCamera) { settings.glassesCamera = it }
    }
    Note("Если выключить, помощник возьмёт микрофон или камеру телефона.")
}

@Composable
private fun Sound(settings: Settings) {
    val context = LocalContext.current
    var mode by remember { mutableStateOf(SoundService.mode(settings)) }
    Card {
        SoundService.Mode.entries.forEachIndexed { i, m ->
            if (i > 0) Divider()
            Row(Modifier.fillMaxWidth().selectable(mode == m, role = Role.RadioButton) { mode = m; settings.sound = m.id; SoundService.refresh(context) }.heightIn(min = 56.dp).padding(horizontal = 16.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                Text(m.title)
                if (mode == m) Icon(Icons.Check, null, tint = Palette.Accent)
            }
        }
    }
    Note("Действует сразу и на все приложения, пока звук идёт в очки. «Передачи и книги» выравнивает громкость голосов и делает речь разборчивее на улице. «Музыка» добавляет басов и воздуха.")
    Note("Когда вы обращаетесь к помощнику, музыка встаёт на паузу и продолжается сама.")
}

@Composable
private fun Gestures(settings: Settings) {
    val context = LocalContext.current
    if (!GestureService.allowed(context)) Note("Жестам нужно разрешение. Его выдаёт модуль «Рая: камера для ИИ» после перезагрузки или компьютер: adb shell pm grant com.davnozdu.openvision android.permission.SET_MEDIA_KEY_LISTENER")
    @Composable fun choice(title: String, now: String, usual: String = Callee.PLAYER.title, save: (String) -> Unit) {
        var chosen by remember { mutableStateOf(Callee.of(now)) }
        Title(title)
        Card {
            Callee.entries.forEachIndexed { i, c ->
                if (i > 0) Divider()
                Row(Modifier.fillMaxWidth().selectable(chosen == c, role = Role.RadioButton) {
                    chosen = c; save(c.id); GestureService.refresh(context)
                    if (c != Callee.PLAYER && !android.provider.Settings.canDrawOverlays(context))
                        context.startActivity(Intent(android.provider.Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${context.packageName}")))
                }.heightIn(min = 56.dp).padding(horizontal = 16.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                    Text(if (c == Callee.PLAYER) usual else c.title)
                    if (chosen == c) Icon(Icons.Check, null, tint = Palette.Accent)
                }
            }
        }
    }
    choice("Очки: два касания дужки", settings.twoTaps) { settings.twoTaps = it }
    choice("Очки: три касания дужки", settings.threeTaps) { settings.threeTaps = it }
    choice("Очки: фраза «Hey Meta»", settings.heyMeta, "Meta AI, как обычно") { settings.heyMeta = it }
    Note("Одно касание всегда остаётся плееру: пауза и продолжение. Жесты действуют, пока очки или выбранные наушники подключены, и не тратят батарею: микрофон закрыт. Gemini и ChatGPT работают по вашей подписке. Чтобы они открывались с телефоном в кармане, разрешите «Рае» показываться поверх других приложений.")
    Title("Наушники, с которых можно звать")
    val paired = remember { Headphones.paired(context) }
    var chosen by remember { mutableStateOf(settings.headphones) }
    if (paired.isEmpty()) Note("Сопряжённых наушников нет. Подключите их в настройках Bluetooth и вернитесь сюда.")
    else Card {
        paired.forEachIndexed { i, k ->
            if (i > 0) Divider()
            Toggle(k.title, k.names.any { it in chosen }) { on ->
                chosen = if (on) chosen + k.names else chosen - k.names
                settings.headphones = chosen
                GestureService.refresh(context)
            }
        }
    }
    if (chosen.isNotEmpty()) {
        choice("Наушники: два касания", settings.twoPresses) { settings.twoPresses = it }
        choice("Наушники: три касания", settings.threePresses) { settings.threePresses = it }
        Note("Два касания обычно включают следующий трек, три предыдущий: такое переключение должно быть включено в приложении самих наушников. Жест, отданный помощнику, треки больше не переключает. Снимает «Рая» тогда камерой телефона. Если подключены и очки, и наушники, действуют жесты и микрофон очков.")
    }
}

@Composable
private fun KeepTalks(settings: Settings) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var keep by remember { mutableIntStateOf(settings.keepTalks) }
    var wanted by remember { mutableStateOf<Int?>(null) }
    val stored by History.items.collectAsState()
    LaunchedEffect(Unit) { History.load(context) }
    fun set(n: Int) { keep = n; settings.keepTalks = n; wanted = null; scope.launch { History.trim(context, n) } }
    Title("Сколько разговоров хранить")
    Card {
        for (n in listOf(100, 20, 50, 300, 1000, 0).sorted()) Row(Modifier.fillMaxWidth().selectable(n == keep, role = Role.RadioButton) { if ((stored?.size ?: 0) > n) wanted = n else set(n) }.padding(16.dp, 14.dp),
            Arrangement.SpaceBetween) { Text(if (n == 0) "Не хранить" else "Последние $n"); if (n == keep) Icon(Icons.Check, null) }
    }
    wanted?.let { n ->
        Note("Сейчас хранится ${stored?.size ?: 0}. Более старые разговоры и снимки из них удалятся насовсем.")
        Button({ set(n) }, Modifier.fillMaxWidth()) { Text(if (n == 0) "Удалить всю историю" else "Оставить последние $n") }
    }
    Card { Toggle("Хранить снимки, которые видела «Рая»", settings.keepPictures) { settings.keepPictures = it } }
    Note("История и снимки лежат только на этом телефоне и удаляются вместе с приложением. Видео остаются в галерее, даже если удалить разговор.")
    Note("Новый разговор начинается после пятнадцати минут тишины или по команде «новый разговор».")
}

@Composable
private fun PhoneAccess(settings: Settings) {
    val context = LocalContext.current
    val granted = remember { mutableStateMapOf<Access, Boolean>().apply { Access.entries.forEach { put(it, it.granted(context)) } } }
    fun look() = Access.entries.forEach { granted[it] = it.granted(context) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { look() }
    val page = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { look() }
    val scope = rememberCoroutineScope()
    Note("Что «Рая» может узнать на телефоне и сделать по вашей просьбе. Включайте только нужное.")
    for (access in Access.entries) {
        var on by remember { mutableStateOf(settings.allows(access)) }
        Card {
            Toggle(access.title, on) {
                on = it
                settings.allow(access, it)
                if (it && granted[access] != true) scope.launch {
                    // The root module gives the access itself; without it Android asks.
                    AssistantService.word(context, access.word)
                    delay(2000)
                    look()
                    if (granted[access] == true) return@launch
                    if (access.permissions.isNotEmpty()) ask.launch(access.permissions.toTypedArray())
                    else page.launch(Intent(android.provider.Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS)
                        .putExtra(android.provider.Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME, Access.listener(context).flattenToString()))
                }
            }
        }
        Note(if (on && granted[access] != true) "Android ещё не дал этот доступ. Выключите и включите снова." else access.about)
    }
    Note("«Рая» звонит сразу, если вы назвали контакт точно. Если подходят несколько номеров, она переспросит.")
    Note("То, что «Рая» нашла по вашему вопросу, уходит в ИИ, который отвечает: иначе он не сможет об этом рассказать. Коды и пароли из сообщений приложение старается скрыть.")
}

@Composable
private fun QuickCommands(settings: Settings) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var size by remember { mutableStateOf(CommandModel.file(context).length()) }
    var busy by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf("") }
    val choose = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            busy = true
            result = "Копирую и проверяю модель…"
            result = try { CommandModel.take(context, uri); "Модель готова" } catch (e: IOException) { e.message ?: "Модель не скопировалась" }
                catch (e: SecurityException) { "Нет доступа к этому файлу" } catch (e: LinkageError) { "Движок для модели не запустился" }
            size = CommandModel.file(context).length()
            busy = false
        }
    }
    Note("Просьбу разбирают по очереди. Сначала телефон узнаёт знакомые слова, сразу и без модели. Если не узнал, смотрит маленькая модель на телефоне. Всё остальное уходит в большой ИИ.")
    Title("Ключевые слова")
    for (k in Keyword.entries) Field(k.title, settings.keywords(k), lines = if (k == Keyword.QUESTION) 3 else 1) { settings.keywords(k, it) }
    Note("Через запятую, сколько нужно. Начните фразу с такого слова, и «Рая» поймёт, чего вы хотите: «Вопрос, почему небо синее?», «Команда, включи фонарик». Со слова «вопрос» или «диалог» начинается диалог: «Рая» скажет «Режим диалога» и слушает дальше после каждого ответа, пока вы не скажете «конец связи», не коснётесь дужки или не промолчите 30 секунд. «Стоп» только прерывает ответ. Диктофон пишет без ограничения времени, пока вы не скажете фразу для его окончания или не коснётесь очков. Пустое поле вернёт обычные слова.")
    Title("Модель")
    if (size > 0) {
        Card { Toggle("Маленькая модель", settings.ownModel) { settings.ownModel = it } }
        Note("Размер: ${size / 1_000_000} МБ. Работает без интернета.")
    }
    Button({ choose.launch(arrayOf("*/*")) }, Modifier.fillMaxWidth(), enabled = !busy) { Text(if (size > 0) "Заменить модель" else "Выбрать файл модели (GGUF)") }
    if (size > 0) OutlinedButton({ scope.launch { CommandModel.remove(context); size = 0; result = "Модель удалена" } }, Modifier.fillMaxWidth(), enabled = !busy) { Text("Удалить модель") }
    if (result.isNotEmpty()) Text(result, style = MaterialTheme.typography.bodySmall)
    Title("Проверка")
    var phrase by remember { mutableStateOf("") }
    var found by remember { mutableStateOf<List<String>>(emptyList()) }
    OutlinedTextField(phrase, { phrase = it }, Modifier.fillMaxWidth(), label = { Text("Фраза, например «щёлкни нас»") }, shape = RoundedCornerShape(16.dp), singleLine = true)
    Button({
        scope.launch {
            val first = Wording.understand(context, phrase, Lessons.load(context))
            settings.applyKeywords()
            CommandModel.warm(context)
            val reply = CommandModel.ask(context, phrase)
            val second = reply?.let { ModelAnswer.read(it.text, phrase) }
            found = listOfNotNull(
                "По словам: ${first.title()}",
                if (reply != null) "Модель: ${second?.title()}, за ${reply.millis} мс" else if (size > 0) "Модель не ответила" else null,
                reply?.let { "Её ответ дословно: ${it.text}" },
                if (first.known) "Выполнит сразу" else if (second?.known == true && settings.ownModel) "Выполнит по ответу модели" else "Спросит большой ИИ")
        }
    }, Modifier.fillMaxWidth(), enabled = phrase.isNotBlank() && !busy) { Text("Проверить") }
    found.forEach { Text(it, Modifier.padding(horizontal = 4.dp)) }
    Note("Проверка только показывает, что поняла «Рая». Ничего не выполняется, никому не звонит.")
    Taught(settings, phrase)
}

/** The phrases that she has learnt or is learning. */
@Composable
private fun Taught(settings: Settings, phrase: String) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val all by Lessons.items.collectAsState()
    var choosing by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { try { Lessons.load(context) } catch (_: IOException) { } }
    fun change(edit: (List<Lesson>) -> List<Lesson>) { scope.launch { try { Lessons.edit(context, edit) } catch (_: IOException) { } } }
    Title("Выученные команды")
    Card { Toggle("Спрашивать «Верно?»", settings.askRight) { settings.askRight = it } }
    Note("Когда простую команду поняла маленькая модель, «Рая» спросит, верно ли, и подождёт ответа две секунды. После трёх «да» она выполняет её сразу, без модели и без вопроса. После «нет» так больше не делает. Звонки, будильники, напоминания и записи в календарь каждый раз разные, их она разбирает по словам и не запоминает.")
    OutlinedButton({ choosing = true }, Modifier.fillMaxWidth(), enabled = phrase.isNotBlank()) { Text(if (phrase.isBlank()) "Чтобы научить, введите фразу выше" else "Научить: «$phrase»") }
    DropdownMenu(choosing, { choosing = false }) {
        for ((name, title) in Learned.choice) DropdownMenuItem({ Text(title) }, { choosing = false; change { Learned.agree(it, phrase, name, Lesson.ENOUGH) } })
    }
    val list = all.orEmpty()
    if (list.isNotEmpty()) Card {
        list.forEachIndexed { i, lesson ->
            if (i > 0) Divider()
            Row(Modifier.fillMaxWidth().padding(start = 16.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(lesson.phrase)
                    Text((Learned.command(lesson.command)?.title() ?: lesson.command) + if (lesson.refused) ": неверно" else if (lesson.known) ": выучено" else ": верно ${lesson.agreed} из ${Lesson.ENOUGH}",
                        color = Palette.Muted, style = MaterialTheme.typography.bodySmall)
                }
                if (!lesson.known) IconButton({ change { Learned.agree(it, lesson.phrase, lesson.command, Lesson.ENOUGH) } }) { Icon(Icons.Check, "Верно, запомнить", tint = Palette.Accent) }
                IconButton({ change { known -> known - lesson } }) { Icon(Icons.Delete, "Удалить", tint = Palette.Muted) }
            }
        }
    }
}

@Composable
private fun Talk(settings: Settings) {
    var always by remember { mutableStateOf(settings.alwaysListen) }
    Card { Toggle("Ждать обращения голосом", always) { always = it; settings.alwaysListen = it; Assistant.always.value = it } }
    Note(if (always) "Микрофон очков открыт всё время. Это заметно расходует батарею очков и телефона."
        else "Микрофон закрыт, пока вы не нажмёте на очки, на сферу или «Спросить» в уведомлении. После разговора он снова закрывается.")
    if (always) {
        Card { Toggle("Отвечать только после обращения", settings.wakeRequired) { settings.wakeRequired = it } }
        Field("Обращения через запятую", settings.wakePhrases) { settings.wakePhrases = it }
    }
    val context = LocalContext.current
    Card { Toggle("Показывать разговор на экране", settings.panel) {
        settings.panel = it
        if (it && !android.provider.Settings.canDrawOverlays(context))
            context.startActivity(Intent(android.provider.Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${context.packageName}")))
    } }
    Note("Небольшое окно внизу поверх других приложений: что она услышала и что отвечает. Исчезает само через секунду после ответа или от касания мимо него. Касание окна открывает «Раю». На заблокированном экране его нет.")
    Card { Toggle("Можно перебивать", settings.bargeIn) { settings.bargeIn = it } }
    Note("Заговорите, пока «Рая» отвечает: она замолчит и выслушает. Если она замолкает от чужих голосов рядом, выключите: останутся «стоп», её имя и касание дужки.")
    var follow by remember { mutableIntStateOf(settings.followUpSeconds) }
    var on by remember { mutableStateOf(settings.talkOn) }
    var further by remember { mutableIntStateOf(settings.goOnSeconds) }
    Card {
        Toggle("Продолжать без нового вызова", settings.goOn) { settings.goOn = it }
        Column(Modifier.padding(16.dp)) {
            Text("Ждать продолжения: $further с")
            Slider(further.toFloat(), { further = it.roundToInt(); settings.goOnSeconds = further }, valueRange = 5f..60f)
        }
    }
    Note("После ответа ИИ можно сразу спрашивать дальше, после сложного ответа не меньше 25 секунд. Закончить: «спасибо», «всё», «понятно», «стоп», касание очков или молчание. С погашенным экраном об этом говорят два сигнала: слушаю и закончила. Тогда она отвечает только на то, что похоже на вопрос или просьбу. После простых команд микрофон закрывается сразу.")
    Card { Toggle("Слушать дальше после ответа", on) { on = it; settings.talkOn = it } }
    if (!on) Note("Выключено: после ответа действует настройка выше. Если «Рая» сама о чём-то спросила, она подождёт вашего ответа.")
    Card {
        Column(Modifier.padding(16.dp)) {
            Text((if (on) "Ждать следующий вопрос" else "Ждать, что вы скажете") + ": $follow с")
            Slider(follow.toFloat(), { follow = it.roundToInt(); settings.followUpSeconds = follow }, valueRange = 4f..60f)
            Text(if (on) "После ответа можно продолжать без обращения. Она услышит и разговоры рядом." else "После обращения и после её вопроса.", color = Palette.Muted, style = MaterialTheme.typography.bodySmall)
        }
    }
    Title("Команды голосом")
    Card {
        val commands = listOf("Стоп" to "прервать ответ", "Включи камеру" to "видеть при каждом вопросе", "Начни запись" to "видео в галерею",
            "Останови запись" to "сохранить видео", "Диктофон" to "записать только звук", "Начни эфир" to "прямая трансляция", "Закончи эфир" to "остановить трансляцию", "Включи переводчик" to "переводить собеседника", "Начни конспект" to "записывать встречу", "Закончи конспект" to "сводка в заметки", "Новый разговор" to "забыть сказанное")
        commands.forEachIndexed { i, c ->
            if (i > 0) Divider()
            Row(Modifier.fillMaxWidth().padding(16.dp, 12.dp), Arrangement.SpaceBetween) { Text(c.first); Text(c.second, color = Palette.Muted) }
        }
    }
}

@Composable
private fun Voice(settings: Settings) {
    var voice by remember { mutableIntStateOf(settings.voice) }
    Card {
        NativeTts.VOICES.forEachIndexed { i, v ->
            if (i > 0) Divider()
            Row(Modifier.fillMaxWidth().selectable(voice == i, role = Role.RadioButton) { voice = i; settings.voice = i }.heightIn(min = 56.dp).padding(horizontal = 16.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                Text(v.second)
                if (voice == i) Icon(Icons.Check, null, tint = Palette.Accent)
            }
        }
    }
    var speed by remember { mutableIntStateOf(settings.speedPercent) }
    Card {
        Column(Modifier.padding(16.dp)) {
            Text("Скорость речи: $speed %")
            Slider(speed.toFloat(), { speed = (it / 5).roundToInt() * 5; settings.speedPercent = speed }, valueRange = 70f..160f)
        }
    }
}

@Composable fun Heading(text: String) = Text(text, Modifier.padding(top = 20.dp, bottom = 8.dp), style = MaterialTheme.typography.headlineLarge, fontWeight = FontWeight.Bold)

@Composable private fun Note(text: String) = Text(text, Modifier.padding(horizontal = 4.dp), Palette.Muted, style = MaterialTheme.typography.bodySmall)

@Composable private fun Divider() = HorizontalDivider(Modifier.padding(horizontal = 16.dp), color = Palette.Line)

@Composable private fun Card(content: @Composable ColumnScope.() -> Unit) = Surface(Modifier.fillMaxWidth(), RoundedCornerShape(20.dp), Palette.Card) { Column(content = content) }

@Composable
private fun Item(icon: ImageVector, title: String, value: String, warn: Boolean = false, onClick: (() -> Unit)?) = Row(
    Modifier.fillMaxWidth().then(if (onClick != null) Modifier.clickable(role = Role.Button, onClick = onClick) else Modifier).heightIn(min = 60.dp).padding(horizontal = 16.dp),
    Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
    Icon(icon, null, tint = Palette.Accent)
    Text(title, Modifier.weight(1f))
    Text(value, color = if (warn) Palette.Warn else Palette.Muted, style = MaterialTheme.typography.bodyMedium, maxLines = 1)
    if (onClick != null) Icon(Icons.Next, null, Modifier.size(18.dp), Palette.Muted)
}

/** As OpenAI asks of apps that use the plan: it must be plain whose plan pays, and where to limit it. */
@Composable
private fun PlanFields(settings: Settings) {
    val context = LocalContext.current
    val plan = remember { ChatGptPlan(settings) }
    var signedIn by remember { mutableStateOf(plan.signedIn) }
    var job by remember { mutableStateOf<Job?>(null) }
    var result by remember { mutableStateOf("") }
    var model by remember { mutableStateOf(settings.model) }
    var models by remember { mutableStateOf<List<String>>(emptyList()) }
    var open by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    fun browse(url: String) = context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
    fun attempt(what: suspend () -> Unit) {
        job = scope.launch {
            result = ""
            try { what() } catch (e: IOException) { result = e.message ?: "Нет связи" } catch (e: JSONException) { result = "ChatGPT ответил непонятно" }
            catch (e: ActivityNotFoundException) { result = "Нет браузера, чтобы открыть страницу входа" }
            finally { SignInService.during(context, false) }
            signedIn = plan.signedIn
            job = null
        }
    }
    if (!signedIn) {
        Note("Помощник «Рая» будет отвечать за счёт вашего плана ChatGPT. Вопросы и снимки тратят его лимит. Переписку и память ChatGPT приложение не видит.")
        Button({ attempt { plan.signIn { SignInService.during(context, true); browse(it) }; settings.health.well("chatgpt"); result = "Готово. Теперь ответы идут за счёт плана ChatGPT." } }, Modifier.fillMaxWidth(), enabled = job == null) { Text("Продолжить с ChatGPT") }
        if (job != null) OutlinedButton({ job?.cancel(); job = null }, Modifier.fillMaxWidth()) { Text("Отменить вход") }
    } else {
        Note("Используется план ChatGPT: ${plan.email}")
        OutlinedButton({ attempt { models = settings.chosen().models(); open = models.isNotEmpty() } }, Modifier.fillMaxWidth(), enabled = job == null) {
            Text(if (model.isBlank()) "Модель: быстрая, выбирает «Рая»" else "Модель: $model")
        }
        Note("Terra быстрая и хорошо видит картинки, для разговора лучше всего. Luna самая экономная. Sol умнее и медленнее. Astra для самых сложных задач, самая медленная.")
        var thinking by remember { mutableStateOf(settings.thinking) }
        var choosing by remember { mutableStateOf(false) }
        val lengths = listOf("none" to "Сразу, без размышления", "low" to "Коротко", "medium" to "Средне", "high" to "Долго, для сложных вопросов")
        OutlinedButton({ choosing = true }, Modifier.fillMaxWidth()) { Text("Размышление: " + lengths.first { it.first == thinking }.second.lowercase()) }
        DropdownMenu(choosing, { choosing = false }) { for ((id, title) in lengths) DropdownMenuItem({ Text(title) }, { thinking = id; settings.thinking = id; choosing = false }) }
        Note("Чем дольше размышление, тем позже ответ и тем быстрее тратится лимит. Совсем без размышления умеют отвечать Terra и Luna, а Sol и Astra тогда думают коротко.")
        DropdownMenu(open, { open = false }) {
            DropdownMenuItem({ Text("Быстрая, выбирает «Рая»") }, { model = ""; settings.model = ""; open = false })
            for (m in models) DropdownMenuItem({ Text(m) }, { model = m; settings.model = m; open = false })
        }
        OutlinedButton({ browse(ChatGptPlan.USAGE) }, Modifier.fillMaxWidth()) { Text("Расход и лимит для «Раи»") }
        OutlinedButton({ attempt { plan.signOut() } }, Modifier.fillMaxWidth(), enabled = job == null) { Text("Выйти") }
    }
    if (result.isNotEmpty()) Text(result, style = MaterialTheme.typography.bodySmall)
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
    OutlinedTextField(model, { model = it; settings.model = it }, Modifier.fillMaxWidth(), label = { Text("Модель") }, shape = RoundedCornerShape(16.dp), singleLine = true)
    Field("Модель для сложных вопросов, можно не указывать", settings.deepModel) { settings.deepModel = it }
    OutlinedButton({
        result = "Проверяю…"
        scope.launch {
            result = try {
                models = settings.chosen().models()
                open = models.isNotEmpty()
                settings.health.well(settings.providerId)
                "Ключ работает, моделей: ${models.size}"
            } catch (e: IOException) { e.message ?: "Нет связи" } catch (e: JSONException) { "Сервер ответил непонятно" }
        }
    }) { Text("Проверить ключ и выбрать модель") }
    DropdownMenu(open, { open = false }) {
        for (m in models) DropdownMenuItem({ Text(m) }, { model = m; settings.model = m; open = false })
    }
    if (result.isNotEmpty()) Text(result, style = MaterialTheme.typography.bodySmall)
}

@Composable private fun Title(text: String) = Text(text, Modifier.padding(start = 4.dp, top = 10.dp), Palette.Muted, style = MaterialTheme.typography.labelLarge)

@Composable
private fun Toggle(text: String, initial: Boolean, onChange: (Boolean) -> Unit) {
    var on by remember { mutableStateOf(initial) }
    Row(Modifier.fillMaxWidth().toggleable(on, role = Role.Switch) { on = it; onChange(it) }.heightIn(min = 60.dp).padding(horizontal = 16.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
        Text(text, Modifier.weight(1f).padding(end = 12.dp))
        Switch(on, null)
    }
}

@Composable
private fun Field(label: String, initial: String, secret: Boolean = false, lines: Int = 1, onChange: (String) -> Unit) {
    var value by remember { mutableStateOf(initial) }
    OutlinedTextField(value, { value = it; onChange(it) }, Modifier.fillMaxWidth(), label = { Text(label) }, shape = RoundedCornerShape(16.dp), singleLine = lines == 1, minLines = lines,
        visualTransformation = if (secret) PasswordVisualTransformation() else VisualTransformation.None)
}
