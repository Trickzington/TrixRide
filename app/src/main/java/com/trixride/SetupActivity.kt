package com.trixride

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.bluetooth.BluetoothManager
import android.content.Intent
import android.content.pm.PackageManager
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.provider.Settings
import android.text.Editable
import android.text.TextWatcher
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import java.util.Locale
import kotlin.math.sqrt

class SetupActivity : Activity() {

    private lateinit var prefs: Prefs
    private val isSamsung = Build.MANUFACTURER.equals("samsung", ignoreCase = true)

    private lateinit var locStatus: TextView
    private lateinit var bgStatus: TextView
    private lateinit var notifStatus: TextView
    private lateinit var btStatus: TextView
    private lateinit var batteryStatus: TextView
    private lateinit var cardoStatus: TextView
    private lateinit var calStatus: TextView
    private lateinit var autoSwitch: Switch
    private lateinit var unitsButton: Button
    private lateinit var leanButton: Button
    private lateinit var logBox: LinearLayout

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = Prefs(this)
        val c = column()

        c.addView(label("Your bike", 16f, bold = true))
        c.addView(EditText(this).apply {
            setText(prefs.bikeName)
            hint = "Bike name"
            setSingleLine()
            typeface = Fonts.regular
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun afterTextChanged(s: Editable?) { prefs.bikeName = s?.toString() ?: "" }
            })
        }, matchWrap())
        c.addView(divider())
        c.addView(label("Do these once. Steps 1, 2, 4, 5 are needed for auto-start.", 14f))
        c.addView(divider())

        locStatus = section(c, "1. Location (precise)",
            "Needed to record speed, distance and route.",
            "Allow location") {
            requestPermissions(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION), REQ_LOC)
        }

        bgStatus = section(c, "2. Location: Allow all the time",
            "Lets a ride start on its own when your Cardo connects. On the next screen choose \"Allow all the time\".",
            "Open location setting") {
            if (!granted(Manifest.permission.ACCESS_FINE_LOCATION)) {
                toast("Do step 1 first")
            } else {
                requestPermissions(arrayOf(Manifest.permission.ACCESS_BACKGROUND_LOCATION), REQ_BG)
            }
        }

        notifStatus = section(c, "3. Notifications",
            "Shows the \"Recording ride\" notification with a Stop button.",
            "Allow notifications") {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), REQ_NOTIF)
        }

        btStatus = section(c, "4. Nearby devices (Bluetooth)",
            "Lets the app see when your Cardo connects.",
            "Allow Bluetooth") {
            requestPermissions(arrayOf(Manifest.permission.BLUETOOTH_CONNECT), REQ_BT)
        }

        batteryStatus = section(c, "5. Battery: unrestricted",
            "Stops Android from pausing the app mid-ride.",
            "Allow unrestricted battery") { requestBatteryExemption() }

        if (isSamsung) {
            section(c, "5b. Samsung battery settings",
                "Samsung adds its own app sleeping on top of Android. Open App info → Battery and pick " +
                    "\"Unrestricted\". Then in Settings → Battery (or Device care → Battery) → Background usage limits: " +
                    "add TrixRide to \"Never sleeping apps\", and turn off \"Put unused apps to sleep\". " +
                    "The app can't check these for you.",
                "Open App info") { openAppInfo() }
        }

        c.addView(divider())
        cardoStatus = section(c, "6. Cardo auto-start",
            "Pair your Cardo with the phone as usual first, then choose it here. " +
                "Rides start when it connects and end 2 min after it disconnects.",
            "Choose Cardo") { chooseCardo() }
        autoSwitch = Switch(this).apply {
            text = "Auto-start when Cardo connects"
            isChecked = prefs.autoStart
            setOnCheckedChangeListener { _, on -> prefs.autoStart = on }
        }
        c.addView(autoSwitch, matchWrap())

        c.addView(divider())
        calStatus = section(c, "7. Zero the lean angle",
            "Phone in the handlebar mount, bike held upright (off the kickstand), engine off. " +
                "Tap Zero and hold still for 2 seconds. Redo it if you change mounts. " +
                "The app also fine-tunes this on its own while you ride.",
            "Zero now") { calibrate() }

        c.addView(divider())
        unitsButton = button("") {
            prefs.metric = !prefs.metric
            refresh()
        }
        c.addView(label("Units", 16f, bold = true))
        c.addView(unitsButton, matchWrap())

        c.addView(divider())
        c.addView(label("Lean counter", 16f, bold = true))
        c.addView(label("A corner counts once the bike leans past this angle.", 13f))
        leanButton = button("") {
            val options = listOf(25, 27, 30, 35, 40)
            val i = options.indexOf(prefs.leanThreshold)
            prefs.leanThreshold = options[(i + 1) % options.size]
            refresh()
        }
        c.addView(leanButton, matchWrap())

        c.addView(divider())
        c.addView(label("Auto-start log", 16f, bold = true))
        c.addView(label("What happened each time your Cardo connected, newest first.", 13f))
        logBox = column(0)
        c.addView(logBox, matchWrap())

        c.addView(divider())
        val version = try { packageManager.getPackageInfo(packageName, 0).versionName } catch (e: Exception) { "?" }
        c.addView(label("TrixRide version $version", 13f))

        setContentView(ScrollView(this).apply { addView(c) })
    }

    override fun onResume() {
        super.onResume()
        refresh()
    }

    private fun section(parent: LinearLayout, title: String, body: String, action: String, onClick: () -> Unit): TextView {
        parent.addView(label(title, 16f, bold = true))
        parent.addView(label(body, 13f))
        val st = label("", 14f)
        val r = row().apply {
            addView(st, weighted(1f))
            addView(button(action) { onClick() })
        }
        parent.addView(r, matchWrap())
        return st
    }

    private fun granted(p: String) = checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED

    private fun mark(ok: Boolean) = if (ok) "✅ Done" else "❌ Not yet"

    private fun refresh() {
        locStatus.text = mark(granted(Manifest.permission.ACCESS_FINE_LOCATION))
        bgStatus.text = mark(granted(Manifest.permission.ACCESS_BACKGROUND_LOCATION))
        notifStatus.text = mark(granted(Manifest.permission.POST_NOTIFICATIONS))
        btStatus.text = mark(granted(Manifest.permission.BLUETOOTH_CONNECT))
        val pm = getSystemService(PowerManager::class.java)
        batteryStatus.text = mark(pm.isIgnoringBatteryOptimizations(packageName))
        cardoStatus.text = prefs.cardoName?.let { "✅ $it" } ?: "❌ None chosen"
        val cal = prefs.calibrationUp
        calStatus.text = if (cal != null) "✅ Zeroed" else "⚠️ Not zeroed (will self-calibrate while riding)"
        unitsButton.text = if (prefs.metric) "Units: km/h, km (tap to switch to mph)" else "Units: mph, miles (tap to switch to km/h)"
        leanButton.text = "Count corners past ${prefs.leanThreshold}° (tap to change)"
        logBox.removeAllViews()
        val log = AutoStartLog.read(this)
        if (log.isEmpty()) logBox.addView(label("Nothing yet.", 13f))
        for (line in log.take(25)) logBox.addView(label(line, 12.5f))
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQ_BG && !granted(Manifest.permission.ACCESS_BACKGROUND_LOCATION)) {
            // Some versions don't show the dialog; send the user to the app's permission page
            toast("Choose Permissions → Location → Allow all the time")
            openAppInfo()
        }
        if (requestCode == REQ_BT && granted(Manifest.permission.BLUETOOTH_CONNECT) && prefs.cardoAddress == null) {
            chooseCardo()
        }
        refresh()
    }

    @SuppressLint("BatteryLife")
    private fun requestBatteryExemption() {
        try {
            startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName")))
        } catch (e: Exception) {
            openAppInfo()
        }
    }

    private fun openAppInfo() {
        startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null)))
    }

    @SuppressLint("MissingPermission")
    private fun chooseCardo() {
        if (!granted(Manifest.permission.BLUETOOTH_CONNECT)) {
            requestPermissions(arrayOf(Manifest.permission.BLUETOOTH_CONNECT), REQ_BT)
            return
        }
        val adapter = getSystemService(BluetoothManager::class.java)?.adapter
        if (adapter == null || !adapter.isEnabled) {
            toast("Turn Bluetooth on first")
            return
        }
        val devices = adapter.bondedDevices.toList()
            .sortedByDescending { (it.name ?: "").lowercase(Locale.US).contains("cardo") || (it.name ?: "").lowercase(Locale.US).contains("packtalk") }
        if (devices.isEmpty()) {
            toast("No paired devices. Pair your Cardo in Bluetooth settings first.")
            return
        }
        val names = devices.map { (it.name ?: "Unknown") + "  (" + it.address.takeLast(5) + ")" }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle("Which one is your Cardo?")
            .setItems(names) { _, i ->
                prefs.cardoAddress = devices[i].address
                prefs.cardoName = devices[i].name ?: "Cardo"
                refresh()
            }
            .setNeutralButton("Clear") { _, _ ->
                prefs.cardoAddress = null
                prefs.cardoName = null
                refresh()
            }
            .show()
    }

    private fun calibrate() {
        val sm = getSystemService(SensorManager::class.java)
        val acc = sm.getDefaultSensor(Sensor.TYPE_ACCELEROMETER) ?: run { toast("No accelerometer"); return }
        var n = 0
        var sx = 0.0; var sy = 0.0; var sz = 0.0
        var sxx = 0.0; var syy = 0.0; var szz = 0.0
        val listener = object : SensorEventListener {
            override fun onSensorChanged(e: SensorEvent) {
                val x = e.values[0].toDouble(); val y = e.values[1].toDouble(); val z = e.values[2].toDouble()
                n++; sx += x; sy += y; sz += z; sxx += x * x; syy += y * y; szz += z * z
            }
            override fun onAccuracyChanged(s: Sensor?, a: Int) {}
        }
        toast("Hold still…")
        sm.registerListener(listener, acc, SensorManager.SENSOR_DELAY_GAME)
        Handler(Looper.getMainLooper()).postDelayed({
            sm.unregisterListener(listener)
            if (n < 20) { toast("Not enough sensor data, try again"); return@postDelayed }
            val mx = sx / n; val my = sy / n; val mz = sz / n
            val variance = (sxx / n - mx * mx) + (syy / n - my * my) + (szz / n - mz * mz)
            val g = sqrt(mx * mx + my * my + mz * mz)
            if (variance > 0.15 || g < 8.8 || g > 10.8) {
                toast("Too much movement. Hold the bike still and try again (engine off).")
            } else {
                prefs.calibrationUp = Vec3(mx, my, mz).normalized()
                toast("Zeroed ✔")
                refresh()
            }
        }, 2000)
    }

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_LONG).show()

    companion object {
        const val REQ_LOC = 1
        const val REQ_BG = 2
        const val REQ_NOTIF = 3
        const val REQ_BT = 4
    }
}
