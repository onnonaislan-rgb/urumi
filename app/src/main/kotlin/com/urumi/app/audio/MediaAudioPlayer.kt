package com.urumi.app.audio

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaPlayer
import com.urumi.core.tts.AudioPlayer
import java.io.File

/** One MediaPlayer at a time. Use from the main thread. */
class MediaAudioPlayer(context: Context) : AudioPlayer {
    /** Called when another app takes the audio output. */
    var onInterrupted: () -> Unit = {}

    private val audio = context.getSystemService(AudioManager::class.java)
    private val attributes = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_MEDIA)
        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
        .build()
    private val focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
        .setAudioAttributes(attributes)
        .setOnAudioFocusChangeListener { if (it < 0) onInterrupted() }
        .build()
    private var player: MediaPlayer? = null

    override fun play(audio: File, onDone: () -> Unit, onError: (String) -> Unit) {
        stop()
        val next = MediaPlayer()
        player = next
        try {
            next.setAudioAttributes(attributes)
            next.setDataSource(audio.absolutePath)
            next.setOnCompletionListener {
                stop()
                onDone()
            }
            next.setOnErrorListener { _, _, _ ->
                stop()
                audio.delete()
                onError("Could not play the audio")
                true
            }
            next.prepare()
            this.audio.requestAudioFocus(focus)
            next.start()
        } catch (e: Exception) {
            stop()
            audio.delete()
            onError("Could not play the audio")
        }
    }

    override fun pause() {
        player?.pause()
    }

    override fun resume() {
        audio.requestAudioFocus(focus)
        player?.start()
    }

    override fun stop() {
        player?.release()
        player = null
        audio.abandonAudioFocusRequest(focus)
    }
}
