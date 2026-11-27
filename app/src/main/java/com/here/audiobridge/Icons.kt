package com.here.audiobridge

import android.content.Context
import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.drawable.Drawable
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/** أيقونات متجهية خطّية مرسومة بالكود (شبكة 24×24)، بدل الإيموجي. */
enum class Ic {
    GAMEPAD, SCREEN, WINDOWS, SYNC, REWIND, APPS, JOYSTICK, POINTER, SLIDERS, PULSE, PLAY, STOP,
    GLOBE, VOLUME, VOLUME_DOWN, BOLT, GEAR, PLUS, CLOSE, CHECK, KEYBOARD, CROSSHAIR, REPEAT, SWIPE,
    LIST, CODE, FOLDER, POWER, CAMERA, TRASH, PENCIL, CLOCK, BATTERY, WIFI, VIDEO, TARGET, HOME,
    BACK, MENU, RECORD, LAYERS, USER, EYE_OFF, MOUSE, ALERT, SPEAKER
}

class IconDrawable(
    private val ic: Ic, color: Int, private val sizePx: Int = -1, private val stroke: Float = 1.9f,
    private val bmp: android.graphics.Bitmap? = null
) : Drawable() {

    private val bp = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
        colorFilter = android.graphics.PorterDuffColorFilter(color, android.graphics.PorterDuff.Mode.SRC_IN)
    }
    private val dst = RectF()

    private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        this.color = color
    }

    override fun getIntrinsicWidth() = sizePx
    override fun getIntrinsicHeight() = sizePx

    override fun draw(c: Canvas) {
        val b = bounds
        if (bmp != null) {
            val side = min(b.width(), b.height()) * 0.92f
            val cx = b.exactCenterX()
            val cy = b.exactCenterY()
            dst.set(cx - side / 2, cy - side / 2, cx + side / 2, cy + side / 2)
            c.drawBitmap(bmp, null, dst, bp)
            return
        }
        val s = min(b.width(), b.height()) / 24f
        if (s <= 0f) return
        c.save()
        c.translate(b.left + (b.width() - 24 * s) / 2f, b.top + (b.height() - 24 * s) / 2f)
        c.scale(s, s)
        p.style = Paint.Style.STROKE
        p.strokeWidth = stroke
        Icons.render(c, ic, p)
        c.restore()
    }

    override fun setAlpha(alpha: Int) { p.alpha = alpha; bp.alpha = alpha }
    override fun setColorFilter(cf: ColorFilter?) { p.colorFilter = cf; bp.colorFilter = cf }

    @Deprecated("Deprecated in Java")
    override fun getOpacity() = PixelFormat.TRANSLUCENT
}

object Icons {

    private val cache = HashMap<Ic, android.graphics.Bitmap?>()

    /** أيقونة الصورة المصمّمة (res/drawable-nodpi/i_<اسم>.png)، أو null فنرسم النسخة المتجهية. */
    private fun bitmap(ctx: Context, ic: Ic): android.graphics.Bitmap? = synchronized(cache) {
        cache.getOrPut(ic) {
            val id = ctx.resources.getIdentifier("i_" + ic.name.lowercase(), "drawable", ctx.packageName)
            if (id == 0) null else android.graphics.BitmapFactory.decodeResource(ctx.resources, id)
        }
    }

    fun drawable(ctx: Context, ic: Ic, color: Int, sizeDp: Int = 24): IconDrawable =
        IconDrawable(ic, color, (sizeDp * ctx.resources.displayMetrics.density).toInt(), 1.9f, bitmap(ctx, ic))

    private fun line(c: Canvas, p: Paint, x1: Float, y1: Float, x2: Float, y2: Float) = c.drawLine(x1, y1, x2, y2, p)

    private fun poly(c: Canvas, p: Paint, close: Boolean, vararg v: Float) {
        val path = Path()
        path.moveTo(v[0], v[1])
        var i = 2
        while (i < v.size) { path.lineTo(v[i], v[i + 1]); i += 2 }
        if (close) path.close()
        c.drawPath(path, p)
    }

    private fun rr(c: Canvas, p: Paint, l: Float, t: Float, r: Float, b: Float, rad: Float) =
        c.drawRoundRect(RectF(l, t, r, b), rad, rad, p)

    private fun dot(c: Canvas, p: Paint, x: Float, y: Float, r: Float) {
        val st = p.style
        p.style = Paint.Style.FILL
        c.drawCircle(x, y, r, p)
        p.style = st
    }

