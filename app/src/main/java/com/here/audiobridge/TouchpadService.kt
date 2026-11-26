package com.here.audiobridge

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.hardware.HardwareBuffer
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.Point
import android.graphics.RectF
import android.hardware.display.DisplayManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.Display
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import kotlin.math.abs

/**
 * خدمة إمكانية وصول تعرض مؤشرًا على الشاشة الخارجية وتنفذ النقر والتمرير عليها
 * بناءً على حركات لوحة اللمس في TouchpadActivity.
 */
class TouchpadService : AccessibilityService() {

    companion object {
        @Volatile
        var instance: TouchpadService? = null

        private const val SCROLL_GAIN = 2f

        fun isFollowEnabled(c: Context) =
            c.getSharedPreferences("follow", Context.MODE_PRIVATE).getBoolean("on", false)

        fun setFollowEnabled(c: Context, v: Boolean) {
            c.getSharedPreferences("follow", Context.MODE_PRIVATE).edit().putBoolean("on", v).apply()
            instance?.lastFollowed = null
        }
    }

    private val handler = Handler(Looper.getMainLooper())
    private lateinit var dm: DisplayManager

    private var displayId = -1
    private var screenW = 0
    private var screenH = 0
    private var cx = 0f
    private var cy = 0f

    private var cursor: CursorView? = null
    private var cursorWm: WindowManager? = null
    private var cursorLp: WindowManager.LayoutParams? = null
    private var cursorHidden = true

    private var cross: View? = null
    private var crossWm: WindowManager? = null

    private var sx = 0f
    private var sy = 0f
    private var flushScheduled = false

    private val displayListener = object : DisplayManager.DisplayListener {
        override fun onDisplayAdded(displayId: Int) = refreshDisplay()
        override fun onDisplayRemoved(displayId: Int) = refreshDisplay()
        override fun onDisplayChanged(displayId: Int) {}
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        dm = getSystemService(Context.DISPLAY_SERVICE) as DisplayManager
        dm.registerDisplayListener(displayListener, handler)
        refreshDisplay()
    }

    /** آخر تطبيق ظهر في المقدمة (يُستثنى تطبيقنا والنظام)، لاستعماله في «نقل آخر تطبيق». */
    @Volatile
    var lastApp: String? = null

    private val ignored = setOf(
        "android", "com.miui.securitycenter", "com.miui.guardprovider", "com.miui.home",
        "com.android.launcher3", "com.mi.android.globallauncher", "com.google.android.googlequicksearchbox",
        "moe.shizuku.privileged.api", "com.miui.systemui.plugin", "com.miui.notification",
        "com.xiaomi.xmsf", "com.miui.powerkeeper", "com.miui.cleaner", "com.lbe.security.miui",
        "com.google.android.gms", "com.android.settings.intelligence"
    )

    @Volatile
    private var candidate: String? = null

    @Volatile
    private var lastSeen: String? = null

    private val followRunnable = Runnable { candidate?.let { followApp(it) } }

