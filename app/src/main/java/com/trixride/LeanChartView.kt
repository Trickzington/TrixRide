package com.trixride

import android.content.Context
import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.view.View
import java.util.Locale
import kotlin.math.ceil
import kotlin.math.max

/**
 * Smoothed "mirror" lean chart: right leans fill upward in orange, left leans fill downward in
 * blue. Each slice of the ride shows its deepest lean each way, then the outline is smoothed so
 * the chart reads like a clean waveform instead of a noisy line. Dashed lines mark the lean
 * counter threshold.
 */
class LeanChartView(context: Context) : View(context) {

    private var tMin = FloatArray(0)
    private var lean = FloatArray(0)
    private var speed = FloatArray(0)
    private var threshold = 30f

    private val d = resources.displayMetrics.density
    private val textColor = context.themeTextColor()

    private val fillR = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL; color = withAlpha(Palette.ORANGE, 0x88) }
    private val lineR = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 1.6f * d; color = Palette.ORANGE }
    private val fillL = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL; color = withAlpha(Palette.BLUE, 0x88) }
    private val lineL = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 1.6f * d; color = Palette.BLUE }
    private val axis = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = withAlpha(textColor, 0x55); strokeWidth = 1f * d }
    private val dash = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; color = withAlpha(textColor, 0x80); strokeWidth = 1f * d
        pathEffect = DashPathEffect(floatArrayOf(5 * d, 4 * d), 0f)
    }
    private val small = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = textColor; textSize = 10.5f * d; typeface = Fonts.regular }
    private val side = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 11f * d; typeface = Fonts.medium }

    fun setData(tMin: FloatArray, lean: FloatArray, speed: FloatArray, threshold: Int) {
        this.tMin = tMin; this.lean = lean; this.speed = speed; this.threshold = threshold.toFloat()
        invalidate()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        setMeasuredDimension(MeasureSpec.getSize(widthMeasureSpec), (180 * d).toInt())
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val left = 30 * d
        val right = width - 4 * d
        val top = 8 * d
        val bottom = height - 18 * d
        val mid = (top + bottom) / 2
        val half = mid - top

        if (tMin.size < 2) {
            canvas.drawText("No lean data", left, mid, small)
            return
        }

        // Deepest lean each way per slice (≈ every 3 dp), only at riding speed
        val buckets = max(20, ((right - left) / (3 * d)).toInt())
        val r = FloatArray(buckets)
        val l = FloatArray(buckets)
        val t0 = tMin.first()
        val span = max(tMin.last() - t0, 1e-3f)
        for (i in lean.indices) {
            if (speed[i] <= RideRecorder.MIN_STAT_SPEED) continue
            val b = (((tMin[i] - t0) / span) * (buckets - 1)).toInt().coerceIn(0, buckets - 1)
            val v = lean[i]
            if (v > r[b]) r[b] = v
            if (-v > l[b]) l[b] = -v
        }
        val rs = smooth(r)
        val ls = smooth(l)

        var peak = 0f
        for (i in 0 until buckets) peak = max(peak, max(rs[i], ls[i]))
        val scale = max(ceil(max(peak, threshold + 5f) / 10f) * 10f, 40f)

        fun x(i: Int) = left + i.toFloat() / (buckets - 1) * (right - left)
        fun yUp(v: Float) = mid - v / scale * half
        fun yDown(v: Float) = mid + v / scale * half

        // Threshold guides
        val ty = threshold / scale * half
        canvas.drawLine(left, mid - ty, right, mid - ty, dash)
        canvas.drawLine(left, mid + ty, right, mid + ty, dash)
        canvas.drawText("${threshold.toInt()}°", 0f, mid - ty + 4 * d, small)
        canvas.drawText("${threshold.toInt()}°", 0f, mid + ty + 4 * d, small)

        // Filled waves
        drawWave(canvas, rs, ::x, ::yUp, mid, fillR, lineR)
        drawWave(canvas, ls, ::x, ::yDown, mid, fillL, lineL)
        canvas.drawLine(left, mid, right, mid, axis)

        side.color = Palette.ORANGE
        canvas.drawText("R", 4 * d, top + 10 * d, side)
        side.color = Palette.BLUE
        canvas.drawText("L", 4 * d, bottom, side)

        canvas.drawText("0", left, height - 4 * d, small)
        val end = String.format(Locale.US, "%.0f min", tMin.last() - t0)
        canvas.drawText(end, right - small.measureText(end), height - 4 * d, small)
    }

    private fun drawWave(
        c: Canvas, v: FloatArray, x: (Int) -> Float, y: (Float) -> Float, base: Float, fill: Paint, line: Paint
    ) {
        val edge = Path()
        edge.moveTo(x(0), y(v[0]))
        for (i in 1 until v.size) {
            val mx = (x(i - 1) + x(i)) / 2
            val my = (y(v[i - 1]) + y(v[i])) / 2
            edge.quadTo(x(i - 1), y(v[i - 1]), mx, my)
        }
        edge.lineTo(x(v.size - 1), y(v[v.size - 1]))

        val area = Path(edge)
        area.lineTo(x(v.size - 1), base)
        area.lineTo(x(0), base)
        area.close()
        c.drawPath(area, fill)
        c.drawPath(edge, line)
    }

    /** Two passes of a gentle 1-2-1 blur, keeping peaks mostly intact. */
    private fun smooth(a: FloatArray): FloatArray {
        var cur = a
        repeat(2) {
            val out = FloatArray(cur.size)
            for (i in cur.indices) {
                val p = cur[max(i - 1, 0)]
                val n = cur[minOf(i + 1, cur.size - 1)]
                out[i] = max((p + 2 * cur[i] + n) / 4f, cur[i] * 0.85f)
            }
            cur = out
        }
        return cur
    }
}
