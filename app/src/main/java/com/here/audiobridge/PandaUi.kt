package com.here.audiobridge

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.CheckBox
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.Switch
import android.widget.TextView
import kotlin.math.min

/** عناصر واجهة بأسلوب Panda: بطاقات بيضاء وزر برتقالي وحوارات مدوّرة. */
object PandaUi {
    // الألوان متغيّرة: يضبطها Theme.apply حسب المظهر المختار (فاتح أحمر / داكن أخضر وبرونزي).
    var ORANGE = 0xFFE11D2E.toInt()        // لون التمييز الأساسي
    var ORANGE_DARK = 0xFFA3101F.toInt()
    var INK = 0xFF1F2937.toInt()
    var SUB = 0xFF6B7280.toInt()
    var PAPER = 0xFFFFFFFF.toInt()
    var BG = 0xFFF3F4F6.toInt()
    var LINE = 0xFFE5E7EB.toInt()
    var GREEN = 0xFF22C55E.toInt()
    var CARD = 0xFFFFFFFF.toInt()          // خلفية البطاقات
    var ON_ACCENT = 0xFFFFFFFF.toInt()     // لون النص/الأيقونة فوق لون التمييز
    var BAR = 0xFFE11D2E.toInt()           // شريط الحالة والرؤوس
    var HEAD_A = 0xFFE5233A.toInt()        // تدرّج الرأس
    var HEAD_B = 0xFFA8101F.toInt()
    var BG_TOP = 0xFFF3F4F6.toInt()        // تدرّج خلفية الصفحة
    var BG_BOTTOM = 0xFFF3F4F6.toInt()
    var DARK = false

    // ألوان تمييز ثانوية
    var C_ORANGE = 0xFFD0152B.toInt()
    var C_BLUE = 0xFF2563EB.toInt()
    var C_VIOLET = 0xFF7C3AED.toInt()
    var C_TEAL = 0xFF0D9488.toInt()
    var C_PINK = 0xFFDB2777.toInt()
    var C_RED = 0xFFDC2626.toInt()
    var C_GREEN = 0xFF16A34A.toInt()
    var C_AMBER = 0xFFD97706.toInt()

