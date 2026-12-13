package com.urumi.core

import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

enum class DownloadResult { COMPLETED, PAUSED }

/**
 * Blocking, resumable download. Call from a background thread.
 * Pausing keeps the .part file; the next call continues it with an HTTP Range request.
 */
class ModelDownloader(
    private val requireHttps: Boolean = true,
    private val freeSpace: (java.io.File) -> Long = { it.usableSpace },
) {
    fun download(
        store: ModelStore,
        shouldPause: () -> Boolean,
        onProgress: (done: Long, total: Long) -> Unit,
        onVerifying: () -> Unit = {},
    ): DownloadResult {
        store.ensureDir()
        var restarted = false
        while (true) {
            if (shouldPause()) return DownloadResult.PAUSED
            var existing = store.partialBytes()
            val connection = open(store.spec.url, existing)
            try {
                val code = connection.responseCode
                if (code == 416 && existing > 0) {
                    // Either the .part is already complete, or it no longer fits the remote file.
                    val total = connection.getHeaderField("Content-Range")?.substringAfter('/')?.toLongOrNull()
                    if (total == existing) return finish(store, onVerifying)
                    if (restarted) throw IOException("The server rejected the download range")
                    restarted = true
                    store.discardPartial()
                    continue
                }
                val total: Long
                when (code) {
                    206 -> {
                        val range = connection.getHeaderField("Content-Range").orEmpty()
                        val start = range.substringAfter("bytes ").substringBefore('-').toLongOrNull()
                        total = range.substringAfter('/').toLongOrNull() ?: -1L
                        if (start != existing || total <= 0) throw IOException("The server sent an unexpected range")
                    }
                    200 -> {
                        existing = 0 // server ignored the Range header: start over
                        total = connection.contentLengthLong
                    }
                    else -> throw IOException("Download failed: server returned HTTP $code")
                }
                if (total <= 0) throw IOException("The server did not report the file size")
                if (freeSpace(store.partFile.parentFile!!) < total - existing + SPACE_MARGIN) {
                    throw IOException("Not enough free storage. Free about ${(total - existing) / 1_000_000 + 50} MB and retry.")
                }

                var done = existing
                onProgress(done, total)
                connection.inputStream.use { input ->
                    FileOutputStream(store.partFile, existing > 0).use { output ->
                        val buffer = ByteArray(1 shl 16)
                        while (done < total) {
                            if (shouldPause()) return DownloadResult.PAUSED
                            val n = input.read(buffer)
                            if (n < 0) break
                            output.write(buffer, 0, n)
                            done += n
                            onProgress(done, total)
                        }
                    }
                }
                if (done != total) throw IOException("The connection dropped. Resume to continue.")
                return finish(store, onVerifying)
            } finally {
                connection.disconnect()
            }
        }
    }

    private fun finish(store: ModelStore, onVerifying: () -> Unit): DownloadResult {
        onVerifying()
        store.install()
        return DownloadResult.COMPLETED
    }

    /** Follows redirects by hand so the Range header is always kept and HTTPS is enforced. */
    private fun open(start: String, offset: Long): HttpURLConnection {
        var url = URL(start)
        repeat(MAX_REDIRECTS) {
            if (requireHttps && url.protocol != "https") throw IOException("Refusing a non-HTTPS download")
            val c = url.openConnection() as HttpURLConnection
            c.instanceFollowRedirects = false
            c.connectTimeout = 20_000
            c.readTimeout = 30_000
            c.setRequestProperty("User-Agent", "Urumi/4.0")
            c.setRequestProperty("Accept-Encoding", "identity")
            if (offset > 0) c.setRequestProperty("Range", "bytes=$offset-")
            if (c.responseCode !in listOf(301, 302, 303, 307, 308)) return c
            val location = c.getHeaderField("Location")
            c.disconnect()
            url = URL(url, location ?: throw IOException("Redirect without a location"))
        }
        throw IOException("Too many redirects")
    }

    private companion object {
        const val MAX_REDIRECTS = 8
        const val SPACE_MARGIN = 50_000_000L
    }
}
