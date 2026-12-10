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
 *
 * An auto-started recording begins in a waiting state: nothing is written until the bike
 * actually moves off, so time spent gearing up with the Cardo on is trimmed away.
 */
class RideRecorder(
    private val dir: File,
    val autoStarted: Boolean,
    calibrationUp: Vec3?
) {
    val id: String = dir.name
    var startMs = System.currentTimeMillis(); private set
    private val fusion = MotionFusion(calibrationUp)
    private var writer: BufferedWriter? = null

    /** True once the ride has really begun (manual start, or moving after an auto start). */
    var started = false; private set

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
    // Recent lean values; a max only counts once it has been held for half a second
    private val recent = ArrayDeque<Double>()
    private var lastStatNs = 0L

    init {
        if (!autoStarted) begin()
    }

    /** Starts the saved part of the ride. */
    fun begin() {
        if (started) return
        started = true
        startMs = System.currentTimeMillis()
        lastMovingElapsedMs = SystemClock.elapsedRealtime()
        writer = BufferedWriter(FileWriter(File(dir, "samples.csv")), 1 shl 16).apply {
            write("time_ms,lat,lon,alt_m,speed_mps,gps_acc_m,new_fix,lean_deg,long_g,corner_g,lean_ok\n")
        }
    }

    val maxLeanAbs get() = max(maxLeanLeft, maxLeanRight)

    fun onAccelerometer(x: Float, y: Float, z: Float, tNs: Long) = fusion.onAccelerometer(x, y, z, tNs)

    fun onGyroscope(x: Float, y: Float, z: Float, tNs: Long) {
        fusion.onGyroscope(x, y, z, tNs)
        if (!started) return
        // Lean/g stats only count at real riding speed, so parking-lot manoeuvres are ignored
        if (speed > MIN_STAT_SPEED && fusion.leanOk) {
            // sample at ~20 Hz into a 0.5 s window
            if (tNs - lastStatNs >= 50_000_000L) {
                lastStatNs = tNs
                recent.addLast(Math.toDegrees(fusion.leanSmoothRad))
                while (recent.size > 10) recent.removeFirst()
                if (recent.size == 10) {
                    val heldRight = recent.minOrNull() ?: 0.0   // lowest value in the window
                    val heldLeft = -(recent.maxOrNull() ?: 0.0)
                    if (heldRight > maxLeanRight) maxLeanRight = heldRight
                    if (heldLeft > maxLeanLeft) maxLeanLeft = heldLeft
                }
            }
            maxCorner = max(maxCorner, abs(fusion.cornerG))
        } else {
            recent.clear()
        }
        if (speed > 2.0 && fusion.mounted) {
            maxAccel = max(maxAccel, fusion.longG)
            maxBrake = max(maxBrake, -fusion.longG)
        }
    }

    /** Returns true if this fix made a waiting recording start for real. */
    fun onLocation(loc: Location): Boolean {
        if (loc.hasAccuracy() && loc.accuracy > 30f) return false   // ignore poor fixes
        val sp = if (loc.hasSpeed()) loc.speed.toDouble() else 0.0
        speed = sp
        lat = loc.latitude
        lon = loc.longitude
        alt = if (loc.hasAltitude()) loc.altitude else Double.NaN
        accuracy = if (loc.hasAccuracy()) loc.accuracy.toDouble() else 0.0
        newFix = true
        fusion.onSpeed(sp, loc.elapsedRealtimeNanos)

        var justStarted = false
        if (!started) {
            if (sp < DEPART_SPEED) return false
            begin()
            justStarted = true
        }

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
        return justStarted
    }

    /** Called every 100 ms. */
    fun writeRow() {
        val w = writer ?: return
        val sb = StringBuilder(96)
        sb.append(System.currentTimeMillis()).append(',')
        if (lat.isNaN()) sb.append(",,,") else {
            sb.append(String.format(Locale.US, "%.7f,%.7f,", lat, lon))
            if (alt.isNaN()) sb.append(',') else sb.append(String.format(Locale.US, "%.1f,", alt))
        }
        sb.append(String.format(Locale.US, "%.2f,%.1f,%d,", speed, accuracy, if (newFix) 1 else 0))
        sb.append(
            String.format(
                Locale.US, "%.1f,%.3f,%.3f,%d\n",
                Math.toDegrees(fusion.leanSmoothRad), fusion.longG, fusion.cornerG, if (fusion.leanOk) 1 else 0
            )
        )
        w.write(sb.toString())
        newFix = false
    }

    fun flush() { writer?.flush() }

    fun summary(inProgress: Boolean, pending: Boolean = false) = RideSummary(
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
        inProgress = inProgress,
        pending = pending
    )

    fun saveSummary(inProgress: Boolean) {
        if (started) RideStore.save(dir, summary(inProgress))
    }

    /** True once the data looks like an actual ride: real speed and real distance. */
    fun looksLikeRide() = maxSpeed >= RIDE_MIN_SPEED && distanceM >= RIDE_MIN_DISTANCE

    enum class Outcome { NOTHING, KEPT, PENDING }

    /**
     * Closes files. Never throws data away except a recording that never started moving.
     * An auto recording that doesn't look like a ride is kept but marked pending, so the
     * rider can choose Keep or Discard.
     */
    fun finish(): Outcome {
        try { writer?.flush(); writer?.close() } catch (_: Exception) {}
        if (!started) {
            dir.deleteRecursively()
            return Outcome.NOTHING
        }
        val pending = autoStarted && !looksLikeRide()
        RideStore.save(dir, summary(false, pending))
        return if (pending) Outcome.PENDING else Outcome.KEPT
    }

    companion object {
        const val MOVING_SPEED = 1.5        // m/s
        const val DEPART_SPEED = 3.0        // m/s (~7 mph): an auto recording starts here
        const val MIN_STAT_SPEED = 4.2      // m/s (~15 km/h / 9 mph)
        const val RIDE_MIN_SPEED = 7.0      // m/s (~16 mph)
        const val RIDE_MIN_DISTANCE = 805.0 // m (half a mile)
    }
}
