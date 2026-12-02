package com.here.audiobridge

import android.app.Activity
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.os.Bundle
import android.view.Gravity
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import kotlin.math.abs
import kotlin.math.max

/** معايرة اليد على طريقة Panda: Analog (مركز ومدى العصي) / Key (اختبار الأزرار) / Final Test. */
class CalibrationActivity : Activity() {

    private val AXES = intArrayOf(
        MotionEvent.AXIS_X, MotionEvent.AXIS_Y, MotionEvent.AXIS_Z,
        MotionEvent.AXIS_RZ, MotionEvent.AXIS_RX, MotionEvent.AXIS_RY
    )

    private var tab = 0
    private var stage = 0 // 0 مركز، 1 عصا يسرى، 2 عصا يمنى، 3 تم
    private val rawNow = FloatArray(6)
    private val sum = FloatArray(6)
    private var count = 0
    private val mn = FloatArray(6) { 1f }
    private val mx = FloatArray(6) { -1f }
    private val centre = FloatArray(6)
    private val pressed = LinkedHashSet<Int>()
    private var trig = floatArrayOf(0f, 0f)

    private lateinit var pad: PadView
    private lateinit var info: TextView
    private lateinit var tabs: LinearLayout
    private lateinit var nextBtn: TextView
    private lateinit var skipBtn: TextView

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Calib.load(this)
        window.statusBarColor = PandaUi.ORANGE
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(PandaUi.BG)
        }
        root.addView(TextView(this).apply {
            text = "معايرة اليد"
            textSize = 18f
            setTextColor(Color.WHITE)
            typeface = Typeface.DEFAULT_BOLD
            setBackgroundColor(PandaUi.ORANGE)
            setPadding(dp(18), dp(16), dp(18), dp(14))
        })
        tabs = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(dp(10), dp(10), dp(10), dp(4)) }
        root.addView(tabs)
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = PandaUi.rounded(Color.WHITE, dp(18))
            setPadding(dp(14), dp(12), dp(14), dp(12))
        }
        pad = PadView(this)
        card.addView(pad, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        info = TextView(this).apply { textSize = 14f; setTextColor(PandaUi.INK); gravity = Gravity.CENTER; setPadding(0, dp(8), 0, dp(4)) }
        card.addView(info)
        root.addView(card, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f).apply { setMargins(dp(12), dp(6), dp(12), dp(6)) })

        val bottom = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.END; setPadding(dp(12), 0, dp(12), dp(12)) }
        bottom.addView(PandaUi.ghost(this, "إعادة ضبط") {
            Calib.reset(this); Calib.load(this); stage = 0; resetSamples(); Toast.makeText(this, "أُعيدت المعايرة الافتراضية", Toast.LENGTH_SHORT).show(); refresh()
        })
        skipBtn = PandaUi.ghost(this, "SKIP") { advance(skip = true) }
        bottom.addView(skipBtn)
        nextBtn = PandaUi.primary(this, "التالي") { advance(skip = false) }
        bottom.addView(nextBtn)
        root.addView(bottom)
        setContentView(root)
        refresh()
    }

    private fun resetSamples() {
        sum.fill(0f); count = 0
        mn.fill(1f); mx.fill(-1f)
    }

    private fun refresh() {
        tabs.removeAllViews()
        listOf("Analog", "Key", "Final Test").forEachIndexed { i, n ->
            tabs.addView(PandaUi.chip(this, n, i == tab) { tab = i; refresh() },
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginEnd = dp(8) })
        }
        info.text = when (tab) {
            0 -> when (stage) {
                0 -> "اترك العصيّ في المنتصف وحرّكها قليلاً ثم أفلتها، ثم اضغط «التالي»"
                1 -> "دوّر العصا اليسرى دورة كاملة حول الحافة ببطء، ثم «التالي»"
                2 -> "دوّر العصا اليمنى دورة كاملة حول الحافة ببطء، ثم «حفظ»"
                else -> "تمت المعايرة وحُفظت. جرّب تبويب Final Test"
            }
            1 -> "اضغط أي زر في اليد لاختباره (الأزرار والأزنِدة والاتجاهات)"
            else -> "اختبار نهائي: حرّك العصيّ وشاهد النتيجة بعد المعايرة. المنطقة الميتة ${(Calib.dead * 100).toInt()}%"
        }
        nextBtn.text = when {
            tab == 0 && stage == 2 -> "حفظ"
            tab == 0 && stage >= 3 -> "تكرار"
            tab == 2 -> "إنهاء"
            else -> "التالي"
        }
        skipBtn.visibility = if (tab == 0 && stage < 3) View.VISIBLE else View.GONE
        pad.invalidate()
    }

    private fun advance(skip: Boolean) {
        if (tab == 1) { tab = 2; refresh(); return }
        if (tab == 2) { finish(); return }
        when (stage) {
            0 -> {
                if (!skip && count > 0) for (i in 0 until 6) centre[i] = sum[i] / count
                if (skip || count == 0) centre.fill(0f)
                resetSamples(); stage = 1
            }
            1 -> { if (!skip) saveRange(intArrayOf(0, 1)); resetSamples(); stage = 2 }
            2 -> { if (!skip) saveRange(intArrayOf(2, 3, 4, 5)); resetSamples(); stage = 3; tab = 2 }
            else -> { stage = 0; resetSamples() }
        }
        refresh()
    }

    private fun saveRange(idx: IntArray) {
        for (i in idx) {
            val reach = max(mx[i] - centre[i], centre[i] - mn[i])
            if (reach > 0.3f) Calib.save(this, AXES[i], centre[i], reach)
        }
        Calib.load(this)
    }

    override fun dispatchGenericMotionEvent(e: MotionEvent): Boolean {
        if (e.source and InputDevice.SOURCE_JOYSTICK == InputDevice.SOURCE_JOYSTICK && e.action == MotionEvent.ACTION_MOVE) {
            for (i in 0 until 6) {
                val v = e.getAxisValue(AXES[i])
                rawNow[i] = v
                if (tab == 0) {
                    if (stage == 0) sum[i] += v
                    mn[i] = minOf(mn[i], v); mx[i] = maxOf(mx[i], v)
                }
            }
            if (tab == 0 && stage == 0) count++
            trig = floatArrayOf(
                maxOf(e.getAxisValue(MotionEvent.AXIS_LTRIGGER), e.getAxisValue(MotionEvent.AXIS_BRAKE)),
                maxOf(e.getAxisValue(MotionEvent.AXIS_RTRIGGER), e.getAxisValue(MotionEvent.AXIS_GAS))
            )
            pad.invalidate()
            return true
        }
        return super.dispatchGenericMotionEvent(e)
    }

    override fun dispatchKeyEvent(e: KeyEvent): Boolean {
        val gamepad = e.source and InputDevice.SOURCE_GAMEPAD == InputDevice.SOURCE_GAMEPAD ||
            e.source and InputDevice.SOURCE_DPAD == InputDevice.SOURCE_DPAD
        if (gamepad && e.keyCode != KeyEvent.KEYCODE_BACK) {
            if (e.action == KeyEvent.ACTION_DOWN) { pressed += e.keyCode; lastKey = Mapper.label("K:${e.keyCode}") } else pressed -= e.keyCode
            pad.invalidate()
            return true
        }
        return super.dispatchKeyEvent(e)
    }

    private var lastKey = ""

    private inner class PadView(ctx: Context) : View(ctx) {
        private val p = Paint(Paint.ANTI_ALIAS_FLAG)
        private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = dp(2).toFloat(); color = 0xFF9CA3AF.toInt() }
        private val t = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER; typeface = Typeface.DEFAULT_BOLD }

        private fun stick(c: Canvas, cx: Float, cy: Float, r: Float, x: Float, y: Float, active: Boolean) {
            p.color = if (active) 0x33E11D2E else 0xFFF3F4F6.toInt()
            c.drawCircle(cx, cy, r, p)
            line.color = if (active) PandaUi.ORANGE else 0xFF9CA3AF.toInt()
            c.drawCircle(cx, cy, r, line)
            p.color = PandaUi.ORANGE
            c.drawCircle(cx + x.coerceIn(-1f, 1f) * r * 0.8f, cy + y.coerceIn(-1f, 1f) * r * 0.8f, r * 0.2f, p)
        }

        private fun btn(c: Canvas, cx: Float, cy: Float, r: Float, label: String, code: Int) {
            val on = code in pressed
            p.color = if (on) PandaUi.ORANGE else 0xFFE5E7EB.toInt()
            c.drawCircle(cx, cy, r, p)
            t.color = if (on) Color.WHITE else PandaUi.INK
            t.textSize = r * 0.9f
            c.drawText(label, cx, cy + r * 0.32f, t)
        }

        override fun onDraw(c: Canvas) {
            val w = width.toFloat()
            val h = height.toFloat()
            val r = minOf(h * 0.32f, w * 0.12f)
            val cal = tab == 2
            fun v(i: Int, axis: Int) = if (cal) Calib.apply(AXES[axis], rawNow[axis]) else rawNow[axis]
            val activeL = tab == 0 && stage == 1
            val activeR = tab == 0 && stage == 2
            stick(c, w * 0.30f, h * 0.60f, r, v(0, 0), v(0, 1), activeL)
            val ri = if (abs(rawNow[2]) + abs(rawNow[3]) >= abs(rawNow[4]) + abs(rawNow[5])) 2 else 4
            val rj = if (ri == 2) 3 else 5
            stick(c, w * 0.62f, h * 0.60f, r, if (cal) Calib.apply(AXES[ri], rawNow[ri]) else rawNow[ri], if (cal) Calib.apply(AXES[rj], rawNow[rj]) else rawNow[rj], activeR)
            // أزرار الوجه
            val bx = w * 0.84f
            val by = h * 0.28f
            val br = r * 0.32f
            btn(c, bx, by - br * 1.8f, br, "Y", KeyEvent.KEYCODE_BUTTON_Y)
            btn(c, bx - br * 1.8f, by, br, "X", KeyEvent.KEYCODE_BUTTON_X)
            btn(c, bx + br * 1.8f, by, br, "B", KeyEvent.KEYCODE_BUTTON_B)
            btn(c, bx, by + br * 1.8f, br, "A", KeyEvent.KEYCODE_BUTTON_A)
            // الأكتاف والأزنِدة
            btn(c, w * 0.16f, h * 0.12f, br, "LB", KeyEvent.KEYCODE_BUTTON_L1)
            btn(c, w * 0.28f, h * 0.12f, br, "RB", KeyEvent.KEYCODE_BUTTON_R1)
            t.color = PandaUi.INK
            t.textSize = dp(12).toFloat()
            c.drawText("LT %.2f   RT %.2f".format(trig[0], trig[1]), w * 0.5f, h * 0.12f, t)
            val dpad = StringBuilder()
            for (code in listOf(KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT))
                if (code in pressed) dpad.append(Mapper.shortLabel("K:$code")).append(' ')
            if (tab == 1 && lastKey.isNotEmpty()) c.drawText("آخر زر: $lastKey   $dpad", w * 0.5f, h * 0.95f, t)
        }
    }
}
