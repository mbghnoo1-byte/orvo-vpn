package com.orvo.vpn.data.providers

import android.util.Base64
import com.orvo.vpn.domain.OvpnConfig
import com.orvo.vpn.domain.Server
import java.net.InetAddress
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class VpnGateProvider(private val urls: List<String> = listOf(DEFAULT_URL)) : ServerProvider {
    override val label: String = "VPN Gate"

    override suspend fun load(): List<Server> = withContext(Dispatchers.IO) {
        val failures = mutableListOf<String>()
        for (url in urls.distinct().filter(String::isNotBlank)) {
            try {
                require(url.startsWith("https://", true)) { "VPN Gate mirrors must use HTTPS" }
                val servers = parse(getText(url))
                if (servers.isNotEmpty()) return@withContext servers
                failures += "$url returned no usable servers"
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (exception: Exception) {
                failures += "$url: ${exception.message ?: exception.javaClass.simpleName}"
            }
        }
        throw IllegalStateException(failures.joinToString("; ").ifBlank { "No VPN Gate URLs configured" })
    }

    fun parse(csv: String): List<Server> {
        val rows = csv.lineSequence()
            .map { it.trim().removePrefix("\uFEFF") }
            .filter { it.isNotBlank() && !it.startsWith("*vpn_servers") }
            .toList()
        val headerLine = rows.firstOrNull { it.startsWith("#") } ?: return emptyList()
        val headers = parseCsvRow(headerLine.removePrefix("#")).map(String::trim)
        val hostIndex = headers.indexOfFirst { it.equals("HostName", true) }
        val ipIndex = headers.indexOfFirst { it.equals("IP", true) }
        val configIndex = headers.indexOfFirst { it.equals("OpenVPN_ConfigData_Base64", true) }
        if (configIndex < 0) return emptyList()

        return rows.asSequence()
            .filterNot { it.startsWith("#") || it.startsWith("*") }
            .mapNotNull { line ->
                val values = parseCsvRow(line)
                if (values.size < headers.size) return@mapNotNull null
                val fields = headers.indices.associate { headers[it].lowercase() to values[it] }
                val rawConfig = fields["openvpn_configdata_base64"].orEmpty()
                if (rawConfig.isBlank()) return@mapNotNull null
                val decoded = runCatching {
                    val bytes = Base64.decode(rawConfig.filterNot(Char::isWhitespace), Base64.DEFAULT)
                    String(bytes, Charsets.UTF_8)
                }.getOrNull() ?: return@mapNotNull null
                val hostname = hostIndex.takeIf { it >= 0 }?.let(values::get).orEmpty()
                val ip = ipIndex.takeIf { it >= 0 }?.let(values::get).orEmpty()
                val endpoint = ip.takeIf(::isIpAddress) ?: hostname.takeIf(String::isNotBlank) ?: return@mapNotNull null
                val parsed = runCatching { OvpnConfig.parse(decoded) }.getOrNull() ?: return@mapNotNull null
                val speedRaw = fields["speed"]?.toDoubleOrNull() ?: 0.0
                if (speedRaw <= 0.0) return@mapNotNull null
                val code = fields["countryshort"]?.uppercase().orEmpty()
                val country = fields["countrylong"].orEmpty().ifBlank { code }
                val uptimeRaw = fields["uptime"]?.toDoubleOrNull() ?: 0.0
                Server(
                    id = "gate-${endpoint}-${parsed.port}",
                    name = hostname.ifBlank { endpoint },
                    country = country,
                    countryCode = code,
                    protocol = parsed.protocol,
                    host = endpoint,
                    port = parsed.port,
                    sourceLabel = label,
                    config = OvpnConfig.withEndpoint(parsed.config, endpoint, parsed.port, parsed.protocol),
                    speedMbps = speedRaw / 1_000_000.0,
                    pingMs = fields["ping"]?.toLongOrNull()?.coerceAtLeast(0) ?: 0,
                    sessions = fields["numvpnsessions"]?.toIntOrNull()?.coerceAtLeast(0) ?: 0,
                    uptimeHours = uptimeRaw / 3_600_000.0,
                    score = fields["score"]?.toLongOrNull() ?: 0
                )
            }
            .distinctBy(Server::id)
            .toList()
    }

    private fun isIpAddress(value: String): Boolean {
        if (value.isBlank()) return false
        return runCatching {
            val address = InetAddress.getByName(value)
            address.hostAddress.equals(value, ignoreCase = true)
        }.getOrDefault(false)
    }

    private fun parseCsvRow(line: String): List<String> {
        val fields = mutableListOf<String>()
        val value = StringBuilder()
        var quoted = false
        var index = 0
        while (index < line.length) {
            val char = line[index]
            when {
                char == '"' && quoted && index + 1 < line.length && line[index + 1] == '"' -> {
                    value.append('"')
                    index++
                }
                char == '"' -> quoted = !quoted
                char == ',' && !quoted -> {
                    fields += value.toString()
                    value.setLength(0)
                }
                else -> value.append(char)
            }
            index++
        }
        fields += value.toString()
        return fields
    }

    companion object {
        const val DEFAULT_URL = "https://www.vpngate.net/api/iphone/"
    }
}
