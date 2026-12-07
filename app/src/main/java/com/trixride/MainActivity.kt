package com.trixride

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.text.SimpleDateFormat
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.TextStyle
import java.util.Date
import java.util.Locale

/** A rounded pill button. */
fun Context.pill(text: String, filled: Boolean, accent: Int = Palette.TEAL, onClick: () -> Unit) = TextView(this).apply {
    this.text = text
    textSize = 14f
    typeface = Fonts.medium
    gravity = Gravity.CENTER
    setPadding(dp(18), dp(9), dp(18), dp(9))
    background = roundRect(if (filled) accent else withAlpha(accent, 0x8C), 24)
    setTextColor(Color.WHITE)
    setOnClickListener { onClick() }
}

class MainActivity : Activity() {

    private lateinit var prefs: Prefs
    private val ui = Handler(Looper.getMainLooper())
    private val zone: ZoneId = ZoneId.systemDefault()

    private lateinit var bikeLabel: TextView
    private lateinit var statusDot: View
    private lateinit var statusTitle: TextView
    private lateinit var statusText: TextView
    private lateinit var statusError: TextView
    private lateinit var startStop: TextView
    private lateinit var pendingBox: LinearLayout
    private lateinit var calendarBox: LinearLayout
    private lateinit var lifetimeBox: LinearLayout
    private lateinit var medalsBox: LinearLayout
    private lateinit var tripsBox: LinearLayout

    private var rides: List<RideAgg> = emptyList()
    private var pending: List<RideSummary> = emptyList()
    private var medalResult: Medals.Result? = null
    private var monthMode = false
    private var shownMonth: YearMonth = YearMonth.now()
    private var wasRecording = false
    private var loading = false

