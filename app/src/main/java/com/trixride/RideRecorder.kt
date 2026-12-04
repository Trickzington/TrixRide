package com.trixride

import android.location.Location
import android.os.SystemClock
import java.io.BufferedWriter
import java.io.File
import java.io.FileWriter
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max

/**
 * Collects one ride: feeds sensors into [MotionFusion], tracks stats, and writes a 10 Hz CSV.
 * All methods are called on the recording thread.
 */
class RideRecorder(
    private val dir: File,
    val autoStarted: Boolean,
    calibrationUp: Vec3?
) {
    val id: String = dir.name
    val startMs = System.currentTimeMillis()
    private val fusion = MotionFusion(calibrationUp)
    private val writer = BufferedWriter(FileWriter(File(dir, "samples.csv")), 1 shl 16)

    // Latest GPS fix
    private var lat = Double.NaN
    private var lon = Double.NaN
    private var alt = Double.NaN
    private var speed = 0.0
    private var accuracy = 0.0
    private var newFix = false

    // Distance / time
    private var lastPoint: Location? = null
    private var lastFixElapsedNs = 0L
    var distanceM = 0.0; private set
    var movingS = 0.0; private set
    var lastMovingElapsedMs = SystemClock.elapsedRealtime(); private set

    // Stats
    var maxSpeed = 0.0; private set
    var maxLeanLeft = 0.0; private set
    var maxLeanRight = 0.0; private set
    private var maxBrake = 0.0
    private var maxAccel = 0.0
    private var maxCorner = 0.0

    init {
        writer.write("time_ms,lat,lon,alt_m,speed_mps,gps_acc_m,new_fix,lean_deg,long_g,corner_g\n")
    }

    val maxLeanAbs get() = max(maxLeanLeft, maxLeanRight)

    fun onAccelerometer(x: Float, y: Float, z: Float, tNs: Long) = fusion.onAccelerometer(x, y, z, tNs)

    fun onGyroscope(x: Float, y: Float, z: Float, tNs: Long) {
        fusion.onGyroscope(x, y, z, tNs)
        // Lean/g stats only count at real riding speed, so parking-lot manoeuvres are ignored
        if (speed > MIN_STAT_SPEED) {
            val lean = Math.toDegrees(fusion.leanSmoothRad)
            if (lean > maxLeanRight) maxLeanRight = lean
            if (-lean > maxLeanLeft) maxLeanLeft = -lean
            maxCorner = max(maxCorner, abs(fusion.cornerG))
        }
        if (speed > 2.0) {
            maxAccel = max(maxAccel, fusion.longG)
            maxBrake = max(maxBrake, -fusion.longG)
        }
    }

    fun onLocation(loc: Location) {
        if (loc.hasAccuracy() && loc.accuracy > 30f) return   // ignore poor fixes
        val sp = if (loc.hasSpeed()) loc.speed.toDouble() else 0.0
        speed = sp
        lat = loc.latitude
        lon = loc.longitude
        alt = if (loc.hasAltitude()) loc.altitude else Double.NaN
        accuracy = if (loc.hasAccuracy()) loc.accuracy.toDouble() else 0.0
        newFix = true
        fusion.onSpeed(sp, loc.elapsedRealtimeNanos)

        if (sp > maxSpeed) maxSpeed = sp

        // Moving time
        if (lastFixElapsedNs != 0L) {
            val dt = (loc.elapsedRealtimeNanos - lastFixElapsedNs) / 1e9
            if (sp > MOVING_SPEED && dt in 0.0..5.0) movingS += dt
        }
        lastFixElapsedNs = loc.elapsedRealtimeNanos
        if (sp > MOVING_SPEED) lastMovingElapsedMs = SystemClock.elapsedRealtime()

        // Distance: skip GPS jitter while stopped
        val prev = lastPoint
        if (prev == null) {
            lastPoint = Location(loc)
        } else if (sp > 1.0) {
            val d = prev.distanceTo(loc).toDouble()
            if (d < 500) distanceM += d   // guard against a GPS jump
            lastPoint = Location(loc)
        }
    }

    /** Called every 100 ms. */
    fun writeRow() {
        val sb = StringBuilder(96)
        sb.append(System.currentTimeMillis()).append(',')
        if (lat.isNaN()) sb.append(",,,") else {
            sb.append(String.format(Locale.US, "%.7f,%.7f,", lat, lon))
            if (alt.isNaN()) sb.append(',') else sb.append(String.format(Locale.US, "%.1f,", alt))
        }
        sb.append(String.format(Locale.US, "%.2f,%.1f,%d,", speed, accuracy, if (newFix) 1 else 0))
        sb.append(
            String.format(
                Locale.US, "%.1f,%.3f,%.3f\n",
                Math.toDegrees(fusion.leanSmoothRad), fusion.longG, fusion.cornerG
            )
        )
        writer.write(sb.toString())
        newFix = false
    }

    fun flush() = writer.flush()

    fun summary(inProgress: Boolean) = RideSummary(
        id = id,
        startMs = startMs,
        endMs = System.currentTimeMillis(),
        distanceM = distanceM,
        movingS = movingS,
        maxSpeedMps = maxSpeed,
        maxLeanLeftDeg = maxLeanLeft,
        maxLeanRightDeg = maxLeanRight,
        maxBrakeG = maxBrake,
        maxAccelG = maxAccel,
        maxCornerG = maxCorner,
        autoStarted = autoStarted,
        inProgress = inProgress
    )

    fun saveSummary(inProgress: Boolean) = RideStore.save(dir, summary(inProgress))

    /** True once the data looks like an actual motorcycle ride. */
    fun looksLikeRide() = maxSpeed >= RIDE_MIN_SPEED && maxLeanAbs >= RIDE_MIN_LEAN

    /** Closes files. Returns false if the ride was discarded. */
    fun finish(): Boolean {
        try { writer.flush(); writer.close() } catch (_: Exception) {}
        if (autoStarted && !looksLikeRide()) {
            dir.deleteRecursively()
            return false
        }
        saveSummary(false)
        return true
    }

    companion object {
        const val MOVING_SPEED = 1.5        // m/s
        const val MIN_STAT_SPEED = 4.2      // m/s (~15 km/h / 9 mph)
        const val RIDE_MIN_SPEED = 7.0      // m/s (~25 km/h / 16 mph)
        const val RIDE_MIN_LEAN = 10.0      // degrees
    }
}
