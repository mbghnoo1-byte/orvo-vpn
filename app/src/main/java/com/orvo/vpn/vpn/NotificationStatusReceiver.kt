package com.orvo.vpn.vpn

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import com.orvo.vpn.MainActivity
import com.orvo.vpn.R

class NotificationStatusReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        val event = intent ?: return
        val status = event.getStringExtra(EXTRA_STATUS) ?: return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            manager.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "أوريفو VPN", NotificationManager.IMPORTANCE_LOW)
            )
        }
        val notificationManager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val activity = PendingIntent.getActivity(
            context,
            0,
            Intent(context, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val disconnect = PendingIntent.getBroadcast(
            context,
            1,
            Intent(context, DisconnectReceiver::class.java).setAction(DisconnectReceiver.ACTION),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val text = when (status) {
            "connected" -> "متصل"
            "disconnected" -> "غير متصل"
            else -> "جاري الاتصال..."
        }
        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(context, CHANNEL_ID)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(context)
        }
        val connectedAt = event.getLongExtra(EXTRA_CONNECTED_AT, 0L)
        val notification = builder
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle("أوريفو VPN")
            .setContentText(text)
            .setContentIntent(activity)
            .setWhen(if (status == "connected" && connectedAt > 0L) connectedAt else System.currentTimeMillis())
            .setUsesChronometer(status == "connected")
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "قطع الاتصال", disconnect)
            .setOngoing(status != "disconnected")
            .build()
        notificationManager.notify(NOTIFICATION_ID, notification)
    }

    companion object {
        const val EXTRA_STATUS = "status"
        const val EXTRA_CONNECTED_AT = "connected_at"
        private const val CHANNEL_ID = "orvo_vpn_connection"
        private const val NOTIFICATION_ID = 8042
    }
}
