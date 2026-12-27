package com.orvo.vpn.data.providers

import com.orvo.vpn.domain.Server

interface ServerProvider {
    val label: String
    suspend fun load(): List<Server>
}
