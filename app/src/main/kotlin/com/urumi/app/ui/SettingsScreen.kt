package com.urumi.app.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.urumi.app.BuildConfig
import com.urumi.app.UrumiApp
import com.urumi.app.models.ModelState
import com.urumi.core.performance.RamPlanner
import com.urumi.core.settings.AppSettings
import com.urumi.core.tts.SpeechPhase
import com.urumi.core.tts.VtVoiceClient
import com.urumi.core.tts.Voices
import java.io.File
import kotlin.math.roundToInt
import kotlinx.coroutines.delay

private data class Live(val appMb: Int, val freeMb: Long, val totalMb: Long, val cpu: Int, val speed: Float, val loaded: Boolean)

@Composable
fun SettingsScreen(app: UrumiApp, onDownload: () -> Unit, onBack: () -> Unit) {
    val s by app.settings.settings.collectAsStateWithLifecycle()
    var confirm by rememberSaveable { mutableStateOf<String?>(null) }
    var refresh by remember { mutableIntStateOf(0) }
    fun update(change: (AppSettings) -> AppSettings) = app.settings.update(change)

    Page("Settings", onBack) {
        AccountSection(app)
        AiSection(app, s)
        RamSection(app, s)
        PerformanceSection(app)

        Section("Knowledge and internet")
        SwitchRow("Online research", s.onlineResearch) { on -> update { it.copy(onlineResearch = on) } }
        if (s.onlineResearch) {
            SwitchRow("Search automatically when useful", s.automaticResearch) { on -> update { it.copy(automaticResearch = on) } }
            SwitchRow("Wikipedia", s.wikipedia) { on -> update { it.copy(wikipedia = on) } }
            SwitchRow("Wikidata", s.wikidata) { on -> update { it.copy(wikidata = on) } }
            SwitchRow("Technical docs (MDN, GitHub)", s.technicalDocs) { on -> update { it.copy(technicalDocs = on) } }
            SwitchRow("Brave Search (your own key)", s.brave) { on -> update { it.copy(brave = on) } }
            if (s.brave) {
                var key by remember { mutableStateOf(app.braveKey) }
                OutlinedTextField(
                    key, { key = it; app.setBraveKey(it) }, Modifier.fillMaxWidth(), singleLine = true,
                    label = { Text("Brave API key") }, visualTransformation = PasswordVisualTransformation(),
                )
                Note("Stored encrypted on this phone. Brave may charge for use. With a key, Android, Kotlin, Python and Hugging Face docs are searched too.")
            }
            var language by remember { mutableStateOf(s.language) }
            OutlinedTextField(
                language, { language = it; if (it.length >= 2) update { c -> c.copy(language = it) } },
                Modifier.fillMaxWidth(), singleLine = true, label = { Text("Search language code (en, bn, …)") },
            )
            IntSlider("Maximum search results", s.maxResults, 1..6) { v -> update { it.copy(maxResults = v) } }
            IntSlider("Research text limit (characters)", s.researchContextChars, 600..6000) { v -> update { it.copy(researchContextChars = v) } }
        }
        val sources = remember(refresh) { app.research.recentSources(8) }
        if (sources.isNotEmpty()) {
            val links = LocalUriHandler.current
            Note("Recently accessed sources:")
            sources.forEach { source -> TextButton({ runCatching { links.openUri(source.url) } }) { Text(source.title) } }
        }

        VoiceSection(app, s)

        Section("Storage")
        val model by app.modelManager.state.collectAsStateWithLifecycle()
        val ready = model as? ModelState.Ready
        val failed = model as? ModelState.LoadFailed
        val size = ready?.sizeBytes ?: failed?.sizeBytes ?: 0L
        val partial = ready?.partialBytes ?: failed?.partialBytes ?: 0L
        Info("Model", if (size > 0) mb(size) else "not installed")
        val cache = remember(refresh) { app.research.cacheBytes() + folderBytes(app.cacheDir) }
        Info("Cache", mb(cache))
        OutlinedButton({
            app.speech.stop(); app.research.clearCache(); app.voice.clearCache(); refresh++
        }) { Text("Clear cache") }
        if (size > 0) {
            if (partial > 0) {
                Button({ onDownload(); onBack() }) { Text("Resume re-download (${mb(partial)} done)") }
                TextButton({ app.modelManager.discardPartial() }) { Text("Discard unfinished download") }
            } else {
                OutlinedButton({ confirm = "replace" }) { Text("Re-download model") }
            }
            OutlinedButton({ confirm = "delete" }) { Text("Delete model") }
        }

        Section("Appearance")
        Chips(listOf("system", "light", "dark"), s.theme, { it.replaceFirstChar(Char::uppercase) }) { v -> update { it.copy(theme = v) } }
        Chips(ACCENTS.indices.toList(), s.accent, { ACCENTS[it].first }) { v -> update { it.copy(accent = v) } }

        Section("Privacy")
        Note(
            "On this phone only: the AI model, chats, memories and settings.\n" +
                "Sent out when used: your email and password to Supabase; a short search query to Wikipedia, Wikidata, " +
                "MDN, GitHub or Brave; reply text to your vT Voice service when voice is on. " +
                "The model download comes from Hugging Face.",
        )
        OutlinedButton({ confirm = "chats" }) { Text("Clear conversations") }
        OutlinedButton({ confirm = "memories" }) { Text("Clear AI memories") }
        OutlinedButton({ confirm = "all" }) { Text("Erase all local data except the model") }

        Section("About")
        Info("App", "URUMI 4.0")
        Info("Version", "${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})")
        Info("AI model", "Liquid AI ${app.modelManager.spec.displayName}")
        Info("Engine", "llama.cpp v1.1.1")
    }

    when (confirm) {
        "delete" -> Confirm("Delete the AI Brain?", "Urumi cannot answer until you download it again.", "Delete", { confirm = null }) {
            app.chat.stop(); app.modelManager.deleteModel(); onBack()
        }
        "replace" -> Confirm(
            "Download a fresh copy?", "The current model is replaced only after the new one is verified.", "Download", { confirm = null },
        ) { app.chat.stop(); onDownload(); onBack() }
        "chats" -> Confirm("Clear all conversations?", "This cannot be undone.", "Clear", { confirm = null }) { app.chat.clearAll() }
        "memories" -> Confirm("Clear all memories?", "This cannot be undone.", "Clear", { confirm = null }) { app.memory.clear() }
        "all" -> Confirm("Erase local data?", "Chats, memories, cache, Brave key and settings.", "Erase", { confirm = null }) {
            app.eraseLocalData(); refresh++
        }
    }
}

