package com.trixride

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/** Settings cog drawn as a line icon. */
class CogView(context: Context) : View(context) {
    private val d = resources.displayMetrics.density
    private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeWidth = 2f * d; color = context.themeTextColor()
        strokeJoin = Paint.Join.ROUND
    }

    override fun onMeasure(w: Int, h: Int) = setMeasuredDimension((40 * d).toInt(), (40 * d).toInt())

    override fun onDraw(c: Canvas) {
        val cx = width / 2f; val cy = height / 2f
        val rOut = 11 * d; val rIn = 8.2f * d
        val path = Path()
        val teeth = 8
        for (i in 0 until teeth * 2) {
            val a0 = Math.PI * 2 * i / (teeth * 2) - Math.PI / (teeth * 2)
            val a1 = Math.PI * 2 * (i + 1) / (teeth * 2) - Math.PI / (teeth * 2)
            val r = if (i % 2 == 0) rOut else rIn
            val x0 = cx + r * cos(a0).toFloat(); val y0 = cy + r * sin(a0).toFloat()
            val x1 = cx + r * cos(a1).toFloat(); val y1 = cy + r * sin(a1).toFloat()
            if (i == 0) path.moveTo(x0, y0) else path.lineTo(x0, y0)
            path.lineTo(x1, y1)
        }
        path.close()
        c.drawPath(path, p)
        c.drawCircle(cx, cy, 3.4f * d, p)
    }
}

/** Small "has a note" icon: a page with lines. */
class NoteIconView(context: Context) : View(context) {
    private val d = resources.displayMetrics.density
    private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeWidth = 1.5f * d; color = Palette.TEAL_LIGHT; strokeCap = Paint.Cap.ROUND
    }

    override fun onMeasure(w: Int, h: Int) = setMeasuredDimension((16 * d).toInt(), (16 * d).toInt())

    override fun onDraw(c: Canvas) {
        val l = 3 * d; val t = 1.5f * d; val r = width - 3 * d; val b = height - 1.5f * d
        c.drawRoundRect(RectF(l, t, r, b), 2 * d, 2 * d, p)
        for (i in 1..3) {
            val y = t + i * (b - t) / 4.2f
            c.drawLine(l + 2.2f * d, y, r - 2.2f * d, y, p)
        }
    }
}

/** Tiny route sketch for trip cards. */
class RouteThumbView(context: Context) : View(context) {
    private val d = resources.displayMetrics.density
    private var pts: List<Pair<Double, Double>> = emptyList()
    private val bg = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x33888888 }
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeWidth = 2.5f * d; color = Palette.TEAL_LIGHT
        strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND
    }

    fun setPoints(p: List<Pair<Double, Double>>) { pts = p; invalidate() }

    override fun onMeasure(w: Int, h: Int) = setMeasuredDimension((60 * d).toInt(), (60 * d).toInt())

    override fun onDraw(c: Canvas) {
        c.drawRoundRect(RectF(0f, 0f, width.toFloat(), height.toFloat()), 12 * d, 12 * d, bg)
        if (pts.size < 2) return
        var minLa = Double.MAX_VALUE; var maxLa = -Double.MAX_VALUE
        var minLo = Double.MAX_VALUE; var maxLo = -Double.MAX_VALUE
        for ((la, lo) in pts) { minLa = min(minLa, la); maxLa = max(maxLa, la); minLo = min(minLo, lo); maxLo = max(maxLo, lo) }
        val k = cos(Math.toRadians((minLa + maxLa) / 2))
        val spanX = (maxLo - minLo) * k
        val spanY = maxLa - minLa
        val span = max(max(spanX, spanY), 1e-6)
        val pad = 8 * d
        val size = width - 2 * pad
        val ox = pad + (size - spanX / span * size) / 2
        val oy = pad + (size - spanY / span * size) / 2
        val path = Path()
        pts.forEachIndexed { i, (la, lo) ->
            val x = (ox + (lo - minLo) * k / span * size).toFloat()
            val y = (oy + (maxLa - la) / span * size).toFloat()
            if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        c.drawPath(path, line)
    }
}

