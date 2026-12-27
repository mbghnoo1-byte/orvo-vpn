package com.orvo.vpn.vpn

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.pm.ServiceInfo
import android.content.Intent
import android.os.Build
import com.orvo.vpn.MainActivity
import com.orvo.vpn.R
import androidx.core.app.ServiceCompat
import com.tim.notification.VpnServiceNotification

class OrvoVpnNotification(
    private val service: Service,
    private val notificationManager: NotificationManager
) : VpnServiceNotification {
    private var startedAt = System.currentTimeMillis()

    override fun withTimer(): Boolean = false

    override fun start() {
        startedAt = System.currentTimeMillis()
        installCrashHandler()
        DiagLogger.log(service, "svc", "Notification.start() in :openvpn")
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            notificationManager.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "ORVO VPN", NotificationManager.IMPORTANCE_LOW).apply {
                    setSound(null, null)
                }
            )
        }
        ServiceCompat.startForeground(
            service,
            NOTIFICATION_ID,
            createNotification(""),
            ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
        )
    }

    private fun installCrashHandler() {
        val current = Thread.getDefaultUncaughtExceptionHandler()
        if (current !is OrvoCrashHandler) {
            Thread.setDefaultUncaughtExceptionHandler(OrvoCrashHandler(service.applicationContext, current))
        }
    }

    private class OrvoCrashHandler(
        private val appContext: android.content.Context,
        private val previous: Thread.UncaughtExceptionHandler?
    ) : Thread.UncaughtExceptionHandler {
        override fun uncaughtException(t: Thread, e: Throwable) {
            DiagLogger.log(appContext, "svc", "CRASH in ${t.name}: ${e.javaClass.simpleName}: ${e.message}")
            previous?.uncaughtException(t, e)
        }
    }

    override fun stop() {
        DiagLogger.log(service, "svc", "Notification.stop() in :openvpn")
        captureLogcatSnapshot()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            service.stopForeground(Service.STOP_FOREGROUND_REMOVE)
        } else {
            @Suppress("DEPRECATION")
            service.stopForeground(true)
        }
        notificationManager.cancel(NOTIFICATION_ID)
    }

    private fun captureLogcatSnapshot() {
        val appContext = service.applicationContext
        Thread {
            var process: Process? = null
            try {
                process = ProcessBuilder(
                    "logcat", "-d", "-v", "time", "-t", "80", "--pid=${android.os.Process.myPid()}"
                ).redirectErrorStream(true).start()
                val finished = process.waitFor(2, java.util.concurrent.TimeUnit.SECONDS)
                val lines = process.inputStream.bufferedReader(Charsets.UTF_8).use { reader ->
                    reader.lineSequence().take(80).toList()
                }
                lines.filter {
                    it.contains("OpenVPN", ignoreCase = true) ||
                        it.contains("ovpn", ignoreCase = true) ||
                        it.contains("VpnService", ignoreCase = true) ||
                        it.contains("Error", ignoreCase = true)
                }.takeLast(25).forEach { line ->
                    DiagLogger.log(appContext, "svc", "ovpn -> $line")
                }
                if (!finished) {
                    DiagLogger.log(appContext, "svc", "logcat snapshot timed out")
                }
            } catch (c: kotlinx.coroutines.CancellationException) {
                throw c
            } catch (e: Exception) {
                DiagLogger.log(appContext, "svc", "logcat snapshot error: ${e.javaClass.simpleName}")
            } finally {
                process?.destroyForcibly()
            }
        }.start()
    }

    override fun createNotification(description: String): Notification {
        if (description.isNotBlank()) {
            DiagLogger.log(service, "svc", "ovpn -> $description")
        }
        val prefs = service.getSharedPreferences(
            OpenVpnController.NOTIFICATION_PREFS,
            android.content.Context.MODE_MULTI_PROCESS
        )
        val state = prefs.getString("status", "connecting")
        val text = when (state) {
            "connected" -> "متصل"
            "disconnected" -> "جاري الإيقاف..."
            else -> "جاري الاتصال..."
        }
        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(service, CHANNEL_ID)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(service)
        }
        val activityIntent = Intent(service, MainActivity::class.java)
        val content = PendingIntent.getActivity(
            service, 0, activityIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val disconnectIntent = PendingIntent.getBroadcast(
            service, 1, Intent(service, DisconnectReceiver::class.java).setAction(DisconnectReceiver.ACTION),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return builder
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle("ORVO VPN")
            .setContentText(text)
            .setContentIntent(content)
            .setWhen(if (state == "connected") prefs.getLong("connected_at", startedAt) else startedAt)
            .setUsesChronometer(state == "connected")
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "قطع الاتصال", disconnectIntent)
            .setOngoing(true)
            .build()
    }

    override fun updateNotification(notification: Notification) {
        notificationManager.notify(NOTIFICATION_ID, notification)
    }

    companion object {
        private const val CHANNEL_ID = "orvo_vpn_connection"
        const val NOTIFICATION_ID = 8042
    }
}
