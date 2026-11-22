package com.here.audiobridge

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView

/** نظام التصميم المشترك: ألوان، بلاطات، أزرار. */
object Ui {
    val BG = Color.parseColor("#0B1020")
    val CARD = Color.parseColor("#141B2D")
    val CARD2 = Color.parseColor("#1B2540")
    val TEAL = Color.parseColor("#2DD4BF")
    val BLUE = Color.parseColor("#60A5FA")
    val VIOLET = Color.parseColor("#A78BFA")
    val AMBER = Color.parseColor("#FBBF24")
    val PINK = Color.parseColor("#F472B6")
    val RED = Color.parseColor("#F87171")
    val GREEN = Color.parseColor("#4ADE80")
    val MUTED = Color.parseColor("#9AA7BD")

    fun dp(ctx: Context, v: Int) = (v * ctx.resources.displayMetrics.density).toInt()

    fun rounded(color: Int, radius: Float, strokeColor: Int? = null, strokeW: Int = 0): GradientDrawable =
        GradientDrawable().apply {
            setColor(color)
            cornerRadius = radius
            if (strokeColor != null) setStroke(strokeW, strokeColor)
        }

    fun withAlpha(color: Int, a: Int) = Color.argb(a, Color.red(color), Color.green(color), Color.blue(color))

    fun ripple(base: Drawable, accent: Int): Drawable =
        RippleDrawable(ColorStateList.valueOf(withAlpha(accent, 90)), base, null)

    /** زر بلون: filled = ممتلئ، وإلا حدود ملوّنة وخلفية داكنة. */
    fun styleButton(b: Button, color: Int, filled: Boolean, radiusDp: Int = 14) {
        val ctx = b.context
        val r = dp(ctx, radiusDp).toFloat()
        b.isAllCaps = false
        b.stateListAnimator = null
        b.setTextColor(if (filled) Color.parseColor("#06222B") else Color.WHITE)
        b.setTypeface(b.typeface, Typeface.BOLD)
        val base = if (filled) rounded(color, r) else rounded(withAlpha(color, 38), r, withAlpha(color, 150), dp(ctx, 1))
        b.background = ripple(base, color)
    }

    fun section(ctx: Context, title: String, color: Int = TEAL): TextView = TextView(ctx).apply {
        text = title
        textSize = 15f
        setTextColor(color)
        setTypeface(typeface, Typeface.BOLD)
        setPadding(dp(ctx, 4), dp(ctx, 22), 0, dp(ctx, 8))
    }

    class Tile(val view: LinearLayout, val subtitle: TextView, val icon: TextView)

    /** بلاطة: أيقونة ملوّنة في دائرة + عنوان + سطر صغير. */
    fun tile(ctx: Context, emoji: String, title: String, sub: String, accent: Int, onClick: () -> Unit): Tile {
        val icon = TextView(ctx).apply {
            text = emoji
            textSize = 22f
            gravity = Gravity.CENTER
            background = rounded(withAlpha(accent, 48), dp(ctx, 14).toFloat())
            layoutParams = LinearLayout.LayoutParams(dp(ctx, 46), dp(ctx, 46))
        }
        val t = TextView(ctx).apply {
            text = title
            textSize = 14.5f
            setTextColor(Color.WHITE)
            setTypeface(typeface, Typeface.BOLD)
            setPadding(0, dp(ctx, 10), 0, 0)
        }
        val s = TextView(ctx).apply {
            text = sub
            textSize = 11.5f
            setTextColor(MUTED)
            setPadding(0, dp(ctx, 2), 0, 0)
        }
        val box = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(ctx, 14), dp(ctx, 14), dp(ctx, 14), dp(ctx, 14))
            background = ripple(rounded(CARD, dp(ctx, 18).toFloat(), withAlpha(accent, 70), dp(ctx, 1)), accent)
            isClickable = true
            setOnClickListener { onClick() }
            addView(icon)
            addView(t)
            addView(s)
        }
        return Tile(box, s, icon)
    }

    /** شبكة أعمدة متساوية. */
    fun grid(ctx: Context, views: List<View>, cols: Int = 2): LinearLayout {
        val col = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        val m = dp(ctx, 5)
        for (i in views.indices step cols) {
            val row = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }
            for (k in 0 until cols) {
                val v = views.getOrNull(i + k)
                if (v != null) {
                    row.addView(v, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f).apply { setMargins(m, m, m, m) })
                } else {
                    row.addView(View(ctx), LinearLayout.LayoutParams(0, 1, 1f))
                }
            }
            col.addView(row, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }
        return col
    }
}
