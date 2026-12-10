package com.trixride

import android.content.Context
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

/** Small settings store. */
class Prefs(ctx: Context) {
    private val sp = ctx.getSharedPreferences("trixride", Context.MODE_PRIVATE)

    var cardoAddress: String?
        get() = sp.getString("cardo_addr", null)
        set(v) = sp.edit().putString("cardo_addr", v).apply()

    var cardoName: String?
        get() = sp.getString("cardo_name", null)
        set(v) = sp.edit().putString("cardo_name", v).apply()

    var autoStart: Boolean
        get() = sp.getBoolean("auto_start", true)
        set(v) = sp.edit().putBoolean("auto_start", v).apply()

    var metric: Boolean
        get() = sp.getBoolean("metric", false)
        set(v) = sp.edit().putBoolean("metric", v).apply()

    /** Lean angle (degrees) that counts as a "significant lean" in the lean counter. */
    var leanThreshold: Int
        get() = sp.getInt("lean_threshold", 30)
        set(v) = sp.edit().putInt("lean_threshold", v).apply()

    var bikeName: String
        get() = sp.getString("bike_name", null) ?: "My bike"
        set(v) = sp.edit().putString("bike_name", v.trim().ifEmpty { "My bike" }).apply()

    /** Earned medals as JSON: id -> {t: time ms, r: ride id}. */
    var medalsJson: String
        get() = sp.getString("medals", "{}") ?: "{}"
        set(v) = sp.edit().putString("medals", v).apply()

    var firstRunDone: Boolean
        get() = sp.getBoolean("first_run_done", false)
        set(v) = sp.edit().putBoolean("first_run_done", v).apply()

    var lastDiscardedMs: Long
        get() = sp.getLong("last_discarded", 0L)
        set(v) = sp.edit().putLong("last_discarded", v).apply()

    var calibrationUp: Vec3?
        get() = if (!sp.contains("cal_x")) null else Vec3(
            sp.getFloat("cal_x", 0f).toDouble(),
            sp.getFloat("cal_y", 0f).toDouble(),
            sp.getFloat("cal_z", 0f).toDouble()
        )
        set(v) {
            val e = sp.edit()
            if (v == null) e.remove("cal_x").remove("cal_y").remove("cal_z")
            else e.putFloat("cal_x", v.x.toFloat()).putFloat("cal_y", v.y.toFloat()).putFloat("cal_z", v.z.toFloat())
            e.apply()
        }
}

/** Live state shared between the recording service and the screens (same process). */
object RideState {
    @Volatile var recording = false
    @Volatile var rideId: String? = null
    @Volatile var startMs = 0L
    @Volatile var distanceM = 0.0
    @Volatile var autoStarted = false
    /** Auto-started and waiting for the rider to pull away (nothing is saved yet). */
    @Volatile var waiting = false
    @Volatile var lastError: String? = null
}

data class RideSummary(
    val id: String,
    val startMs: Long,
    val endMs: Long,
    val distanceM: Double,
    val movingS: Double,
    val maxSpeedMps: Double,
    val maxLeanLeftDeg: Double,
    val maxLeanRightDeg: Double,
    val maxBrakeG: Double,
    val maxAccelG: Double,
    val maxCornerG: Double,
    val autoStarted: Boolean,
    val inProgress: Boolean,
    val note: String = "",
    /** Auto recording that didn't look like a ride; waiting for Keep / Discard. */
    val pending: Boolean = false,
    /** Version of the lean-cleaning pass applied to the stored maxima. */
    val cleanV: Int = 0
) {
    val durationS get() = (endMs - startMs) / 1000.0
    val avgMovingSpeedMps get() = if (movingS > 1) distanceM / movingS else 0.0

    fun toJson(): JSONObject = JSONObject()
        .put("id", id).put("startMs", startMs).put("endMs", endMs)
        .put("distanceM", distanceM).put("movingS", movingS).put("maxSpeedMps", maxSpeedMps)
        .put("maxLeanLeftDeg", maxLeanLeftDeg).put("maxLeanRightDeg", maxLeanRightDeg)
        .put("maxBrakeG", maxBrakeG).put("maxAccelG", maxAccelG).put("maxCornerG", maxCornerG)
        .put("autoStarted", autoStarted).put("inProgress", inProgress)
        .put("note", note).put("pending", pending).put("cleanV", cleanV)

    companion object {
        fun fromJson(j: JSONObject) = RideSummary(
            j.getString("id"), j.getLong("startMs"), j.getLong("endMs"),
            j.optDouble("distanceM", 0.0), j.optDouble("movingS", 0.0), j.optDouble("maxSpeedMps", 0.0),
            j.optDouble("maxLeanLeftDeg", 0.0), j.optDouble("maxLeanRightDeg", 0.0),
            j.optDouble("maxBrakeG", 0.0), j.optDouble("maxAccelG", 0.0), j.optDouble("maxCornerG", 0.0),
            j.optBoolean("autoStarted", false), j.optBoolean("inProgress", false),
            j.optString("note", ""), j.optBoolean("pending", false), j.optInt("cleanV", 0)
        )
    }
}

