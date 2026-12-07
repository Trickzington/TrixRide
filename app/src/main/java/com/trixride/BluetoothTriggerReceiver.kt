package com.trixride

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/**
 * Starts recording when the chosen Cardo headset connects.
 * Android allows this background start because the app is exempt from battery optimization
 * and has "Allow all the time" location access (both set in Settings).
 */
class BluetoothTriggerReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != BluetoothDevice.ACTION_ACL_CONNECTED) return
        val prefs = Prefs(context)
        val target = prefs.cardoAddress ?: return
        val dev = intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java) ?: return
        if (!dev.address.equals(target, ignoreCase = true)) return
        CardoStarter.tryStart(context, "Cardo connected")
    }
}

/** Shared start logic, plus a check for a Cardo that was already connected. */
object CardoStarter {
    @Volatile private var lastRequestMs = 0L

    fun tryStart(ctx: Context, why: String) {
        val prefs = Prefs(ctx)
        val now = android.os.SystemClock.elapsedRealtime()
        if (now - lastRequestMs < 10_000) return      // ignore duplicate triggers
        when {
            !prefs.autoStart -> AutoStartLog.add(ctx, "$why → auto-start is off")
            RideState.recording -> AutoStartLog.add(ctx, "$why → already recording")
            else -> try {
                lastRequestMs = now
                RideRecordingService.start(ctx, auto = true)
                AutoStartLog.add(ctx, "$why → recording started")
            } catch (e: Exception) {
                AutoStartLog.add(ctx, "$why → blocked by Android (${e.javaClass.simpleName})")
                Notifications.tapToStart(ctx)
            }
        }
    }

    /**
     * Catches a Cardo that connected before the app could notice (phone restart, app update,
     * or connected while the app was being installed). Checks the headset and media profiles.
     */
    @SuppressLint("MissingPermission")
    fun checkAlreadyConnected(ctx: Context, why: String) {
        val prefs = Prefs(ctx)
        val target = prefs.cardoAddress ?: return
        if (!prefs.autoStart || RideState.recording) return
        val adapter: BluetoothAdapter = ctx.getSystemService(BluetoothManager::class.java)?.adapter ?: return
        if (!adapter.isEnabled) return
        val app = ctx.applicationContext
        for (profile in listOf(BluetoothProfile.HEADSET, BluetoothProfile.A2DP)) {
            try {
                adapter.getProfileProxy(app, object : BluetoothProfile.ServiceListener {
                    override fun onServiceConnected(p: Int, proxy: BluetoothProfile) {
                        try {
                            val found = proxy.connectedDevices.any { it.address.equals(target, ignoreCase = true) }
                            if (found && !RideState.recording) tryStart(app, "$why: Cardo already connected")
                        } catch (_: Exception) {
                        } finally {
                            adapter.closeProfileProxy(p, proxy)
                        }
                    }
                    override fun onServiceDisconnected(p: Int) {}
                }, profile)
            } catch (_: Exception) {}
        }
    }
}

/** Phone restarted or the app was updated: check whether the Cardo is already connected. */
class SystemEventsReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val why = when (intent.action) {
            Intent.ACTION_BOOT_COMPLETED -> "Phone restarted"
            Intent.ACTION_MY_PACKAGE_REPLACED -> "App updated"
            else -> return
        }
        CardoStarter.checkAlreadyConnected(context, why)
    }
}
