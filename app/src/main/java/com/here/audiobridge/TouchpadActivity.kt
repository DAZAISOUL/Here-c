package com.here.audiobridge

import android.accessibilityservice.AccessibilityService
import android.app.Activity
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.Toast
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

class TouchpadActivity : Activity() {

    private lateinit var pad: TouchpadView
    private lateinit var dragButton: Button
    private lateinit var previewButton: Button
    private lateinit var modeButton: Button
    private val handler = Handler(Looper.getMainLooper())
    private var resumed = false
    private var failures = 0

    private val captureLoop = object : Runnable {
        override fun run() {
            if (!resumed) return
            val svc = TouchpadService.instance
            if (svc == null || !pad.directMode || !pad.preview) {
                handler.postDelayed(this, 500)
                return
            }
            svc.captureExternal { frame, error ->
                if (!resumed) {
                    frame?.release()
                    return@captureExternal
                }
                if (frame != null) {
                    failures = 0
                    pad.setFrame(frame)
                } else {
                    failures++
                    pad.error = error ?: ""
                    if (failures >= 5) pad.setFrame(null)
                    pad.invalidate()
                }
                handler.postDelayed(this, 350) // الحد الأدنى بين لقطتين في النظام ~333ms
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(0xFF202124.toInt())
        }
        pad = TouchpadView(this)
        root.addView(pad, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))

        fun row(vararg items: Pair<String, (Button) -> Unit>): LinearLayout {
            // ملاحظة: الدالة المحلية act() معرّفة بعد هذه الدالة وتُستخدم بعدها فقط
            val r = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            for ((label, action) in items) {
                r.addView(
                    Button(this).apply {
                        text = label
                        textSize = 13f
                        setOnClickListener { action(this) }
                    },
                    LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                )
            }
            return r
        }

        fun act(label: String, f: (Button) -> Unit): Pair<String, (Button) -> Unit> = Pair(label, f)

        val row1 = row(
            act("رجوع") {
                TouchpadService.instance?.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK)
            },
            act("الرئيسية") {
                TouchpadService.instance?.performGlobalAction(AccessibilityService.GLOBAL_ACTION_HOME)
            },
            act("الأخيرة") {
                TouchpadService.instance?.performGlobalAction(AccessibilityService.GLOBAL_ACTION_RECENTS)
            },
            act("فتح تطبيق") {
                ExternalLauncher.showPicker(this) { msg ->
                    Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
                }
            }
        )

        val row2 = row(
            act("الوضع: لمس مباشر") { b ->
                pad.directMode = !pad.directMode
                b.text = if (pad.directMode) "الوضع: لمس مباشر" else "الوضع: ماوس"
                applyMode()
                pad.invalidate()
            },
            act("المعاينة: تشغيل") { b ->
                pad.preview = !pad.preview
                b.text = if (pad.preview) "المعاينة: تشغيل" else "المعاينة: إيقاف"
                if (!pad.preview) pad.setFrame(null)
                pad.invalidate()
            },
            act("السحب: إيقاف") { b ->
                pad.dragMode = !pad.dragMode
                b.text = if (pad.dragMode) "السحب: تشغيل" else "السحب: إيقاف"
                pad.invalidate()
            },
            act("الصوت −") { changeGain(-0.5f) },
            act("الصوت +") { changeGain(+0.5f) }
        )
        modeButton = row2.getChildAt(0) as Button
        previewButton = row2.getChildAt(1) as Button
        dragButton = row2.getChildAt(2) as Button
        dragButton.visibility = View.GONE // السحب خاص بوضع الماوس

        root.addView(row1)
        root.addView(row2)
        setContentView(root)
    }

    /** وضع اللمس المباشر: بلا مؤشر. وضع الماوس: مؤشر ظاهر وزر السحب. */
    private fun applyMode() {
        TouchpadService.instance?.setCursorVisible(!pad.directMode)
        dragButton.visibility = if (pad.directMode) View.GONE else View.VISIBLE
        previewButton.visibility = if (pad.directMode) View.VISIBLE else View.GONE
    }

    private fun changeGain(delta: Float) {
        val now = AudioBridgeService.loadGain(this)
        AudioBridgeService.setGain(this, now + delta)
        val pct = (AudioBridgeService.gain * 100).toInt()
        Toast.makeText(this, "تضخيم الصوت: $pct%", Toast.LENGTH_SHORT).show()
    }

    override fun onResume() {
        super.onResume()
        resumed = true
        TouchpadService.instance?.refreshDisplay()
        applyMode()
        handler.post(captureLoop)
    }

    override fun onPause() {
        resumed = false
        TouchpadService.instance?.setCursorVisible(false)
        handler.removeCallbacks(captureLoop)
        pad.setFrame(null)
        super.onPause()
    }
}

