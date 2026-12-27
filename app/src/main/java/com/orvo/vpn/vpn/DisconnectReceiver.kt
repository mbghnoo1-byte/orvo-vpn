package com.orvo.vpn.vpn

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.tim.openvpn.service.OpenVPNService

class DisconnectReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action == ACTION) {
            val appContext = context.applicationContext
            appContext.getSharedPreferences(OpenVpnController.NOTIFICATION_PREFS, Context.MODE_MULTI_PROCESS)
                .edit().putString("status", "disconnected").remove("connected_at").apply()
            appContext.sendBroadcast(
                Intent(appContext, NotificationStatusReceiver::class.java)
                    .putExtra(NotificationStatusReceiver.EXTRA_STATUS, "disconnected")
            )
            OpenVPNService.stopService(appContext)
        }
    }

    companion object {
        const val ACTION = "com.orvo.vpn.DISCONNECT"
    }
}
