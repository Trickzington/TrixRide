package com.trixride

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.SweepGradient
import android.view.View
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Half-dial showing the deepest left and right lean of the ride.
 * One smooth arc fades green (upright) → yellow → orange → red (60°) on each side;
 * a blue needle marks the deepest left lean and an orange needle the deepest right lean.
 */
class LeanGaugeView(context: Context) : View(context) {

    private var maxLeft = 0f
    private var maxRight = 0f
    private val d = resources.displayMetrics.density
    private val textColor = context.themeTextColor()

    private val arc = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeWidth = 14 * d; strokeCap = Paint.Cap.ROUND
    }
    private val needle = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeWidth = 4 * d; strokeCap = Paint.Cap.ROUND
    }
    private val dotFill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val dotRing = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeWidth = 2.5f * d; color = textColor
    }
    private val hub = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = textColor }
    private val tick = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = textColor; textSize = 10.5f * d; textAlign = Paint.Align.CENTER; typeface = Fonts.regular
    }
    private val big = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = 20 * d; textAlign = Paint.Align.CENTER; typeface = Fonts.medium
    }
    private val small = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = textColor; textSize = 11.5f * d; textAlign = Paint.Align.CENTER; typeface = Fonts.regular
    }

    private var gradientFor = -1f

    fun setLean(leftDeg: Double, rightDeg: Double) {
        maxLeft = leftDeg.toFloat(); maxRight = rightDeg.toFloat(); invalidate()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = MeasureSpec.getSize(widthMeasureSpec)
        setMeasuredDimension(w, min((w * 0.62f).toInt(), (230 * d).toInt()))
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val cx = width / 2f
        val cy = height - 34 * d
        val r = min(width / 2f - 40 * d, cy - 30 * d)
        val rect = RectF(cx - r, cy - r, cx + r, cy + r)

        // Smooth colour sweep. Canvas angles: 270° is straight up; the arc runs 210°..330° (±60° lean).
        if (gradientFor != cx + cy) {
            val colors = intArrayOf(
                Palette.RED, Palette.RED, Palette.ORANGE, Palette.AMBER, Palette.GREEN,
                Palette.GREEN, Palette.AMBER, Palette.ORANGE, Palette.RED, Palette.RED
            )
            val pos = floatArrayOf(
                0f, 210f / 360f, 225f / 360f, 242f / 360f, 260f / 360f,
                280f / 360f, 298f / 360f, 315f / 360f, 330f / 360f, 1f
            )
            arc.shader = SweepGradient(cx, cy, colors, pos)
            gradientFor = cx + cy
        }
        canvas.drawArc(rect, 210f, 120f, false, arc)

        for (t in listOf(-45, -30, -15, 0, 15, 30, 45)) {
            val p = point(cx, cy, r + 20 * d, t.toFloat())
            canvas.drawText(abs(t).toString() + "°", p.first, p.second + 4 * d, tick)
        }

        drawNeedle(canvas, cx, cy, r, -maxLeft, Palette.BLUE, "L")
        drawNeedle(canvas, cx, cy, r, maxRight, Palette.ORANGE, "R")
        canvas.drawCircle(cx, cy, 6 * d, hub)

        canvas.drawText("Deepest lean each way", cx, cy + 25 * d, small)
    }

    private fun drawNeedle(c: Canvas, cx: Float, cy: Float, r: Float, lean: Float, color: Int, side: String) {
        val a = lean.coerceIn(-60f, 60f)
        val tip = point(cx, cy, r - 12 * d, a)
        needle.color = color
        c.drawLine(cx, cy, tip.first, tip.second, needle)

        // Marker dot sitting on the arc
        val onArc = point(cx, cy, r, a)
        dotFill.color = color
        c.drawCircle(onArc.first, onArc.second, 8 * d, dotFill)
        c.drawCircle(onArc.first, onArc.second, 8 * d, dotRing)

        // Value sits on the bottom line, either side of the caption
        val x = if (lean < 0) cx - r * 0.85f else cx + r * 0.85f
        big.color = color
        c.drawText("$side ${abs(lean).roundToInt()}°", x, cy + 27 * d, big)
    }

    /** Point at distance [dist] from centre for a lean angle (degrees, right positive, 0 = up). */
    private fun point(cx: Float, cy: Float, dist: Float, leanDeg: Float): Pair<Float, Float> {
        val rad = Math.toRadians(leanDeg.toDouble())
        return Pair(cx + dist * sin(rad).toFloat(), cy - dist * cos(rad).toFloat())
    }
}
