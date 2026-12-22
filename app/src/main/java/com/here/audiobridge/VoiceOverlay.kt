package com.here.audiobridge

import android.content.Context
import android.content.Intent
import android.graphics.PixelFormat
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast

/** صف مقطع موحّد (للنافذة العائمة وللشاشة الرئيسية). */
object VoiceRows {
    fun row(ctx: Context, item: MicBridge.Item, onClick: () -> Unit): View {
        val d = ctx.resources.displayMetrics.density
        val playing = MicBridge.playing == item.name
        return LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, (6 * d).toInt(), 0, (6 * d).toInt())
            addView(PandaUi.iconBox(ctx, if (playing) Ic.STOP else if (item.video) Ic.VIDEO else Ic.PLAY,
                if (playing) PandaUi.C_RED else PandaUi.C_GREEN, 36, 18, 11))
            addView(PandaUi.text(ctx, item.name, 13.5f, PandaUi.INK, playing).apply {
                maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END; setPadding((10 * d).toInt(), 0, (6 * d).toInt(), 0)
            }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            isClickable = true
            setOnClickListener { onClick() }
        }
    }

    fun toggle(ctx: Context, item: MicBridge.Item, onError: (String) -> Unit) {
        if (MicBridge.playing == item.name) { MicBridge.stopPlay(); return }
        Thread {
            val e = MicBridge.play(ctx.applicationContext, item)
            if (e.isNotEmpty()) onError(e)
        }.start()
    }
}

/**
 * زر عائم قابل للسحب فوق أي تطبيق، يفتح لوحة صغيرة للتحكم بالمايك الافتراضي
 * (تفعيل/إيقاف، أحدث ملفات الجهاز، مقاطعي، إيقاف مؤقت/إيقاف/تكرار) دون الرجوع للتطبيق.
 * تُدار من VoiceService.
 */
object VoiceOverlay {

    private val ui = Handler(Looper.getMainLooper())
    private var wm: WindowManager? = null
    private var bubble: FrameLayout? = null
    private var panel: View? = null
    private var ctx: Context? = null
    private var tab = 0 // 0 = الأحدث على الجهاز، 1 = مقاطعي
    private var recent: List<MicBridge.Item> = emptyList()
    private var panelBody: LinearLayout? = null
    private var statusText: TextView? = null
    private var toggleLabel: TextView? = null
    private var nowText: TextView? = null
    private var bx = -1
    private var by = 0

    private fun dp(v: Int) = (v * (ctx?.resources?.displayMetrics?.density ?: 3f)).toInt()

    fun show(c: Context) {
        ui.post {
            if (bubble != null) { updateBubble(); return@post }
            if (!Settings.canDrawOverlays(c)) return@post
            ctx = c.applicationContext
            wm = c.getSystemService(WindowManager::class.java)
            val sp = c.getSharedPreferences("voice", Context.MODE_PRIVATE)
            bx = sp.getInt("ox", -1); by = sp.getInt("oy", dp(200))
            addBubble()
            MicBridge.overlayState = { ui.post { refreshPanel() ; updateBubble() } }
        }
    }

    fun hide() {
        ui.post {
            MicBridge.overlayState = null
            closePanel()
            bubble?.let { try { wm?.removeView(it) } catch (_: Throwable) { } }
            bubble = null
        }
    }

    private fun overlayType() = WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY

    private fun addBubble() {
        val c = ctx ?: return
        val size = dp(54)
        val v = FrameLayout(c).apply {
            addView(PandaUi.iconView(c, Ic.RECORD, PandaUi.ON_ACCENT, 26), FrameLayout.LayoutParams(dp(26), dp(26), Gravity.CENTER))
        }
        val lp = WindowManager.LayoutParams(
            size, size, overlayType(),
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            val sw = c.resources.displayMetrics.widthPixels
            x = if (bx < 0) sw - size - dp(8) else bx
            y = by
        }
        var downX = 0f; var downY = 0f; var startX = 0; var startY = 0; var moved = false
        v.setOnTouchListener { _, e ->
            when (e.action) {
                MotionEvent.ACTION_DOWN -> { downX = e.rawX; downY = e.rawY; startX = lp.x; startY = lp.y; moved = false }
                MotionEvent.ACTION_MOVE -> {
                    val dx = e.rawX - downX; val dy = e.rawY - downY
                    if (Math.abs(dx) > dp(6) || Math.abs(dy) > dp(6)) moved = true
                    if (moved) {
                        lp.x = (startX + dx).toInt(); lp.y = (startY + dy).toInt()
                        try { wm?.updateViewLayout(v, lp) } catch (_: Throwable) { }
                        if (panel != null) closePanel()
                    }
                }
                MotionEvent.ACTION_UP -> {
                    if (moved) {
                        bx = lp.x; by = lp.y
                        c.getSharedPreferences("voice", Context.MODE_PRIVATE).edit().putInt("ox", bx).putInt("oy", by).apply()
                    } else togglePanel(lp)
                }
            }
            true
        }
        bubble = v
        try { wm?.addView(v, lp) } catch (_: Throwable) { bubble = null; return }
        updateBubble()
    }

