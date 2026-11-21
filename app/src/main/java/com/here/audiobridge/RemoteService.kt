package com.here.audiobridge

import android.content.Context
import android.content.ContextWrapper
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.Process
import android.os.SystemClock
import android.view.InputDevice
import android.view.InputEvent
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.Surface
import java.lang.reflect.Method
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * تعمل هذه الفئة داخل عملية منفصلة بصلاحيات shell (يشغّلها Shizuku).
 * 1) تحقن أحداث لمس متعددة الأصابع على الشاشة الخارجية (كما يفعل scrcpy).
 * 2) تحاول نسخ الشاشة الخارجية إلى Surface داخل التطبيق.
 */
class RemoteService : IRemote.Stub() {

    private val intType: Class<*> = Int::class.javaPrimitiveType!!

    @Volatile
    private var error = ""

    private var iim: Any? = null
    private var inject: Method? = null
    private var setDisplayId: Method? = null

    private val props = Array(16) { MotionEvent.PointerProperties() }
    private val coords = Array(16) { MotionEvent.PointerCoords() }

    private var vd: VirtualDisplay? = null
    private var mirrorSurface: Surface? = null
    private var shellContext: Context? = null
    private val worker = HandlerThread("here-mirror").also { it.start() }
    private val workerHandler = Handler(worker.looper)

    private fun root(t: Throwable): String {
        var c: Throwable = t
        while (true) {
            val n = c.cause ?: break
            if (n === c) break
            c = n
        }
        return "${c.javaClass.simpleName}: ${c.message}"
    }

    // ---------------- حقن الإدخال ----------------

    @Synchronized
    private fun ensureInput(): Boolean {
        if (inject != null) return true
        return try {
            val sm = Class.forName("android.os.ServiceManager")
            val binder = sm.getMethod("getService", String::class.java).invoke(null, "input") as IBinder
            val stub = Class.forName("android.hardware.input.IInputManager\$Stub")
            iim = stub.getMethod("asInterface", IBinder::class.java).invoke(null, binder)
            val iface = Class.forName("android.hardware.input.IInputManager")
            inject = iface.getMethod("injectInputEvent", InputEvent::class.java, intType)
            setDisplayId = InputEvent::class.java.getMethod("setDisplayId", intType)
            true
        } catch (t: Throwable) {
            error = "تهيئة الإدخال: ${root(t)}"
            false
        }
    }

    private fun send(ev: InputEvent, displayId: Int) {
        setDisplayId!!.invoke(ev, displayId)
        inject!!.invoke(iim, ev, 0) // 0 = غير متزامن
    }

    @Synchronized
    override fun touch(
        action: Int, displayId: Int, ids: IntArray, xs: FloatArray, ys: FloatArray, downTime: Long
    ) {
        try {
            if (!ensureInput()) return
            val n = minOf(ids.size, xs.size, ys.size, 16)
            if (n == 0) return
            for (i in 0 until n) {
                props[i].clear()
                props[i].id = ids[i]
                props[i].toolType = MotionEvent.TOOL_TYPE_FINGER
                coords[i].clear()
                coords[i].x = xs[i]
                coords[i].y = ys[i]
                coords[i].pressure = 1f
                coords[i].size = 1f
            }
            val ev = MotionEvent.obtain(
                downTime, SystemClock.uptimeMillis(), action, n, props, coords,
                0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_TOUCHSCREEN, 0
            )
            try {
                send(ev, displayId)
            } finally {
                ev.recycle()
            }
        } catch (t: Throwable) {
            error = "حقن اللمس: ${root(t)}"
        }
    }

    @Synchronized
    override fun key(keyCode: Int, displayId: Int) {
        try {
            if (!ensureInput()) return
            val now = SystemClock.uptimeMillis()
            for (action in intArrayOf(KeyEvent.ACTION_DOWN, KeyEvent.ACTION_UP)) {
                send(KeyEvent(now, now, action, keyCode, 0), displayId)
            }
        } catch (t: Throwable) {
            error = "حقن الزر: ${root(t)}"
        }
    }

    override fun shell(cmd: String): String {
        return try {
            val p = ProcessBuilder("sh", "-c", cmd).redirectErrorStream(true).start()
            val out = p.inputStream.bufferedReader().readText()
            p.waitFor(5, TimeUnit.SECONDS)
            out.trim()
        } catch (t: Throwable) {
            "خطأ: ${root(t)}"
        }
    }

