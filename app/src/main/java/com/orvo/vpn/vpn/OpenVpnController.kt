package com.orvo.vpn.vpn

import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.VpnService
import android.os.Build
import com.orvo.vpn.domain.DnsOption
import com.orvo.vpn.domain.MtuOption
import com.orvo.vpn.domain.OvpnConfig
import com.orvo.vpn.domain.Server
import com.tim.basevpn.state.ConnectionState
import com.tim.openvpn.configuration.OpenVPNConfig
import com.tim.openvpn.connection.OpenVPNConnection
import com.tim.openvpn.service.OpenVPNService
import java.net.InetSocketAddress
import java.net.Socket
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class OpenVpnController(context: Context) {
    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val connection = OpenVPNConnection(appContext, ::onEngineState)
    private val mutableState = MutableStateFlow(ConnectionState.DISCONNECTED)
    val state: StateFlow<ConnectionState> = mutableState

    private val mutableLogs = MutableStateFlow<List<String>>(emptyList())
    val diagnosticLogs: StateFlow<List<String>> = mutableLogs

    private var candidates: List<Server> = emptyList()
    private var allowedApps: Set<String> = emptySet()
    private var dnsOption: DnsOption = DnsOption.AUTO
    private var ipv6LeakProtection: Boolean = true
    private var mtuOption: MtuOption = MtuOption.AUTO
    private var compatibilityMode: Boolean = false
    private var candidateIndex = 0
    private var attemptId = 0
    private var attemptInProgress = false
    private var connected = false
    private var manualDisconnect = false
    private var autoFailover = true
    private var autoReconnect = true
    private var reconnectCount = 0
    private var restoreActiveState = false
    private var errorCallback: ((String) -> Unit)? = null
    private var timeoutJob: Job? = null
    private var probeJob: Job? = null
    private var reconnectJob: Job? = null

    init {
        syncState()
        connection.bindService(true)
    }

    fun clearLogs() {
        DiagLogger.clear(appContext)
        mutableLogs.value = emptyList()
    }

    fun refreshLogs() {
        mutableLogs.value = DiagLogger.readAll(appContext)
    }

    private fun logDiag(message: String) {
        DiagLogger.log(appContext, "ctl", message)
        mutableLogs.value = DiagLogger.readAll(appContext)
    }

    fun syncState() {
        val prefs = appContext.getSharedPreferences(NOTIFICATION_PREFS, Context.MODE_MULTI_PROCESS)
        val systemActive = isSystemVpnActive()
        val notifActive = hasActiveNotification()
        val savedStatus = prefs.getString("status", "disconnected")
        if (systemActive && notifActive && savedStatus == "connected") {
            connected = true
            restoreActiveState = true
            mutableState.value = ConnectionState.CONNECTED
            runCatching { connection.bindService(true) }
        } else if (!systemActive && !attemptInProgress) {
            connected = false
            restoreActiveState = false
            if (mutableState.value != ConnectionState.DISCONNECTED) {
                mutableState.value = ConnectionState.DISCONNECTED
            }
            if (savedStatus != "disconnected") {
                prefs.edit().putString("status", "disconnected").remove("connected_at").apply()
                publishNotification("disconnected")
            }
        }
    }

    fun connect(
        candidates: List<Server>,
        allowedApplications: Set<String> = emptySet(),
        autoFailover: Boolean,
        autoReconnect: Boolean = true,
        dnsOption: DnsOption = DnsOption.AUTO,
        ipv6LeakProtection: Boolean = true,
        mtuOption: MtuOption = MtuOption.AUTO,
        compatibilityMode: Boolean = false,
        onPermissionRequired: (Intent) -> Unit,
        onError: (String) -> Unit
    ) {
        if (candidates.isEmpty()) {
            onError("لا توجد سيرفرات متاحة")
            return
        }
        probeJob?.cancel()
        reconnectJob?.cancel()
        timeoutJob?.cancel()
        this.manualDisconnect = false
        this.reconnectCount = 0
        this.allowedApps = allowedApplications
        this.autoFailover = autoFailover
        this.autoReconnect = autoReconnect
        this.dnsOption = dnsOption
        this.ipv6LeakProtection = ipv6LeakProtection
        this.mtuOption = mtuOption
        this.compatibilityMode = compatibilityMode
        this.errorCallback = onError
        this.restoreActiveState = false

        val permissionIntent = VpnService.prepare(appContext)
        if (permissionIntent != null) {
            this.candidates = candidates.take(MAX_ATTEMPTS)
            this.candidateIndex = 0
            logDiag("Permission required before connecting")
            onPermissionRequired(permissionIntent)
            return
        }

        mutableState.value = ConnectionState.CONNECTING
        probeJob = scope.launch {
            val ranked = prioritizeReachable(candidates.take(10)).take(MAX_ATTEMPTS)
            this@OpenVpnController.candidates = ranked
            this@OpenVpnController.candidateIndex = 0
            startEngine()
        }
    }

    fun onPermissionResult(granted: Boolean) {
        if (granted) {
            startEngine()
        } else {
            attemptInProgress = false
            connected = false
            mutableState.value = ConnectionState.PERMISSION_NOT_GRANTED
            logDiag("VPN permission denied by user")
            errorCallback?.invoke("يلزم منح صلاحية VPN للاتصال")
        }
    }

    fun disconnect() {
        manualDisconnect = true
        attemptId++
        probeJob?.cancel()
        timeoutJob?.cancel()
        reconnectJob?.cancel()
        attemptInProgress = false
        connected = false
        restoreActiveState = false
        mutableState.value = ConnectionState.DISCONNECTED
        logDiag("Manual disconnect requested")
        appContext.getSharedPreferences(NOTIFICATION_PREFS, Context.MODE_MULTI_PROCESS)
            .edit().putString("status", "disconnected").remove("connected_at").apply()
        publishNotification("disconnected")
        OpenVPNService.stopService(appContext)
    }

    private suspend fun prioritizeReachable(pool: List<Server>): List<Server> = withContext(Dispatchers.IO) {
        if (pool.size <= 1) return@withContext pool
        val results = coroutineScope {
            pool.map { server ->
                async {
                    val reachable = if (server.protocol == "TCP") {
                        try {
                            Socket().use { socket ->
                                socket.connect(InetSocketAddress(server.host, server.port), PROBE_TIMEOUT_MS)
                            }
                            true
                        } catch (c: CancellationException) {
                            throw c
                        } catch (_: Exception) {
                            false
                        }
                    } else {
                        true
                    }
                    server to reachable
                }
            }.awaitAll()
        }
        val reachableFirst = results.filter { it.second }.map { it.first }
        if (reachableFirst.isNotEmpty()) reachableFirst else pool
    }

    private fun startEngine() {
        val server = candidates.getOrNull(candidateIndex) ?: run {
            mutableState.value = ConnectionState.DISCONNECTED
            errorCallback?.invoke("تعذر الاتصال بالسيرفر، يرجى المحاولة مجدداً")
            return
        }
        val currentAttempt = ++attemptId
        attemptInProgress = true
        connected = false
        mutableState.value = ConnectionState.CONNECTING
        appContext.getSharedPreferences(NOTIFICATION_PREFS, Context.MODE_MULTI_PROCESS)
            .edit().putString("status", "connecting").remove("connected_at").apply()
        publishNotification("connecting")

        val (finalConfig, appliedOptions) = if (compatibilityMode) {
            server.config to listOf("compat-mode")
        } else {
            OvpnConfig.applyNetworkOptions(
                config = server.config,
                dns = dnsOption,
                ipv6LeakProtection = ipv6LeakProtection,
                mtuOption = mtuOption
            )
        }
        logDiag("Attempt #$currentAttempt (${candidateIndex + 1}/${candidates.size}): ${server.countryCode} ${server.protocol}:${server.port} [${appliedOptions.joinToString(", ")}]")

        runCatching {
            OpenVPNService.startService(
                appContext,
                OpenVPNConfig(
                    name = server.name,
                    host = server.host,
                    port = server.port,
                    type = if (server.protocol == "TCP") "tcp-client" else "udp",
                    configuration = finalConfig
                ),
                OrvoVpnNotification::class.java.name,
                allowedApps.toTypedArray()
            )
            connection.bindService(true)
        }.onFailure { err ->
            logDiag("startService failed: ${err.javaClass.simpleName}: ${err.message}")
            tryNext("تعذر تشغيل خدمة VPN")
            return
        }
        timeoutJob?.cancel()
        timeoutJob = scope.launch {
            delay(CONNECT_TIMEOUT_MS)
            if (attemptId == currentAttempt && attemptInProgress && !connected) {
                logDiag("Attempt #$currentAttempt timed out after ${CONNECT_TIMEOUT_MS / 1000}s")
                tryNext("انتهت مهلة الاتصال بالسيرفر، حاول اختيار دولة أخرى")
            }
        }
    }

    private fun onEngineState(newState: ConnectionState) {
        if (newState == ConnectionState.DISCONNECTED && restoreActiveState) {
            restoreActiveState = false
            if (isSystemVpnActive()) return
        }
        logDiag("Engine state -> $newState")
        val prefs = appContext.getSharedPreferences(NOTIFICATION_PREFS, Context.MODE_MULTI_PROCESS)
        when (newState) {
            ConnectionState.CONNECTED -> {
                connected = true
                attemptInProgress = false
                reconnectCount = 0
                timeoutJob?.cancel()
                mutableState.value = ConnectionState.CONNECTED
                val now = System.currentTimeMillis()
                prefs.edit()
                    .putString("status", "connected")
                    .putLong("connected_at", now)
                    .apply()
                publishNotification("connected", now)
            }
            ConnectionState.DISCONNECTED -> {
                val wasConnected = connected
                connected = false
                if (attemptInProgress && !manualDisconnect) {
                    val capturedAttempt = attemptId
                    mutableState.value = ConnectionState.CONNECTING
                    scope.launch {
                        delay(800)
                        if (attemptId == capturedAttempt && attemptInProgress && !connected && !manualDisconnect) {
                            tryNext("تعذر الاتصال بالسيرفر (فشل أو انقطاع المصافحة)")
                        }
                    }
                } else if (wasConnected && !manualDisconnect && autoReconnect && reconnectCount < MAX_RECONNECTS) {
                    reconnectCount++
                    logDiag("Unexpected drop; auto-reconnect #$reconnectCount")
                    mutableState.value = ConnectionState.CONNECTING
                    reconnectJob?.cancel()
                    reconnectJob = scope.launch {
                        delay(2_000L * reconnectCount)
                        if (!manualDisconnect && !connected) {
                            startEngine()
                        }
                    }
                } else {
                    mutableState.value = ConnectionState.DISCONNECTED
                    prefs.edit().putString("status", "disconnected").remove("connected_at").apply()
                    publishNotification("disconnected")
                    if (isSystemVpnActive()) {
                        OpenVPNService.stopService(appContext)
                    }
                }
            }
            ConnectionState.CONNECTING -> {
                if (!manualDisconnect) {
                    mutableState.value = ConnectionState.CONNECTING
                    prefs.edit().putString("status", "connecting").apply()
                    publishNotification("connecting")
                }
            }
            else -> {
                mutableState.value = newState
            }
        }
    }

    private fun tryNext(reason: String) {
        if (!attemptInProgress || connected || manualDisconnect) return
        timeoutJob?.cancel()
        if (!autoFailover || candidateIndex + 1 >= candidates.size) {
            attemptInProgress = false
            connected = false
            mutableState.value = ConnectionState.DISCONNECTED
            appContext.getSharedPreferences(NOTIFICATION_PREFS, Context.MODE_MULTI_PROCESS)
                .edit().putString("status", "disconnected").remove("connected_at").apply()
            publishNotification("disconnected")
            OpenVPNService.stopService(appContext)
            logDiag("All attempts exhausted: $reason")
            errorCallback?.invoke(reason)
            return
        }

        attemptInProgress = false
        OpenVPNService.stopService(appContext)
        candidateIndex++
        scope.launch {
            delay(1_800)
            if (!manualDisconnect) {
                startEngine()
            }
        }
    }

    private fun isSystemVpnActive(): Boolean {
        val manager = appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        return manager.activeNetwork?.let(manager::getNetworkCapabilities)
            ?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true
    }

    private fun hasActiveNotification(): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) return false
        val manager = appContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        return manager.activeNotifications.any { it.id == OrvoVpnNotification.NOTIFICATION_ID }
    }

    private fun publishNotification(status: String, connectedAt: Long = 0L) {
        appContext.sendBroadcast(
            Intent(appContext, NotificationStatusReceiver::class.java)
                .putExtra(NotificationStatusReceiver.EXTRA_STATUS, status)
                .putExtra(NotificationStatusReceiver.EXTRA_CONNECTED_AT, connectedAt)
        )
    }

    companion object {
        private const val CONNECT_TIMEOUT_MS = 20_000L
        private const val PROBE_TIMEOUT_MS = 1_500
        private const val MAX_ATTEMPTS = 5
        private const val MAX_RECONNECTS = 2
        private const val MAX_LOG_ENTRIES = 80
        const val NOTIFICATION_PREFS = "orvo_notification"
    }
}
