package com.orvo.vpn.data.providers

import java.net.HttpURLConnection
import java.net.URL

internal fun getText(url: String): String {
    val connection = URL(url).openConnection() as HttpURLConnection
    try {
        connection.connectTimeout = 12_000
        connection.readTimeout = 18_000
        connection.setRequestProperty("User-Agent", "ORVO-VPN/1.0 Android")
        connection.setRequestProperty("Accept", "text/plain,application/json,*/*")
        connection.connect()
        if (connection.responseCode !in 200..299) {
            throw IllegalStateException("HTTP ${connection.responseCode} from $url")
        }
        return connection.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
    } finally {
        connection.disconnect()
    }
}