    override fun lastError(): String = error

    override fun info(): String =
        "Android ${Build.VERSION.SDK_INT} (${Build.MANUFACTURER} ${Build.MODEL}) uid=${Process.myUid()}"

    // ---------------- نسخ الشاشة ----------------

    override fun startMirror(displayId: Int, surface: Surface, width: Int, height: Int): String {
        stopMirror()
        val result = arrayOfNulls<String>(1)
        val latch = CountDownLatch(1)
        workerHandler.post {
            try {
                vd = createMirror(displayId, surface, width, height)
                mirrorSurface = surface
                result[0] = ""
            } catch (t: Throwable) {
                result[0] = root(t)
            } finally {
                latch.countDown()
            }
        }
        if (!latch.await(6, TimeUnit.SECONDS)) return "انتهت مهلة إنشاء النسخ"
        return result[0] ?: "خطأ غير معروف"
    }

    override fun stopMirror() {
        try {
            vd?.release()
        } catch (_: Throwable) {
        }
        vd = null
        mirrorSurface = null
    }

    override fun destroy() {
        stopMirror()
        System.exit(0)
    }

    private class ShellContext(base: Context) : ContextWrapper(base) {
        override fun getPackageName(): String = "com.android.shell"

        override fun getOpPackageName(): String = "com.android.shell"

        override fun getApplicationContext(): Context = this
    }

    private fun shellCtx(): Context {
        shellContext?.let { return it }
        val atc = Class.forName("android.app.ActivityThread")
        var at: Any? = atc.getMethod("currentActivityThread").invoke(null)
        if (at == null) {
            val ctor = atc.getDeclaredConstructor()
            ctor.isAccessible = true
            at = ctor.newInstance()
            atc.getDeclaredField("sCurrentActivityThread").apply { isAccessible = true }.set(null, at)
            atc.getDeclaredField("mSystemThread").apply { isAccessible = true }.setBoolean(at, true)
        }
        val sys = atc.getDeclaredMethod("getSystemContext").invoke(at) as Context
        return ShellContext(sys).also { shellContext = it }
    }

    private fun createMirror(displayId: Int, surface: Surface, w: Int, h: Int): VirtualDisplay {
        val errs = ArrayList<String>()
        val dm: DisplayManager? = try {
            DisplayManager::class.java.getDeclaredConstructor(Context::class.java)
                .apply { isAccessible = true }
                .newInstance(shellCtx()) as DisplayManager
        } catch (t: Throwable) {
            errs += "سياق: ${root(t)}"
            null
        }

        if (dm != null) {
            // المحاولة أ: createVirtualDisplay(name, w, h, displayIdToMirror, surface)
            try {
                val m = DisplayManager::class.java.getMethod(
                    "createVirtualDisplay", String::class.java, intType, intType, intType, Surface::class.java
                )
                return m.invoke(dm, "here-mirror", w, h, displayId, surface) as VirtualDisplay
            } catch (t: Throwable) {
                errs += "أ: ${root(t)}"
            }

            // المحاولة ب: VirtualDisplayConfig
            try {
                val cfgCls = Class.forName("android.hardware.display.VirtualDisplayConfig")
                val bCls = Class.forName("android.hardware.display.VirtualDisplayConfig\$Builder")
                val b = bCls.getConstructor(String::class.java, intType, intType, intType)
                    .newInstance("here-mirror", w, h, 160)
                bCls.getMethod("setDisplayIdToMirror", intType).invoke(b, displayId)
                bCls.getMethod("setSurface", Surface::class.java).invoke(b, surface)
                bCls.getMethod("setFlags", intType).invoke(b, 19) // PUBLIC | PRESENTATION | AUTO_MIRROR
                val cfg = bCls.getMethod("build").invoke(b)
                for (m in DisplayManager::class.java.declaredMethods) {
                    if (m.name != "createVirtualDisplay") continue
                    val p = m.parameterTypes
                    if (p.size >= 2 && p[1] == cfgCls) {
                        m.isAccessible = true
                        val args = arrayOfNulls<Any>(p.size)
                        args[1] = cfg
                        return m.invoke(dm, *args) as VirtualDisplay
                    }
                }
                errs += "ب: لا توجد دالة مناسبة"
            } catch (t: Throwable) {
                errs += "ب: ${root(t)}"
            }
        }
        throw IllegalStateException(errs.joinToString(" | "))
    }
}
