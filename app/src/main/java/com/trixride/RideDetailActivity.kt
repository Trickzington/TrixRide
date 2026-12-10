package com.trixride

import android.app.Activity
import android.app.AlertDialog
import android.app.Dialog
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.view.ViewGroup
import android.content.ContentValues
import android.content.Intent
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.net.Uri
import android.os.Bundle
import android.os.Environment
import android.provider.MediaStore
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.text.InputType
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import org.osmdroid.config.Configuration
import org.osmdroid.tileprovider.tilesource.TileSourceFactory
import org.osmdroid.util.BoundingBox
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.CustomZoomButtonsController
import org.osmdroid.views.MapView
import org.osmdroid.views.overlay.Polyline
import java.io.File
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.max
import kotlin.math.roundToInt

class RideDetailActivity : Activity() {

    private lateinit var prefs: Prefs
    private lateinit var rideId: String
    private var summary: RideSummary? = null
    private var data: RideData? = null

    private lateinit var header: LinearLayout
    private lateinit var body: LinearLayout
    private lateinit var map: MapView
    private lateinit var speedToggle: TextView
    private lateinit var leanToggle: TextView
    private lateinit var profile: ProfileView
    private lateinit var readout: TextView
    private lateinit var highlightBox: LinearLayout
    private lateinit var headerMedals: LinearLayout
    private val marker = PositionMarker()
    private var rideMedals: List<EarnedMedal> = emptyList()
    private var selectedTile: View? = null
    private var noteEdit: EditText? = null
    private var colorByLean = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = Prefs(this)
        rideId = intent.getStringExtra("id") ?: run { finish(); return }
        summary = RideStore.load(RideStore.dir(this, rideId))

        Configuration.getInstance().apply {
            load(this@RideDetailActivity, getSharedPreferences("osmdroid", MODE_PRIVATE))
            userAgentValue = packageName
            osmdroidBasePath = File(cacheDir, "osmdroid")
            osmdroidTileCache = File(cacheDir, "osmdroid/tiles")
        }

        val c = column()
        summary?.let { title = SimpleDateFormat("EEE MMM d", Locale.US).format(Date(it.startMs)) }

        // ---- Header ----
        header = column(0)
        summary?.let { buildHeader(it) }
        c.addView(header, matchWrap())

