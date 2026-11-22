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

/**
 * ربط أدوات الإدخال بنقاط لمس على الشاشة الخارجية (على طريقة Panda Gamepad/Mouse):
 * - BTN: زر يد/مفتاح كيبورد/زر ماوس ← ضغطة في نقطة.
 * - STICK: عصا يد أو WASD أو الأسهم ← عصا افتراضية (سحب من مركز بنصف قطر).
 * - LOOK: حركة الماوس (بالتقاط المؤشر) ← سحب للنظر/التصويب.
 */
object Mapper {

    class Binding(var type: String, var fx: Float, var fy: Float, var radius: Float, var input: String)

    class Profile(var name: String, val items: MutableList<Binding> = ArrayList())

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
                        b.getDouble("r").toFloat(), b.getString("in")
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
                        .put("r", b.radius.toDouble()).put("in", b.input)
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

    // حالة النظر بالماوس
    private var lookX = 0f
    private var lookY = 0f
    private var lookActive = false
    private val lookIdle = Runnable { endLook() }

    fun reload() {
        releaseAll()
        profile = Mapper.active(ctx)
    }

    fun enabled() = Mapper.enabled(ctx)

    fun hasLook() = profile.items.any { it.type == "LOOK" }

    private fun idOf(b: Mapper.Binding) = TouchHub.VIRTUAL_BASE + profile.items.indexOf(b).coerceIn(0, 11)

    private fun px(b: Mapper.Binding) = b.fx * (sizeProvider().x - 1)
    private fun py(b: Mapper.Binding) = b.fy * (sizeProvider().y - 1)

    fun releaseAll() {
        val hub = hubProvider()
        if (hub != null) for (b in profile.items) hub.up(idOf(b))
        keysDown.clear(); trigDown.clear(); mouseButtons = 0
        handler.removeCallbacks(lookIdle)
        lookActive = false
    }

    // ---------- أزرار وكيبورد ----------

    fun handleKey(e: KeyEvent): Boolean {
        if (!enabled()) return false
        val hub = hubProvider() ?: return false
        val code = e.keyCode
        val key = "K:$code"
        var used = false
        val down = e.action == KeyEvent.ACTION_DOWN
        for (b in profile.items) {
            if (b.type == "BTN" && b.input == key) {
                used = true
                if (down && e.repeatCount == 0) hub.down(idOf(b), px(b), py(b))
                else if (!down) hub.up(idOf(b))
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

    private fun axis(e: MotionEvent, a: Int): Float {
        val dev = e.device
        val range = dev?.getMotionRange(a, e.source)
        val v = e.getAxisValue(a)
        val flat = range?.flat ?: 0.1f
        return if (abs(v) > maxOf(flat, 0.12f)) v else 0f
    }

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
            if (b.type != "STICK") continue
            when (b.input) {
                "S:LEFT" -> { setStick(hub, b, lx, ly); used = true }
                "S:RIGHT" -> { setStick(hub, b, rx, ry); used = true }
                "S:ARROWS" -> if (hx != 0f || hy != 0f || hub.isDown(idOf(b))) { setStick(hub, b, hx, hy); used = true }
            }
        }
        val l2 = maxOf(e.getAxisValue(MotionEvent.AXIS_LTRIGGER), e.getAxisValue(MotionEvent.AXIS_BRAKE))
        val r2 = maxOf(e.getAxisValue(MotionEvent.AXIS_RTRIGGER), e.getAxisValue(MotionEvent.AXIS_GAS))
        for ((name, v) in listOf("A:L2" to l2, "A:R2" to r2)) {
            val pressed = v > 0.5f
            val was = name in trigDown
            if (pressed == was) continue
            if (pressed) trigDown += name else trigDown -= name
            for (b in profile.items) if (b.type == "BTN" && b.input == name) {
                used = true
                if (pressed) hub.down(idOf(b), px(b), py(b)) else hub.up(idOf(b))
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

    // ---------- الماوس (مؤشر ملتقَط) ----------

    fun handleCaptured(e: MotionEvent): Boolean {
        if (!enabled()) return false
        val hub = hubProvider() ?: return false
        var used = false
        // الأزرار: نقارن حالة الأزرار بالسابقة فنتعامل مع أي نوع حدث
        val now = e.buttonState
        for ((mask, name) in listOf(
            MotionEvent.BUTTON_PRIMARY to "M:LEFT",
            MotionEvent.BUTTON_SECONDARY to "M:RIGHT",
            MotionEvent.BUTTON_TERTIARY to "M:MID"
        )) {
            val pressed = now and mask != 0
            val was = mouseButtons and mask != 0
            if (pressed == was) continue
            for (b in profile.items) if (b.type == "BTN" && b.input == name) {
                used = true
                if (pressed) hub.down(idOf(b), px(b), py(b)) else hub.up(idOf(b))
            }
        }
        mouseButtons = now

        val look = profile.items.firstOrNull { it.type == "LOOK" }
        if (look != null && (e.actionMasked == MotionEvent.ACTION_MOVE || e.actionMasked == MotionEvent.ACTION_HOVER_MOVE)) {
            val sens = 1.6f
            val dx = e.x * sens
            val dy = e.y * sens
            val id = idOf(look)
            val cx = px(look)
            val cy = py(look)
            val r = look.radius * sizeProvider().y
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
            used = true
        }
        return used
    }

    private fun endLook() {
        val hub = hubProvider() ?: return
        val look = profile.items.firstOrNull { it.type == "LOOK" } ?: return
        hub.up(idOf(look))
        lookActive = false
    }
}
