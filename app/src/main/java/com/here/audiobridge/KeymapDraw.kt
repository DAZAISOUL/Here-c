package com.here.audiobridge

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import kotlin.math.max

/** يرسم عناصر ملف الربط (يُستخدم في المحرّر وفي طبقة اللعب). d = كثافة الشاشة. */
class KeymapPainter(private val d: Float) {

    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 2f * d }
    private val txt = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE; textAlign = Paint.Align.CENTER; typeface = Typeface.DEFAULT_BOLD
    }
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 2f * d }

    fun dp(v: Float) = v * d

    fun cx(b: Mapper.Binding, a: RectF) = a.left + b.fx * a.width()
    fun cy(b: Mapper.Binding, a: RectF) = a.top + b.fy * a.height()

    fun rad(b: Mapper.Binding, a: RectF): Float = when (b.type) {
        "STICK", "LOOK" -> max(dp(30f), b.radius * a.height())
        else -> max(dp(18f), b.radius * a.height())
    }

    /** موضع شارة الحذف (⊗) وموضع مقبض تغيير الحجم. */
    fun badge(b: Mapper.Binding, a: RectF): Pair<Float, Float> {
        val r = rad(b, a)
        return Pair(cx(b, a) + r * 0.72f, cy(b, a) - r * 0.72f)
    }

    fun handle(b: Mapper.Binding, a: RectF): Pair<Float, Float> {
        val r = rad(b, a)
        return Pair(cx(b, a) + r * 0.72f, cy(b, a) + r * 0.72f)
    }

    private fun col(c: Int, alpha: Int) = (c and 0x00FFFFFF) or (((c ushr 24) * alpha / 255) shl 24)

    fun orderPoints(b: Mapper.Binding): List<Pair<Float, Float>> {
        val out = ArrayList<Pair<Float, Float>>()
        for (q in b.data.split(";").drop(1)) {
            val c = q.split(",")
            val x = c.getOrNull(0)?.toFloatOrNull()
            val y = c.getOrNull(1)?.toFloatOrNull()
            if (x != null && y != null) out += Pair(x, y)
        }
        return out
    }

    fun swipeEnd(b: Mapper.Binding): Pair<Float, Float>? {
        val p = b.data.split(",")
        val x = p.getOrNull(0)?.toFloatOrNull() ?: return null
        val y = p.getOrNull(1)?.toFloatOrNull() ?: return null
        return Pair(x, y)
    }

    fun draw(c: Canvas, a: RectF, items: List<Mapper.Binding>, alpha: Float = 1f, editing: Boolean = false) {
        val al = (alpha.coerceIn(0f, 1f) * 255).toInt()
        for (b in items) drawOne(c, a, b, al)
        if (editing) {
            for (b in items) {
                val (bx, by) = badge(b, a)
                fill.color = 0xFFEF4444.toInt()
                c.drawCircle(bx, by, dp(9f), fill)
                line.color = Color.WHITE
                line.strokeWidth = 1.6f * d
                c.drawLine(bx - dp(3.5f), by - dp(3.5f), bx + dp(3.5f), by + dp(3.5f), line)
                c.drawLine(bx - dp(3.5f), by + dp(3.5f), bx + dp(3.5f), by - dp(3.5f), line)
                line.strokeWidth = 2f * d
                val (hx, hy) = handle(b, a)
                fill.color = 0xFFFFFFFF.toInt()
                c.drawCircle(hx, hy, dp(7f), fill)
                fill.color = PandaUi.ORANGE
                c.drawCircle(hx, hy, dp(3.5f), fill)
            }
        }
    }

    private fun chevron(c: Canvas, dir: Char, x: Float, y: Float, size: Float, al: Int) {
        val k = size * 0.38f
        line.color = col(0xFFFFFFFF.toInt(), al)
        line.strokeCap = Paint.Cap.ROUND
        line.strokeJoin = Paint.Join.ROUND
        val p = Path()
        when (dir) {
            '↑' -> { p.moveTo(x - k, y + k * 0.5f); p.lineTo(x, y - k * 0.5f); p.lineTo(x + k, y + k * 0.5f) }
            '↓' -> { p.moveTo(x - k, y - k * 0.5f); p.lineTo(x, y + k * 0.5f); p.lineTo(x + k, y - k * 0.5f) }
            '←' -> { p.moveTo(x + k * 0.5f, y - k); p.lineTo(x - k * 0.5f, y); p.lineTo(x + k * 0.5f, y + k) }
            else -> { p.moveTo(x - k * 0.5f, y - k); p.lineTo(x + k * 0.5f, y); p.lineTo(x - k * 0.5f, y + k) }
        }
        c.drawPath(p, line)
    }

    private fun label(c: Canvas, s: String, x: Float, y: Float, size: Float, al: Int, color: Int = Color.WHITE) {
        if (s.length == 1 && s[0] in "↑↓←→") { chevron(c, s[0], x, y, size, al); return }
        txt.textSize = size
        txt.color = col(color, al)
        c.drawText(s, x, y - (txt.ascent() + txt.descent()) / 2f, txt)
    }

    private fun sizeFor(s: String) = when {
        s.length <= 2 -> dp(15f)
        s.length <= 4 -> dp(12f)
        s.length <= 6 -> dp(10f)
        else -> dp(8.5f)
    }

    private fun circle(c: Canvas, x: Float, y: Float, r: Float, tint: Int, al: Int) {
        fill.color = col(tint and 0x00FFFFFF or 0x66000000, al)
        c.drawCircle(x, y, r, fill)
        ring.color = col(0xFFFFFFFF.toInt(), al)
        c.drawCircle(x, y, r, ring)
    }

    private fun drawOne(c: Canvas, a: RectF, b: Mapper.Binding, al: Int) {
        val x = cx(b, a)
        val y = cy(b, a)
        val r = rad(b, a)
        when (b.type) {
            "STICK" -> {
                circle(c, x, y, r, 0x1E293B, al)
                when (b.input) {
                    "S:WASD" -> {
                        val o = r * 0.58f
                        val s = dp(15f)
                        label(c, "W", x, y - o, s, al); label(c, "S", x, y + o, s, al)
                        label(c, "A", x - o, y, s, al); label(c, "D", x + o, y, s, al)
                    }
                    "S:ARROWS" -> {
                        val o = r * 0.58f
                        val s = dp(16f)
                        label(c, "↑", x, y - o, s, al); label(c, "↓", x, y + o, s, al)
                        label(c, "←", x - o, y, s, al); label(c, "→", x + o, y, s, al)
                    }
                    else -> {
                        fill.color = col(0xFFFFFFFF.toInt(), al * 2 / 3)
                        c.drawCircle(x, y, r * 0.28f, fill)
                        label(c, if (b.input == "S:LEFT") "L" else "R", x, y, dp(13f), al, 0xFF111827.toInt())
                    }
                }
            }
            "LOOK" -> {
                circle(c, x, y, r, 0x78350F, al)
                // أيقونة التصويب
                val k = dp(13f)
                line.color = col(0xFFFFFFFF.toInt(), al)
                c.drawCircle(x, y, k, line)
                c.drawLine(x - k * 1.7f, y, x - k * 0.5f, y, line)
                c.drawLine(x + k * 0.5f, y, x + k * 1.7f, y, line)
                c.drawLine(x, y - k * 1.7f, x, y - k * 0.5f, line)
                c.drawLine(x, y + k * 0.5f, x, y + k * 1.7f, line)
                if (b.input == "S:RIGHT") label(c, "R", x, y + r * 0.62f, dp(11f), al)
            }
            "MULTI" -> {
                circle(c, x, y, r, 0x9A3412, al)
                val s = Mapper.shortLabel(b.input)
                label(c, s, x, y - dp(2f), sizeFor(s), al)
                label(c, "×${b.data.ifEmpty { "10" }}/ث", x, y + r * 0.52f, dp(8.5f), al)
            }
            "SWIPE" -> {
                val e = swipeEnd(b)
                if (e != null) {
                    val ex = a.left + e.first * a.width()
                    val ey = a.top + e.second * a.height()
                    line.color = col(0xFFFFFFFF.toInt(), al)
                    c.drawLine(x, y, ex, ey, line)
                    fill.color = col(0xFFFFFFFF.toInt(), al)
                    val ang = Math.atan2((ey - y).toDouble(), (ex - x).toDouble())
                    val p = Path()
                    val h = dp(9f)
                    p.moveTo(ex, ey)
                    p.lineTo(ex - h * Math.cos(ang - 0.45).toFloat(), ey - h * Math.sin(ang - 0.45).toFloat())
                    p.lineTo(ex - h * Math.cos(ang + 0.45).toFloat(), ey - h * Math.sin(ang + 0.45).toFloat())
                    p.close()
                    c.drawPath(p, fill)
                }
                circle(c, x, y, r, 0x1E40AF, al)
                val s = Mapper.shortLabel(b.input)
                label(c, s, x, y, sizeFor(s), al)
            }
            "ORDER" -> {
                val pts = orderPoints(b)
                var px = x
                var py = y
                line.color = col(0x99FFFFFF.toInt(), al)
                for ((i, q) in pts.withIndex()) {
                    val qx = a.left + q.first * a.width()
                    val qy = a.top + q.second * a.height()
                    c.drawLine(px, py, qx, qy, line)
                    px = qx; py = qy
                    fill.color = col(0xCC7C3AED.toInt(), al)
                    c.drawCircle(qx, qy, dp(11f), fill)
                    label(c, "${i + 2}", qx, qy, dp(11f), al)
                }
                circle(c, x, y, r, 0x5B21B6, al)
                val s = Mapper.shortLabel(b.input)
                label(c, s, x, y - dp(3f), sizeFor(s), al)
                label(c, "1", x, y + r * 0.5f, dp(9f), al)
            }
            "MACRO" -> {
                circle(c, x, y, r, 0x155E75, al)
                val s = Mapper.shortLabel(b.input)
                label(c, s, x, y - dp(3f), sizeFor(s), al)
                label(c, "M", x, y + r * 0.5f, dp(9f), al)
            }
            else -> { // BTN
                circle(c, x, y, r, 0x111827, al)
                val s = Mapper.shortLabel(b.input)
                label(c, s, x, y, sizeFor(s), al)
            }
        }
    }
}
