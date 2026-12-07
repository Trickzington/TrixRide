package com.trixride

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import java.text.SimpleDateFormat
import java.time.Instant
import java.time.ZoneId
import java.time.format.TextStyle
import java.util.Date
import java.util.Locale

/** Lifetime totals, personal records and medals. */
class LifetimeActivity : Activity() {

    private lateinit var prefs: Prefs
    private lateinit var scroll: ScrollView
    private lateinit var body: LinearLayout
    private var rides: List<RideAgg> = emptyList()
    private var result: Medals.Result? = null
    private var filter = "all"
    private var medalsCard: LinearLayout? = null
    private var medalGrid: LinearLayout? = null
    private val filterPills = HashMap<String, TextView>()

    override fun onCreate(savedInstanceState: Bundle?) {
        requestWindowFeature(Window.FEATURE_NO_TITLE)
        super.onCreate(savedInstanceState)
        prefs = Prefs(this)
        val root = column(14)
        root.addView(row().apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(6), 0, 0)
            addView(TextView(context).apply {
                text = "‹"; textSize = 26f; setPadding(dp(4), 0, dp(14), dp(4))
                setOnClickListener { finish() }
            })
            addView(TextView(context).apply { text = "Lifetime"; textSize = 24f; typeface = Fonts.medium })
        })
        body = column(0)
        body.addView(label("Adding up every mile…", 14f))
        root.addView(body, matchWrap())
        scroll = ScrollView(this).apply { addView(root) }
        setContentView(scroll)

        val app = applicationContext
        Thread {
            val all = try { loadAllRides(app) } catch (e: Exception) { emptyList() }
            val res = Medals.evaluate(all)
            runOnUiThread {
                rides = all
                result = res
                render()
                if (intent.getBooleanExtra(EXTRA_MEDALS, false)) {
                    scroll.post { medalsCard?.let { scroll.smoothScrollTo(0, it.top) } }
                }
            }
        }.start()
    }

    private fun openRide(id: String) {
        startActivity(Intent(this, RideDetailActivity::class.java).putExtra("id", id))
    }

    private fun render() {
        val res = result ?: return
        val life = res.life
        val metric = prefs.metric
        val th = prefs.leanThreshold
        body.removeAllViews()

        val first = rides.minByOrNull { it.s.startMs }
        body.addView(TextView(this).apply {
            text = prefs.bikeName + (if (first != null) " · since " + SimpleDateFormat("MMM d, yyyy", Locale.US).format(Date(first.s.startMs)) else "")
            textSize = 13f; setPadding(dp(4), 0, 0, 0)
        })

        // ---- Totals ----
        val totals = card()
        val corners = rides.sumOf { it.st.band(th).total }
        val leanedS = rides.sumOf { it.st.band(th).secondsAbove }
        val climbFt = life.climbM / Life.FT
        val tiles = listOf(
            String.format(Locale.US, "%,.0f", Units.distanceValue(life.distM, metric)) to (if (metric) "Kilometers" else "Miles"),
            Units.hours(life.movingS) to "Hours ridden",
            life.rides.toString() to "Rides",
            String.format(Locale.US, "%,d", corners) to "Corners past $th°",
            (if (metric) String.format(Locale.US, "%,.0f", life.climbM) else String.format(Locale.US, "%,.0f", climbFt)) to
                (if (metric) "Meters climbed" else "Feet climbed"),
            Units.hours(leanedS) to "Hours leaned over"
        ).map { (v, c) -> statTile(v, c, Palette.TEAL_LIGHT) }
        totals.addView(tileGrid(tiles, 3), matchWrap())
        val chips = listOf(
            String.format(Locale.US, "%.1f%% around the world", life.distM / (24901 * Life.MI) * 100),
            String.format(Locale.US, "%.1f× up Everest", life.climbM / 8849.0),
            String.format(Locale.US, "Salt Lake → St. George ×%.1f", life.distM / (303 * Life.MI))
        )
        val chipBox = column(0).apply { setPadding(0, dp(10), 0, 0) }
        for (c in chips) chipBox.addView(row().apply {
            setPadding(0, dp(3), 0, dp(3))
            addView(chip(c, Palette.TEAL_LIGHT))
        })
        totals.addView(chipBox)
        body.addView(totals)

        // ---- Personal records ----
        if (rides.isNotEmpty()) {
            val rec = card()
            rec.addView(label("Personal records", 17f, bold = true))
            fun record(title: String, value: String, ride: RideAgg?, sub: String? = null) {
                rec.addView(View(this).apply { setBackgroundColor(0x22888888) },
                    LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1)).apply { topMargin = dp(6) })
                rec.addView(row().apply {
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(0, dp(8), 0, dp(2))
                    addView(column(0).apply {
                        addView(TextView(context).apply { text = title; textSize = 13.5f; typeface = Fonts.medium })
                        val subText = sub ?: ride?.let { rideName(it.s.startMs) + ", " + SimpleDateFormat("MMM d", Locale.US).format(Date(it.s.startMs)) }
                        if (subText != null) addView(TextView(context).apply { text = subText; textSize = 12f })
                    }, weighted())
                    addView(TextView(context).apply { text = value; textSize = 15f; typeface = Fonts.medium; setTextColor(Palette.TEAL_LIGHT) })
                    if (ride != null) setOnClickListener { openRide(ride.s.id) }
                }, matchWrap())
            }
            val fastest = rides.maxBy { it.s.maxSpeedMps }
            record("Top speed", Units.speed(fastest.s.maxSpeedMps, metric), fastest)
            val leanL = rides.maxBy { it.s.maxLeanLeftDeg }
            val leanR = rides.maxBy { it.s.maxLeanRightDeg }
            val deeper = if (leanL.s.maxLeanLeftDeg >= leanR.s.maxLeanRightDeg) leanL else leanR
            record("Deepest lean", "L ${Units.deg(leanL.s.maxLeanLeftDeg)} · R ${Units.deg(leanR.s.maxLeanRightDeg)}", deeper)
            val twisty = rides.maxBy { it.st.band(th).total }
            record("Most corners in a ride", twisty.st.band(th).total.toString(), twisty)
            val longest = rides.maxBy { it.s.distanceM }
            record("Longest ride", Units.distance(longest.s.distanceM, metric), longest)
            val longTime = rides.maxBy { it.s.durationS }
            record("Longest time out", Units.duration(longTime.s.durationS), longTime)
            val sweeper = rides.maxBy { it.st.band(th).longestS }
            record("Longest single lean", String.format(Locale.US, "%.1f s", sweeper.st.band(th).longestS), sweeper)
            val braking = rides.maxBy { it.s.maxBrakeG }
            record("Hardest braking", Units.g(braking.s.maxBrakeG), braking)
            val climb = rides.maxBy { it.st.climbM }
            record("Biggest climb", if (metric) String.format(Locale.US, "%,.0f m", climb.st.climbM)
                else String.format(Locale.US, "%,.0f ft", climb.st.climbM / Life.FT), climb)
            record("Riding streak", "${life.bestWeekStreak} week" + (if (life.bestWeekStreak == 1) "" else "s"), null, "Weeks in a row with a ride")
            val zone = ZoneId.systemDefault()
            val fav = rides.groupingBy {
                val z = Instant.ofEpochMilli(it.s.startMs).atZone(zone)
                z.dayOfWeek.getDisplayName(TextStyle.FULL, Locale.US) + " " + rideName(it.s.startMs).split(" ")[1]
            }.eachCount().maxByOrNull { it.value }
            if (fav != null) record("Favorite time to ride", fav.key, null, "${fav.value} of ${rides.size} rides")
            body.addView(rec)
        }

        // ---- Medals ----
        val mc = card()
        medalsCard = mc
        mc.addView(row().apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(TextView(context).apply { text = "Medals"; textSize = 17f; typeface = Fonts.medium }, weighted())
            addView(TextView(context).apply { text = "${res.earned.size} of ${Medals.ALL.size}"; textSize = 13f; typeface = Fonts.medium })
        }, matchWrap())
        mc.addView(row().apply {
            setPadding(0, dp(10), 0, dp(6))
            for ((key, name) in listOf("all" to "All", "earned" to "Earned", "close" to "Almost there")) {
                val p = pill(name, filter == key) { filter = key; renderMedalGrid() }.apply {
                    textSize = 12.5f; setPadding(dp(14), dp(5), dp(14), dp(5))
                }
                filterPills[key] = p
                addView(p, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginEnd = dp(6) })
            }
        })
        val grid = column(0)
        medalGrid = grid
        mc.addView(grid, matchWrap())
        body.addView(mc)
        renderMedalGrid()
    }

    private fun renderMedalGrid() {
        val res = result ?: return
        val grid = medalGrid ?: return
        for ((k, p) in filterPills) {
            val on = k == filter
            p.background = roundRect(if (on) Palette.TEAL else withAlpha(Palette.TEAL, 0x2A), 24)
            p.setTextColor(if (on) android.graphics.Color.WHITE else Palette.TEAL_LIGHT)
        }
        grid.removeAllViews()
        val list = Medals.ALL.filter {
            when (filter) {
                "earned" -> it.id in res.earned
                "close" -> it.id !in res.earned && res.progress(it) >= 0.5
                else -> true
            }
        }.sortedBy { if (it.id in res.earned) 0 else 1 }
        if (list.isEmpty()) {
            grid.addView(label(if (filter == "earned") "No medals yet. Go ride!" else "Nothing close yet.", 13f))
            return
        }
        for (group in list.chunked(4)) {
            grid.addView(row().apply {
                setPadding(0, dp(8), 0, dp(4))
                for (i in 0 until 4) {
                    val m = group.getOrNull(i)
                    if (m == null) { addView(View(context), weighted()); continue }
                    val got = m.id in res.earned
                    addView(column(0).apply {
                        gravity = Gravity.CENTER_HORIZONTAL
                        setPadding(dp(2), 0, dp(2), 0)
                        addView(MedalView(context, 50).apply { tier = m.tier; this.earned = got })
                        addView(TextView(context).apply {
                            text = m.name; textSize = 11.5f; typeface = Fonts.medium; gravity = Gravity.CENTER
                            if (!got) alpha = 0.7f
                        })
                        if (!got) {
                            val p = res.progress(m)
                            addView(row().apply {
                                setPadding(dp(6), dp(4), dp(6), 0)
                                addView(View(context).apply { background = roundRect(Palette.TEAL_LIGHT, 2) },
                                    LinearLayout.LayoutParams(0, dp(4), p.toFloat().coerceAtLeast(0.001f)))
                                addView(View(context).apply { background = roundRect(0x33888888, 2) },
                                    LinearLayout.LayoutParams(0, dp(4), (1 - p).toFloat().coerceAtLeast(0f)))
                            }, matchWrap())
                        }
                        setOnClickListener { showMedal(m) }
                    }, weighted())
                }
            }, matchWrap())
        }
    }

    private fun showMedal(m: Medal) {
        val res = result ?: return
        val e = res.earned[m.id]
        val tier = m.tier.name.lowercase().replaceFirstChar { it.uppercase() }
        val msg = buildString {
            append(m.desc).append("\n\n").append("$tier medal · ${m.group}")
            if (e != null) append("\nEarned " + SimpleDateFormat("MMM d, yyyy", Locale.US).format(Date(e.timeMs)))
            else append(String.format(Locale.US, "\n%.0f%% of the way there", res.progress(m) * 100))
        }
        val b = AlertDialog.Builder(this).setTitle(m.name).setMessage(msg).setPositiveButton("OK", null)
        if (e != null && RideStore.dir(this, e.rideId).exists()) b.setNeutralButton("Open ride") { _, _ -> openRide(e.rideId) }
        b.show()
    }

    companion object {
        const val EXTRA_MEDALS = "medals"
    }
}