    @Volatile
    private var busy = false

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event?.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return
        val pkg = event.packageName?.toString() ?: return
        val cls = event.className?.toString() ?: ""
        // الشاشة الرئيسية = خروج من التطبيق؛ فتحه لاحقًا يُعدّ فتحًا جديدًا
        if (pkg == "com.miui.home" || pkg == "com.android.launcher3" || pkg == "com.mi.android.globallauncher") {
            lastSeen = null
            candidate = null
            return
        }
        if (pkg == packageName || pkg in ignored ||
            pkg.startsWith("com.android.systemui") || pkg.contains("inputmethod") ||
            pkg.startsWith("com.miui.") && pkg != "com.miui.player" && pkg != "com.miui.gallery"
        ) return
        // نوافذ الحوارات والقوائم والعناصر ليست تطبيقًا فتحه المستخدم
        if (cls.contains("Dialog") || cls.contains("Popup") || cls.contains("Toast")) return
        lastApp = pkg
        // أحداث التطبيق نفسه المتكررة (تنقّل بين شاشاته) لا تُعدّ فتحًا جديدًا
        val isSwitch = pkg != lastSeen
        lastSeen = pkg
        if (!isFollowEnabled(this) || !isSwitch) return
        // لا ننقل إلا إن بقي التطبيق في المقدمة فعلًا بعد لحظة (يستبعد النوافذ العابرة)
        // أحداث التطبيق المنقول نفسه على الشاشة الخارجية لا تُعدّ فتحًا جديدًا
        if (pkg == lastFollowed && System.currentTimeMillis() - lastFollowAt < 20000) return
        candidate = pkg
        handler.removeCallbacks(followRunnable)
        handler.postDelayed(followRunnable, 500)
    }

    private val slotOf = HashMap<String, Int>()
    private var nextSlot = 0
    private var slotLayoutId = ""

    @Volatile var lastFollowed: String? = null
    private var lastFollowAt = 0L

    /**
     * في «تخطيط التابلت» نضبط حجم الشاشة الخارجية أولًا ثم نفتح التطبيق، وإلا تبقى نافذته
     * بالحجم القديم (أعرض من الشاشة) فيُقصّ جانبها الأيمن.
     */
    private fun prepareSizeThenLaunch(intent: Intent, frac: RectF?) {
        val r = RemoteClient.remote
        val tablet = getSharedPreferences("audiobridge", Context.MODE_PRIVATE)
            .getBoolean("tablet_layout_v3", true)
        val ext = ExternalLauncher.externalDisplay(this)
        if (r == null || !tablet || ext == null) {
            ExternalLauncher.launchSlot(this, intent, frac)
            return
        }
        val tab = Point()
        @Suppress("DEPRECATION")
        (getSystemService(Context.DISPLAY_SERVICE) as DisplayManager)
            .getDisplay(Display.DEFAULT_DISPLAY).getRealSize(tab)
        val tabW = maxOf(tab.x, tab.y)
        val tabH = minOf(tab.x, tab.y)
        val pw = ext.mode.physicalWidth
        val ph = ext.mode.physicalHeight
        var tw = ph * tabW / tabH
        var th = ph
        if (tw > pw) {
            tw = pw
            th = pw * tabH / tabW
        }
        tw = tw and 1.inv()
        th = th and 1.inv()
        val did = ext.displayId
        val cur = Point()
        @Suppress("DEPRECATION")
        ext.getRealSize(cur)
        if (cur.x == tw && cur.y == th) {
            ExternalLauncher.launch(this, intent)
            return
        }
        Thread {
            try {
                r.shell("wm size ${tw}x${th} -d $did")
            } catch (_: Throwable) {
            }
            handler.postDelayed({ ExternalLauncher.launchSlot(this, intent, frac) }, 350)
        }.start()
    }

    /** المتابعة التلقائية: أي تطبيق تفتحه ينتقل وحده إلى الشاشة الخارجية بملء الشاشة. */
    private fun followApp(pkg: String) {
        val now = System.currentTimeMillis()
        if (busy) return
        if (pkg == lastFollowed && now - lastFollowAt < 20000) return
        if (ExternalLauncher.externalDisplay(this) == null) return
        val intent = packageManager.getLaunchIntentForPackage(pkg) ?: return
        lastFollowed = pkg
        lastFollowAt = now
        busy = true
        handler.postDelayed({ busy = false; lastFollowAt = System.currentTimeMillis() }, 4000)
        // مواضع النوافذ حسب التخطيط المختار للمتابعة التلقائية
        val lay = Layouts.byId(getSharedPreferences("follow", Context.MODE_PRIVATE).getString("layout", "full"))
        if (lay.id != slotLayoutId) {
            slotLayoutId = lay.id
            slotOf.clear()
            nextSlot = 0
        }
        val frac: RectF? = if (lay.slots.size > 1)
            lay.slots[slotOf.getOrPut(pkg) { (nextSlot++) % lay.slots.size }] else null
        prepareSizeThenLaunch(intent, frac)
        handler.postDelayed({
            try {
                startActivity(
                    Intent(this, GameActivity::class.java)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
                )
            } catch (_: Exception) {
            }
        }, 900)
    }

    override fun onInterrupt() {}

    override fun onUnbind(intent: Intent?): Boolean {
        try {
            dm.unregisterDisplayListener(displayListener)
        } catch (_: Exception) {
        }
        removeCursor()
        instance = null
        return super.onUnbind(intent)
    }

    // ---------- الشاشة والمؤشر ----------

    fun statusText(): String = when {
        displayId < 0 -> "لا توجد شاشة خارجية مستقلة"
        cursor == null -> "تعذّر رسم المؤشر على الشاشة الخارجية"
        else -> "جاهز: ${screenW}×${screenH}"
    }

    fun refreshDisplay() {
        val ext = dm.displays.firstOrNull { it.displayId != Display.DEFAULT_DISPLAY }
        if (ext == null) {
            removeCursor()
            displayId = -1
            return
        }
        if (ext.displayId == displayId && cursor != null) return
        removeCursor()
        displayId = ext.displayId
        val size = Point()
        @Suppress("DEPRECATION")
        ext.getRealSize(size)
        screenW = size.x
        screenH = size.y
        cx = screenW / 2f
        cy = screenH / 2f
        addCursor(ext)
    }

    private fun addCursor(display: Display) {
        try {
            val ctx = createDisplayContext(display)
            val wm = ctx.getSystemService(Context.WINDOW_SERVICE) as WindowManager
            val sizePx = (28 * ctx.resources.displayMetrics.density).toInt()
            val view = CursorView(ctx)
            val lp = WindowManager.LayoutParams(
                sizePx, sizePx,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT
            )
            lp.gravity = Gravity.TOP or Gravity.START
            lp.x = cx.toInt()
            lp.y = cy.toInt()
            view.visibility = if (cursorHidden) View.INVISIBLE else View.VISIBLE
            wm.addView(view, lp)
            cursor = view
            cursorWm = wm
            cursorLp = lp
        } catch (e: Exception) {
            cursor = null
        }
    }

    /** علامة تصويب (Crosshair) في منتصف الشاشة الخارجية، تُضبط من إعدادات الربط. */
    fun updateCrosshair(on: Boolean) {
        removeCrosshair()
        if (!on || displayId < 0) return
        try {
            val display = dm.getDisplay(displayId) ?: return
            val ctx = createDisplayContext(display)
            val wm = ctx.getSystemService(Context.WINDOW_SERVICE) as WindowManager
            val sp = getSharedPreferences("audiobridge", Context.MODE_PRIVATE)
            val sizePx = (sp.getInt("cross_size", 40) * ctx.resources.displayMetrics.density).toInt()
            val color = MapperSettings.CROSS_COLORS[sp.getInt("cross_color", 0).coerceIn(0, 4)]
            val view = CrossView(ctx, sp.getInt("cross_type", 0), color)
            val lp = WindowManager.LayoutParams(
                sizePx, sizePx,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT
            )
            lp.gravity = Gravity.TOP or Gravity.START
            lp.x = screenW / 2 - sizePx / 2
            lp.y = screenH / 2 - sizePx / 2
            wm.addView(view, lp)
            cross = view
            crossWm = wm
        } catch (_: Exception) {
            cross = null
        }
    }

    private fun removeCrosshair() {
        cross?.let {
            try {
                crossWm?.removeView(it)
            } catch (_: Exception) {
            }
        }
        cross = null
        crossWm = null
    }

    private fun removeCursor() {
        removeCrosshair()
        val v = cursor
        if (v != null) {
            try {
                cursorWm?.removeView(v)
            } catch (_: Exception) {
            }
        }
        cursor = null
        cursorWm = null
        cursorLp = null
    }

    // ---------- أوامر لوحة اللمس ----------

    fun moveBy(dx: Float, dy: Float) = moveTo(cx + dx, cy + dy)

    /** حجم الشاشة الخارجية بالبكسل، أو null إن لم توجد. */
    fun externalSize(): Pair<Int, Int>? = if (displayId < 0) null else Pair(screenW, screenH)

    // ---------- لمس مباشر: إحداثيات مطلقة على الشاشة الخارجية ----------

    fun touchDown(x: Float, y: Float) {
        if (displayId < 0) return
        moveTo(x, y)
        dragStart()
    }

    fun touchMove(x: Float, y: Float) {
        if (!dragActive) return
        moveTo(x, y)
        pumpDrag()
    }

    fun touchUp() = dragEnd()

    /** يلتقط لقطة من الشاشة الخارجية. يتطلب Android 11 أو أحدث. */
    fun captureExternal(onFrame: (Frame?, String?) -> Unit) {
        if (displayId < 0) {
            onFrame(null, "لا توجد شاشة خارجية مستقلة")
            return
        }
        if (Build.VERSION.SDK_INT < 30) {
            onFrame(null, "المعاينة تتطلب Android 11 أو أحدث")
            return
        }
        try {
            takeScreenshot(displayId, mainExecutor, object : TakeScreenshotCallback {
                override fun onSuccess(screenshot: ScreenshotResult) {
                    val hb = screenshot.hardwareBuffer
                    val bmp = Bitmap.wrapHardwareBuffer(hb, screenshot.colorSpace)
                    if (bmp == null) {
                        hb.close()
                        onFrame(null, "تعذّر قراءة اللقطة")
                    } else {
                        onFrame(Frame(bmp, hb), null)
                    }
                }

                override fun onFailure(errorCode: Int) {
                    onFrame(null, "فشل التقاط الشاشة (رمز $errorCode)")
                }
            })
        } catch (e: Exception) {
            onFrame(null, "رفض النظام الالتقاط: ${e.message}")
        }
    }

    fun moveTo(x: Float, y: Float) {
        if (displayId < 0) return
        cx = x.coerceIn(0f, (screenW - 1).toFloat())
        cy = y.coerceIn(0f, (screenH - 1).toFloat())
        val v = cursor ?: return
        val lp = cursorLp ?: return
        lp.x = cx.toInt()
        lp.y = cy.toInt()
        try {
            cursorWm?.updateViewLayout(v, lp)
        } catch (_: Exception) {
        }
    }

    /** إخفاء/إظهار المؤشر على الشاشة الخارجية (يُخفى في وضع اللمس المباشر). */
    fun setCursorVisible(visible: Boolean) {
        cursorHidden = !visible
        cursor?.visibility = if (visible) View.VISIBLE else View.INVISIBLE
    }

    /** نقرة واحدة سريعة في نقطة مطلقة (لمس مباشر). */
    fun tap(x: Float, y: Float) {
        if (displayId < 0) return
        moveTo(x, y)
        dispatch(Path().apply { moveTo(cx, cy) }, 40)
    }

    fun click() {
        if (displayId < 0) return
        val p = Path().apply { moveTo(cx, cy) }
        dispatch(p, 50)
    }

    fun longPress() {
        if (displayId < 0) return
        val p = Path().apply { moveTo(cx, cy) }
        dispatch(p, 700)
    }

    fun scrollBy(dx: Float, dy: Float) {
        if (displayId < 0) return
        sx += dx * SCROLL_GAIN
        sy += dy * SCROLL_GAIN
        if (!flushScheduled) {
            flushScheduled = true
            handler.postDelayed({ flushScroll() }, 100)
        }
    }

    fun flushScroll() {
        flushScheduled = false
        val dx = sx
        val dy = sy
        sx = 0f
        sy = 0f
        if (displayId < 0 || (abs(dx) < 4f && abs(dy) < 4f)) return
        val ex = (cx + dx).coerceIn(0f, (screenW - 1).toFloat())
        val ey = (cy + dy).coerceIn(0f, (screenH - 1).toFloat())
        if (ex == cx && ey == cy) return
        val p = Path().apply {
            moveTo(cx, cy)
            lineTo(ex, ey)
        }
        dispatch(p, 120)
    }

    // ---------- السحب (تحريك النوافذ وتغيير حجمها) ----------

    private var dragStroke: GestureDescription.StrokeDescription? = null
    private var dragActive = false
    private var dragEnding = false
    private var dragBusy = false
    private var dragLastX = 0f
    private var dragLastY = 0f

    fun dragStart() {
        if (displayId < 0 || dragActive) return
        dragActive = true
        dragEnding = false
        dragBusy = false
        dragLastX = cx
        dragLastY = cy
        val s = GestureDescription.StrokeDescription(Path().apply { moveTo(cx, cy) }, 0, 20, true)
        dragStroke = s
        sendDrag(s)
    }

    fun dragMove(dx: Float, dy: Float) {
        if (!dragActive) return
        moveBy(dx, dy)
        pumpDrag()
    }

    fun dragEnd() {
        if (!dragActive) return
        dragEnding = true
        pumpDrag()
    }

    private fun pumpDrag() {
        if (!dragActive || dragBusy) return
        val prev = dragStroke ?: return
        val tx = cx
        val ty = cy
        val moved = tx != dragLastX || ty != dragLastY
        if (!dragEnding && !moved) return
        val p = Path().apply {
            moveTo(dragLastX, dragLastY)
            if (moved) lineTo(tx, ty)
        }
        val next = prev.continueStroke(p, 0, 30, !dragEnding)
        dragLastX = tx
        dragLastY = ty
        if (dragEnding) {
            dragActive = false
            dragStroke = null
        } else {
            dragStroke = next
        }
        sendDrag(next)
    }

    private fun sendDrag(stroke: GestureDescription.StrokeDescription) {
        dragBusy = true
        val b = GestureDescription.Builder()
        if (Build.VERSION.SDK_INT >= 32 && displayId >= 0) {
            b.setDisplayId(displayId)
        }
        b.addStroke(stroke)
        val ok = dispatchGesture(b.build(), object : GestureResultCallback() {
            override fun onCompleted(gestureDescription: GestureDescription?) {
                dragBusy = false
                pumpDrag()
            }

            override fun onCancelled(gestureDescription: GestureDescription?) {
                dragBusy = false
                dragActive = false
                dragStroke = null
            }
        }, handler)
        if (!ok) {
            dragBusy = false
            dragActive = false
            dragStroke = null
        }
    }

    private fun dispatch(path: Path, durationMs: Long) {
        val b = GestureDescription.Builder()
        if (Build.VERSION.SDK_INT >= 32 && displayId >= 0) {
            b.setDisplayId(displayId)
        }
        b.addStroke(GestureDescription.StrokeDescription(path, 0, durationMs))
        dispatchGesture(b.build(), null, null)
    }
}

