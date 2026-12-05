package com.here.audiobridge

import android.animation.ValueAnimator
import android.app.Activity
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Rect
import android.graphics.RectF
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView

/** جولة تفاعلية: تعتّم الشاشة وتسلّط ضوءًا على عناصر الواجهة واحدًا بعد الآخر مع شرح. */
class Tour(
    private val act: Activity,
    private val steps: List<Step>,
    private val onFinish: () -> Unit
) {
    class Step(val title: String, val text: String, val before: (() -> Unit)? = null, val target: () -> View?)

    private val d = act.resources.displayMetrics.density
    private val handler = android.os.Handler(android.os.Looper.getMainLooper())
    private var index = 0
    private var root: FrameLayout? = null
    private lateinit var spot: SpotView
    private lateinit var card: LinearLayout
    private lateinit var titleV: TextView
    private lateinit var textV: TextView
    private lateinit var countV: TextView
    private lateinit var backBtn: TextView
    private lateinit var nextBtn: TextView

    private class SpotView(ctx: Context) : View(ctx) {
        val hole = RectF()
        var hasHole = false
        private val dim = Paint().apply { color = 0xD9000000.toInt() }
        private val clear = Paint(Paint.ANTI_ALIAS_FLAG).apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.CLEAR) }
        private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
        var pulse = 0f

        init { setLayerType(LAYER_TYPE_HARDWARE, null) }

        override fun onDraw(c: Canvas) {
            val d = resources.displayMetrics.density
            val save = c.saveLayer(0f, 0f, width.toFloat(), height.toFloat(), null)
            c.drawRect(0f, 0f, width.toFloat(), height.toFloat(), dim)
            if (hasHole) c.drawRoundRect(hole, 18 * d, 18 * d, clear)
            c.restoreToCount(save)
            if (hasHole) {
                ring.strokeWidth = 2.5f * d
                ring.color = PandaUi.ORANGE
                c.drawRoundRect(hole, 18 * d, 18 * d, ring)
                ring.strokeWidth = 1.5f * d
                ring.color = (PandaUi.ORANGE and 0x00FFFFFF) or (((1f - pulse) * 150).toInt() shl 24)
                val g = 14 * d * pulse
                c.drawRoundRect(RectF(hole.left - g, hole.top - g, hole.right + g, hole.bottom + g), 18 * d + g, 18 * d + g, ring)
            }
        }
    }

    fun start() {
        val r = FrameLayout(act).apply { isClickable = true; elevation = 60f * d }
        root = r
        spot = SpotView(act)
        r.addView(spot, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))

        card = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            setPadding((18 * d).toInt(), (16 * d).toInt(), (18 * d).toInt(), (12 * d).toInt())
            background = Ui.rounded(PandaUi.PAPER, 22 * d, PandaUi.LINE, d.toInt())
        }
        titleV = PandaUi.text(act, "", 17f, PandaUi.INK, true)
        textV = PandaUi.text(act, "", 13.5f, PandaUi.SUB).apply { setPadding(0, (6 * d).toInt(), 0, (10 * d).toInt()) }
        countV = PandaUi.text(act, "", 12f, PandaUi.SUB)
        val btns = LinearLayout(act).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        btns.addView(countV, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        val skip = PandaUi.ghost(act, "تخطي") { finish() }
        backBtn = PandaUi.ghost(act, "السابق") { go(index - 1) }
        nextBtn = PandaUi.primary(act, "التالي") { if (index >= steps.size - 1) finish() else go(index + 1) }
        btns.addView(skip)
        btns.addView(backBtn)
        btns.addView(nextBtn)
        card.addView(titleV)
        card.addView(textV)
        card.addView(btns)
        val lp = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM)
        lp.setMargins((14 * d).toInt(), (14 * d).toInt(), (14 * d).toInt(), (24 * d).toInt())
        r.addView(card, lp)

        ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 1500
            repeatCount = ValueAnimator.INFINITE
            addUpdateListener { spot.pulse = it.animatedValue as Float; spot.invalidate() }
            start()
            r.tag = this
        }
        act.addContentView(r, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        r.alpha = 0f
        r.animate().alpha(1f).setDuration(250).start()
        go(0)
    }

    private fun go(i: Int) {
        if (i < 0 || i >= steps.size) return
        index = i
        val st = steps[i]
        st.before?.invoke()
        titleV.text = st.title
        textV.text = st.text
        countV.text = "${i + 1} / ${steps.size}"
        backBtn.visibility = if (i == 0) View.INVISIBLE else View.VISIBLE
        (nextBtn as TextView).text = if (i == steps.size - 1) "إنهاء" else "التالي"
        card.alpha = 0f
        card.translationY = 14 * d
        card.animate().alpha(1f).translationY(0f).setDuration(300).setStartDelay(120).start()
        // ننتظر انتهاء تبديل التبويب/التمرير قبل قياس العنصر
        handler.postDelayed({ if (index == i) focus(st.target()) }, 420)
    }

    private fun focus(v: View?) {
        val r = root ?: return
        if (v == null || v.width == 0 || v.height == 0) {
            spot.hasHole = false
            spot.invalidate()
            return
        }
        v.requestRectangleOnScreen(Rect(0, 0, v.width, v.height), true)
        handler.postDelayed({
            val rr = root ?: return@postDelayed
            val a = IntArray(2)
            val b = IntArray(2)
            v.getLocationInWindow(a)
            rr.getLocationInWindow(b)
            val pad = 6 * d
            val to = RectF(
                a[0] - b[0] - pad, a[1] - b[1] - pad,
                a[0] - b[0] + v.width + pad, a[1] - b[1] + v.height + pad
            )
            // البطاقة في الأسفل، فإن كان العنصر في النصف السفلي ننقلها للأعلى
            val lp = card.layoutParams as FrameLayout.LayoutParams
            val low = (to.centerY() > rr.height * 0.5f)
            lp.gravity = if (low) Gravity.TOP else Gravity.BOTTOM
            lp.topMargin = (40 * d).toInt()
            card.layoutParams = lp
            val from = if (spot.hasHole) RectF(spot.hole) else RectF(to.centerX(), to.centerY(), to.centerX(), to.centerY())
            spot.hasHole = true
            ValueAnimator.ofFloat(0f, 1f).apply {
                duration = if (Fx.on(act)) 380 else 1
                interpolator = DecelerateInterpolator(1.6f)
                addUpdateListener {
                    val t = it.animatedValue as Float
                    spot.hole.set(
                        from.left + (to.left - from.left) * t, from.top + (to.top - from.top) * t,
                        from.right + (to.right - from.right) * t, from.bottom + (to.bottom - from.bottom) * t
                    )
                    spot.invalidate()
                }
                start()
            }
        }, 120)
    }

    fun finish() {
        val r = root ?: return
        root = null
        handler.removeCallbacksAndMessages(null)
        (r.tag as? ValueAnimator)?.cancel()
        r.animate().alpha(0f).setDuration(220).withEndAction { (r.parent as? ViewGroup)?.removeView(r) }.start()
        onFinish()
    }
}
