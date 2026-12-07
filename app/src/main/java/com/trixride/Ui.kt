package com.trixride

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView

// Small helpers so the screens can be built in code (no XML layouts to keep in sync).

/** Accent colours chosen to read on both light and dark backgrounds. */
object Palette {
    /** Main accent. */
    val TEAL = Color.rgb(20, 184, 166)
    val TEAL_LIGHT = Color.rgb(45, 212, 191)
    val ORANGE = Color.rgb(249, 115, 22)
    val BLUE = Color.rgb(59, 130, 246)
    val GREEN = Color.rgb(34, 160, 80)
    val RED = Color.rgb(230, 60, 60)
    val PURPLE = Color.rgb(150, 90, 230)
    val SEA = Color.rgb(20, 160, 160)
    val AMBER = Color.rgb(217, 150, 10)
    val PINK = Color.rgb(219, 70, 140)
}

/** One font family for the whole app: Roboto regular + medium. */
object Fonts {
    val regular: Typeface = Typeface.create("sans-serif", Typeface.NORMAL)
    val medium: Typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
}

fun Context.dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

fun withAlpha(color: Int, alpha: Int): Int = (color and 0x00FFFFFF) or (alpha shl 24)

/** The theme's normal text colour (dark in light mode, light in dark mode). */
fun Context.themeTextColor(): Int {
    val tv = TypedValue()
    return if (theme.resolveAttribute(android.R.attr.textColorPrimary, tv, true)) {
        if (tv.resourceId != 0) getColorStateList(tv.resourceId).defaultColor else tv.data
    } else Color.GRAY
}

fun Context.label(text: String, sizeSp: Float = 15f, bold: Boolean = false): TextView =
    TextView(this).apply {
        this.text = text
        textSize = sizeSp
        typeface = if (bold) Fonts.medium else Fonts.regular
        setPadding(0, dp(4), 0, dp(4))
    }

fun Context.button(text: String, onClick: (View) -> Unit): Button =
    Button(this).apply {
        this.text = text
        isAllCaps = false
        setOnClickListener(onClick)
    }

fun Context.column(padDp: Int = 16): LinearLayout =
    LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(padDp), dp(padDp), dp(padDp), dp(padDp))
    }

fun Context.row(): LinearLayout =
    LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }

fun matchWrap() = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)

fun weighted(w: Float = 1f) = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, w)

fun Context.divider(): View = View(this).apply {
    setBackgroundColor(0x33888888)
    layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1)).apply {
        topMargin = dp(10); bottomMargin = dp(10)
    }
}

fun Context.roundRect(color: Int, radiusDp: Int = 16): GradientDrawable =
    GradientDrawable().apply {
        setColor(color)
        cornerRadius = dp(radiusDp).toFloat()
    }

/** A soft rounded card that works in light and dark mode. */
fun Context.card(padDp: Int = 14): LinearLayout = column(padDp).apply {
    background = roundRect(0x16888888)
    layoutParams = matchWrap().apply { topMargin = dp(12) }
}

/** Compact stat tile: small caption above a value in the accent colour. */
fun Context.statTile(value: String, caption: String, accent: Int): LinearLayout =
    column(0).apply {
        setPadding(dp(10), dp(8), dp(10), dp(9))
        background = roundRect(withAlpha(accent, 0x24), 12)
        addView(TextView(context).apply {
            text = caption; textSize = 12f; typeface = Fonts.medium
            maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END
        })
        addView(TextView(context).apply {
            text = value; textSize = 17f; setTextColor(accent); maxLines = 1
            typeface = Fonts.medium
        })
    }

/** Lays tiles out [cols] per row with even gaps. */
fun Context.tileGrid(tiles: List<View>, cols: Int = 3): LinearLayout = column(0).apply {
    tiles.chunked(cols).forEach { group ->
        val r = row()
        for (i in 0 until cols) {
            val v = group.getOrNull(i) ?: View(this@tileGrid)
            r.addView(v, weighted().apply {
                if (i > 0) marginStart = dp(4)
                if (i < cols - 1) marginEnd = dp(4)
            })
        }
        addView(r, matchWrap().apply { topMargin = dp(8) })
    }
}

/** A small rounded "chip" label. */
fun Context.chip(text: String, accent: Int): TextView = TextView(this).apply {
    this.text = text
    textSize = 12f
    setTextColor(Color.WHITE)
    typeface = Fonts.medium
    setPadding(dp(10), dp(4), dp(10), dp(4))
    background = roundRect(withAlpha(accent, 0x99), 20)
}

/** Horizontal bar: label | filled bar | value. */
fun Context.barRow(labelText: String, value: Int, max: Int, accent: Int): LinearLayout = row().apply {
    gravity = Gravity.CENTER_VERTICAL
    setPadding(0, dp(3), 0, dp(3))
    addView(TextView(context).apply { text = labelText; textSize = 13f },
        LinearLayout.LayoutParams(dp(52), ViewGroup.LayoutParams.WRAP_CONTENT))
    val track = row().apply { background = roundRect(withAlpha(accent, 0x22), 6) }
    val safeMax = max.coerceAtLeast(1)
    track.addView(View(context).apply { background = roundRect(accent, 6) },
        LinearLayout.LayoutParams(0, dp(14), value.toFloat()))
    track.addView(View(context), LinearLayout.LayoutParams(0, dp(14), (safeMax - value).toFloat().coerceAtLeast(0f)))
    addView(track, LinearLayout.LayoutParams(0, dp(14), 1f))
    addView(TextView(context).apply {
        text = value.toString(); textSize = 13f; gravity = Gravity.END
        typeface = Fonts.medium
    }, LinearLayout.LayoutParams(dp(36), ViewGroup.LayoutParams.WRAP_CONTENT))
}
