package com.here.audiobridge

import android.app.Activity
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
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
        window.statusBarColor = PandaUi.ORANGE
        window.navigationBarColor = PandaUi.BG

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), 0, dp(14), dp(28))
            setBackgroundColor(PandaUi.BG)
        }
        root.addView(PandaUi.header(this, "مساحة العمل", "وزّع عدة تطبيقات على الشاشة الكبيرة", Ic.WINDOWS),
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        root.addView(PandaUi.text(this, "اختر التخطيط ثم اضغط كل مربع لتعيين تطبيقه.", 13f, PandaUi.SUB).apply {
            setPadding(dp(4), dp(14), 0, dp(6))
        })
        chips = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        root.addView(HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            addView(chips)
            setPadding(0, dp(2), 0, dp(10))
        })
        renderChips()

        slotsView = SlotsView(this)
        root.addView(slotsView, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        root.addView(PandaUi.actionButton(this, "فتح التخطيط على الشاشة الخارجية", Ic.PLAY, true) { applyLayout() })
        root.addView(PandaUi.actionButton(this, "استعمال هذا التخطيط في «المتابعة التلقائية»", Ic.SYNC, false) { useForFollow() })
        root.addView(PandaUi.actionButton(this, "حفظ كقالب", Ic.FOLDER, false) { saveTemplate() })
        root.addView(PandaUi.actionButton(this, "مسح الاختيارات", Ic.TRASH, false) {
            pkgs.fill(null)
            slotsView.invalidate()
        })

        status = PandaUi.text(this, "", 13.5f, PandaUi.C_ORANGE, true)
        status.setPadding(dp(4), dp(12), 0, dp(4))
        root.addView(status)

        root.addView(LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(4), dp(18), 0, dp(4))
            addView(PandaUi.iconView(this@WorkspaceActivity, Ic.LAYERS, PandaUi.C_ORANGE, 20))
            addView(PandaUi.text(this@WorkspaceActivity, "قوالبي", 16f, PandaUi.INK, true).apply { setPadding(dp(8), 0, 0, 0) })
        })
        root.addView(PandaUi.text(this, "اضغط لفتح القالب، واضغط مطوّلًا لحذفه.", 12f, PandaUi.SUB).apply { setPadding(dp(4), 0, 0, dp(4)) })
        savedBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        root.addView(savedBox)
        renderSaved()

        val maxW = minOf(dp(680), resources.displayMetrics.widthPixels)
        setContentView(ScrollView(this).apply {
            setBackgroundColor(PandaUi.BG)
            addView(root, android.widget.FrameLayout.LayoutParams(maxW, ViewGroup.LayoutParams.WRAP_CONTENT)
                .apply { gravity = Gravity.CENTER_HORIZONTAL })
        })
    }

    private fun renderChips() {
        chips.removeAllViews()
        for (l in Layouts.all) {
            val sel = l.id == layout.id
            chips.addView(PandaUi.chip(this, l.name, sel) {
                this@WorkspaceActivity.layout = l
                renderChips()
                slotsView.invalidate()
            }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(40)).apply { marginEnd = dp(8) })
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
            setTextColor(PandaUi.INK)
        }
        PandaUi.dialog(this, "حفظ كقالب", input, ok = "حفظ", cancel = "إلغاء") {
            val name = input.text.toString().trim().ifEmpty { "قالب ${loadSaved().length() + 1}" }
            val o = JSONObject().put("name", name).put("layout", layout.id)
                .put("pkgs", JSONArray().also { a -> pkgs.forEach { a.put(it ?: "") } })
            val arr = loadSaved().put(o)
            prefs.edit().putString("workspaces", arr.toString()).apply()
            renderSaved()
            status.text = "حُفظ القالب «$name»"
        }.show()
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
            savedBox.addView(PandaUi.text(this, "لا توجد قوالب محفوظة بعد.", 13f, PandaUi.SUB).apply { setPadding(dp(4), dp(6), 0, 0) })
            return
        }
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            val lay = Layouts.byId(o.optString("layout"))
            val ps = o.optJSONArray("pkgs") ?: JSONArray()
            val names = (0 until ps.length()).map { ps.optString(it) }.filter { it.isNotEmpty() }
                .joinToString(" • ") { AppPicker.label(this, it) }
            val card = PandaUi.card(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                isClickable = true
                background = Ui.ripple(Ui.rounded(Color.WHITE, dp(20).toFloat(), PandaUi.LINE, dp(1)), PandaUi.ORANGE)
            }
            card.addView(PandaUi.iconBox(this, Ic.WINDOWS, PandaUi.C_VIOLET, 42, 22, 13))
            val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(12), 0, 0, 0) }
            col.addView(PandaUi.text(this, "${o.optString("name")}  ·  ${lay.name}", 14.5f, PandaUi.INK, true))
            col.addView(PandaUi.text(this, names.ifEmpty { "بلا تطبيقات" }, 12f, PandaUi.SUB))
            card.addView(col, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            card.setOnClickListener {
                layout = lay
                pkgs.fill(null)
                for (k in 0 until minOf(ps.length(), 4)) pkgs[k] = ps.optString(k).ifEmpty { null }
                renderChips()
                slotsView.invalidate()
                applyLayout()
            }
            card.setOnLongClickListener {
                PandaUi.dialog(this, "حذف القالب؟", View(this), ok = "حذف", cancel = "إلغاء") {
                    val n = JSONArray()
                    for (k in 0 until arr.length()) if (k != i) n.put(arr.get(k))
                    prefs.edit().putString("workspaces", n.toString()).apply()
                    renderSaved()
                }.show()
                true
            }
            savedBox.addView(card)
        }
    }

    // ---------- معاينة المواضع ----------

    private inner class SlotsView(ctx: Context) : View(ctx) {
        private val bg = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF1F2937.toInt() }
        private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
        private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = PandaUi.ORANGE; style = Paint.Style.STROKE; strokeWidth = dp(2).toFloat()
        }
        private val txt = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = PandaUi.INK; textSize = dp(13).toFloat(); textAlign = Paint.Align.CENTER
            typeface = android.graphics.Typeface.DEFAULT_BOLD
        }
        private val hint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = PandaUi.SUB; textSize = dp(12).toFloat(); textAlign = Paint.Align.CENTER
        }
        private val plus = Icons.drawable(ctx, Ic.PLUS, PandaUi.C_ORANGE, 28)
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
            val r = dp(18).toFloat()
            c.drawRoundRect(0f, 0f, width.toFloat(), height.toFloat(), r, r, bg)
            rects.clear()
            val m = dp(7).toFloat()
            layout.slots.forEachIndexed { i, f ->
                val rc = RectF(f.left * width + m, f.top * height + m, f.right * width - m, f.bottom * height - m)
                rects += rc
                c.drawRoundRect(rc, dp(12).toFloat(), dp(12).toFloat(), fill)
                val pkg = pkgs[i]
                if (pkg == null) {
                    val s = dp(28)
                    plus.setBounds((rc.centerX() - s / 2).toInt(), (rc.centerY() - s / 2 - dp(8)).toInt(),
                        (rc.centerX() + s / 2).toInt(), (rc.centerY() + s / 2 - dp(8)).toInt())
                    plus.draw(c)
                    c.drawText("اضغط للاختيار", rc.centerX(), rc.centerY() + dp(24), hint)
                } else {
                    c.drawRoundRect(rc, dp(12).toFloat(), dp(12).toFloat(), stroke)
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
