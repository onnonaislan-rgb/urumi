package com.urumi.core.tts

import com.google.gson.JsonParser
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Client for the vT Voice Worker. The request matches the Worker's own console:
 * POST /tts with {"voice_id": ..., "text": ...}; the reply is audio, errors are {"error", "details"}.
 */
class VtVoiceClient(
    baseUrl: String,
    private val cacheDir: File,
    private val requireHttps: Boolean = true,
    private val io: CoroutineDispatcher = Dispatchers.IO,
) : SpeechSynthesizer {
    private val endpoint = baseUrl.trim().trimEnd('/')

    val configured get() = endpoint.isNotEmpty()

    override suspend fun synthesize(text: String, voiceId: String): File = withContext(io) {
        if (!configured) throw IOException("The voice service address was not set when this APK was built.")
        if (requireHttps && !endpoint.startsWith("https://")) throw IOException("The voice service address must use HTTPS")
        val clipped = clip(text)
        val file = File(cacheDir, hash("$voiceId|$clipped") + ".mp3")
        if (file.isFile && file.length() > 0) return@withContext file

        val c = URL("$endpoint/tts").openConnection() as HttpURLConnection
        try {
            c.requestMethod = "POST"
            c.connectTimeout = 10_000
            c.readTimeout = 45_000
            c.doOutput = true
            c.instanceFollowRedirects = false
            c.setRequestProperty("Content-Type", "application/json")
            val body = com.google.gson.Gson().toJson(mapOf("voice_id" to voiceId, "text" to clipped))
            c.outputStream.use { it.write(body.toByteArray()) }
            val code = c.responseCode
            if (code !in 200..299) {
                val raw = c.errorStream?.use { it.readBytes().decodeToString() }.orEmpty()
                val json = runCatching { JsonParser.parseString(raw).asJsonObject }.getOrNull()
                fun field(name: String) = json?.get(name)?.let { if (it.isJsonPrimitive) it.asString else it.toString() }
                val detail = listOfNotNull(field("error"), field("details")).joinToString(" ").take(200)
                throw IOException("Voice service error $code. $detail".trim())
            }
            if (c.contentType.orEmpty().contains("json")) throw IOException("The voice service did not return audio")
            cacheDir.mkdirs()
            val temp = File(cacheDir, file.name + ".part")
            var size = 0L
            c.inputStream.use { input ->
                temp.outputStream().use { output ->
                    val buffer = ByteArray(16 * 1024)
                    while (true) {
                        val n = input.read(buffer)
                        if (n < 0) break
                        size += n
                        if (size > MAX_AUDIO_BYTES) throw IOException("The audio reply was too large")
                        output.write(buffer, 0, n)
                    }
                }
            }
            if (size == 0L || !temp.renameTo(file)) throw IOException("The voice service returned no audio")
            trim()
            file
        } finally {
            c.disconnect()
        }
    }

    fun clearCache() {
        cacheDir.listFiles().orEmpty().forEach { it.delete() }
    }

    private fun trim() {
        cacheDir.listFiles().orEmpty().sortedByDescending { it.lastModified() }.drop(MAX_CLIPS).forEach { it.delete() }
    }

    private fun hash(value: String) =
        MessageDigest.getInstance("SHA-256").digest(value.toByteArray()).joinToString("") { "%02x".format(it) }

    companion object {
        /** Long replies are cut at a sentence end to protect the service's monthly character quota. */
        const val MAX_CHARS = 1000
        private const val MAX_CLIPS = 30
        private const val MAX_AUDIO_BYTES = 8_000_000L

        fun clip(text: String): String {
            if (text.length <= MAX_CHARS) return text
            val head = text.take(MAX_CHARS)
            val end = head.indexOfLast { it in ".!?।\n" }
            return if (end > MAX_CHARS / 2) head.take(end + 1) else head
        }
    }
}
