package com.orvo.vpn.domain

import android.util.Base64

data class ParsedConfig(val config: String, val host: String, val port: Int, val protocol: String)

object OvpnConfig {
    private const val MAX_CONFIG_CHARS = 512 * 1024
    private val remoteRegex = Regex("""^\s*remote\s+(\S+)(?:\s+(\d+))?(?:\s+(\S+))?""", RegexOption.MULTILINE)
    private val hostRegex = Regex("""^[A-Za-z0-9._:-]+$""")

    private val blockedDirectives = setOf(
        "script-security", "up", "down", "ipchange", "route-up", "route-pre-down",
        "client-connect", "client-disconnect", "auth-user-pass-verify", "learn-address",
        "tls-verify", "plugin", "setenv", "setenv-safe", "cd", "chroot", "management", "config",
        "writepid", "log", "log-append", "status", "daemon", "inetd", "askpass",
        "crl-verify", "dh", "extra-certs", "pkcs12", "secret", "http-proxy-user-pass",
        "verify-client-cert", "block-outside-dns", "block-ipv6"
    )

    private val inlineOnlyDirectives = setOf("ca", "cert", "key", "tls-auth", "tls-crypt", "tls-crypt-v2")

    fun decode(value: String): String? {
        if (value.length > MAX_CONFIG_CHARS * 2) return null
        return runCatching {
            val compact = value.filterNot(Char::isWhitespace)
            String(Base64.decode(compact, Base64.DEFAULT), Charsets.UTF_8)
        }.getOrNull()
            ?.takeIf { it.length <= MAX_CONFIG_CHARS && (it.contains("client") || it.contains("<ca>") || it.contains("remote ")) }
    }

    fun parse(text: String, username: String = "vpn", password: String = "vpn"): ParsedConfig {
        require(text.length <= MAX_CONFIG_CHARS) { "حجم ملف OpenVPN يتجاوز الحد المسموح" }
        require(!username.contains('\n') && !username.contains('\r')) { "اسم مستخدم غير صالح" }
        require(!password.contains('\n') && !password.contains('\r')) { "كلمة مرور غير صالحة" }

        val sourceLines = text.lineSequence().map(String::trim).toList()
        val lines = mutableListOf<String>()
        var insideAuthBlock = false
        var insideXmlTag = false

        sourceLines.forEach { rawLine ->
            val line = rawLine.replace("\u0000", "")
            if (line.startsWith("<auth-user-pass", ignoreCase = true)) {
                insideAuthBlock = true
                return@forEach
            }
            if (line.startsWith("</auth-user-pass", ignoreCase = true)) {
                insideAuthBlock = false
                return@forEach
            }
            if (insideAuthBlock || line.isEmpty()) return@forEach

            if (line.startsWith("<") && !line.startsWith("</")) {
                insideXmlTag = true
                lines += line
                return@forEach
            }
            if (line.startsWith("</")) {
                insideXmlTag = false
                lines += line
                return@forEach
            }
            if (insideXmlTag) {
                lines += line
                return@forEach
            }

            if (line.startsWith("#") || line.startsWith(";")) return@forEach

            val directive = line.substringBefore(' ').substringBefore('\t').lowercase()
            if (directive == "auth-user-pass") return@forEach
            if (directive in blockedDirectives || directive.startsWith("management-")) return@forEach
            if (directive in inlineOnlyDirectives) return@forEach

            lines += line
        }

        val safeText = lines.joinToString("\n")
        val remote = remoteRegex.find(safeText)
        val host = remote?.groupValues?.getOrNull(1)?.trim()?.takeIf {
            it.isNotBlank() && hostRegex.matches(it)
        } ?: error("ملف OpenVPN لا يحتوي على عنوان remote صالح")
        val port = remote?.groupValues?.getOrNull(2)?.toIntOrNull()?.takeIf { it in 1..65535 } ?: 1194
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

        lines += listOf("<auth-user-pass>", username, password, "</auth-user-pass>")
        return ParsedConfig(lines.joinToString("\n") + "\n", host, port, protocol)
    }

    fun applyNetworkOptions(
        config: String,
        dns: DnsOption,
        ipv6LeakProtection: Boolean,
        mtuOption: MtuOption
    ): Pair<String, List<String>> {
        val applied = mutableListOf<String>()
        val lines = config.lineSequence()
            .map(String::trim)
            .filter { line ->
                line.isNotEmpty() &&
                    !line.startsWith("block-outside-dns", ignoreCase = true) &&
                    !line.startsWith("block-ipv6", ignoreCase = true) &&
                    !(mtuOption != MtuOption.AUTO && line.startsWith("tun-mtu ", ignoreCase = true)) &&
                    !(dns != DnsOption.AUTO && line.startsWith("dhcp-option DNS", ignoreCase = true)) &&
                    !(ipv6LeakProtection && (line.startsWith("route-ipv6", ignoreCase = true) || line.startsWith("ifconfig-ipv6", ignoreCase = true)))
            }
            .toMutableList()

        if (lines.none { it.startsWith("redirect-gateway", ignoreCase = true) }) {
            lines += "redirect-gateway def1"
            applied += "redirect-gateway def1"
        }
        if (dns != DnsOption.AUTO || lines.none { it.startsWith("dhcp-option DNS", ignoreCase = true) }) {
            lines += "dhcp-option DNS ${dns.primary}"
            lines += "dhcp-option DNS ${dns.secondary}"
            applied += "DNS=${dns.primary},${dns.secondary}"
        }
        if (mtuOption != MtuOption.AUTO) {
            val safeMtu = mtuOption.mtu.coerceIn(1200, 1500)
            lines += "tun-mtu $safeMtu"
            applied += "tun-mtu=$safeMtu"
        }
        if (ipv6LeakProtection) {
            lines += "pull-filter ignore \"route-ipv6\""
            lines += "pull-filter ignore \"ifconfig-ipv6\""
            applied += "ipv6-pull-filter"
        }
        return (lines.joinToString("\n") + "\n") to applied
    }

    fun withEndpoint(config: String, host: String, port: Int, protocol: String): String {
        require(host.isNotBlank() && hostRegex.matches(host)) { "عنوان السيرفر غير صالح" }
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
