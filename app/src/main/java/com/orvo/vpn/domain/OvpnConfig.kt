package com.orvo.vpn.domain

import android.util.Base64

data class ParsedConfig(val config: String, val host: String, val port: Int, val protocol: String)

object OvpnConfig {
    private val remoteRegex = Regex("""^\s*remote\s+(\S+)(?:\s+(\d+))?(?:\s+(\S+))?""", RegexOption.MULTILINE)

    fun decode(value: String): String? = runCatching {
        val compact = value.filterNot(Char::isWhitespace)
        String(Base64.decode(compact, Base64.DEFAULT), Charsets.UTF_8)
    }.getOrNull()?.takeIf { it.contains("client") || it.contains("<ca>") || it.contains("remote ") }

    fun parse(text: String, username: String = "vpn", password: String = "vpn"): ParsedConfig {
        require(!username.contains('\n') && !username.contains('\r'))
        require(!password.contains('\n') && !password.contains('\r'))
        val sourceLines = text.lineSequence().map(String::trim).toList()
        val lines = mutableListOf<String>()
        var insideAuthBlock = false
        sourceLines.forEach { line ->
            if (line.startsWith("<auth-user-pass", ignoreCase = true)) {
                insideAuthBlock = true
            } else if (line.startsWith("</auth-user-pass", ignoreCase = true)) {
                insideAuthBlock = false
            } else if (!insideAuthBlock &&
                !line.startsWith("auth-user-pass", ignoreCase = true) &&
                !line.startsWith("block-outside-dns", ignoreCase = true)
            ) {
                if (line.isNotEmpty()) lines += line
            }
        }
        val safeText = lines.joinToString("\n")
        val remote = remoteRegex.find(safeText)
        val host = remote?.groupValues?.getOrNull(1)?.takeIf(String::isNotBlank)
            ?: error("ملف OpenVPN لا يحتوي على عنوان remote صالح")
        val port = remote?.groupValues?.getOrNull(2)?.toIntOrNull() ?: 1194
        val protocol = lines.firstOrNull { it.startsWith("proto ", ignoreCase = true) }
            ?.substringAfter(' ')?.trim()?.let(::normalizeProtocol)
            ?: remote?.groupValues?.getOrNull(3)?.let(::normalizeProtocol)
            ?: "UDP"
        val cipher = lines.firstOrNull { it.startsWith("cipher ", ignoreCase = true) }
            ?.substringAfter(' ')?.trim()
        if (lines.none { it.startsWith("data-ciphers ", ignoreCase = true) }) {
            lines += "data-ciphers AES-256-GCM:AES-128-GCM:CHACHA20-POLY1305${if (cipher?.contains("CBC", true) == true) ":$cipher" else ""}"
        }
        if (cipher?.contains("CBC", ignoreCase = true) == true &&
            lines.none { it.startsWith("data-ciphers-fallback ", ignoreCase = true) }
        ) {
            lines += "data-ciphers-fallback $cipher"
        }
        if (lines.none { it.startsWith("auth ", ignoreCase = true) }) lines += "auth SHA1"
        lines.removeAll { it.startsWith("<auth-user-pass", ignoreCase = true) || it.startsWith("</auth-user-pass", ignoreCase = true) }
        lines += listOf("<auth-user-pass>", username, password, "</auth-user-pass>")
        return ParsedConfig(lines.joinToString("\n") + "\n", host, port, protocol)
    }

    fun withEndpoint(config: String, host: String, port: Int, protocol: String): String {
        require(host.isNotBlank() && host.matches(Regex("[A-Za-z0-9.:_%+-]+"))) {
            "عنوان السيرفر غير صالح"
        }
        require(port in 1..65535) { "منفذ السيرفر غير صالح" }
        var replaced = false
        val remote = "remote $host $port ${if (protocol == "TCP") "tcp-client" else "udp"}"
        return config.lineSequence().map { line ->
            if (!replaced && line.trimStart().startsWith("remote ", ignoreCase = true)) {
                replaced = true
                remote
            } else {
                line
            }
        }.joinToString("\n")
    }

    private fun normalizeProtocol(value: String): String =
        if (value.startsWith("tcp", ignoreCase = true)) "TCP" else "UDP"
}
