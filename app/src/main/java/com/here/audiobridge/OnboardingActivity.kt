package com.here.audiobridge

import android.Manifest
import android.animation.ValueAnimator
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PathMeasure
import android.graphics.RectF
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.view.GestureDetector
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import android.view.animation.LinearInterpolator
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/**
 * شاشة ترحيب اختيارية تظهر عند أول تشغيل: صفحات متحركة تشرح التطبيق،
 * ثم تجهيز اختياري للأذونات، واختيار المظهر، وعرض الجولة التفاعلية.
 */
class OnboardingActivity : Activity() {

    private class Req(
        val title: String, val sub: String, val ic: Ic,
        val check: () -> Boolean, val act: () -> Unit
    )

    private class ReqRow(val req: Req, val dot: Fx.PulseDot, val chip: TextView)

    private val d by lazy { resources.displayMetrics.density }
    private fun dp(v: Int) = (v * d).toInt()

    private val total = 7
    private var page = 0
    private lateinit var holder: FrameLayout
    private lateinit var dots: LinearLayout
    private lateinit var nextBtn: TextView
    private lateinit var skipBtn: TextView
    private lateinit var bottom: LinearLayout
    private val reqRows = ArrayList<ReqRow>()
    private var busyAnim = false
    private val rtl get() = resources.configuration.layoutDirection == View.LAYOUT_DIRECTION_RTL

    // ---------------------------------------------------------------
    // رسوم متحركة للصفحات
    // ---------------------------------------------------------------

    private abstract class Art(ctx: Context, private val dur: Long) : View(ctx) {
        protected var t = 0.35f
        protected val d = ctx.resources.displayMetrics.density
        protected val p = Paint(Paint.ANTI_ALIAS_FLAG)
        private val anim = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = dur
            repeatCount = ValueAnimator.INFINITE
            interpolator = LinearInterpolator()
            addUpdateListener { t = it.animatedValue as Float; invalidate() }
        }

        override fun onAttachedToWindow() { super.onAttachedToWindow(); if (Fx.on(context)) anim.start() }
        override fun onDetachedFromWindow() { anim.cancel(); super.onDetachedFromWindow() }

