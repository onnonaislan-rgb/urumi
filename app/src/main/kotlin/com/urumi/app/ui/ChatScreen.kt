package com.urumi.app.ui

import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.NavigationDrawerItem
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.urumi.app.UrumiApp
import com.urumi.core.chat.ChatState
import com.urumi.core.chat.Message
import com.urumi.core.chat.Role
import com.urumi.core.tts.SpeechPhase
import com.urumi.core.tts.SpeechState
import java.text.DateFormat
import java.util.Date
import kotlinx.coroutines.launch

@Composable
fun ChatScreen(app: UrumiApp, notice: String?, openSettings: () -> Unit, openMemory: () -> Unit) {
    val state by app.chat.state.collectAsStateWithLifecycle()
    val settings by app.settings.settings.collectAsStateWithLifecycle()
    val speech by app.speech.state.collectAsStateWithLifecycle()
    val drawer = rememberDrawerState(DrawerValue.Closed)
    val scope = rememberCoroutineScope()
    var draft by rememberSaveable { mutableStateOf("") }
    var deleting by rememberSaveable { mutableStateOf<String?>(null) }
    val context = LocalContext.current
    val voiceOn = settings.ttsEnabled && app.voice.configured

    BackHandler(drawer.isOpen) { scope.launch { drawer.close() } }

    ModalNavigationDrawer(
        drawerState = drawer,
        drawerContent = {
            ModalDrawerSheet {
                Button(
                    { app.chat.newChat(); scope.launch { drawer.close() } },
                    Modifier.fillMaxWidth().padding(16.dp), enabled = !state.busy,
                ) { Text("New chat") }
                LazyColumn {
                    items(state.conversations, key = { it.id }) { conversation ->
                        NavigationDrawerItem(
                            label = { Text(conversation.title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                            selected = conversation.id == state.current.id,
                            onClick = { app.chat.open(conversation.id); scope.launch { drawer.close() } },
                            badge = {
                                IconButton({ deleting = conversation.id }, enabled = !state.busy) {
                                    Icon(Icons.Filled.Delete, "Delete chat")
                                }
                            },
                            modifier = Modifier.padding(horizontal = 8.dp),
                        )
                    }
                }
            }
        },
    ) {
        Column(Modifier.fillMaxSize().safeDrawingPadding()) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                IconButton({ scope.launch { drawer.open() } }) { Icon(Icons.Filled.Menu, "Chats") }
                Text("URUMI 4.0", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                IconButton({ app.chat.newChat() }, enabled = !state.busy) { Icon(Icons.Filled.Add, "New chat") }
                TextButton(openMemory) { Text("Memory") }
                IconButton(openSettings) { Icon(Icons.Filled.Settings, "Settings") }
            }
            notice?.let { Box(Modifier.padding(horizontal = 16.dp)) { ErrorText("Re-download stopped: $it") } }

            Messages(app, state, voiceOn, Modifier.weight(1f)) { message ->
                if (app.memory.add(message.text, System.currentTimeMillis()) != null) {
                    Toast.makeText(context, "Saved to memory", Toast.LENGTH_SHORT).show()
                } else {
                    Toast.makeText(context, "Already in memory", Toast.LENGTH_SHORT).show()
                }
            }

            Column(Modifier.padding(horizontal = 12.dp)) {
                if (state.busy) {
                    Row(Modifier.padding(4.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                        CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                        Text("${state.status.label}…", style = MaterialTheme.typography.bodySmall)
                    }
                }
                state.memorySuggestion?.let { fact ->
                    Card(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(12.dp)) {
                            Text("Remember this? “$fact”")
                            Row {
                                TextButton({ app.chat.resolveSuggestion(true) }) { Text("Save") }
                                TextButton({ app.chat.resolveSuggestion(false) }) { Text("No") }
                            }
                        }
                    }
                }
                state.memoryNotice?.let { Note(it) }
                state.error?.let {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.weight(1f)) { ErrorText(it) }
                        TextButton({ app.chat.dismissError() }) { Text("Dismiss") }
                    }
                }
                if (voiceOn && state.current.messages.any { it.id == speech.key }) VoiceBar(app, speech)
                Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), Arrangement.spacedBy(8.dp), Alignment.Bottom) {
                    OutlinedTextField(
                        draft, { draft = it }, Modifier.weight(1f),
                        placeholder = { Text("Message Urumi") }, maxLines = 5,
                    )
                    if (state.busy) {
                        Button({ app.chat.stop() }) { Text("Stop") }
                    } else {
                        FilledIconButton({ app.chat.send(draft); draft = "" }, enabled = draft.isNotBlank()) {
                            Icon(Icons.AutoMirrored.Filled.Send, "Send")
                        }
                    }
                }
            }
        }
    }

    deleting?.let { id ->
        Confirm("Delete this chat?", "It cannot be recovered.", "Delete", { deleting = null }) { app.chat.delete(id) }
    }
}

