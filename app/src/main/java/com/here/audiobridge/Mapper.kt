package com.here.audiobridge

import android.content.Context
import android.graphics.Point
import android.os.Handler
import android.os.Looper
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max

/**
 * ربط أدوات الإدخال بنقاط لمس على الشاشة الخارجية (على طريقة Panda Gamepad/Mouse Pro):
 * - BTN (Key): زر يد/مفتاح/ماوس ← ضغطة في نقطة.
 * - STICK (Joystick): عصا يد أو WASD أو الأسهم ← عصا افتراضية.
 * - LOOK (Sight): حركة الماوس/الجيروسكوب ← سحب للنظر والتصويب.
 * - MULTI (Multiply): ضغطات متكررة بسرعة محددة طوال الضغط.
 * - SWIPE: سحب من نقطة إلى نقطة بمدة محددة.
 * - ORDER: سلسلة ضغطات متتابعة.
 * - MACRO: سكربت أوامر (click/multiclick/slide/hold/wait).
 */
object Mapper {

    class Binding(
        var type: String, var fx: Float, var fy: Float, var radius: Float, var input: String,
        var data: String = ""
    )

    class Profile(var name: String, val items: MutableList<Binding> = ArrayList())

    /** الأنواع التي تُشغَّل بزر/مفتاح/ماوس (ضغط وإفلات). */
    val PRESS_TYPES = setOf("BTN", "MULTI", "SWIPE", "ORDER", "MACRO")

    private const val PREFS = "audiobridge"

    fun enabled(ctx: Context) = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean("mapper_on", false)

    fun setEnabled(ctx: Context, v: Boolean) =
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean("mapper_on", v).apply()

    fun activeName(ctx: Context): String =
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("mapper_active", "الافتراضي") ?: "الافتراضي"

    fun setActive(ctx: Context, name: String) =
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString("mapper_active", name).apply()

    fun load(ctx: Context): MutableList<Profile> {
        val out = ArrayList<Profile>()
        try {
            val arr = JSONArray(ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("mapper_profiles", "[]"))
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                val p = Profile(o.getString("name"))
                val bs = o.getJSONArray("items")
                for (k in 0 until bs.length()) {
                    val b = bs.getJSONObject(k)
                    p.items += Binding(
                        b.getString("type"), b.getDouble("fx").toFloat(), b.getDouble("fy").toFloat(),
                        b.getDouble("r").toFloat(), b.getString("in"), b.optString("data", "")
                    )
                }
                out += p
            }
        } catch (_: Exception) {
        }
        if (out.isEmpty()) out += Profile("الافتراضي")
        return out
    }

    fun save(ctx: Context, list: List<Profile>) {
        val arr = JSONArray()
        for (p in list) {
            val bs = JSONArray()
            for (b in p.items) {
                bs.put(
                    JSONObject().put("type", b.type).put("fx", b.fx.toDouble()).put("fy", b.fy.toDouble())
                        .put("r", b.radius.toDouble()).put("in", b.input).put("data", b.data)
                )
            }
            arr.put(JSONObject().put("name", p.name).put("items", bs))
        }
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString("mapper_profiles", arr.toString()).apply()
    }

    fun active(ctx: Context): Profile {
        val all = load(ctx)
        val n = activeName(ctx)
        return all.firstOrNull { it.name == n } ?: all[0]
    }

    /** اسم مقروء للإدخال. */
    fun label(input: String): String = when {
        input.startsWith("K:") -> KeyEvent.keyCodeToString(input.substring(2).toIntOrNull() ?: 0).removePrefix("KEYCODE_")
        input == "A:L2" -> "زناد L2"
        input == "A:R2" -> "زناد R2"
        input == "M:LEFT" -> "ماوس يسار"
        input == "M:RIGHT" -> "ماوس يمين"
        input == "M:MID" -> "ماوس وسط"
        input == "M:LOOK" -> "حركة الماوس"
        input == "S:LEFT" -> "عصا يسار"
        input == "S:RIGHT" -> "عصا يمين"
        input == "S:WASD" -> "W A S D"
        input == "S:ARROWS" -> "الأسهم"
        else -> input
    }

    /** اسم قصير يُكتب داخل الدائرة (على طريقة Panda). */
    fun shortLabel(input: String): String {
        if (input.startsWith("K:")) {
            val n = KeyEvent.keyCodeToString(input.substring(2).toIntOrNull() ?: 0).removePrefix("KEYCODE_")
            return when (n) {
                "DPAD_UP" -> "↑"; "DPAD_DOWN" -> "↓"; "DPAD_LEFT" -> "←"; "DPAD_RIGHT" -> "→"
                "BUTTON_L1" -> "LB"; "BUTTON_R1" -> "RB"; "BUTTON_L2" -> "LT"; "BUTTON_R2" -> "RT"
                "BUTTON_THUMBL" -> "LS"; "BUTTON_THUMBR" -> "RS"
                "BUTTON_START" -> "START"; "BUTTON_SELECT" -> "SELECT"; "BUTTON_MODE" -> "MODE"
                "SHIFT_LEFT", "SHIFT_RIGHT" -> "SHIFT"
                "CTRL_LEFT" -> "CTRL_L"; "CTRL_RIGHT" -> "CTRL_R"
                "ALT_LEFT" -> "ALT_L"; "ALT_RIGHT" -> "ALT_R"
                "GRAVE" -> "~"
                else -> n.removePrefix("BUTTON_")
            }
        }
        return when (input) {
            "A:L2" -> "LT"; "A:R2" -> "RT"
            "M:LEFT" -> "MOUSE1"; "M:RIGHT" -> "MOUSE2"; "M:MID" -> "MOUSE3"
            else -> label(input)
        }
    }

    fun typeLabel(type: String) = when (type) {
        "BTN" -> "زر"; "STICK" -> "عصا"; "LOOK" -> "تصويب"
        "MULTI" -> "تكرار"; "SWIPE" -> "سحب"; "ORDER" -> "ترتيب"; "MACRO" -> "ماكرو"
        else -> type
    }
}

