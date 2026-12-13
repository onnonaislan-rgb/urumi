package com.urumi.core

import com.sun.net.httpserver.HttpServer
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.assertThrows
import org.junit.Before
import org.junit.Test
import java.io.File
import java.io.IOException
import java.net.InetSocketAddress
import java.nio.file.Files
import java.security.MessageDigest
import kotlin.random.Random

class ModelDownloaderTest {
    private val data = Random(1).nextBytes(600_000)
    private val sha = MessageDigest.getInstance("SHA-256").digest(data).joinToString("") { "%02x".format(it) }
    private lateinit var server: HttpServer
    private lateinit var dir: File
    private val ranges = mutableListOf<String?>()
    private var ignoreRange = false
    private var cutAfter = -1

    @Before fun setUp() {
        dir = Files.createTempDirectory("urumi").toFile()
        server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/redirect") { x ->
            x.responseHeaders.add("Location", "/file")
            x.sendResponseHeaders(302, -1)
            x.close()
        }
        server.createContext("/file") { x ->
            val range = x.requestHeaders.getFirst("Range")
            ranges += range
            val from = if (ignoreRange) 0 else range?.removePrefix("bytes=")?.removeSuffix("-")?.toInt() ?: 0
            if (from >= data.size) {
                x.responseHeaders.add("Content-Range", "bytes */${data.size}")
                x.sendResponseHeaders(416, -1)
            } else {
                if (from > 0) x.responseHeaders.add("Content-Range", "bytes $from-${data.size - 1}/${data.size}")
                x.sendResponseHeaders(if (from > 0) 206 else 200, (data.size - from).toLong())
                val count = if (cutAfter >= 0) cutAfter else data.size - from
                try {
                    x.responseBody.write(data, from, count)
                    x.responseBody.flush()
                } catch (_: IOException) {
                }
            }
            x.close()
        }
        server.start()
    }

    @After fun tearDown() {
        server.stop(0)
        dir.deleteRecursively()
    }

    private fun store(checksum: String = sha) = ModelStore(
        dir,
        ModelSpec("t", "q", "m.gguf", "http://127.0.0.1:${server.address.port}/redirect", checksum, data.size.toLong(), "lfm2"),
    )

    private val downloader = ModelDownloader(requireHttps = false)

    @Test fun downloadsVerifiesAndInstalls() {
        val s = store()
        assertEquals(DownloadResult.COMPLETED, downloader.download(s, { false }, { _, _ -> }))
        assertTrue(s.isInstalled())
        assertFalse(s.partFile.exists())
        assertArrayEquals(data, s.modelFile.readBytes())
    }

    @Test fun pauseKeepsPartAndResumeUsesRange() {
        val s = store()
        var seen = 0L
        val first = downloader.download(s, { seen > 100_000 }, { done, _ -> seen = done })
        assertEquals(DownloadResult.PAUSED, first)
        val partial = s.partialBytes()
        assertTrue(partial in 1 until data.size)
        assertFalse(s.isInstalled())

        assertEquals(DownloadResult.COMPLETED, downloader.download(s, { false }, { _, _ -> }))
        assertEquals("bytes=$partial-", ranges.last())
        assertArrayEquals(data, s.modelFile.readBytes())
    }

    @Test fun droppedConnectionCanBeResumed() {
        val s = store()
        cutAfter = 200_000
        assertThrows(IOException::class.java) { downloader.download(s, { false }, { _, _ -> }) }
        assertFalse(s.isInstalled())
        cutAfter = -1
        assertEquals(DownloadResult.COMPLETED, downloader.download(s, { false }, { _, _ -> }))
        assertArrayEquals(data, s.modelFile.readBytes())
    }

    @Test fun restartsWhenServerIgnoresRange() {
        val s = store()
        s.ensureDir()
        s.partFile.writeBytes(ByteArray(5_000) { 7 })
        ignoreRange = true
        downloader.download(s, { false }, { _, _ -> })
        assertArrayEquals(data, s.modelFile.readBytes())
    }

    @Test fun completePartIsVerifiedWithoutRedownload() {
        val s = store()
        s.ensureDir()
        s.partFile.writeBytes(data)
        assertEquals(DownloadResult.COMPLETED, downloader.download(s, { false }, { _, _ -> }))
        assertTrue(s.isInstalled())
    }

    @Test fun wrongChecksumIsDeletedAndOldModelSurvives() {
        val good = store()
        downloader.download(good, { false }, { _, _ -> })
        val bad = store("0".repeat(64))
        assertThrows(IOException::class.java) { downloader.download(bad, { false }, { _, _ -> }) }
        assertFalse(bad.partFile.exists())
        assertTrue(good.isInstalled())
    }

    @Test fun refusesWhenStorageIsFull() {
        val full = ModelDownloader(requireHttps = false, freeSpace = { 1000L })
        assertThrows(IOException::class.java) { full.download(store(), { false }, { _, _ -> }) }
    }

    @Test fun refusesPlainHttpByDefault() {
        assertThrows(IOException::class.java) { ModelDownloader().download(store(), { false }, { _, _ -> }) }
    }

    @Test fun recoversUnmarkedModelAndDeletes() {
        val s = store()
        s.ensureDir()
        s.modelFile.writeBytes(data)
        assertFalse(s.isInstalled())
        assertTrue(s.recoverUnmarked())
        assertTrue(s.isInstalled())
        s.deleteAll()
        assertFalse(s.modelFile.exists())
        assertFalse(s.isInstalled())
    }
}