    /** خلفية الصفحة (تدرّج هادئ في المظهر الداكن). */
    fun pageBg(): android.graphics.drawable.Drawable =
        GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(BG_TOP, BG_BOTTOM))

    /** تعبئة لون التمييز: معدن برونزي مصقول في الداكن، لون مصمت في الفاتح. */
    fun accentBg(radiusPx: Int): GradientDrawable =
        if (DARK) GradientDrawable(
            GradientDrawable.Orientation.TL_BR,
            intArrayOf(0xFFE2B684.toInt(), 0xFFBA8450.toInt(), 0xFFD9A872.toInt(), 0xFFA9703F.toInt())
        ).apply { cornerRadius = radiusPx.toFloat() }
        else rounded(ORANGE, radiusPx)

    fun iconView(ctx: Context, ic: Ic, color: Int, sizeDp: Int = 22) = android.widget.ImageView(ctx).apply {
        setImageDrawable(Icons.drawable(ctx, ic, color, sizeDp))
        layoutParams = LinearLayout.LayoutParams(dp(ctx, sizeDp), dp(ctx, sizeDp))
    }

    /** أيقونة داخل مربع مدوّر بلون خفيف. */
    fun iconBox(ctx: Context, ic: Ic, accent: Int, boxDp: Int = 44, iconDp: Int = 22, radiusDp: Int = 14) =
        android.widget.FrameLayout(ctx).apply {
            background = rounded((accent and 0x00FFFFFF) or 0x24000000, dp(ctx, radiusDp))
            addView(
                android.widget.ImageView(ctx).apply { setImageDrawable(Icons.drawable(ctx, ic, accent, iconDp)) },
                android.widget.FrameLayout.LayoutParams(dp(ctx, iconDp), dp(ctx, iconDp), Gravity.CENTER)
            )
            layoutParams = LinearLayout.LayoutParams(dp(ctx, boxDp), dp(ctx, boxDp))
        }

    /** زر دائري بأيقونة فقط. */
    fun iconButton(ctx: Context, ic: Ic, color: Int = SUB, sizeDp: Int = 40, onClick: () -> Unit) =
        android.widget.FrameLayout(ctx).apply {
            addView(
                android.widget.ImageView(ctx).apply { setImageDrawable(Icons.drawable(ctx, ic, color, 20)) },
                android.widget.FrameLayout.LayoutParams(dp(ctx, 20), dp(ctx, 20), Gravity.CENTER)
            )
            layoutParams = LinearLayout.LayoutParams(dp(ctx, sizeDp), dp(ctx, sizeDp))
            isClickable = true
            setOnClickListener { onClick() }
        }

    /** زر/خيار فاتح بأيقونة ونص. */
    fun iconChip(ctx: Context, ic: Ic, label: String, selected: Boolean = false, danger: Boolean = false, onClick: () -> Unit): LinearLayout {
        val fg = when {
            selected -> ON_ACCENT
            danger -> C_RED
            else -> INK
        }
        return LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = rounded(if (selected) ORANGE else BG, dp(ctx, 14))
            setPadding(dp(ctx, 14), dp(ctx, 10), dp(ctx, 14), dp(ctx, 10))
            isClickable = true
            setOnClickListener { onClick() }
            addView(android.widget.ImageView(ctx).apply { setImageDrawable(Icons.drawable(ctx, ic, if (selected) ON_ACCENT else if (danger) C_RED else C_ORANGE, 20)) },
                LinearLayout.LayoutParams(dp(ctx, 20), dp(ctx, 20)).apply { marginEnd = dp(ctx, 10) })
            addView(text(ctx, label, 14f, fg))
        }
    }

    fun dp(ctx: Context, v: Int) = (v * ctx.resources.displayMetrics.density).toInt()

    fun rounded(color: Int, radiusPx: Int) = GradientDrawable().apply { setColor(color); cornerRadius = radiusPx.toFloat() }

    fun text(ctx: Context, s: String, sp: Float = 14f, color: Int = INK, bold: Boolean = false) = TextView(ctx).apply {
        text = s
        textSize = sp
        setTextColor(color)
        if (bold) setTypeface(typeface, android.graphics.Typeface.BOLD)
    }

    /** زر برتقالي ممتلئ. */
    fun primary(ctx: Context, label: String, onClick: () -> Unit) = TextView(ctx).apply {
        text = label
        textSize = 15f
        setTextColor(ON_ACCENT)
        gravity = Gravity.CENTER
        setTypeface(typeface, android.graphics.Typeface.BOLD)
        background = accentBg(dp(ctx, 22))
        setPadding(dp(ctx, 28), dp(ctx, 10), dp(ctx, 28), dp(ctx, 10))
        setOnClickListener { onClick() }
    }

    /** زر ثانوي بخط رمادي. */
    fun ghost(ctx: Context, label: String, onClick: () -> Unit) = TextView(ctx).apply {
        text = label
        textSize = 15f
        setTextColor(SUB)
        gravity = Gravity.CENTER
        setPadding(dp(ctx, 20), dp(ctx, 10), dp(ctx, 20), dp(ctx, 10))
        setOnClickListener { onClick() }
    }

    /** زر فاتح بحدود (لاختيارات داخل الحوار). */
    fun chip(ctx: Context, label: String, selected: Boolean = false, onClick: () -> Unit) = TextView(ctx).apply {
        text = label
        textSize = 13f
        gravity = Gravity.CENTER
        setTextColor(if (selected) ON_ACCENT else INK)
        background = rounded(if (selected) ORANGE else BG, dp(ctx, 14))
        setPadding(dp(ctx, 14), dp(ctx, 8), dp(ctx, 14), dp(ctx, 8))
        setOnClickListener { onClick() }
    }

    /** يبني حوارًا أبيض مدوّرًا؛ الاستدعاء show() على الناتج. */
    fun dialog(
        ctx: Context, title: String, body: View,
        ok: String? = "موافق", cancel: String? = null, onOk: (() -> Unit)? = null
    ): AlertDialog {
        val root = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            background = rounded(PAPER, dp(ctx, 20))
            setPadding(dp(ctx, 20), dp(ctx, 18), dp(ctx, 20), dp(ctx, 12))
        }
        root.addView(text(ctx, title, 18f, INK, true).apply { setPadding(0, 0, 0, dp(ctx, 10)) })
        val sv = ScrollView(ctx).apply { addView(body) }
        root.addView(sv, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        val dlg = AlertDialog.Builder(ctx).setView(root).create()
        val row = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END
            setPadding(0, dp(ctx, 10), 0, 0)
        }
        if (cancel != null) row.addView(ghost(ctx, cancel) { dlg.dismiss() })
        if (ok != null) row.addView(primary(ctx, ok) { dlg.dismiss(); onOk?.invoke() })
        root.addView(row)
        dlg.setOnShowListener {
            val dm = ctx.resources.displayMetrics
            dlg.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            dlg.window?.setLayout(min((dm.widthPixels * 0.92f).toInt(), dp(ctx, 440)), ViewGroup.LayoutParams.WRAP_CONTENT)
        }
        return dlg
    }

    /** رأس برتقالي بزوايا سفلية مدوّرة (مثل الرئيسية) لبقية الشاشات. */
    fun header(ctx: Context, title: String, sub: String? = null, ic: Ic? = null): LinearLayout =
        LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(ctx, 18), dp(ctx, 38), dp(ctx, 18), dp(ctx, 18))
            val r = dp(ctx, 26).toFloat()
            background = GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                intArrayOf(HEAD_A, HEAD_B)
            ).apply { cornerRadii = floatArrayOf(0f, 0f, 0f, 0f, r, r, r, r) }
            if (ic != null) addView(
                android.widget.FrameLayout(ctx).apply {
                    background = rounded(0x33FFFFFF, dp(ctx, 14))
                    addView(android.widget.ImageView(ctx).apply { setImageDrawable(Icons.drawable(ctx, ic, Color.WHITE, 24)) },
                        android.widget.FrameLayout.LayoutParams(dp(ctx, 24), dp(ctx, 24), Gravity.CENTER))
                },
                LinearLayout.LayoutParams(dp(ctx, 46), dp(ctx, 46)).apply { marginEnd = dp(ctx, 14) }
            )
            val col = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
            col.addView(text(ctx, title, 22f, Color.WHITE, true))
            if (sub != null) col.addView(text(ctx, sub, 12.5f, 0xFFFFE3E6.toInt()).apply { setPadding(0, dp(ctx, 2), 0, 0) })
            addView(col, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        }

    /** زر عريض: برتقالي ممتلئ، أو أبيض بحدّ. */
    fun actionButton(ctx: Context, label: String, ic: Ic?, primary: Boolean, onClick: () -> Unit): LinearLayout =
        LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(dp(ctx, 16), dp(ctx, 14), dp(ctx, 16), dp(ctx, 14))
            background = Ui.ripple(
                if (primary) accentBg(dp(ctx, 16)) else Ui.rounded(CARD, dp(ctx, 16).toFloat(), LINE, dp(ctx, 1)),
                if (primary) ON_ACCENT else ORANGE
            )
            isClickable = true
            setOnClickListener { onClick() }
            if (ic != null) addView(android.widget.ImageView(ctx).apply {
                setImageDrawable(Icons.drawable(ctx, ic, if (primary) ON_ACCENT else C_ORANGE, 20))
            }, LinearLayout.LayoutParams(dp(ctx, 20), dp(ctx, 20)).apply { marginEnd = dp(ctx, 10) })
            addView(text(ctx, label, 15f, if (primary) ON_ACCENT else INK, primary))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(ctx, 10) }
        }

    /** بطاقة بيضاء بحدّ خفيف. */
    fun card(ctx: Context): LinearLayout = LinearLayout(ctx).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(ctx, 16), dp(ctx, 14), dp(ctx, 16), dp(ctx, 14))
        background = Ui.rounded(CARD, dp(ctx, 20).toFloat(), LINE, dp(ctx, 1))
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(ctx, 10) }
    }

    fun column(ctx: Context) = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }

    fun divider(ctx: Context) = View(ctx).apply {
        setBackgroundColor(LINE)
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 1).apply {
            topMargin = dp(ctx, 4); bottomMargin = dp(ctx, 4)
        }
    }

    fun switchRow(ctx: Context, label: String, checked: Boolean, onChange: (Boolean) -> Unit): View {
        val row = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(ctx, 6), 0, dp(ctx, 6))
        }
        row.addView(text(ctx, label, 15f), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        val sw = Switch(ctx).apply {
            isChecked = checked
            thumbTintList = ColorStateList(
                arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
                intArrayOf(ORANGE, if (DARK) 0xFF9DBBAE.toInt() else 0xFFF9FAFB.toInt())
            )
            trackTintList = ColorStateList(
                arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
                intArrayOf((ORANGE and 0x00FFFFFF) or 0x66000000, if (DARK) 0xFF1F5C4A.toInt() else 0xFFD1D5DB.toInt())
            )
            setOnCheckedChangeListener { _, v -> onChange(v) }
        }
        row.addView(sw)
        return row
    }

    fun checkRow(ctx: Context, label: String, checked: Boolean, onChange: (Boolean) -> Unit): View =
        CheckBox(ctx).apply {
            text = label
            textSize = 14f
            setTextColor(INK)
            isChecked = checked
            buttonTintList = ColorStateList.valueOf(ORANGE)
            setOnCheckedChangeListener { _, v -> onChange(v) }
        }

    fun seekRow(
        ctx: Context, label: String, lo: Int, hi: Int, value: Int,
        fmt: (Int) -> String = { it.toString() }, onChange: (Int) -> Unit
    ): View {
        val box = column(ctx).apply { setPadding(0, dp(ctx, 6), 0, dp(ctx, 6)) }
        val head = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }
        head.addView(text(ctx, label, 15f), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        val v = text(ctx, fmt(value), 14f, ORANGE_DARK, true)
        head.addView(v)
        box.addView(head)
        val sb = SeekBar(ctx).apply {
            max = hi - lo
            progress = (value - lo).coerceIn(0, hi - lo)
            progressTintList = ColorStateList.valueOf(ORANGE)
            thumbTintList = ColorStateList.valueOf(ORANGE)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar?, p: Int, fromUser: Boolean) {
                    v.text = fmt(lo + p)
                    if (fromUser) onChange(lo + p)
                }

                override fun onStartTrackingTouch(s: SeekBar?) {}
                override fun onStopTrackingTouch(s: SeekBar?) {}
            })
        }
        box.addView(sb)
        return box
    }
}