        protected fun sat(x: Float) = x.coerceIn(0f, 1f)
        protected fun frac(x: Float) = x - Math.floor(x.toDouble()).toFloat()
    }

    /** شعار في المنتصف مع موجات تنتشر وأيقونات تدور حوله. */
    private class ArtWelcome(ctx: Context) : Art(ctx, 7000) {
        private val icons = listOf(Ic.GAMEPAD, Ic.KEYBOARD, Ic.MOUSE, Ic.SPEAKER, Ic.SCREEN).map {
            Icons.drawable(ctx, it, PandaUi.C_ORANGE, 24)
        }
        private val logo = ctx.resources.getDrawable(R.drawable.ic_logo, null)

        override fun onDraw(c: Canvas) {
            val cx = width / 2f
            val cy = height / 2f
            p.style = Paint.Style.STROKE
            p.strokeWidth = 2f * d
            for (i in 0 until 3) {
                val k = frac(t * 3f + i / 3f)
                p.color = (PandaUi.ORANGE and 0x00FFFFFF) or (((1f - k) * 110).toInt() shl 24)
                c.drawCircle(cx, cy, 52 * d + 78 * d * k, p)
            }
            // مدارات
            p.color = (PandaUi.LINE and 0x00FFFFFF) or 0x99000000.toInt()
            p.strokeWidth = 1f * d
            c.drawOval(RectF(cx - 112 * d, cy - 66 * d, cx + 112 * d, cy + 66 * d), p)
            p.style = Paint.Style.FILL
            for ((i, ic) in icons.withIndex()) {
                val a = 2 * PI * (t + i / icons.size.toFloat())
                val x = cx + (112 * d * cos(a)).toFloat()
                val y = cy + (66 * d * sin(a)).toFloat()
                p.color = PandaUi.CARD
                c.drawCircle(x, y, 23 * d, p)
                p.style = Paint.Style.STROKE
                p.color = PandaUi.LINE
                p.strokeWidth = 1.2f * d
                c.drawCircle(x, y, 23 * d, p)
                p.style = Paint.Style.FILL
                ic.setBounds((x - 12 * d).toInt(), (y - 12 * d).toInt(), (x + 12 * d).toInt(), (y + 12 * d).toInt())
                ic.draw(c)
            }
            p.color = 0xFFFFFFFF.toInt()
            val r = RectF(cx - 46 * d, cy - 46 * d, cx + 46 * d, cy + 46 * d)
            c.drawRoundRect(r, 22 * d, 22 * d, p)
            logo.setBounds((cx - 40 * d).toInt(), (cy - 40 * d).toInt(), (cx + 40 * d).toInt(), (cy + 40 * d).toInt())
            logo.draw(c)
        }
    }

    /** تابلت ← كابل ← شاشة، ونقاط صوت تنتقل وموجات تخرج من الشاشة. */
    private class ArtBridge(ctx: Context) : Art(ctx, 3600) {
        private val speaker = Icons.drawable(ctx, Ic.SPEAKER, PandaUi.C_ORANGE, 26)
        private val rr = RectF()

        override fun onDraw(c: Canvas) {
            val w = width.toFloat()
            val cy = height / 2f
            val tabX = w - 56 * d      // التابلت على اليمين (اتجاه القراءة)
            val monX = 92 * d          // الشاشة على اليسار
            // كابل
            p.style = Paint.Style.STROKE
            p.strokeWidth = 3f * d
            p.color = PandaUi.LINE
            c.drawLine(monX + 54 * d, cy + 22 * d, tabX - 34 * d, cy + 22 * d, p)
            // نقاط تنتقل
            p.style = Paint.Style.FILL
            for (i in 0 until 4) {
                val k = frac(t * 1.5f + i / 4f)
                val x = (tabX - 34 * d) + ((monX + 54 * d) - (tabX - 34 * d)) * k
                p.color = (PandaUi.ORANGE and 0x00FFFFFF) or ((sin(PI * k) * 255).toInt().coerceIn(0, 255) shl 24)
                c.drawCircle(x, cy + 22 * d, 5 * d, p)
            }
            // التابلت
            rr.set(tabX - 34 * d, cy - 52 * d, tabX + 34 * d, cy + 52 * d)
            p.color = PandaUi.CARD
            c.drawRoundRect(rr, 12 * d, 12 * d, p)
            p.style = Paint.Style.STROKE
            p.strokeWidth = 2.2f * d
            p.color = PandaUi.ORANGE
            c.drawRoundRect(rr, 12 * d, 12 * d, p)
            speaker.setBounds((tabX - 13 * d).toInt(), (cy - 13 * d).toInt(), (tabX + 13 * d).toInt(), (cy + 13 * d).toInt())
            speaker.draw(c)
            // الشاشة
            rr.set(monX - 62 * d, cy - 52 * d, monX + 62 * d, cy + 34 * d)
            p.style = Paint.Style.FILL
            p.color = PandaUi.CARD
            c.drawRoundRect(rr, 10 * d, 10 * d, p)
            p.style = Paint.Style.STROKE
            p.color = PandaUi.ORANGE
            c.drawRoundRect(rr, 10 * d, 10 * d, p)
            p.style = Paint.Style.FILL
            c.drawRect(monX - 5 * d, cy + 34 * d, monX + 5 * d, cy + 48 * d, p)
            c.drawRoundRect(RectF(monX - 28 * d, cy + 46 * d, monX + 28 * d, cy + 52 * d), 3 * d, 3 * d, p)
            // مثلث تشغيل داخل الشاشة
            val pl = Path().apply {
                moveTo(monX - 9 * d, cy - 28 * d); lineTo(monX + 13 * d, cy - 9 * d); lineTo(monX - 9 * d, cy + 10 * d); close()
            }
            p.color = (PandaUi.ORANGE and 0x00FFFFFF) or 0xCC000000.toInt()
            c.drawPath(pl, p)
            // موجات صوت من الشاشة
            p.style = Paint.Style.STROKE
            p.strokeWidth = 2.4f * d
            for (i in 0 until 3) {
                val k = frac(t * 2f + i / 3f)
                p.color = (PandaUi.ORANGE and 0x00FFFFFF) or (((1f - k) * 200).toInt() shl 24)
                val rad = 18 * d + 30 * d * k
                c.drawArc(RectF(monX - 62 * d - rad, cy - 9 * d - rad, monX - 62 * d + rad, cy - 9 * d + rad), 140f, 80f, false, p)
            }
        }
    }

    /** شاشة لعبة بأزرار لمس افتراضية تُضغط تباعًا مع موجات لمس. */
    private class ArtControl(ctx: Context) : Art(ctx, 4200) {
        private val txt = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textAlign = Paint.Align.CENTER; typeface = android.graphics.Typeface.DEFAULT_BOLD
        }
        private val rr = RectF()

        override fun onDraw(c: Canvas) {
            val cx = width / 2f
            val cy = height / 2f
            rr.set(cx - 118 * d, cy - 72 * d, cx + 118 * d, cy + 72 * d)
            p.style = Paint.Style.FILL
            p.color = if (PandaUi.DARK) 0xFF03150F.toInt() else 0xFF1F2937.toInt()
            c.drawRoundRect(rr, 16 * d, 16 * d, p)
            p.style = Paint.Style.STROKE
            p.strokeWidth = 2f * d
            p.color = PandaUi.ORANGE
            c.drawRoundRect(rr, 16 * d, 16 * d, p)
            // عصا التحكم
            val jx = cx - 62 * d
            val jy = cy + 6 * d
            p.strokeWidth = 1.6f * d
            p.color = 0x88FFFFFF.toInt()
            c.drawCircle(jx, jy, 30 * d, p)
            val ka = 2 * PI * t * 2
            p.style = Paint.Style.FILL
            p.color = (PandaUi.ORANGE and 0x00FFFFFF) or 0xDD000000.toInt()
            c.drawCircle(jx + (13 * d * cos(ka)).toFloat(), jy + (13 * d * sin(ka)).toFloat(), 12 * d, p)
            // أزرار
            val names = listOf("A", "B", "X")
            val bx = floatArrayOf(cx + 44 * d, cx + 78 * d, cx + 58 * d)
            val by = floatArrayOf(cy + 24 * d, cy + 2 * d, cy - 26 * d)
            val active = (t * 3f).toInt().coerceIn(0, 2)
            val k = frac(t * 3f)
            for (i in 0 until 3) {
                val on = i == active
                val press = if (on) sin(PI * k).toFloat() else 0f
                p.style = Paint.Style.FILL
                p.color = if (on) ((PandaUi.ORANGE and 0x00FFFFFF) or (((0.35f + 0.65f * press) * 255).toInt() shl 24)) else 0x33FFFFFF
                c.drawCircle(bx[i], by[i], (15 + 2 * press) * d, p)
                txt.textSize = 13 * d
                txt.color = if (on && press > 0.5f) PandaUi.ON_ACCENT else 0xFFFFFFFF.toInt()
                c.drawText(names[i], bx[i], by[i] + 4.5f * d, txt)
                if (on) {
                    p.style = Paint.Style.STROKE
                    p.strokeWidth = 2f * d
                    p.color = (PandaUi.ORANGE and 0x00FFFFFF) or (((1f - k) * 200).toInt() shl 24)
                    c.drawCircle(bx[i], by[i], 15 * d + 26 * d * k, p)
                }
            }
        }
    }

    /** شبكة أدوات تُضاء واحدة بعد الأخرى. */
    private class ArtTools(ctx: Context) : Art(ctx, 4800) {
        private val accents = listOf(PandaUi.C_TEAL, PandaUi.C_VIOLET, PandaUi.C_AMBER, PandaUi.C_BLUE, PandaUi.C_PINK, PandaUi.C_GREEN)
        private val icons = listOf(Ic.SCREEN, Ic.WINDOWS, Ic.SYNC, Ic.APPS, Ic.JOYSTICK, Ic.PULSE)
        private val dr = icons.indices.map { Icons.drawable(ctx, icons[it], accents[it], 26) }
        private val rr = RectF()

        override fun onDraw(c: Canvas) {
            val cx = width / 2f
            val cy = height / 2f
            val cell = 62 * d
            val gap = 14 * d
            val active = (t * 6f).toInt().coerceIn(0, 5)
            val k = frac(t * 6f)
            for (i in 0 until 6) {
                val col = i % 3
                val row = i / 3
                val x = cx + (col - 1) * (cell + gap)
                val y = cy + (row - 0.5f) * (cell + gap)
                val s = if (i == active) 1f + 0.12f * sin(PI * k).toFloat() else 1f
                val h = cell / 2f * s
                rr.set(x - h, y - h, x + h, y + h)
                p.style = Paint.Style.FILL
                p.color = PandaUi.CARD
                c.drawRoundRect(rr, 18 * d, 18 * d, p)
                p.style = Paint.Style.STROKE
                p.strokeWidth = (if (i == active) 2.4f else 1.2f) * d
                p.color = if (i == active) accents[i] else PandaUi.LINE
                c.drawRoundRect(rr, 18 * d, 18 * d, p)
                val ih = 14 * d * s
                dr[i].setBounds((x - ih).toInt(), (y - ih).toInt(), (x + ih).toInt(), (y + ih).toInt())
                dr[i].draw(c)
            }
        }
    }

    /** علامة صح ترسم نفسها مع قصاصات احتفال. */
    private class ArtDone(ctx: Context) : Art(ctx, 4000) {
        private val check = Path()
        private val seg = Path()

        override fun onDraw(c: Canvas) {
            val cx = width / 2f
            val cy = height / 2f
            val grow = sat(t / 0.18f)
            p.style = Paint.Style.FILL
            p.color = (PandaUi.ORANGE and 0x00FFFFFF) or 0x2A000000
            c.drawCircle(cx, cy, 74 * d * grow, p)
            p.shader = null
            p.color = PandaUi.ORANGE
            c.drawCircle(cx, cy, 48 * d * grow, p)
            check.reset()
            check.moveTo(cx - 20 * d, cy + 1 * d)
            check.lineTo(cx - 5 * d, cy + 16 * d)
            check.lineTo(cx + 22 * d, cy - 14 * d)
            val m = PathMeasure(check, false)
            seg.reset()
            m.getSegment(0f, m.length * sat((t - 0.12f) / 0.2f), seg, true)
            p.style = Paint.Style.STROKE
            p.strokeWidth = 7f * d
            p.strokeCap = Paint.Cap.ROUND
            p.strokeJoin = Paint.Join.ROUND
            p.color = PandaUi.ON_ACCENT
            c.drawPath(seg, p)
            // قصاصات
            val local = sat((t - 0.2f) / 0.5f)
            if (local > 0f && local < 1f) {
                val colors = intArrayOf(PandaUi.C_ORANGE, PandaUi.C_TEAL, PandaUi.C_AMBER, PandaUi.C_VIOLET, PandaUi.C_PINK)
                p.style = Paint.Style.FILL
                val ease = 1f - (1f - local) * (1f - local)
                for (i in 0 until 16) {
                    val a = 2 * PI * i / 16 + (i % 3) * 0.12
                    val dist = (70 + (i % 4) * 14) * d * ease
                    val x = cx + (dist * cos(a)).toFloat()
                    val y = cy + (dist * sin(a)).toFloat() + 22 * d * local * local
                    p.color = (colors[i % colors.size] and 0x00FFFFFF) or (((1f - local) * 255).toInt() shl 24)
                    c.drawCircle(x, y, (3 + i % 3) * d, p)
                }
            }
        }
    }

    // ---------------------------------------------------------------
    // دورة الحياة
    // ---------------------------------------------------------------

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        page = savedInstanceState?.getInt("page", 0) ?: 0
        window.statusBarColor = PandaUi.BG_TOP
        window.navigationBarColor = PandaUi.BG_BOTTOM
        if (!PandaUi.DARK) {
            @Suppress("DEPRECATION")
            window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR
        }

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = PandaUi.pageBg()
        }
        holder = FrameLayout(this)
        root.addView(holder, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))

        bottom = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(20), dp(8), dp(20), dp(22))
        }
        skipBtn = PandaUi.ghost(this, "تخطي") { finishOnboarding(false) }
        dots = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER }
        nextBtn = PandaUi.primary(this, "التالي") { go(page + 1) }
        bottom.addView(skipBtn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        bottom.addView(dots, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        bottom.addView(nextBtn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        root.addView(bottom, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        setContentView(root)

        gd = GestureDetector(this, object : GestureDetector.SimpleOnGestureListener() {
            override fun onFling(e1: MotionEvent?, e2: MotionEvent, vx: Float, vy: Float): Boolean {
                if (abs(vx) < 900f || abs(vx) < abs(vy)) return false
                val forward = if (rtl) vx > 0 else vx < 0
                go(page + if (forward) 1 else -1)
                return true
            }
        })

        holder.post { showPage(page, 0) }
    }

    private lateinit var gd: GestureDetector

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        if (::gd.isInitialized) gd.onTouchEvent(ev)
        return super.dispatchTouchEvent(ev)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putInt("page", page)
    }

    override fun onResume() {
        super.onResume()
        refreshReqs()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (page > 0) go(page - 1) else finishOnboarding(false)
    }

    private fun finishOnboarding(tour: Boolean) {
        Theme.setOnboarded(this, true)
        getSharedPreferences("audiobridge", MODE_PRIVATE).edit().putBoolean("start_tour", tour).apply()
        finish()
    }

    // ---------------------------------------------------------------
    // التنقل بين الصفحات
    // ---------------------------------------------------------------

    private fun go(n: Int) {
        if (n < 0 || n >= total || n == page || busyAnim) return
        showPage(n, if (n > page) 1 else -1)
    }

    private fun showPage(n: Int, dir: Int) {
        val old = if (holder.childCount > 0) holder.getChildAt(0) else null
        page = n
        val v = buildPage(n)
        holder.addView(v, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        val last = n == total - 1
        bottom.visibility = if (last) View.GONE else View.VISIBLE
        nextBtn.text = if (n == 0) "ابدأ" else "التالي"
        renderDots()
        val inner = (v as? ScrollView)?.getChildAt(0) as? ViewGroup
        if (inner != null) Fx.enter((0 until inner.childCount).map { inner.getChildAt(it) }, 120L, 70L)
        if (dir == 0 || !Fx.on(this)) {
            if (old != null) holder.removeView(old)
            return
        }
        busyAnim = true
        val w = holder.width.toFloat()
        val out = (if (rtl) dir else -dir) * w * 0.5f
        v.translationX = -out
        v.alpha = 0f
        v.animate().translationX(0f).alpha(1f).setDuration(360).setInterpolator(DecelerateInterpolator(1.6f)).start()
        old?.animate()?.translationX(out)?.alpha(0f)?.setDuration(300)?.withEndAction {
            holder.removeView(old)
            busyAnim = false
        }?.start() ?: run { busyAnim = false }
    }

    private fun renderDots() {
        dots.removeAllViews()
        for (i in 0 until total) {
            val on = i == page
            dots.addView(View(this).apply {
                background = if (on) PandaUi.accentBg(dp(4)) else PandaUi.rounded(PandaUi.LINE, dp(4))
            }, LinearLayout.LayoutParams(if (on) dp(22) else dp(8), dp(8)).apply { marginStart = dp(3); marginEnd = dp(3) })
        }
    }

    // ---------------------------------------------------------------
    // محتوى الصفحات
    // ---------------------------------------------------------------

    private fun buildPage(n: Int): View {
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(24), dp(40), dp(24), dp(12))
        }
        fun art(v: View) = col.addView(v, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(250)))
        fun heading(t: String, s: String) {
            col.addView(PandaUi.text(this, t, 24f, PandaUi.INK, true).apply {
                gravity = Gravity.CENTER; setPadding(0, dp(14), 0, 0)
            })
            col.addView(PandaUi.text(this, s, 14.5f, PandaUi.SUB).apply {
                gravity = Gravity.CENTER; setPadding(dp(6), dp(10), dp(6), dp(14)); setLineSpacing(0f, 1.2f)
            })
        }
        when (n) {
            0 -> {
                art(ArtWelcome(this))
                heading("مرحبًا بك في جسر الصوت", "صوت التابلت وصورته وألعابه على الشاشة الكبيرة، بتحكم كامل وبلمسة واحدة.\nجولة قصيرة تعرّفك بكل شيء، ويمكنك تخطيها في أي وقت.")
            }
            1 -> {
                art(ArtBridge(this))
                heading("صوت وصورة معًا", "وصّل الشاشة عبر HDMI وشغّل الجسر، فيخرج صوت التابلت من الشاشة أو سماعاتها، مع تحكم بالتضخيم لكل تطبيق على حدة.")
            }
            2 -> {
                art(ArtControl(this))
                heading("تحكّم كامل بالألعاب", "حوّل اليد والكيبورد والماوس إلى لمس على الشاشة. حرّر الأزرار فوق اللعبة نفسها، واستورد الإعدادات الجاهزة من نص أو قوالب.")
            }
            3 -> {
                art(ArtTools(this))
                heading("أدوات تعمل لك", "مساحة عمل بتقسيم الشاشة، متابعة تلقائية للتطبيقات، تكبير داخل اللعبة، ماكرو، وتشخيص يصلح المشاكل بضغطة.")
            }
            4 -> {
                col.addView(PandaUi.iconBox(this, Ic.BOLT, PandaUi.C_ORANGE, 64, 34, 20).apply { Fx.pop(this) })
                heading("جهّز التطبيق (اختياري)", "فعّل ما تحتاجه الآن أو اتركه لوقت لاحق. كل شيء متاح لاحقًا من الإعدادات.")
                col.addView(setupList())
            }
            5 -> {
                col.addView(PandaUi.iconBox(this, Ic.LAYERS, PandaUi.C_ORANGE, 64, 34, 20).apply { Fx.pop(this) })
                heading("اختر مظهرك", "غيّره متى شئت من «المزيد».")
                col.addView(ThemeUi.chooser(this) { recreate() }, LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
                col.addView(PandaUi.switchRow(this, "الحركات والتأثيرات", Theme.animOn(this)) { Theme.setAnim(this, it) }.apply {
                    setPadding(dp(4), dp(16), dp(4), 0)
                })
            }
            else -> {
                art(ArtDone(this))
                heading("كل شيء جاهز", "هل تريد جولة تفاعلية سريعة تُظهر لك أماكن الأشياء داخل التطبيق؟")
                col.addView(PandaUi.actionButton(this, "ابدأ الجولة التفاعلية", Ic.PLAY, true) { finishOnboarding(true) })
                col.addView(PandaUi.actionButton(this, "ادخل التطبيق", Ic.CHECK, false) { finishOnboarding(false) })
                col.addView(PandaUi.ghost(this, "السابق") { go(page - 1) }.apply { setPadding(dp(20), dp(14), dp(20), dp(10)) })
            }
        }
        return ScrollView(this).apply {
            isFillViewport = true
            isVerticalScrollBarEnabled = false
            addView(col, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }
    }

    // ---------------------------------------------------------------
    // قائمة التجهيز الاختيارية
    // ---------------------------------------------------------------

    private fun reqs(): List<Req> = listOf(
        Req("Shizuku", "لمس الشاشة الخارجية والتثبيت الصامت", Ic.BOLT, {
            try {
                rikka.shizuku.Shizuku.pingBinder() &&
                    rikka.shizuku.Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
            } catch (_: Throwable) { false }
        }) {
            try {
                if (!rikka.shizuku.Shizuku.pingBinder()) {
                    packageManager.getLaunchIntentForPackage("moe.shizuku.privileged.api")?.let { startActivity(it) }
                } else rikka.shizuku.Shizuku.requestPermission(31)
            } catch (_: Throwable) { }
        },
        Req("إمكانية الوصول", "لقطات الشاشة والمؤشر والمتابعة التلقائية", Ic.POINTER, { TouchpadService.instance != null }) {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        },
        Req("التقاط الصوت", "إذن الميكروفون اللازم لالتقاط صوت الجهاز", Ic.VOLUME, {
            checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        }) { requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 32) },
        Req("الإشعارات", "إشعار تشغيل الجسر", Ic.ALERT, {
            Build.VERSION.SDK_INT < 33 ||
                checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        }) { if (Build.VERSION.SDK_INT >= 33) requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 33) },
        Req("تثبيت التحديثات", "السماح للتطبيق بتحديث نفسه", Ic.SYNC, { packageManager.canRequestPackageInstalls() }) {
            startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:$packageName")))
        },
        Req("عدم إيقاف الخدمة", "استثناء من توفير البطارية (HyperOS)", Ic.BATTERY, {
            (getSystemService(Context.POWER_SERVICE) as PowerManager).isIgnoringBatteryOptimizations(packageName)
        }) { startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) }
    )

    private fun setupList(): View {
        reqRows.clear()
        val card = PandaUi.card(this)
        for ((i, r) in reqs().withIndex()) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, dp(8), 0, dp(8))
            }
            row.addView(PandaUi.iconBox(this, r.ic, PandaUi.C_ORANGE, 40, 21, 12))
            val col = PandaUi.column(this).apply { setPadding(dp(12), 0, dp(8), 0) }
            col.addView(PandaUi.text(this, r.title, 14f, PandaUi.INK, true))
            col.addView(PandaUi.text(this, r.sub, 11.5f, PandaUi.SUB))
            row.addView(col, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            val dot = Fx.PulseDot(this)
            row.addView(dot, LinearLayout.LayoutParams(dp(18), dp(18)).apply { marginEnd = dp(8) })
            val chip = PandaUi.chip(this, "تفعيل", true) { r.act() }
            row.addView(chip)
            card.addView(row)
            if (i < 5) card.addView(PandaUi.divider(this))
            reqRows += ReqRow(r, dot, chip)
        }
        refreshReqs()
        return card
    }

    private fun refreshReqs() {
        for (row in reqRows) {
            val ok = try { row.req.check() } catch (_: Throwable) { false }
            row.dot.color = if (ok) PandaUi.C_GREEN else 0xFFEF4444.toInt()
            row.dot.pulsing = ok
            row.chip.visibility = if (ok) View.INVISIBLE else View.VISIBLE
        }
    }
}
