package com.trixride

import android.content.Context
import android.location.Location
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** Lean counts for one threshold. */
data class LeanBand(val left: Int, val right: Int, val secondsAbove: Double, val longestS: Double) {
    val total get() = left + right
}

/**
 * Per-ride numbers that need the full sample file (lean counts, climb, places, route sketch).
 * Worked out once and cached in stats.json next to the ride.
 */
data class RideStats(
    val bands: Map<Int, LeanBand>,
    val climbM: Double,
    val maxAltM: Double,
    val places: Set<String>,
    val thumb: List<Pair<Double, Double>>
) {
    fun band(th: Int): LeanBand = bands[th] ?: bands[30] ?: LeanBand(0, 0, 0.0, 0.0)

    fun toJson(): JSONObject {
        val b = JSONObject()
        for ((k, v) in bands) b.put(k.toString(), JSONArray(listOf(v.left, v.right, v.secondsAbove, v.longestS)))
        val t = JSONArray()
        for ((la, lo) in thumb) t.put(JSONArray(listOf(la, lo)))
        return JSONObject().put("v", VERSION).put("bands", b).put("climbM", climbM).put("maxAltM", maxAltM)
            .put("places", JSONArray(places.toList())).put("thumb", t)
    }

    companion object {
        const val VERSION = 2   // 2: lean cleaning (off-mount, 65° cap, physics check)
        val THRESHOLDS = listOf(20, 25, 30, 35, 40, 45)

        fun fromJson(j: JSONObject): RideStats? {
            if (j.optInt("v") != VERSION) return null
            val bj = j.getJSONObject("bands")
            val bands = HashMap<Int, LeanBand>()
            for (k in bj.keys()) {
                val a = bj.getJSONArray(k)
                bands[k.toInt()] = LeanBand(a.getInt(0), a.getInt(1), a.getDouble(2), a.getDouble(3))
            }
            val pl = j.getJSONArray("places")
            val places = (0 until pl.length()).map { pl.getString(it) }.toSet()
            val tj = j.getJSONArray("thumb")
            val thumb = (0 until tj.length()).map { val p = tj.getJSONArray(it); p.getDouble(0) to p.getDouble(1) }
            return RideStats(bands, j.optDouble("climbM", 0.0), j.optDouble("maxAltM", Double.NaN), places, thumb)
        }

        fun compute(d: RideData): RideStats {
            val bands = THRESHOLDS.associateWith { th ->
                val s = d.leanStats(th.toFloat())
                LeanBand(s.left, s.right, s.secondsAbove, s.longestSeconds)
            }
            var maxAlt = Double.NaN
            for (a in d.fixAlt) if (!a.isNaN() && (maxAlt.isNaN() || a > maxAlt)) maxAlt = a
            val places = Places.visited(d)
            val step = maxOf(1, d.points.size / 80)
            val thumb = d.points.filterIndexed { i, _ -> i % step == 0 }.map { it.latitude to it.longitude }
            return RideStats(bands, d.climbM, maxAlt, places, thumb)
        }
    }
}

object StatsCache {
    /** Cached stats, computing (and saving) them if needed. Call off the main thread. */
    fun get(ctx: Context, id: String, preloaded: RideData? = null): RideStats {
        val dir = RideStore.dir(ctx, id)
        val f = File(dir, "stats.json")
        try {
            if (f.exists()) RideStats.fromJson(JSONObject(f.readText()))?.let { return it }
        } catch (_: Exception) {}
        val data = preloaded ?: RideData.load(File(dir, "samples.csv"))
        val stats = RideStats.compute(data)
        if (id != RideState.rideId) {
            fixSummary(dir, data)
            try { f.writeText(stats.toJson().toString()) } catch (_: Exception) {}
        }
        return stats
    }

