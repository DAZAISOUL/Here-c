package com.here.audiobridge

import android.app.Activity
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Point
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.text.InputType
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import kotlin.math.hypot

/**
 * محرّر الربط على طريقة Panda: طبقة سوداء فوق صورة الشاشة الخارجية، شريط أدوات عائم،
 * وأنواع عناصر (زر، عصا، تصويب، تكرار، سحب، ترتيب، ماكرو).
 */
class MapperActivity : Activity() {

    private enum class Mode { NONE, PLACE, SWIPE_END, ORDER_PTS, MACRO_PICK }

    private val profiles by lazy { Mapper.load(this) }
    private lateinit var profile: Mapper.Profile
    private lateinit var editor: EditorView
    private lateinit var profileChip: TextView
    private lateinit var toggleBtn: android.widget.ImageView
    private lateinit var banner: LinearLayout
    private lateinit var bannerText: TextView
    private lateinit var bannerDone: TextView
    private var bgFrame: Frame? = null

    private var mode = Mode.NONE
    private var pendType = ""
    private var cur: Mapper.Binding? = null
    private var macroDraft = ""

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        @Suppress("DEPRECATION")
        window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or View.SYSTEM_UI_FLAG_FULLSCREEN or
            View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or View.SYSTEM_UI_FLAG_LAYOUT_STABLE
        window.statusBarColor = Color.BLACK
        window.navigationBarColor = Color.BLACK
        val name = intent.getStringExtra("profile") ?: Mapper.activeName(this)
        profile = profiles.firstOrNull { it.name == name } ?: profiles[0]