@Composable
private fun AccountSection(app: UrumiApp) {
    Section("Account")
    val auth by app.auth.state.collectAsStateWithLifecycle()
    val problem = app.auth.configProblem
    val session = auth.session
    if (problem != null) {
        Note("Sign-in is off in this build. $problem")
    } else if (session != null) {
        Info("Email", session.email)
        Info("Status", "Signed in")
        Info("Email verified", if (session.verified) "Yes" else "No")
        var password by remember { mutableStateOf("") }
        PasswordField(password, "New password") { password = it }
        OutlinedButton({ app.auth.changePassword(password); password = "" }, enabled = password.length >= 6 && !auth.busy) {
            Text("Change password")
        }
        auth.info?.let { Note(it) }
        auth.error?.let { ErrorText(it) }
        OutlinedButton({ app.speech.stop(); app.chat.stop(); app.auth.signOut() }) { Text("Log out") }
        Note("Chats and memories stay on this phone after logging out. Clear them under Privacy.")
    }
}

@Composable
private fun AiSection(app: UrumiApp, s: AppSettings) {
    Section("AI configuration")
    Info("Model", "${app.modelManager.spec.displayName} ${app.modelManager.spec.quantization}")
    FloatSlider("Temperature", s.temperature, 0f..1.5f) { v -> app.settings.update { it.copy(temperature = v) } }
    IntSlider("Top-K", s.topK, 1..100) { v -> app.settings.update { it.copy(topK = v) } }
    FloatSlider("Top-P", s.topP, 0.1f..1f) { v -> app.settings.update { it.copy(topP = v) } }
    FloatSlider("Repetition penalty", s.repetitionPenalty, 1f..1.5f) { v -> app.settings.update { it.copy(repetitionPenalty = v) } }
    IntSlider("Maximum response length (tokens)", s.maxResponseTokens, 64..2048) { v -> app.settings.update { it.copy(maxResponseTokens = v) } }
    Text("Context size")
    Chips(listOf(0) + RamPlanner.CONTEXTS, s.contextSize, { if (it == 0) "Auto" else "$it" }) { v ->
        app.settings.update { it.copy(contextSize = v) }
        app.modelManager.applyResources()
    }
    TextButton({
        app.settings.update { it.copy(temperature = 0.1f, topK = 50, topP = 0.95f, repetitionPenalty = 1.05f, maxResponseTokens = 512) }
    }) { Text("Use recommended values") }
}

