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
import android.view.Surface
import android.view.View
import android.view.WindowManager
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** طبقة تعرض خريطة الأزرار فوق سطح اللمس (لا تلتقط اللمس). F9 (قابل للتغيير) يخفيها. */
class KeymapOverlay(ctx: Context, private val mapper: InputMapper) : View(ctx) {
    private val painter = KeymapPainter(resources.displayMetrics.density)
    private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 3f * resources.displayMetrics.density
        color = 0xFFFF7A1A.toInt()
    }
    private val area = RectF()
    private val fb = ArrayList<FloatArray>() // x, y, وقت البدء

    @Volatile
    var hidden = false
        set(v) { field = v; postInvalidate() }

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
}

/** نص شريط المعلومات (وقت/بطارية/شبكة/اسم الملف) حسب الإعدادات. */
object InfoBar {
    fun text(ctx: Context): String {
        val parts = ArrayList<String>()
        if (MapperSettings.bool(ctx, "ib_profile", true)) parts += "🎮 " + Mapper.activeName(ctx) + if (Mapper.enabled(ctx)) "" else " (متوقف)"
        if (MapperSettings.bool(ctx, "ib_time", true)) parts += "🕒 " + SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date())
        if (MapperSettings.bool(ctx, "ib_battery", true)) {
            val i = ctx.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            val lvl = i?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
            val sc = i?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
            val ch = (i?.getIntExtra(BatteryManager.EXTRA_STATUS, 0) ?: 0).let {
                it == BatteryManager.BATTERY_STATUS_CHARGING || it == BatteryManager.BATTERY_STATUS_FULL
            }
            if (lvl >= 0) parts += "🔋 ${lvl * 100 / sc}%" + if (ch) "⚡" else ""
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
            parts += "📶 $net"
        }
        return parts.joinToString("   ")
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