/** ينتظر ضغطة زر يد/مفتاح/زناد أو اختيار زر ماوس، ثم يعيد نص الإدخال (K:/A:/M:). */
object InputCapture {
    fun ask(ctx: Context, msg: String, withMouse: Boolean = true, onGot: (String) -> Unit) {
        var done = false
        lateinit var dlg: AlertDialog
        fun got(i: String) {
            if (done) return
            done = true
            if (dlg.isShowing) dlg.dismiss()
            onGot(i)
        }

        val body = PandaUi.column(ctx)
        body.addView(PandaUi.text(ctx, msg, 14f, PandaUi.SUB))
        if (withMouse) {
            val row = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(0, PandaUi.dp(ctx, 12), 0, 0)
            }
            for ((label, id) in listOf("ماوس يسار" to "M:LEFT", "ماوس يمين" to "M:RIGHT", "ماوس وسط" to "M:MID")) {
                row.addView(PandaUi.chip(ctx, label) { got(id) }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginEnd = PandaUi.dp(ctx, 6)
                })
            }
            body.addView(row)
        }
        dlg = PandaUi.dialog(ctx, "اضغط الزر المراد", body, ok = null, cancel = "إلغاء")
        dlg.setOnKeyListener { _, code, ev ->
            if (ev.action == KeyEvent.ACTION_DOWN && code != KeyEvent.KEYCODE_BACK) {
                got("K:$code")
                true
            } else false
        }
        dlg.show()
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
}