/**
 * سطح لمس بوضعين:
 *  • لمس مباشر (الافتراضي): يعرض لقطة حيّة من الشاشة الخارجية، ولمس أي نقطة فيها
 *    يُنفَّذ على النقطة نفسها (نقر، سحب، تمرير) كأنها شاشة لمس.
 *  • ماوس: إصبع = تحريك مؤشر، نقرة = نقر، ضغط مطوّل = نقر مطوّل، إصبعان = تمرير.
 */
internal class TouchpadView(ctx: Context) : View(ctx) {

    private companion object {
        const val SENSITIVITY = 2.5f
        const val LONG_PRESS_MS = 500L
        const val TAP_MS = 300L
        const val HOLD_MS = 120L // بعدها يبدأ اللمس كسحب/ضغط مستمر بدل نقرة سريعة
    }

    var directMode = true
    var dragMode = false
    var error = ""
    var preview = true

    private var frame: Frame? = null
    private val dst = RectF()
    private var directActive = false
    private var pendingStart = false
    private var downX = 0f
    private var downY = 0f
    private var downEx = 0f
    private var downEy = 0f

    private val holdStart = Runnable {
        val s = TouchpadService.instance
        if (pendingStart && directActive && s != null) beginStroke(s)
    }

    private fun beginStroke(svc: TouchpadService) {
        pendingStart = false
        handler.removeCallbacks(holdStart)
        svc.touchDown(downEx, downEy)
    }

    private val handler = Handler(Looper.getMainLooper())
    private val slop = ViewConfiguration.get(ctx).scaledTouchSlop

    private var startX = 0f
    private var startY = 0f
    private var lastX = 0f
    private var lastY = 0f
    private var downTime = 0L
    private var moved = false
    private var maxPointers = 0
    private var longPressFired = false
    private var dragging = false

