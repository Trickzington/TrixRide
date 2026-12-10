package com.trixride

import android.content.Context
import org.json.JSONObject
import java.time.DayOfWeek
import java.time.Instant
import java.time.ZoneId
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

enum class Tier { BRONZE, SILVER, GOLD }

/** Running totals built up ride by ride, oldest first. */
class Life {
    var rides = 0
    var distM = 0.0
    var movingS = 0.0
    var corners30 = 0
    var climbM = 0.0
    var maxLeanDeg = 0.0
    var maxDayDistM = 0.0
    var maxRideDurS = 0.0
    var maxRideCorners30 = 0
    var maxRideClimbM = 0.0
    var maxAltM = 0.0
    var ambidextrous = false
    var smooth20 = false
    var silk50 = false
    var earlyBird = false
    var nightOwl = false
    var weekendWarrior = false
    var winterRide = false
    var bestWeekStreak = 0
    var autoRides = 0
    var notes = 0
    val seasons = HashSet<Int>()
    val places = HashSet<String>()

    private val dayDist = HashMap<Long, Double>()
    private val rideDays = HashSet<Long>()
    private val weeks = HashSet<Long>()

    fun add(r: RideAgg) {
        val s = r.s
        val st = r.st
        val zone = ZoneId.systemDefault()
        val start = Instant.ofEpochMilli(s.startMs).atZone(zone)
        val end = Instant.ofEpochMilli(s.endMs).atZone(zone)
        val day = start.toLocalDate().toEpochDay()

        rides++
        distM += s.distanceM
        movingS += s.movingS
        val b30 = st.band(CORNER_DEG)   // corner medals count corners past 27°
        corners30 += b30.total
        climbM += st.climbM
        maxLeanDeg = max(maxLeanDeg, max(s.maxLeanLeftDeg, s.maxLeanRightDeg))
        val dd = (dayDist[day] ?: 0.0) + s.distanceM
        dayDist[day] = dd
        maxDayDistM = max(maxDayDistM, dd)
        maxRideDurS = max(maxRideDurS, s.durationS)
        maxRideCorners30 = max(maxRideCorners30, b30.total)
        maxRideClimbM = max(maxRideClimbM, st.climbM)
        if (!st.maxAltM.isNaN()) maxAltM = max(maxAltM, st.maxAltM)

        val mx = max(b30.left, b30.right)
        if (b30.total >= 20 && abs(b30.left - b30.right) <= 0.1 * mx) ambidextrous = true
        if (s.distanceM >= 20 * MI && s.maxBrakeG <= 0.4) smooth20 = true
        if (s.distanceM >= 50 * MI && s.maxBrakeG <= 0.3) silk50 = true
        if (start.hour in 4..6) earlyBird = true
        if (end.hour >= 21 || end.hour < 3 || start.hour >= 21) nightOwl = true

        // Weekend warrior: Saturday and the following Sunday
        rideDays.add(day)
        val dow = start.dayOfWeek
        if (dow == DayOfWeek.SUNDAY && (day - 1) in rideDays) weekendWarrior = true
        if (dow == DayOfWeek.SATURDAY && (day + 1) in rideDays) weekendWarrior = true

        val month = start.monthValue
        if (month == 12 || month <= 2) winterRide = true
        seasons.add(when (month) { 12, 1, 2 -> 0; 3, 4, 5 -> 1; 6, 7, 8 -> 2; else -> 3 })

        // Weekly streak (weeks start on Monday)
        weeks.add((day - (dow.value - 1)) / 7)
        var best = 0
        var run = 0
        var prev = Long.MIN_VALUE
        for (w in weeks.sorted()) {
            run = if (w == prev + 1) run + 1 else 1
            best = max(best, run)
            prev = w
        }
        bestWeekStreak = best

        if (s.autoStarted) autoRides++
        if (s.note.isNotBlank()) notes++
        places.addAll(st.places)
    }

    companion object {
        const val MI = 1609.344
        const val FT = 0.3048
        const val CORNER_DEG = 27
    }
}

class Medal(
    val id: String,
    val name: String,
    val desc: String,
    val tier: Tier,
    val group: String,
    /** 0..1 progress; 1 means earned. */
    val progress: (Life) -> Double
)

data class EarnedMedal(val medal: Medal, val timeMs: Long, val rideId: String)

object Medals {
    private const val MI = Life.MI
    private const val FT = Life.FT
    private fun frac(v: Double, goal: Double) = min(1.0, v / goal)
    private fun flag(b: Boolean) = if (b) 1.0 else 0.0

