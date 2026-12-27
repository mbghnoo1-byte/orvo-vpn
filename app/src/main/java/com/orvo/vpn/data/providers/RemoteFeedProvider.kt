package com.orvo.vpn.data.providers

import android.util.Base64
import com.orvo.vpn.domain.OvpnConfig
import com.orvo.vpn.domain.Server
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

class RemoteFeedProvider(private val url: String) : ServerProvider {
    override val label: String = "Remote JSON"

    override suspend fun load(): List<Server> = withContext(Dispatchers.IO) {
        require(url.startsWith("https://", true)) {
            "رابط الخلاصة يجب أن يبدأ بـ https://"
        }
        val data = JSONArray(getText(url))
        buildList {
            for (index in 0 until data.length()) {
                val item = data.optJSONObject(index) ?: continue
                if (!item.optBoolean("enabled", true)) continue
                val config = readConfig(item)
                val username = item.optString("username", "")
                val password = item.optString("password", "")
                val parsed = runCatching {
                    OvpnConfig.parse(config, username.ifBlank { "vpn" }, password.ifBlank { "vpn" })
                }.getOrNull() ?: continue
                val host = item.optString("host", parsed.host).ifBlank { parsed.host }
                val port = item.optInt("port", parsed.port).takeIf { it in 1..65535 } ?: parsed.port
                val protocol = item.optString("protocol", parsed.protocol).uppercase()
                    .let { if (it.startsWith("TCP")) "TCP" else "UDP" }
                add(
                    Server(
                        id = item.optString("id").ifBlank { "remote-$index-$host" },
                        name = item.optString("name").ifBlank { host },
                        country = item.optString("country").ifBlank { "غير محدد" },
                        countryCode = item.optString("countryCode").uppercase(),
                        protocol = protocol,
                        host = host,
                        port = port,
                        sourceLabel = item.optString("sourceLabel").ifBlank { label },
                        tier = item.optString("tier").ifBlank { "free" },
                        username = username.ifBlank { "vpn" },
                        password = password.ifBlank { "vpn" },
                        config = OvpnConfig.withEndpoint(parsed.config, host, port, protocol)
                    )
                )
            }
        }
    }

    private fun readConfig(item: JSONObject): String {
        val encoded = item.optString("ovpnBase64")
        if (encoded.isNotBlank()) {
            return String(Base64.decode(encoded.filterNot(Char::isWhitespace), Base64.DEFAULT), Charsets.UTF_8)
        }
        val configUrl = item.optString("ovpnUrl")
        require(configUrl.isNotBlank()) { "Each enabled feed item needs ovpnBase64 or ovpnUrl" }
        require(configUrl.startsWith("https://", true)) { "ovpnUrl must use HTTPS" }
        return getText(configUrl)
    }
}