/** إعدادات الربط الأساسية (تُحفظ في التفضيلات). */
object MapperSettings {
    private fun sp(c: Context) = c.getSharedPreferences("audiobridge", Context.MODE_PRIVATE)

    fun int(c: Context, k: String, d: Int) = sp(c).getInt(k, d)
    fun setInt(c: Context, k: String, v: Int) = sp(c).edit().putInt(k, v).apply()
    fun bool(c: Context, k: String, d: Boolean) = sp(c).getBoolean(k, d)
    fun setBool(c: Context, k: String, v: Boolean) = sp(c).edit().putBoolean(k, v).apply()

    // مفاتيح: pov_x, pov_y (1..100)، invert_x/y، gyro، gyro_hold، gyro_key، cross_on، cross_type (0..4)،
    // cross_color (0..4)، cross_size (12..120 dp)، hide_key (F9)، ib_time/ib_battery/ib_net/ib_layout،
    // debug_fb، ov_show، ov_alpha (10..100)

    val CROSS_COLORS = intArrayOf(0xFFFFFFFF.toInt(), 0xFFEF4444.toInt(), 0xFFFBBF24.toInt(), 0xFF38BDF8.toInt(), 0xFF8B5CF6.toInt())

    fun povSens(level: Int) = 0.4f + level.coerceIn(1, 100) * 0.024f
}

/** معايرة محاور اليد: إزاحة المركز ومقياس المدى لكل محور + منطقة ميتة. */
object Calib {
    private val map = HashMap<Int, Pair<Float, Float>>()

    @Volatile
    var dead = 0.12f

    fun load(ctx: Context) {
        map.clear()
        val sp = ctx.getSharedPreferences("audiobridge", Context.MODE_PRIVATE)
        try {
            val o = JSONObject(sp.getString("calibration", "{}")!!)
            for (k in o.keys()) {
                val a = o.getJSONArray(k)
                map[k.toInt()] = Pair(a.getDouble(0).toFloat(), a.getDouble(1).toFloat())
            }
        } catch (_: Exception) {
        }
        dead = sp.getFloat("cal_dead", 0.12f)
    }

    fun save(ctx: Context, axis: Int, offset: Float, scale: Float) {
        map[axis] = Pair(offset, scale.coerceIn(0.3f, 1.5f))
        val o = JSONObject()
        for ((k, v) in map) o.put(k.toString(), JSONArray().put(v.first.toDouble()).put(v.second.toDouble()))
        ctx.getSharedPreferences("audiobridge", Context.MODE_PRIVATE).edit().putString("calibration", o.toString()).apply()
    }