/** Every ride, newest first, grouped by month. */
class RidesActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        requestWindowFeature(Window.FEATURE_NO_TITLE)
        super.onCreate(savedInstanceState)
        val prefs = Prefs(this)
        val root = column(14)
        root.addView(row().apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(6), 0, dp(4))
            addView(TextView(context).apply {
                text = "‹"; textSize = 26f; setPadding(dp(4), 0, dp(14), dp(4))
                setOnClickListener { finish() }
            })
            addView(TextView(context).apply { text = "All trips"; textSize = 24f; typeface = Fonts.medium })
        })
        val list = column(0)
        list.addView(label("Loading…", 14f))
        root.addView(list, matchWrap())
        setContentView(ScrollView(this).apply { addView(root) })

        val app = applicationContext
        Thread {
            val all = try { loadAllRides(app) } catch (e: Exception) { emptyList() }
            runOnUiThread {
                list.removeAllViews()
                if (all.isEmpty()) list.addView(label("No rides yet.", 14f))
                var lastMonth = ""
                for (r in all.sortedByDescending { it.s.startMs }) {
                    val m = SimpleDateFormat("MMMM yyyy", Locale.US).format(Date(r.s.startMs))
                    if (m != lastMonth) {
                        list.addView(label(m, 15f, bold = true).apply { setPadding(dp(4), dp(14), 0, 0) })
                        lastMonth = m
                    }
                    list.addView(tripCard(r, prefs.metric, prefs.leanThreshold) {
                        startActivity(Intent(this, RideDetailActivity::class.java).putExtra("id", r.s.id))
                    })
                }
            }
        }.start()
    }
}
