package com.trixride

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.view.MotionEvent
import android.view.View
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.MapView
import org.osmdroid.views.overlay.Overlay
import java.util.Locale
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/** Route colour scale: 0 = magenta (slow / upright) … 1 = light cyan (fast / deep lean). */
fun routeColor(t: Float): Int {
    val stops = arrayOf(
        intArrayOf(192, 38, 211), intArrayOf(124, 58, 237), intArrayOf(37, 99, 235), intArrayOf(103, 232, 249)
    )
    val x = t.coerceIn(0f, 1f) * (stops.size - 1)
    val i = min(x.toInt(), stops.size - 2)
    val k = x - i
    val a = stops[i]; val b = stops[i + 1]
    return Color.rgb(
        (a[0] + (b[0] - a[0]) * k).toInt(), (a[1] + (b[1] - a[1]) * k).toInt(), (a[2] + (b[2] - a[2]) * k).toInt()
    )
}

/**
 * Ride profile: elevation as a filled shape with speed drawn on top, plotted by distance.
 * Drag across it to scrub; [onScrub] gets the GPS fix index under the finger.
 */
class ProfileView(context: Context) : View(context) {
    var onScrub: ((Int) -> Unit)? = null
    private var dist = DoubleArray(0)
    private var alt = DoubleArray(0)
    private var spd = FloatArray(0)
    private var marks = IntArray(0)
    private var cursor = -1
    private var endLabel = ""