    private fun updateBubble() {
        val v = bubble ?: return
        val on = MicBridge.enabled
        v.background = android.graphics.drawable.GradientDrawable().apply {
            shape = android.graphics.drawable.GradientDrawable.OVAL
            setColor(if (on) PandaUi.C_GREEN else PandaUi.ORANGE)
            setStroke(dp(if (MicBridge.playing != null) 3 else 1), if (MicBridge.playing != null) PandaUi.C_RED else 0x66FFFFFF)
        }
        v.elevation = dp(6).toFloat()
    }

    private fun togglePanel(bl: WindowManager.LayoutParams) {
        if (panel != null) { closePanel(); return }
        openPanel(bl)
    }

    private fun closePanel() {
        panel?.let { try { wm?.removeView(it) } catch (_: Throwable) { } }
        panel = null; panelBody = null; statusText = null; toggleLabel = null; nowText = null
    }

    private fun openPanel(bl: WindowManager.LayoutParams) {
        val c = ctx ?: return
        val dm = c.resources.displayMetrics
        val w = minOf(dp(330), dm.widthPixels - dp(16))
        val maxH = (dm.heightPixels * 0.62f).toInt()

        val box = LinearLayout(c).apply {
            orientation = LinearLayout.VERTICAL
            background = Ui.rounded(PandaUi.CARD, dp(20).toFloat(), PandaUi.LINE, 1)
            setPadding(dp(14), dp(12), dp(14), dp(12))
            elevation = dp(10).toFloat()
        }
        // الرأس: الحالة + زر التفعيل + إغلاق
        val head = LinearLayout(c).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        statusText = PandaUi.text(c, "", 14f, PandaUi.INK, true)
        head.addView(statusText, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        head.addView(PandaUi.iconButton(c, Ic.CLOSE, PandaUi.SUB, 36) { closePanel() })
        box.addView(head)

        val tg = PandaUi.actionButton(c, "تفعيل المايك الافتراضي", Ic.RECORD, true) { toggleMic() }
        toggleLabel = tg.getChildAt(1) as? TextView
        box.addView(tg)

        nowText = PandaUi.text(c, "", 12f, PandaUi.ORANGE_DARK, true).apply { setPadding(0, dp(8), 0, 0) }
        box.addView(nowText)

        val ctl = LinearLayout(c).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, dp(6), 0, dp(4)) }
        ctl.addView(PandaUi.chip(c, "إيقاف مؤقت") { MicBridge.paused = !MicBridge.paused; MicBridge.overlayState?.invoke() })
        ctl.addView(View(c), LinearLayout.LayoutParams(dp(6), 1))
        ctl.addView(PandaUi.chip(c, "إيقاف") { MicBridge.stopPlay() })
        ctl.addView(View(c), LinearLayout.LayoutParams(dp(6), 1))
        ctl.addView(PandaUi.chip(c, "تكرار", MicBridge.loop) { MicBridge.loop = !MicBridge.loop; rebuild(bl) })
        box.addView(ctl)

        box.addView(PandaUi.seekRow(c, "مستوى المقطع", 0, 200, (MicBridge.fileGain * 100).toInt(), { "$it%" }) {
            MicBridge.fileGain = it / 100f; MicBridge.applyGain()
        })

        MicBridge.loadFx(c)
        val fxRow = LinearLayout(c).apply { orientation = LinearLayout.HORIZONTAL }
        MicBridge.fxPresets.forEachIndexed { i, p ->
            fxRow.addView(PandaUi.chip(c, p.name, MicBridge.fxIndex == i) {
                MicBridge.setFx(c, i, p.mask, p.semi); rebuild(bl)
            })
            fxRow.addView(View(c), LinearLayout.LayoutParams(dp(6), 1))
        }
        box.addView(PandaUi.text(c, "مغيّر الصوت", 12f, PandaUi.SUB).apply { setPadding(0, dp(6), 0, dp(4)) })
        box.addView(android.widget.HorizontalScrollView(c).apply { isHorizontalScrollBarEnabled = false; addView(fxRow) })

