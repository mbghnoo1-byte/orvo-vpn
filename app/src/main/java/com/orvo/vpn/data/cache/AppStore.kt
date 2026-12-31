package com.orvo.vpn.data.cache

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.orvo.vpn.domain.AppSettings
import com.orvo.vpn.domain.DnsOption
import com.orvo.vpn.domain.MtuOption
import com.orvo.vpn.domain.OvpnImport
import com.orvo.vpn.domain.PreferredProtocol
import com.orvo.vpn.domain.Server
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import org.json.JSONArray
import org.json.JSONObject

private val Context.orvoDataStore by preferencesDataStore(name = "orvo_vpn")

class AppStore(context: Context) {
    private val dataStore: DataStore<Preferences> = context.applicationContext.orvoDataStore

    val settings: Flow<AppSettings> = dataStore.data.map { prefs ->
        AppSettings(
            useVpnGate = prefs[Keys.USE_VPN_GATE] ?: true,
            useRemoteFeed = prefs[Keys.USE_REMOTE_FEED] ?: false,
            mirrorUrls = prefs[Keys.MIRRORS].orEmpty().lines().map(String::trim).filter(String::isNotBlank),
            remoteFeedUrl = prefs[Keys.REMOTE_URL].orEmpty(),
            autoBest = prefs[Keys.AUTO_BEST] ?: true,
            autoConnectOnLaunch = prefs[Keys.AUTO_CONNECT_ON_LAUNCH] ?: false,
            autoReconnect = prefs[Keys.AUTO_RECONNECT] ?: true,
            preferredProtocol = runCatching {
                PreferredProtocol.valueOf(prefs[Keys.PROTOCOL] ?: "AUTO")
            }.getOrDefault(PreferredProtocol.AUTO),
            dnsOption = runCatching {
                DnsOption.valueOf(prefs[Keys.DNS_OPTION] ?: "AUTO")
            }.getOrDefault(DnsOption.AUTO),
            ipv6LeakProtection = prefs[Keys.IPV6_LEAK_PROTECTION] ?: true,
            mtuOption = runCatching {
                MtuOption.valueOf(prefs[Keys.MTU_OPTION] ?: "AUTO")
            }.getOrDefault(MtuOption.AUTO),
            compatibilityMode = prefs[Keys.COMPATIBILITY_MODE] ?: false,
            defaultUsername = SecureCrypto.decrypt(prefs[Keys.DEFAULT_USERNAME].orEmpty()),
            defaultPassword = SecureCrypto.decrypt(prefs[Keys.DEFAULT_PASSWORD].orEmpty()),
            disallowedApplications = prefs[Keys.DISALLOWED_APPS].orEmpty()
                .split('\n').filter(String::isNotBlank),
            localImports = decodeImports(SecureCrypto.decrypt(prefs[Keys.LOCAL_IMPORTS].orEmpty()))
        )
    }

    val cachedServers: Flow<List<Server>> = dataStore.data.map { prefs ->
        decodeServers(SecureCrypto.decrypt(prefs[Keys.SERVER_CACHE].orEmpty()))
    }

    val lastUpdatedAt: Flow<Long> = dataStore.data.map { prefs ->
        prefs[Keys.LAST_UPDATED_AT] ?: 0L
    }

    suspend fun saveSettings(settings: AppSettings) {
        dataStore.edit { prefs ->
            prefs[Keys.USE_VPN_GATE] = settings.useVpnGate
            prefs[Keys.USE_REMOTE_FEED] = settings.useRemoteFeed
            prefs[Keys.MIRRORS] = settings.mirrorUrls.joinToString("\n")
            prefs[Keys.REMOTE_URL] = settings.remoteFeedUrl
            prefs[Keys.AUTO_BEST] = settings.autoBest
            prefs[Keys.AUTO_CONNECT_ON_LAUNCH] = settings.autoConnectOnLaunch
            prefs[Keys.AUTO_RECONNECT] = settings.autoReconnect
            prefs[Keys.PROTOCOL] = settings.preferredProtocol.name
            prefs[Keys.DNS_OPTION] = settings.dnsOption.name
            prefs[Keys.IPV6_LEAK_PROTECTION] = settings.ipv6LeakProtection
            prefs[Keys.MTU_OPTION] = settings.mtuOption.name
            prefs[Keys.COMPATIBILITY_MODE] = settings.compatibilityMode
            prefs[Keys.DEFAULT_USERNAME] = SecureCrypto.encrypt(settings.defaultUsername)
            prefs[Keys.DEFAULT_PASSWORD] = SecureCrypto.encrypt(settings.defaultPassword)
            prefs[Keys.DISALLOWED_APPS] = settings.disallowedApplications.joinToString("\n")
            prefs[Keys.LOCAL_IMPORTS] = SecureCrypto.encrypt(encodeImports(settings.localImports))
        }
    }

