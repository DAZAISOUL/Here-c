package com.here.audiobridge

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.view.animation.AccelerateDecelerateInterpolator
import android.view.animation.DecelerateInterpolator
import android.view.animation.LinearInterpolator
import android.view.animation.OvershootInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/** حزمة الحركة: تأثيرات خفيفة تُعطَّل كلها من إعداد «الحركات والتأثيرات». */
object Fx {

    @Volatile
    var introShown = false

    fun on(ctx: Context) = Theme.animOn(ctx)

    private fun dp(ctx: Context, v: Int) = (v * ctx.resources.displayMetrics.density).toInt()

    /** يصغّر العنصر قليلًا عند الضغط ويرجعه بارتداد لطيف. */
    @SuppressLint("ClickableViewAccessibility")
    fun pressable(v: View, scale: Float = 0.96f) {
        v.setOnTouchListener { view, e ->
            if (on(view.context)) {
                when (e.actionMasked) {
                    MotionEvent.ACTION_DOWN ->
                        view.animate().scaleX(scale).scaleY(scale).setDuration(90).setInterpolator(DecelerateInterpolator()).start()
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL ->
                        view.animate().scaleX(1f).scaleY(1f).setDuration(220).setInterpolator(OvershootInterpolator(2.2f)).start()
                }
            }
            false
        }
    }

    /** دخول متتابع: كل عنصر ينزلق من الأسفل مع ظهور تدريجي. */
    fun enter(views: List<View>, startDelay: Long = 0L, step: Long = 55L) {
        if (views.isEmpty() || !on(views[0].context)) return
        val d = dp(views[0].context, 16).toFloat()
        views.forEachIndexed { i, v ->
            v.animate().cancel()
            v.scaleX = 1f
            v.scaleY = 1f
            v.alpha = 0f
            v.translationY = d
            v.animate().alpha(1f).translationY(0f)
                .setStartDelay(startDelay + i * step).setDuration(380)
                .setInterpolator(DecelerateInterpolator(1.7f)).start()
        }
    }

    fun enterChildren(page: ViewGroup, startDelay: Long = 0L) {
        enter((0 until page.childCount).map { page.getChildAt(it) }, startDelay)
    }

    /** ظهور بقفزة (للأيقونات والعناصر الصغيرة). */
    fun pop(v: View, delay: Long = 0L) {
        if (!on(v.context)) return
        v.scaleX = 0f; v.scaleY = 0f; v.alpha = 0f
        v.animate().scaleX(1f).scaleY(1f).alpha(1f).setStartDelay(delay).setDuration(420)
            .setInterpolator(OvershootInterpolator(2.4f)).start()
    }

    /** نبض هادئ متكرر لعنصر (للأزرار المهمة). يعيد المؤقّت ليُلغى. */
    fun breathe(v: View): ValueAnimator? {
        if (!on(v.context)) return null
        return ValueAnimator.ofFloat(1f, 1.045f).apply {
            duration = 1100
            repeatMode = ValueAnimator.REVERSE
            repeatCount = ValueAnimator.INFINITE
            interpolator = AccelerateDecelerateInterpolator()
            addUpdateListener { v.scaleX = it.animatedValue as Float; v.scaleY = it.animatedValue as Float }
            start()
        }
    }

    // ---------------------------------------------------------------
    // نقطة الحالة النابضة
    // ---------------------------------------------------------------

    class PulseDot(ctx: Context) : View(ctx) {
        private val p = Paint(Paint.ANTI_ALIAS_FLAG)
        private var t = 0f
        var color: Int = 0xFF9CA3AF.toInt()
            set(v) { field = v; invalidate() }
        var pulsing = false
            set(v) { field = v; refresh() }
        private val anim = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 1500
            repeatCount = ValueAnimator.INFINITE
            interpolator = LinearInterpolator()
            addUpdateListener { t = it.animatedValue as Float; invalidate() }
        }

        private fun refresh() {
            if (pulsing && isAttachedToWindow && on(context)) { if (!anim.isStarted) anim.start() }
            else { anim.cancel(); t = 0f; invalidate() }
        }

        override fun onAttachedToWindow() { super.onAttachedToWindow(); refresh() }
        override fun onDetachedFromWindow() { anim.cancel(); super.onDetachedFromWindow() }

