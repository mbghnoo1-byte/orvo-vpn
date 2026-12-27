package com.orvo.vpn.vpn

import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.VpnService
import com.orvo.vpn.domain.DnsOption
import com.orvo.vpn.domain.MtuOption
import com.orvo.vpn.domain.OvpnConfig
import com.orvo.vpn.domain.Server
import de.blinkt.openvpn.core.ConfigParser
import de.blinkt.openvpn.core.ConnectionStatus
import de.blinkt.openvpn.core.LogItem
import de.blinkt.openvpn.core.OpenVPNService
import de.blinkt.openvpn.core.ProfileManager
import de.blinkt.openvpn.core.VPNLaunchHelper
import de.blinkt.openvpn.core.VpnStatus
import java.io.StringReader
import java.net.InetSocketAddress
import java.net.Socket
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

enum class VpnUiState {
    DISCONNECTED,
    CONNECTING,
    CONNECTED,
    DISCONNECTING,
    PERMISSION_NOT_GRANTED
}

data class TrafficSnapshot(
    val rxRateBps: Long = 0L,
    val txRateBps: Long = 0L,
    val rxTotalBytes: Long = 0L,
    val txTotalBytes: Long = 0L
)

class OpenVpnController(context: Context) {
    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private val mutableState = MutableStateFlow(VpnUiState.DISCONNECTED)
    val state: StateFlow<VpnUiState> = mutableState

    private val mutableTraffic = MutableStateFlow(TrafficSnapshot())
    val traffic: StateFlow<TrafficSnapshot> = mutableTraffic

    private val mutableLogs = MutableStateFlow<List<String>>(DiagLogger.readAll(appContext))
    val diagnosticLogs: StateFlow<List<String>> = mutableLogs

    private var candidates: List<Server> = emptyList()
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
    private var errorCallback: ((String) -> Unit)? = null
    private var timeoutJob: Job? = null
    private var probeJob: Job? = null
    private var reconnectJob: Job? = null

    private val stateListener = VpnStatus.StateListener { status, logMessage, _, level ->
        scope.launch {
            onEngineState(status, logMessage, level)
        }
    }

    private val byteCountListener = VpnStatus.ByteCountListener { totalIn, totalOut, diffIn, diffOut ->
        mutableTraffic.value = TrafficSnapshot(
            rxRateBps = (diffIn / 2).coerceAtLeast(0L),
            txRateBps = (diffOut / 2).coerceAtLeast(0L),
            rxTotalBytes = totalIn.coerceAtLeast(0L),
            txTotalBytes = totalOut.coerceAtLeast(0L)
        )
    }

    private val logListener = VpnStatus.LogListener { item: LogItem ->
        val msg = item.getString(appContext)
        if (msg.isNotBlank()) {
            DiagLogger.log(appContext, "ovpn", msg)
            mutableLogs.value = DiagLogger.readAll(appContext)
        }
    }

    init {
        VpnStatus.addStateListener(stateListener)
        VpnStatus.addByteCountListener(byteCountListener)
        VpnStatus.addLogListener(logListener)
        syncState()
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
        val systemActive = isSystemVpnActive()
        if (systemActive && VpnStatus.isVPNActive()) {
            connected = true
            mutableState.value = VpnUiState.CONNECTED
        } else if (!systemActive && !attemptInProgress) {
            connected = false
            if (mutableState.value != VpnUiState.DISCONNECTED) {
                mutableState.value = VpnUiState.DISCONNECTED
            }
        }
    }

    fun connect(
        candidates: List<Server>,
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
        this.autoFailover = autoFailover
        this.autoReconnect = autoReconnect
        this.dnsOption = dnsOption
        this.ipv6LeakProtection = ipv6LeakProtection
        this.mtuOption = mtuOption
        this.compatibilityMode = compatibilityMode
        this.errorCallback = onError

        val permissionIntent = VpnService.prepare(appContext)
        if (permissionIntent != null) {
            this.candidates = candidates.take(MAX_ATTEMPTS)
            this.candidateIndex = 0
            logDiag("Permission required before connecting")
            onPermissionRequired(permissionIntent)
            return
        }

        mutableState.value = VpnUiState.CONNECTING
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
            mutableState.value = VpnUiState.PERMISSION_NOT_GRANTED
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
        mutableState.value = VpnUiState.DISCONNECTED
        mutableTraffic.value = TrafficSnapshot()
        logDiag("Manual disconnect requested")
        stopVpnService()
    }

