package com.trixride

import kotlin.math.abs
import kotlin.math.atan
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.sin
import kotlin.math.sqrt

/** Minimal 3D vector used for sensor math (phone coordinate frame). */
data class Vec3(val x: Double, val y: Double, val z: Double) {
    operator fun plus(o: Vec3) = Vec3(x + o.x, y + o.y, z + o.z)
    operator fun minus(o: Vec3) = Vec3(x - o.x, y - o.y, z - o.z)
    operator fun times(s: Double) = Vec3(x * s, y * s, z * s)
    infix fun dot(o: Vec3) = x * o.x + y * o.y + z * o.z
    infix fun cross(o: Vec3) = Vec3(y * o.z - z * o.y, z * o.x - x * o.z, x * o.y - y * o.x)
    fun length() = sqrt(this dot this)
    fun normalized(): Vec3 {
        val l = length()
        return if (l < 1e-9) this else this * (1.0 / l)
    }

    companion object {
        val ZERO = Vec3(0.0, 0.0, 0.0)
    }
}

/**
 * Turns raw phone sensors + GPS speed into motorcycle quantities.
 *
 * Bike frame (expressed as unit vectors in phone coordinates):
 *   up      - the bike's vertical axis (learned from gravity when upright, refined while riding)
 *   forward - direction of travel (derived from how the phone faces the rider)
 *   left    - up x forward
 *
 * Lean angle (positive = leaning RIGHT) is a complementary filter:
 *   - fast part: gyroscope roll rate about the forward axis, integrated
 *   - slow reference: (accelerometer tilt in the bike frame) + (lean a turn of this
 *     speed and turn rate requires, atan(v * r / g)).
 * In a steady corner the accelerometer alone reads ~0 lean (gravity and cornering force
 * combine along the bike's axis); adding the required-lean term fixes that. At a stop the
 * required-lean term is ~0 and the accelerometer tilt is correct, so the reference is valid
 * at every speed.
 */
class MotionFusion(calibratedUp: Vec3?) {

    var up: Vec3 = Vec3(0.0, 0.0, 1.0); private set
    var forward: Vec3 = Vec3(0.0, 1.0, 0.0); private set
    var left: Vec3 = Vec3(-1.0, 0.0, 0.0); private set
    var hasUp = false; private set

    /** Raw fused lean, radians, right positive. */
    var leanRad = 0.0; private set
    /** Lightly smoothed values, used for stats and logging. */
    var leanSmoothRad = 0.0; private set
    /** False while the phone is off the mount, being handled, or hasn't settled again. */
    var mounted = true; private set
    /** True when the current lean reading is trustworthy (mounted, in range, physically plausible). */
    var leanOk = true; private set
    private var steadyS = 0.0
    var longG = 0.0; private set       // + accelerating, - braking
    var cornerG = 0.0; private set     // + turning left, - turning right
    var turnRateRad = 0.0; private set // about world vertical, + = left (counter-clockwise)

    private var accLp = Vec3.ZERO
    private var accSamples = 0
    private var lastAccNs = 0L
    private var lastGyroNs = 0L

    // GPS-derived longitudinal acceleration, used to remove accelerometer bias (hills, mount pitch)
    private var speedMps = 0.0
    private var lastFixNs = 0L
    private var lastFixSpeed = 0.0
    private var gpsLongAcc = 0.0
    private var longBias = 0.0
    private var longRaw = 0.0
    private var longSmooth = 0.0

    init {
        if (calibratedUp != null && calibratedUp.length() > 0.5) {
            setUp(calibratedUp.normalized())
        }
    }

    private fun setUp(u: Vec3) {
        up = u.normalized()
        // The phone's screen faces the rider, so the phone's +Z axis points back toward the
        // rider. Forward is the opposite of Z with the vertical part removed. If the phone is
        // lying nearly flat (e.g. tank bag), use the top edge (+Y) as forward instead.
        val zAxis = Vec3(0.0, 0.0, 1.0)
        val yAxis = Vec3(0.0, 1.0, 0.0)
        val f = if (abs(zAxis dot up) < 0.9) {
            (zAxis - up * (zAxis dot up)) * -1.0
        } else {
            yAxis - up * (yAxis dot up)
        }
        forward = f.normalized()
        left = (up cross forward).normalized()
        hasUp = true
    }

    fun onSpeed(mps: Double, elapsedNs: Long) {
        speedMps = mps
        if (lastFixNs != 0L) {
            val dt = (elapsedNs - lastFixNs) / 1e9
            if (dt in 0.2..3.0) {
                val a = (mps - lastFixSpeed) / dt
                gpsLongAcc += (a - gpsLongAcc) * 0.5
                // Slowly learn the accelerometer's longitudinal bias against GPS
                if (mps > 3.0) longBias += ((longRaw - gpsLongAcc) - longBias) * (dt / 8.0).coerceAtMost(0.3)
            }
        }
        lastFixNs = elapsedNs
        lastFixSpeed = mps
    }