    private fun filledPoly(c: Canvas, p: Paint, vararg v: Float) {
        val st = p.style
        p.style = Paint.Style.FILL_AND_STROKE
        poly(c, p, true, *v)
        p.style = st
    }

    private fun arc(c: Canvas, p: Paint, l: Float, t: Float, r: Float, b: Float, start: Float, sweep: Float) =
        c.drawArc(RectF(l, t, r, b), start, sweep, false, p)

    fun render(c: Canvas, ic: Ic, p: Paint) {
        when (ic) {
            Ic.GAMEPAD -> {
                rr(c, p, 2.5f, 7f, 21.5f, 17.5f, 5f)
                line(c, p, 7.5f, 10.5f, 7.5f, 14f); line(c, p, 5.75f, 12.25f, 9.25f, 12.25f)
                dot(c, p, 15.5f, 11f, 1.2f); dot(c, p, 18f, 13.5f, 1.2f)
            }
            Ic.SCREEN -> {
                rr(c, p, 3f, 4f, 21f, 16f, 2.2f)
                line(c, p, 8f, 20f, 16f, 20f); line(c, p, 12f, 16f, 12f, 20f)
            }
            Ic.WINDOWS -> {
                rr(c, p, 3f, 4f, 21f, 20f, 2.8f)
                line(c, p, 12f, 4f, 12f, 20f); line(c, p, 12f, 12f, 21f, 12f)
            }
            Ic.SYNC -> {
                arc(c, p, 4.5f, 4.5f, 19.5f, 19.5f, -30f, 200f)
                poly(c, p, false, 17.6f, 2.6f, 18.4f, 6.2f, 14.8f, 7f)
                arc(c, p, 4.5f, 4.5f, 19.5f, 19.5f, 150f, 200f)
                poly(c, p, false, 6.4f, 21.4f, 5.6f, 17.8f, 9.2f, 17f)
            }
            Ic.REWIND -> {
                poly(c, p, false, 11f, 6f, 3.5f, 12f, 11f, 18f, 11f, 6f)
                poly(c, p, false, 20.5f, 6f, 13f, 12f, 20.5f, 18f, 20.5f, 6f)
            }
            Ic.APPS -> {
                rr(c, p, 4f, 4f, 10.2f, 10.2f, 2f); rr(c, p, 13.8f, 4f, 20f, 10.2f, 2f)
                rr(c, p, 4f, 13.8f, 10.2f, 20f, 2f); rr(c, p, 13.8f, 13.8f, 20f, 20f, 2f)
            }
            Ic.JOYSTICK -> {
                rr(c, p, 4.5f, 15f, 19.5f, 21f, 3f)
                line(c, p, 12f, 15f, 12f, 9.5f)
                c.drawCircle(12f, 6.2f, 3.4f, p)
            }
            Ic.POINTER -> poly(c, p, true, 6f, 3f, 6f, 19f, 10.4f, 15.2f, 13.6f, 21f, 16.6f, 19.4f, 13.4f, 13.8f, 19f, 13.8f)
            Ic.SLIDERS -> {
                line(c, p, 6f, 4f, 6f, 20f); line(c, p, 12f, 4f, 12f, 20f); line(c, p, 18f, 4f, 18f, 20f)
                dot(c, p, 6f, 15f, 2.4f); dot(c, p, 12f, 8f, 2.4f); dot(c, p, 18f, 13f, 2.4f)
            }
            Ic.PULSE -> poly(c, p, false, 2.5f, 12f, 7f, 12f, 9.6f, 5f, 14f, 19f, 16.6f, 12f, 21.5f, 12f)
            Ic.PLAY -> filledPoly(c, p, 8f, 5f, 19f, 12f, 8f, 19f)
            Ic.STOP -> {
                val st = p.style
                p.style = Paint.Style.FILL
                rr(c, p, 6f, 6f, 18f, 18f, 2.5f)
                p.style = st
            }
            Ic.GLOBE -> {
                c.drawCircle(12f, 12f, 9f, p)
                arc(c, p, 8f, 3f, 16f, 21f, 0f, 360f)
                line(c, p, 3f, 12f, 21f, 12f)
            }
            Ic.VOLUME, Ic.VOLUME_DOWN -> {
                poly(c, p, true, 4f, 9.5f, 8f, 9.5f, 13f, 5.5f, 13f, 18.5f, 8f, 14.5f, 4f, 14.5f)
                arc(c, p, 9f, 8f, 18f, 16f, -50f, 100f)
                if (ic == Ic.VOLUME) arc(c, p, 8f, 4.5f, 22f, 19.5f, -50f, 100f)
            }
            Ic.BOLT -> filledPoly(c, p, 13f, 2.5f, 5f, 13.5f, 11f, 13.5f, 10f, 21.5f, 19f, 10f, 13f, 10f)
            Ic.GEAR -> {
                c.drawCircle(12f, 12f, 5.2f, p)
                val w = p.strokeWidth
                p.strokeWidth = w * 1.7f
                for (k in 0 until 8) {
                    val a = Math.toRadians(k * 45.0)
                    val ca = cos(a).toFloat(); val sa = sin(a).toFloat()
                    line(c, p, 12f + ca * 8.1f, 12f + sa * 8.1f, 12f + ca * 9.6f, 12f + sa * 9.6f)
                }
                p.strokeWidth = w
            }
            Ic.PLUS -> { line(c, p, 12f, 5f, 12f, 19f); line(c, p, 5f, 12f, 19f, 12f) }
            Ic.CLOSE -> { line(c, p, 6f, 6f, 18f, 18f); line(c, p, 18f, 6f, 6f, 18f) }
            Ic.CHECK -> poly(c, p, false, 5f, 12.5f, 10f, 17.5f, 19f, 7f)
            Ic.KEYBOARD -> {
                rr(c, p, 2.5f, 6f, 21.5f, 18f, 2.6f)
                for (x in floatArrayOf(6.5f, 10.2f, 13.8f, 17.5f)) line(c, p, x, 10f, x + 0.1f, 10f)
                for (x in floatArrayOf(6.5f, 17.5f)) line(c, p, x, 14f, x + 0.1f, 14f)
                line(c, p, 9.5f, 14.5f, 14.5f, 14.5f)
            }
            Ic.CROSSHAIR -> {
                c.drawCircle(12f, 12f, 6.2f, p)
                line(c, p, 12f, 2.5f, 12f, 7f); line(c, p, 12f, 17f, 12f, 21.5f)
                line(c, p, 2.5f, 12f, 7f, 12f); line(c, p, 17f, 12f, 21.5f, 12f)
            }
            Ic.REPEAT -> {
                poly(c, p, false, 17f, 3f, 21f, 7f, 17f, 11f)
                poly(c, p, false, 21f, 7f, 7f, 7f, 3.5f, 10.5f, 3.5f, 12f)
                poly(c, p, false, 7f, 21f, 3f, 17f, 7f, 13f)
                poly(c, p, false, 3f, 17f, 17f, 17f, 20.5f, 13.5f, 20.5f, 12f)
            }
            Ic.SWIPE -> {
                dot(c, p, 5f, 12f, 2.2f)
                line(c, p, 9f, 12f, 20f, 12f)
                poly(c, p, false, 15.5f, 7.5f, 20f, 12f, 15.5f, 16.5f)
            }
            Ic.LIST -> {
                dot(c, p, 5f, 6.5f, 1.7f); dot(c, p, 5f, 12f, 1.7f); dot(c, p, 5f, 17.5f, 1.7f)
                line(c, p, 10f, 6.5f, 20f, 6.5f); line(c, p, 10f, 12f, 20f, 12f); line(c, p, 10f, 17.5f, 20f, 17.5f)
            }
            Ic.CODE -> {
                poly(c, p, false, 8f, 7f, 3f, 12f, 8f, 17f)
                poly(c, p, false, 16f, 7f, 21f, 12f, 16f, 17f)
                line(c, p, 14f, 5f, 10f, 19f)
            }
            Ic.FOLDER -> {
                rr(c, p, 3f, 7.5f, 21f, 19.5f, 2.4f)
                poly(c, p, false, 3f, 9f, 3f, 6.5f, 9f, 6.5f, 11f, 8.5f)
            }
            Ic.POWER -> {
                arc(c, p, 5f, 5f, 19f, 19f, -60f, 300f)
                line(c, p, 12f, 3f, 12f, 11f)
            }
            Ic.CAMERA -> {
                rr(c, p, 3f, 7f, 21f, 19f, 2.6f)
                c.drawCircle(12f, 13f, 3.4f, p)
                poly(c, p, false, 8.5f, 7f, 10f, 4.5f, 14f, 4.5f, 15.5f, 7f)
            }
            Ic.TRASH -> {
                line(c, p, 4f, 7f, 20f, 7f)
                poly(c, p, false, 9f, 7f, 9f, 4f, 15f, 4f, 15f, 7f)
                poly(c, p, false, 6f, 7f, 7f, 20f, 17f, 20f, 18f, 7f)
                line(c, p, 10f, 11f, 10f, 16f); line(c, p, 14f, 11f, 14f, 16f)
            }
            Ic.PENCIL -> {
                poly(c, p, true, 4f, 20f, 5f, 15f, 16f, 4f, 20f, 8f, 9f, 19f)
                line(c, p, 13f, 7f, 17f, 11f)
            }
            Ic.CLOCK -> {
                c.drawCircle(12f, 12f, 9f, p)
                poly(c, p, false, 12f, 7f, 12f, 12f, 15.5f, 14f)
            }
            Ic.BATTERY -> {
                rr(c, p, 2.5f, 8f, 19f, 16f, 2.2f)
                line(c, p, 21.3f, 11f, 21.3f, 13f)
                val st = p.style
                p.style = Paint.Style.FILL
                rr(c, p, 5f, 10.5f, 13f, 13.5f, 0.8f)
                p.style = st
            }
            Ic.WIFI -> {
                arc(c, p, 8f, 14f, 16f, 22f, -135f, 90f)
                arc(c, p, 4f, 10f, 20f, 26f, -135f, 90f)
                arc(c, p, 0.5f, 6.5f, 23.5f, 29.5f, -135f, 90f)
                dot(c, p, 12f, 19.5f, 1.4f)
            }
            Ic.VIDEO -> {
                rr(c, p, 2.5f, 5f, 21.5f, 19f, 5f)
                filledPoly(c, p, 10f, 9f, 15.5f, 12f, 10f, 15f)
            }
            Ic.TARGET -> {
                c.drawCircle(12f, 12f, 9f, p)
                c.drawCircle(12f, 12f, 4.8f, p)
                dot(c, p, 12f, 12f, 1.3f)
            }
            Ic.HOME -> {
                poly(c, p, false, 3.5f, 11f, 12f, 3.5f, 20.5f, 11f)
                poly(c, p, false, 6f, 9.5f, 6f, 20f, 18f, 20f, 18f, 9.5f)
                poly(c, p, false, 10f, 20f, 10f, 14f, 14f, 14f, 14f, 20f)
            }
            Ic.BACK -> poly(c, p, false, 15f, 5f, 8f, 12f, 15f, 19f)
            Ic.MENU -> { line(c, p, 4f, 7f, 20f, 7f); line(c, p, 4f, 12f, 20f, 12f); line(c, p, 4f, 17f, 20f, 17f) }
            Ic.RECORD -> { c.drawCircle(12f, 12f, 9f, p); dot(c, p, 12f, 12f, 4.6f) }
            Ic.LAYERS -> {
                poly(c, p, true, 12f, 3.5f, 21f, 8.5f, 12f, 13.5f, 3f, 8.5f)
                poly(c, p, false, 3f, 12.5f, 12f, 17.5f, 21f, 12.5f)
                poly(c, p, false, 3f, 16.5f, 12f, 21.5f, 21f, 16.5f)
            }
            Ic.USER -> {
                c.drawCircle(12f, 8f, 4f, p)
                arc(c, p, 4.5f, 13f, 19.5f, 29f, 195f, 150f)
            }
            Ic.EYE_OFF -> {
                poly(c, p, false, 2.5f, 12f, 6f, 7f, 12f, 5f, 18f, 7f, 21.5f, 12f)
                poly(c, p, false, 2.5f, 12f, 6f, 17f, 12f, 19f, 18f, 17f, 21.5f, 12f)
                line(c, p, 4f, 4f, 20f, 20f)
            }
            Ic.MOUSE -> {
                rr(c, p, 6.5f, 3f, 17.5f, 21f, 5.5f)
                line(c, p, 12f, 3f, 12f, 10f); line(c, p, 6.5f, 10f, 17.5f, 10f)
            }
            Ic.ALERT -> {
                poly(c, p, true, 12f, 3.5f, 21.5f, 20f, 2.5f, 20f)
                line(c, p, 12f, 10f, 12f, 14.5f); dot(c, p, 12f, 17.3f, 1.1f)
            }
            Ic.SPEAKER -> {
                rr(c, p, 6f, 3f, 18f, 21f, 3f)
                c.drawCircle(12f, 14.5f, 3.4f, p)
                dot(c, p, 12f, 7.2f, 1.1f)
            }
        }
    }
}
