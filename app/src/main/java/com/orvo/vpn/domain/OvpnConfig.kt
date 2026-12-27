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
            val extraCipher = if (cipher != null && !cipher.equals("AES-128-CBC", true)) ":$cipher" else ""
            lines += "data-ciphers AES-256-GCM:AES-128-GCM:CHACHA20-POLY1305:AES-128-CBC$extraCipher"
        }
        if (lines.none { it.startsWith("data-ciphers-fallback ", ignoreCase = true) }) {
            lines += "data-ciphers-fallback ${cipher ?: "AES-128-CBC"}"
        }
        if (lines.none { it.startsWith("auth ", ignoreCase = true) }) lines += "auth SHA1"
        lines.removeAll { it.startsWith("<auth-user-pass", ignoreCase = true) || it.startsWith("</auth-user-pass", ignoreCase = true) }
        lines += listOf("<auth-user-pass>", username, password, "</auth-user-pass>")
        return ParsedConfig(lines.joinToString("\n") + "\n", host, port, protocol)
    }

    fun applyNetworkOptions(
        config: String,
        dns: DnsOption,
        ipv6LeakProtection: Boolean,
        mtu: Int
    ): String {
        val lines = config.lineSequence()
            .map(String::trim)
            .filter { line ->
                line.isNotEmpty() &&
                    !line.startsWith("block-outside-dns", ignoreCase = true) &&
                    !line.startsWith("tun-mtu ", ignoreCase = true) &&
                    !line.startsWith("mssfix ", ignoreCase = true) &&
                    !line.startsWith("block-ipv6", ignoreCase = true) &&
                    (dns == DnsOption.AUTO || !line.startsWith("dhcp-option DNS", ignoreCase = true))
            }
            .toMutableList()

        if (lines.none { it.startsWith("redirect-gateway", ignoreCase = true) }) {
            lines += "redirect-gateway def1"
        }
        if (dns != DnsOption.AUTO || lines.none { it.startsWith("dhcp-option DNS", ignoreCase = true) }) {
            lines += "dhcp-option DNS ${dns.primary}"
            lines += "dhcp-option DNS ${dns.secondary}"
        }
        val safeMtu = mtu.coerceIn(1200, 1500)
        lines += "tun-mtu $safeMtu"
        lines += "mssfix ${(safeMtu - 40).coerceAtLeast(1100)}"
        if (ipv6LeakProtection) {
            lines += "block-ipv6"
        }
        return lines.joinToString("\n") + "\n"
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