    fun onAccelerometer(x: Float, y: Float, z: Float, tNs: Long) {
        val a = Vec3(x.toDouble(), y.toDouble(), z.toDouble())
        val dt = if (lastAccNs == 0L) 0.01 else ((tNs - lastAccNs) / 1e9).coerceIn(0.0, 0.1)
        lastAccNs = tNs
        accLp = if (accSamples == 0) a else accLp + (a - accLp) * alpha(dt, 0.08)
        accSamples++

        if (!hasUp && accSamples > 50) setUp(accLp)   // no calibration: start from current gravity
        if (!hasUp) return

        // Self-calibration: while riding, the average force on the phone lines up with the
        // bike's vertical axis (true on straights AND in steady corners), so slowly pull
        // "up" toward it. This corrects a shifted mount or a missing calibration.
        val g = accLp.length()
        if (mounted && speedMps > 8.0 && g in 8.3..11.3) {
            setUp(up + (accLp.normalized() - up) * alpha(dt, 25.0))
        }

        longRaw = accLp dot forward
    }

    fun onGyroscope(x: Float, y: Float, z: Float, tNs: Long) {
        if (!hasUp) { lastGyroNs = tNs; return }
        val dt = if (lastGyroNs == 0L) 0.0 else ((tNs - lastGyroNs) / 1e9).coerceIn(0.0, 0.1)
        lastGyroNs = tNs
        if (dt <= 0.0) return

        val w = Vec3(x.toDouble(), y.toDouble(), z.toDouble())
        val rollRate = w dot forward          // + = rolling to the right
        val yawBike = w dot up
        val pitchBike = w dot left

        // Turn rate about the true vertical, using the current lean estimate
        turnRateRad = yawBike * cos(leanRad) + pitchBike * sin(leanRad)

        val v = speedMps
        val requiredLean = -atan(v * turnRateRad / G)                // right positive
        val tilt = atan2(accLp dot left, accLp dot up)               // right positive
        val reference = tilt + requiredLean

        // ---- Off-the-mount / handling detection ----
        // On the bike the net force on the phone stays close to the bike's "up" axis (even in
        // corners) and nothing spins faster than ~2 rad/s. In a hand, neither holds.
        val g = accLp.length()
        val offAngle = Math.toDegrees(kotlin.math.acos(((accLp.normalized()) dot up).coerceIn(-1.0, 1.0)))
        val spin = w.length()
        val disturbed = spin > MAX_SPIN || g < 5.0 || g > 16.0 || offAngle > OFF_MOUNT_DEG
        if (disturbed) {
            mounted = false
            steadyS = 0.0
        } else if (!mounted) {
            steadyS = if (offAngle < 20.0 && spin < 1.5) steadyS + dt else 0.0
            if (steadyS > SETTLE_S) {
                // Back in the mount and steady: restart the lean estimate from the reference
                mounted = true
                leanRad = reference.coerceIn(-MAX_LEAN, MAX_LEAN)
                leanSmoothRad = leanRad
            }
        }

        val k = alpha(dt, 0.9)
        leanRad = ((leanRad + rollRate * dt) * (1 - k) + reference * k).coerceIn(-MAX_LEAN, MAX_LEAN)
        leanSmoothRad += (leanRad - leanSmoothRad) * alpha(dt, 0.25)

        // Physics check: lean far beyond what this speed and turn rate can produce is a glitch
        val plausible = abs(Math.toDegrees(leanSmoothRad)) <= abs(Math.toDegrees(requiredLean)) + PHYSICS_MARGIN_DEG
        leanOk = mounted && (v < 4.2 || plausible)

        val corner = v * turnRateRad / G
        cornerG += (corner - cornerG) * alpha(dt, 0.3)

        longSmooth += ((longRaw - longBias) / G - longSmooth) * alpha(dt, 0.3)
        longG = longSmooth
    }

    private fun alpha(dt: Double, tau: Double) = 1.0 - exp(-dt / tau)

    companion object {
        const val G = 9.80665
        val MAX_LEAN = Math.toRadians(65.0)    // no street bike leans further
        const val MAX_SPIN = 4.0               // rad/s; a bike never rotates this fast
        const val OFF_MOUNT_DEG = 45.0
        const val SETTLE_S = 3.0
        const val PHYSICS_MARGIN_DEG = 25.0
    }
}
