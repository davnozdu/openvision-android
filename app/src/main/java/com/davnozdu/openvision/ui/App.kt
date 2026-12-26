package com.davnozdu.openvision.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import com.davnozdu.openvision.AssistantState

/** What the screens can ask for; the activity does it. */
class Actions(
    val power: () -> Unit, val tap: () -> Unit, val picture: () -> Unit, val record: () -> Unit, val translate: () -> Unit,
    val camera: () -> Unit, val viewfinder: () -> Unit, val register: () -> Unit, val cameraAccess: () -> Unit,
    val meeting: () -> Unit, val soundAccess: () -> Unit, val onAir: () -> Unit, val dictate: () -> Unit,
)

data class GlassesStatus(val ready: Boolean, val text: String)

private enum class Tab(val title: String, val icon: ImageVector) { VOICE("Голос", Icons.Voice), NOTES("Заметки", Icons.Note), MEMORY("Память", Icons.Memory), HISTORY("История", Icons.History), SETTINGS("Настройки", Icons.Settings) }

@Composable
fun App(state: AssistantState, glasses: GlassesStatus, actions: Actions) {
    var tab by rememberSaveable { mutableStateOf(Tab.VOICE) }
    var page by rememberSaveable { mutableStateOf(Page.ROOT) }
    BackHandler(tab != Tab.VOICE) { if (tab == Tab.SETTINGS && page != Page.ROOT) page = Page.ROOT else tab = Tab.VOICE }
    Scaffold(bottomBar = {
        NavigationBar(containerColor = Palette.Card) {
            for (t in Tab.entries) NavigationBarItem(tab == t, { if (tab == t) page = Page.ROOT; tab = t }, { Icon(t.icon, null) }, label = { Text(t.title) },
                colors = NavigationBarItemDefaults.colors(selectedIconColor = Palette.Bright, selectedTextColor = Palette.Bright, indicatorColor = Palette.Accent.copy(alpha = .16f)))
        }
    }) { insets ->
        Box(Modifier.fillMaxSize().padding(insets)) {
            when (tab) {
                Tab.VOICE -> VoiceScreen(state, glasses, actions) { tab = Tab.SETTINGS; page = it }
                Tab.NOTES -> NotesScreen(state, actions.meeting, actions.dictate)
                Tab.MEMORY -> MemoryScreen()
                Tab.HISTORY -> HistoryScreen()
                Tab.SETTINGS -> SettingsScreen(page, { page = it }, glasses, actions)
            }
        }
    }
}