    override fun onCreate(savedInstanceState: Bundle?) {
        requestWindowFeature(Window.FEATURE_NO_TITLE)
        super.onCreate(savedInstanceState)
        prefs = Prefs(this)

        val root = column(14)

        // ---- Header: logo + bike name on the left, compact status box on the right ----
        val header = row().apply { gravity = Gravity.CENTER_VERTICAL; setPadding(0, dp(4), 0, 0) }
        header.addView(column(0).apply {
            gravity = Gravity.CENTER_HORIZONTAL
            addView(ImageView(context).apply {
                setImageResource(R.drawable.logo_badge)
                contentDescription = "TrixRide"
            }, LinearLayout.LayoutParams(dp(104), dp(104)))
            bikeLabel = TextView(context).apply {
                textSize = 13f; typeface = Fonts.medium; gravity = Gravity.CENTER
                maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END
            }
            addView(bikeLabel, LinearLayout.LayoutParams(dp(112), ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(4) })
        })
        val statusFrame = FrameLayout(this).apply { background = roundRect(0x16888888, 18) }
        val status = column(12).apply { setPadding(dp(12), dp(11), dp(12), dp(12)) }
        statusDot = View(this)
        status.addView(row().apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, dp(28), 0)
            addView(statusDot, LinearLayout.LayoutParams(dp(9), dp(9)).apply { marginEnd = dp(8) })
            statusTitle = TextView(context).apply { textSize = 13.5f; typeface = Fonts.medium; maxLines = 1 }
            addView(statusTitle)
        }, matchWrap())
        statusText = TextView(this).apply { textSize = 12f; setPadding(0, dp(3), 0, 0) }
        status.addView(statusText, matchWrap())
        startStop = pill("Start ride", true) { toggleRide() }
        status.addView(startStop, matchWrap().apply { topMargin = dp(10) })
        statusFrame.addView(status)
        statusFrame.addView(CogView(this).apply {
            contentDescription = "Settings"
            setOnClickListener { startActivity(Intent(this@MainActivity, SetupActivity::class.java)) }
        }, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP or Gravity.END))
        header.addView(statusFrame, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = dp(12) })
        root.addView(header, matchWrap())
        statusError = label("", 13f).apply { setTextColor(Palette.RED); visibility = View.GONE }
        root.addView(statusError, matchWrap())

        pendingBox = column(0)
        root.addView(pendingBox, matchWrap())

        calendarBox = card()
        root.addView(calendarBox)
        lifetimeBox = card().apply { setOnClickListener { openLifetime(false) } }
        root.addView(lifetimeBox)
        medalsBox = card().apply { setOnClickListener { openLifetime(true) } }
        root.addView(medalsBox)

        root.addView(row().apply {
            gravity = Gravity.BOTTOM
            setPadding(dp(4), dp(18), dp(4), 0)
            addView(TextView(context).apply { text = "Recent trips"; textSize = 17f; typeface = Fonts.medium }, weighted())
            addView(TextView(context).apply {
                text = "See all"; textSize = 13f; typeface = Fonts.medium; setTextColor(Palette.TEAL_LIGHT)
                setOnClickListener { startActivity(Intent(this@MainActivity, RidesActivity::class.java)) }
            })
        }, matchWrap())
        tripsBox = column(0)
        root.addView(tripsBox, matchWrap())

        setContentView(ScrollView(this).apply { addView(root) })

        if (!prefs.firstRunDone) {
            prefs.firstRunDone = true
            startActivity(Intent(this, SetupActivity::class.java))
        }
        handleIntent(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIntent(intent)
    }

    private fun handleIntent(i: Intent?) {
        if (i?.action == ACTION_START_RIDE && !RideState.recording) startRide()
    }

    override fun onResume() {
        super.onResume()
        bikeLabel.text = prefs.bikeName
        reload()
        ui.post(tick)
        CardoStarter.checkAlreadyConnected(this, "App opened")
    }

    override fun onPause() {
        super.onPause()
        ui.removeCallbacks(tick)
    }

    private val tick = object : Runnable {
        override fun run() {
            refreshStatus()
            if (wasRecording != RideState.recording) { wasRecording = RideState.recording; reload() }
            ui.postDelayed(this, 1000)
        }
    }

    private fun openLifetime(medals: Boolean) {
        startActivity(Intent(this, LifetimeActivity::class.java).putExtra(LifetimeActivity.EXTRA_MEDALS, medals))
    }

    // ------------------------------------------------------------------ status

    private fun dot(color: Int) {
        statusDot.background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(color) }
    }

    private fun refreshStatus() {
        val metric = prefs.metric
        when {
            RideState.recording && RideState.waiting -> {
                dot(Palette.AMBER)
                statusTitle.text = "Ready to record"
                statusText.text = "Waiting for you to ride off"
                startStop.text = "Stop"
                startStop.background = roundRect(Palette.RED, 24)
            }
            RideState.recording -> {
                dot(Palette.RED)
                val s = (System.currentTimeMillis() - RideState.startMs) / 1000.0
                statusTitle.text = "Recording" + if (RideState.autoStarted) " (auto)" else ""
                statusText.text = "${Units.duration(s)} · ${Units.distance(RideState.distanceM, metric)}"
                startStop.text = "Stop ride"
                startStop.background = roundRect(Palette.RED, 24)
            }
            prefs.cardoAddress != null && prefs.autoStart -> {
                dot(Palette.GREEN)
                statusTitle.text = "Auto-start armed"
                statusText.text = "Starts when your Cardo connects"
                startStop.text = "Start ride"
                startStop.background = roundRect(Palette.TEAL, 24)
            }
            else -> {
                dot(Color.GRAY)
                statusTitle.text = "Auto-start off"
                statusText.text = "Choose your Cardo in Settings"
                startStop.text = "Start ride"
                startStop.background = roundRect(Palette.TEAL, 24)
            }
        }
        val err = RideState.lastError
        statusError.text = err ?: ""
        statusError.visibility = if (err == null) View.GONE else View.VISIBLE
    }

    private fun toggleRide() {
        if (RideState.recording) RideRecordingService.stop(this) else startRide()
    }

    private fun startRide() {
        if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            Toast.makeText(this, "Location permission is needed first", Toast.LENGTH_LONG).show()
            startActivity(Intent(this, SetupActivity::class.java))
            return
        }
        RideState.lastError = null
        RideRecordingService.start(this, auto = false)
    }

    // ------------------------------------------------------------------ data

    private fun reload() {
        if (loading) return
        loading = true
        val app = applicationContext
        Thread {
            val all = try { loadAllRides(app, includePending = true) } catch (e: Exception) { emptyList() }
            val done = all.filter { !it.s.pending }
            val result = Medals.evaluate(done)
            runOnUiThread {
                rides = done
                pending = all.filter { it.s.pending }.map { it.s }
                medalResult = result
                loading = false
                render()
            }
            Medals.checkAndNotify(app)
        }.start()
    }

    private fun render() {
        renderPending()
        renderCalendar()
        renderLifetime()
        renderMedals()
        renderTrips()
    }

    private fun openRide(id: String) {
        startActivity(Intent(this, RideDetailActivity::class.java).putExtra("id", id))
    }

    // ------------------------------------------------------------------ pending

    private fun renderPending() {
        pendingBox.removeAllViews()
        val metric = prefs.metric
        for (p in pending) {
            val c = card().apply {
                background = roundRect(withAlpha(Palette.AMBER, 0x2A), 16)
                setOnClickListener { openRide(p.id) }
            }
            c.addView(TextView(this).apply {
                text = "Short recording · " + SimpleDateFormat("EEE h:mm a", Locale.US).format(Date(p.startMs))
                textSize = 15f; typeface = Fonts.medium
            })
            c.addView(TextView(this).apply {
                text = "${Units.distance(p.distanceM, metric)}, top ${Units.speed(p.maxSpeedMps, metric)}. It didn't look like a ride."
                textSize = 13f
            })
            c.addView(row().apply {
                setPadding(0, dp(10), 0, 0)
                addView(pill("Keep", true) { RideDecisionReceiver.keep(this@MainActivity, p.id); reload() })
                addView(View(context), LinearLayout.LayoutParams(dp(10), 1))
                addView(pill("Discard", false) { RideDecisionReceiver.discard(this@MainActivity, p.id); reload() })
            })
            pendingBox.addView(c)
        }
    }

    // ------------------------------------------------------------------ calendar

    private fun dayOf(ms: Long): LocalDate = Instant.ofEpochMilli(ms).atZone(zone).toLocalDate()

    private fun renderCalendar() {
        val box = calendarBox
        box.removeAllViews()
        val metric = prefs.metric
        val today = LocalDate.now(zone)
        val distByDay = HashMap<LocalDate, Double>()
        for (r in rides) {
            val d = dayOf(r.s.startMs)
            distByDay[d] = (distByDay[d] ?: 0.0) + r.s.distanceM
        }
        val month = if (monthMode) shownMonth else YearMonth.from(today)

        // Header
        box.addView(row().apply {
            gravity = Gravity.CENTER_VERTICAL
            if (monthMode) addView(arrow("‹") { shownMonth = shownMonth.minusMonths(1); renderCalendar() })
            addView(TextView(context).apply {
                text = if (monthMode) month.month.getDisplayName(TextStyle.FULL, Locale.US) + " " + month.year else "This week"
                textSize = 16f; typeface = Fonts.medium
                if (monthMode) gravity = Gravity.CENTER
            }, weighted())
            if (monthMode) addView(arrow("›") { shownMonth = shownMonth.plusMonths(1); renderCalendar() })
            addView(pill(if (monthMode) "Week ▴" else "Month ▾", false) {
                monthMode = !monthMode
                shownMonth = YearMonth.from(today)
                renderCalendar()
            }.apply { textSize = 12f; setPadding(dp(12), dp(5), dp(12), dp(5)) },
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginStart = dp(8) })
        }, matchWrap())

        val maxDist = (distByDay.values.maxOrNull() ?: 1.0).coerceAtLeast(1.0)
        fun shade(dist: Double?) = if (dist == null) 0 else withAlpha(Palette.TEAL, (90 + 165 * (dist / maxDist)).toInt().coerceIn(90, 255))
        val dows = listOf("S", "M", "T", "W", "T", "F", "S")

        if (!monthMode) {
            val sunday = today.minusDays((today.dayOfWeek.value % 7).toLong())
            box.addView(row().apply {
                setPadding(0, dp(10), 0, 0)
                for (i in 0 until 7) {
                    val day = sunday.plusDays(i.toLong())
                    val dist = distByDay[day]
                    addView(column(0).apply {
                        gravity = Gravity.CENTER_HORIZONTAL
                        addView(TextView(context).apply { text = dows[i]; textSize = 11f; typeface = Fonts.medium; gravity = Gravity.CENTER })
                        addView(TextView(context).apply {
                            text = day.dayOfMonth.toString(); textSize = 14f; typeface = Fonts.medium; gravity = Gravity.CENTER
                            background = GradientDrawable().apply {
                                shape = GradientDrawable.OVAL
                                setColor(if (dist != null) shade(dist) else 0x22888888)
                                if (day == today) setStroke(dp(2), context.themeTextColor())
                            }
                            if (day.isAfter(today)) alpha = 0.45f
                            if (dist != null) setOnClickListener { openDay(day) }
                        }, LinearLayout.LayoutParams(dp(38), dp(38)).apply { topMargin = dp(4); bottomMargin = dp(4) })
                        addView(TextView(context).apply {
                            text = if (dist != null) String.format(Locale.US, "%.0f %s", Units.distanceValue(dist, metric), Units.distanceUnit(metric)) else "–"
                            textSize = 11f; typeface = Fonts.medium; gravity = Gravity.CENTER
                            setTextColor(if (dist != null) Palette.TEAL_LIGHT else Color.GRAY)
                        })
                    }, weighted())
                }
            }, matchWrap())
        } else {
            val grid = column(0).apply { setPadding(0, dp(8), 0, 0) }
            grid.addView(row().apply {
                for (dw in dows) addView(TextView(context).apply { text = dw; textSize = 11f; typeface = Fonts.medium; gravity = Gravity.CENTER }, weighted())
            }, matchWrap())
            val first = month.atDay(1)
            val lead = first.dayOfWeek.value % 7
            var day = 1 - lead
            while (day <= month.lengthOfMonth()) {
                grid.addView(row().apply {
                    for (i in 0 until 7) {
                        if (day < 1 || day > month.lengthOfMonth()) {
                            addView(View(context), LinearLayout.LayoutParams(0, dp(36), 1f))
                        } else {
                            val d = month.atDay(day)
                            val dist = distByDay[d]
                            addView(TextView(context).apply {
                                text = day.toString(); textSize = 13f; gravity = Gravity.CENTER
                                typeface = if (dist != null) Fonts.medium else Fonts.regular
                                background = GradientDrawable().apply {
                                    cornerRadius = dp(10).toFloat()
                                    setColor(if (dist != null) shade(dist) else 0)
                                    if (d == today) setStroke(dp(2), context.themeTextColor())
                                }
                                if (d.isAfter(today)) alpha = 0.4f
                                if (dist != null) setOnClickListener { openDay(d) }
                            }, LinearLayout.LayoutParams(0, dp(36), 1f).apply { setMargins(dp(2), dp(2), dp(2), dp(2)) })
                        }
                        day++
                    }
                }, matchWrap())
            }
            box.addView(grid, matchWrap())
        }

        // Month totals
        val th = prefs.leanThreshold
        val inMonth = rides.filter { YearMonth.from(dayOf(it.s.startMs)) == month }
        val dist = inMonth.sumOf { it.s.distanceM }
        val corners = inMonth.sumOf { it.st.band(th).total }
        box.addView(View(this).apply { setBackgroundColor(0x33888888) },
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1)).apply { topMargin = dp(12); bottomMargin = dp(10) })
        box.addView(row().apply {
            for ((v, cap) in listOf(
                inMonth.size.toString() to "Rides",
                String.format(Locale.US, "%,.0f %s", Units.distanceValue(dist, metric), Units.distanceUnit(metric)) to (if (metric) "Kilometers" else "Miles"),
                corners.toString() to "Corners past $th°"
            )) {
                addView(column(0).apply {
                    gravity = Gravity.CENTER_HORIZONTAL
                    addView(TextView(context).apply { text = v; textSize = 18f; typeface = Fonts.medium; setTextColor(Palette.TEAL_LIGHT); gravity = Gravity.CENTER })
                    addView(TextView(context).apply { text = cap; textSize = 12f; typeface = Fonts.medium; gravity = Gravity.CENTER })
                }, weighted())
            }
        }, matchWrap())
        box.addView(TextView(this).apply {
            text = month.month.getDisplayName(TextStyle.FULL, Locale.US) + " totals"
            textSize = 12f; gravity = Gravity.CENTER; setPadding(0, dp(6), 0, 0)
        }, matchWrap())
    }

    private fun arrow(t: String, onClick: () -> Unit) = TextView(this).apply {
        text = t; textSize = 22f; typeface = Fonts.medium
        setPadding(dp(10), 0, dp(10), 0)
        setOnClickListener { onClick() }
    }

    private fun openDay(day: LocalDate) {
        val list = rides.filter { dayOf(it.s.startMs) == day }.sortedBy { it.s.startMs }
        when (list.size) {
            0 -> {}
            1 -> openRide(list[0].s.id)
            else -> AlertDialog.Builder(this)
                .setTitle(day.dayOfWeek.getDisplayName(TextStyle.FULL, Locale.US) + ", " +
                    day.month.getDisplayName(TextStyle.SHORT, Locale.US) + " " + day.dayOfMonth)
                .setItems(list.map { rideName(it.s.startMs) + " · " + Units.distance(it.s.distanceM, prefs.metric) }.toTypedArray()) { _, i ->
                    openRide(list[i].s.id)
                }
                .show()
        }
    }

    // ------------------------------------------------------------------ lifetime + medals cards

    private fun cardHeader(title: String, extra: String?): LinearLayout = row().apply {
        gravity = Gravity.CENTER_VERTICAL
        addView(TextView(context).apply { text = title; textSize = 17f; typeface = Fonts.medium }, weighted())
        if (extra != null) addView(TextView(context).apply { text = extra; textSize = 13f; typeface = Fonts.medium; setPadding(0, 0, dp(8), 0) })
        addView(TextView(context).apply { text = "›"; textSize = 20f })
    }

    private fun renderLifetime() {
        val box = lifetimeBox
        box.removeAllViews()
        val life = medalResult?.life ?: Life()
        val metric = prefs.metric
        box.addView(cardHeader("Lifetime", null), matchWrap())
        box.addView(row().apply {
            setPadding(0, dp(8), 0, 0)
            for ((v, cap) in listOf(
                String.format(Locale.US, "%,.0f", Units.distanceValue(life.distM, metric)) to (if (metric) "Kilometers" else "Miles"),
                Units.hours(life.movingS) to "Hours",
                life.rides.toString() to "Rides"
            )) {
                addView(column(0).apply {
                    gravity = Gravity.CENTER_HORIZONTAL
                    addView(TextView(context).apply { text = v; textSize = 19f; typeface = Fonts.medium; setTextColor(Palette.TEAL_LIGHT); gravity = Gravity.CENTER })
                    addView(TextView(context).apply { text = cap; textSize = 12f; typeface = Fonts.medium; gravity = Gravity.CENTER })
                }, weighted())
            }
        }, matchWrap())
        box.addView(thinDivider())
        val pct = life.distM / (24901 * Life.MI) * 100
        box.addView(row().apply {
            gravity = Gravity.CENTER_HORIZONTAL
            addView(chip(String.format(Locale.US, "%.1f%% of the way around the world", pct), Palette.TEAL))
        }, matchWrap())
    }

    private fun renderMedals() {
        val box = medalsBox
        box.removeAllViews()
        val res = medalResult
        val earned = res?.earned?.values?.sortedByDescending { it.timeMs } ?: emptyList()
        box.addView(cardHeader("Medals", "${earned.size} of ${Medals.ALL.size}"), matchWrap())
        if (earned.isNotEmpty()) {
            box.addView(row().apply {
                setPadding(0, dp(10), 0, 0)
                for (e in earned.take(4)) {
                    addView(column(0).apply {
                        gravity = Gravity.CENTER_HORIZONTAL
                        addView(MedalView(context, 40).apply { tier = e.medal.tier; this.earned = true })
                        addView(TextView(context).apply {
                            text = e.medal.name; textSize = 11f; typeface = Fonts.medium; gravity = Gravity.CENTER
                            maxLines = 2
                        })
                    }, weighted())
                }
                for (i in earned.size until 4) addView(View(context), weighted())
            }, matchWrap())
        } else {
            box.addView(label("Ride to start earning medals.", 13f))
        }
        val next = if (res == null) null else Medals.ALL.filter { it.id !in res.earned }.maxByOrNull { res.progress(it) }
        if (next != null && res != null) {
            val p = res.progress(next)
            box.addView(thinDivider())
            box.addView(TextView(this).apply {
                text = "Next up: ${next.name}"; textSize = 12.5f; typeface = Fonts.medium; gravity = Gravity.CENTER
            }, matchWrap())
            box.addView(row().apply {
                gravity = Gravity.CENTER_HORIZONTAL
                setPadding(0, dp(6), 0, 0)
                val track = row().apply { background = roundRect(0x33888888, 3) }
                track.addView(View(context).apply { background = roundRect(Palette.TEAL_LIGHT, 3) },
                    LinearLayout.LayoutParams(0, dp(6), p.toFloat().coerceIn(0.001f, 1f)))
                track.addView(View(context), LinearLayout.LayoutParams(0, dp(6), (1 - p).toFloat().coerceIn(0f, 1f)))
                addView(track, LinearLayout.LayoutParams(dp(180), dp(6)))
            }, matchWrap())
            box.addView(TextView(this).apply {
                text = next.desc; textSize = 11.5f; gravity = Gravity.CENTER; setPadding(0, dp(4), 0, 0)
            }, matchWrap())
        }
    }

    // ------------------------------------------------------------------ trips

    private fun renderTrips() {
        tripsBox.removeAllViews()
        if (rides.isEmpty()) {
            tripsBox.addView(label("No rides yet. Your trips will show up here.", 14f).apply { setPadding(dp(4), dp(10), 0, 0) })
            return
        }
        val metric = prefs.metric
        val th = prefs.leanThreshold
        for (r in rides.sortedByDescending { it.s.startMs }.take(8)) {
            tripsBox.addView(tripCard(r, metric, th) { openRide(r.s.id) })
        }
    }

    companion object {
        const val ACTION_START_RIDE = "com.trixride.START_RIDE"
    }
}

/** Thin horizontal rule used inside cards. */
fun Context.thinDivider(): View = View(this).apply {
    setBackgroundColor(0x33888888)
    layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1)).apply { topMargin = dp(12); bottomMargin = dp(10) }
}

/** Thin progress bar with a caption on the right. */
fun Context.progressRow(p: Double, caption: String): LinearLayout = row().apply {
    gravity = Gravity.CENTER_VERTICAL
    val track = row().apply { background = roundRect(0x33888888, 3) }
    track.addView(View(context).apply { background = roundRect(Palette.TEAL_LIGHT, 3) },
        LinearLayout.LayoutParams(0, dp(6), p.toFloat().coerceIn(0.001f, 1f)))
    track.addView(View(context), LinearLayout.LayoutParams(0, dp(6), (1 - p).toFloat().coerceIn(0f, 1f)))
    addView(track, LinearLayout.LayoutParams(0, dp(6), 1f))
    addView(TextView(context).apply { text = caption; textSize = 11.5f; setPadding(dp(8), 0, 0, 0); maxLines = 2 },
        LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.2f))
}
