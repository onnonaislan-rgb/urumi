package com.urumi.core.networking

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

data class HttpResponse(val code: Int, val body: String) {
    val ok get() = code in 200..299
}

fun interface Http {
    fun send(method: String, url: String, headers: Map<String, String>, body: String?): HttpResponse

    fun get(url: String, headers: Map<String, String> = emptyMap()) = send("GET", url, headers, null)
}

fun urlEncode(text: String): String = URLEncoder.encode(text, "UTF-8")

/** HTTPS only, no redirects to plain HTTP, bounded response size. */
class UrlHttp(private val maxBytes: Int = 1_500_000) : Http {
    override fun send(method: String, url: String, headers: Map<String, String>, body: String?): HttpResponse {
        if (!url.startsWith("https://")) throw IOException("Only HTTPS requests are allowed")
        val c = URL(url).openConnection() as HttpURLConnection
        try {
            c.requestMethod = method
            c.connectTimeout = 10_000
            c.readTimeout = 15_000
            // Wikimedia and GitHub require an identifying User-Agent.
            c.setRequestProperty("User-Agent", "Urumi/4.0 (Android local assistant)")
            headers.forEach { (k, v) -> c.setRequestProperty(k, v) }
            // Credentials must never follow a redirect to another host.
            if (headers.keys.any { it.equals("Authorization", true) || it.equals("apikey", true) || it.startsWith("X-", true) }) {
                c.instanceFollowRedirects = false
            }
            if (body != null) {
                c.doOutput = true
                c.setRequestProperty("Content-Type", "application/json")
                c.outputStream.use { it.write(body.toByteArray()) }
            }
            val code = c.responseCode
            val stream = if (code in 200..299) c.inputStream else c.errorStream
            val out = ByteArrayOutputStream()
            stream?.use { input ->
                val buffer = ByteArray(8192)
                while (out.size() < maxBytes) {
                    val n = input.read(buffer)
                    if (n < 0) break
                    out.write(buffer, 0, n)
                }
            }
            return HttpResponse(code, out.toString("UTF-8"))
        } finally {
            c.disconnect()
        }
    }
}