        val root = FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }
        editor = EditorView(this)
        root.addView(editor, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))

        // شريط الأدوات العائم
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = GradientDrawable().apply { setColor(0xD9111111.toInt()); cornerRadius = dp(30).toFloat() }
            setPadding(dp(10), dp(6), dp(10), dp(6))
        }
        profileChip = TextView(this).apply {
            textSize = 12f
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            background = GradientDrawable().apply { setColor(0xFF2A2A2A.toInt()); cornerRadius = dp(18).toFloat() }
            setPadding(dp(12), dp(8), dp(12), dp(8))
            setOnClickListener { chooseProfile() }
        }
        bar.addView(profileChip, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginEnd = dp(6) })
        bar.addView(tool(Ic.KEYBOARD) { showItemsList() })
        bar.addView(tool(Ic.PLUS) { showAddPanel() })
        bar.addView(tool(Ic.GEAR) { MapperSettingsDialog.show(this, onCalibrate = null) { editor.invalidate() } })
        val ok = FrameLayout(this).apply {
            background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(Color.WHITE) }
            addView(android.widget.ImageView(context).apply { setImageDrawable(Icons.drawable(context, Ic.CHECK, Color.BLACK, 28)) },
                FrameLayout.LayoutParams(dp(28), dp(28), Gravity.CENTER))
            setOnClickListener { finishSaving() }
        }
        bar.addView(ok, LinearLayout.LayoutParams(dp(52), dp(52)).apply { marginStart = dp(4); marginEnd = dp(4) })
        bar.addView(tool(Ic.CAMERA) { grabBackground() })
        toggleBtn = tool(Ic.POWER) {
            Mapper.setEnabled(this, !Mapper.enabled(this))
            refresh()
        }
        bar.addView(toggleBtn)
        root.addView(bar, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP or Gravity.CENTER_HORIZONTAL).apply { topMargin = dp(10) })

        // شريط التعليمات السفلي
        banner = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = GradientDrawable().apply { setColor(0xE6111111.toInt()); cornerRadius = dp(24).toFloat() }
            setPadding(dp(16), dp(8), dp(8), dp(8))
            visibility = View.GONE
        }
        bannerText = TextView(this).apply { textSize = 14f; setTextColor(Color.WHITE) }
        bannerDone = TextView(this).apply {
            text = "تم"
            textSize = 14f
            setTextColor(PandaUi.ON_ACCENT)
            gravity = Gravity.CENTER
            background = PandaUi.rounded(PandaUi.ORANGE, dp(18))
            setPadding(dp(16), dp(7), dp(16), dp(7))
            setOnClickListener { finishOrder() }
        }
        val cancel = TextView(this).apply {
            text = "إلغاء"
            textSize = 14f
            setTextColor(0xFFBBBBBB.toInt())
            setPadding(dp(14), dp(7), dp(10), dp(7))
            setOnClickListener { cancelFlow() }
        }
        banner.addView(bannerText)
        banner.addView(bannerDone, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginStart = dp(10) })
        banner.addView(cancel)
        root.addView(banner, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply { bottomMargin = dp(16) })

        setContentView(root)
        refresh()
        grabBackground()
    }

    override fun onDestroy() {
        bgFrame?.release()
        super.onDestroy()
    }

    @Suppress("OVERRIDE_DEPRECATION")
    override fun onBackPressed() {
        if (mode != Mode.NONE) cancelFlow() else finishSaving()
    }

    private fun finishSaving() {
        save()
        finish()
    }

    private fun tool(ic: Ic, onClick: () -> Unit) = android.widget.ImageView(this).apply {
        setImageDrawable(Icons.drawable(context, ic, Color.WHITE, 22))
        scaleType = android.widget.ImageView.ScaleType.CENTER
        layoutParams = LinearLayout.LayoutParams(dp(44), dp(44))
        setOnClickListener { onClick() }
    }

    private fun refresh() {
        profileChip.text = "الوضع الحالي: ${profile.name}"
        toggleBtn.setColorFilter(if (Mapper.enabled(this)) 0xFF22C55E.toInt() else 0xFF888888.toInt())
        editor.invalidate()
    }

    private fun save() {
        Mapper.save(this, profiles)
        Mapper.setActive(this, profile.name)
        editor.invalidate()
    }

    private fun showBanner(msg: String, done: Boolean = false) {
        bannerText.text = msg
        bannerDone.visibility = if (done) View.VISIBLE else View.GONE
        banner.visibility = View.VISIBLE
    }

    private fun hideBanner() {
        banner.visibility = View.GONE
    }

    private fun cancelFlow() {
        if (mode == Mode.ORDER_PTS) {
            finishOrder()
            return
        }
        mode = Mode.NONE
        cur = null
        hideBanner()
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
        val body = PandaUi.column(this)
        lateinit var dlg: android.app.AlertDialog
        for (p in profiles) {
            body.addView(PandaUi.chip(this, "${p.name}  (${p.items.size})", p === profile) {
                profile = p
                save()
                refresh()
                dlg.dismiss()
            }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(6) })
        }
        body.addView(PandaUi.divider(this))
        body.addView(PandaUi.iconChip(this, Ic.PLUS, "ملف جديد") { dlg.dismiss(); newProfile() })
        body.addView(PandaUi.iconChip(this, Ic.TRASH, "حذف هذا الملف", danger = true) {
            if (profiles.size > 1) {
                profiles.remove(profile)
                profile = profiles[0]
                save()
                refresh()
                dlg.dismiss()
            } else Toast.makeText(this, "لا يمكن حذف الملف الوحيد", Toast.LENGTH_SHORT).show()
        }.apply { (layoutParams as? ViewGroup.MarginLayoutParams)?.topMargin = dp(6) })
        body.addView(PandaUi.divider(this))
        body.addView(PandaUi.text(this, "مشاركة وإرسال", 12f, PandaUi.SUB, true).apply { setPadding(0, dp(4), 0, dp(6)) })
        val lp = { LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(6) } }
        body.addView(PandaUi.iconChip(this, Ic.CAMERA, "حفظ لقطة اللعبة بشبكة إحداثيات (للإرسال لـ Claude)") { dlg.dismiss(); saveGridShot() }, lp())
        body.addView(PandaUi.iconChip(this, Ic.LAYERS, "قوالب جاهزة (FPS، سباق، MOBA…)") { dlg.dismiss(); templatesDialog() }, lp())
        body.addView(PandaUi.iconChip(this, Ic.CODE, "نسخ هذا الملف كنص") { dlg.dismiss(); copyProfile() }, lp())
        body.addView(PandaUi.iconChip(this, Ic.FOLDER, "استيراد ملف من نص") { dlg.dismiss(); importDialog() }, lp())
        dlg = PandaUi.dialog(this, "ملفات الربط", body, ok = null, cancel = "إغلاق")
        dlg.show()
    }

    private fun copyProfile() {
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
        cm.setPrimaryClip(android.content.ClipData.newPlainText("keymap", Mapper.exportText(profile)))
        Toast.makeText(this, "نُسخ الملف «${profile.name}» إلى الحافظة", Toast.LENGTH_LONG).show()
    }

    private fun importDialog() {
        val body = PandaUi.column(this)
        val et = EditText(this).apply {
            hint = "الصق هنا الإعدادات التي أعطاك إياها Claude"
            typeface = Typeface.MONOSPACE
            textSize = 12f
            setTextColor(PandaUi.INK)
            minLines = 8
            gravity = Gravity.TOP
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            background = PandaUi.rounded(PandaUi.BG, dp(10))
            setPadding(dp(10), dp(8), dp(10), dp(8))
        }
        body.addView(et)
        body.addView(PandaUi.iconChip(this, Ic.CODE, "لصق من الحافظة") {
            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
            val t = cm.primaryClip?.getItemAt(0)?.coerceToText(this)?.toString().orEmpty()
            if (t.isBlank()) Toast.makeText(this, "الحافظة فارغة", Toast.LENGTH_SHORT).show() else et.setText(t)
        }.apply { (layoutParams as? ViewGroup.MarginLayoutParams)?.topMargin = dp(8) })
        PandaUi.dialog(this, "استيراد ملف ربط", body, ok = "استيراد", cancel = "إلغاء") {
            val (list, warn) = Mapper.parseText(et.text.toString())
            if (list.isEmpty()) {
                PandaUi.dialog(this, "تعذّر الاستيراد", PandaUi.text(this, warn.joinToString("\n"), 13f), ok = "حسنًا").show()
            } else {
                addImported(list)
                val msg = "تم استيراد ${list.sumOf { it.items.size }} عنصر" + if (warn.isNotEmpty()) " — مع ${warn.size} تحذير" else ""
                Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
                if (warn.isNotEmpty()) PandaUi.dialog(this, "تحذيرات الاستيراد", PandaUi.text(this, warn.joinToString("\n"), 13f), ok = "حسنًا").show()
            }
        }.show()
    }

    private fun addImported(list: List<Mapper.Profile>) {
        for (p in list) {
            var n = p.name
            var k = 2
            while (profiles.any { it.name == n }) n = "${p.name} ($k)".also { k++ }
            p.name = n
            profiles += p
            profile = p
        }
        save()
        refresh()
    }

    private fun templatesDialog() {
        val body = PandaUi.column(this)
        lateinit var dlg: android.app.AlertDialog
        for (t in Templates.all) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = PandaUi.rounded(PandaUi.BG, dp(14))
                setPadding(dp(12), dp(10), dp(12), dp(10))
                isClickable = true
                setOnClickListener {
                    dlg.dismiss()
                    val (list, _) = Mapper.parseText(t.json())
                    if (list.isNotEmpty()) {
                        addImported(list)
                        Toast.makeText(this@MapperActivity, "أُضيف «${list[0].name}». حرّك الدوائر لتطابق أزرار اللعبة", Toast.LENGTH_LONG).show()
                    }
                }
            }
            row.addView(PandaUi.iconBox(this, t.icon, PandaUi.C_ORANGE, 42, 22, 13))
            val col = PandaUi.column(this).apply { setPadding(dp(12), 0, 0, 0) }
            col.addView(PandaUi.text(this, t.title, 14.5f, PandaUi.INK, true))
            col.addView(PandaUi.text(this, t.sub, 11.5f, PandaUi.SUB))
            row.addView(col, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            body.addView(row, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(8) })
        }
        dlg = PandaUi.dialog(this, "قوالب جاهزة", body, ok = null, cancel = "إغلاق")
        dlg.show()
    }

    /** يحفظ لقطة الشاشة الخارجية في المعرض: نسخة عادية ونسخة بشبكة 10% مع أرقام لتحديد المواضع بدقة. */
    private fun saveGridShot() {
        val f = bgFrame
        if (f == null) {
            Toast.makeText(this, "لا توجد لقطة بعد. افتح اللعبة على الشاشة الكبيرة ثم اضغط أيقونة الكاميرا", Toast.LENGTH_LONG).show()
            return
        }
        val src = f.bitmap
        Thread {
            try {
                val plain = src.copy(android.graphics.Bitmap.Config.ARGB_8888, true)
                val grid = src.copy(android.graphics.Bitmap.Config.ARGB_8888, true)
                val w = grid.width.toFloat()
                val h = grid.height.toFloat()
                val c = Canvas(grid)
                val unit = w / 1000f
                val ln = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xCCFFEB3B.toInt(); strokeWidth = maxOf(1.5f, unit * 1.6f) }
                val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; textSize = unit * 20f; typeface = Typeface.DEFAULT_BOLD }
                val edge = Paint(fill).apply { color = Color.BLACK; style = Paint.Style.STROKE; strokeWidth = unit * 4f }
                for (i in 1..9) {
                    val x = w * i / 10f
                    val y = h * i / 10f
                    c.drawLine(x, 0f, x, h, ln)
                    c.drawLine(0f, y, w, y, ln)
                    val t = "0.$i"
                    c.drawText(t, x + unit * 4, unit * 24, edge); c.drawText(t, x + unit * 4, unit * 24, fill)
                    c.drawText(t, unit * 4, y - unit * 6, edge); c.drawText(t, unit * 4, y - unit * 6, fill)
                    c.drawText(t, x + unit * 4, h - unit * 8, edge); c.drawText(t, x + unit * 4, h - unit * 8, fill)
                }
                val stamp = System.currentTimeMillis()
                fun store(bmp: android.graphics.Bitmap, name: String) {
                    val cv = android.content.ContentValues().apply {
                        put(android.provider.MediaStore.Images.Media.DISPLAY_NAME, name)
                        put(android.provider.MediaStore.Images.Media.MIME_TYPE, "image/png")
                        put(android.provider.MediaStore.Images.Media.RELATIVE_PATH, "Pictures/HereBridge")
                    }
                    val uri = contentResolver.insert(android.provider.MediaStore.Images.Media.EXTERNAL_CONTENT_URI, cv) ?: return
                    contentResolver.openOutputStream(uri)?.use { bmp.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
                }
                store(grid, "game_grid_$stamp.png")
                store(plain, "game_plain_$stamp.png")
                runOnUiThread { Toast.makeText(this, "حُفظت صورتان في المعرض (مجلد HereBridge). أرسل لي صورة الشبكة game_grid", Toast.LENGTH_LONG).show() }
            } catch (t: Throwable) {
                runOnUiThread { Toast.makeText(this, "تعذّر الحفظ: ${t.message}", Toast.LENGTH_LONG).show() }
            }
        }.start()
    }

    private fun newProfile() {
        val input = EditText(this).apply {
            hint = "اسم الملف (مثل PUBG)"
            inputType = InputType.TYPE_CLASS_TEXT
            setTextColor(PandaUi.INK)
        }
        PandaUi.dialog(this, "ملف جديد", input, ok = "إنشاء", cancel = "إلغاء") {
            val n = input.text.toString().trim().ifEmpty { "ملف ${profiles.size + 1}" }
            val p = Mapper.Profile(n)
            profiles += p
            profile = p
            save()
            refresh()
        }.show()
    }

    // ---------- لوحة الإضافة ----------

    private fun showAddPanel() {
        val body = PandaUi.column(this)
        body.addView(PandaUi.text(this, "الوضع الحالي: ${profile.name}", 13f, PandaUi.SUB))
        lateinit var dlg: android.app.AlertDialog
        val entries = listOf(
            arrayOf<Any>("BTN", Ic.KEYBOARD, "زر (Key)", "ضغطة في نقطة"),
            arrayOf<Any>("STICK", Ic.JOYSTICK, "عصا (Joystick)", "WASD أو عصا اليد"),
            arrayOf<Any>("LOOK", Ic.CROSSHAIR, "تصويب (Sight)", "الماوس أو العصا اليمنى للنظر"),
            arrayOf<Any>("MULTI", Ic.REPEAT, "تكرار (Multiply)", "ضغطات سريعة متكررة"),
            arrayOf<Any>("SWIPE", Ic.SWIPE, "سحب (Swipe)", "من نقطة إلى نقطة"),
            arrayOf<Any>("ORDER", Ic.LIST, "ترتيب (Order)", "ضغطات بالتسلسل"),
            arrayOf<Any>("MACRO", Ic.CODE, "ماكرو (Macro)", "سكربت أوامر")
        )
        val grid = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        for (pair in entries.chunked(2)) {
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            for (e in pair) {
                val type = e[0] as String
                val cell = PandaUi.column(this).apply {
                    background = PandaUi.rounded(PandaUi.BG, dp(14))
                    setPadding(dp(12), dp(12), dp(12), dp(12))
                    addView(PandaUi.iconView(this@MapperActivity, e[1] as Ic, PandaUi.C_ORANGE, 24))
                    addView(PandaUi.text(this@MapperActivity, e[2] as String, 14f, PandaUi.INK, true).apply { setPadding(0, dp(8), 0, 0) })
                    addView(PandaUi.text(this@MapperActivity, e[3] as String, 11f, PandaUi.SUB))
                    setOnClickListener { dlg.dismiss(); arm(type) }
                }
                row.addView(cell, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    setMargins(dp(3), dp(3), dp(3), dp(3))
                })
            }
            if (pair.size == 1) row.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f))
            grid.addView(row)
        }
        body.addView(grid)
        body.addView(PandaUi.iconChip(this, Ic.TRASH, "مسح كل العناصر", danger = true) {
            dlg.dismiss()
            PandaUi.dialog(this, "مسح كل عناصر هذا الملف؟", View(this), ok = "مسح", cancel = "إلغاء") {
                profile.items.clear(); save()
            }.show()
        }.apply { (layoutParams as? ViewGroup.MarginLayoutParams)?.topMargin = dp(8) })
        dlg = PandaUi.dialog(this, "إضافة مفتاح", body, ok = null, cancel = "إغلاق")
        dlg.show()
    }

    private fun showItemsList() {
        val body = PandaUi.column(this)
        lateinit var dlg: android.app.AlertDialog
        if (profile.items.isEmpty()) body.addView(PandaUi.text(this, "لا توجد عناصر بعد. اضغط زر الإضافة في الشريط.", 14f, PandaUi.SUB))
        for (b in profile.items.toList()) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, dp(6), 0, dp(6))
            }
            val t = PandaUi.text(this, "${Mapper.typeLabel(b.type)} · ${Mapper.label(b.input)}", 15f)
            t.setOnClickListener { dlg.dismiss(); options(b) }
            row.addView(t, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            row.addView(PandaUi.iconButton(this, Ic.CLOSE, PandaUi.SUB) {
                profile.items.remove(b); save(); dlg.dismiss(); showItemsList()
            })
            body.addView(row)
        }
        dlg = PandaUi.dialog(this, "عناصر ${profile.name}", body, ok = null, cancel = "إغلاق")
        dlg.show()
    }

    // ---------- وضع العنصر ----------

    private fun arm(type: String) {
        if (profile.items.size >= 12 && type != "LOOK") {
            Toast.makeText(this, "الحد الأقصى 12 عنصرًا في الملف", Toast.LENGTH_SHORT).show()
            return
        }
        mode = Mode.PLACE
        pendType = type
        showBanner(
            when (type) {
                "STICK" -> "اضغط على الصورة لوضع مركز العصا"
                "LOOK" -> "اضغط على الصورة لمركز منطقة التصويب"
                "SWIPE" -> "اضغط على الصورة لنقطة بداية السحب"
                "ORDER" -> "اضغط على الصورة لنقطة الضغطة الأولى"
                else -> "اضغط على الصورة لوضع العنصر"
            }
        )
    }

    private fun place(type: String, fx: Float, fy: Float) {
        mode = Mode.NONE
        hideBanner()
        when (type) {
            "BTN" -> InputCapture.ask(this, "اضغط الزر المراد ربطه على اليد أو الكيبورد، أو اختر زر الماوس.") { input ->
                profile.items += Mapper.Binding("BTN", fx, fy, 0.07f, input)
                save()
            }
            "STICK" -> chooseSource(fx, fy, "STICK", 0.16f,
                listOf("عصا اليد اليسرى" to "S:LEFT", "عصا اليد اليمنى" to "S:RIGHT", "W A S D" to "S:WASD", "أسهم الاتجاهات" to "S:ARROWS"))
            "LOOK" -> chooseSource(fx, fy, "LOOK", 0.25f,
                listOf("حركة الماوس" to "M:LOOK", "العصا اليمنى لليد" to "S:RIGHT"))
            "MULTI" -> InputCapture.ask(this, "اضغط الزر الذي يكرّر الضغط أثناء الإمساك به.") { input ->
                askRate(10) { rate ->
                    profile.items += Mapper.Binding("MULTI", fx, fy, 0.07f, input, rate.toString())
                    save()
                }
            }
            "SWIPE" -> InputCapture.ask(this, "اضغط الزر الذي ينفّذ السحب.") { input ->
                cur = Mapper.Binding("SWIPE", fx, fy, 0.07f, input, "$fx,$fy,300")
                mode = Mode.SWIPE_END
                showBanner("الآن اضغط على الصورة لنقطة نهاية السحب")
            }
            "ORDER" -> InputCapture.ask(this, "اضغط الزر الذي يشغّل التسلسل.") { input ->
                val b = Mapper.Binding("ORDER", fx, fy, 0.07f, input, "120")
                profile.items += b
                cur = b
                mode = Mode.ORDER_PTS
                showBanner("اضغط النقاط التالية بالترتيب ثم «تم»", done = true)
                editor.invalidate()
            }
            "MACRO" -> InputCapture.ask(this, "اضغط الزر الذي يشغّل الماكرو.") { input ->
                val b = Mapper.Binding("MACRO", fx, fy, 0.07f, input, "")
                macroDraft = "# click x y | hold x y ms | multiclick x y n gap | slide x1 y1 x2 y2 ms | wait ms\n"
                macroEditor(b, true)
            }
        }
    }

    private fun chooseSource(fx: Float, fy: Float, type: String, r: Float, opts: List<Pair<String, String>>) {
        val body = PandaUi.column(this)
        lateinit var dlg: android.app.AlertDialog
        for ((label, id) in opts) {
            body.addView(PandaUi.chip(this, label) {
                dlg.dismiss()
                if (type == "LOOK") profile.items.removeAll { it.type == "LOOK" }
                profile.items += Mapper.Binding(type, fx, fy, r, id)
                save()
                if (type == "LOOK") Toast.makeText(this, "في وضع العرض اضغط «التقاط الماوس» ليتحكم الماوس بالنظر", Toast.LENGTH_LONG).show()
            }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(6) })
        }
        dlg = PandaUi.dialog(this, "مصدر الإدخال", body, ok = null, cancel = "إلغاء")
        dlg.show()
    }

    private fun askRate(def: Int, onOk: (Int) -> Unit) {
        var v = def
        val row = PandaUi.seekRow(this, "عدد الضغطات في الثانية", 1, 40, def, { "$it" }) { v = it }
        PandaUi.dialog(this, "سرعة التكرار", row, ok = "موافق", cancel = "إلغاء") { onOk(v) }.show()
    }

    private fun askMs(title: String, def: Int, lo: Int, hi: Int, onOk: (Int) -> Unit) {
        var v = def
        val row = PandaUi.seekRow(this, "المدة", lo, hi, def, { "$it ms" }) { v = it }
        PandaUi.dialog(this, title, row, ok = "موافق", cancel = "إلغاء") { onOk(v) }.show()
    }

    private fun finishOrder() {
        mode = Mode.NONE
        hideBanner()
        val b = cur
        cur = null
        if (b != null) {
            val interval = b.data.split(";").firstOrNull()?.toIntOrNull() ?: 120
            askMs("الفاصل بين الضغطات", interval, 20, 1500) { ms ->
                b.data = ms.toString() + b.data.substringAfter(";", "").let { if (it.isEmpty()) "" else ";$it" }
                save()
            }
            save()
        }
    }

    /** محرّر الماكرو: سكربت نصي + أزرار إدراج أوامر + التقاط نقطة من الصورة. */
    private fun macroEditor(b: Mapper.Binding, isNew: Boolean) {
        val body = PandaUi.column(this)
        val et = EditText(this).apply {
            setText(macroDraft.ifEmpty { b.data })
            typeface = Typeface.MONOSPACE
            textSize = 13f
            setTextColor(PandaUi.INK)
            minLines = 6
            gravity = Gravity.TOP
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            background = PandaUi.rounded(PandaUi.BG, dp(10))
            setPadding(dp(10), dp(8), dp(10), dp(8))
        }
        body.addView(et)
        val chips = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, dp(8), 0, 0) }
        val hs = android.widget.HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; addView(chips) }
        fun cmd(label: String, line: String) = PandaUi.chip(this, label) {
            et.append((if (et.text.isEmpty() || et.text.endsWith("\n")) "" else "\n") + line + "\n")
        }.also { chips.addView(it, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginEnd = dp(6) }) }
        cmd("click", "click 0.5 0.5")
        cmd("hold", "hold 0.5 0.5 500")
        cmd("multiclick", "multiclick 0.5 0.5 5 60")
        cmd("slide", "slide 0.3 0.5 0.7 0.5 300")
        cmd("wait", "wait 200")
        body.addView(hs)
        body.addView(PandaUi.iconChip(this, Ic.POINTER, "إدراج click من نقطة على الصورة") {
            macroDraft = et.text.toString()
            cur = b
            pickIsNew = isNew
            // نغلق الحوار الحالي عبر نافذته ثم ننتظر الضغط على الصورة
            lastMacroDialog?.dismiss()
            mode = Mode.MACRO_PICK
            showBanner("اضغط على الصورة لإدراج نقطة")
        }.apply { (layoutParams as? ViewGroup.MarginLayoutParams)?.topMargin = dp(8) })
        body.addView(PandaUi.text(this, "الإحداثيات من 0 إلى 1 (نسبة من الشاشة) أو بكسلات. السطر الذي يبدأ بـ # تعليق.", 11f, PandaUi.SUB))
        val dlg = PandaUi.dialog(this, "ماكرو: ${Mapper.label(b.input)}", body, ok = "حفظ", cancel = "إلغاء") {
            b.data = et.text.toString()
            if (isNew && b !in profile.items) profile.items += b
            macroDraft = ""
            save()
        }
        lastMacroDialog = dlg
        dlg.show()
    }

    private var lastMacroDialog: android.app.AlertDialog? = null
    private var pickIsNew = false

    private fun options(b: Mapper.Binding) {
        val body = PandaUi.column(this)
        lateinit var dlg: android.app.AlertDialog
        fun item(label: String, ic: Ic = Ic.PENCIL, danger: Boolean = false, f: () -> Unit) = body.addView(
            PandaUi.iconChip(this, ic, label, false, danger) { dlg.dismiss(); f() },
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(6) }
        )
        if (b.type in Mapper.PRESS_TYPES) item("إعادة ربط الإدخال (${Mapper.label(b.input)})") {
            InputCapture.ask(this, "اضغط الزر الجديد.") { b.input = it; save() }
        }
        if (b.type == "STICK") item("تغيير مصدر العصا") {
            val opts = listOf("عصا اليد اليسرى" to "S:LEFT", "عصا اليد اليمنى" to "S:RIGHT", "W A S D" to "S:WASD", "أسهم الاتجاهات" to "S:ARROWS")
            val bd = PandaUi.column(this)
            lateinit var d2: android.app.AlertDialog
            for ((l, id) in opts) bd.addView(PandaUi.chip(this, l) { b.input = id; save(); d2.dismiss() },
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(6) })
            d2 = PandaUi.dialog(this, "مصدر العصا", bd, ok = null, cancel = "إلغاء"); d2.show()
        }
        if (b.type == "LOOK") item("تبديل المصدر (ماوس / عصا يمنى)") {
            b.input = if (b.input == "M:LOOK") "S:RIGHT" else "M:LOOK"; save()
        }
        when (b.type) {
            "MULTI" -> item("سرعة التكرار") { askRate(b.data.toIntOrNull() ?: 10) { b.data = it.toString(); save() } }
            "SWIPE" -> {
                item("إعادة تحديد نقطة النهاية") {
                    cur = b; mode = Mode.SWIPE_END
                    showBanner("اضغط على الصورة لنقطة نهاية السحب")
                }
                item("مدة السحب") {
                    val p = b.data.split(",")
                    askMs("مدة السحب", p.getOrNull(2)?.toIntOrNull() ?: 300, 50, 1500) { ms ->
                        b.data = "${p.getOrNull(0) ?: b.fx},${p.getOrNull(1) ?: b.fy},$ms"; save()
                    }
                }
            }
            "ORDER" -> {
                item("إعادة تعيين النقاط") {
                    b.data = b.data.substringBefore(";")
                    cur = b; mode = Mode.ORDER_PTS
                    showBanner("اضغط النقاط بالترتيب ثم «تم»", done = true)
                    editor.invalidate()
                }
                item("الفاصل بين الضغطات") {
                    askMs("الفاصل بين الضغطات", b.data.substringBefore(";").toIntOrNull() ?: 120, 20, 1500) { ms ->
                        b.data = ms.toString() + (if (b.data.contains(";")) ";" + b.data.substringAfter(";") else ""); save()
                    }
                }
            }
            "MACRO" -> item("تعديل السكربت") { macroDraft = ""; macroEditor(b, false) }
        }
        item("حذف", Ic.TRASH, true) { profile.items.remove(b); save() }
        dlg = PandaUi.dialog(this, "${Mapper.typeLabel(b.type)}: ${Mapper.label(b.input)}", body, ok = null, cancel = "إغلاق")
        dlg.show()
    }

    /** ضغطة على الصورة أثناء تدفّق متعدد الخطوات. */
    private fun canvasTap(fx: Float, fy: Float) {
        when (mode) {
            Mode.PLACE -> place(pendType, fx, fy)
            Mode.SWIPE_END -> {
                val b = cur ?: return
                val ms = b.data.split(",").getOrNull(2)?.toIntOrNull() ?: 300
                mode = Mode.NONE
                hideBanner()
                askMs("مدة السحب", ms, 50, 1500) { v ->
                    b.data = "$fx,$fy,$v"
                    if (b !in profile.items) profile.items += b
                    cur = null
                    save()
                }
            }
            Mode.ORDER_PTS -> {
                val b = cur ?: return
                b.data = b.data + ";%.4f,%.4f".format(java.util.Locale.US, fx, fy)
                editor.invalidate()
            }
            Mode.MACRO_PICK -> {
                val b = cur ?: return
                macroDraft += "click %.3f %.3f\n".format(java.util.Locale.US, fx, fy)
                mode = Mode.NONE
                hideBanner()
                macroEditor(b, pickIsNew)
            }
            Mode.NONE -> {}
        }
    }

    // ---------- المحرّر المرئي ----------

    private inner class EditorView(ctx: Context) : View(ctx) {
        var bg: android.graphics.Bitmap? = null
        private val painter = KeymapPainter(resources.displayMetrics.density)
        private val fillP = Paint(Paint.ANTI_ALIAS_FLAG)
        private val bgP = Paint().apply { alpha = 120 }
        private val grid = Paint().apply { color = 0x18FFFFFF; strokeWidth = 1f }
        private var dragging: Mapper.Binding? = null
        private var resizing: Mapper.Binding? = null
        private var moved = false
        private var dx = 0f
        private var dy = 0f
        private val area = RectF()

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

        private fun layoutArea() {
            val w = width.toFloat()
            val h = height.toFloat()
            val r = ratio
            var aw = w
            var ah = w / r
            if (ah > h) { ah = h; aw = h * r }
            area.set((w - aw) / 2, (h - ah) / 2, (w + aw) / 2, (h + ah) / 2)
        }

        override fun onDraw(c: Canvas) {
            layoutArea()
            fillP.color = 0xFF0B0B0B.toInt()
            c.drawRect(area, fillP)
            bg?.let { c.drawBitmap(it, null, area, bgP) }
            for (i in 1 until 10) {
                c.drawLine(area.left + area.width() * i / 10, area.top, area.left + area.width() * i / 10, area.bottom, grid)
                c.drawLine(area.left, area.top + area.height() * i / 10, area.right, area.top + area.height() * i / 10, grid)
            }
            painter.draw(c, area, profile.items, 1f, editing = true)
            val sb = cur
            if (mode == Mode.SWIPE_END && sb != null) painter.draw(c, area, listOf(sb), 1f)
        }

        private fun near(x: Float, y: Float, p: Pair<Float, Float>, r: Float) = hypot(x - p.first, y - p.second) <= r

        private fun hitBody(x: Float, y: Float): Mapper.Binding? {
            for (b in profile.items.reversed()) {
                if (hypot(x - painter.cx(b, area), y - painter.cy(b, area)) <= painter.rad(b, area)) return b
            }
            return null
        }

        override fun onTouchEvent(e: MotionEvent): Boolean {
            when (e.action) {
                MotionEvent.ACTION_DOWN -> {
                    moved = false
                    dragging = null
                    resizing = null
                    if (mode != Mode.NONE) return true
                    // شارة الحذف أولاً ثم المقبض ثم الجسم
                    for (b in profile.items.reversed()) {
                        if (near(e.x, e.y, painter.badge(b, area), dp(16).toFloat())) {
                            profile.items.remove(b)
                            save()
                            return true
                        }
                    }
                    for (b in profile.items.reversed()) {
                        if (near(e.x, e.y, painter.handle(b, area), dp(16).toFloat())) {
                            resizing = b
                            return true
                        }
                    }
                    dragging = hitBody(e.x, e.y)
                    dragging?.let {
                        dx = e.x - painter.cx(it, area)
                        dy = e.y - painter.cy(it, area)
                    }
                }
                MotionEvent.ACTION_MOVE -> {
                    resizing?.let {
                        val r = hypot(e.x - painter.cx(it, area), e.y - painter.cy(it, area)) / 1.02f
                        it.radius = (r / area.height()).coerceIn(0.03f, 0.45f)
                        invalidate()
                        return true
                    }
                    dragging?.let {
                        if (hypot(e.x - painter.cx(it, area) - dx, e.y - painter.cy(it, area) - dy) > dp(6)) moved = true
                        if (moved) {
                            it.fx = ((e.x - dx - area.left) / area.width()).coerceIn(0f, 1f)
                            it.fy = ((e.y - dy - area.top) / area.height()).coerceIn(0f, 1f)
                            invalidate()
                        }
                    }
                }
                MotionEvent.ACTION_UP -> {
                    val rs = resizing
                    val d = dragging
                    dragging = null
                    resizing = null
                    if (rs != null) {
                        save()
                    } else if (d != null) {
                        if (moved) save() else options(d)
                    } else if (mode != Mode.NONE && area.contains(e.x, e.y)) {
                        canvasTap(((e.x - area.left) / area.width()).coerceIn(0f, 1f), ((e.y - area.top) / area.height()).coerceIn(0f, 1f))
                    }
                }
            }
            return true
        }
    }
}