    val ALL: List<Medal> = buildList {
        val b = Tier.BRONZE; val s = Tier.SILVER; val g = Tier.GOLD
        // Distance, lifetime
        add(Medal("mi100", "First hundred", "Ride 100 miles in total", b, "Distance") { frac(it.distM, 100 * MI) })
        add(Medal("mi500", "Five hundred", "Ride 500 miles in total", b, "Distance") { frac(it.distM, 500 * MI) })
        add(Medal("mi1000", "Odometer", "Ride 1,000 miles in total", s, "Distance") { frac(it.distM, 1000 * MI) })
        add(Medal("mi2500", "Road regular", "Ride 2,500 miles in total", s, "Distance") { frac(it.distM, 2500 * MI) })
        add(Medal("mi5000", "Five thousand", "Ride 5,000 miles in total", g, "Distance") { frac(it.distM, 5000 * MI) })
        add(Medal("mi10000", "Ten thousand", "Ride 10,000 miles in total", g, "Distance") { frac(it.distM, 10000 * MI) })
        add(Medal("globe", "Globe", "Ride 24,901 miles, once around the Earth", g, "Distance") { frac(it.distM, 24901 * MI) })
        // Distance, one day
        add(Medal("day50", "Half century", "Ride 50 miles in a day", b, "Big days") { frac(it.maxDayDistM, 50 * MI) })
        add(Medal("day100", "Century", "Ride 100 miles in a day", s, "Big days") { frac(it.maxDayDistM, 100 * MI) })
        add(Medal("day200", "Double century", "Ride 200 miles in a day", g, "Big days") { frac(it.maxDayDistM, 200 * MI) })
        add(Medal("day300", "Iron day", "Ride 300 miles in a day", g, "Big days") { frac(it.maxDayDistM, 300 * MI) })
        // Ride count
        add(Medal("r1", "First ride", "Record your first ride", b, "Rides") { frac(it.rides.toDouble(), 1.0) })
        add(Medal("r10", "Ten rides", "Record 10 rides", b, "Rides") { frac(it.rides.toDouble(), 10.0) })
        add(Medal("r25", "Twenty-five", "Record 25 rides", s, "Rides") { frac(it.rides.toDouble(), 25.0) })
        add(Medal("r50", "Fifty", "Record 50 rides", s, "Rides") { frac(it.rides.toDouble(), 50.0) })
        add(Medal("r100", "Centurion", "Record 100 rides", g, "Rides") { frac(it.rides.toDouble(), 100.0) })
        // Time in the saddle
        add(Medal("t2h", "Two-hour tour", "One ride of 2 hours or more", b, "Time") { frac(it.maxRideDurS, 7200.0) })
        add(Medal("t4h", "Long haul", "One ride of 4 hours or more", s, "Time") { frac(it.maxRideDurS, 14400.0) })
        add(Medal("h50", "Fifty hours", "50 hours of riding in total", s, "Time") { frac(it.movingS, 50 * 3600.0) })
        add(Medal("h100", "Hundred hours", "100 hours of riding in total", g, "Time") { frac(it.movingS, 100 * 3600.0) })
        // Corners (past 27°)
        add(Medal("c10", "Warming up", "10 corners past 27° in one ride", b, "Corners") { frac(it.maxRideCorners30.toDouble(), 10.0) })
        add(Medal("c25", "Twisty", "25 corners past 27° in one ride", b, "Corners") { frac(it.maxRideCorners30.toDouble(), 25.0) })
        add(Medal("c50", "Switchback", "50 corners past 27° in one ride", s, "Corners") { frac(it.maxRideCorners30.toDouble(), 50.0) })
        add(Medal("c100", "Corner carver", "100 corners past 27° in one ride", g, "Corners") { frac(it.maxRideCorners30.toDouble(), 100.0) })
        add(Medal("cl500", "Five hundred turns", "500 corners past 27° in total", b, "Corners") { frac(it.corners30.toDouble(), 500.0) })
        add(Medal("cl1000", "Thousand turns", "1,000 corners past 27° in total", s, "Corners") { frac(it.corners30.toDouble(), 1000.0) })
        add(Medal("cl5000", "Corner king", "5,000 corners past 27° in total", g, "Corners") { frac(it.corners30.toDouble(), 5000.0) })
        // Lean, kept modest
        add(Medal("lean20", "Tipping in", "Lean past 20°", b, "Lean") { frac(it.maxLeanDeg, 20.0) })
        add(Medal("lean30", "Leaning in", "Lean past 30°", s, "Lean") { frac(it.maxLeanDeg, 30.0) })
        add(Medal("lean35", "Carving", "Lean past 35°", g, "Lean") { frac(it.maxLeanDeg, 35.0) })
        // Skill
        add(Medal("ambi", "Ambidextrous", "20+ corners past 27° in a ride, left and right within 10%", s, "Skill") { flag(it.ambidextrous) })
        add(Medal("smooth", "Smooth operator", "20+ miles without braking harder than 0.4 g", s, "Skill") { flag(it.smooth20) })
        add(Medal("silk", "Silk", "50+ miles without braking harder than 0.3 g", g, "Skill") { flag(it.silk50) })
        // Climbing
        add(Medal("climb1k", "Hill climber", "Climb 1,000 ft in one ride", b, "Climbing") { frac(it.maxRideClimbM, 1000 * FT) })
        add(Medal("climb5k", "Mountain goat", "Climb 5,000 ft in one ride", s, "Climbing") { frac(it.maxRideClimbM, 5000 * FT) })
        add(Medal("thinair", "Thin air", "Ride above 10,000 ft", g, "Climbing") { frac(it.maxAltM, 10000 * FT) })
        add(Medal("everest", "Everest", "Climb 29,032 ft in total", s, "Climbing") { frac(it.climbM, 29032 * FT) })
        add(Medal("climb100k", "Sky high", "Climb 100,000 ft in total", g, "Climbing") { frac(it.climbM, 100000 * FT) })
        // Calendar and habits
        add(Medal("early", "Early bird", "Head out before 7 AM", b, "Habits") { flag(it.earlyBird) })
        add(Medal("night", "Night owl", "Be riding after 9 PM", b, "Habits") { flag(it.nightOwl) })
        add(Medal("weekend", "Weekend warrior", "Ride Saturday and Sunday of the same weekend", b, "Habits") { flag(it.weekendWarrior) })
        add(Medal("streak4", "Four in a row", "Ride every week for 4 weeks", b, "Habits") { frac(it.bestWeekStreak.toDouble(), 4.0) })
        add(Medal("streak10", "Ten-week streak", "Ride every week for 10 weeks", s, "Habits") { frac(it.bestWeekStreak.toDouble(), 10.0) })
        add(Medal("streak26", "Half-year streak", "Ride every week for 26 weeks", g, "Habits") { frac(it.bestWeekStreak.toDouble(), 26.0) })
        add(Medal("winter", "Winter rider", "Ride in December, January or February", s, "Habits") { flag(it.winterRide) })
        add(Medal("seasons", "Four seasons", "Ride in winter, spring, summer and fall", g, "Habits") { frac(it.seasons.size.toDouble(), 4.0) })
        // Utah places
        fun place(id: String, name: String, tier: Tier) =
            add(Medal("p_$id", name, "Ride through $name", tier, "Utah") { flag(id in it.places) })
        place("arches", "Arches", s)
        place("canyonlands", "Canyonlands", s)
        place("capitolreef", "Capitol Reef", s)
        place("bryce", "Bryce Canyon", s)
        place("zion", "Zion", s)
        add(Medal("mighty5", "Mighty Five", "Ride through all five of Utah's national parks", g, "Utah") {
            it.places.count { p -> p in Places.MIGHTY_FIVE } / 5.0
        })
        add(Medal("p_hogback", "The Hogback", "Ride the Hogback on Highway 12", s, "Utah") { flag("hogback" in it.places) })
        add(Medal("p_moki", "Moki Dugway", "Ride the Moki Dugway", s, "Utah") { flag("moki" in it.places) })
        add(Medal("p_mirrorlake", "Mirror Lake summit", "Cross Bald Mountain Pass on the Mirror Lake Highway", s, "Utah") { flag("mirrorlake" in it.places) })
        add(Medal("p_saltflats", "Salt Flats", "Ride past the Bonneville Salt Flats", b, "Utah") { flag("saltflats" in it.places) })
        add(Medal("p_monumentvalley", "Monument Valley", "Ride into Monument Valley", s, "Utah") { flag("monumentvalley" in it.places) })
        add(Medal("p_nebo", "Nebo Loop", "Ride over the top of the Nebo Loop", b, "Utah") { flag("nebo" in it.places) })
        // Extras
        add(Medal("cardo", "Cardo crew", "10 rides started by your Cardo", b, "Extras") { frac(it.autoRides.toDouble(), 10.0) })
        add(Medal("scribe", "Scribe", "Write notes on 10 rides", b, "Extras") { frac(it.notes.toDouble(), 10.0) })
    }

