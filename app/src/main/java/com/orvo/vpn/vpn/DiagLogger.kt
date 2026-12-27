package com.orvo.vpn.vpn

import android.content.Context
import java.io.File
import java.nio.file.Files
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object DiagLogger {
    private const val MAIN_FILE = "orvo_diag_main.log"
    private const val SVC_FILE = "orvo_diag_svc.log"
    private const val MAX_LINES = 150
    private const val MAX_BYTES = 128 * 1024L
    private val lock = Any()

    fun log(context: Context, tag: String, message: String) {
        val ts = SimpleDateFormat("HH:mm:ss", Locale.US).format(Date())
        val safeMsg = redact(message)
        val line = "[$ts] [$tag] $safeMsg"
        val fileName = if (tag == "svc") SVC_FILE else MAIN_FILE
        synchronized(lock) {
            runCatching {
                val dir = context.applicationContext.cacheDir
                val file = File(dir, fileName)
                if (Files.isSymbolicLink(file.toPath())) return
                if (file.exists() && !file.isFile) return
                val existing = if (file.exists()) file.readLines() else emptyList()
                val updated = (existing + line).takeLast(MAX_LINES / 2)
                val content = updated.joinToString("\n") + "\n"
                if (content.toByteArray(Charsets.UTF_8).size <= MAX_BYTES / 2) {
                    file.writeText(content)
                }
            }
        }
    }

    fun readAll(context: Context): List<String> = synchronized(lock) {
        runCatching {
            val dir = context.applicationContext.cacheDir
            val lines = listOf(MAIN_FILE, SVC_FILE).flatMap { name ->
                val file = File(dir, name)
                if (file.exists() && file.isFile && !Files.isSymbolicLink(file.toPath())) {
                    file.readLines().filter(String::isNotBlank)
                } else {
                    emptyList()
                }
            }
            lines.sortedBy { it.substringAfter('[').substringBefore(']') }.takeLast(MAX_LINES)
        }.getOrDefault(emptyList())
    }

    fun clear(context: Context) = synchronized(lock) {
        runCatching {
            val dir = context.applicationContext.cacheDir
            listOf(MAIN_FILE, SVC_FILE).forEach { name ->
                val file = File(dir, name)
                if (file.exists() && !Files.isSymbolicLink(file.toPath())) {
                    file.delete()
                }
            }
        }
    }

    fun redact(input: String): String {
        return input
            .replace(
                Regex("<(key|cert|ca|tls-auth|tls-crypt|tls-crypt-v2|extra-certs|pkcs12|auth-user-pass)>.*?</\\1>", RegexOption.DOT_MATCHES_ALL),
                "<$1>[REDACTED]</$1>"
            )
            .replace(
                Regex("(username|password|pass|passphrase|secret|auth|bearer|token)\\s*[:=]?\\s*\\S+", RegexOption.IGNORE_CASE),
                "$1=[REDACTED]"
            )
            .replace("\r", " ")
            .replace("\n", " ")
            .take(300)
    }
}
