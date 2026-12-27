package com.orvo.vpn.data

import com.orvo.vpn.data.cache.AppStore
import com.orvo.vpn.data.providers.LocalOvpnProvider
import com.orvo.vpn.data.providers.RemoteFeedProvider
import com.orvo.vpn.data.providers.ServerProvider
import com.orvo.vpn.data.providers.VpnGateProvider
import com.orvo.vpn.domain.AppSettings
import com.orvo.vpn.domain.Server
import com.orvo.vpn.domain.autoRankScore
import kotlinx.coroutines.CancellationException

data class ProviderStatus(val label: String, val count: Int, val error: String? = null)
data class RefreshResult(val servers: List<Server>, val statuses: List<ProviderStatus>, val updatedAt: Long)

class ServerRepository(private val store: AppStore) {
    suspend fun refresh(settings: AppSettings? = null): RefreshResult {
        val settings = settings ?: store.readSettings()
        val providers = buildList<ServerProvider> {
            if (settings.useVpnGate) {
                add(VpnGateProvider(listOf(VpnGateProvider.DEFAULT_URL) + settings.mirrorUrls))
            }
            if (settings.useRemoteFeed && settings.remoteFeedUrl.isNotBlank()) {
                add(RemoteFeedProvider(settings.remoteFeedUrl.trim()))
            }
            if (settings.localImports.isNotEmpty()) add(LocalOvpnProvider(settings.localImports))
        }
        val available = mutableListOf<Server>()
        val statuses = mutableListOf<ProviderStatus>()
        providers.forEach { provider ->
            try {
                val result = provider.load()
                available += result
                statuses += ProviderStatus(provider.label, result.size)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (exception: Exception) {
                statuses += ProviderStatus(provider.label, 0, exception.message ?: "تعذر تحميل المصدر")
            }
        }
        val sorted = available.distinctBy(Server::id)
            .sortedByDescending { it.autoRankScore(settings.preferredProtocol) }
        val cachedAllowed = store.readCachedServers().filter { server ->
            when {
                server.sourceLabel == "VPN Gate" -> settings.useVpnGate
                server.sourceLabel == "ملف محلي" -> settings.localImports.any { it.id == server.id }
                else -> settings.useRemoteFeed && settings.remoteFeedUrl.isNotBlank()
            }
        }
        val combined = if (statuses.any { it.error != null }) {
            (sorted + cachedAllowed.filterNot { old -> sorted.any { it.id == old.id } })
                .sortedByDescending { it.autoRankScore(settings.preferredProtocol) }
        } else {
            sorted
        }
        val finalServers = if (combined.isNotEmpty()) {
            store.saveServers(combined)
            combined
        } else if (providers.isEmpty()) {
            emptyList()
        } else {
            cachedAllowed
        }
        return RefreshResult(finalServers, statuses, System.currentTimeMillis())
    }

    suspend fun testRemote(url: String): Int = RemoteFeedProvider(url.trim()).load().size

    suspend fun clearCache() = store.clearCache()
}