    suspend fun saveServers(servers: List<Server>) {
        val serialized = encodeServers(servers)
        val encrypted = SecureCrypto.encrypt(serialized)
        // Keep the previous cache if the Android Keystore is temporarily unavailable.
        if (serialized.isNotEmpty() && encrypted.isEmpty()) return
        dataStore.edit {
            it[Keys.SERVER_CACHE] = encrypted
            it[Keys.LAST_UPDATED_AT] = System.currentTimeMillis()
        }
    }

    suspend fun clearCache() {
        dataStore.edit {
            it.remove(Keys.SERVER_CACHE)
            it.remove(Keys.LAST_UPDATED_AT)
        }
    }

    suspend fun readSettings(): AppSettings = settings.first()
    suspend fun readCachedServers(): List<Server> = cachedServers.first()

    private fun encodeServers(servers: List<Server>): String = JSONArray().apply {
        servers.forEach { server ->
            put(JSONObject().apply {
                put("id", server.id)
                put("name", server.name)
                put("country", server.country)
                put("countryCode", server.countryCode)
                put("protocol", server.protocol)
                put("host", server.host)
                put("port", server.port)
                put("sourceLabel", server.sourceLabel)
                put("tier", server.tier)
                put("enabled", server.enabled)
                put("username", server.username)
                put("password", server.password)
                put("config", server.config)
                put("speedMbps", server.speedMbps)
                put("pingMs", server.pingMs)
                put("sessions", server.sessions)
                put("uptimeHours", server.uptimeHours)
                put("score", server.score)
            })
        }
    }.toString()

    private fun decodeServers(value: String): List<Server> = runCatching {
        val json = JSONArray(value)
        buildList {
            for (index in 0 until json.length()) {
                val item = json.getJSONObject(index)
                add(
                    Server(
                        id = item.getString("id"),
                        name = item.optString("name"),
                        country = item.optString("country"),
                        countryCode = item.optString("countryCode"),
                        protocol = item.optString("protocol", "UDP"),
                        host = item.optString("host"),
                        port = item.optInt("port", 1194),
                        sourceLabel = item.optString("sourceLabel"),
                        tier = item.optString("tier", "free"),
                        enabled = item.optBoolean("enabled", true),
                        username = item.optString("username", "vpn"),
                        password = item.optString("password", "vpn"),
                        config = item.optString("config"),
                        speedMbps = item.optDouble("speedMbps", 0.0),
                        pingMs = item.optLong("pingMs", 0),
                        sessions = item.optInt("sessions", 0),
                        uptimeHours = item.optDouble("uptimeHours", 0.0),
                        score = item.optLong("score", 0)
                    )
                )
            }
        }
    }.getOrDefault(emptyList())

    private fun encodeImports(imports: List<OvpnImport>): String = JSONArray().apply {
        imports.forEach { item ->
            put(JSONObject().apply {
                put("id", item.id)
                put("name", item.name)
                put("config", item.config)
                put("username", item.username)
                put("password", item.password)
            })
        }
    }.toString()

    private fun decodeImports(value: String): List<OvpnImport> = runCatching {
        val json = JSONArray(value)
        buildList {
            for (index in 0 until json.length()) {
                val item = json.getJSONObject(index)
                add(
                    OvpnImport(
                        id = item.getString("id"),
                        name = item.optString("name"),
                        config = item.optString("config"),
                        username = item.optString("username"),
                        password = item.optString("password")
                    )
                )
            }
        }
    }.getOrDefault(emptyList())

    private object Keys {
        val USE_VPN_GATE = androidx.datastore.preferences.core.booleanPreferencesKey("use_vpn_gate")
        val USE_REMOTE_FEED = androidx.datastore.preferences.core.booleanPreferencesKey("use_remote_feed")
        val MIRRORS = stringPreferencesKey("mirror_urls")
        val REMOTE_URL = stringPreferencesKey("remote_feed_url")
        val AUTO_BEST = androidx.datastore.preferences.core.booleanPreferencesKey("auto_best")
        val AUTO_CONNECT_ON_LAUNCH = androidx.datastore.preferences.core.booleanPreferencesKey("auto_connect_on_launch")
        val AUTO_RECONNECT = androidx.datastore.preferences.core.booleanPreferencesKey("auto_reconnect")
        val PROTOCOL = stringPreferencesKey("preferred_protocol")
        val DNS_OPTION = stringPreferencesKey("dns_option")
        val IPV6_LEAK_PROTECTION = androidx.datastore.preferences.core.booleanPreferencesKey("ipv6_leak_protection")
        val MTU_OPTION = stringPreferencesKey("mtu_option")
        val COMPATIBILITY_MODE = androidx.datastore.preferences.core.booleanPreferencesKey("compatibility_mode")
        val DEFAULT_USERNAME = stringPreferencesKey("default_username")
        val DEFAULT_PASSWORD = stringPreferencesKey("default_password")
        val DISALLOWED_APPS = stringPreferencesKey("disallowed_apps")
        val LOCAL_IMPORTS = stringPreferencesKey("local_imports")
        val SERVER_CACHE = stringPreferencesKey("server_cache")
        val LAST_UPDATED_AT = androidx.datastore.preferences.core.longPreferencesKey("last_updated_at")
    }
}
