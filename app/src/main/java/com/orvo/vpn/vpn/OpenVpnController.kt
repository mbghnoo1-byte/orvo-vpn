package com.orvo.vpn.vpn

import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.VpnService
import android.app.NotificationManager
import android.os.Build
import com.orvo.vpn.domain.Server
import com.tim.basevpn.state.ConnectionState
import com.tim.openvpn.configuration.OpenVPNConfig
import com.tim.openvpn.connection.OpenVPNConnection
import com.tim.openvpn.service.OpenVPNService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

class OpenVpnController(context: Context) {
    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val connection = OpenVPNConnection(appContext, ::onEngineState)
    private val mutableState = MutableStateFlow(ConnectionState.DISCONNECTED)
    val state: StateFlow<ConnectionState> = mutableState

    private var candidates: List<Server> = emptyList()
    private var allowedApps: Set<String> = emptySet()
    private var candidateIndex = 0
    private var attemptId = 0
    private var attemptInProgress = false
    private var connected = false
    private var autoFailover = false
    private var restoreActiveState = false
    private var errorCallback: ((String) -> Unit)? = null
    private var timeoutJob: Job? = null

    init {
        if (isSystemVpnActive() && hasActiveNotification() &&
            appContext.getSharedPreferences(NOTIFICATION_PREFS, Context.MODE_MULTI_PROCESS)
                .getString("status", null) == "connected"
        ) {
            mutableState.value = ConnectionState.CONNECTED
            restoreActiveState = true
        }
        connection.bindService(true)
    }

    fun connect(
        candidates: List<Server>,
        allowedApplications: Set<String> = emptySet(),
        autoFailover: Boolean,
        onPermissionRequired: (Intent) -> Unit,
        onError: (String) -> Unit
    ) {
        if (candidates.isEmpty()) {
            onError("لا توجد سيرفرات متاحة")
            return
        }
        this.candidates = candidates.take(3)
        this.allowedApps = allowedApplications
        this.autoFailover = autoFailover
        candidateIndex = 0
        errorCallback = onError
        restoreActiveState = false
        startSelected(onPermissionRequired)
    }

    fun onPermissionResult(granted: Boolean) {
        if (granted) {
            startEngine()
        } else {
            attemptInProgress = false
            mutableState.value = ConnectionState.PERMISSION_NOT_GRANTED
        }
    }

    fun tryAnother(onPermissionRequired: (Intent) -> Unit) {
        if (candidates.isEmpty()) return
        candidateIndex = (candidateIndex + 1) % candidates.size
        startSelected(onPermissionRequired)
    }

    fun disconnect() {
        attemptId++
        attemptInProgress = false
        connected = false
        timeoutJob?.cancel()
        appContext.getSharedPreferences(NOTIFICATION_PREFS, Context.MODE_MULTI_PROCESS)
            .edit().putString("status", "disconnected").remove("connected_at").apply()
        publishNotification("disconnected")
        OpenVPNService.stopService(appContext)
    }

    private fun startSelected(onPermissionRequired: (Intent) -> Unit) {
        attemptId++
        attemptInProgress = false
        connected = false
        timeoutJob?.cancel()
        val permissionIntent = VpnService.prepare(appContext)
        if (permissionIntent != null) {
            onPermissionRequired(permissionIntent)
        } else {
            startEngine()
        }
    }

    private fun startEngine() {
        val server = candidates.getOrNull(candidateIndex) ?: run {
            errorCallback?.invoke("لم ينجح الاتصال بعد 3 محاولات")
            return
        }
        val currentAttempt = ++attemptId
        attemptInProgress = true
        connected = false
        appContext.getSharedPreferences(NOTIFICATION_PREFS, Context.MODE_MULTI_PROCESS)
            .edit().putString("status", "connecting").remove("connected_at").apply()
        publishNotification("connecting")
        OpenVPNService.startService(
            appContext,
            OpenVPNConfig(
                name = server.name,
                host = server.host,
                port = server.port,
                type = if (server.protocol == "TCP") "tcp-client" else "udp",
                configuration = server.config
            ),
            OrvoVpnNotification::class.java.name,
            allowedApps.toTypedArray()
        )
        timeoutJob?.cancel()
        timeoutJob = scope.launch {
            delay(CONNECT_TIMEOUT_MS)
            if (attemptId == currentAttempt && attemptInProgress && !connected) {
                tryNext("انتهت مهلة الاتصال")
            }
        }
    }

    private fun onEngineState(newState: ConnectionState) {
        if (newState == ConnectionState.DISCONNECTED && restoreActiveState) {
            restoreActiveState = false
            if (isSystemVpnActive()) return
        }
        mutableState.value = newState
        val prefs = appContext.getSharedPreferences(NOTIFICATION_PREFS, Context.MODE_MULTI_PROCESS)
        when (newState) {
            ConnectionState.CONNECTED -> {
                connected = true
                attemptInProgress = false
                timeoutJob?.cancel()
                prefs.edit()
                    .putString("status", "connected")
                    .putLong("connected_at", System.currentTimeMillis())
                    .apply()
                publishNotification("connected", System.currentTimeMillis())
            }
            ConnectionState.DISCONNECTED -> {
                prefs.edit().putString("status", "disconnected").remove("connected_at").apply()
                publishNotification("disconnected")
                if (attemptInProgress) {
                    scope.launch {
                        delay(1_000)
                        if (attemptInProgress && !connected) tryNext("تعذر الاتصال بالسيرفر")
                    }
                }
            }
            ConnectionState.CONNECTING -> {
                prefs.edit().putString("status", "connecting").apply()
                publishNotification("connecting")
            }
            else -> Unit
        }
    }

    private fun tryNext(reason: String) {
        if (!attemptInProgress || connected) return
        timeoutJob?.cancel()
        if (!autoFailover || candidateIndex + 1 >= candidates.size) {
            attemptInProgress = false
            appContext.getSharedPreferences(NOTIFICATION_PREFS, Context.MODE_MULTI_PROCESS)
                .edit().putString("status", "disconnected").remove("connected_at").apply()
            publishNotification("disconnected")
            OpenVPNService.stopService(appContext)
            errorCallback?.invoke(reason)
            return
        }

        attemptInProgress = false
        OpenVPNService.stopService(appContext)
        candidateIndex++
        scope.launch {
            delay(700)
            startEngine()
        }
    }

    private fun isSystemVpnActive(): Boolean {
        val manager = appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        return manager.activeNetwork?.let(manager::getNetworkCapabilities)
            ?.hasTransport(android.net.NetworkCapabilities.TRANSPORT_VPN) == true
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
        private const val CONNECT_TIMEOUT_MS = 14_000L
        const val NOTIFICATION_PREFS = "orvo_notification"
    }
}