@Composable
private fun Messages(
    app: UrumiApp, state: ChatState, voiceOn: Boolean, modifier: Modifier, onRemember: (Message) -> Unit,
) {
    val list = rememberLazyListState()
    val messages = state.current.messages
    LaunchedEffect(messages.size, state.busy) { if (messages.isNotEmpty()) list.animateScrollToItem(0) }

    if (messages.isEmpty()) {
        Column(
            modifier.fillMaxWidth().padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Logo()
            Text("Ask me anything. I think on this phone.")
        }
        return
    }
    // Newest at the bottom; the list stays there while an answer streams in.
    LazyColumn(
        modifier.fillMaxWidth().padding(horizontal = 12.dp), list, reverseLayout = true,
        verticalArrangement = Arrangement.spacedBy(14.dp, Alignment.Top),
    ) {
        if (state.busy && state.streaming.isNotEmpty()) item(key = "streaming") { MarkdownText(state.streaming) }
        items(messages.asReversed(), key = { it.id }) { message ->
            MessageItem(app, message, message.id == messages.last().id, state.busy, voiceOn, onRemember)
        }
    }
}

@Composable
private fun MessageItem(
    app: UrumiApp, message: Message, isLast: Boolean, busy: Boolean, voiceOn: Boolean, onRemember: (Message) -> Unit,
) {
    val clipboard = LocalClipboardManager.current
    val links = LocalUriHandler.current
    val user = message.role == Role.USER
    val time = remember(message.time) { DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(message.time)) }

    Column(Modifier.fillMaxWidth(), horizontalAlignment = if (user) Alignment.End else Alignment.Start) {
        if (user) {
            Surface(color = MaterialTheme.colorScheme.primaryContainer, shape = MaterialTheme.shapes.large) {
                Text(message.text, Modifier.padding(12.dp))
            }
        } else {
            MarkdownText(message.text)
            if (message.sources.isNotEmpty()) {
                Note("Sources from the internet:")
                message.sources.forEachIndexed { index, source ->
                    Text(
                        "[${index + 1}] ${source.title} (${source.provider})",
                        Modifier.clickable { runCatching { links.openUri(source.url) } }.padding(vertical = 4.dp),
                        color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
        }
        val details = listOfNotNull(
            time,
            if (user) null else if (message.sources.isEmpty()) "Local AI" else "Local AI + online sources",
            if (message.tokensPerSecond > 0) "%.1f tokens/s".format(message.tokensPerSecond) else null,
            message.note,
        )
        Note(details.joinToString(" · "))
        Row {
            TextButton({ clipboard.setText(AnnotatedString(message.text)) }) { Text("Copy") }
            if (user) TextButton({ onRemember(message) }) { Text("Remember") }
            if (isLast && !busy) TextButton({ app.chat.regenerate() }) { Text(if (user) "Retry" else "Regenerate") }
            if (!user && voiceOn) {
                TextButton({ app.speech.speak(message.id, message.text, app.settings.current.ttsVoiceId) }) { Text("Listen") }
            }
        }
    }
}

@Composable
private fun VoiceBar(app: UrumiApp, speech: SpeechState) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(horizontal = 12.dp, vertical = 4.dp)) {
            speech.error?.let { ErrorText(it) }
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (speech.phase == SpeechPhase.LOADING) CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                Text(
                    when (speech.phase) {
                        SpeechPhase.LOADING -> " Loading voice…"
                        SpeechPhase.PLAYING -> "Playing"
                        SpeechPhase.PAUSED -> "Paused"
                        SpeechPhase.IDLE -> "Voice"
                    },
                    Modifier.weight(1f),
                )
                when (speech.phase) {
                    SpeechPhase.PLAYING -> TextButton({ app.speech.pause() }) { Text("Pause") }
                    SpeechPhase.PAUSED -> TextButton({ app.speech.resume() }) { Text("Resume") }
                    SpeechPhase.IDLE -> TextButton({ app.speech.replay() }) { Text(if (speech.error == null) "Play" else "Retry") }
                    SpeechPhase.LOADING -> Unit
                }
                if (speech.phase != SpeechPhase.IDLE) TextButton({ app.speech.stop() }) { Text("Stop") }
                if (speech.phase == SpeechPhase.PLAYING || speech.phase == SpeechPhase.PAUSED) {
                    TextButton({ app.speech.replay() }) { Text("Replay") }
                }
            }
        }
    }
}