    class Result(val life: Life, val earned: Map<String, EarnedMedal>) {
        fun progress(m: Medal) = if (m.id in earned) 1.0 else m.progress(life).coerceIn(0.0, 0.999)
    }

    /** Replays all rides oldest-first to find what's earned and when. Call off the main thread. */
    fun evaluate(rides: List<RideAgg>): Result {
        val life = Life()
        val earned = LinkedHashMap<String, EarnedMedal>()
        for (r in rides.sortedBy { it.s.startMs }) {
            life.add(r)
            for (m in ALL) {
                if (m.id !in earned && m.progress(life) >= 1.0) earned[m.id] = EarnedMedal(m, r.s.endMs, r.s.id)
            }
        }
        return Result(life, earned)
    }

    /** Finds newly earned medals since last time, saves them, and posts a notification. */
    @Synchronized
    fun checkAndNotify(ctx: Context) {
        try {
            val prefs = Prefs(ctx)
            val result = evaluate(loadAllRides(ctx))
            val stored = JSONObject(prefs.medalsJson)
            // Drop medals that no longer hold (e.g. a bad lean reading was corrected)
            for (id in stored.keys().asSequence().toList()) if (id !in result.earned) stored.remove(id)
            val newNames = ArrayList<String>()
            for ((id, e) in result.earned) {
                if (!stored.has(id)) {
                    stored.put(id, JSONObject().put("t", e.timeMs).put("r", e.rideId))
                    newNames.add(e.medal.name)
                }
            }
            prefs.medalsJson = stored.toString()
            Notifications.medalsUnlocked(ctx, newNames)
        } catch (_: Exception) {}
    }
}
