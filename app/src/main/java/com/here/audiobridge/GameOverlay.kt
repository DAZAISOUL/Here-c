package com.here.audiobridge

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.BatteryManager
import android.os.SystemClock
import android.view.MotionEvent
import android.view.Surface
import android.view.View
import android.view.WindowManager
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * طبقة تعرض خريطة الأزرار فوق سطح اللمس. في الوضع العادي لا تلتقط اللمس (F9 يخفيها).
 * في وضع التعديل تلتقطه: سحب لتحريك العنصر، مقبض لتغيير الحجم، ⊗ للحذف، ولمسة لإعادة الربط/الوضع.
 */
class KeymapOverlay(ctx: Context, private val mapper: InputMapper) : View(ctx) {
    private val painter = KeymapPainter(resources.displayMetrics.density)
    private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 3f * resources.displayMetrics.density
        color = PandaUi.ORANGE
    }
    private val dim = Paint().apply { color = 0x55000000 }
    private val area = RectF()
    private val fb = ArrayList<FloatArray>() // x, y, وقت البدء

    @Volatile
    var hidden = false
        set(v) { field = v; postInvalidate() }

    // ---- وضع التعديل ----
    var editing = false
        set(v) { field = v; armed = null; dragging = null; resizing = null; postInvalidate() }
    var armed: String? = null
    var onPlace: ((String, Float, Float) -> Unit)? = null
    var onTapItem: ((Mapper.Binding) -> Unit)? = null
    var onEdited: (() -> Unit)? = null
    private var dragging: Mapper.Binding? = null
    private var resizing: Mapper.Binding? = null
    private var moved = false
    private var offX = 0f
    private var offY = 0f

    init {
        isClickable = false
        isFocusable = false
    }

    fun feedback(x: Float, y: Float) {
        if (!MapperSettings.bool(context, "debug_fb", false)) return
        fb.add(floatArrayOf(x, y, SystemClock.uptimeMillis().toFloat()))
        if (fb.size > 30) fb.removeAt(0)
        postInvalidate()
    }

    override fun onDraw(c: Canvas) {
        area.set(0f, 0f, width.toFloat(), height.toFloat())
        if (editing) {
            c.drawRect(area, dim)
            painter.draw(c, area, mapper.items(), 1f, editing = true)
            return
        }
        if (!hidden && Mapper.enabled(context) && MapperSettings.bool(context, "ov_show", true)) {
            painter.draw(c, area, mapper.bindings, MapperSettings.int(context, "ov_alpha", 55) / 100f)
        }
        if (fb.isNotEmpty()) {
            val now = SystemClock.uptimeMillis()
            val it = fb.iterator()
            while (it.hasNext()) {
                val f = it.next()
                val age = now - f[2]
                if (age > 450f) { it.remove(); continue }
                ring.alpha = (255 * (1f - age / 450f)).toInt()
                c.drawCircle(f[0], f[1], painter.dp(10f) + age / 450f * painter.dp(26f), ring)
            }
            if (fb.isNotEmpty()) postInvalidateDelayed(16)
        }
    }

    private fun near(x: Float, y: Float, p: Pair<Float, Float>, r: Float) = Math.hypot((x - p.first).toDouble(), (y - p.second).toDouble()) <= r

    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (!editing) return false
        area.set(0f, 0f, width.toFloat(), height.toFloat())
        val items = mapper.items()
        val d = resources.displayMetrics.density
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                moved = false
                dragging = null
                resizing = null
                if (armed != null) return true
                for (b in items.reversed()) if (near(e.x, e.y, painter.badge(b, area), 18 * d)) {
                    items.remove(b); onEdited?.invoke(); invalidate(); return true
                }
                for (b in items.reversed()) if (near(e.x, e.y, painter.handle(b, area), 18 * d)) { resizing = b; return true }
                dragging = items.reversed().firstOrNull {
                    Math.hypot((e.x - painter.cx(it, area)).toDouble(), (e.y - painter.cy(it, area)).toDouble()) <= painter.rad(it, area)
                }
                dragging?.let { offX = e.x - painter.cx(it, area); offY = e.y - painter.cy(it, area) }
            }
            MotionEvent.ACTION_MOVE -> {
                resizing?.let {
                    val r = Math.hypot((e.x - painter.cx(it, area)).toDouble(), (e.y - painter.cy(it, area)).toDouble()).toFloat() / 1.02f
                    it.radius = (r / area.height()).coerceIn(0.03f, 0.45f)
                    invalidate()
                    return true
                }
                dragging?.let {
                    if (Math.hypot((e.x - offX - painter.cx(it, area)).toDouble(), (e.y - offY - painter.cy(it, area)).toDouble()) > 6 * d) moved = true
                    if (moved) {
                        it.fx = ((e.x - offX) / area.width()).coerceIn(0f, 1f)
                        it.fy = ((e.y - offY) / area.height()).coerceIn(0f, 1f)
                        invalidate()
                    }
                }
            }
            MotionEvent.ACTION_UP -> {
                val rs = resizing
                val dr = dragging
                resizing = null
                dragging = null
                val a = armed
                if (rs != null) onEdited?.invoke()
                else if (dr != null) { if (moved) onEdited?.invoke() else onTapItem?.invoke(dr) }
                else if (a != null) {
                    armed = null
                    onPlace?.invoke(a, (e.x / area.width()).coerceIn(0f, 1f), (e.y / area.height()).coerceIn(0f, 1f))
                }
            }
            MotionEvent.ACTION_CANCEL -> { resizing = null; dragging = null }
        }
        return true
    }
}

