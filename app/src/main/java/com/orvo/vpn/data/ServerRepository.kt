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
        val resolvedSettings = settings ?: store.readSettings()
        val providers = buildList<ServerProvider> {
            if (resolvedSettings.useVpnGate) {
                add(VpnGateProvider(listOf(VpnGateProvider.DEFAULT_URL) + resolvedSettings.mirrorUrls))
            }
            if (resolvedSettings.useRemoteFeed && resolvedSettings.remoteFeedUrl.isNotBlank()) {
                add(RemoteFeedProvider(resolvedSettings.remoteFeedUrl.trim()))
            }
            if (resolvedSettings.localImports.isNotEmpty()) add(LocalOvpnProvider(resolvedSettings.localImports))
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
            .sortedByDescending { it.autoRankScore(resolvedSettings.preferredProtocol) }
        val cachedAllowed = store.readCachedServers().filter { server ->
            when {
                server.sourceLabel == "VPN Gate" -> resolvedSettings.useVpnGate
                server.sourceLabel == "ملف محلي" -> resolvedSettings.localImports.any { it.id == server.id }
                else -> resolvedSettings.useRemoteFeed && resolvedSettings.remoteFeedUrl.isNotBlank()
            }
        }
        val combined = if (statuses.any { it.error != null }) {
            (sorted + cachedAllowed.filterNot { old -> sorted.any { it.id == old.id } })
                .sortedByDescending { it.autoRankScore(resolvedSettings.preferredProtocol) }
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