        // ---- Route map (near the top) ----
        val mapCard = card()
        mapCard.addView(row().apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(sectionTitle("Route"), weighted())
            speedToggle = toggle("Speed") { colorByLean = false; drawRoute() }
            leanToggle = toggle("Lean") { colorByLean = true; drawRoute() }
            addView(speedToggle)
            addView(View(context), LinearLayout.LayoutParams(dp(6), 1))
            addView(leanToggle)
        }, matchWrap())
        map = MapView(this).apply {
            setTileSource(TileSourceFactory.MAPNIK)
            setMultiTouchControls(true)
            zoomController.setVisibility(CustomZoomButtonsController.Visibility.NEVER)
            clipToOutline = true
            background = roundRect(0x22888888, 12)
            // Let the map pan inside the scrolling page
            setOnTouchListener { v, e ->
                v.parent.requestDisallowInterceptTouchEvent(e.action != MotionEvent.ACTION_UP)
                false
            }
        }
        mapCard.addView(map, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(250)).apply {
            topMargin = dp(8)
        })
        profile = ProfileView(this).apply { onScrub = { i -> showPoint(i, null); clearTileSelection() } }
        mapCard.addView(profile, matchWrap().apply { topMargin = dp(6) })
        readout = TextView(this).apply { textSize = 12.5f; typeface = Fonts.medium; gravity = Gravity.CENTER; setPadding(0, dp(6), 0, 0) }
        mapCard.addView(readout, matchWrap())
        mapCard.addView(row().apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(8), 0, 0)
            addView(TextView(context).apply { text = "Low "; textSize = 11f })
            addView(View(context).apply {
                background = android.graphics.drawable.GradientDrawable(
                    android.graphics.drawable.GradientDrawable.Orientation.LEFT_RIGHT,
                    intArrayOf(colorFor(0), colorFor(3), colorFor(6), colorFor(9))
                ).apply { cornerRadius = dp(3).toFloat() }
            }, LinearLayout.LayoutParams(0, dp(6), 1f))
            addView(TextView(context).apply { text = " High"; textSize = 11f })
            addView(TextView(context).apply { text = "   © OpenStreetMap"; textSize = 10f; setTextColor(0xFF8A8A8A.toInt()) })
        }, matchWrap())
        highlightBox = column(0)
        mapCard.addView(highlightBox, matchWrap())
        c.addView(mapCard)

        // ---- Stats, lean section (filled after loading) ----
        body = column(0)
        body.addView(label("Loading…", 14f))
        c.addView(body, matchWrap())

        // ---- Notes ----
        val notesCard = card()
        notesCard.addView(sectionTitle("Notes"))
        noteEdit = EditText(this).apply {
            setText(summary?.note ?: "")
            hint = "Add notes"
            typeface = Fonts.regular
            textSize = 15f
            minLines = 2
            maxLines = 8
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            gravity = Gravity.TOP or Gravity.START
            background = roundRect(0x14888888, 12)
            setPadding(dp(12), dp(10), dp(12), dp(10))
        }
        notesCard.addView(noteEdit, matchWrap().apply { topMargin = dp(6) })
        c.addView(notesCard)

        // ---- Actions ----
        c.addView(row().apply {
            setPadding(0, dp(12), 0, 0)
            addView(button("Export GPX") { export(gpx = true) }, weighted())
            addView(button("Export CSV") { export(gpx = false) }, weighted())
            addView(button("Delete") { confirmDelete() }, weighted())
        }, matchWrap())

        setContentView(ScrollView(this).apply { addView(c) })
        updateToggles()

        val app = applicationContext
        Thread {
            val d = RideData.load(File(RideStore.dir(this, rideId), "samples.csv"))
            try { StatsCache.get(app, rideId, d) } catch (_: Exception) {}
            val fixed = RideStore.load(RideStore.dir(app, rideId))
            val earned = try {
                Medals.evaluate(loadAllRides(app)).earned.values.filter { it.rideId == rideId }
            } catch (e: Exception) { emptyList() }
            runOnUiThread {
                if (fixed != null) summary = fixed
                data = d; rideMedals = earned
                header.removeAllViews(); summary?.let { buildHeader(it) }
                show(); fillHeaderMedals()
            }
        }.start()
    }

    override fun onResume() { super.onResume(); map.onResume() }
    override fun onPause() {
        super.onPause()
        map.onPause()
        saveNote()
    }

    private fun saveNote() {
        val edit = noteEdit ?: return
        val text = edit.text.toString().trim()
        if (text == (summary?.note ?: "")) return
        if (!RideStore.dir(this, rideId).exists()) return
        RideStore.update(this, rideId) { it.copy(note = text) }
        summary = summary?.copy(note = text)
        val app = applicationContext
        Thread { Medals.checkAndNotify(app) }.start()
    }

    private fun sectionTitle(text: String) = label(text, 17f, bold = true)

    private fun toggle(text: String, onClick: () -> Unit) = TextView(this).apply {
        this.text = text
        textSize = 13f
        typeface = Fonts.medium
        setPadding(dp(14), dp(6), dp(14), dp(6))
        setOnClickListener { onClick(); updateToggles() }
    }

    private fun updateToggles() {
        fun style(tv: TextView, on: Boolean) {
            tv.background = roundRect(if (on) Palette.TEAL else withAlpha(Palette.TEAL, 0x55), 20)
            tv.setTextColor(Color.WHITE)
        }
        style(speedToggle, !colorByLean)
        style(leanToggle, colorByLean)
    }

    // ------------------------------------------------------------------ content

    private fun show() {
        val d = data ?: return
        val s = summary
        val metric = prefs.metric
        body.removeAllViews()

        if (s != null) buildTiles(s, metric)
        buildLeanSection(d, s, metric)
        body.addView(card().apply {
            addView(sectionTitle("Traction circle"))
            addView(TextView(context).apply { text = "Every moment of braking, accelerating and cornering."; textSize = 12.5f })
            addView(TractionView(context).apply { setData(d.cornerG, d.longG, d.speed, d.leanOk) }, matchWrap().apply { topMargin = dp(6) })
            addView(TextView(context).apply {
                text = "Wider = harder cornering · lower = harder braking"; textSize = 12f; gravity = Gravity.CENTER
            }, matchWrap())
        })

        buildHighlights(d, s, metric)
        drawRoute()
        if (d.points.isNotEmpty()) showPoint(0, null)
    }

    private fun buildHeader(s: RideSummary) {
        val cal = Calendar.getInstance().apply { timeInMillis = s.startMs }
        val day = SimpleDateFormat("EEEE", Locale.US).format(Date(s.startMs))
        val part = when (cal.get(Calendar.HOUR_OF_DAY)) {
            in 5..11 -> "morning"
            in 12..16 -> "afternoon"
            in 17..20 -> "evening"
            else -> "night"
        }
        val box = column(16).apply { background = roundRect(withAlpha(Palette.TEAL, 0x33), 20) }
        headerMedals = row().apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(4), dp(4), dp(4), dp(4))
            setOnClickListener { showRideMedals() }
        }
        box.addView(row().apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(TextView(context).apply {
                text = "$day $part ride"
                textSize = 22f
                typeface = Fonts.medium
            }, weighted())
            addView(headerMedals)
        }, matchWrap())
        val start = SimpleDateFormat("MMM d, yyyy · h:mm a", Locale.US).format(Date(s.startMs))
        val end = SimpleDateFormat("h:mm a", Locale.US).format(Date(s.endMs))
        box.addView(TextView(this).apply { text = "$start – $end"; textSize = 13f })
        if (s.autoStarted) {
            box.addView(row().apply {
                setPadding(0, dp(8), 0, 0)
                addView(chip("Auto-started by Cardo", Palette.PURPLE))
            })
        }
        if (s.pending) {
            box.addView(TextView(this).apply {
                text = "This short recording didn't look like a ride. Keep it?"
                textSize = 13.5f; typeface = Fonts.medium; setPadding(0, dp(10), 0, dp(6))
            })
            box.addView(row().apply {
                addView(pill("Keep", true) {
                    RideDecisionReceiver.keep(this@RideDetailActivity, rideId)
                    summary = summary?.copy(pending = false)
                    header.removeAllViews(); summary?.let { buildHeader(it) }; fillHeaderMedals()
                })
                addView(View(context), LinearLayout.LayoutParams(dp(10), 1))
                addView(pill("Discard", false) {
                    RideDecisionReceiver.discard(this@RideDetailActivity, rideId)
                    finish()
                })
            })
        }
        header.addView(box, matchWrap())
    }

    private fun buildTiles(s: RideSummary, metric: Boolean) {
        val d = data
        val th = prefs.leanThreshold
        val corners = d?.leanStats(th.toFloat())?.total ?: 0
        val dist = Units.distanceValue(s.distanceM, metric)
        val perUnit = if (dist > 0.1) corners / dist else 0.0
        val tiles = listOf(
            statTile(Units.distance(s.distanceM, metric), "Distance", Palette.BLUE),
            statTile(Units.speed(s.avgMovingSpeedMps, metric), "Avg speed", Palette.PURPLE),
            statTile(climbText(metric), "Climb", Palette.GREEN),
            statTile(Units.duration(s.durationS), "Total time", Palette.TEAL),
            statTile(Units.duration(s.movingS), "Moving time", Palette.TEAL),
            statTile("${((d?.timeAtLeanShare() ?: 0.0) * 100).roundToInt()}%", "Time at lean", Palette.ORANGE),
            statTile(corners.toString(), "Corners", Palette.TEAL_LIGHT),
            statTile(String.format(Locale.US, "%.1f/%s", perUnit, Units.distanceUnit(metric)), "Curves per " + (if (metric) "km" else "mile"), Palette.TEAL_LIGHT),
            statTile((d?.smoothness() ?: 0).toString(), "Smoothness", Palette.AMBER)
        )
        body.addView(card(10).apply { addView(tileGrid(tiles, 3), matchWrap()) })
    }

    private fun climbText(metric: Boolean): String {
        val m = data?.climbM ?: 0.0
        return if (metric) "${m.roundToInt()} m" else String.format(Locale.US, "%,d ft", (m * 3.28084).roundToInt())
    }

    private fun leanVerdict(deg: Double) = when {
        deg >= 45 -> "Knee-down territory"
        deg >= 35 -> "Properly carving"
        deg >= 25 -> "Solid sporty riding"
        deg >= 15 -> "Relaxed cruise"
        else -> "Easy-going ride"
    }

    /** One card for everything about lean: dial, counter, depth bars, smoothed graph, facts. */
    private fun buildLeanSection(d: RideData, s: RideSummary?, metric: Boolean) {
        val th = prefs.leanThreshold
        val main = d.leanStats(th.toFloat())
        val lc = card()

        lc.addView(row().apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(sectionTitle("Lean"), weighted())
            if (s != null) addView(chip(leanVerdict(maxOf(s.maxLeanLeftDeg, s.maxLeanRightDeg)), Palette.TEAL))
        }, matchWrap())

        if (s != null) {
            lc.addView(LeanGaugeView(this).apply { setLean(s.maxLeanLeftDeg, s.maxLeanRightDeg) }, matchWrap())
        }
        if (d.leanIgnoredS >= 3) {
            lc.addView(TextView(this).apply {
                text = "Lean data ignored for ${Units.duration(d.leanIgnoredS)} while the phone was off the mount or unsteady"
                textSize = 12f; gravity = Gravity.CENTER; setTextColor(0xFF9A9A9A.toInt()); setPadding(0, dp(2), 0, dp(4))
            }, matchWrap())
        }

        // Counter: big number + left/right split
        lc.addView(row().apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(6), 0, 0)
            addView(TextView(context).apply {
                text = main.total.toString()
                textSize = 40f
                setTextColor(Palette.TEAL_LIGHT)
                typeface = Fonts.medium
                setPadding(0, 0, dp(12), 0)
            })
            addView(column(0).apply {
                addView(TextView(context).apply { text = "Corners past $th°"; textSize = 15f; typeface = Fonts.medium })
                addView(TextView(context).apply {
                    text = "${main.left} left  ·  ${main.right} right"
                    textSize = 13f
                })
            }, weighted())
        }, matchWrap())
        lc.addView(row().apply {
            setPadding(0, dp(4), 0, 0)
            val l = main.left.toFloat(); val r = main.right.toFloat()
            val none = l + r == 0f
            addView(View(context).apply { background = roundRect(if (none) 0x33888888 else Palette.BLUE, 6) },
                LinearLayout.LayoutParams(0, dp(10), if (none) 1f else l))
            addView(View(context), LinearLayout.LayoutParams(dp(4), dp(10)))
            addView(View(context).apply { background = roundRect(if (none) 0x33888888 else Palette.ORANGE, 6) },
                LinearLayout.LayoutParams(0, dp(10), if (none) 1f else r))
        }, matchWrap())

        // Where the lean time went
        lc.addView(label("Where you spent your lean", 13f, bold = true).apply { setPadding(0, dp(14), 0, dp(4)) })
        lc.addView(LeanDistView(this).apply { setData(d.lean, d.speed, d.tMin, d.leanOk) }, matchWrap())

        // Facts as small two-column tiles
        val facts = mutableListOf<Pair<String, String>>()
        facts.add(Units.duration(main.secondsAbove) to "Time past $th°")
        if (main.longestSeconds > 0) facts.add(String.format(Locale.US, "%.1f s", main.longestSeconds) to "Longest lean")
        if (s != null && main.total > 0 && s.distanceM > 0) facts.add(Units.distance(s.distanceM / main.total, metric) to "Between big leans")
        val favorite = when {
            main.left > main.right * 1.2 -> "Left-handers"
            main.right > main.left * 1.2 -> "Right-handers"
            main.total > 0 -> "Balanced"
            else -> null
        }
        favorite?.let { facts.add(it to "Favorite side") }
        if (facts.isNotEmpty()) {
            val tiles = facts.map { (v, cap) -> statTile(v, cap, Palette.TEAL_LIGHT) }
            lc.addView(tileGrid(tiles, 2), matchWrap().apply { topMargin = dp(6) })
        }

        body.addView(lc)
    }

    // ------------------------------------------------------------------ map

    private fun drawRoute() {
        val d = data ?: return
        map.overlays.clear()
        if (d.points.size < 2) { map.invalidate(); return }

        val maxSpeed = d.fixSpeed.maxOrNull()?.coerceAtLeast(1f) ?: 1f
        // Group consecutive points with the same colour bucket into one line
        // Dark outline under the whole route so it stands out from the streets
        map.overlays.add(Polyline(map).apply {
            setPoints(d.points)
            outlinePaint.color = Color.argb(220, 11, 21, 48)
            outlinePaint.strokeWidth = 18f
            outlinePaint.strokeCap = Paint.Cap.ROUND
            outlinePaint.strokeJoin = Paint.Join.ROUND
            infoWindow = null
        })
        var bucketPts = ArrayList<GeoPoint>()
        var bucket = -1
        fun flush() {
            if (bucketPts.size >= 2) {
                map.overlays.add(Polyline(map).apply {
                    setPoints(bucketPts)
                    outlinePaint.color = colorFor(bucket)
                    outlinePaint.strokeWidth = 10f
                    outlinePaint.strokeCap = Paint.Cap.ROUND
                    infoWindow = null
                })
            }
        }
        for (i in d.points.indices) {
            val v = if (colorByLean) (abs(d.fixLean[i]) / 45f) else (d.fixSpeed[i] / maxSpeed)
            val b = (v.coerceIn(0f, 1f) * 9).toInt()
            if (b != bucket) {
                if (bucket >= 0) {
                    bucketPts.add(d.points[i])   // connect segments
                    flush()
                }
                bucketPts = ArrayList()
                bucket = b
            }
            bucketPts.add(d.points[i])
        }
        flush()
        map.overlays.add(marker)
        map.invalidate()

        val box = BoundingBox.fromGeoPoints(d.points)
        if (map.width > 0) {
            map.zoomToBoundingBox(box.increaseByScale(1.15f), false)
        } else {
            map.addOnFirstLayoutListener(object : MapView.OnFirstLayoutListener {
                override fun onFirstLayout(v: View?, left: Int, top: Int, right: Int, bottom: Int) {
                    map.zoomToBoundingBox(box.increaseByScale(1.15f), false)
                }
            })
        }
    }

    /** 0..9 -> magenta (slow / upright) … light cyan (fast / deep lean). */
    private fun colorFor(bucket: Int): Int = routeColor(bucket / 9f)

    // ------------------------------------------------------------------ profile, highlights, medals

    private fun showPoint(i: Int, label: String?) {
        val d = data ?: return
        if (i !in d.points.indices) return
        val metric = prefs.metric
        marker.point = d.points[i]
        map.invalidate()
        profile.setCursor(i)
        val alt = d.fixAlt[i]
        val altText = if (alt.isNaN()) "" else " · " + (if (metric) String.format(Locale.US, "%,.0f m", alt)
            else String.format(Locale.US, "%,.0f ft", alt / Life.FT))
        readout.text = (if (label != null) "$label · " else "") +
            String.format(Locale.US, "%s %.1f", if (metric) "Km" else "Mile", Units.distanceValue(d.fixDistM[i], metric)) +
            " · " + Units.speed(d.fixSpeed[i].toDouble(), metric) + altText
    }

    private fun clearTileSelection() {
        selectedTile?.let { (it.tag as? Int)?.let { color -> it.background = roundRect(withAlpha(color, 0x24), 12) } }
        selectedTile = null
    }

    private fun buildHighlights(d: RideData, s: RideSummary?, metric: Boolean) {
        highlightBox.removeAllViews()
        if (d.points.isEmpty() || s == null) return
        val th = prefs.leanThreshold
        val lean = d.leanStats(th.toFloat())
        fun maxIdx(n: Int, v: (Int) -> Double) = (0 until n).maxByOrNull(v) ?: 0
        val topIdx = maxIdx(d.points.size) { d.fixSpeed[it].toDouble() }
        val leanIdx = maxIdx(d.points.size) { abs(d.fixLean[it]).toDouble() }
        val brakeIdx = d.fixIndexAtMin(d.hardestBrakeAtMin())
        val accelIdx = d.fixIndexAtMin(d.hardestAccelAtMin())
        val cornerIdx = d.fixIndexAtMin(d.maxCornerAtMin())
        val (flickRate, flickAt) = d.quickestFlick()
        val flickIdx = if (flickRate > 0) d.fixIndexAtMin(flickAt) else -1
        val deep = if (s.maxLeanRightDeg >= s.maxLeanLeftDeg) "R ${Units.deg(s.maxLeanRightDeg)}" else "L ${Units.deg(s.maxLeanLeftDeg)}"
        class H(val value: String, val label: String, val color: Int, val idx: Int)
        val items = listOf(
            H(Units.speed(s.maxSpeedMps, metric), "Top speed", Palette.RED, topIdx),
            H(deep, "Deepest lean", Palette.ORANGE, leanIdx),
            H(Units.g(s.maxBrakeG), "Hardest braking", Palette.PINK, brakeIdx),
            H(Units.g(s.maxAccelG), "Max accel", Palette.AMBER, accelIdx),
            H(Units.g(s.maxCornerG), "Max cornering", Palette.TEAL_LIGHT, cornerIdx),
            H(if (flickIdx >= 0) "${flickRate.roundToInt()}°/s" else "–", "Quickest flick", Color.rgb(139, 92, 246), flickIdx)
        )
        profile.setData(d.fixDistM, d.fixAlt, d.fixSpeed, items.map { it.idx }.filter { it >= 0 }.toIntArray(),
            Units.distance(d.fixDistM.lastOrNull() ?: 0.0, metric))
        // Same tile style as the overview stats: caption on top, value below
        val tiles = items.map { h ->
            statTile(h.value, h.label, h.color).also { tile ->
                tile.tag = h.color
                if (h.idx >= 0) tile.setOnClickListener {
                    clearTileSelection()
                    tile.background = GradientDrawable().apply {
                        setColor(withAlpha(h.color, 0x24)); cornerRadius = dp(12).toFloat(); setStroke(dp(2), Color.WHITE)
                    }
                    selectedTile = tile
                    showPoint(h.idx, h.label)
                    map.controller.animateTo(d.points[h.idx], 15.0, 600L)
                }
            }
        }
        highlightBox.addView(tileGrid(tiles, 3), matchWrap().apply { topMargin = dp(2) })
    }

    private fun fillHeaderMedals() {
        if (!::headerMedals.isInitialized) return
        headerMedals.removeAllViews()
        val list = rideMedals.sortedBy { it.medal.tier.ordinal }.reversed()
        for (e in list.take(3)) headerMedals.addView(MedalView(this, 18).apply { tier = e.medal.tier; this.earned = true },
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginStart = dp(2) })
        if (list.size > 3) headerMedals.addView(TextView(this).apply {
            text = "+${list.size - 3}"; textSize = 11.5f; typeface = Fonts.medium; setPadding(dp(3), 0, 0, 0)
        })
    }

    private fun showRideMedals() {
        if (rideMedals.isEmpty()) return
        val dlg = Dialog(this)
        val content = column(16).apply { background = roundRect(Color.rgb(35, 35, 35), 22) }
        content.addView(TextView(this).apply { text = "Medals from this ride"; textSize = 18f; typeface = Fonts.medium })
        summary?.let { s ->
            content.addView(TextView(this).apply {
                text = rideName(s.startMs) + " · " + SimpleDateFormat("MMM d", Locale.US).format(Date(s.startMs))
                textSize = 12.5f; setPadding(0, dp(2), 0, dp(6))
            })
        }
        for (e in rideMedals.sortedBy { it.medal.tier.ordinal }.reversed()) {
            content.addView(View(this).apply { setBackgroundColor(0x33888888) },
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1)))
            content.addView(row().apply {
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, dp(10), 0, dp(10))
                addView(MedalView(context, 36).apply { tier = e.medal.tier; this.earned = true })
                addView(column(0).apply {
                    setPadding(dp(12), 0, 0, 0)
                    addView(TextView(context).apply { text = e.medal.name; textSize = 14.5f; typeface = Fonts.medium })
                    val tier = e.medal.tier.name.lowercase().replaceFirstChar { it.uppercase() }
                    addView(TextView(context).apply { text = "$tier · ${e.medal.desc}"; textSize = 12.5f })
                }, weighted())
            }, matchWrap())
        }
        content.addView(row().apply {
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(0, dp(10), 0, dp(4))
            addView(pill("See all medals", false) {
                dlg.dismiss()
                startActivity(Intent(this@RideDetailActivity, LifetimeActivity::class.java).putExtra(LifetimeActivity.EXTRA_MEDALS, true))
            })
        }, matchWrap())
        dlg.setContentView(ScrollView(this).apply { addView(content) })
        dlg.window?.apply {
            setGravity(Gravity.BOTTOM)
            setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        }
        dlg.show()
    }

    // ------------------------------------------------------------------ export / delete

    private fun export(gpx: Boolean) {
        val dir = RideStore.dir(this, rideId)
        val name = "ride_$rideId." + if (gpx) "gpx" else "csv"
        try {
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, name)
                put(MediaStore.MediaColumns.MIME_TYPE, if (gpx) "application/gpx+xml" else "text/csv")
                put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/TrixRide")
            }
            val uri: Uri = contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                ?: throw IllegalStateException("Couldn't create file")
            contentResolver.openOutputStream(uri)!!.use { out ->
                if (gpx) out.write(buildGpx().toByteArray())
                else File(dir, "samples.csv").inputStream().use { it.copyTo(out) }
            }
            Toast.makeText(this, "Saved to Downloads/TrixRide", Toast.LENGTH_SHORT).show()
            val share = Intent(Intent.ACTION_SEND).apply {
                type = if (gpx) "application/gpx+xml" else "text/csv"
                putExtra(Intent.EXTRA_STREAM, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            startActivity(Intent.createChooser(share, "Share ride"))
        } catch (e: Exception) {
            Toast.makeText(this, "Export failed: ${e.message}", Toast.LENGTH_LONG).show()
        }
    }

    private fun buildGpx(): String {
        val d = data ?: return ""
        val iso = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }
        return buildString {
            append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n")
            append("<gpx version=\"1.1\" creator=\"TrixRide\" xmlns=\"http://www.topografix.com/GPX/1/1\">\n")
            append("<trk><name>").append(xml(rideName(summary?.startMs ?: 0L))).append("</name>")
            summary?.note?.takeIf { it.isNotBlank() }?.let { append("<desc>").append(xml(it)).append("</desc>") }
            append("<type>motorcycling</type><trkseg>\n")
            for (i in d.points.indices) {
                val p = d.points[i]
                append(String.format(Locale.US, "<trkpt lat=\"%.7f\" lon=\"%.7f\">", p.latitude, p.longitude))
                if (!d.fixAlt[i].isNaN()) append(String.format(Locale.US, "<ele>%.1f</ele>", d.fixAlt[i]))
                append("<time>").append(iso.format(Date(d.fixTime[i]))).append("</time></trkpt>\n")
            }
            append("</trkseg></trk>\n</gpx>\n")
        }
    }

    private fun xml(t: String) = t.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")

    private fun confirmDelete() {
        if (rideId == RideState.rideId) { Toast.makeText(this, "Stop the ride first", Toast.LENGTH_SHORT).show(); return }
        AlertDialog.Builder(this)
            .setTitle("Delete this ride?")
            .setPositiveButton("Delete") { _, _ -> RideStore.delete(this, rideId); finish() }
            .setNegativeButton("Cancel", null)
            .show()
    }
}