    private val d = resources.displayMetrics.density
    private val textColor = context.themeTextColor()
    private val elevFill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val elevLine = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeWidth = 1f * d; color = Color.rgb(139, 92, 246)
    }
    private val spdLine = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeWidth = 2.2f * d; strokeCap = Paint.Cap.ROUND
    }
    private val dot = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Palette.ORANGE }
    private val dotRing = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeWidth = 1.5f * d; color = Color.rgb(27, 27, 27)
    }
    private val cur = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; strokeWidth = 1.2f * d }
    private val small = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = textColor; textSize = 10f * d; typeface = Fonts.regular }
    private val bg = Paint().apply { color = Color.rgb(27, 27, 27) }

    fun setData(distM: DoubleArray, altM: DoubleArray, speedMps: FloatArray, markIdx: IntArray, endText: String) {
        dist = distM; spd = speedMps; marks = markIdx; endLabel = endText
        // Fill gaps in altitude so the shape stays continuous
        alt = DoubleArray(altM.size)
        var last = altM.firstOrNull { !it.isNaN() } ?: 0.0
        for (i in altM.indices) { if (!altM[i].isNaN()) last = altM[i]; alt[i] = last }
        invalidate()
    }

    fun setCursor(i: Int) { cursor = i; invalidate() }

    override fun onMeasure(w: Int, h: Int) = setMeasuredDimension(MeasureSpec.getSize(w), (100 * d).toInt())

    private val left get() = 6 * d
    private val right get() = width - 6 * d
    private val top get() = 6 * d
    private val bottom get() = height - 18 * d

    private fun xOf(i: Int): Float {
        val total = max(dist.lastOrNull() ?: 0.0, 1.0)
        return (left + dist[i] / total * (right - left)).toFloat()
    }

    override fun onDraw(c: Canvas) {
        super.onDraw(c)
        c.drawRoundRect(RectF(0f, 0f, width.toFloat(), height.toFloat()), 12 * d, 12 * d, bg)
        if (dist.size < 2) {
            c.drawText("No GPS data", left + 4 * d, height / 2f, small)
            return
        }
        // Elevation
        var aMin = Double.MAX_VALUE; var aMax = -Double.MAX_VALUE
        for (a in alt) { aMin = min(aMin, a); aMax = max(aMax, a) }
        if (aMax - aMin < 10) aMax = aMin + 10
        val elevTop = top + (bottom - top) * 0.22f
        fun yAlt(a: Double) = (bottom - (a - aMin) / (aMax - aMin) * (bottom - elevTop)).toFloat()
        val area = Path(); val edge = Path()
        area.moveTo(xOf(0), bottom)
        for (i in alt.indices) {
            val x = xOf(i); val y = yAlt(alt[i])
            area.lineTo(x, y)
            if (i == 0) edge.moveTo(x, y) else edge.lineTo(x, y)
        }
        area.lineTo(xOf(alt.size - 1), bottom); area.close()
        elevFill.shader = LinearGradient(0f, elevTop, 0f, bottom,
            withAlpha(Color.rgb(124, 58, 237), 0x8C), withAlpha(Color.rgb(124, 58, 237), 0x0D), Shader.TileMode.CLAMP)
        c.drawPath(area, elevFill)
        c.drawPath(edge, elevLine)

        // Speed, lightly smoothed, coloured like the route
        val sMax = max(spd.maxOrNull() ?: 1f, 1f)
        val sm = FloatArray(spd.size)
        for (i in spd.indices) {
            var tot = 0f; var n = 0
            for (k in -3..3) { val j = i + k; if (j in spd.indices) { tot += spd[j]; n++ } }
            sm[i] = tot / n
        }
        fun ySpd(v: Float) = bottom - v / (sMax * 1.05f) * (bottom - top)
        var px = xOf(0); var py = ySpd(sm[0])
        for (i in 1 until sm.size) {
            val x = xOf(i); val y = ySpd(sm[i])
            if (x - px >= 1f || i == sm.size - 1) {
                spdLine.color = routeColor(sm[i] / sMax)
                c.drawLine(px, py, x, y, spdLine)
                px = x; py = y
            }
        }
        for (m in marks) if (m in sm.indices) {
            c.drawCircle(xOf(m), ySpd(sm[m]), 3.6f * d, dot)
            c.drawCircle(xOf(m), ySpd(sm[m]), 3.6f * d, dotRing)
        }
        if (cursor in dist.indices) {
            val x = xOf(cursor)
            c.drawLine(x, top - 2 * d, x, bottom, cur)
        }
        // Labels
        val by = height - 5 * d
        c.drawText("0", left, by, small)
        val mid = "Elevation · Speed"
        c.drawText(mid, (width - small.measureText(mid)) / 2, by, small)
        c.drawText(endLabel, right - small.measureText(endLabel), by, small)
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (dist.size < 2) return false
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                val total = max(dist.last(), 1.0)
                val target = ((e.x - left) / (right - left)).coerceIn(0f, 1f) * total
                var lo = 0; var hi = dist.size - 1
                while (lo < hi) { val m = (lo + hi) / 2; if (dist[m] < target) lo = m + 1 else hi = m }
                cursor = lo
                invalidate()
                onScrub?.invoke(lo)
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                parent?.requestDisallowInterceptTouchEvent(false)
                return true
            }
        }
        return super.onTouchEvent(e)
    }
}

/** White position marker on the map, moved by the profile and the highlight tiles. */
class PositionMarker : Overlay() {
    var point: GeoPoint? = null
    private val halo = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = withAlpha(Color.WHITE, 0x66) }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
    private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeWidth = 5f; color = Color.rgb(11, 21, 48)
    }

    override fun draw(c: Canvas, osmv: MapView, shadow: Boolean) {
        if (shadow) return
        val p = point ?: return
        val pt = osmv.projection.toPixels(p, null)
        c.drawCircle(pt.x.toFloat(), pt.y.toFloat(), 26f, halo)
        c.drawCircle(pt.x.toFloat(), pt.y.toFloat(), 14f, fill)
        c.drawCircle(pt.x.toFloat(), pt.y.toFloat(), 14f, ring)
    }
}