@Composable
private fun RamSection(app: UrumiApp, s: AppSettings) {
    Section("RAM budget")
    val plan = app.resources.plan(s, app.modelManager.modelBytes)
    fun set(value: Int) {
        app.settings.update { it.copy(ramBudgetMb = value) }
        app.modelManager.applyResources()
    }
    if (!plan.supported) ErrorText("This phone may not have enough memory for the model.")
    Info("Minimum / recommended / maximum", "${plan.minMb} / ${plan.recommendedMb} / ${plan.maxMb} MB")
    Info("Selected budget", "${plan.budgetMb} MB")
    Info("Estimated AI memory", "${plan.estimatedMb} MB")
    Info("Context this allows", "${plan.contextTokens} tokens")
    val presets = listOf(512, 768, 1024, 1536).filter { it in plan.minMb..plan.maxMb }
    Chips(presets, s.ramBudgetMb, { "$it MB" }, ::set)
    if (plan.maxMb > plan.minMb) IntSlider("Custom budget (MB)", plan.budgetMb, plan.minMb..plan.maxMb, ::set)
    SwitchRow("Automatic memory management", s.autoMemoryManagement) { on ->
        app.settings.update { it.copy(autoMemoryManagement = on) }
        app.modelManager.applyResources()
    }
    Note(
        "A larger budget lets Urumi keep a longer conversation in mind. It does not make answers smarter or faster, " +
            "and very large contexts are slower to process. Android cannot reserve RAM for an app: this sets how much the engine tries to use. " +
            "Automatic management shrinks the context when free memory is low and releases the model in the background.",
    )
}

@Composable
private fun PerformanceSection(app: UrumiApp) {
    Section("Performance")
    val live by produceState<Live?>(null) {
        while (true) {
            val memory = app.resources.memory()
            value = Live(
                app.resources.appMemoryMb(), memory.availMem / 1_048_576, memory.totalMem / 1_048_576,
                app.resources.cpuPercent(), app.engine.tokensPerSecond, app.engine.isLoaded,
            )
            delay(2000)
        }
    }
    live?.let {
        Info("App memory in use", "${it.appMb} MB")
        Info("Free device memory", "${it.freeMb} MB of ${it.totalMb} MB")
        Info("App CPU use", "${it.cpu}%")
        Info("Last speed", if (it.speed > 0) "%.1f tokens/s".format(it.speed) else "no answer yet")
        Info("Model status", if (it.loaded) "Loaded" else "Not in memory (loads when needed)")
    }
}

@Composable
private fun VoiceSection(app: UrumiApp, s: AppSettings) {
    Section("Voice (text to speech)")
    if (!app.voice.configured) {
        Note("Voice is off in this build: VT_VOICE_URL was not set when the APK was built.")
        return
    }
    val speech by app.speech.state.collectAsStateWithLifecycle()
    SwitchRow("Speak Urumi's replies", s.ttsEnabled) { on ->
        if (!on) app.speech.stop()
        app.settings.update { it.copy(ttsEnabled = on) }
    }
    Voices.ALL.forEach { voice ->
        val key = "preview:${voice.id}"
        val busy = speech.key == key && speech.phase != SpeechPhase.IDLE
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
            RadioButton(s.ttsVoiceId == voice.id, { app.settings.update { it.copy(ttsVoiceId = voice.id) } })
            Text(voice.name, Modifier.weight(1f))
            TextButton({
                if (busy) app.speech.stop() else app.speech.speak(key, "Hi, I'm ${voice.name}. This is how I sound.", voice.id)
            }) { Text(if (!busy) "Preview" else if (speech.phase == SpeechPhase.LOADING) "Loading… (stop)" else "Stop") }
        }
    }
    if (speech.key?.startsWith("preview:") == true) speech.error?.let { ErrorText(it) }
    Note("Needs internet. Up to ${VtVoiceClient.MAX_CHARS} characters of each reply are sent, to save your monthly quota.")
}

@Composable
private fun <T> Chips(options: List<T>, selected: T, label: (T) -> String, onSelect: (T) -> Unit) =
    Row(Modifier.horizontalScroll(rememberScrollState()), Arrangement.spacedBy(8.dp)) {
        options.forEach { FilterChip(it == selected, { onSelect(it) }, { Text(label(it)) }) }
    }

@Composable
private fun IntSlider(label: String, value: Int, range: IntRange, onDone: (Int) -> Unit) {
    var position by remember(value) { mutableFloatStateOf(value.toFloat()) }
    Info(label, "${position.roundToInt()}")
    Slider(
        position, { position = it }, valueRange = range.first.toFloat()..range.last.toFloat(),
        onValueChangeFinished = { onDone(position.roundToInt()) },
    )
}

@Composable
private fun FloatSlider(label: String, value: Float, range: ClosedFloatingPointRange<Float>, onDone: (Float) -> Unit) {
    var position by remember(value) { mutableFloatStateOf(value) }
    Info(label, "%.2f".format(position))
    Slider(position, { position = it }, valueRange = range, onValueChangeFinished = { onDone((position * 100).roundToInt() / 100f) })
}

private fun folderBytes(dir: File): Long = dir.walkBottomUp().filter { it.isFile }.sumOf { it.length() }
