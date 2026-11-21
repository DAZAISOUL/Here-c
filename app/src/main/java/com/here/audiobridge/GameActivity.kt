package com.here.audiobridge

import android.app.Activity
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Point
import android.graphics.Rect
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
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import rikka.shizuku.Shizuku
import kotlin.math.min

/**
 * وضع الألعاب: لوحة بنسبة الشاشة الخارجية. اللمس عليها (حتى 16 إصبعًا) يُحقن مباشرة
 * على الشاشة الخارجية عبر Shizuku، فتعمل الإيماءات (تقريب/تكبير/عصا ألعاب) كالمعتاد.
 */
class GameActivity : Activity() {

    private companion object {
        const val REQ_SHIZUKU = 77
    }

    private val handler = Handler(Looper.getMainLooper())
    private lateinit var container: FrameLayout
    private lateinit var statusView: TextView

    private var gameView: GameView? = null
    private var displayId = -1
    private var extW = 0
    private var extH = 0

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

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(0xFF202124.toInt())
        }
        container = FrameLayout(this)
        root.addView(container, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))

        statusView = TextView(this).apply {
            setTextColor(0xFFBDC1C6.toInt())
            textSize = 12f
            setPadding(16, 6, 16, 6)
        }
        root.addView(statusView)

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

        root.addView(
            row(
                "رجوع" to { key(KeyEvent.KEYCODE_BACK) },
                "الرئيسية" to { key(KeyEvent.KEYCODE_HOME) },
                "الأخيرة" to { key(KeyEvent.KEYCODE_APP_SWITCH) },
                "فتح تطبيق" to {
                    ExternalLauncher.showPicker(this) { msg ->
                        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
                    }
                }
            )
        )
        root.addView(
            row(
                "الصوت −" to { changeGain(-0.5f) },
                "الصوت +" to { changeGain(+0.5f) },
                "إعادة المعاينة" to { retryMirror() },
                "فتح Shizuku" to {
                    packageManager.getLaunchIntentForPackage("moe.shizuku.privileged.api")
                        ?.let { startActivity(it) }
                        ?: Toast.makeText(this, "Shizuku غير مثبّت", Toast.LENGTH_LONG).show()
                }
            )
        )
        setContentView(root)

        Shizuku.addBinderReceivedListenerSticky(binderListener)
        Shizuku.addRequestPermissionResultListener(permListener)
    }

    override fun onResume() {
        super.onResume()
        resumed = true
        RemoteClient.onChanged = {
            mirrorOn = false
            mirrorBusy = false
            if (RemoteClient.remote != null) {
                tryMirror()
            } else {
                mirrorMsg = "انقطع الاتصال بالخدمة"
                handler.postDelayed({ if (resumed) refreshShizuku() }, 1000)
            }
            render()
        }
        ensureView()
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
        if (gameView != null && ext.displayId == displayId && p.x == extW && p.y == extH) return

        removeView()
        displayId = ext.displayId
        extW = p.x
        extH = p.y
        val v = GameView(this, extW, extH, displayId)
        v.onSurface = { s, w, h ->
            val same = surface === s && surfW == w && surfH == h
            surface = s
            surfW = w
            surfH = h
            if (!(same && (mirrorOn || mirrorBusy))) {
                mirrorOn = false
                tryMirror()
            }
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

    // ---------- المعاينة ----------

    private fun tryMirror() {
        val r = RemoteClient.remote ?: return
        val s = surface ?: return
        if (mirrorOn || mirrorBusy || fallback) return
        val prefs = getSharedPreferences("audiobridge", MODE_PRIVATE)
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
        getSharedPreferences("audiobridge", MODE_PRIVATE)
            .edit().putBoolean("mirror_pending", false).apply()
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

    private fun render() {
        val parts = ArrayList<String>()
        if (displayMsg.isNotEmpty()) parts += displayMsg
        if (shizukuMsg.isNotEmpty()) parts += shizukuMsg
        if (RemoteClient.remote != null) parts += "الخدمة متصلة (لمس متعدد جاهز)"
        if (mirrorMsg.isNotEmpty()) parts += mirrorMsg
        if (injectMsg.isNotEmpty()) parts += injectMsg
        statusView.text = parts.joinToString("\n")
    }
}

/** سطح بنسبة الشاشة الخارجية. يعرض نسخة منها ويحقن اللمس المتعدد فيها. */
class GameView(
    ctx: Context,
    private val extW: Int,
    private val extH: Int,
    private val displayId: Int
) : SurfaceView(ctx), SurfaceHolder.Callback {

    var onSurface: ((Surface, Int, Int) -> Unit)? = null
    var onGone: (() -> Unit)? = null

    init {
        holder.addCallback(this)
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val maxW = MeasureSpec.getSize(widthMeasureSpec)
        val maxH = MeasureSpec.getSize(heightMeasureSpec)
        val ratio = extW.toFloat() / extH.toFloat()
        var w = maxW
        var h = (w / ratio).toInt()
        if (h > maxH) {
            h = maxH
            w = (h * ratio).toInt()
        }
        setMeasuredDimension(w, h)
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
