package com.orvo.vpn.data.providers

import com.orvo.vpn.domain.OvpnConfig
import com.orvo.vpn.domain.OvpnImport
import com.orvo.vpn.domain.Server

class LocalOvpnProvider(private val imports: List<OvpnImport>) : ServerProvider {
    override val label: String = "ملف محلي"

    override suspend fun load(): List<Server> = imports.mapNotNull { item ->
        runCatching {
            val parsed = OvpnConfig.parse(item.config, item.username.ifBlank { "vpn" }, item.password.ifBlank { "vpn" })
            Server(
                id = item.id,
                name = item.name,
                country = "ملف محلي",
                countryCode = "",
                protocol = parsed.protocol,
                host = parsed.host,
                port = parsed.port,
                sourceLabel = label,
                username = item.username.ifBlank { "vpn" },
                password = item.password.ifBlank { "vpn" },
                config = parsed.config
            )
        }.getOrNull()
    }
}