/** شريط المعلومات: أيقونة + قيمة لكل عنصر مفعّل (ملف الربط، الوقت، البطارية، الشبكة). */
class InfoBarView(private val ctx: Context) : android.widget.LinearLayout(ctx) {
    init {
        orientation = HORIZONTAL
        gravity = android.view.Gravity.CENTER_VERTICAL
        background = Ui.rounded(0xB3000000.toInt(), 14f * ctx.resources.displayMetrics.density)
        val d = ctx.resources.displayMetrics.density
        setPadding((10 * d).toInt(), (5 * d).toInt(), (10 * d).toInt(), (5 * d).toInt())
        visibility = GONE
    }

    private fun item(ic: Ic, text: String) {
        val d = ctx.resources.displayMetrics.density
        if (childCount > 0) addView(View(ctx).apply { setBackgroundColor(0x44FFFFFF) },
            LayoutParams((1 * d).toInt().coerceAtLeast(1), (14 * d).toInt()).apply { setMargins((9 * d).toInt(), 0, (9 * d).toInt(), 0) })
        addView(android.widget.ImageView(ctx).apply { setImageDrawable(Icons.drawable(ctx, ic, 0xFFFFFFFF.toInt(), 14)) },
            LayoutParams((14 * d).toInt(), (14 * d).toInt()).apply { marginEnd = (5 * d).toInt() })
        addView(android.widget.TextView(ctx).apply {
            this.text = text
            textSize = 11.5f
            setTextColor(0xFFFFFFFF.toInt())
        })
    }

    fun refresh() {
        removeAllViews()
        if (MapperSettings.bool(ctx, "ib_profile", true)) item(Ic.GAMEPAD, Mapper.activeName(ctx) + if (Mapper.enabled(ctx)) "" else " (متوقف)")
        if (MapperSettings.bool(ctx, "ib_time", true)) item(Ic.CLOCK, SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date()))
        if (MapperSettings.bool(ctx, "ib_battery", true)) {
            val i = ctx.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            val lvl = i?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
            val sc = i?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
            val ch = (i?.getIntExtra(BatteryManager.EXTRA_STATUS, 0) ?: 0).let {
                it == BatteryManager.BATTERY_STATUS_CHARGING || it == BatteryManager.BATTERY_STATUS_FULL
            }
            if (lvl >= 0) item(Ic.BATTERY, "${lvl * 100 / sc}%" + if (ch) " شحن" else "")
        }
        if (MapperSettings.bool(ctx, "ib_net", false)) {
            val net = try {
                val cm = ctx.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
                val caps = cm.getNetworkCapabilities(cm.activeNetwork)
                when {
                    caps == null -> "بلا شبكة"
                    caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "Wi-Fi"
                    caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "بيانات"
                    else -> "متصل"
                }
            } catch (_: Throwable) {
                "؟"
            }
            item(Ic.WIFI, net)
        }
        visibility = if (childCount == 0) GONE else VISIBLE
    }
}

/** يقرأ الجيروسكوب ويحوّله لمعدّلات أفقية/عمودية بحسب اتجاه الشاشة. */
class GyroFeed(private val ctx: Context, private val onRate: (Float, Float) -> Unit) : SensorEventListener {
    private val sm = ctx.getSystemService(Context.SENSOR_SERVICE) as SensorManager
    private var on = false

    fun start() {
        if (on) return
        val s = sm.getDefaultSensor(Sensor.TYPE_GYROSCOPE) ?: return
        sm.registerListener(this, s, SensorManager.SENSOR_DELAY_GAME)
        on = true
    }

    fun stop() {
        if (!on) return
        sm.unregisterListener(this)
        on = false
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}

    override fun onSensorChanged(e: SensorEvent) {
        @Suppress("DEPRECATION")
        val rot = (ctx.getSystemService(Context.WINDOW_SERVICE) as WindowManager).defaultDisplay.rotation
        val sign = if (rot == Surface.ROTATION_270) -1f else 1f
        // أفقي الشاشة (landscape): الدوران حول محور الجهاز X ↔ أفقي، Y ↔ عمودي (تقريبي؛ يمكن عكسه من الإعدادات)
        onRate(-e.values[0] * sign, -e.values[1] * sign)
    }
}
