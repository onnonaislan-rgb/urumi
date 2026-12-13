package com.urumi.core.tts

import com.urumi.core.chat.Block
import com.urumi.core.chat.Markdown
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

data class Voice(val name: String, val id: String)

/** The vT Voice voices. The first one is the default. */
object Voices {
    val ALL = listOf(
        Voice("Sarah", "EXAVITQu4vr4xnSDxMaL"),
        Voice("Matilda", "XrExE9yKIg1WjnnlVkGX"),
        Voice("Alice", "Xb7hH8MSUJpSbSDYk0k2"),
        Voice("George", "JBFqnCBsd6RMkjVDRZzb"),
    )
    val DEFAULT = ALL.first()
    fun byId(id: String) = ALL.firstOrNull { it.id == id } ?: DEFAULT
}

/** Turns a chat reply into text worth reading aloud. */
fun speakableText(markdown: String): String =
    Markdown.parse(markdown).mapNotNull { block ->
        when (block) {
            is Block.Paragraph -> block.spans.joinToString("") { it.text }
            is Block.Heading -> block.spans.joinToString("") { it.text }
            is Block.Bullet -> block.spans.joinToString("") { it.text }
            is Block.Code -> null
        }
    }.joinToString("\n")
        .replace(Regex("\\[\\d+]"), "")
        .replace(Regex("https?://\\S+"), "")
        .trim()

/** Gets audio for a piece of text. Implemented by the vT Voice client. */
fun interface SpeechSynthesizer {
    suspend fun synthesize(text: String, voiceId: String): File
}

interface AudioPlayer {
    fun play(audio: File, onDone: () -> Unit, onError: (String) -> Unit)
    fun pause()
    fun resume()
    fun stop()
}

enum class SpeechPhase { IDLE, LOADING, PLAYING, PAUSED }

data class SpeechState(
    val phase: SpeechPhase = SpeechPhase.IDLE,
    /** Id of the message or preview being handled; kept after it ends so it can be replayed. */
    val key: String? = null,
    val error: String? = null,
)

/**
 * The only thing allowed to start audio, so two clips can never overlap.
 * Call every method from the same thread as [scope] (the main thread in the app).
 */
class SpeechController(
    private val synthesizer: SpeechSynthesizer,
    private val player: AudioPlayer,
    private val scope: CoroutineScope,
) {
    private data class Clip(val key: String, val text: String, val voiceId: String)

    private val _state = MutableStateFlow(SpeechState())
    val state: StateFlow<SpeechState> = _state.asStateFlow()

    private var job: Job? = null
    private var turn = 0
    private var last: Clip? = null
    private var lastAudio: File? = null

    fun speak(key: String, text: String, voiceId: String) {
        val clean = speakableText(text)
        if (clean.isEmpty()) return
        val clip = Clip(key, clean, voiceId)
        val reuse = lastAudio?.takeIf { clip == last && it.isFile }
        val mine = halt()
        last = clip
        lastAudio = reuse
        if (reuse != null) return start(mine, key, reuse)
        _state.value = SpeechState(SpeechPhase.LOADING, key)
        job = scope.launch {
            try {
                val audio = synthesizer.synthesize(clean, voiceId)
                if (mine != turn) return@launch
                lastAudio = audio
                start(mine, key, audio)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (mine == turn) _state.value = SpeechState(key = key, error = e.message ?: "Voice request failed")
            }
        }
    }

    fun pause() {
        if (_state.value.phase != SpeechPhase.PLAYING) return
        player.pause()
        _state.value = _state.value.copy(phase = SpeechPhase.PAUSED)
    }

    fun resume() {
        if (_state.value.phase != SpeechPhase.PAUSED) return
        player.resume()
        _state.value = _state.value.copy(phase = SpeechPhase.PLAYING)
    }

    fun stop() {
        halt()
        _state.value = SpeechState(key = last?.key)
    }

    fun replay() {
        val clip = last ?: return
        speak(clip.key, clip.text, clip.voiceId)
    }

    /** Cancels whatever is loading or playing and returns the new turn number. */
    private fun halt(): Int {
        job?.cancel()
        player.stop()
        return ++turn
    }

    private fun start(mine: Int, key: String, audio: File) {
        _state.value = SpeechState(SpeechPhase.PLAYING, key)
        player.play(
            audio,
            onDone = { if (mine == turn) _state.value = SpeechState(key = key) },
            onError = { if (mine == turn) _state.value = SpeechState(key = key, error = it) },
        )
    }
}