    fun setDead(ctx: Context, v: Float) {
        dead = v
        ctx.getSharedPreferences("audiobridge", Context.MODE_PRIVATE).edit().putFloat("cal_dead", v).apply()
    }

    fun reset(ctx: Context) {
        map.clear()
        ctx.getSharedPreferences("audiobridge", Context.MODE_PRIVATE).edit().remove("calibration").apply()
    }

    fun apply(axis: Int, raw: Float): Float {
        val c = map[axis]
        val v = if (c == null) raw else ((raw - c.first) / c.second).coerceIn(-1f, 1f)
        return if (abs(v) > dead) v else 0f
    }
}

/** ينفّذ الحركات المركّبة (سحب، ترتيب، سكربت) على خيط مستقل عبر TouchHub. */
class ScriptRunner(private val hubProvider: () -> TouchHub?, private val size: () -> Point) {

    @Volatile
    private var thread: Thread? = null

    fun running() = thread?.isAlive == true

    fun stop() {
        thread?.interrupt()
        thread = null
    }

    private fun start(block: (TouchHub) -> Unit) {
        if (running()) return
        val hub = hubProvider() ?: return
        thread = Thread {
            try {
                block(hub)
            } catch (_: InterruptedException) {
            } catch (_: Throwable) {
            }
        }.also { it.start() }
    }

    private fun tap(hub: TouchHub, id: Int, x: Float, y: Float, holdMs: Long = 45) {
        hub.down(id, x, y)
        Thread.sleep(holdMs)
        hub.up(id)
    }

    private fun swipe(hub: TouchHub, id: Int, x1: Float, y1: Float, x2: Float, y2: Float, ms: Long) {
        val steps = max(4L, ms / 16)
        hub.down(id, x1, y1)
        try {
            for (i in 1..steps) {
                hub.move(id, x1 + (x2 - x1) * i / steps, y1 + (y2 - y1) * i / steps)
                Thread.sleep(ms / steps)
            }
        } finally {
            hub.up(id)
        }
    }

    fun runSwipe(id: Int, x1: Float, y1: Float, x2: Float, y2: Float, ms: Long) =
        start { swipe(it, id, x1, y1, x2, y2, ms) }

    fun runOrder(id: Int, pts: List<Pair<Float, Float>>, intervalMs: Long) = start { hub ->
        for (p in pts) {
            tap(hub, id, p.first, p.second)
            Thread.sleep(intervalMs)
        }
    }

    /** سكربت: سطر لكل أمر. إحداثيات ≤ 1 تُعدّ نسبة من الشاشة وإلا بكسلات. */
    fun runScript(id: Int, text: String) = start { hub ->
        val s = size()
        fun px(v: Float) = if (v <= 1f) v * (s.x - 1) else v
        fun py(v: Float) = if (v <= 1f) v * (s.y - 1) else v
        for (raw in text.lines()) {
            val line = raw.substringBefore('#').trim()
            if (line.isEmpty()) continue
            val t = line.split(Regex("[\\s,]+"))
            val n = t.drop(1).mapNotNull { it.toFloatOrNull() }
            when (t[0].lowercase()) {
                "click" -> if (n.size >= 2) tap(hub, id, px(n[0]), py(n[1]), (n.getOrNull(2) ?: 45f).toLong())
                "hold" -> if (n.size >= 3) tap(hub, id, px(n[0]), py(n[1]), n[2].toLong())
                "multiclick" -> if (n.size >= 3) repeat(n[2].toInt().coerceIn(1, 200)) {
                    tap(hub, id, px(n[0]), py(n[1]))
                    Thread.sleep((n.getOrNull(3) ?: 60f).toLong())
                }
                "slide", "swipe" -> if (n.size >= 4) swipe(hub, id, px(n[0]), py(n[1]), px(n[2]), py(n[3]), (n.getOrNull(4) ?: 300f).toLong())
                "wait", "sleep" -> if (n.isNotEmpty()) Thread.sleep(n[0].toLong())
            }
        }
    }
}