/** Result of counting distinct leans past a threshold. */
data class LeanStats(
    val left: Int, val right: Int, val secondsAbove: Double, val longestSeconds: Double,
    /** Minutes from the start to the middle of the longest lean. */
    val longestAtMin: Float = 0f
) {
    val total get() = left + right
}

/** Parsed samples.csv. */
class RideData(
    val tMin: FloatArray,
    val speed: FloatArray,
    val lean: FloatArray,
    val longG: FloatArray,
    val points: List<GeoPoint>,
    val fixSpeed: FloatArray,
    val fixLean: FloatArray,
    val fixAlt: DoubleArray,
    val fixTime: LongArray,
    val cornerG: FloatArray,
    /** Epoch time of the first sample. */
    val startTimeMs: Long,
    /** False where the lean reading was rejected (phone off the mount, glitch, impossible value). */
    val leanOk: BooleanArray,
    /** Seconds of riding where lean data was ignored. */
    val leanIgnoredS: Double
) {
    /** Deepest lean each way that was held for at least half a second (degrees, both positive). */
    fun heldMaxLean(): Pair<Double, Double> {
        var left = 0.0; var right = 0.0
        val w = 5
        for (i in 0..lean.size - w) {
            var okAll = true; var lo = Float.MAX_VALUE; var hi = -Float.MAX_VALUE
            for (k in i until i + w) {
                if (!leanOk[k] || speed[k] <= RideRecorder.MIN_STAT_SPEED) { okAll = false; break }
                lo = min(lo, lean[k]); hi = max(hi, lean[k])
            }
            if (!okAll) continue
            if (lo > 0) right = maxOf(right, lo.toDouble())
            if (hi < 0) left = maxOf(left, -hi.toDouble())
        }
        return left to right
    }

    /** Distance from the start at each GPS fix, in metres (ignores jitter while stopped). */
    val fixDistM: DoubleArray by lazy {
        val out = DoubleArray(points.size)
        val res = FloatArray(1)
        for (i in 1 until points.size) {
            var step = 0.0
            if (fixSpeed[i] > 1f) {
                android.location.Location.distanceBetween(
                    points[i - 1].latitude, points[i - 1].longitude, points[i].latitude, points[i].longitude, res
                )
                if (res[0] < 500f) step = res[0].toDouble()
            }
            out[i] = out[i - 1] + step
        }
        out
    }

    /** GPS fix nearest to a moment given in minutes from the start. */
    fun fixIndexAtMin(tm: Float): Int {
        if (fixTime.isEmpty()) return -1
        val target = startTimeMs + (tm * 60000f).toLong()
        var lo = 0; var hi = fixTime.size - 1
        while (lo < hi) {
            val mid = (lo + hi) / 2
            if (fixTime[mid] < target) lo = mid + 1 else hi = mid
        }
        return if (lo > 0 && abs(fixTime[lo - 1] - target) < abs(fixTime[lo] - target)) lo - 1 else lo
    }

    /** Minutes from the start of the hardest acceleration at riding speed. */
    fun hardestAccelAtMin(): Float {
        var best = 0f; var at = 0f
        for (i in longG.indices) if (speed[i] > 2f && longG[i] > best) { best = longG[i]; at = tMin[i] }
        return at
    }

    /** Minutes from the start of the strongest cornering force at riding speed. */
    fun maxCornerAtMin(): Float {
        var best = 0f; var at = 0f
        for (i in cornerG.indices) if (speed[i] > RideRecorder.MIN_STAT_SPEED && abs(cornerG[i]) > best) { best = abs(cornerG[i]); at = tMin[i] }
        return at
    }

    /** Share (0..1) of riding time spent leaned past [deg]. */
    fun timeAtLeanShare(deg: Float = 20f): Double {
        var moving = 0.0; var leaned = 0.0
        for (i in 1 until lean.size) {
            if (speed[i] <= RideRecorder.MIN_STAT_SPEED || !leanOk[i]) continue
            val dt = ((tMin[i] - tMin[i - 1]) * 60.0).coerceIn(0.0, 1.0)
            moving += dt
            if (abs(lean[i]) >= deg) leaned += dt
        }
        return if (moving > 0) leaned / moving else 0.0
    }

    /**
     * Smoothness 0–100 from how hard you braked and accelerated: uses the 90th percentile of
     * |acceleration| while moving, so a single hard stop doesn't ruin the score.
     */
    fun smoothness(): Int {
        val v = ArrayList<Float>()
        for (i in longG.indices) if (speed[i] > 2f) v.add(abs(longG[i]))
        if (v.size < 20) return 0
        v.sort()
        val p90 = v[(v.size * 0.9).toInt().coerceAtMost(v.size - 1)]
        return (100 * (1 - ((p90 - 0.08f) / 0.4f).coerceIn(0f, 1f))).toInt()
    }

    /** Fastest switch from one side to the other: degrees per second and when (minutes). */
    fun quickestFlick(): Pair<Double, Float> {
        var best = 0.0; var at = 0f
        val w = 5   // ~0.5 s at 10 Hz
        for (i in 0 until lean.size - w) {
            val a = lean[i]; val b = lean[i + w]
            if (abs(a) < 8f || abs(b) < 8f || a * b >= 0f) continue
            if (!leanOk[i] || !leanOk[i + w] || !leanOk[i + w / 2]) continue
            if (speed[i] <= RideRecorder.MIN_STAT_SPEED || speed[i + w] <= RideRecorder.MIN_STAT_SPEED) continue
            val dt = ((tMin[i + w] - tMin[i]) * 60.0)
            if (dt <= 0.2 || dt > 1.5) continue
            val rate = abs(b - a) / dt
            if (rate > best) { best = rate; at = (tMin[i] + tMin[i + w]) / 2 }
        }
        return best to at
    }

    /** Minutes from the start of the hardest braking at riding speed. */
    fun hardestBrakeAtMin(): Float {
        var best = 0f; var at = 0f
        for (i in longG.indices) if (speed[i] > 2f && -longG[i] > best) { best = -longG[i]; at = tMin[i] }
        return at
    }

    /** Total climb in metres, smoothed so GPS altitude noise doesn't add up. */
    val climbM: Double by lazy {
        var climb = 0.0
        var ref = Double.NaN
        for (a in fixAlt) {
            if (a.isNaN()) continue
            if (ref.isNaN()) { ref = a; continue }
            if (a - ref > 5.0) { climb += a - ref; ref = a } else if (ref - a > 5.0) ref = a
        }
        climb
    }

    /**
     * Counts separate leans past [thresholdDeg]. A lean starts when the bike passes the
     * threshold at riding speed and ends when it comes back 5° under it (so wobbling right at
     * the threshold isn't counted twice). Leans shorter than 0.3 s are ignored.
     */
    fun leanStats(thresholdDeg: Float): LeanStats {
        var left = 0; var right = 0
        var above = 0.0; var longest = 0.0
        var dir = 0; var n = 0; var eventStart = 0f; var longestAt = 0f
        fun close(endT: Float) {
            if (dir != 0 && n >= 3) {
                if (dir > 0) right++ else left++
                val len = ((endT - eventStart) * 60f).toDouble()
                if (len > longest) { longest = len; longestAt = (eventStart + endT) / 2 }
            }
            dir = 0; n = 0
        }
        for (i in lean.indices) {
            val v = lean[i]
            val moving = speed[i] > RideRecorder.MIN_STAT_SPEED && leanOk[i]
            val dt = if (i > 0) ((tMin[i] - tMin[i - 1]) * 60f).coerceIn(0f, 1f) else 0f
            val past = moving && abs(v) >= thresholdDeg
            if (past) above += dt
            if (dir != 0) {
                if (moving && v * dir >= thresholdDeg - 5f) { n++; continue }
                close(tMin[i])
            }
            if (past) { dir = if (v > 0) 1 else -1; n = 1; eventStart = tMin[i] }
        }
        if (lean.isNotEmpty()) close(tMin[lean.size - 1])
        return LeanStats(left, right, above, longest, longestAt)
    }

    companion object {
        const val MAX_LEAN_DEG = 65f

        fun load(file: File): RideData {
            val t = ArrayList<Float>(); val sp = ArrayList<Float>(); val ln = ArrayList<Float>(); val lg = ArrayList<Float>()
            val pts = ArrayList<GeoPoint>(); val fsp = ArrayList<Float>(); val fln = ArrayList<Float>()
            val falt = ArrayList<Double>(); val ftime = ArrayList<Long>(); val cg = ArrayList<Float>()
            val okCol = ArrayList<Boolean>(); val fixRow = ArrayList<Int>()
            var t0 = -1L
            if (file.exists()) file.bufferedReader().useLines { lines ->
                lines.drop(1).forEach { line ->
                    val f = line.split(',')
                    if (f.size < 10) return@forEach
                    val time = f[0].toLongOrNull() ?: return@forEach
                    if (t0 < 0) t0 = time
                    val speed = f[4].toFloatOrNull() ?: 0f
                    val lean = f[7].toFloatOrNull() ?: 0f
                    t.add((time - t0) / 60000f); sp.add(speed); ln.add(lean); lg.add(f[8].toFloatOrNull() ?: 0f); cg.add(f[9].toFloatOrNull() ?: 0f)
                    okCol.add(f.size < 11 || f[10].trim() != "0")
                    if (f[6] == "1") {
                        val lat = f[1].toDoubleOrNull(); val lon = f[2].toDoubleOrNull()
                        if (lat != null && lon != null) {
                            pts.add(GeoPoint(lat, lon)); fsp.add(speed); fln.add(lean); fixRow.add(t.size - 1)
                            falt.add(f[3].toDoubleOrNull() ?: Double.NaN); ftime.add(time)
                        }
                    }
                }
            }
            // ---- Clean the lean data (also fixes rides recorded before these checks existed) ----
            val n = ln.size
            val bad = BooleanArray(n)
            for (i in 0 until n) {
                val v = ln[i]
                if (!okCol[i]) bad[i] = true
                if (abs(v) > MAX_LEAN_DEG) bad[i] = true
                // Physics: lean far beyond what speed x turn rate can produce
                val required = Math.toDegrees(kotlin.math.atan(abs(cg[i]).toDouble()))
                if (sp[i] > RideRecorder.MIN_STAT_SPEED && abs(v) > required + 25.0) bad[i] = true
                // A bike can't roll 25° in a tenth of a second
                if (i > 0 && abs(v - ln[i - 1]) > 25f) { bad[i] = true; bad[i - 1] = true }
            }
            // Widen each rejected stretch by a second either side
            val ok = BooleanArray(n) { true }
            for (i in 0 until n) if (bad[i]) for (k in maxOf(0, i - 10)..minOf(n - 1, i + 10)) ok[k] = false
            var ignored = 0.0
            for (i in 0 until n) if (!ok[i]) {
                if (i > 0 && sp[i] > 1.5f) ignored += ((t[i] - t[i - 1]) * 60.0).coerceIn(0.0, 1.0)
                ln[i] = 0f; lg[i] = 0f; cg[i] = 0f
            }
            for (k in fixRow.indices) fln[k] = ln[fixRow[k]]
            return RideData(
                t.toFloatArray(), sp.toFloatArray(), ln.toFloatArray(), lg.toFloatArray(),
                pts, fsp.toFloatArray(), fln.toFloatArray(), falt.toDoubleArray(), ftime.toLongArray(),
                cg.toFloatArray(), if (t0 < 0) 0L else t0, ok, ignored
            )
        }
    }
}
