package com.trixride

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.bluetooth.BluetoothDevice
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.PowerManager
import android.os.SystemClock
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Foreground service that records a ride with the screen off or another app (Maps) in front.
 * Sensors, GPS and file writing all run on one background thread.
 *
 * Auto-started rides wait (GPS only, at a slow rate) for as long as the Cardo stays connected,
 * and only start saving once the bike moves off.
 */
class RideRecordingService : Service(), SensorEventListener, LocationListener {

    private var thread: HandlerThread? = null
    private var handler: Handler? = null
    private var recorder: RideRecorder? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private var ticks = 0L
    private var cardoGoneSinceMs = 0L
    private var finishing = false
    private var sensorsOn = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        Notifications.createChannels(this)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            val h = handler
            if (h != null && RideState.recording) h.post { finishRide("Stopped by you") }
            else if (!RideState.recording) stopSelf()
            return START_NOT_STICKY
        }

        val auto = intent?.getBooleanExtra(EXTRA_AUTO, false) ?: false
        try {
            startForeground(
                NOTIF_ID,
                buildNotification(if (auto) "Waiting for you to ride off" else "Starting…"),
                ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION
            )
        } catch (e: Exception) {
            RideState.lastError = "Couldn't start recording: ${e.message}. Check Settings."
            if (auto) AutoStartLog.add(this, "Android blocked the recording from starting (${e.javaClass.simpleName})")
            stopSelf()
            return START_NOT_STICKY
        }
        if (!RideState.recording && !finishing) beginRide(auto)
        return START_NOT_STICKY
    }

    @SuppressLint("MissingPermission")
    private fun beginRide(auto: Boolean) {
        val prefs = Prefs(this)
        val dir = RideStore.newRideDir(this, System.currentTimeMillis())
        val rec = RideRecorder(dir, auto, prefs.calibrationUp)
        recorder = rec
        cardoGoneSinceMs = 0L
        ticks = 0

        RideState.rideId = rec.id
        RideState.startMs = rec.startMs
        RideState.distanceM = 0.0
        RideState.autoStarted = auto
        RideState.waiting = !rec.started
        RideState.lastError = null
        RideState.recording = true

        // Keep the CPU awake so sensors keep flowing with the screen off
        wakeLock = getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "TrixRide:recording")
            .apply { acquire(14 * 60 * 60 * 1000L) }

        val t = HandlerThread("ride-recorder").apply { start() }
        thread = t
        val h = Handler(t.looper)
        handler = h

        if (rec.started) startFullRateSensing() else requestGps(WAITING_GPS_MS)

        // Watch the Cardo so the ride can end when it disconnects
        val filter = IntentFilter().apply {
            addAction(BluetoothDevice.ACTION_ACL_CONNECTED)
            addAction(BluetoothDevice.ACTION_ACL_DISCONNECTED)
        }
        registerReceiver(btReceiver, filter, null, h, Context.RECEIVER_EXPORTED)

        h.postDelayed(tick, 100)
        if (auto) AutoStartLog.add(this, "Recording armed, waiting for you to ride off")
    }

    @SuppressLint("MissingPermission")
    private fun requestGps(intervalMs: Long) {
        val t = thread ?: return
        try {
            getSystemService(LocationManager::class.java)
                .requestLocationUpdates(LocationManager.GPS_PROVIDER, intervalMs, 0f, this, t.looper)
        } catch (e: SecurityException) {
            RideState.lastError = "Location permission missing"
        }
    }

    private fun startFullRateSensing() {
        val h = handler ?: return
        requestGps(0L)
        if (!sensorsOn) {
            val sm = getSystemService(SensorManager::class.java)
            sm.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)?.let { sm.registerListener(this, it, SAMPLE_US, h) }
            sm.getDefaultSensor(Sensor.TYPE_GYROSCOPE)?.let { sm.registerListener(this, it, SAMPLE_US, h) }
            sensorsOn = true
        }
    }

    private val btReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val dev = intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java)
            val target = Prefs(context).cardoAddress ?: return
            if (dev == null || !dev.address.equals(target, ignoreCase = true)) return
            when (intent.action) {
                BluetoothDevice.ACTION_ACL_DISCONNECTED -> cardoGoneSinceMs = SystemClock.elapsedRealtime()
                BluetoothDevice.ACTION_ACL_CONNECTED -> cardoGoneSinceMs = 0L
            }
        }
    }

    /** Runs every 100 ms on the recording thread. */
    private val tick = object : Runnable {
        override fun run() {
            val rec = recorder ?: return
            if (!RideState.recording) return
            ticks++
            try {
                rec.writeRow()
                if (ticks % 10 == 0L) {                 // 1 s
                    RideState.distanceM = rec.distanceM
                    RideState.startMs = rec.startMs
                    if (checkAutoStop(rec)) return
                }
                if (ticks % 50 == 0L) rec.flush()       // 5 s
                if (ticks % 100 == 0L) updateNotification(rec)   // 10 s
                if (ticks % 300 == 0L) rec.saveSummary(true)     // 30 s
            } catch (e: Exception) {
                RideState.lastError = "Recording error: ${e.message}"
            }
            handler?.postDelayed(this, 100)
        }
    }

    /** Returns true if the ride was stopped. */
    private fun checkAutoStop(rec: RideRecorder): Boolean {
        val now = SystemClock.elapsedRealtime()
        val cardoGone = rec.autoStarted && cardoGoneSinceMs != 0L && now - cardoGoneSinceMs > CARDO_GRACE_MS
        val reason = when {
            cardoGone && !rec.started -> "Cardo disconnected before riding, nothing saved"
            cardoGone -> "Cardo disconnected"
            !rec.started && !rec.autoStarted -> null
            rec.started && now - rec.lastMovingElapsedMs > (if (rec.autoStarted) PARKED_AUTO_MS else PARKED_MANUAL_MS) ->
                "Parked for ${(if (rec.autoStarted) PARKED_AUTO_MS else PARKED_MANUAL_MS) / 60000} min"
            else -> null
        }
        if (reason != null) {
            finishRide(reason)
            return true
        }
        return false
    }

    private fun finishRide(reason: String) {
        if (finishing) return
        finishing = true
        val rec = recorder
        RideState.recording = false
        RideState.waiting = false
        handler?.removeCallbacksAndMessages(null)

        getSystemService(SensorManager::class.java).unregisterListener(this)
        sensorsOn = false
        getSystemService(LocationManager::class.java).removeUpdates(this)
        try { unregisterReceiver(btReceiver) } catch (_: Exception) {}

        if (rec != null) {
            val outcome = try { rec.finish() } catch (e: Exception) { RideRecorder.Outcome.KEPT }
            if (rec.autoStarted) {
                AutoStartLog.add(this, "$reason → " + when (outcome) {
                    RideRecorder.Outcome.NOTHING -> "no ride recorded"
                    RideRecorder.Outcome.KEPT -> "ride saved"
                    RideRecorder.Outcome.PENDING -> "short recording saved, asking Keep or Discard"
                })
            }
            when (outcome) {
                RideRecorder.Outcome.PENDING -> Notifications.askKeepOrDiscard(this, rec.id, rec.startMs)
                RideRecorder.Outcome.KEPT -> Thread { Medals.checkAndNotify(applicationContext) }.start()
                RideRecorder.Outcome.NOTHING -> {}
            }
        }
        recorder = null
        RideState.rideId = null

        wakeLock?.let { if (it.isHeld) it.release() }
        wakeLock = null

        Handler(mainLooper).post {
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            thread?.quitSafely()
            thread = null
            handler = null
            finishing = false
        }
    }

    override fun onDestroy() {
        // If the system tears us down mid-ride, save what we have
        if (RideState.recording) {
            RideState.recording = false
            RideState.waiting = false
            try {
                getSystemService(SensorManager::class.java).unregisterListener(this)
                getSystemService(LocationManager::class.java).removeUpdates(this)
                unregisterReceiver(btReceiver)
            } catch (_: Exception) {}
            recorder?.let { try { it.finish() } catch (_: Exception) {} }
            recorder = null
            wakeLock?.let { if (it.isHeld) it.release() }
            thread?.quitSafely()
        }
        super.onDestroy()
    }

    // ---- Sensors / GPS (recording thread) ----

    override fun onSensorChanged(event: SensorEvent) {
        val rec = recorder ?: return
        val v = event.values
        when (event.sensor.type) {
            Sensor.TYPE_ACCELEROMETER -> rec.onAccelerometer(v[0], v[1], v[2], event.timestamp)
            Sensor.TYPE_GYROSCOPE -> rec.onGyroscope(v[0], v[1], v[2], event.timestamp)
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}

    override fun onLocationChanged(location: Location) {
        val rec = recorder ?: return
        if (rec.onLocation(location)) {
            // The rider pulled away: switch to full-rate GPS and motion sensors
            RideState.waiting = false
            RideState.startMs = rec.startMs
            startFullRateSensing()
            updateNotification(rec)
            AutoStartLog.add(this, "Moving, ride started")
        }
    }

    override fun onProviderEnabled(provider: String) {}
    override fun onProviderDisabled(provider: String) {}

    // ---- Notification ----

    private fun buildNotification(text: String): Notification {
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE
        )
        val stop = PendingIntent.getService(
            this, 1, Intent(this, RideRecordingService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE
        )
        return Notification.Builder(this, Notifications.CHANNEL_REC)
            .setSmallIcon(R.drawable.ic_notify)
            .setContentTitle(if (RideState.waiting) "Ready to record" else "Recording ride")
            .setContentText(text)
            .setOngoing(true)
            .setContentIntent(open)
            .addAction(Notification.Action.Builder(null, "Stop", stop).build())
            .build()
    }

    private fun updateNotification(rec: RideRecorder) {
        val text = if (!rec.started) {
            "Waiting for you to ride off"
        } else {
            val metric = Prefs(this).metric
            val elapsed = (System.currentTimeMillis() - rec.startMs) / 1000.0
            "${Units.duration(elapsed)} · ${Units.distance(rec.distanceM, metric)}" +
                if (rec.autoStarted) " · auto" else ""
        }
        getSystemService(NotificationManager::class.java).notify(NOTIF_ID, buildNotification(text))
    }

    companion object {
        const val ACTION_START = "com.trixride.START"
        const val ACTION_STOP = "com.trixride.STOP"
        const val EXTRA_AUTO = "auto"
        const val NOTIF_ID = 1
        const val SAMPLE_US = 10_000                    // 100 Hz
        const val WAITING_GPS_MS = 3_000L               // slower GPS while waiting to ride off

        const val CARDO_GRACE_MS = 2 * 60_000L          // Cardo off for 2 min -> end auto ride
        const val PARKED_AUTO_MS = 20 * 60_000L         // parked 20 min -> end auto ride
        const val PARKED_MANUAL_MS = 30 * 60_000L       // parked 30 min -> end manual ride

        fun start(ctx: Context, auto: Boolean) {
            ctx.startForegroundService(
                Intent(ctx, RideRecordingService::class.java)
                    .setAction(ACTION_START)
                    .putExtra(EXTRA_AUTO, auto)
            )
        }

        fun stop(ctx: Context) {
            ctx.startService(Intent(ctx, RideRecordingService::class.java).setAction(ACTION_STOP))
        }

        fun timeLabel(ms: Long): String = SimpleDateFormat("h:mm a", Locale.US).format(Date(ms))
    }
}
