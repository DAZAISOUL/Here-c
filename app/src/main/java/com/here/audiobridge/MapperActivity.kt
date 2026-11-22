package com.here.audiobridge

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Point
import android.graphics.RectF
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.Toast
import kotlin.math.hypot

/**
 * محرّر الربط: ضع أزرارًا وعصيّ على صورة الشاشة الخارجية، واربط كل واحد بزر يد أو مفتاح
 * كيبورد أو زر ماوس. تُحفظ ملفات مسمّاة ويُفعَّل أحدها من وضع العرض.
 */
class MapperActivity : Activity() {

    private val profiles by lazy { Mapper.load(this) }
    private lateinit var profile: Mapper.Profile
    private lateinit var editor: EditorView
    private lateinit var profileBtn: Button
    private lateinit var enableBtn: Button
    private var pending: String? = null
    private lateinit var hint: android.widget.TextView
    private var bgFrame: Frame? = null

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = Color.parseColor("#0E1320")
        window.navigationBarColor = Color.parseColor("#0E1320")
        val name = Mapper.activeName(this)
        profile = profiles.firstOrNull { it.name == name } ?: profiles[0]

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#0E1320"))
            setPadding(dp(12), dp(30), dp(12), dp(12))
        }
        val top = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        profileBtn = btn("") { chooseProfile() }
        enableBtn = btn("") {
            Mapper.setEnabled(this, !Mapper.enabled(this))
            refreshButtons()
        }
        top.addView(profileBtn, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        top.addView(enableBtn, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        top.addView(btn("تحديث الخلفية") { grabBackground() }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        root.addView(top)

        hint = android.widget.TextView(this).apply {
            textSize = 13f
            setTextColor(0xFF5EEAD4.toInt())
            setPadding(dp(4), dp(8), dp(4), dp(8))
            text = "اختر نوعًا من الأسفل ثم اضغط مكانه على الصورة. اضغط عنصرًا لتعديله، واسحبه لتحريكه."
        }
        root.addView(hint)

        editor = EditorView(this)
        root.addView(editor, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))

        val bottom = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        bottom.addView(btn("+ زر") { arm("BTN", "اضغط على الصورة لوضع الزر") }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        bottom.addView(btn("+ عصا") { arm("STICK", "اضغط على الصورة لوضع مركز العصا") }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        bottom.addView(btn("+ نظرة ماوس") { arm("LOOK", "اضغط على الصورة لمركز منطقة النظر") }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        bottom.addView(btn("مسح الكل") { confirmClear() }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        root.addView(bottom)

        setContentView(root)
        refreshButtons()
        grabBackground()
    }

    override fun onDestroy() {
        bgFrame?.release()
        super.onDestroy()
    }

    private fun btn(label: String, onClick: () -> Unit) = Button(this).apply {
        text = label
        isAllCaps = false
        textSize = 13f
        stateListAnimator = null
        setTextColor(Color.WHITE)
        background = GradientDrawable().apply { cornerRadius = dp(12).toFloat(); setColor(Color.parseColor("#1F2A44")) }
        layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { setMargins(dp(3), dp(3), dp(3), dp(3)) }
        setOnClickListener { onClick() }
    }

    private fun refreshButtons() {
        profileBtn.text = "الملف: ${profile.name} ▾"
        enableBtn.text = if (Mapper.enabled(this)) "الربط: مفعّل ✓" else "الربط: متوقف"
        editor.invalidate()
    }

    private fun save() {
        Mapper.save(this, profiles)
        Mapper.setActive(this, profile.name)
        editor.invalidate()
    }

    private fun arm(type: String, msg: String) {
        if (profile.items.size >= 12 && type != "LOOK") {
            Toast.makeText(this, "الحد الأقصى 12 عنصرًا في الملف", Toast.LENGTH_SHORT).show()
            return
        }
        pending = type
        hint.text = msg
    }

    private fun grabBackground() {
        val svc = TouchpadService.instance
        if (svc == null) {
            Toast.makeText(this, "لعرض صورة الشاشة الخارجية فعّل «جسر الصوت» في إمكانية الوصول", Toast.LENGTH_LONG).show()
            return
        }
        svc.captureExternal { frame, err ->
            runOnUiThread {
                if (frame != null) {
                    bgFrame?.release()
                    bgFrame = frame
                    editor.bg = frame.bitmap
                    editor.invalidate()
                } else if (err != null) {
                    Toast.makeText(this, err, Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    // ---------- الملفات ----------

    private fun chooseProfile() {
        val names = profiles.map { it.name } + listOf("+ ملف جديد", "حذف هذا الملف")
        AlertDialog.Builder(this).setTitle("الملفات").setItems(names.toTypedArray()) { _, i ->
            when {
                i < profiles.size -> {
                    profile = profiles[i]
                    save()
                    refreshButtons()
                }
                i == profiles.size -> newProfile()
                else -> {
                    if (profiles.size > 1) {
                        profiles.remove(profile)
                        profile = profiles[0]
                        save()
                        refreshButtons()
                    } else Toast.makeText(this, "لا يمكن حذف الملف الوحيد", Toast.LENGTH_SHORT).show()
                }
            }
        }.show()
    }

    private fun newProfile() {
        val input = EditText(this).apply { hint = "اسم الملف (مثل PUBG)" }
        AlertDialog.Builder(this).setTitle("ملف جديد").setView(input)
            .setPositiveButton("إنشاء") { _, _ ->
                val n = input.text.toString().trim().ifEmpty { "ملف ${profiles.size + 1}" }
                val p = Mapper.Profile(n)
                profiles += p
                profile = p
                save()
                refreshButtons()
            }.setNegativeButton("إلغاء", null).show()
    }

    private fun confirmClear() {
        AlertDialog.Builder(this).setTitle("مسح كل عناصر هذا الملف؟")
            .setPositiveButton("مسح") { _, _ -> profile.items.clear(); save() }
            .setNegativeButton("إلغاء", null).show()
    }

    // ---------- إضافة وتعديل ----------

    private fun place(type: String, fx: Float, fy: Float) {
        pending = null
        hint.text = "اضغط عنصرًا لتعديله، واسحبه لتحريكه."
        when (type) {
            "BTN" -> captureInput("اضغط الآن الزر المراد ربطه على اليد أو الكيبورد، أو اختر زر الماوس من الأسفل.") { input ->
                profile.items += Mapper.Binding("BTN", fx, fy, 0.04f, input)
                save()
            }
            "STICK" -> {
                val labels = arrayOf("عصا اليد اليسرى", "عصا اليد اليمنى", "W A S D", "أسهم الاتجاهات")
                val ids = arrayOf("S:LEFT", "S:RIGHT", "S:WASD", "S:ARROWS")
                AlertDialog.Builder(this).setTitle("مصدر العصا").setItems(labels) { _, i ->
                    profile.items += Mapper.Binding("STICK", fx, fy, 0.14f, ids[i])
                    save()
                }.show()
            }
            "LOOK" -> {
                profile.items.removeAll { it.type == "LOOK" }
                profile.items += Mapper.Binding("LOOK", fx, fy, 0.25f, "M:LOOK")
                save()
                Toast.makeText(this, "في وضع العرض اضغط «التقاط الماوس» ليتحكم الماوس بالنظر", Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun options(b: Mapper.Binding) {
        val items = ArrayList<String>()
        if (b.type != "LOOK") items += "إعادة ربط الإدخال (${Mapper.label(b.input)})"
        if (b.type != "BTN") { items += "تكبير المنطقة"; items += "تصغير المنطقة" }
        items += "حذف"
        AlertDialog.Builder(this).setTitle(if (b.type == "BTN") "زر: ${Mapper.label(b.input)}" else Mapper.label(b.input))
            .setItems(items.toTypedArray()) { _, i ->
                when (items[i]) {
                    "تكبير المنطقة" -> b.radius = (b.radius * 1.2f).coerceAtMost(0.45f)
                    "تصغير المنطقة" -> b.radius = (b.radius / 1.2f).coerceAtLeast(0.05f)
                    "حذف" -> profile.items.remove(b)
                    else -> {
                        if (b.type == "BTN") {
                            captureInput("اضغط الزر الجديد.") { b.input = it; save() }
                        } else {
                            val labels = arrayOf("عصا اليد اليسرى", "عصا اليد اليمنى", "W A S D", "أسهم الاتجاهات")
                            val ids = arrayOf("S:LEFT", "S:RIGHT", "S:WASD", "S:ARROWS")
                            AlertDialog.Builder(this).setItems(labels) { _, k -> b.input = ids[k]; save() }.show()
                        }
                    }
                }
                save()
            }.show()
    }

    /** ينتظر ضغطة زر يد/مفتاح/زناد، أو اختيار زر ماوس من أزرار الحوار. */
    private fun captureInput(msg: String, onGot: (String) -> Unit) {
        var done = false
        lateinit var dlg: AlertDialog
        fun got(i: String) {
            if (done) return
            done = true
            if (dlg.isShowing) dlg.dismiss()
            onGot(i)
        }
        dlg = AlertDialog.Builder(this).setTitle("اربط إدخالًا").setMessage(msg)
            .setPositiveButton("ماوس يسار", null)
            .setNeutralButton("ماوس يمين", null)
            .setNegativeButton("إلغاء", null)
            .create()
        dlg.setOnKeyListener { _, code, ev ->
            if (ev.action == KeyEvent.ACTION_DOWN && code != KeyEvent.KEYCODE_BACK) {
                got("K:$code")
                true
            } else false
        }
        dlg.show()
        dlg.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener { got("M:LEFT") }
        dlg.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener { got("M:RIGHT") }
        dlg.window?.decorView?.setOnGenericMotionListener { _, ev ->
            if (ev.source and InputDevice.SOURCE_JOYSTICK == InputDevice.SOURCE_JOYSTICK) {
                val l2 = maxOf(ev.getAxisValue(MotionEvent.AXIS_LTRIGGER), ev.getAxisValue(MotionEvent.AXIS_BRAKE))
                val r2 = maxOf(ev.getAxisValue(MotionEvent.AXIS_RTRIGGER), ev.getAxisValue(MotionEvent.AXIS_GAS))
                if (l2 > 0.6f) { got("A:L2"); return@setOnGenericMotionListener true }
                if (r2 > 0.6f) { got("A:R2"); return@setOnGenericMotionListener true }
            }
            false
        }
    }

    // ---------- المحرّر المرئي ----------

    private inner class EditorView(ctx: Context) : View(ctx) {
        var bg: android.graphics.Bitmap? = null
        private val grid = Paint().apply { color = 0x22FFFFFF; strokeWidth = 1f }
        private val fillP = Paint(Paint.ANTI_ALIAS_FLAG)
        private val ringP = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = dp(2).toFloat() }
        private val txt = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE; textSize = dp(11).toFloat(); textAlign = Paint.Align.CENTER
        }
        private var dragging: Mapper.Binding? = null
        private var moved = false
        private var dx = 0f
        private var dy = 0f
        private val ratio: Float
            get() {
                val ext = ExternalLauncher.externalDisplay(context)
                if (ext != null) {
                    val p = Point()
                    @Suppress("DEPRECATION")
                    ext.getRealSize(p)
                    return p.x.toFloat() / p.y.toFloat()
                }
                return 16f / 9f
            }
        private val area = RectF()

        override fun onDraw(c: Canvas) {
            val w = width.toFloat()
            val h = height.toFloat()
            val r = ratio
            var aw = w
            var ah = w / r
            if (ah > h) { ah = h; aw = h * r }
            area.set((w - aw) / 2, (h - ah) / 2, (w + aw) / 2, (h + ah) / 2)
            fillP.color = Color.parseColor("#111827")
            c.drawRoundRect(area, dp(10).toFloat(), dp(10).toFloat(), fillP)
            bg?.let { c.drawBitmap(it, null, area, Paint().apply { alpha = 150 }) }
            for (i in 1 until 10) {
                c.drawLine(area.left + area.width() * i / 10, area.top, area.left + area.width() * i / 10, area.bottom, grid)
                c.drawLine(area.left, area.top + area.height() * i / 10, area.right, area.top + area.height() * i / 10, grid)
            }
            for (b in profile.items) {
                val x = area.left + b.fx * area.width()
                val y = area.top + b.fy * area.height()
                val rad = b.radius * area.height()
                when (b.type) {
                    "BTN" -> {
                        fillP.color = 0xCC2DD4BF.toInt()
                        c.drawCircle(x, y, dp(22).toFloat(), fillP)
                        c.drawText(Mapper.label(b.input).take(9), x, y + dp(4), txt.apply { color = Color.parseColor("#04302B") })
                    }
                    "STICK" -> {
                        ringP.color = 0xFF60A5FA.toInt()
                        fillP.color = 0x3360A5FA
                        c.drawCircle(x, y, rad, fillP)
                        c.drawCircle(x, y, rad, ringP)
                        fillP.color = 0xFF60A5FA.toInt()
                        c.drawCircle(x, y, dp(8).toFloat(), fillP)
                        c.drawText(Mapper.label(b.input), x, y + rad + dp(14), txt.apply { color = Color.WHITE })
                    }
                    else -> {
                        ringP.color = 0xFFFBBF24.toInt()
                        fillP.color = 0x33FBBF24
                        c.drawCircle(x, y, rad, fillP)
                        c.drawCircle(x, y, rad, ringP)
                        c.drawText("نظرة (ماوس)", x, y + dp(4), txt.apply { color = Color.WHITE })
                    }
                }
            }
        }

        private fun hit(x: Float, y: Float): Mapper.Binding? {
            for (b in profile.items.reversed()) {
                val bx = area.left + b.fx * area.width()
                val by = area.top + b.fy * area.height()
                val limit = if (b.type == "BTN") dp(26).toFloat() else maxOf(dp(26).toFloat(), b.radius * area.height())
                if (hypot(x - bx, y - by) <= limit) return b
            }
            return null
        }

        override fun onTouchEvent(e: MotionEvent): Boolean {
            when (e.action) {
                MotionEvent.ACTION_DOWN -> {
                    dragging = if (pending == null) hit(e.x, e.y) else null
                    moved = false
                    dragging?.let {
                        dx = e.x - (area.left + it.fx * area.width())
                        dy = e.y - (area.top + it.fy * area.height())
                    }
                }
                MotionEvent.ACTION_MOVE -> dragging?.let {
                    if (hypot(e.x - (area.left + it.fx * area.width()) - dx, e.y - (area.top + it.fy * area.height()) - dy) > dp(6)) moved = true
                    if (moved) {
                        it.fx = ((e.x - dx - area.left) / area.width()).coerceIn(0f, 1f)
                        it.fy = ((e.y - dy - area.top) / area.height()).coerceIn(0f, 1f)
                        invalidate()
                    }
                }
                MotionEvent.ACTION_UP -> {
                    val d = dragging
                    if (d != null) {
                        if (moved) save() else options(d)
                    } else if (pending != null && area.contains(e.x, e.y)) {
                        place(pending!!, ((e.x - area.left) / area.width()).coerceIn(0f, 1f), ((e.y - area.top) / area.height()).coerceIn(0f, 1f))
                    }
                    dragging = null
                }
            }
            return true
        }
    }
}