/** A medal: ribbon, tier-coloured disc and star; greyed with a lock when not earned. */
class MedalView(context: Context, private val sizeDp: Int = 52) : View(context) {
    private val d = resources.displayMetrics.density
    var tier: Tier = Tier.BRONZE
    var earned = false
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)

    override fun onMeasure(w: Int, h: Int) = setMeasuredDimension((sizeDp * d).toInt(), (sizeDp * 1.15f * d).toInt())

    override fun onDraw(c: Canvas) {
        val s = width / 52f
        fun x(v: Float) = v * s
        p.style = Paint.Style.STROKE; p.strokeWidth = 5 * s; p.strokeCap = Paint.Cap.BUTT
        p.color = if (earned) Palette.TEAL else Color.rgb(68, 68, 68)
        c.drawLine(x(16f), x(2f), x(22f), x(18f), p)
        p.color = if (earned) Palette.BLUE else Color.rgb(68, 68, 68)
        c.drawLine(x(36f), x(2f), x(30f), x(18f), p)

        val (fill, edge) = when {
            !earned -> Color.rgb(42, 42, 42) to Color.rgb(74, 74, 74)
            tier == Tier.GOLD -> Color.rgb(245, 197, 66) to Color.rgb(138, 106, 18)
            tier == Tier.SILVER -> Color.rgb(201, 211, 221) to Color.rgb(94, 107, 120)
            else -> Color.rgb(208, 138, 78) to Color.rgb(110, 63, 28)
        }
        p.style = Paint.Style.FILL; p.color = fill
        c.drawCircle(x(26f), x(36f), x(20f), p)
        p.style = Paint.Style.STROKE; p.strokeWidth = 2.5f * s; p.color = edge
        c.drawCircle(x(26f), x(36f), x(20f), p)
        p.strokeWidth = 1.5f * s
        c.drawCircle(x(26f), x(36f), x(13f), p)

        if (earned) {
            val star = Path()
            for (i in 0 until 10) {
                val r = if (i % 2 == 0) 9.5f else 4f
                val a = Math.PI / 2 + i * Math.PI / 5
                val px = x(26f) + x(r) * cos(a).toFloat()
                val py = x(36.5f) - x(r) * sin(a).toFloat()
                if (i == 0) star.moveTo(px, py) else star.lineTo(px, py)
            }
            star.close()
            p.style = Paint.Style.FILL; p.color = edge
            c.drawPath(star, p)
        } else {
            p.style = Paint.Style.STROKE; p.strokeWidth = 1.6f * s; p.color = Color.rgb(140, 140, 140)
            c.drawRect(x(21f), x(37f), x(31f), x(45f), p)
            c.drawArc(RectF(x(22.5f), x(30.5f), x(29.5f), x(37.5f)), 180f, 180f, false, p)
        }
    }
}

/** Shared trip card used on the home screen and the all-rides screen. */
fun Context.tripCard(r: RideAgg, metric: Boolean, threshold: Int, onClick: () -> Unit): LinearLayout {
    val s = r.s
    val card = row().apply {
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(10), dp(10), dp(10), dp(10))
        background = roundRect(0x16888888, 16)
        layoutParams = matchWrap().apply { topMargin = dp(10) }
        setOnClickListener { onClick() }
    }
    card.addView(RouteThumbView(this).apply { setPoints(r.st.thumb) })

    val col = column(0).apply { setPadding(dp(12), 0, 0, 0) }
    col.addView(row().apply {
        gravity = Gravity.CENTER_VERTICAL
        addView(TextView(context).apply {
            text = rideName(s.startMs); textSize = 15f; typeface = Fonts.medium
            maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        if (s.autoStarted) addView(chip("Auto", Palette.PURPLE).apply { textSize = 11f },
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginStart = dp(6) })
        if (s.note.isNotBlank()) addView(NoteIconView(context),
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginStart = dp(6) })
    })
    col.addView(TextView(this).apply {
        text = SimpleDateFormat("MMM d", Locale.US).format(Date(s.startMs)) + "  ·  " + Units.duration(s.durationS)
        textSize = 12.5f
    })
    val b = r.st.band(threshold)
    val stats = listOf(
        String.format(Locale.US, "%.1f", Units.distanceValue(s.distanceM, metric)) to if (metric) "Km" else "Miles",
        b.total.toString() to "Corners",
        Units.speedValue(s.maxSpeedMps, metric).toInt().toString() to "Top ${Units.speedUnit(metric)}"
    )
    col.addView(row().apply {
        setPadding(0, dp(6), 0, 0)
        for ((v, cap) in stats) {
            addView(column(0).apply {
                gravity = Gravity.CENTER_HORIZONTAL
                addView(TextView(context).apply { text = v; textSize = 15f; typeface = Fonts.medium; setTextColor(Palette.TEAL_LIGHT); gravity = Gravity.CENTER })
                addView(TextView(context).apply { text = cap; textSize = 11f; typeface = Fonts.medium; gravity = Gravity.CENTER })
            }, weighted())
        }
    }, matchWrap())
    card.addView(col, weighted())
    card.addView(TextView(this).apply { text = "›"; textSize = 20f; setPadding(dp(6), 0, 0, 0) })
    return card
}

/** "Saturday afternoon ride" */
fun rideName(startMs: Long): String {
    val cal = Calendar.getInstance().apply { timeInMillis = startMs }
    val day = SimpleDateFormat("EEEE", Locale.US).format(Date(startMs))
    val part = when (cal.get(Calendar.HOUR_OF_DAY)) {
        in 5..11 -> "morning"
        in 12..16 -> "afternoon"
        in 17..20 -> "evening"
        else -> "night"
    }
    return "$day $part ride"
}