/** Rides live in app storage: files/rides/<id>/summary.json + samples.csv */
object RideStore {
    fun root(ctx: Context) = File(ctx.filesDir, "rides").apply { mkdirs() }

    fun newRideDir(ctx: Context, startMs: Long): File {
        val id = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date(startMs))
        return File(root(ctx), id).apply { mkdirs() }
    }

    fun dir(ctx: Context, id: String) = File(root(ctx), id)

    fun list(ctx: Context): List<RideSummary> =
        (root(ctx).listFiles() ?: emptyArray())
            .mapNotNull { load(it) }
            .sortedByDescending { it.startMs }

    fun load(dir: File): RideSummary? = try {
        RideSummary.fromJson(JSONObject(File(dir, "summary.json").readText()))
    } catch (e: Exception) {
        null
    }

    fun save(dir: File, s: RideSummary) {
        val tmp = File(dir, "summary.json.tmp")
        tmp.writeText(s.toJson().toString())
        tmp.renameTo(File(dir, "summary.json"))
    }

    fun delete(ctx: Context, id: String) {
        dir(ctx, id).deleteRecursively()
    }

    fun update(ctx: Context, id: String, change: (RideSummary) -> RideSummary) {
        val d = dir(ctx, id)
        val s = load(d) ?: return
        save(d, change(s))
    }
}

/** Short history of auto-start events, shown in Settings to explain what happened. */
object AutoStartLog {
    private const val MAX = 60

    fun add(ctx: Context, msg: String) {
        try {
            val f = File(ctx.filesDir, "autostart.log")
            val stamp = SimpleDateFormat("MMM d h:mm a", Locale.US).format(Date())
            val lines = (if (f.exists()) f.readLines() else emptyList()) + "$stamp  $msg"
            f.writeText(lines.takeLast(MAX).joinToString("\n") + "\n")
        } catch (_: Exception) {}
    }

    fun read(ctx: Context): List<String> = try {
        File(ctx.filesDir, "autostart.log").readLines().filter { it.isNotBlank() }.reversed()
    } catch (e: Exception) { emptyList() }
}

object Units {
    fun speed(mps: Double, metric: Boolean) =
        if (metric) "${(mps * 3.6).roundToInt()} km/h" else "${(mps * 2.23694).roundToInt()} mph"

    fun speedValue(mps: Double, metric: Boolean) = if (metric) mps * 3.6 else mps * 2.23694
    fun speedUnit(metric: Boolean) = if (metric) "km/h" else "mph"

    fun distance(m: Double, metric: Boolean) =
        if (metric) String.format(Locale.US, "%.1f km", m / 1000.0)
        else String.format(Locale.US, "%.1f mi", m / 1609.344)

    fun duration(s: Double): String {
        val t = s.toLong().coerceAtLeast(0)
        val h = t / 3600
        val m = (t % 3600) / 60
        val sec = t % 60
        return if (h > 0) String.format(Locale.US, "%d:%02d:%02d", h, m, sec)
        else String.format(Locale.US, "%d:%02d", m, sec)
    }

    /** Short duration: h:mm for an hour or more, m:ss otherwise. */
    fun durationShort(s: Double): String {
        val t = s.toLong().coerceAtLeast(0)
        return if (t >= 3600) String.format(Locale.US, "%d:%02d", t / 3600, (t % 3600) / 60)
        else String.format(Locale.US, "%d:%02d", t / 60, t % 60)
    }

    fun hours(s: Double): String {
        val t = (s / 60).toLong()
        return String.format(Locale.US, "%,d:%02d", t / 60, t % 60)
    }

    fun distanceValue(m: Double, metric: Boolean) = if (metric) m / 1000.0 else m / 1609.344
    fun distanceUnit(metric: Boolean) = if (metric) "km" else "mi"

    fun g(v: Double) = String.format(Locale.US, "%.2f g", v)
    fun deg(v: Double) = "${v.roundToInt()}°"
}
