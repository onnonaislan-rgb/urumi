package com.urumi.app

import android.app.Application
import android.content.ComponentCallbacks2
import com.urumi.app.audio.MediaAudioPlayer
import com.urumi.app.authentication.AuthManager
import com.urumi.app.inference.InferenceEngine
import com.urumi.app.models.ModelManager
import com.urumi.app.performance.DeviceResourceManager
import com.urumi.app.settings.SettingsManager
import com.urumi.app.storage.SecretStore
import com.urumi.core.chat.ChatManager
import com.urumi.core.chat.ChatState
import com.urumi.core.chat.ConversationStore
import com.urumi.core.chat.Role
import com.urumi.core.memory.MemoryStore
import com.urumi.core.networking.UrlHttp
import com.urumi.core.research.ResearchManager
import com.urumi.core.tts.SpeechController
import com.urumi.core.tts.VtVoiceClient
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/** Creates and connects the parts of the app. */
class UrumiApp : Application() {
    private val scope = MainScope()

    val engine = InferenceEngine()
    lateinit var settings: SettingsManager
    lateinit var secrets: SecretStore
    lateinit var resources: DeviceResourceManager
    lateinit var modelManager: ModelManager
    lateinit var memory: MemoryStore
    lateinit var research: ResearchManager
    lateinit var chat: ChatManager
    lateinit var auth: AuthManager
    lateinit var voice: VtVoiceClient
    lateinit var speech: SpeechController

    /** Kept in memory so that the Keystore is not read on every search. */
    @Volatile var braveKey: String = ""
        private set

    override fun onCreate() {
        super.onCreate()
        settings = SettingsManager(this, scope)
        secrets = SecretStore(this)
        resources = DeviceResourceManager(this)
        modelManager = ModelManager(this, engine, settings, resources)
        memory = MemoryStore(File(filesDir, "memory.json"))
        research = ResearchManager(UrlHttp(), File(filesDir, "research"), { braveKey }, resources::isOnline)
        chat = ChatManager(
            engine, ConversationStore(File(filesDir, "chats")), memory, research,
            { settings.current }, CoroutineScope(SupervisorJob() + Dispatchers.Default),
        )
        auth = AuthManager(BuildConfig.SUPABASE_URL, BuildConfig.SUPABASE_ANON_KEY, secrets, scope)
        voice = VtVoiceClient(BuildConfig.VT_VOICE_URL, File(cacheDir, "tts"))
        val player = MediaAudioPlayer(this)
        speech = SpeechController(voice, player, scope)
        player.onInterrupted = { speech.pause() }

        chat.load()
        scope.launch(Dispatchers.IO) { braveKey = secrets.get("brave").orEmpty() }
        scope.launch { speakNewReplies() }
        modelManager.initialize()
    }

    fun setBraveKey(key: String) {
        braveKey = key.trim()
        secrets.put("brave", braveKey)
    }

    /** Reads a reply aloud once it is complete, if voice is switched on. */
    private suspend fun speakNewReplies() {
        var previous: ChatState = chat.state.value
        chat.state.collect { now ->
            if (now.busy && !previous.busy) speech.stop()
            if (!now.busy && !previous.busy && now.current.id != previous.current.id) speech.stop()
            if (!now.busy && previous.busy) {
                val reply = now.current.messages.lastOrNull()
                val s = settings.current
                if (s.ttsEnabled && voice.configured && reply?.role == Role.ASSISTANT && reply.note?.contains("Stopped") != true) {
                    speech.speak(reply.id, reply.text, s.ttsVoiceId)
                }
            }
            previous = now
        }
    }

    fun eraseLocalData() {
        speech.stop()
        chat.clearAll()
        memory.clear()
        research.clearCache()
        voice.clearCache()
        setBraveKey("")
        settings.update { com.urumi.core.settings.AppSettings() }
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level >= ComponentCallbacks2.TRIM_MEMORY_BACKGROUND && settings.current.autoMemoryManagement && !chat.state.value.busy) {
            modelManager.releaseMemory()
        }
    }
}