/** لقطة من الشاشة الخارجية. يجب استدعاء release() عند الانتهاء منها. */
class Frame(val bitmap: Bitmap, private val buffer: HardwareBuffer) {
    fun release() {
        try { bitmap.recycle() } catch (_: Exception) {}
        try { buffer.close() } catch (_: Exception) {}
    }
}

private class CursorView(ctx: Context) : View(ctx) {
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        style = Paint.Style.FILL
    }
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.BLACK
        style = Paint.Style.STROKE
        strokeWidth = 3f
    }

    override fun onDraw(canvas: Canvas) {
        val s = width.toFloat()
        val p = Path().apply {
            moveTo(0f, 0f)
            lineTo(0f, s * 0.8f)
            lineTo(s * 0.22f, s * 0.62f)
            lineTo(s * 0.4f, s)
            lineTo(s * 0.55f, s * 0.92f)
            lineTo(s * 0.38f, s * 0.56f)
            lineTo(s * 0.65f, s * 0.56f)
            close()
        }
        canvas.drawPath(p, fill)
        canvas.drawPath(p, stroke)
    }
}

private class CrossView(ctx: Context, private val type: Int, private val color: Int) : View(ctx) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val shadow = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; color = 0xAA000000.toInt() }

    private fun both(c: Canvas, f: (Canvas, Paint) -> Unit) {
        val w = width / 28f
        shadow.strokeWidth = w * 2.6f
        p.strokeWidth = w * 1.4f
        p.color = color
        f(c, shadow)
        f(c, p)
    }

    override fun onDraw(canvas: Canvas) {
        val m = width / 2f
        val r = m * 0.82f
        val gap = m * if (type == 3) 0.35f else 0.18f
        both(canvas) { c, paint ->
            when (type) {
                1 -> c.drawCircle(m, m, r * 0.7f, paint)
                2 -> { paint.style = Paint.Style.FILL; c.drawCircle(m, m, r * 0.16f, paint); paint.style = Paint.Style.STROKE }
                4 -> {
                    c.drawCircle(m, m, r * 0.55f, paint)
                    c.drawLine(m - r, m, m - gap, m, paint); c.drawLine(m + gap, m, m + r, m, paint)
                    c.drawLine(m, m - r, m, m - gap, paint); c.drawLine(m, m + gap, m, m + r, paint)
                }
                else -> {
                    c.drawLine(m - r, m, m - gap, m, paint); c.drawLine(m + gap, m, m + r, m, paint)
                    c.drawLine(m, m - r, m, m - gap, paint); c.drawLine(m, m + gap, m, m + r, paint)
                }
            }
        }
    }
}
