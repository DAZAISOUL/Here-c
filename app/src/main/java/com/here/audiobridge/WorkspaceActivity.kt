package com.here.audiobridge

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import org.json.JSONArray
import org.json.JSONObject

/**
 * مساحة العمل: اختر تخطيطًا (نصفان، ثلاثة، 2×2…) وعيّن تطبيقًا لكل مكان،
 * ثم افتحها كلها دفعة واحدة على الشاشة الخارجية، أو احفظها كقالب.
 */
class WorkspaceActivity : Activity() {

    private val handler = Handler(Looper.getMainLooper())
    private val prefs by lazy { getSharedPreferences("audiobridge", MODE_PRIVATE) }
    private var layout = Layouts.all[1]
    private val pkgs = arrayOfNulls<String>(4)
    private lateinit var slotsView: SlotsView
    private lateinit var chips: LinearLayout
    private lateinit var savedBox: LinearLayout
    private lateinit var status: TextView

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = Color.parseColor("#0E1320")
        window.navigationBarColor = Color.parseColor("#0E1320")

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(36), dp(16), dp(24))
            setBackgroundColor(Color.parseColor("#0E1320"))
        }
        root.addView(text("مساحة العمل", 26f, Color.WHITE, true))
        root.addView(text("وزّع عدة تطبيقات على الشاشة الكبيرة: اختر التخطيط ثم اضغط كل مربع لتعيين تطبيقه.", 14f, 0xFF9AA7BD.toInt()))

        chips = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        root.addView(HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            addView(chips)
            setPadding(0, dp(14), 0, dp(10))
        })
        renderChips()

        slotsView = SlotsView(this)
        root.addView(slotsView, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        root.addView(button("فتح التخطيط على الشاشة الخارجية", true) { applyLayout() })
        root.addView(button("استعمال هذا التخطيط في «المتابعة التلقائية»", false) { useForFollow() })
        root.addView(button("حفظ كقالب", false) { saveTemplate() })
        root.addView(button("مسح الاختيارات", false) {
            pkgs.fill(null)
            slotsView.invalidate()
        })

        status = text("", 14f, 0xFF5EEAD4.toInt())
        status.setPadding(0, dp(10), 0, dp(6))
        root.addView(status)

        root.addView(text("قوالبي", 18f, Color.WHITE, true).apply { setPadding(0, dp(14), 0, dp(4)) })
        root.addView(text("اضغط لفتح القالب، واضغط مطوّلًا لحذفه.", 12f, 0xFF9AA7BD.toInt()))
        savedBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        root.addView(savedBox)
        renderSaved()

        setContentView(ScrollView(this).apply {
            setBackgroundColor(Color.parseColor("#0E1320"))
            addView(root)
        })
    }

    // ---------- عناصر واجهة ----------

    private fun text(t: String, size: Float, color: Int, bold: Boolean = false) = TextView(this).apply {
        text = t
        textSize = size
        setTextColor(color)
        if (bold) setTypeface(typeface, android.graphics.Typeface.BOLD)
        setPadding(0, dp(4), 0, dp(4))
    }

    private fun button(label: String, accent: Boolean, onClick: () -> Unit) = Button(this).apply {
        text = label
        isAllCaps = false
        textSize = 15f
        stateListAnimator = null
        setTextColor(if (accent) Color.parseColor("#04302B") else Color.WHITE)
        background = GradientDrawable().apply {
            cornerRadius = dp(14).toFloat()
            setColor(if (accent) Color.parseColor("#2DD4BF") else Color.parseColor("#1B2438"))
        }
        setPadding(dp(16), dp(14), dp(16), dp(14))
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            .apply { topMargin = dp(8) }
        setOnClickListener { onClick() }
    }

    private fun renderChips() {
        chips.removeAllViews()
        for (l in Layouts.all) {
            val sel = l.id == layout.id
            chips.addView(Button(this).apply {
                text = l.name
                isAllCaps = false
                textSize = 14f
                stateListAnimator = null
                setTextColor(if (sel) Color.parseColor("#04302B") else Color.WHITE)
                background = GradientDrawable().apply {
                    cornerRadius = dp(20).toFloat()
                    setColor(if (sel) Color.parseColor("#2DD4BF") else Color.parseColor("#1B2438"))
                }
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(44))
                    .apply { marginEnd = dp(8) }
                setOnClickListener {
                    this@WorkspaceActivity.layout = l
                    renderChips()
                    slotsView.invalidate()
                }
            })
        }
    }

    // ---------- الإجراءات ----------

    private fun applyLayout() {
        if (ExternalLauncher.externalDisplay(this) == null) {
            status.text = "لا توجد شاشة خارجية مستقلة. فعّل وضع سطح المكتب أولًا."
            return
        }
        var delay = 0L
        var n = 0
        layout.slots.forEachIndexed { i, frac ->
            val pkg = pkgs[i] ?: return@forEachIndexed
            val intent = packageManager.getLaunchIntentForPackage(pkg) ?: return@forEachIndexed
            n++
            handler.postDelayed({
                ExternalLauncher.launchSlot(this, intent, frac) { m -> runOnUiThread { status.text = m } }
            }, delay)
            delay += 1500
        }
        status.text = if (n == 0) "اختر تطبيقًا واحدًا على الأقل" else "جارٍ فتح $n تطبيق…"
    }

    private fun useForFollow() {
        getSharedPreferences("follow", Context.MODE_PRIVATE).edit().putString("layout", layout.id).apply()
        status.text = "المتابعة التلقائية ستوزّع التطبيقات الجديدة على «${layout.name}» بالترتيب."
    }

    private fun saveTemplate() {
        val input = EditText(this).apply {
            hint = "اسم القالب"
            setTextColor(Color.WHITE)
            setHintTextColor(0xFF8B97AD.toInt())
        }
        AlertDialog.Builder(this).setTitle("حفظ كقالب").setView(input)
            .setPositiveButton("حفظ") { _, _ ->
                val name = input.text.toString().trim().ifEmpty { "قالب ${loadSaved().length() + 1}" }
                val o = JSONObject().put("name", name).put("layout", layout.id)
                    .put("pkgs", JSONArray().also { a -> pkgs.forEach { a.put(it ?: "") } })
                val arr = loadSaved().put(o)
                prefs.edit().putString("workspaces", arr.toString()).apply()
                renderSaved()
                status.text = "حُفظ القالب «$name»"
            }
            .setNegativeButton("إلغاء", null).show()
    }

    private fun loadSaved(): JSONArray = try {
        JSONArray(prefs.getString("workspaces", "[]"))
    } catch (_: Exception) {
        JSONArray()
    }

    private fun renderSaved() {
        savedBox.removeAllViews()
        val arr = loadSaved()
        if (arr.length() == 0) {
            savedBox.addView(text("لا توجد قوالب محفوظة بعد.", 13f, 0xFF6B778C.toInt()))
            return
        }
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            val lay = Layouts.byId(o.optString("layout"))
            val ps = o.optJSONArray("pkgs") ?: JSONArray()
            val names = (0 until ps.length()).map { ps.optString(it) }.filter { it.isNotEmpty() }
                .joinToString(" • ") { AppPicker.label(this, it) }
            savedBox.addView(button("${o.optString("name")}  —  ${lay.name}\n$names", false) {
                layout = lay
                pkgs.fill(null)
                for (k in 0 until minOf(ps.length(), 4)) pkgs[k] = ps.optString(k).ifEmpty { null }
                renderChips()
                slotsView.invalidate()
                applyLayout()
            }.apply {
                setOnLongClickListener {
                    AlertDialog.Builder(this@WorkspaceActivity).setTitle("حذف القالب؟")
                        .setPositiveButton("حذف") { _, _ ->
                            val n = JSONArray()
                            for (k in 0 until arr.length()) if (k != i) n.put(arr.get(k))
                            prefs.edit().putString("workspaces", n.toString()).apply()
                            renderSaved()
                        }.setNegativeButton("إلغاء", null).show()
                    true
                }
            })
        }
    }

    // ---------- معاينة المواضع ----------

    private inner class SlotsView(ctx: Context) : View(ctx) {
        private val bg = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#111827") }
        private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#1B2438") }
        private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#2DD4BF"); style = Paint.Style.STROKE; strokeWidth = dp(2).toFloat()
        }
        private val txt = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE; textSize = dp(14).toFloat(); textAlign = Paint.Align.CENTER
        }
        private val hint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#6B778C"); textSize = dp(13).toFloat(); textAlign = Paint.Align.CENTER
        }
        private val rects = ArrayList<RectF>()

        override fun onMeasure(w: Int, h: Int) {
            val width = MeasureSpec.getSize(w)
            val ext = ExternalLauncher.externalDisplay(context)
            val ratio = if (ext != null) {
                val p = android.graphics.Point()
                @Suppress("DEPRECATION")
                ext.getRealSize(p)
                p.x.toFloat() / p.y.toFloat()
            } else 21f / 9f
            setMeasuredDimension(width, (width / ratio.coerceIn(1.2f, 3f)).toInt())
        }

        override fun onDraw(c: Canvas) {
            val r = dp(16).toFloat()
            c.drawRoundRect(0f, 0f, width.toFloat(), height.toFloat(), r, r, bg)
            rects.clear()
            val m = dp(6).toFloat()
            layout.slots.forEachIndexed { i, f ->
                val rc = RectF(f.left * width + m, f.top * height + m, f.right * width - m, f.bottom * height - m)
                rects += rc
                c.drawRoundRect(rc, dp(10).toFloat(), dp(10).toFloat(), fill)
                c.drawRoundRect(rc, dp(10).toFloat(), dp(10).toFloat(), stroke)
                val pkg = pkgs[i]
                if (pkg == null) {
                    c.drawText("+", rc.centerX(), rc.centerY() + dp(2), txt.apply { textSize = dp(26).toFloat() })
                    c.drawText("اضغط للاختيار", rc.centerX(), rc.centerY() + dp(24), hint)
                    txt.textSize = dp(14).toFloat()
                } else {
                    val ic = AppPicker.icon(context, pkg)
                    val s = minOf(dp(52), (rc.height() / 2).toInt(), (rc.width() / 2).toInt())
                    ic?.setBounds((rc.centerX() - s / 2).toInt(), (rc.centerY() - s / 2 - dp(8)).toInt(),
                        (rc.centerX() + s / 2).toInt(), (rc.centerY() + s / 2 - dp(8)).toInt())
                    ic?.draw(c)
                    c.drawText(AppPicker.label(context, pkg).take(16), rc.centerX(), rc.centerY() + s / 2 + dp(14), txt)
                }
            }
        }

        override fun onTouchEvent(e: MotionEvent): Boolean {
            if (e.action == MotionEvent.ACTION_UP) {
                val i = rects.indexOfFirst { it.contains(e.x, e.y) }
                if (i >= 0) AppPicker.pick(this@WorkspaceActivity, "التطبيق للمكان ${i + 1}") {
                    pkgs[i] = it
                    invalidate()
                }
            }
            return true
        }
    }
}
