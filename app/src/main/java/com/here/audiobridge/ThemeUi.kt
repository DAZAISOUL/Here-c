package com.here.audiobridge

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout

/** اختيار المظهر: بطاقتان بمعاينة مصغّرة. تُستعمل في الإعدادات وفي شاشة الترحيب. */
object ThemeUi {

    private class Preview(ctx: Context, private val id: Int) : View(ctx) {
        private val p = Paint(Paint.ANTI_ALIAS_FLAG)
        private val r = RectF()

        override fun onDraw(c: Canvas) {
            val w = width.toFloat()
            val h = height.toFloat()
            val d = resources.displayMetrics.density
            val premium = id == Theme.PREMIUM
            val bg = if (premium) 0xFF06291F.toInt() else 0xFFF3F4F6.toInt()
            val head = if (premium) 0xFF11523F.toInt() else 0xFFE5233A.toInt()
            val card = if (premium) 0xFF0E3C30.toInt() else 0xFFFFFFFF.toInt()
            val line = if (premium) 0xFF1D5645.toInt() else 0xFFE5E7EB.toInt()
            val accent = if (premium) 0xFFC8915D.toInt() else 0xFFE11D2E.toInt()
            p.style = Paint.Style.FILL
            p.color = bg
            r.set(0f, 0f, w, h)
            c.drawRoundRect(r, 14 * d, 14 * d, p)
            p.color = head
            r.set(0f, 0f, w, h * 0.30f)
            c.drawRoundRect(r, 14 * d, 14 * d, p)
            c.drawRect(0f, h * 0.15f, w, h * 0.30f, p)
            // شعار صغير
            p.color = if (premium) 0xFFE2B684.toInt() else 0xFFFFFFFF.toInt()
            c.drawCircle(w - 18 * d, h * 0.15f, 7 * d, p)
            // بطاقتان
            for (i in 0 until 2) {
                val top = h * (0.38f + i * 0.28f)
                p.style = Paint.Style.FILL
                p.color = card
                r.set(10 * d, top, w - 10 * d, top + h * 0.22f)
                c.drawRoundRect(r, 8 * d, 8 * d, p)
                p.style = Paint.Style.STROKE
                p.strokeWidth = 1f * d
                p.color = line
                c.drawRoundRect(r, 8 * d, 8 * d, p)
                p.style = Paint.Style.FILL
                p.color = accent
                r.set(w - 40 * d, top + h * 0.06f, w - 16 * d, top + h * 0.16f)
                c.drawRoundRect(r, 5 * d, 5 * d, p)
                p.color = if (premium) 0xFF8FB3A3.toInt() else 0xFF9CA3AF.toInt()
                r.set(18 * d, top + h * 0.07f, 18 * d + w * 0.32f, top + h * 0.09f + 3 * d)
                c.drawRoundRect(r, 3 * d, 3 * d, p)
            }
        }
    }

    /** onChanged تُستدعى بعد حفظ المظهر الجديد (ليُعاد بناء الواجهة). */
    fun chooser(ctx: Context, onChanged: () -> Unit): LinearLayout {
        val d = ctx.resources.displayMetrics.density
        val row = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }
        val cur = Theme.id(ctx)
        val options = listOf(
            Triple(Theme.PREMIUM, "أخضر وبرونزي", "داكن فاخر"),
            Triple(Theme.LIGHT, "أحمر", "فاتح")
        )
        for ((i, o) in options.withIndex()) {
            val sel = o.first == cur
            val col = LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
                setPadding((6 * d).toInt(), (6 * d).toInt(), (6 * d).toInt(), (8 * d).toInt())
                background = Ui.rounded(
                    if (sel) (PandaUi.ORANGE and 0x00FFFFFF) or 0x22000000 else 0x00000000,
                    16 * d, if (sel) PandaUi.ORANGE else PandaUi.LINE, (if (sel) 2 else 1) * d.toInt()
                )
                isClickable = true
                setOnClickListener {
                    if (Theme.id(ctx) != o.first) {
                        Theme.set(ctx, o.first)
                        onChanged()
                    }
                }
            }
            Fx.pressable(col)
            col.addView(Preview(ctx, o.first), LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, (96 * d).toInt()))
            col.addView(PandaUi.text(ctx, o.second, 13.5f, PandaUi.INK, true).apply { setPadding(0, (8 * d).toInt(), 0, 0) })
            col.addView(PandaUi.text(ctx, if (sel) o.third + "  ✓" else o.third, 11f, if (sel) PandaUi.ORANGE else PandaUi.SUB))
            row.addView(col, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                if (i == 0) marginEnd = (8 * d).toInt()
            })
        }
        return row
    }
}
