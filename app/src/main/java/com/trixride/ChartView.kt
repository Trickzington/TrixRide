package com.trixride

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.view.View
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Simple line chart. For long rides it draws the min-max range per pixel column,
 * so short peaks (like max lean) are never lost to downsampling.
 */
class ChartView(context: Context) : View(context) {

    private var xs = FloatArray(0)
    private var ys = FloatArray(0)
    private var title = ""
    private var unit = ""
    private var symmetric = false

    private val density = resources.displayMetrics.density
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeWidth = 1.5f * density; color = Color.rgb(249, 115, 22)
    }
    private val grid = Paint().apply { color = 0x44888888; strokeWidth = 1f * density }
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = context.themeTextColor(); textSize = 11f * density; typeface = Fonts.regular }
    private val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = context.themeTextColor(); textSize = 13f * density; typeface = Fonts.medium
    }

    /** xs = minutes from start. symmetric = centre the y axis on zero (lean, g). */
    fun setData(title: String, unit: String, xs: FloatArray, ys: FloatArray, symmetric: Boolean, color: Int) {
        this.title = title; this.unit = unit; this.xs = xs; this.ys = ys; this.symmetric = symmetric
        line.color = color
        invalidate()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = MeasureSpec.getSize(widthMeasureSpec)
        setMeasuredDimension(w, (170 * density).toInt())
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val left = 40 * density
        val top = 22 * density
        val right = width - 8 * density
        val bottom = height - 18 * density
        canvas.drawText(title, 0f, 14 * density, titlePaint)
        if (xs.size < 2) {
            canvas.drawText("No data", left, (top + bottom) / 2, text)
            return
        }

        var yMin = Float.MAX_VALUE; var yMax = -Float.MAX_VALUE
        for (y in ys) { if (y < yMin) yMin = y; if (y > yMax) yMax = y }
        if (symmetric) { val m = max(abs(yMin), abs(yMax)).coerceAtLeast(1e-3f); yMin = -m; yMax = m }
        if (yMax - yMin < 1e-3f) yMax = yMin + 1f
        val xMin = xs.first(); val xMax = max(xs.last(), xMin + 1e-3f)

        fun px(x: Float) = left + (x - xMin) / (xMax - xMin) * (right - left)
        fun py(y: Float) = bottom - (y - yMin) / (yMax - yMin) * (bottom - top)

        // grid + labels
        canvas.drawLine(left, top, left, bottom, grid)
        canvas.drawLine(left, bottom, right, bottom, grid)
        if (yMin < 0 && yMax > 0) canvas.drawLine(left, py(0f), right, py(0f), grid)
        canvas.drawText(fmt(yMax) + unit, 0f, top + 10 * density, text)
        canvas.drawText(fmt(yMin) + unit, 0f, bottom, text)
        canvas.drawText("0", left, height - 4 * density, text)
        val endLabel = String.format(Locale.US, "%.0f min", xMax)
        canvas.drawText(endLabel, right - text.measureText(endLabel), height - 4 * density, text)

        // min/max per pixel column
        val cols = max(1, (right - left).toInt())
        val colMin = FloatArray(cols) { Float.NaN }
        val colMax = FloatArray(cols) { Float.NaN }
        for (i in xs.indices) {
            val c = ((px(xs[i]) - left).toInt()).coerceIn(0, cols - 1)
            val y = ys[i]
            if (colMin[c].isNaN() || y < colMin[c]) colMin[c] = y
            if (colMax[c].isNaN() || y > colMax[c]) colMax[c] = y
        }
        var prevX = Float.NaN; var prevY = Float.NaN
        for (c in 0 until cols) {
            if (colMin[c].isNaN()) continue
            val x = left + c
            val y1 = py(colMin[c]); val y2 = py(colMax[c])
            if (!prevX.isNaN()) canvas.drawLine(prevX, prevY, x, (y1 + y2) / 2, line)
            canvas.drawLine(x, min(y1, y2), x, max(y1, y2) + 0.5f, line)
            prevX = x; prevY = (y1 + y2) / 2
        }
    }

    private fun fmt(v: Float) = if (abs(v) >= 10) String.format(Locale.US, "%.0f", v) else String.format(Locale.US, "%.1f", v)
}
