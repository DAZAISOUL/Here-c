package com.here.audiobridge

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Point
import android.graphics.Rect
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.RemoteException
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.Surface
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import rikka.shizuku.Shizuku
import kotlin.math.min

/**
 * وضع الألعاب: سطح لمس يملأ شاشة التابلت. اللمس عليه (حتى 16 إصبعًا) يُحقن مباشرة
 * على الشاشة الخارجية عبر Shizuku، فتعمل الإيماءات (تقريب/تكبير/عصا ألعاب) كالمعتاد.
 *
 * «تخطيط التابلت»: تُضبط الشاشة الخارجية على نسبة شاشة التابلت نفسها (wm size)،
 * فتكون أماكن الأزرار ومناطق اللمس في اللعبة كما اعتدت عليها على التابلت.
 */
class GameActivity : Activity() {

    private companion object {
        const val REQ_SHIZUKU = 77
    }

    private val handler = Handler(Looper.getMainLooper())
    private val prefs by lazy { getSharedPreferences("audiobridge", MODE_PRIVATE) }

    private lateinit var container: FrameLayout
    private lateinit var panel: LinearLayout
    private lateinit var statusView: TextView
    private lateinit var tabletButton: Button

    private var gameView: GameView? = null
    private var displayId = -1
    private var extW = 0
    private var extH = 0
    private var physW = 0
    private var physH = 0

    private var tabletMode = true
    private var appliedW = 0
    private var appliedH = 0
    private var nativeChecked = false

    private var surface: Surface? = null
    private var surfW = 0
    private var surfH = 0

    private var resumed = false
    private var mirrorOn = false
    private var mirrorBusy = false
    private var fallback = false
    private var lastFrame: Frame? = null

    private var displayMsg = ""
    private var shizukuMsg = ""
    private var mirrorMsg = ""
    private var sizeMsg = ""
    private var injectMsg = ""

    private val binderListener = Shizuku.OnBinderReceivedListener {
        runOnUiThread { refreshShizuku() }
    }

    private val permListener = Shizuku.OnRequestPermissionResultListener { _, result ->
        runOnUiThread {
            if (result == PackageManager.PERMISSION_GRANTED) {
                refreshShizuku()
            } else {
                shizukuMsg = "لم تمنح Shizuku الإذن لهذا التطبيق"
                render()
            }
        }
    }

    private val poll = object : Runnable {
        override fun run() {
            if (!resumed) return
            RemoteClient.remote?.let {
                try {
                    injectMsg = it.lastError()
                } catch (_: Throwable) {
                }
            }
            render()
            handler.postDelayed(this, 1500)
        }
    }