/** نافذة «الإعدادات الأساسية» (POV، قلب المحاور، الجيروسكوب، التصويب، شريط المعلومات، ...). */
object MapperSettingsDialog {
    fun show(ctx: Context, onCalibrate: (() -> Unit)? = null, onChanged: () -> Unit = {}) {
        val b = PandaUi.column(ctx)
        fun add(v: View) = b.addView(v)

        add(PandaUi.text(ctx, "حساسية النظر (POV)", 13f, PandaUi.SUB, true))
        add(PandaUi.seekRow(ctx, "المحور الأفقي X", 1, 100, MapperSettings.int(ctx, "pov_x", 50)) {
            MapperSettings.setInt(ctx, "pov_x", it)
        })
        add(PandaUi.seekRow(ctx, "المحور العمودي Y", 1, 100, MapperSettings.int(ctx, "pov_y", 50)) {
            MapperSettings.setInt(ctx, "pov_y", it)
        })
        add(PandaUi.switchRow(ctx, "عكس المحور X", MapperSettings.bool(ctx, "invert_x", false)) { MapperSettings.setBool(ctx, "invert_x", it) })
        add(PandaUi.switchRow(ctx, "عكس المحور Y", MapperSettings.bool(ctx, "invert_y", false)) { MapperSettings.setBool(ctx, "invert_y", it) })
        add(PandaUi.divider(ctx))

        add(PandaUi.text(ctx, "الملفات", 13f, PandaUi.SUB, true))
        add(PandaUi.switchRow(ctx, "تبديل ملف الربط تلقائيًا حسب اللعبة المفتوحة", MapperSettings.bool(ctx, "auto_profile", true)) {
            MapperSettings.setBool(ctx, "auto_profile", it)
        })
        add(PandaUi.divider(ctx))

        add(PandaUi.text(ctx, "الجيروسكوب", 13f, PandaUi.SUB, true))
        add(PandaUi.switchRow(ctx, "تحريك النظر بحركة الجهاز", MapperSettings.bool(ctx, "gyro", false)) { MapperSettings.setBool(ctx, "gyro", it) })
        add(PandaUi.switchRow(ctx, "يعمل فقط أثناء ضغط زر", MapperSettings.bool(ctx, "gyro_hold", false)) { MapperSettings.setBool(ctx, "gyro_hold", it) })
        val gk = MapperSettings.int(ctx, "gyro_key", 0)
        val gyroKeyBtn = PandaUi.chip(ctx, "زر الجيروسكوب: " + (if (gk == 0) "غير محدد" else Mapper.label("K:$gk"))) {}
        gyroKeyBtn.setOnClickListener {
            InputCapture.ask(ctx, "اضغط الزر الذي يفعّل الجيروسكوب", withMouse = false) { inp ->
                val code = inp.removePrefix("K:").toIntOrNull() ?: 0
                MapperSettings.setInt(ctx, "gyro_key", code)
                gyroKeyBtn.text = "زر الجيروسكوب: " + Mapper.label(inp)
            }
        }
        add(gyroKeyBtn)
        add(PandaUi.divider(ctx))

        add(PandaUi.text(ctx, "التصويب (Crosshair)", 13f, PandaUi.SUB, true))
        add(PandaUi.switchRow(ctx, "إظهار علامة التصويب على الشاشة الخارجية", MapperSettings.bool(ctx, "cross_on", false)) {
            MapperSettings.setBool(ctx, "cross_on", it); onChanged()
        })
        add(PandaUi.seekRow(ctx, "الحجم", 12, 120, MapperSettings.int(ctx, "cross_size", 40), { "$it dp" }) {
            MapperSettings.setInt(ctx, "cross_size", it); onChanged()
        })
        val typeNames = listOf("صليب", "حلقة", "نقطة", "صليب مفتوح", "حلقة وصليب")
        val typeBtn = PandaUi.chip(ctx, "الشكل: " + typeNames[MapperSettings.int(ctx, "cross_type", 0).coerceIn(0, 4)]) {}
        typeBtn.setOnClickListener {
            val n = (MapperSettings.int(ctx, "cross_type", 0) + 1) % typeNames.size
            MapperSettings.setInt(ctx, "cross_type", n)
            typeBtn.text = "الشكل: " + typeNames[n]
            onChanged()
        }
        add(typeBtn)
        val colors = LinearLayout(ctx).apply { setPadding(0, PandaUi.dp(ctx, 8), 0, PandaUi.dp(ctx, 4)) }
        val cur = MapperSettings.int(ctx, "cross_color", 0)
        val dots = ArrayList<View>()
        MapperSettings.CROSS_COLORS.forEachIndexed { i, col ->
            val d = View(ctx)
            fun paint(sel: Boolean) {
                d.background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(col)
                    setStroke(PandaUi.dp(ctx, if (sel) 3 else 1), if (sel) PandaUi.ORANGE else 0xFF9CA3AF.toInt())
                }
            }
            paint(i == cur)
            d.setOnClickListener {
                MapperSettings.setInt(ctx, "cross_color", i)
                dots.forEachIndexed { k, v -> v.background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(MapperSettings.CROSS_COLORS[k])
                    setStroke(PandaUi.dp(ctx, if (k == i) 3 else 1), if (k == i) PandaUi.ORANGE else 0xFF9CA3AF.toInt())
                } }
                onChanged()
            }
            dots += d
            colors.addView(d, LinearLayout.LayoutParams(PandaUi.dp(ctx, 32), PandaUi.dp(ctx, 32)).apply { marginEnd = PandaUi.dp(ctx, 10) })
        }
        add(colors)
        add(PandaUi.divider(ctx))

        add(PandaUi.text(ctx, "إظهار الأزرار فوق الشاشة", 13f, PandaUi.SUB, true))
        add(PandaUi.switchRow(ctx, "إظهار خريطة الأزرار أثناء اللعب", MapperSettings.bool(ctx, "ov_show", true)) { MapperSettings.setBool(ctx, "ov_show", it); onChanged() })
        add(PandaUi.seekRow(ctx, "الشفافية", 10, 100, MapperSettings.int(ctx, "ov_alpha", 55), { "$it%" }) {
            MapperSettings.setInt(ctx, "ov_alpha", it); onChanged()
        })
        val hk = MapperSettings.int(ctx, "hide_key", KeyEvent.KEYCODE_F9)
        val hideBtn = PandaUi.chip(ctx, "زر إخفاء/إظهار الخريطة: " + Mapper.label("K:$hk")) {}
        hideBtn.setOnClickListener {
            InputCapture.ask(ctx, "اضغط الزر الذي يخفي/يُظهر خريطة الأزرار", withMouse = false) { inp ->
                MapperSettings.setInt(ctx, "hide_key", inp.removePrefix("K:").toIntOrNull() ?: KeyEvent.KEYCODE_F9)
                hideBtn.text = "زر إخفاء/إظهار الخريطة: " + Mapper.label(inp)
            }
        }
        add(hideBtn)
        add(PandaUi.divider(ctx))

        add(PandaUi.text(ctx, "شريط المعلومات", 13f, PandaUi.SUB, true))
        add(PandaUi.checkRow(ctx, "الوقت", MapperSettings.bool(ctx, "ib_time", true)) { MapperSettings.setBool(ctx, "ib_time", it); onChanged() })
        add(PandaUi.checkRow(ctx, "البطارية", MapperSettings.bool(ctx, "ib_battery", true)) { MapperSettings.setBool(ctx, "ib_battery", it); onChanged() })
        add(PandaUi.checkRow(ctx, "الشبكة", MapperSettings.bool(ctx, "ib_net", false)) { MapperSettings.setBool(ctx, "ib_net", it); onChanged() })
        add(PandaUi.checkRow(ctx, "اسم ملف الربط", MapperSettings.bool(ctx, "ib_profile", true)) { MapperSettings.setBool(ctx, "ib_profile", it); onChanged() })
        add(PandaUi.divider(ctx))

        add(PandaUi.switchRow(ctx, "إظهار نقطة اللمس عند الضغط (تصحيح)", MapperSettings.bool(ctx, "debug_fb", false)) { MapperSettings.setBool(ctx, "debug_fb", it); onChanged() })

        if (onCalibrate != null) {
            add(PandaUi.divider(ctx))
            add(PandaUi.iconChip(ctx, Ic.SLIDERS, "معايرة عصي اليد") { onCalibrate() })
        }

        PandaUi.dialog(ctx, "الإعدادات الأساسية", b, ok = "موافق", onOk = onChanged).show()
    }
}