    /** Recomputes lean / g maxima from the cleaned samples so impossible values are removed. */
    private fun fixSummary(dir: File, d: RideData) {
        val s = RideStore.load(dir) ?: return
        if (s.cleanV >= CLEAN_VERSION || d.lean.isEmpty()) return
        val (left, right) = d.heldMaxLean()
        var corner = 0.0; var brake = 0.0; var accel = 0.0
        for (i in d.lean.indices) {
            if (!d.leanOk[i]) continue
            if (d.speed[i] > RideRecorder.MIN_STAT_SPEED) corner = maxOf(corner, kotlin.math.abs(d.cornerG[i]).toDouble())
            if (d.speed[i] > 2f) { brake = maxOf(brake, -d.longG[i].toDouble()); accel = maxOf(accel, d.longG[i].toDouble()) }
        }
        RideStore.save(dir, s.copy(
            maxLeanLeftDeg = left, maxLeanRightDeg = right,
            maxCornerG = corner, maxBrakeG = brake, maxAccelG = accel, cleanV = CLEAN_VERSION
        ))
    }

    const val CLEAN_VERSION = 1
}

/** A finished ride plus its cached stats. */
data class RideAgg(val s: RideSummary, val st: RideStats)

fun loadAllRides(ctx: Context, includePending: Boolean = false): List<RideAgg> =
    RideStore.list(ctx)
        .filter { it.id != RideState.rideId && (includePending || !it.pending) }
        .map {
            val st = StatsCache.get(ctx, it.id)
            // Stats may have just corrected the summary, so read it again
            RideAgg(RideStore.load(RideStore.dir(ctx, it.id)) ?: it, st)
        }

/**
 * Utah places for the place medals. A ride "visits" a place when one of its GPS points comes
 * within the radius of any of the place's points (and above minAltM, if set).
 */
object Places {
    data class Spot(val lat: Double, val lon: Double, val radiusM: Float)
    data class Place(val id: String, val name: String, val spots: List<Spot>, val minAltM: Double = Double.NaN)

    val ALL = listOf(
        Place("arches", "Arches", listOf(Spot(38.7012, -109.5649, 2000f), Spot(38.7829, -109.5947, 1500f))),
        Place("canyonlands", "Canyonlands", listOf(
            Spot(38.4597, -109.8211, 3000f), Spot(38.3112, -109.8566, 2000f), Spot(38.1673, -109.7590, 3000f))),
        Place("capitolreef", "Capitol Reef", listOf(Spot(38.2915, -111.2616, 3000f))),
        Place("bryce", "Bryce Canyon", listOf(Spot(37.6402, -112.1696, 2500f), Spot(37.6230, -112.1660, 2000f))),
        Place("zion", "Zion", listOf(
            Spot(37.2001, -112.9871, 2500f), Spot(37.2128, -112.9410, 2000f), Spot(37.4535, -113.2253, 2000f))),
        Place("hogback", "The Hogback", listOf(Spot(37.8358, -111.4185, 2000f))),
        Place("moki", "Moki Dugway", listOf(Spot(37.2765, -109.9386, 2000f))),
        Place("mirrorlake", "Mirror Lake Highway", listOf(Spot(40.6883, -110.8981, 1500f))),
        Place("saltflats", "Bonneville Salt Flats", listOf(Spot(40.7629, -113.8957, 4000f))),
        Place("monumentvalley", "Monument Valley", listOf(Spot(36.9831, -110.1123, 3000f), Spot(37.1012, -109.9908, 1500f))),
        Place("nebo", "Nebo Loop", listOf(Spot(39.8216, -111.7604, 10000f)), minAltM = 2440.0)
    )

    val MIGHTY_FIVE = setOf("arches", "canyonlands", "capitolreef", "bryce", "zion")

    fun visited(d: RideData): Set<String> {
        val out = HashSet<String>()
        val res = FloatArray(1)
        for (i in d.points.indices) {
            val p = d.points[i]
            for (pl in ALL) {
                if (pl.id in out) continue
                if (!pl.minAltM.isNaN() && (d.fixAlt[i].isNaN() || d.fixAlt[i] < pl.minAltM)) continue
                for (sp in pl.spots) {
                    Location.distanceBetween(p.latitude, p.longitude, sp.lat, sp.lon, res)
                    if (res[0] <= sp.radiusM) { out.add(pl.id); break }
                }
            }
        }
        return out
    }
}
