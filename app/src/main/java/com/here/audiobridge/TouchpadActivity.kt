package com.here.audiobridge

import android.accessibilityservice.AccessibilityService
import android.app.Activity
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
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
import kotlin.math.hypot
import kotlin.math.max

class TouchpadActivity : Activity() {

    private lateinit var pad: TouchpadView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(0xFF202124.toInt())
        }
        pad = TouchpadView(this)
        root.addView(pad, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))

        val bar = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        fun addButton(label: String, onClick: (Button) -> Unit) {
            bar.addView(
                Button(this).apply {
                    text = label
                    setOnClickListener { onClick(this) }
                },
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            )
        }

        addButton("رجوع") {
            TouchpadService.instance?.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK)
        }
        addButton("الرئيسية") {
            TouchpadService.instance?.performGlobalAction(AccessibilityService.GLOBAL_ACTION_HOME)
        }
        addButton("الأخيرة") {
            TouchpadService.instance?.performGlobalAction(AccessibilityService.GLOBAL_ACTION_RECENTS)
        }
        addButton("فتح تطبيق") {
            ExternalLauncher.showPicker(this) { msg ->
                pad.message = msg
                pad.invalidate()
            }
        }
        addButton("السحب: إيقاف") { b ->
            pad.dragMode = !pad.dragMode
            b.text = if (pad.dragMode) "السحب: تشغيل" else "السحب: إيقاف"
            pad.invalidate()
        }
        root.addView(bar)

        setContentView(root)
    }

    override fun onResume() {
        super.onResume()
        TouchpadService.instance?.refreshDisplay()
    }
}

/**
 * سطح لمس: إصبع واحد = تحريك المؤشر، نقرة = نقر، ضغط مطوّل = نقر مطوّل،
 * إصبعان = تمرير. مع تشغيل «السحب»: إصبع واحد = سحب (للنوافذ وتغيير الحجم).
 */
private class TouchpadView(ctx: Context) : View(ctx) {

    private companion object {
        const val SENSITIVITY = 2.5f
        const val LONG_PRESS_MS = 500L
        const val TAP_MS = 300L
    }

    var dragMode = false
    var message = ""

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

    init {
        setBackgroundColor(0xFF202124.toInt())
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val svc = TouchpadService.instance
        val lines = mutableListOf(
            "لوحة اللمس",
            if (svc == null) "الخدمة غير مفعّلة في إمكانية الوصول" else svc.statusText(),
            "إصبع واحد: تحريك المؤشر  •  نقرة: نقر",
            "ضغط مطوّل: نقر مطوّل  •  إصبعان: تمرير",
            if (dragMode) "وضع السحب مفعّل: حرّك الإصبع لسحب ما تحت المؤشر"
            else "لتغيير حجم نافذة أو تحريكها: فعّل «السحب» بالأسفل"
        )
        if (message.isNotEmpty()) lines += message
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
