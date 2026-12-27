package com.orvo.vpn.vpn

import android.content.Context
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object DiagLogger {
    private const val FILE_NAME = "orvo_diag.log"
    private const val MAX_LINES = 150
    private val lock = Any()

    fun log(context: Context, tag: String, message: String) {
        val ts = SimpleDateFormat("HH:mm:ss", Locale.US).format(Date())
        val safeMsg = redact(message)
        val line = "[$ts] [$tag] $safeMsg"
        synchronized(lock) {
            runCatching {
                val file = File(context.applicationContext.cacheDir, FILE_NAME)
                val existing = if (file.exists()) file.readLines() else emptyList()
                val updated = (existing + line).takeLast(MAX_LINES)
                file.writeText(updated.joinToString("\n") + "\n")
            }
        }
    }

    fun readAll(context: Context): List<String> = synchronized(lock) {
        runCatching {
            val file = File(context.applicationContext.cacheDir, FILE_NAME)
            if (file.exists()) file.readLines().filter(String::isNotBlank) else emptyList()
        }.getOrDefault(emptyList())
    }

    fun clear(context: Context) = synchronized(lock) {
        runCatching {
            val file = File(context.applicationContext.cacheDir, FILE_NAME)
            if (file.exists()) file.delete()
        }
    }

    private fun redact(input: String): String {
        return input
            .replace(Regex("<(key|cert|ca|tls-auth|tls-crypt|auth-user-pass)>.*?</\\1>", RegexOption.DOT_MATCHES_ALL), "<$1>[REDACTED]</$1>")
            .replace(Regex("(username|password|pass|auth)\\s*[:=]\\s*\\S+", RegexOption.IGNORE_CASE), "$1=[REDACTED]")
            .replace("\n", " ")
            .take(300)
    }
}