class InputMapper(
    private val ctx: Context,
    private val hubProvider: () -> TouchHub?,
    private val sizeProvider: () -> Point
) {
    private val handler = Handler(Looper.getMainLooper())
    private var profile: Mapper.Profile = Mapper.active(ctx)
    private val keysDown = HashSet<Int>()
    private var mouseButtons = 0
    private val trigDown = HashSet<String>()
    private val scripts = ScriptRunner(hubProvider, sizeProvider)
    private val multi = HashMap<Mapper.Binding, Runnable>()
    private var gyroKeyDown = false

    // حالة النظر
    private var lookX = 0f
    private var lookY = 0f
    private var lookActive = false
    private val lookIdle = Runnable { endLook() }

    fun reload() {
        releaseAll()
        profile = Mapper.active(ctx)
        Calib.load(ctx)
    }

    fun enabled() = Mapper.enabled(ctx)

    fun hasLook() = profile.items.any { it.type == "LOOK" }

    val bindings: List<Mapper.Binding> get() = profile.items

    private fun idOf(b: Mapper.Binding) = TouchHub.VIRTUAL_BASE + profile.items.indexOf(b).coerceIn(0, 11)

    private fun px(b: Mapper.Binding) = b.fx * (sizeProvider().x - 1)
    private fun py(b: Mapper.Binding) = b.fy * (sizeProvider().y - 1)

    fun releaseAll() {
        scripts.stop()
        val hub = hubProvider()
        for (r in multi.values) handler.removeCallbacks(r)
        multi.clear()
        if (hub != null) for (b in profile.items) hub.up(idOf(b))
        keysDown.clear(); trigDown.clear(); mouseButtons = 0
        handler.removeCallbacks(lookIdle)
        lookActive = false
    }

    // ---------- تنفيذ أنواع الضغط ----------

    private fun press(hub: TouchHub, b: Mapper.Binding) {
        val s = sizeProvider()
        when (b.type) {
            "BTN" -> hub.down(idOf(b), px(b), py(b))
            "MULTI" -> startMulti(hub, b)
            "SWIPE" -> {
                val p = b.data.split(",")
                val ex = p.getOrNull(0)?.toFloatOrNull() ?: b.fx
                val ey = p.getOrNull(1)?.toFloatOrNull() ?: b.fy
                val ms = p.getOrNull(2)?.toLongOrNull() ?: 300L
                scripts.runSwipe(idOf(b), px(b), py(b), ex * (s.x - 1), ey * (s.y - 1), ms)
            }
            "ORDER" -> {
                val parts = b.data.split(";")
                val interval = parts.getOrNull(0)?.toLongOrNull() ?: 120L
                val pts = ArrayList<Pair<Float, Float>>()
                pts += Pair(px(b), py(b))
                for (q in parts.drop(1)) {
                    val c = q.split(",")
                    val x = c.getOrNull(0)?.toFloatOrNull()
                    val y = c.getOrNull(1)?.toFloatOrNull()
                    if (x != null && y != null) pts += Pair(x * (s.x - 1), y * (s.y - 1))
                }
                scripts.runOrder(idOf(b), pts, interval)
            }
            "MACRO" -> scripts.runScript(idOf(b), b.data)
        }
    }

    private fun release(hub: TouchHub, b: Mapper.Binding) {
        when (b.type) {
            "BTN" -> hub.up(idOf(b))
            "MULTI" -> stopMulti(hub, b)
        }
    }

    private fun startMulti(hub: TouchHub, b: Mapper.Binding) {
        if (multi.containsKey(b)) return
        val rate = (b.data.toIntOrNull() ?: 10).coerceIn(1, 40)
        val half = max(15L, 500L / rate)
        val id = idOf(b)
        val r = object : Runnable {
            var down = false
            override fun run() {
                if (down) hub.up(id) else hub.down(id, px(b), py(b))
                down = !down
                handler.postDelayed(this, half)
            }
        }
        multi[b] = r
        handler.post(r)
    }

    private fun stopMulti(hub: TouchHub, b: Mapper.Binding) {
        multi.remove(b)?.let { handler.removeCallbacks(it) }
        hub.up(idOf(b))
    }

    // ---------- أزرار وكيبورد ----------

    fun handleKey(e: KeyEvent): Boolean {
        if (!enabled()) return false
        val hub = hubProvider() ?: return false
        val code = e.keyCode
        val key = "K:$code"
        var used = false
        val down = e.action == KeyEvent.ACTION_DOWN
        if (code == MapperSettings.int(ctx, "gyro_key", 0)) gyroKeyDown = down
        for (b in profile.items) {
            if (b.type in Mapper.PRESS_TYPES && b.input == key) {
                used = true
                if (down && e.repeatCount == 0) press(hub, b) else if (!down) release(hub, b)
            }
        }
        val dir = when (code) {
            KeyEvent.KEYCODE_W, KeyEvent.KEYCODE_A, KeyEvent.KEYCODE_S, KeyEvent.KEYCODE_D -> "S:WASD"
            KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN,
            KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT -> "S:ARROWS"
            else -> null
        }
        if (dir != null && profile.items.any { it.type == "STICK" && it.input == dir }) {
            used = true
            if (down) keysDown += code else keysDown -= code
            val (vx, vy) = if (dir == "S:WASD") vec(KeyEvent.KEYCODE_D, KeyEvent.KEYCODE_A, KeyEvent.KEYCODE_S, KeyEvent.KEYCODE_W)
            else vec(KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_DPAD_UP)
            for (b in profile.items) if (b.type == "STICK" && b.input == dir) setStick(hub, b, vx, vy)
        }
        return used
    }

    private fun vec(right: Int, left: Int, down: Int, up: Int): Pair<Float, Float> {
        val x = (if (right in keysDown) 1f else 0f) - (if (left in keysDown) 1f else 0f)
        val y = (if (down in keysDown) 1f else 0f) - (if (up in keysDown) 1f else 0f)
        val m = hypot(x, y)
        return if (m > 1f) Pair(x / m, y / m) else Pair(x, y)
    }

    // ---------- عصا اليد والأزنِدة ----------

    private fun axis(e: MotionEvent, a: Int) = Calib.apply(a, e.getAxisValue(a))

    fun handleMotion(e: MotionEvent): Boolean {
        if (!enabled()) return false
        if (e.source and InputDevice.SOURCE_JOYSTICK != InputDevice.SOURCE_JOYSTICK || e.action != MotionEvent.ACTION_MOVE) return false
        val hub = hubProvider() ?: return false
        var used = false
        val lx = axis(e, MotionEvent.AXIS_X)
        val ly = axis(e, MotionEvent.AXIS_Y)
        var rx = axis(e, MotionEvent.AXIS_Z)
        var ry = axis(e, MotionEvent.AXIS_RZ)
        if (rx == 0f && ry == 0f) {
            rx = axis(e, MotionEvent.AXIS_RX); ry = axis(e, MotionEvent.AXIS_RY)
        }
        val hx = e.getAxisValue(MotionEvent.AXIS_HAT_X)
        val hy = e.getAxisValue(MotionEvent.AXIS_HAT_Y)
        for (b in profile.items) {
            when (b.type) {
                "STICK" -> when (b.input) {
                    "S:LEFT" -> { setStick(hub, b, lx, ly); used = true }
                    "S:RIGHT" -> { setStick(hub, b, rx, ry); used = true }
                    "S:ARROWS" -> if (hx != 0f || hy != 0f || hub.isDown(idOf(b))) { setStick(hub, b, hx, hy); used = true }
                }
                "LOOK" -> if (b.input == "S:RIGHT") {
                    // نظر بالعصا اليمنى: سرعة حسب حساسية POV
                    if (rx != 0f || ry != 0f) {
                        look(hub, b, rx * 14f * MapperSettings.povSens(MapperSettings.int(ctx, "pov_x", 50)),
                            ry * 14f * MapperSettings.povSens(MapperSettings.int(ctx, "pov_y", 50)), false)
                        used = true
                    }
                }
            }
        }
        val l2 = maxOf(e.getAxisValue(MotionEvent.AXIS_LTRIGGER), e.getAxisValue(MotionEvent.AXIS_BRAKE))
        val r2 = maxOf(e.getAxisValue(MotionEvent.AXIS_RTRIGGER), e.getAxisValue(MotionEvent.AXIS_GAS))
        for ((name, v) in listOf("A:L2" to l2, "A:R2" to r2)) {
            val pressed = v > 0.5f
            val was = name in trigDown
            if (pressed == was) continue
            if (pressed) trigDown += name else trigDown -= name
            for (b in profile.items) if (b.type in Mapper.PRESS_TYPES && b.input == name) {
                used = true
                if (pressed) press(hub, b) else release(hub, b)
            }
        }
        return used
    }

    private fun setStick(hub: TouchHub, b: Mapper.Binding, vx: Float, vy: Float) {
        val id = idOf(b)
        val m = hypot(vx, vy)
        if (m < 0.2f) {
            if (hub.isDown(id)) hub.up(id)
            return
        }
        val s = if (m > 1f) 1f / m else 1f
        val r = b.radius * sizeProvider().y
        val cx = px(b)
        val cy = py(b)
        val x = cx + vx * s * r
        val y = cy + vy * s * r
        if (!hub.isDown(id)) hub.down(id, cx, cy)
        hub.move(id, x, y)
    }

    // ---------- النظر: ماوس ملتقَط / عصا يمنى / جيروسكوب ----------

    fun handleCaptured(e: MotionEvent): Boolean {
        if (!enabled()) return false
        val hub = hubProvider() ?: return false
        var used = false
        val now = e.buttonState
        for ((mask, name) in listOf(
            MotionEvent.BUTTON_PRIMARY to "M:LEFT",
            MotionEvent.BUTTON_SECONDARY to "M:RIGHT",
            MotionEvent.BUTTON_TERTIARY to "M:MID"
        )) {
            val pressed = now and mask != 0
            val was = mouseButtons and mask != 0
            if (pressed == was) continue
            for (b in profile.items) if (b.type in Mapper.PRESS_TYPES && b.input == name) {
                used = true
                if (pressed) press(hub, b) else release(hub, b)
            }
        }
        mouseButtons = now

        val lk = profile.items.firstOrNull { it.type == "LOOK" }
        if (lk != null && (e.actionMasked == MotionEvent.ACTION_MOVE || e.actionMasked == MotionEvent.ACTION_HOVER_MOVE)) {
            look(hub, lk, e.x, e.y, true)
            used = true
        }
        return used
    }

    /** يحرّك نقطة النظر بمقدار (dx,dy) بكسل؛ idle=true يرفعها بعد توقف قصير. */
    private fun look(hub: TouchHub, lk: Mapper.Binding, dxRaw: Float, dyRaw: Float, scale: Boolean) {
        val sx = if (scale) MapperSettings.povSens(MapperSettings.int(ctx, "pov_x", 50)) else 1f
        val sy = if (scale) MapperSettings.povSens(MapperSettings.int(ctx, "pov_y", 50)) else 1f
        val dx = dxRaw * sx * (if (MapperSettings.bool(ctx, "invert_x", false)) -1f else 1f)
        val dy = dyRaw * sy * (if (MapperSettings.bool(ctx, "invert_y", false)) -1f else 1f)
        val id = idOf(lk)
        val cx = px(lk)
        val cy = py(lk)
        val r = lk.radius * sizeProvider().y
        if (!lookActive || !hub.isDown(id)) {
            lookX = cx; lookY = cy
            hub.down(id, cx, cy)
            lookActive = true
        }
        lookX += dx
        lookY += dy
        if (hypot(lookX - cx, lookY - cy) > r) {
            // وصلنا حافة المنطقة: نرفع ونعيد الوضع للمركز لنتابع السحب بلا نهاية
            hub.up(id)
            lookX = cx; lookY = cy
            hub.down(id, cx, cy)
        }
        hub.move(id, lookX, lookY)
        handler.removeCallbacks(lookIdle)
        handler.postDelayed(lookIdle, 140)
    }

    /** معدّلات الجيروسكوب (راد/ث) محوّلة لاتجاه الشاشة: gx أفقي، gy عمودي. */
    fun handleGyro(gx: Float, gy: Float) {
        if (!enabled() || !MapperSettings.bool(ctx, "gyro", false)) return
        if (MapperSettings.bool(ctx, "gyro_hold", false) && MapperSettings.int(ctx, "gyro_key", 0) != 0 && !gyroKeyDown) return
        val hub = hubProvider() ?: return
        val lk = profile.items.firstOrNull { it.type == "LOOK" } ?: return
        if (abs(gx) < 0.02f && abs(gy) < 0.02f) return
        look(hub, lk, gx * 55f, gy * 55f, true)
    }

    private fun endLook() {
        val hub = hubProvider() ?: return
        val lk = profile.items.firstOrNull { it.type == "LOOK" } ?: return
        hub.up(idOf(lk))
        lookActive = false
    }
}
