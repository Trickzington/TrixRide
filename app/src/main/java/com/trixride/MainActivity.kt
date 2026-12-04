package com.trixride

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.TextView
import android.widget.Toast
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MainActivity : Activity() {

    private lateinit var prefs: Prefs
    private lateinit var status: TextView
    private lateinit var notice: TextView
    private lateinit var startStop: Button
    private lateinit var empty: TextView
    private val adapter = RideAdapter()
    private val ui = Handler(Looper.getMainLooper())
    private var wasRecording = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = Prefs(this)

        val root = column()
        status = label("", 18f, bold = true)
        notice = label("", 13f).apply { visibility = View.GONE }
        startStop = button("Start ride") { toggleRide() }
        val setup = button("Setup & permissions") { startActivity(Intent(this, SetupActivity::class.java)) }

        val buttons = row().apply {
            addView(startStop, weighted())
            addView(setup, weighted())
        }
        empty = label("No rides yet. Rides appear here after you stop recording.", 14f)
        val list = ListView(this).apply {
            this.adapter = this@MainActivity.adapter
            setOnItemClickListener { _, _, pos, _ ->
                val ride = this@MainActivity.adapter.getItem(pos)
                startActivity(Intent(this@MainActivity, RideDetailActivity::class.java).putExtra("id", ride.id))
            }
            setOnItemLongClickListener { _, _, pos, _ ->
                confirmDelete(this@MainActivity.adapter.getItem(pos)); true
            }
        }

        root.addView(status, matchWrap())
        root.addView(notice, matchWrap())
        root.addView(buttons, matchWrap())
        root.addView(divider())
        root.addView(label("Rides", 16f, bold = true))
        root.addView(empty, matchWrap())
        root.addView(list, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        setContentView(root)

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
        refreshList()
        ui.post(tick)
    }

    override fun onPause() {
        super.onPause()
        ui.removeCallbacks(tick)
    }

    private val tick = object : Runnable {
        override fun run() {
            refreshStatus()
            if (wasRecording != RideState.recording) refreshList()
            wasRecording = RideState.recording
            ui.postDelayed(this, 1000)
        }
    }

    private fun refreshStatus() {
        val metric = prefs.metric
        if (RideState.recording) {
            val s = (System.currentTimeMillis() - RideState.startMs) / 1000.0
            status.text = "● Recording  ${Units.duration(s)} · ${Units.distance(RideState.distanceM, metric)}" +
                if (RideState.autoStarted) " (auto)" else ""
            startStop.text = "Stop ride"
        } else {
            status.text = "Not recording"
            startStop.text = "Start ride"
        }

        val msgs = mutableListOf<String>()
        RideState.lastError?.let { msgs.add(it) }
        if (prefs.cardoAddress != null && prefs.autoStart && !RideState.recording) {
            msgs.add("Auto-start armed: ${prefs.cardoName ?: "Cardo"}")
        }
        val d = prefs.lastDiscardedMs
        if (d > 0 && System.currentTimeMillis() - d < 24 * 3600_000L) {
            msgs.add("Discarded an auto-recording at ${SimpleDateFormat("h:mm a", Locale.US).format(Date(d))} (no riding detected)")
        }
        notice.text = msgs.joinToString("\n")
        notice.visibility = if (msgs.isEmpty()) View.GONE else View.VISIBLE
    }

    private fun refreshList() {
        adapter.rides = RideStore.list(this)
        adapter.notifyDataSetChanged()
        empty.visibility = if (adapter.rides.isEmpty()) View.VISIBLE else View.GONE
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

    private fun confirmDelete(r: RideSummary) {
        if (r.id == RideState.rideId) return
        AlertDialog.Builder(this)
            .setTitle("Delete ride?")
            .setMessage(rideTitle(r))
            .setPositiveButton("Delete") { _, _ -> RideStore.delete(this, r.id); refreshList() }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun rideTitle(r: RideSummary) =
        SimpleDateFormat("EEE MMM d, h:mm a", Locale.US).format(Date(r.startMs))

    inner class RideAdapter : BaseAdapter() {
        var rides: List<RideSummary> = emptyList()
        override fun getCount() = rides.size
        override fun getItem(position: Int) = rides[position]
        override fun getItemId(position: Int) = position.toLong()

        override fun getView(position: Int, convertView: View?, parent: ViewGroup?): View {
            val r = rides[position]
            val metric = prefs.metric
            val v = (convertView as? LinearLayout) ?: column(8).apply {
                addView(label("", 16f, bold = true))
                addView(label("", 13f))
            }
            val live = r.id == RideState.rideId
            (v.getChildAt(0) as TextView).text = rideTitle(r) + (if (live) "  (recording…)" else "") +
                (if (r.autoStarted) "  · auto" else "")
            (v.getChildAt(1) as TextView).text =
                "${Units.distance(r.distanceM, metric)}  ·  ${Units.duration(r.durationS)}  ·  " +
                    "top ${Units.speed(r.maxSpeedMps, metric)}  ·  " +
                    "lean L ${Units.deg(r.maxLeanLeftDeg)} / R ${Units.deg(r.maxLeanRightDeg)}"
            return v
        }
    }

    companion object {
        const val ACTION_START_RIDE = "com.trixride.START_RIDE"
    }
}