    private val longPress = Runnable {
        if (!moved && maxPointers == 1 && !dragMode) {
            longPressFired = true
            TouchpadService.instance?.longPress()
        }
    }

    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.LTGRAY
        textAlign = Paint.Align.CENTER
        textSize = 17f * ctx.resources.displayMetrics.scaledDensity
    }
    private val bitmapPaint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val panelPaint = Paint().apply {
        color = 0xFF2B2D31.toInt()
        style = Paint.Style.FILL
    }
    private val borderPaint = Paint().apply {
        color = 0xFF5F6368.toInt()
        style = Paint.Style.STROKE
        strokeWidth = 2f
    }

    init {
        setBackgroundColor(0xFF202124.toInt())
    }

    fun setFrame(f: Frame?) {
        val old = frame
        frame = f
        old?.release()
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val f = frame
        if (directMode && f != null) {
            val bw = f.bitmap.width.toFloat()
            val bh = f.bitmap.height.toFloat()
            val scale = min(width / bw, height / bh)
            val w = bw * scale
            val h = bh * scale
            val left = (width - w) / 2f
            val top = 0f
            dst.set(left, top, left + w, top + h)
            canvas.drawBitmap(f.bitmap, null, dst, bitmapPaint)
            canvas.drawRect(dst, borderPaint)
            return
        }
        if (directMode && !preview) {
            // بدون معاينة: لوحة بنسبة الشاشة الخارجية فقط، لا لقطات ولا حمل إضافي
            val size = TouchpadService.instance?.externalSize()
            if (size != null) {
                val bw = size.first.toFloat()
                val bh = size.second.toFloat()
                val scale = min(width / bw, height / bh)
                val w = bw * scale
                val h = bh * scale
                val left = (width - w) / 2f
                dst.set(left, 0f, left + w, h)
                canvas.drawRect(dst, panelPaint)
                canvas.drawRect(dst, borderPaint)
                canvas.drawText("لمس مباشر بدون معاينة (أخف على الجهاز)", dst.centerX(), dst.centerY(), text)
                return
            }
        }
        dst.setEmpty()

        val svc = TouchpadService.instance
        val lines = mutableListOf<String>()
        lines += if (directMode) "لمس مباشر" else "لوحة اللمس (ماوس)"
        lines += if (svc == null) "الخدمة غير مفعّلة في إمكانية الوصول" else svc.statusText()
        if (directMode) {
            lines += "بانتظار صورة الشاشة الخارجية…"
            if (error.isNotEmpty()) lines += error
            lines += "إن بقيت فارغة: أطفئ خدمة «جسر الصوت» في إمكانية الوصول ثم شغّلها"
        } else {
            lines += "إصبع واحد: تحريك المؤشر  •  نقرة: نقر"
            lines += "ضغط مطوّل: نقر مطوّل  •  إصبعان: تمرير"
            lines += if (dragMode) "وضع السحب مفعّل: حرّك الإصبع لسحب ما تحت المؤشر"
            else "لتغيير حجم نافذة أو تحريكها: فعّل «السحب» بالأسفل"
        }
        var y = height / 2f - (lines.size / 2f) * text.textSize * 1.6f
        for (l in lines) {
            canvas.drawText(l, width / 2f, y, text)
            y += text.textSize * 1.6f
        }
    }

    private fun centroid(e: MotionEvent, skipIndex: Int = -1): Pair<Float, Float> {
        var sx = 0f
        var sy = 0f
        var n = 0
        for (i in 0 until e.pointerCount) {
            if (i == skipIndex) continue
            sx += e.getX(i)
            sy += e.getY(i)
            n++
        }
        return if (n == 0) Pair(e.x, e.y) else Pair(sx / n, sy / n)
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        return if (directMode) handleDirect(e) else handleMouse(e)
    }

    // ---------- لمس مباشر ----------

    private fun handleDirect(e: MotionEvent): Boolean {
        val svc = TouchpadService.instance ?: return true
        val size = svc.externalSize() ?: return true
        if (dst.isEmpty) return true

        fun ex(x: Float) = ((x - dst.left) / dst.width()).coerceIn(0f, 1f) * (size.first - 1)
        fun ey(y: Float) = ((y - dst.top) / dst.height()).coerceIn(0f, 1f) * (size.second - 1)

        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                if (dst.contains(e.x, e.y)) {
                    directActive = true
                    pendingStart = true
                    downX = e.x
                    downY = e.y
                    downEx = ex(e.x)
                    downEy = ey(e.y)
                    handler.postDelayed(holdStart, HOLD_MS)
                } else {
                    directActive = false
                }
            }

            MotionEvent.ACTION_MOVE -> {
                if (directActive) {
                    if (pendingStart && hypot(e.getX(0) - downX, e.getY(0) - downY) > slop) beginStroke(svc)
                    if (!pendingStart) svc.touchMove(ex(e.getX(0)), ey(e.getY(0)))
                }
            }

            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (directActive) {
                    directActive = false
                    handler.removeCallbacks(holdStart)
                    if (pendingStart) {
                        pendingStart = false
                        if (e.actionMasked == MotionEvent.ACTION_UP) svc.tap(downEx, downEy)
                    } else {
                        svc.touchUp()
                    }
                }
            }
        }
        return true
    }

    // ---------- وضع الماوس ----------

    private fun handleMouse(e: MotionEvent): Boolean {
        val svc = TouchpadService.instance
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downTime = e.eventTime
                moved = false
                longPressFired = false
                maxPointers = 1
                startX = e.x
                startY = e.y
                lastX = e.x
                lastY = e.y
                if (dragMode) {
                    dragging = true
                    svc?.dragStart()
                } else {
                    handler.postDelayed(longPress, LONG_PRESS_MS)
                }
            }

            MotionEvent.ACTION_POINTER_DOWN -> {
                maxPointers = max(maxPointers, e.pointerCount)
                handler.removeCallbacks(longPress)
                val (x, y) = centroid(e)
                lastX = x
                lastY = y
            }

            MotionEvent.ACTION_MOVE -> {
                val (x, y) = centroid(e)
                val dx = x - lastX
                val dy = y - lastY
                if (dragging) {
                    if (e.pointerCount == 1) svc?.dragMove(dx * SENSITIVITY, dy * SENSITIVITY)
                } else {
                    if (!moved && hypot(x - startX, y - startY) > slop) {
                        moved = true
                        handler.removeCallbacks(longPress)
                    }
                    if (moved || e.pointerCount >= 2) {
                        if (e.pointerCount >= 2) {
                            svc?.scrollBy(dx, dy)
                        } else {
                            svc?.moveBy(dx * SENSITIVITY, dy * SENSITIVITY)
                        }
                    }
                }
                lastX = x
                lastY = y
            }

            MotionEvent.ACTION_POINTER_UP -> {
                val (x, y) = centroid(e, e.actionIndex)
                lastX = x
                lastY = y
            }

            MotionEvent.ACTION_UP -> {
                handler.removeCallbacks(longPress)
                if (dragging) {
                    dragging = false
                    svc?.dragEnd()
                } else {
                    if (!moved && maxPointers == 1 && !longPressFired &&
                        e.eventTime - downTime < TAP_MS
                    ) {
                        svc?.click()
                    }
                    svc?.flushScroll()
                }
            }

            MotionEvent.ACTION_CANCEL -> {
                handler.removeCallbacks(longPress)
                if (dragging) {
                    dragging = false
                    svc?.dragEnd()
                }
            }
        }
        return true
    }
}
