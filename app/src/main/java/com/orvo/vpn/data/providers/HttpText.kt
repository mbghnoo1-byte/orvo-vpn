package com.orvo.vpn.data.providers

import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.URL

private const val MAX_RESPONSE_BYTES = 5 * 1024 * 1024
private const val MAX_REDIRECTS = 3

internal fun getText(url: String, maxBytes: Int = MAX_RESPONSE_BYTES): String {
    var currentUrl = url.trim()
    var redirects = 0
    while (true) {
        val parsed = validateHttpsUrl(currentUrl)
        val connection = (parsed.openConnection() as HttpURLConnection).apply {
            instanceFollowRedirects = false
            connectTimeout = 12_000
            readTimeout = 18_000
            setRequestProperty("User-Agent", "ORVO-VPN/1.0 Android")
            setRequestProperty("Accept", "text/plain,application/json,*/*")
        }
        try {
            connection.connect()
            val code = connection.responseCode
            if (code in 300..399) {
                val location = connection.getHeaderField("Location")?.trim()
                    ?: throw IllegalStateException("Redirect without Location")
                if (redirects >= MAX_REDIRECTS) {
                    throw IllegalStateException("Too many redirects")
                }
                currentUrl = URL(parsed, location).toString()
                redirects++
                continue
            }
            if (code !in 200..299) {
                throw IllegalStateException("HTTP $code")
            }
            val buffer = ByteArray(8192)
            val out = ByteArrayOutputStream()
            var total = 0
            connection.inputStream.use { input ->
                while (true) {
                    val read = input.read(buffer)
                    if (read == -1) break
                    total += read
                    if (total > maxBytes) {
                        throw IllegalStateException("Response exceeds size limit")
                    }
                    out.write(buffer, 0, read)
                }
            }
            return out.toString(Charsets.UTF_8.name())
        } finally {
            connection.disconnect()
        }
    }
}

internal fun validateHttpsUrl(rawUrl: String): URL {
    val parsed = URL(rawUrl)
    require(parsed.protocol.equals("https", ignoreCase = true)) {
        "يُسمح بروابط HTTPS فقط"
    }
    val host = parsed.host.orEmpty().trim()
    require(host.isNotBlank()) { "عنوان URL غير صالح" }
    val addresses = InetAddress.getAllByName(host)
    require(addresses.isNotEmpty()) { "تعذر حل عنوان الخادم" }
    addresses.forEach { addr ->
        val raw = addr.address
        val isCgnat = raw.size == 4 && (raw[0].toInt() and 0xFF) == 100 && (raw[1].toInt() and 0xC0) == 64
        require(
            !addr.isLoopbackAddress &&
                !addr.isSiteLocalAddress &&
                !addr.isLinkLocalAddress &&
                !addr.isAnyLocalAddress &&
                !addr.isMulticastAddress &&
                !isCgnat
        ) {
            "عنوان غير مسموح به"
        }
    }
    return parsed
}
