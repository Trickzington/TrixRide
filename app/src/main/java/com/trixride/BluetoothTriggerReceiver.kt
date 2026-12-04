package com.trixride

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.bluetooth.BluetoothDevice
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/**
 * Starts recording when the chosen Cardo headset connects.
 * Android allows this background start because the app is exempt from battery optimization
 * and has "Allow all the time" location access (both set on the Setup screen).
 */
class BluetoothTriggerReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != BluetoothDevice.ACTION_ACL_CONNECTED) return
        val prefs = Prefs(context)
        val target = prefs.cardoAddress ?: return
        if (!prefs.autoStart || RideState.recording) return

        val dev = intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java) ?: return
        if (!dev.address.equals(target, ignoreCase = true)) return

        try {
            RideRecordingService.start(context, auto = true)
        } catch (e: Exception) {
            // Android refused the background start: offer a one-tap start instead
            showTapToStart(context)
        }
    }

    private fun showTapToStart(context: Context) {
        val nm = context.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_ALERT, "Ride alerts", NotificationManager.IMPORTANCE_DEFAULT)
        )
        val pi = PendingIntent.getActivity(
            context, 2,
            Intent(context, MainActivity::class.java).setAction(MainActivity.ACTION_START_RIDE),
            PendingIntent.FLAG_IMMUTABLE
        )
        nm.notify(
            2, Notification.Builder(context, CHANNEL_ALERT)
                .setSmallIcon(android.R.drawable.ic_menu_mylocation)
                .setContentTitle("Cardo connected")
                .setContentText("Couldn't auto-start. Tap to start recording, and check Setup.")
                .setContentIntent(pi)
                .setAutoCancel(true)
                .build()
        )
    }

    companion object {
        const val CHANNEL_ALERT = "alerts"
    }
}