        override fun onDraw(c: Canvas) {
            val r = min(width, height) / 2f
            val cx = width / 2f
            val cy = height / 2f
            val core = r * 0.5f
            if (pulsing && t > 0f) {
                p.color = (color and 0x00FFFFFF) or (((1f - t) * 110).toInt() shl 24)
                c.drawCircle(cx, cy, core + (r - core) * t, p)
            }
            p.color = color
            c.drawCircle(cx, cy, core, p)
        }
    }

    // ---------------------------------------------------------------
    // أعمدة الموجة الصوتية
    // ---------------------------------------------------------------

    class EqView(ctx: Context) : View(ctx) {
        private val p = Paint(Paint.ANTI_ALIAS_FLAG)
        private var phase = 0f
        private var level = 0f // 0 = ساكن، 1 = كامل الحركة
        private val rect = RectF()
        private val offs = floatArrayOf(0f, 1.7f, 0.6f, 2.4f, 1.1f, 2.9f, 0.3f)
        private val spd = floatArrayOf(1f, 1.4f, 0.8f, 1.2f, 1.6f, 0.9f, 1.3f)
        var active = false
            set(v) { field = v; refresh() }
        private val anim = ValueAnimator.ofFloat(0f, (2 * PI).toFloat()).apply {
            duration = 1600
            repeatCount = ValueAnimator.INFINITE
            interpolator = LinearInterpolator()
            addUpdateListener {
                phase = it.animatedValue as Float
                level += ((if (active) 1f else 0f) - level) * 0.12f
                invalidate()
            }
        }

        private fun refresh() {
            if (isAttachedToWindow && on(context)) { if (!anim.isStarted) anim.start() }
            else { anim.cancel(); level = if (active) 0.7f else 0f; invalidate() }
        }

        override fun onAttachedToWindow() { super.onAttachedToWindow(); refresh() }
        override fun onDetachedFromWindow() { anim.cancel(); super.onDetachedFromWindow() }

        override fun onDraw(c: Canvas) {
            val n = offs.size
            val gap = width * 0.06f
            val bw = (width - gap * (n - 1)) / n
            p.color = PandaUi.ORANGE
            for (i in 0 until n) {
                val wave = 0.5f + 0.5f * sin(phase * spd[i] * 2f + offs[i] * 2f)
                val h = height * (0.14f + 0.86f * wave * level)
                val x = i * (bw + gap)
                rect.set(x, (height - h) / 2f, x + bw, (height + h) / 2f)
                c.drawRoundRect(rect, bw / 2f, bw / 2f, p)
            }
        }
    }

    // ---------------------------------------------------------------
    // رأس بخلفية "شفق" متحركة
    // ---------------------------------------------------------------

    class AuroraHeader(ctx: Context) : LinearLayout(ctx) {
        private val p = Paint(Paint.ANTI_ALIAS_FLAG)
        private var t = 0f
        private val anim = ValueAnimator.ofFloat(0f, (2 * PI).toFloat()).apply {
            duration = 14000
            repeatCount = ValueAnimator.INFINITE
            interpolator = LinearInterpolator()
            addUpdateListener { t = it.animatedValue as Float; invalidate() }
        }

        init {
            setWillNotDraw(false)
            clipToOutline = true
            outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(view: View, outline: Outline) {
                    val r = PandaUi.dp(context, 26).toFloat()
                    outline.setRoundRect(0, (-r).toInt(), view.width, view.height, r)
                }
            }
        }

        override fun onAttachedToWindow() { super.onAttachedToWindow(); if (on(context)) anim.start() }
        override fun onDetachedFromWindow() { anim.cancel(); super.onDetachedFromWindow() }

        override fun dispatchDraw(c: Canvas) {
            val w = width.toFloat()
            val h = height.toFloat()
            if (w > 0f && h > 0f) {
                val a = if (PandaUi.DARK) 0x4DC8915D else 0x33FFFFFF
                val b = if (PandaUi.DARK) 0x403FD0B0 else 0x33FF9AA5
                blob(c, w * (0.25f + 0.2f * cos(t)), h * (0.35f + 0.3f * sin(t * 1.3f)), h * 1.1f, a)
                blob(c, w * (0.75f + 0.18f * sin(t * 0.8f)), h * (0.7f + 0.25f * cos(t)), h * 1.0f, b)
            }
            super.dispatchDraw(c)
        }

        private fun blob(c: Canvas, x: Float, y: Float, r: Float, color: Int) {
            p.shader = RadialGradient(x, y, r, color, color and 0x00FFFFFF, Shader.TileMode.CLAMP)
            c.drawCircle(x, y, r, p)
            p.shader = null
        }
    }

    // ---------------------------------------------------------------
    // مقدمة الشعار عند التشغيل
    // ---------------------------------------------------------------

    private class Rings(ctx: Context) : View(ctx) {
        private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
        var t = 0f
            set(v) { field = v; invalidate() }

        override fun onDraw(c: Canvas) {
            val cx = width / 2f
            val cy = height / 2f
            val maxR = max(width, height) * 0.55f
            for (i in 0 until 3) {
                val k = ((t + i / 3f) % 1f)
                p.strokeWidth = PandaUi.dp(context, 2).toFloat()
                p.color = (PandaUi.ORANGE and 0x00FFFFFF) or (((1f - k) * 120).toInt() shl 24)
                c.drawCircle(cx, cy, PandaUi.dp(context, 50).toFloat() + (maxR - PandaUi.dp(context, 50)) * k, p)
            }
        }
    }

    /** مقدمة قصيرة (نحو ثانيتين): شعار يظهر بقفزة وموجات تنتشر. تُلغى بلمسة. */
    fun intro(act: Activity, onDone: () -> Unit) {
        if (introShown || !on(act)) { introShown = true; onDone(); return }
        introShown = true
        val d = act.resources.displayMetrics.density
        val root = FrameLayout(act).apply {
            background = GradientDrawable(
                GradientDrawable.Orientation.TL_BR, intArrayOf(PandaUi.HEAD_A, PandaUi.HEAD_B)
            )
            isClickable = true
            elevation = 40f * d
        }
        val rings = Rings(act)
        root.addView(rings, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        val col = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER }
        val logo = ImageView(act).apply {
            setImageResource(R.drawable.ic_logo)
            background = GradientDrawable().apply { setColor(Color.WHITE); cornerRadius = 30f * d }
            setPadding((8 * d).toInt(), (8 * d).toInt(), (8 * d).toInt(), (8 * d).toInt())
        }
        col.addView(logo, LinearLayout.LayoutParams((110 * d).toInt(), (110 * d).toInt()))
        val title = TextView(act).apply {
            text = "جسر الصوت"
            textSize = 28f
            setTextColor(Color.WHITE)
            setTypeface(typeface, Typeface.BOLD)
            gravity = Gravity.CENTER
            setPadding(0, (18 * d).toInt(), 0, 0)
        }
        val tag = TextView(act).apply {
            text = "صوتك وصورتك وألعابك على الشاشة الكبيرة"
            textSize = 13.5f
            setTextColor(0xCCFFFFFF.toInt())
            gravity = Gravity.CENTER
            setPadding(0, (6 * d).toInt(), 0, 0)
        }
        col.addView(title)
        col.addView(tag)
        root.addView(col, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER))
        act.addContentView(root, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))

        logo.scaleX = 0.4f; logo.scaleY = 0.4f; logo.alpha = 0f
        title.alpha = 0f; title.translationY = 24f * d
        tag.alpha = 0f; tag.translationY = 24f * d
        logo.animate().scaleX(1f).scaleY(1f).alpha(1f).setDuration(650).setInterpolator(OvershootInterpolator(1.8f)).start()
        title.animate().alpha(1f).translationY(0f).setStartDelay(350).setDuration(450).start()
        tag.animate().alpha(1f).translationY(0f).setStartDelay(550).setDuration(450).start()

        val ringAnim = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 1700
            repeatCount = ValueAnimator.INFINITE
            interpolator = LinearInterpolator()
            addUpdateListener { rings.t = it.animatedValue as Float }
            start()
        }
        var finished = false
        fun finish() {
            if (finished) return
            finished = true
            ringAnim.cancel()
            onDone()
            root.animate().alpha(0f).setDuration(380).setListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(a: Animator) { (root.parent as? ViewGroup)?.removeView(root) }
            }).start()
        }
        root.setOnClickListener { finish() }
        root.postDelayed({ finish() }, 2000)
    }
}
