package com.urumi.core

import com.urumi.core.settings.AppSettings
import com.urumi.core.tts.*
import java.io.File
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import org.junit.Assert.*
import org.junit.Test

private class FakePlayer : AudioPlayer {
    var playing: File? = null
    var starts = 0
    var done: () -> Unit = {}
    var paused = false
    override fun play(audio: File, onDone: () -> Unit, onError: (String) -> Unit) {
        assertNull("audio overlapped", playing)
        playing = audio; starts++; done = onDone
    }
    override fun pause() { paused = true }
    override fun resume() { paused = false }
    override fun stop() { playing = null }
}

class SpeechTest {
    private val audio = File.createTempFile("speech", ".mp3").apply { deleteOnExit() }
    private val scope = CoroutineScope(Job() + Dispatchers.Unconfined)
    private val player = FakePlayer()
    private var requests = 0
    private val pending = mutableListOf<CompletableDeferred<File>>()
    private val controller = SpeechController({ _, _ -> requests++; CompletableDeferred<File>().also { pending += it }.await() }, player, scope)

    @Test fun playsPausesResumesStopsAndReplaysFromCache() {
        controller.speak("a", "Hello", Voices.DEFAULT.id)
        assertEquals(SpeechPhase.LOADING, controller.state.value.phase)
        pending[0].complete(audio)
        assertEquals(SpeechPhase.PLAYING, controller.state.value.phase)
        controller.pause()
        assertTrue(player.paused)
        assertEquals(SpeechPhase.PAUSED, controller.state.value.phase)
        controller.resume()
        assertFalse(player.paused)
        controller.stop()
        assertNull(player.playing)
        controller.replay()
        assertEquals(1, requests)
        assertEquals(2, player.starts)
        player.done()
        assertEquals(SpeechPhase.IDLE, controller.state.value.phase)
        assertEquals("a", controller.state.value.key)
    }

    @Test fun newClipCancelsTheOldOne() {
        controller.speak("a", "one", Voices.DEFAULT.id)
        controller.speak("b", "two", Voices.DEFAULT.id)
        pending[0].complete(audio)
        assertEquals(0, player.starts)
        pending[1].complete(audio)
        assertEquals("b", controller.state.value.key)
        assertEquals(1, player.starts)
    }

    @Test fun errorsAreReportedNotThrown() {
        controller.speak("a", "one", Voices.DEFAULT.id)
        pending[0].completeExceptionally(java.io.IOException("Voice service returned HTTP 500"))
        assertEquals("Voice service returned HTTP 500", controller.state.value.error)
        assertEquals(SpeechPhase.IDLE, controller.state.value.phase)
    }

    @Test fun codeAndLinksAreNotReadAndDefaultsHold() {
        assertEquals("Title\nSee docs here.", speakableText("# Title\nSee **docs** here[1].\n```\ncode\n```"))
        val s = AppSettings()
        assertFalse(s.ttsEnabled)
        assertEquals("Sarah", Voices.byId(s.ttsVoiceId).name)
        assertEquals(Voices.DEFAULT.id, AppSettings.fromJson("""{"ttsVoiceId":"nope"}""").ttsVoiceId)
        assertEquals("George", Voices.byId(AppSettings.fromJson(s.copy(ttsVoiceId = Voices.ALL[3].id).toJson()).ttsVoiceId).name)
    }
}