/** Mirrored bars: share of each side's riding time spent in each lean band. */
class LeanDistView(context: Context) : View(context) {
    private val d = resources.displayMetrics.density
    private val textColor = context.themeTextColor()
    private val bandNames = listOf("0–10°", "10–20°", "20–30°", "30–40°", "40°+")
    private var leftPct = IntArray(5)
    private var rightPct = IntArray(5)
    private var leftMin = 0.0
    private var rightMin = 0.0
    private val bar = Paint(Paint.ANTI_ALIAS_FLAG)
    private val txt = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = textColor; textSize = 10.5f * d; typeface = Fonts.medium }
    private val head = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 11.5f * d; typeface = Fonts.medium }

    fun setData(lean: FloatArray, speed: FloatArray, tMin: FloatArray, ok: BooleanArray? = null) {
        val l = DoubleArray(5); val r = DoubleArray(5)
        for (i in lean.indices) {
            if (speed[i] <= RideRecorder.MIN_STAT_SPEED) continue
            if (ok != null && !ok[i]) continue
            val dt = if (i > 0) ((tMin[i] - tMin[i - 1]) * 60.0).coerceIn(0.0, 1.0) else 0.0
            val v = lean[i]
            val band = min((abs(v) / 10f).toInt(), 4)
            if (v < 0) l[band] += dt else r[band] += dt
        }
        val lt = l.sum(); val rt = r.sum()
        leftMin = lt / 60; rightMin = rt / 60
        leftPct = IntArray(5) { if (lt > 0) (l[it] / lt * 100).toInt() else 0 }
        rightPct = IntArray(5) { if (rt > 0) (r[it] / rt * 100).toInt() else 0 }
        invalidate()
    }

    override fun onMeasure(w: Int, h: Int) = setMeasuredDimension(MeasureSpec.getSize(w), (172 * d).toInt())

    override fun onDraw(c: Canvas) {
        super.onDraw(c)
        val mid = width / 2f
        val gap = 30 * d
        val maxW = mid - gap - 34 * d
        val maxPct = max(1, max(leftPct.maxOrNull() ?: 0, rightPct.maxOrNull() ?: 0))
        head.color = Palette.BLUE
        val lh = String.format(Locale.US, "Left · %.0f min", leftMin)
        c.drawText(lh, mid - 6 * d - head.measureText(lh), 13 * d, head)
        head.color = Palette.ORANGE
        c.drawText(String.format(Locale.US, "Right · %.0f min", rightMin), mid + 6 * d, 13 * d, head)
        for (i in 0 until 5) {
            val y = 24 * d + i * 29 * d
            val h = 19 * d
            val wl = leftPct[i].toFloat() / maxPct * maxW
            val wr = rightPct[i].toFloat() / maxPct * maxW
            bar.color = Palette.BLUE
            c.drawRoundRect(RectF(mid - gap - wl, y, mid - gap, y + h), 5 * d, 5 * d, bar)
            bar.color = Palette.ORANGE
            c.drawRoundRect(RectF(mid + gap, y, mid + gap + wr, y + h), 5 * d, 5 * d, bar)
            val name = bandNames[i]
            c.drawText(name, mid - txt.measureText(name) / 2, y + 13.5f * d, txt)
            val lp = "${leftPct[i]}%"; val rp = "${rightPct[i]}%"
            c.drawText(lp, mid - gap - wl - 4 * d - txt.measureText(lp), y + 13.5f * d, txt)
            c.drawText(rp, mid + gap + wr + 4 * d, y + 13.5f * d, txt)
        }
    }
}

/**
 * Traction circle: every moment at riding speed as a dot, sideways = cornering force
 * (left / right), up = accelerating, down = braking. Rings mark 0.5 g and 1.0 g.
 */
