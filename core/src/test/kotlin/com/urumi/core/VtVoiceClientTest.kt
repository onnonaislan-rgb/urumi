package com.urumi.core

import com.sun.net.httpserver.HttpServer
import com.urumi.core.tts.VtVoiceClient
import java.io.IOException
import java.net.InetSocketAddress
import java.nio.file.Files
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class VtVoiceClientTest {
    @Test fun sendsTheConsoleRequestCachesAndReportsErrors() = runBlocking {
        val bodies = mutableListOf<String>()
        var status = 200
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/tts") { x ->
            assertEquals("POST", x.requestMethod)
            assertEquals("application/json", x.requestHeaders.getFirst("Content-Type"))
            bodies += x.requestBody.readBytes().decodeToString()
            val reply = if (status == 200) "ID3audio" else """{"error":"quota_exceeded","details":"0 characters left"}"""
            x.responseHeaders.add("Content-Type", if (status == 200) "audio/mpeg" else "application/json")
            x.sendResponseHeaders(status, reply.length.toLong())
            x.responseBody.write(reply.toByteArray())
            x.close()
        }
        server.start()
        val dir = Files.createTempDirectory("tts").toFile()
        try {
            val client = VtVoiceClient("http://127.0.0.1:${server.address.port}/", dir, requireHttps = false)
            val first = client.synthesize("Hello", "EXAVITQu4vr4xnSDxMaL")
            assertEquals("ID3audio", first.readText())
            assertEquals("""{"voice_id":"EXAVITQu4vr4xnSDxMaL","text":"Hello"}""", bodies.single())
            assertEquals(first, client.synthesize("Hello", "EXAVITQu4vr4xnSDxMaL"))
            assertEquals(1, bodies.size)
            status = 429
            val error = runCatching { client.synthesize("Again", "x") }.exceptionOrNull()
            assertTrue(error is IOException && error.message!!.contains("429. quota_exceeded 0 characters left"))
            assertTrue(runCatching { VtVoiceClient("", dir).synthesize("a", "b") }.isFailure)
            assertTrue(runCatching { VtVoiceClient("http://example.com", dir).synthesize("a", "b") }.isFailure)
            val long = "One. ".repeat(400)
            assertTrue(VtVoiceClient.clip(long).length <= 1000 && VtVoiceClient.clip(long).endsWith("."))
        } finally {
            server.stop(0)
            dir.deleteRecursively()
        }
    }
}