    private fun stopVpnService() {
        runCatching {
            ProfileManager.setConntectedVpnProfileDisconnected(appContext)
            val intent = Intent(appContext, OpenVPNService::class.java).apply {
                action = OpenVPNService.DISCONNECT_VPN
            }
            appContext.startService(intent)
        }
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
            mutableState.value = VpnUiState.DISCONNECTED
            errorCallback?.invoke("تعذر الاتصال بالسيرفر، يرجى المحاولة مجدداً")
            return
        }
        val currentAttempt = ++attemptId
        attemptInProgress = true
        connected = false
        mutableState.value = VpnUiState.CONNECTING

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

        try {
            val parser = ConfigParser()
            parser.parseConfig(StringReader(finalConfig))
            val profile = parser.convertProfile()
            profile.mName = "ORVO VPN"
            profile.mUsername = server.username.ifBlank { "vpn" }
            profile.mPassword = server.password.ifBlank { "vpn" }
            profile.mProfileCreator = appContext.packageName
            ProfileManager.setTemporaryProfile(appContext, profile)
            VPNLaunchHelper.startOpenVpn(profile, appContext, "ORVO VPN", true)
        } catch (c: CancellationException) {
            throw c
        } catch (err: Exception) {
            logDiag("Launch failed: ${err.javaClass.simpleName}: ${err.message}")
            tryNext("تعذر تشغيل محرك VPN")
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

    private fun onEngineState(status: String?, logMessage: String?, level: ConnectionStatus?) {
        val rawLevel = level?.name ?: "UNKNOWN"
        logDiag("Engine state -> $rawLevel (${status ?: ""})")

        when (level) {
            ConnectionStatus.LEVEL_CONNECTED -> {
                connected = true
                attemptInProgress = false
                reconnectCount = 0
                timeoutJob?.cancel()
                mutableState.value = VpnUiState.CONNECTED
            }
            ConnectionStatus.LEVEL_AUTH_FAILED -> {
                connected = false
                if (attemptInProgress && !manualDisconnect) {
                    tryNext("فشل التحقق من بيانات السيرفر")
                } else {
                    mutableState.value = VpnUiState.DISCONNECTED
                    errorCallback?.invoke("فشل التحقق من بيانات السيرفر")
                }
            }
            ConnectionStatus.LEVEL_NOTCONNECTED,
            ConnectionStatus.LEVEL_NONETWORK -> {
                val wasConnected = connected
                connected = false
                mutableTraffic.value = TrafficSnapshot()
                if (attemptInProgress && !manualDisconnect) {
                    val capturedAttempt = attemptId
                    scope.launch {
                        delay(800)
                        if (attemptId == capturedAttempt && attemptInProgress && !connected && !manualDisconnect) {
                            tryNext("تعذر الاتصال بالسيرفر (${logMessage ?: "انقطاع"})")
                        }
                    }
                } else if (wasConnected && !manualDisconnect && autoReconnect && reconnectCount < MAX_RECONNECTS) {
                    reconnectCount++
                    logDiag("Unexpected drop; auto-reconnect #$reconnectCount")
                    mutableState.value = VpnUiState.CONNECTING
                    reconnectJob?.cancel()
                    reconnectJob = scope.launch {
                        delay(2_000L * reconnectCount)
                        if (!manualDisconnect && !connected) {
                            startEngine()
                        }
                    }
                } else {
                    mutableState.value = VpnUiState.DISCONNECTED
                }
            }
            ConnectionStatus.LEVEL_CONNECTING_SERVER_REPLIED,
            ConnectionStatus.LEVEL_CONNECTING_NO_SERVER_REPLY_YET,
            ConnectionStatus.LEVEL_START,
            ConnectionStatus.LEVEL_WAITING_FOR_USER_INPUT -> {
                if (!manualDisconnect && !connected) {
                    mutableState.value = VpnUiState.CONNECTING
                }
            }
            else -> Unit
        }
    }

    private fun tryNext(reason: String) {
        if (!attemptInProgress || connected || manualDisconnect) return
        timeoutJob?.cancel()
        if (!autoFailover || candidateIndex + 1 >= candidates.size) {
            attemptInProgress = false
            connected = false
            mutableState.value = VpnUiState.DISCONNECTED
            stopVpnService()
            logDiag("All attempts exhausted: $reason")
            errorCallback?.invoke(reason)
            return
        }

        attemptInProgress = false
        stopVpnService()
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

    companion object {
        private const val CONNECT_TIMEOUT_MS = 20_000L
        private const val PROBE_TIMEOUT_MS = 1_500
        private const val MAX_ATTEMPTS = 5
        private const val MAX_RECONNECTS = 2
    }
}
