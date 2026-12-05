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
import android.graphics.Color
import android.view.SurfaceView
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import android.widget.Button
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageButton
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

    companion object {
        private const val REQ_SHIZUKU = 77

        /** صحيح أثناء ظهور واجهة اللعب (يمنع التحديث التلقائي من مقاطعة اللعبة). */
        @Volatile
        var active = false
    }

    private val handler = Handler(Looper.getMainLooper())
    private val prefs by lazy { getSharedPreferences("audiobridge", MODE_PRIVATE) }

    private lateinit var container: FrameLayout
    private lateinit var panel: LinearLayout
    private lateinit var statusView: TextView
    private lateinit var tabletButton: Button
    private lateinit var mapperButton: Button
    private lateinit var recordButton: Button
    private lateinit var playButton: Button
    private lateinit var repeatButton: Button
    private lateinit var mouseButton: Button
    private lateinit var switcherBox: LinearLayout
    private var macroPlayer: MacroPlayer? = null
    private var captured = false
    private var pollTick = 0
    private val mapper by lazy { InputMapper(this, { gameView?.hub }, { Point(extW, extH) }) }

    private lateinit var overlay: KeymapOverlay
    private lateinit var infoBar: InfoBarView
    private val gyro by lazy { GyroFeed(this) { gx, gy -> mapper.handleGyro(gx, gy) } }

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
            autoSwitchProfile()
            updateInfoBar()
            if (panel.visibility == View.VISIBLE && ++pollTick % 4 == 0) refreshSwitcher()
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

        overlay = KeymapOverlay(this, mapper)
        root.addView(overlay, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        infoBar = InfoBarView(this)
        root.addView(infoBar, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP or Gravity.START).apply {
            setMargins(dp(10), dp(8), 0, 0)
        })

        statusView = TextView(this).apply {
            setTextColor(0xFFBDC8DA.toInt())
            textSize = 12f
            setPadding(dp(10), dp(6), dp(10), dp(6))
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
            "آخر تطبيق" to { sendLastApp() },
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
            "الربط: متوقف" to { toggleMapper() },
            "إعدادات الربط" to { openMapperSettings() },
            "إخفاء اللوحة" to { panel.visibility = View.GONE }
        )
        tabletButton = row3.getChildAt(0) as Button
        mapperButton = row3.getChildAt(1) as Button
        updateTabletButton()
        updateMapperButton()

        val row4 = row(
            "تسجيل" to { toggleRecord() },
            "تشغيل" to { togglePlay() },
            "تكرار: متوقف" to { toggleRepeat() },
            "تعديل الربط" to { startActivity(Intent(this, MapperActivity::class.java)) },
            "التقاط الماوس" to { toggleCapture() }
        )
        recordButton = row4.getChildAt(0) as Button
        playButton = row4.getChildAt(1) as Button
        repeatButton = row4.getChildAt(2) as Button
        mouseButton = row4.getChildAt(4) as Button

        val row5 = row(
            "تكبير" to { zoomCycle() },
            "نقطة التكبير" to { startZoomPick() },
            "تحرير الأزرار" to { startEdit() }
        )
        zoomButton = row5.getChildAt(0) as Button

        switcherBox = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val switcher = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            addView(switcherBox)
        }

        // ألوان حسب الوظيفة: تنقّل، صوت/معاينة، شاشة، تسجيل/ربط
        styleRow(row1, Ui.BLUE)
        styleRow(row2, Ui.TEAL)
        styleRow(row3, Ui.AMBER)
        styleRow(row4, Ui.VIOLET)
        styleRow(row5, Ui.PINK)

        panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(8), dp(6), dp(8), dp(8))
            background = Ui.rounded(0xF20B1020.toInt(), dp(20).toFloat(), Ui.withAlpha(Ui.TEAL, 90), dp(1))
            addView(statusView)
            addView(row1)
            addView(row2)
            addView(row3)
            addView(row4)
            addView(row5)
            addView(switcher)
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
        val toggle = FrameLayout(this).apply {
            alpha = 0.6f
            background = Ui.rounded(0x99000000.toInt(), dp(20).toFloat())
            addView(android.widget.ImageView(context).apply { setImageDrawable(Icons.drawable(context, Ic.MENU, Color.WHITE, 20)) },
                FrameLayout.LayoutParams(dp(20), dp(20), Gravity.CENTER))
            setOnClickListener {
                panel.visibility = if (panel.visibility == View.VISIBLE) View.GONE else View.VISIBLE
                if (panel.visibility == View.VISIBLE) refreshSwitcher()
            }
        }
        root.addView(toggle, FrameLayout.LayoutParams(dp(56), dp(40), Gravity.TOP or Gravity.CENTER_HORIZONTAL))

        // طبقة اختيار نقطة التكبير (تلتقط اللمس مؤقتًا)
        zoomPicker = View(this).apply {
            visibility = View.GONE
            setBackgroundColor(0x22FFFFFF)
            setOnTouchListener { _, e ->
                if (e.action == MotionEvent.ACTION_UP) finishZoomPick(e.x, e.y)
                true
            }
        }
        root.addView(zoomPicker, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))

        // شريط وضع التعديل داخل اللعبة
        editBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = Ui.rounded(0xE6111111.toInt(), dp(28).toFloat())
            setPadding(dp(8), dp(6), dp(8), dp(6))
            visibility = View.GONE
            addView(editChip("زر", Ic.KEYBOARD) { armEdit("BTN") })
            addView(editChip("عصا", Ic.JOYSTICK) { armEdit("STICK") })
            addView(editChip("تصويب", Ic.CROSSHAIR) { armEdit("LOOK") })
            addView(editChip("حفظ", Ic.CHECK, true) { finishEdit(true) })
            addView(editChip("إلغاء", Ic.CLOSE) { finishEdit(false) })
        }
        root.addView(editBar, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply { bottomMargin = dp(14) })

        overlay.onPlace = { type, fx, fy -> placeEdit(type, fx, fy) }
        overlay.onTapItem = { b ->
            if (b.type in Mapper.PRESS_TYPES) InputCapture.ask(this, "اضغط الزر الجديد لهذا العنصر.") { b.input = it; overlay.invalidate() }
        }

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
        mapper.reload()
        updateMapperButton()
        applyMapperExtras()
        resumed = true
        active = true
        RemoteClient.onChanged = {
            mirrorOn = false
            mirrorBusy = false
            if (RemoteClient.remote != null) {
                tryMirror()
                applyTabletLayout()
                ensureNativeSize()
                refreshSwitcher()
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
        gyro.stop()
        TouchpadService.instance?.updateCrosshair(false)
        mapper.releaseAll()
        gameView?.hub?.cancelAll()
        macroPlayer?.stop()
        resumed = false
        active = false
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
        v.onFeedback = { x, y -> overlay.feedback(x, y) }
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

    // ---------- الربط: يد/كيبورد/ماوس ----------

    override fun dispatchKeyEvent(e: KeyEvent): Boolean {
        if (e.action == KeyEvent.ACTION_DOWN && e.repeatCount == 0 &&
            e.keyCode == MapperSettings.int(this, "hide_key", KeyEvent.KEYCODE_F9)
        ) {
            overlay.hidden = !overlay.hidden
            return true
        }
        if (!editing && mapper.handleKey(e)) return true
        return super.dispatchKeyEvent(e)
    }

    override fun dispatchGenericMotionEvent(e: MotionEvent): Boolean {
        if (!editing && mapper.handleMotion(e)) return true
        return super.dispatchGenericMotionEvent(e)
    }

    private fun iconFor(label: String): Ic? = when {
        label.startsWith("آخر تطبيق") -> Ic.REWIND
        label.startsWith("رجوع") -> Ic.BACK
        label.startsWith("الرئيسية") -> Ic.HOME
        label.startsWith("الأخيرة") -> Ic.LAYERS
        label.startsWith("فتح تطبيق") -> Ic.APPS
        label.startsWith("الصوت −") -> Ic.VOLUME_DOWN
        label.startsWith("الصوت +") -> Ic.VOLUME
        label.startsWith("إعادة المعاينة") -> Ic.SYNC
        label.startsWith("فتح Shizuku") -> Ic.BOLT
        label.startsWith("تخطيط") -> Ic.SCREEN
        label.startsWith("الربط") -> Ic.JOYSTICK
        label.startsWith("إعدادات الربط") -> Ic.GEAR
        label.startsWith("إخفاء") -> Ic.EYE_OFF
        label.startsWith("تسجيل") || label.startsWith("إيقاف التسجيل") -> Ic.RECORD
        label.startsWith("تشغيل") -> Ic.PLAY
        label.startsWith("تكرار") -> Ic.REPEAT
        label.startsWith("تعديل الربط") -> Ic.PENCIL
        label.startsWith("تكبير") -> Ic.SCREEN
        label.startsWith("نقطة التكبير") -> Ic.TARGET
        label.startsWith("تحرير الأزرار") -> Ic.JOYSTICK
        label.startsWith("التقاط") || label.startsWith("تحرير") -> Ic.MOUSE
        else -> null
    }

    private fun styleRow(r: LinearLayout, color: Int) {
        for (i in 0 until r.childCount) {
            val b = r.getChildAt(i) as? Button ?: continue
            Ui.styleButton(b, color, false, 12)
            b.textSize = 11.5f
            iconFor(b.text.toString())?.let {
                b.setCompoundDrawablesRelativeWithIntrinsicBounds(null, Icons.drawable(this, it, color, 20), null, null)
                b.compoundDrawablePadding = dp(2)
            }
            b.setPadding(dp(2), dp(8), dp(2), dp(8))
            (b.layoutParams as? LinearLayout.LayoutParams)?.setMargins(dp(3), dp(3), dp(3), dp(3))
        }
    }

    private var autoPkg: String? = null

    // ---------- التكبير ----------
    private lateinit var zoomPicker: View
    private lateinit var zoomButton: Button
    private var zoom = 1f
    private var zoomCx = 0.5f
    private var zoomCy = 0.5f

    private fun applyZoom() {
        val w = container.width.toFloat()
        val h = container.height.toFloat()
        if (w <= 0f || h <= 0f) return
        for (v in listOf<View>(container, overlay)) {
            v.pivotX = 0f
            v.pivotY = 0f
            v.scaleX = zoom
            v.scaleY = zoom
            v.translationX = (w / 2 - zoomCx * w * zoom).coerceIn(w - w * zoom, 0f)
            v.translationY = (h / 2 - zoomCy * h * zoom).coerceIn(h - h * zoom, 0f)
        }
        zoomButton.text = if (zoom <= 1f) "تكبير" else "تكبير ${zoom.toInt()}×"
    }

    private fun zoomCycle() {
        if (zoom <= 1f) { startZoomPick(); return }
        zoom = if (zoom < 2.5f) 3f else 1f
        applyZoom()
    }

    private fun startZoomPick() {
        panel.visibility = View.GONE
        zoomPicker.visibility = View.VISIBLE
        Toast.makeText(this, "اضغط على النقطة التي تريد التكبير عليها", Toast.LENGTH_SHORT).show()
    }

    private fun finishZoomPick(x: Float, y: Float) {
        zoomPicker.visibility = View.GONE
        val w = container.width.toFloat()
        val h = container.height.toFloat()
        // نحوّل نقطة الشاشة إلى إحداثيات المحتوى بحسب التكبير الحالي
        zoomCx = ((x - container.translationX) / (w * zoom)).coerceIn(0f, 1f)
        zoomCy = ((y - container.translationY) / (h * zoom)).coerceIn(0f, 1f)
        if (zoom <= 1f) zoom = 2f
        applyZoom()
    }

    // ---------- وضع التعديل داخل اللعبة ----------
    private lateinit var editBar: LinearLayout
    private var editing = false

    private fun editChip(label: String, ic: Ic, strong: Boolean = false, onClick: () -> Unit) = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        background = Ui.rounded(if (strong) PandaUi.ORANGE else 0xFF2A2A2A.toInt(), dp(20).toFloat())
        setPadding(dp(12), dp(8), dp(14), dp(8))
        isClickable = true
        setOnClickListener { onClick() }
        addView(android.widget.ImageView(context).apply { setImageDrawable(Icons.drawable(context, ic, if (strong) PandaUi.ON_ACCENT else Color.WHITE, 18)) },
            LinearLayout.LayoutParams(dp(18), dp(18)).apply { marginEnd = dp(6) })
        addView(TextView(context).apply { text = label; textSize = 13f; setTextColor(if (strong) PandaUi.ON_ACCENT else Color.WHITE) })
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginEnd = dp(6) }
    }

    private fun startEdit() {
        if (editing) return
        editing = true
        mapper.releaseAll()
        panel.visibility = View.GONE
        editBar.visibility = View.VISIBLE
        overlay.editing = true
        Toast.makeText(this, "اسحب الدوائر لتحريكها، المقبض لتغيير الحجم، ⊗ للحذف، ولمسة لإعادة الربط", Toast.LENGTH_LONG).show()
    }

    private fun armEdit(type: String) {
        if (type != "LOOK" && mapper.items().size >= 12) {
            Toast.makeText(this, "الحد الأقصى 12 عنصرًا", Toast.LENGTH_SHORT).show()
            return
        }
        overlay.armed = type
        Toast.makeText(this, "اضغط على المكان المطلوب", Toast.LENGTH_SHORT).show()
    }

    private fun pickSource(opts: List<Pair<String, String>>, onPick: (String) -> Unit) {
        val body = PandaUi.column(this)
        lateinit var dlg: android.app.AlertDialog
        for ((label, id) in opts) body.addView(PandaUi.chip(this, label) { dlg.dismiss(); onPick(id) },
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(6) })
        dlg = PandaUi.dialog(this, "مصدر الإدخال", body, ok = null, cancel = "إلغاء")
        dlg.show()
    }

    private fun placeEdit(type: String, fx: Float, fy: Float) {
        when (type) {
            "BTN" -> InputCapture.ask(this, "اضغط الزر المراد ربطه على اليد أو الكيبورد، أو اختر زر الماوس.") {
                mapper.items() += Mapper.Binding("BTN", fx, fy, 0.07f, it); overlay.invalidate()
            }
            "STICK" -> pickSource(listOf("عصا اليد اليسرى" to "S:LEFT", "عصا اليد اليمنى" to "S:RIGHT", "W A S D" to "S:WASD", "أسهم الاتجاهات" to "S:ARROWS")) {
                mapper.items() += Mapper.Binding("STICK", fx, fy, 0.16f, it); overlay.invalidate()
            }
            "LOOK" -> pickSource(listOf("حركة الماوس" to "M:LOOK", "العصا اليمنى لليد" to "S:RIGHT")) {
                mapper.items().removeAll { b -> b.type == "LOOK" }
                mapper.items() += Mapper.Binding("LOOK", fx, fy, 0.25f, it); overlay.invalidate()
            }
        }
    }

    private fun finishEdit(save: Boolean) {
        if (!editing) return
        editing = false
        overlay.editing = false
        editBar.visibility = View.GONE
        if (save) {
            val all = Mapper.load(this)
            val name = mapper.profileName()
            val copy = mapper.items().map { Mapper.Binding(it.type, it.fx, it.fy, it.radius, it.input, it.data) }
            val target = all.firstOrNull { it.name == name }
            if (target != null) { target.items.clear(); target.items.addAll(copy) } else all += Mapper.Profile(name, copy.toMutableList())
            Mapper.save(this, all)
            Toast.makeText(this, "حُفظ «$name»", Toast.LENGTH_SHORT).show()
        }
        mapper.reload() // يعيد التحميل من المحفوظ (يتجاهل التغييرات عند الإلغاء)
        overlay.invalidate()
    }

    /** يبدّل ملف الربط تلقائيًا إلى الملف المعيّن للعبة المفتوحة على الشاشة الخارجية (من «ألعابي»). */
    private fun autoSwitchProfile() {
        if (!MapperSettings.bool(this, "auto_profile", true)) return
        val pkg = TouchpadService.instance?.lastApp ?: ExternalLauncher.lastPkg ?: return
        if (pkg == autoPkg) return
        autoPkg = pkg
        val want = getSharedPreferences("audiobridge", MODE_PRIVATE).getString("gp_$pkg", null) ?: return
        if (want == Mapper.activeName(this) || Mapper.load(this).none { it.name == want }) return
        Mapper.setActive(this, want)
        Mapper.setEnabled(this, true)
        mapper.reload()
        updateMapperButton()
        applyMapperExtras()
        Toast.makeText(this, "ملف الربط: $want", Toast.LENGTH_SHORT).show()
    }

    private fun updateInfoBar() {
        infoBar.refresh()
    }

    /** يطبّق إعدادات الربط: الجيروسكوب، علامة التصويب، الطبقة وشريط المعلومات. */
    private fun applyMapperExtras() {
        val on = Mapper.enabled(this)
        if (on && MapperSettings.bool(this, "gyro", false)) gyro.start() else gyro.stop()
        TouchpadService.instance?.updateCrosshair(on && MapperSettings.bool(this, "cross_on", false))
        overlay.invalidate()
        updateInfoBar()
    }

    private fun openMapperSettings() {
        MapperSettingsDialog.show(this, onCalibrate = { startActivity(Intent(this, CalibrationActivity::class.java)) }) {
            applyMapperExtras()
        }
    }

    private fun updateMapperButton() {
        mapperButton.text = if (Mapper.enabled(this)) "الربط: مفعّل" else "الربط: متوقف"
    }

    private fun toggleMapper() {
        Mapper.setEnabled(this, !Mapper.enabled(this))
        mapper.reload()
        updateMapperButton()
        applyMapperExtras()
        if (Mapper.enabled(this) && Mapper.active(this).items.isEmpty()) {
            Toast.makeText(this, "لا توجد أزرار مربوطة بعد. اضغط «تعديل الربط».", Toast.LENGTH_LONG).show()
        }
    }

    private fun toggleCapture() {
        val v = gameView ?: return
        if (captured) {
            v.releasePointerCapture()
        } else {
            v.isFocusable = true
            v.isFocusableInTouchMode = true
            v.requestFocus()
            v.setOnCapturedPointerListener { _, ev -> mapper.handleCaptured(ev) }
            v.requestPointerCapture()
        }
    }

    override fun onPointerCaptureChanged(hasCapture: Boolean) {
        super.onPointerCaptureChanged(hasCapture)
        captured = hasCapture
        mouseButton.text = if (hasCapture) "تحرير الماوس" else "التقاط الماوس"
    }

    // ---------- تسجيل الحركات ----------

    private fun macro(): MacroPlayer = macroPlayer ?: MacroPlayer(displayId).also {
        it.macro = Macro.decode(prefs.getString("macro", null))
        macroPlayer = it
    }

    private fun toggleRecord() {
        val hub = gameView?.hub ?: return
        val mp = macro()
        if (mp.recording) {
            mp.stopRecording(hub)
            prefs.edit().putString("macro", mp.macro.encode()).apply()
            recordButton.text = "تسجيل"
            Toast.makeText(this, "حُفظ التسجيل (${mp.macro.events.size} حدث)", Toast.LENGTH_SHORT).show()
        } else {
            if (mp.playing) mp.stop()
            mp.startRecording(hub)
            recordButton.text = "إيقاف التسجيل"
            Toast.makeText(this, "يسجّل لمساتك الآن…", Toast.LENGTH_SHORT).show()
        }
    }

    private fun togglePlay() {
        val mp = macro()
        if (mp.playing) {
            mp.stop()
            playButton.text = "تشغيل"
            return
        }
        if (mp.macro.events.isEmpty()) {
            Toast.makeText(this, "لا يوجد تسجيل. اضغط «تسجيل» ثم نفّذ الحركات.", Toast.LENGTH_SHORT).show()
            return
        }
        playButton.text = "إيقاف"
        mp.play { runOnUiThread { playButton.text = "تشغيل" } }
    }

    private fun toggleRepeat() {
        val mp = macro()
        mp.repeat = !mp.repeat
        repeatButton.text = if (mp.repeat) "تكرار: مفعّل" else "تكرار: متوقف"
    }

    // ---------- شريط التبديل السريع ----------

    private fun refreshSwitcher() {
        val r = RemoteClient.remote ?: return
        val me = packageName
        Thread {
            val dump = try {
                r.shell("dumpsys activity recents")
            } catch (_: Throwable) {
                ""
            }
            val skip = setOf(
                me, "android", "com.miui.home", "com.android.launcher3", "com.mi.android.globallauncher",
                "moe.shizuku.privileged.api"
            )
            val pkgs = LinkedHashSet<String>()
            for (m in Regex("A=\\d+:([A-Za-z][A-Za-z0-9_]*(?:\\.[A-Za-z0-9_]+)+)").findAll(dump)) {
                val p = m.groupValues[1]
                if (p in skip || p.startsWith("com.android.systemui") || p.contains("inputmethod")) continue
                if (packageManager.getLaunchIntentForPackage(p) == null) continue
                pkgs += p
                if (pkgs.size >= 8) break
            }
            runOnUiThread {
                switcherBox.removeAllViews()
                for (p in pkgs) {
                    val ic = AppPicker.icon(this, p) ?: continue
                    switcherBox.addView(
                        ImageButton(this).apply {
                            setImageDrawable(ic)
                            background = null
                            setPadding(dp(8), dp(4), dp(8), dp(4))
                            setOnClickListener {
                                ExternalLauncher.launch(this@GameActivity, packageManager.getLaunchIntentForPackage(p))
                                handler.postDelayed({ refreshSwitcher() }, 1500)
                            }
                        },
                        LinearLayout.LayoutParams(dp(56), dp(48))
                    )
                }
            }
        }.start()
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

    /** مركز اللمس الموحّد: أصابعك + نقاط الربط الافتراضية. */
    val hub = TouchHub(displayId)

    var onFeedback: ((Float, Float) -> Unit)? = null

    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (RemoteClient.remote == null) return true
        parent?.requestDisallowInterceptTouchEvent(true)
        fun px(i: Int) = (e.getX(i) / width).coerceIn(0f, 1f) * (extW - 1)
        fun py(i: Int) = (e.getY(i) / height).coerceIn(0f, 1f) * (extH - 1)
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                onFeedback?.invoke(e.getX(0), e.getY(0))
                hub.down(e.getPointerId(0), px(0), py(0))
            }
            MotionEvent.ACTION_POINTER_DOWN -> {
                val i = e.actionIndex
                onFeedback?.invoke(e.getX(i), e.getY(i))
                hub.down(e.getPointerId(i), px(i), py(i))
            }
            MotionEvent.ACTION_MOVE -> {
                for (i in 0 until min(e.pointerCount, 16)) hub.set(e.getPointerId(i), px(i), py(i))
                hub.flushMove()
            }
            MotionEvent.ACTION_POINTER_UP, MotionEvent.ACTION_UP -> {
                val i = e.actionIndex
                hub.set(e.getPointerId(i), px(i), py(i))
                hub.up(e.getPointerId(i))
            }
            MotionEvent.ACTION_CANCEL -> hub.cancelAll()
        }
        return true
    }
}