class TractionView(context: Context) : View(context) {
    private val d = resources.displayMetrics.density
    private val textColor = context.themeTextColor()
    private var xs = FloatArray(0)   // lateral g, + = right
    private var ys = FloatArray(0)   // longitudinal g, + = accelerating
    private var maxCornerIdx = -1
    private var maxBrakeIdx = -1
    private val grid = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; color = 0x55888888; strokeWidth = 1f * d }
    private val dash = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; color = 0x77888888; strokeWidth = 1f * d
        pathEffect = android.graphics.DashPathEffect(floatArrayOf(5 * d, 4 * d), 0f)
    }
    private val pt = Paint(Paint.ANTI_ALIAS_FLAG)
    private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; color = Color.WHITE; strokeWidth = 1.6f * d }
    private val txt = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = textColor; textSize = 10.5f * d; typeface = Fonts.regular }
    private val side = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 11f * d; typeface = Fonts.medium }
    private val faint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.GRAY; textSize = 9.5f * d; typeface = Fonts.regular }

    fun setData(cornerG: FloatArray, longG: FloatArray, speed: FloatArray, ok: BooleanArray? = null) {
        val idx = cornerG.indices.filter { speed[it] > RideRecorder.MIN_STAT_SPEED && (ok == null || ok[it]) }
        val step = max(1, idx.size / 900)
        val sel = idx.filterIndexed { k, _ -> k % step == 0 }
        // cornerG is + for left turns; show left turns on the left
        xs = FloatArray(sel.size) { -cornerG[sel[it]] }
        ys = FloatArray(sel.size) { longG[sel[it]] }
        maxCornerIdx = xs.indices.maxByOrNull { abs(xs[it]) } ?: -1
        maxBrakeIdx = ys.indices.minByOrNull { ys[it] } ?: -1
        invalidate()
    }

    override fun onMeasure(w: Int, h: Int) = setMeasuredDimension(MeasureSpec.getSize(w), (240 * d).toInt())

    override fun onDraw(c: Canvas) {
        super.onDraw(c)
        val cx = width / 2f
        val cy = height / 2f + 2 * d
        val r = min(width / 2f - 48 * d, height / 2f - 22 * d)
        c.drawCircle(cx, cy, r, dash)
        c.drawCircle(cx, cy, r / 2, grid)
        c.drawLine(cx - r - 8 * d, cy, cx + r + 8 * d, cy, grid)
        c.drawLine(cx, cy - r - 8 * d, cx, cy + r + 8 * d, grid)
        val acc = "Accelerating"; c.drawText(acc, cx - txt.measureText(acc) / 2, 11 * d, txt)
        val brk = "Braking"; c.drawText(brk, cx - txt.measureText(brk) / 2, height - 3 * d, txt)
        side.color = Palette.BLUE; c.drawText("Left", cx - r - 8 * d - side.measureText("Left"), cy - 6 * d, side)
        side.color = Palette.ORANGE; c.drawText("Right", cx + r + 8 * d, cy - 6 * d, side)
        c.drawText("1.0 g", cx + r * 0.71f + 4 * d, cy - r * 0.71f, faint)
        c.drawText("0.5 g", cx + r * 0.35f + 4 * d, cy - r * 0.35f, faint)

        pt.alpha = 255
        for (i in xs.indices) {
            val m = hypot(xs[i], ys[i])
            pt.color = withAlpha(routeColor(m / 0.9f), 0x8C)
            val x = cx + xs[i].coerceIn(-1.2f, 1.2f) * r
            val y = cy - ys[i].coerceIn(-1.2f, 1.2f) * r
            c.drawCircle(x, y, 1.9f * d, pt)
        }
        fun mark(i: Int, value: Float, below: Boolean) {
            if (i !in xs.indices) return
            val x = cx + xs[i].coerceIn(-1.2f, 1.2f) * r
            val y = cy - ys[i].coerceIn(-1.2f, 1.2f) * r
            c.drawCircle(x, y, 5.5f * d, ring)
            val t = String.format(Locale.US, "%.2f g", value)
            c.drawText(t, x - txt.measureText(t) / 2, if (below) y + 18 * d else y - 9 * d, txt)
        }
        if (maxCornerIdx >= 0) mark(maxCornerIdx, abs(xs[maxCornerIdx]), true)
        if (maxBrakeIdx >= 0 && maxBrakeIdx != maxCornerIdx) mark(maxBrakeIdx, abs(ys[maxBrakeIdx]), false)
    }
}