        val tabs = LinearLayout(c).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, dp(6), 0, dp(6)) }
        tabs.addView(PandaUi.chip(c, "الأحدث على الجهاز", tab == 0) { tab = 0; rebuild(bl) })
        tabs.addView(View(c), LinearLayout.LayoutParams(dp(6), 1))
        tabs.addView(PandaUi.chip(c, "مقاطعي", tab == 1) { tab = 1; rebuild(bl) })
        box.addView(tabs)

        val body = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL }
        panelBody = body
        box.addView(ScrollView(c).apply { addView(body) },
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        val lp = WindowManager.LayoutParams(
            w, ViewGroup.LayoutParams.WRAP_CONTENT, overlayType(),
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = (bl.x + dp(27) - w / 2).coerceIn(dp(8), dm.widthPixels - w - dp(8))
            y = (bl.y + dp(62)).coerceAtMost(dm.heightPixels - maxH - dp(40)).coerceAtLeast(dp(24))
        }
        // WRAP_CONTENT مع ScrollView يحتاج سقفًا للارتفاع
        val frame = FrameLayout(c).apply {
            addView(box, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }
        val capped = object : FrameLayout(c) {
            override fun onMeasure(wSpec: Int, hSpec: Int) {
                super.onMeasure(wSpec, MeasureSpec.makeMeasureSpec(maxH, MeasureSpec.AT_MOST))
            }
        }.apply { addView(frame) }
        panel = capped
        try { wm?.addView(capped, lp) } catch (_: Throwable) { panel = null; return }
        refreshPanel()
        if (tab == 0) loadRecent(bl)
    }

    private fun rebuild(bl: WindowManager.LayoutParams) {
        // أعد بناء اللوحة كاملة لتحديث حالة الشرائح
        closePanel()
        openPanel(bl)
    }

    private fun toggleMic() {
        val c = ctx ?: return
        if (MicBridge.enabled) { MicBridge.disable(c); return }
        statusText?.text = "جارٍ التفعيل…"
        Thread {
            val e = MicBridge.enable(c)
            if (e.isNotEmpty()) ui.post { Toast.makeText(c, e, Toast.LENGTH_LONG).show() }
        }.start()
    }

    private fun loadRecent(bl: WindowManager.LayoutParams) {
        val c = ctx ?: return
        Thread {
            val r = MediaScan.recent(c)
            ui.post { recent = r; fillBody(bl) }
        }.start()
    }

    private fun refreshPanel() {
        if (panel == null) return
        val on = MicBridge.enabled
        statusText?.text = if (on) "المايك الافتراضي مفعّل" else if (MicBridge.lastMsg.isNotEmpty()) MicBridge.lastMsg else "المايك الافتراضي متوقف"
        toggleLabel?.text = if (on) "إيقاف المايك الافتراضي" else "تفعيل المايك الافتراضي"
        val p = MicBridge.playing
        nowText?.text = when {
            p == null -> ""
            MicBridge.paused -> "متوقف مؤقتًا: $p"
            else -> "يُشغَّل الآن: $p"
        }
        fillBody(null)
    }

    private fun fillBody(bl: WindowManager.LayoutParams?) {
        val c = ctx ?: return
        val body = panelBody ?: return
        body.removeAllViews()
        val list: List<MicBridge.Item> = if (tab == 0) recent else MicBridge.items(c)
        if (tab == 0 && !MediaScan.granted(c)) {
            body.addView(PandaUi.text(c, "للاطلاع على أحدث الملفات اسمح للتطبيق بالوصول إلى الصوت والفيديو.", 12.5f, PandaUi.SUB))
            body.addView(PandaUi.actionButton(c, "السماح بالوصول", Ic.CHECK, false) {
                closePanel()
                c.startActivity(Intent(c, VoiceActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK).putExtra("ask_media", true))
            })
            return
        }
        if (list.isEmpty()) {
            body.addView(PandaUi.text(c, if (tab == 0) "لا توجد ملفات صوت أو فيديو حديثة." else "لا توجد مقاطع محفوظة. أضفها من التطبيق.", 12.5f, PandaUi.SUB))
            return
        }
        for (it in list) {
            body.addView(VoiceRows.row(c, it) {
                VoiceRows.toggle(c, it) { e -> ui.post { Toast.makeText(c, e, Toast.LENGTH_LONG).show() } }
            })
        }
    }
}