    private val fallbackLoop = object : Runnable {
        override fun run() {
            if (!fallback || !resumed) return
            val svc = TouchpadService.instance
            val holder = gameView?.holder
            if (svc == null || holder == null) {
                mirrorMsg = "المعاينة الحيّة غير متاحة. لعرض لقطات: فعّل «جسر الصوت» في إمكانية الوصول"
                render()
                handler.postDelayed(this, 1000)
                return
            }
            svc.captureExternal { frame, err ->
                if (frame != null) {
                    try {
                        val c = holder.lockHardwareCanvas()
                        c.drawBitmap(frame.bitmap, null, Rect(0, 0, c.width, c.height), null)
                        holder.unlockCanvasAndPost(c)
                    } catch (_: Throwable) {
                    }
                    lastFrame?.release() // نحرر اللقطة السابقة فقط بعد رسم الجديدة
                    lastFrame = frame
                } else if (err != null) {
                    mirrorMsg = err
                }
                if (fallback && resumed) handler.postDelayed(this, 350)
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        // الافتراضي: تخطيط التابلت (نسبة 3:2): شكل طبيعي ولمس متناسق بلا تمدد
        tabletMode = prefs.getBoolean("tablet_layout_v3", true)

        val root = FrameLayout(this).apply { setBackgroundColor(0xFF000000.toInt()) }
        container = FrameLayout(this)
        root.addView(
            container,
            FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        )

        statusView = TextView(this).apply {
            setTextColor(0xFFBDC1C6.toInt())
            textSize = 12f
            setPadding(16, 6, 16, 6)
        }

        fun row(vararg items: Pair<String, () -> Unit>): LinearLayout {
            val r = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            for ((label, action) in items) {
                r.addView(
                    Button(this).apply {
                        text = label
                        textSize = 13f
                        setOnClickListener { action() }
                    },
                    LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                )
            }
            return r
        }

        fun key(code: Int) {
            try {
                RemoteClient.remote?.key(code, displayId)
            } catch (_: Throwable) {
            }
        }

        val row1 = row(
            "آخر تطبيق ← الشاشة" to { sendLastApp() },
            "رجوع" to { key(KeyEvent.KEYCODE_BACK) },
            "الرئيسية" to { goMainMenu() },
            "الأخيرة" to { key(KeyEvent.KEYCODE_APP_SWITCH) },
            "فتح تطبيق" to {
                ExternalLauncher.showPicker(this) { msg ->
                    Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
                }
            }
        )
        val row2 = row(
            "الصوت −" to { changeGain(-0.5f) },
            "الصوت +" to { changeGain(+0.5f) },
            "إعادة المعاينة" to { retryMirror() },
            "فتح Shizuku" to {
                packageManager.getLaunchIntentForPackage("moe.shizuku.privileged.api")
                    ?.let { startActivity(it) }
                    ?: Toast.makeText(this, "Shizuku غير مثبّت", Toast.LENGTH_LONG).show()
            }
        )
        val row3 = row(
            "تخطيط التابلت" to { toggleTablet() },
            "إخفاء اللوحة" to { panel.visibility = View.GONE }
        )
        tabletButton = row3.getChildAt(0) as Button
        updateTabletButton()

        panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(0xE6202124.toInt())
            addView(statusView)
            addView(row1)
            addView(row2)
            addView(row3)
        }
        root.addView(
            panel,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM
            )
        )

        // زر صغير لإظهار/إخفاء اللوحة. يُترك الباقي كله سطح لمس.
        val toggle = Button(this).apply {
            text = "☰"
            alpha = 0.55f
            setOnClickListener {
                panel.visibility = if (panel.visibility == View.VISIBLE) View.GONE else View.VISIBLE
            }
        }
        root.addView(toggle, FrameLayout.LayoutParams(dp(56), dp(40), Gravity.TOP or Gravity.CENTER_HORIZONTAL))

        setContentView(root)
        goImmersive()

        Shizuku.addBinderReceivedListenerSticky(binderListener)
        Shizuku.addRequestPermissionResultListener(permListener)
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) goImmersive()
    }

    private fun goImmersive() {
        if (Build.VERSION.SDK_INT >= 30) {
            window.setDecorFitsSystemWindows(false)
            window.insetsController?.let {
                it.hide(WindowInsets.Type.systemBars())
                it.systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            }
        } else {
            @Suppress("DEPRECATION")
            window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or
                View.SYSTEM_UI_FLAG_FULLSCREEN or
                View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or
                View.SYSTEM_UI_FLAG_LAYOUT_STABLE or
                View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or
                View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
        }
    }

    override fun onResume() {
        super.onResume()
        TouchpadService.instance?.setCursorVisible(false) // لا مؤشر في وضع اللمس
        resumed = true
        RemoteClient.onChanged = {
            mirrorOn = false
            mirrorBusy = false
            if (RemoteClient.remote != null) {
                tryMirror()
                applyTabletLayout()
                ensureNativeSize()
            } else {
                mirrorMsg = "انقطع الاتصال بالخدمة"
                handler.postDelayed({ if (resumed) refreshShizuku() }, 1000)
            }
            render()
        }
        ensureView()
        ensureNativeSize()
        refreshShizuku()
        handler.post(poll)
    }

    override fun onPause() {
        resumed = false
        handler.removeCallbacks(poll)
        RemoteClient.onChanged = null
        stopMirror()
        super.onPause()
    }

    override fun onDestroy() {
        // عند الخروج من وضع الألعاب نعيد الشاشة الخارجية لحجمها الأصلي
        if (isFinishing && appliedW != 0) resetDisplaySize(wait = true)
        Shizuku.removeBinderReceivedListener(binderListener)
        Shizuku.removeRequestPermissionResultListener(permListener)
        super.onDestroy()
    }

    // ---------- Shizuku ----------

    private fun refreshShizuku() {
        try {
            when {
                !Shizuku.pingBinder() ->
                    shizukuMsg = "Shizuku غير شغّال. ثبّته وشغّله (التصحيح اللاسلكي) ثم ارجع هنا."

                Shizuku.isPreV11() ->
                    shizukuMsg = "نسخة Shizuku قديمة، حدّثها"

                Shizuku.checkSelfPermission() != PackageManager.PERMISSION_GRANTED -> {
                    shizukuMsg = "بانتظار إذن Shizuku… وافق في النافذة التي ستظهر"
                    Shizuku.requestPermission(REQ_SHIZUKU)
                }

                else -> {
                    shizukuMsg = "Shizuku جاهز"
                    RemoteClient.bind(this)
                }
            }
        } catch (t: Throwable) {
            shizukuMsg = "خطأ Shizuku: ${t.message}"
        }
        render()
    }

    // ---------- الشاشة الخارجية والواجهة ----------

    private fun ensureView() {
        val ext = ExternalLauncher.externalDisplay(this)
        if (ext == null) {
            removeView()
            displayMsg = "لا توجد شاشة خارجية مستقلة (فعّل وضع التمديد/سطح المكتب)"
            render()
            return
        }
        displayMsg = ""
        val p = Point()
        @Suppress("DEPRECATION")
        ext.getRealSize(p)
        physW = ext.mode.physicalWidth
        physH = ext.mode.physicalHeight

        val existing = gameView
        if (existing != null && ext.displayId == displayId) {
            extW = p.x
            extH = p.y
            existing.setExt(p.x, p.y)
            return
        }

        removeView()
        displayId = ext.displayId
        extW = p.x
        extH = p.y
        appliedW = 0
        appliedH = 0
        val v = GameView(this, extW, extH, displayId)
        v.fill = true // السطح يملأ شاشة التابلت دائمًا، والمعاينة تتمدد لتملأه
        v.onSurface = { s, w, h ->
            val same = surface === s && surfW == w && surfH == h
            surface = s
            surfW = w
            surfH = h
            if (!(same && (mirrorOn || mirrorBusy))) {
                mirrorOn = false
                tryMirror()
            }
            applyTabletLayout()
        }
        v.onGone = {
            stopMirror()
            surface = null
        }
        container.addView(
            v,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.TOP or Gravity.CENTER_HORIZONTAL
            )
        )
        gameView = v
    }

    private fun removeView() {
        stopMirror()
        gameView?.let { container.removeView(it) }
        gameView = null
        surface = null
    }

    // ---------- تخطيط التابلت ----------

    /** يضبط الشاشة الخارجية على نسبة سطح اللمس (شاشة التابلت) مع الإبقاء على ارتفاعها الفعلي. */
    private fun applyTabletLayout() {
        if (!tabletMode) return
        val r = RemoteClient.remote ?: return
        val vw = gameView?.width ?: 0
        val vh = gameView?.height ?: 0
        if (vw <= 0 || vh <= 0 || physW <= 0 || physH <= 0 || displayId < 0) return

        var tw = physH * vw / vh
        var th = physH
        if (tw > physW) {
            tw = physW
            th = physW * vh / vw
        }
        tw = tw and 1.inv()
        th = th and 1.inv()
        if (appliedW == tw && appliedH == th) return
        appliedW = tw
        appliedH = th

        val did = displayId
        sizeMsg = "جارٍ ضبط الشاشة الخارجية على ${tw}×${th}…"
        render()
        Thread {
            val out = try {
                r.shell("wm size ${tw}x${th} -d $did")
            } catch (t: Throwable) {
                "خطأ: ${t.message}"
            }
            runOnUiThread {
                sizeMsg = if (out.isBlank()) "تخطيط التابلت: ${tw}×${th}" else "تخطيط التابلت: $out"
                handler.postDelayed({ afterSizeChange() }, 700)
                render()
            }
        }.start()
    }

    /**
     * إن كانت الشاشة الخارجية ما تزال بحجم مغيّر من تشغيل سابق لـ«تخطيط التابلت»،
     * نعيدها لحجمها الأصلي الكامل (مرة واحدة في كل جلسة).
     */
    private fun ensureNativeSize() {
        if (tabletMode || nativeChecked) return
        if (RemoteClient.remote == null || physW <= 0 || physH <= 0) return
        nativeChecked = true
        if (extW != physW || extH != physH) resetDisplaySize()
    }

    private fun afterSizeChange() {
        val ext = ExternalLauncher.externalDisplay(this) ?: return
        val p = Point()
        @Suppress("DEPRECATION")
        ext.getRealSize(p)
        val changed = extW > 0 && extH > 0 && (p.x != extW || p.y != extH)
        extW = p.x
        extH = p.y
        gameView?.setExt(p.x, p.y)
        val pkg = ExternalLauncher.lastPkg
        val r = RemoteClient.remote
        if (changed && pkg != null && r != null) {
            // نافذة التطبيق تبقى بحجمها القديم (فتُقصّ) ولا يمكن تغييرها، فنعيد تشغيله بالحجم الجديد
            Thread {
                try {
                    r.shell("am force-stop $pkg")
                } catch (_: Throwable) {
                }
                try {
                    Thread.sleep(500)
                } catch (_: InterruptedException) {
                }
                runOnUiThread {
                    ExternalLauncher.launch(this, packageManager.getLaunchIntentForPackage(pkg))
                }
            }.start()
        }
        if (changed && (mirrorOn || fallback)) {
            stopMirror()
            tryMirror()
        }
        render()
    }

    private fun resetDisplaySize(wait: Boolean = false) {
        val r = RemoteClient.remote
        val did = displayId
        appliedW = 0
        appliedH = 0
        if (r == null || did < 0) return
        if (wait) {
            try {
                r.shell("wm size reset -d $did")
            } catch (_: Throwable) {
            }
            return
        }
        Thread {
            try {
                r.shell("wm size reset -d $did")
            } catch (_: Throwable) {
            }
            runOnUiThread {
                sizeMsg = "عاد حجم الشاشة الخارجية لوضعه الأصلي"
                handler.postDelayed({ afterSizeChange() }, 700)
                render()
            }
        }.start()
    }

    private fun toggleTablet() {
        tabletMode = !tabletMode
        prefs.edit().putBoolean("tablet_layout_v3", tabletMode).apply()
        updateTabletButton()
        if (tabletMode) applyTabletLayout() else resetDisplaySize()
    }

    private fun updateTabletButton() {
        tabletButton.text = if (tabletMode) "تخطيط التابلت: تشغيل" else "تخطيط التابلت: إيقاف"
    }

    // ---------- نقل آخر تطبيق ----------

    /** أول حزمة في قائمة الأخيرة ليست تطبيقنا ولا الشاشة الرئيسية ولا النظام. */
    private fun pickLastPackage(dump: String): String? {
        val skip = setOf(
            packageName, "android", "com.miui.home", "com.android.launcher3",
            "com.mi.android.globallauncher", "moe.shizuku.privileged.api"
        )
        val re = Regex("(?:A=\\d+:|realActivity=)([A-Za-z][A-Za-z0-9_]*(?:\\.[A-Za-z0-9_]+)+)")
        for (m in re.findAll(dump)) {
            val p = m.groupValues[1]
            if (p !in skip && !p.startsWith("com.android.systemui") && !p.contains("inputmethod")) return p
        }
        return null
    }

    /** يعرض آخر تطبيق استخدمته على الشاشة الخارجية بضغطة واحدة، دون اختياره من قائمة. */
    private fun sendLastApp() {
        val r = RemoteClient.remote
        Thread {
            var pkg: String? = null
            if (r != null) {
                try {
                    pkg = pickLastPackage(r.shell("dumpsys activity recents"))
                } catch (_: Throwable) {
                }
            }
            if (pkg == null) pkg = TouchpadService.instance?.lastApp
            runOnUiThread {
                if (pkg == null) {
                    Toast.makeText(this, "لم أجد تطبيقًا سابقًا. افتح التطبيق على التابلت ثم ارجع", Toast.LENGTH_LONG).show()
                    return@runOnUiThread
                }
                val msg = ExternalLauncher.launch(this, packageManager.getLaunchIntentForPackage(pkg))
                Toast.makeText(this, "$msg\n$pkg", Toast.LENGTH_LONG).show()
            }
        }.start()
    }

    // ---------- الرئيسية ----------

    /** يرجع إلى القائمة الرئيسية للتطبيق (لا إلى شاشة التابلت الرئيسية)، ويُعيد حجم الشاشة الخارجية. */
    private fun goMainMenu() {
        startActivity(
            Intent(this, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        )
        finish()
    }

    // ---------- المعاينة ----------

    private fun tryMirror() {
        val r = RemoteClient.remote ?: return
        val s = surface ?: return
        if (mirrorOn || mirrorBusy || fallback) return
        if (prefs.getBoolean("mirror_pending", false)) {
            // المحاولة السابقة لم تنتهِ بسلام (سقطت الخدمة)، لا نكررها تلقائيًا
            mirrorMsg = "المعاينة الحيّة أسقطت الخدمة سابقًا، فاستُخدمت اللقطات. «إعادة المعاينة» للمحاولة"
            startFallback()
            render()
            return
        }
        mirrorBusy = true
        mirrorMsg = "جارٍ تشغيل المعاينة الحيّة…"
        render()
        prefs.edit().putBoolean("mirror_pending", true).commit()
        val w = surfW
        val h = surfH
        val did = displayId
        Thread {
            var died = false
            val res = try {
                r.startMirror(did, s, w, h)
            } catch (t: RemoteException) {
                died = true
                "توقفت الخدمة أثناء تشغيل المعاينة"
            } catch (t: Throwable) {
                "تعذّر الاتصال بالخدمة: ${t.message}"
            }
            runOnUiThread {
                if (!died) prefs.edit().putBoolean("mirror_pending", false).apply()
                mirrorBusy = false
                if (res.isEmpty()) {
                    mirrorOn = true
                    mirrorMsg = "المعاينة الحيّة تعمل"
                } else {
                    mirrorMsg = "تعذّرت المعاينة الحيّة: $res"
                    if (resumed) startFallback()
                }
                render()
            }
        }.start()
    }

    private fun stopMirror() {
        try {
            RemoteClient.remote?.stopMirror()
        } catch (_: Throwable) {
        }
        mirrorOn = false
        stopFallback()
    }

    private fun retryMirror() {
        prefs.edit().putBoolean("mirror_pending", false).apply()
        stopMirror()
        mirrorBusy = false
        tryMirror()
    }

    private fun startFallback() {
        if (fallback) return
        fallback = true
        handler.post(fallbackLoop)
    }

    private fun stopFallback() {
        fallback = false
        handler.removeCallbacks(fallbackLoop)
        lastFrame?.release()
        lastFrame = null
    }

    // ---------- أخرى ----------

    private fun changeGain(delta: Float) {
        val now = AudioBridgeService.loadGain(this)
        AudioBridgeService.setGain(this, now + delta)
        val pct = (AudioBridgeService.gain * 100).toInt()
        Toast.makeText(this, "تضخيم الصوت: $pct%", Toast.LENGTH_SHORT).show()
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun render() {
        val parts = ArrayList<String>()
        if (displayMsg.isNotEmpty()) parts += displayMsg
        if (shizukuMsg.isNotEmpty()) parts += shizukuMsg
        if (RemoteClient.remote != null) parts += "الخدمة متصلة (لمس متعدد جاهز)"
        if (sizeMsg.isNotEmpty()) parts += sizeMsg
        if (mirrorMsg.isNotEmpty()) parts += mirrorMsg
        if (injectMsg.isNotEmpty()) parts += injectMsg
        statusView.text = parts.joinToString("\n")
    }
}

/**
 * سطح اللمس. في «تخطيط التابلت» يملأ الشاشة كلها (نسبته = نسبة الشاشة الخارجية بعد الضبط)،
 * وفي الوضع الآخر يحافظ على نسبة الشاشة الخارجية الأصلية مع أشرطة جانبية.
 */
class GameView(
    ctx: Context,
    var extW: Int,
    var extH: Int,
    private val displayId: Int
) : SurfaceView(ctx), SurfaceHolder.Callback {

    var onSurface: ((Surface, Int, Int) -> Unit)? = null
    var onGone: (() -> Unit)? = null

    var fill = true
        set(value) {
            field = value
            requestLayout()
        }

    init {
        holder.addCallback(this)
        updateBuffer()
    }

    /**
     * نثبّت حجم مخزن الصورة بنسبة الشاشة الخارجية (بحد أقصى 1920 عرضًا) كي تُنسخ كاملة،
     * ثم يمدّها SurfaceView لتملأ السطح كله بلا أشرطة سوداء.
     */
    private fun updateBuffer() {
        val bw = min(extW, 1920)
        val bh = (bw.toLong() * extH / extW).toInt()
        holder.setFixedSize(bw, bh)
    }

    fun setExt(w: Int, h: Int) {
        if (w == extW && h == extH) return
        extW = w
        extH = h
        updateBuffer()
        if (!fill) requestLayout()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val maxW = MeasureSpec.getSize(widthMeasureSpec)
        val maxH = MeasureSpec.getSize(heightMeasureSpec)
        if (fill) {
            setMeasuredDimension(maxW, maxH)
            return
        }
        val ratio = extW.toFloat() / extH.toFloat()
        var w = maxW
        var h = (w / ratio).toInt()
        if (h > maxH) {
            h = maxH
            w = (h * ratio).toInt()
        }
        setMeasuredDimension(w, h)
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        // نمنع إيماءات الرجوع من الحواف أثناء اللعب (النظام يحدّها بما يقارب 200dp)
        if (Build.VERSION.SDK_INT >= 29) systemGestureExclusionRects = listOf(Rect(0, 0, w, h))
    }

    override fun surfaceCreated(holder: SurfaceHolder) {}

    override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
        onSurface?.invoke(holder.surface, width, height)
    }

    override fun surfaceDestroyed(holder: SurfaceHolder) {
        onGone?.invoke()
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        val r = RemoteClient.remote ?: return true
        parent?.requestDisallowInterceptTouchEvent(true)
        val n = min(e.pointerCount, 16)
        val ids = IntArray(n) { e.getPointerId(it) }
        val xs = FloatArray(n) { (e.getX(it) / width).coerceIn(0f, 1f) * (extW - 1) }
        val ys = FloatArray(n) { (e.getY(it) / height).coerceIn(0f, 1f) * (extH - 1) }
        try {
            r.touch(e.action, displayId, ids, xs, ys, e.downTime)
        } catch (_: Throwable) {
        }
        return true
    }
}
