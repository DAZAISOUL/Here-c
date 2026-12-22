package com.here.audiobridge

import android.content.Context
import android.content.ContextWrapper
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.os.Build
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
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

    // آخر أسطر سجل النظام المتعلقة بالصوت، لتشخيص رفض إنشاء المصدر.
    private fun audioLog(): String = try {
        val p = Runtime.getRuntime().exec(arrayOf("logcat", "-d", "-t", "400", "-s",
            "AudioTrack:E", "AudioFlinger:E", "AudioPolicyIntefaceImpl:E", "AudioPolicyManager:E", "AudioPolicyService:E", "AudioPolicy:E", "AudioSystem:E"))
        val out = p.inputStream.bufferedReader().readText()
        p.waitFor()
        out.lines().filter { it.isNotBlank() && !it.startsWith("---") }.takeLast(6)
            .joinToString(" | ") { it.substringAfter(": ").take(160) }.ifEmpty { "(فارغ)" }
    } catch (e: Throwable) { "تعذّر: ${e.message}" }

    private fun attrInfo(): String = try {
        val a = android.content.AttributionSource::class.java.getMethod("myAttributionSource").invoke(null)
        val atc = Class.forName("android.app.ActivityThread")
        val op = atc.getMethod("currentOpPackageName").invoke(null)
        "$a op=$op"
    } catch (e: Throwable) { "؟${root(e)}" }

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


    // ---------------- المايك الافتراضي ----------------
    // يسجّل سياسة صوت (AudioPolicy) بصلاحية MODIFY_AUDIO_ROUTING التي يملكها shell،
    // فيصير أي تطبيق يسجّل من المايك يسمع ما نكتبه في AudioTrack المصدر بدل المايك الحقيقي.

    private val micRate = 48000
    private val micFrame = 960 // 20 مللي ثانية، أحادي
    @Volatile private var micOn = false
    private var micPolicy: Any? = null
    private var micTrack: AudioTrack? = null
    private var micRec: AudioRecord? = null
    private var micThread: Thread? = null
    private var micLooper: android.os.HandlerThread? = null
    @Volatile private var micFileGain = 1f
    @Volatile private var micRealGain = 1f
    @Volatile private var micNote = ""
    @Volatile private var micFeeding = false
    @Volatile private var micGen = 0
    private var micFeedIn: java.io.InputStream? = null
    private val micFx = VoiceFx()
    private val micQueue = java.util.concurrent.ArrayBlockingQueue<ShortArray>(60)

    @Synchronized
    override fun micOpen(passthrough: Boolean): String {
        // AudioPolicy.policyReadyToUse يفحص checkCallingOrSelfPermission؛ أثناء نداء Binder من التطبيق
        // تكون هوية المتصل هي التطبيق (بلا MODIFY_AUDIO_ROUTING)، فنعمل بهوية الشل نفسه.
        val tok = android.os.Binder.clearCallingIdentity()
        try { return micOpenInner(passthrough) } finally { android.os.Binder.restoreCallingIdentity(tok) }
    }

    private fun micOpenInner(passthrough: Boolean): String {
        if (micOn) return ""
        try { Runtime.getRuntime().exec(arrayOf("logcat", "-c")).waitFor() } catch (_: Throwable) {}
        micNote = ""
        return try {
            val ctx = shellCtx()
            val lt = android.os.HandlerThread("here-micpolicy").also { it.start() }
            micLooper = lt
            var excluded = true
            var mix: Any
            var policy: Any
            var reg: Int
            val am = ctx.getSystemService(AudioManager::class.java)
            val policyCls = Class.forName("android.media.audiopolicy.AudioPolicy")
            val mixCls = Class.forName("android.media.audiopolicy.AudioMix")
            fun attempt(exclude: Boolean): Triple<Any, Any, Int> {
                val m = buildMix(exclude)
                val pb = Class.forName("android.media.audiopolicy.AudioPolicy\$Builder")
                val b = pb.getConstructor(Context::class.java).newInstance(ctx)
                pb.getMethod("addMix", mixCls).invoke(b, m)
                pb.getMethod("setLooper", Looper::class.java).invoke(b, lt.looper)
                val pol = pb.getMethod("build").invoke(b)!!
                val r = AudioManager::class.java.getMethod("registerAudioPolicy", policyCls).invoke(am, pol) as Int
                return Triple(m, pol, r)
            }
            try {
                val t = attempt(true); mix = t.first; policy = t.second; reg = t.third
            } catch (e: Throwable) {
                excluded = false
                micNote = "بدون استثناء uid: ${root(e)}. "
                val t = attempt(false); mix = t.first; policy = t.second; reg = t.third
            }
            if (reg != 0) throw IllegalStateException("registerAudioPolicy=$reg")
            micPolicy = policy
            var track = try {
                policyCls.getMethod("createAudioTrackSource", mixCls).invoke(policy, mix) as AudioTrack?
            } catch (e: Throwable) { null }
            if (track != null && track.state != AudioTrack.STATE_INITIALIZED) {
                try { track.release() } catch (_: Throwable) {}
                track = null
            }
            if (track == null) {
                // الدالة الجاهزة رفضت (غالبًا فحص الصلاحية داخل AudioPolicy)، فننشئ المصدر يدويًا كما تفعل هي.
                val why = try {
                    val m = policyCls.getDeclaredMethod("policyReadyToUse").apply { isAccessible = true }
                    "policyReadyToUse=${m.invoke(policy)}"
                } catch (e: Throwable) { "policyReadyToUse؟" }
                try {
                    val reg = mixCls.getMethod("getRegistration").invoke(mix) as String
                    val ab = AudioAttributes.Builder()
                    ab.setUsage(15) // USAGE_VIRTUAL_SOURCE
                    val addTag = AudioAttributes.Builder::class.java.getMethod("addTag", String::class.java)
                    addTag.invoke(ab, "addr=$reg")
                    addTag.invoke(ab, "fixedVolume")
                    val fmt = AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(micRate).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build()
                    val min = AudioTrack.getMinBufferSize(micRate, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT)
                    track = AudioTrack(
                        ab.build(), fmt, maxOf(min, micFrame * 2 * 8), AudioTrack.MODE_STREAM,
                        AudioManager.AUDIO_SESSION_ID_GENERATE
                    )
                    if (track.state != AudioTrack.STATE_INITIALIZED) {
                        throw IllegalStateException("AudioTrack لم يهيَّأ ($why) b=${BuildConfig.BUILD_NUMBER} attr=${attrInfo()} log: ${audioLog()}")
                    }
                } catch (e: Throwable) {
                    throw IllegalStateException("إنشاء مصدر الصوت فشل ($why): ${root(e)}")
                }
            }
            track!!
            track.play()
            micTrack = track

            micRec = null
            if (passthrough) {
                if (!excluded) {
                    micNote += "المايك الحقيقي معطّل (لا استثناء للـ uid)."
                } else try {
                    val fmt = AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(micRate).setChannelMask(AudioFormat.CHANNEL_IN_MONO).build()
                    val ab = AudioRecord.Builder().setAudioSource(MediaRecorder.AudioSource.MIC)
                        .setAudioFormat(fmt).setBufferSizeInBytes(micFrame * 2 * 6)
                    if (Build.VERSION.SDK_INT >= 31) ab.setContext(ctx)
                    val rec = ab.build()
                    if (rec.state != AudioRecord.STATE_INITIALIZED) throw IllegalStateException("AudioRecord لم يهيَّأ")
                    rec.startRecording()
                    micRec = rec
                } catch (t: Throwable) {
                    micNote += "المايك الحقيقي غير متاح: ${root(t)}"
                }
            }
            micQueue.clear()
            micOn = true
            micThread = Thread({ micLoop() }, "here-micfeed").also { it.start() }
            ""
        } catch (t: Throwable) {
            val e = "المايك الافتراضي: ${root(t)}"
            micNote = e
            micTeardown()
            e
        }
    }

    /** يبني AudioMix من نوع «مسجّلين» يطابق كل أوضاع المايك، مع استثناء uid هذه الخدمة اختياريًا. */
    private fun buildMix(excludeSelf: Boolean): Any {
        val intT = Int::class.javaPrimitiveType!!
        val rcls = Class.forName("android.media.audiopolicy.AudioMixingRule")
        val rb = Class.forName("android.media.audiopolicy.AudioMixingRule\$Builder")
        val builder = rb.getConstructor().newInstance()
        val add = rb.getMethod("addRule", AudioAttributes::class.java, intT)
        val matchPreset = rcls.getField("RULE_MATCH_ATTRIBUTE_CAPTURE_PRESET").getInt(null)
        val setPreset = try {
            AudioAttributes.Builder::class.java.getMethod("setInternalCapturePreset", intT)
        } catch (_: Throwable) {
            AudioAttributes.Builder::class.java.getMethod("setCapturePreset", intT)
        }
        // MIC, CAMCORDER, VOICE_RECOGNITION, VOICE_COMMUNICATION, UNPROCESSED, VOICE_PERFORMANCE
        for (pr in intArrayOf(1, 5, 6, 7, 9, 10)) {
            try {
                val ab = AudioAttributes.Builder()
                setPreset.invoke(ab, pr)
                add.invoke(builder, ab.build(), matchPreset)
            } catch (_: Throwable) {
                // بعض الأوضاع غير موجودة في كل إصدار
            }
        }
        if (excludeSelf) {
            val matchUid = rcls.getField("RULE_MATCH_UID").getInt(null)
            rb.getMethod("excludeMixRule", intT, Any::class.java).invoke(builder, matchUid, Process.myUid())
        }
        val rule = rb.getMethod("build").invoke(builder)
        val fmt = AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT)
            .setSampleRate(micRate).setChannelMask(AudioFormat.CHANNEL_IN_MONO).build()
        val mb = Class.forName("android.media.audiopolicy.AudioMix\$Builder")
        val b = mb.getConstructor(rcls).newInstance(rule)
        mb.getMethod("setFormat", AudioFormat::class.java).invoke(b, fmt)
        mb.getMethod("setRouteFlags", intT).invoke(b, 2) // ROUTE_FLAG_LOOP_BACK
        return mb.getMethod("build").invoke(b)!!
    }

    private fun micLoop() {
        val tr = micTrack ?: return
        val out = ShortArray(micFrame)
        val mic = ShortArray(micFrame)
        while (micOn) {
            val f = micQueue.poll()
            val rec = micRec
            var gotMic = false
            if (rec != null) {
                var n = 0
                while (n < micFrame && micOn) {
                    val r = rec.read(mic, n, micFrame - n)
                    if (r <= 0) break
                    n += r
                }
                gotMic = n == micFrame
                if (gotMic) micFx.process(mic)
            }
            val fg = micFileGain
            val mg = micRealGain
            for (i in 0 until micFrame) {
                var v = 0f
                if (f != null) v += f[i] * fg
                if (gotMic) v += mic[i] * mg
                out[i] = v.coerceIn(-32768f, 32767f).toInt().toShort()
            }
            val w = try { tr.write(out, 0, micFrame) } catch (_: Throwable) { -1 }
            if (w < 0) try { Thread.sleep(20) } catch (_: InterruptedException) { }
        }
    }

    @Synchronized
    override fun micFeed(pcm: ParcelFileDescriptor): String {
        if (!micOn) {
            try { pcm.close() } catch (_: Throwable) { }
            return "المايك الافتراضي غير مفعّل"
        }
        micCancelInternal()
        val gen = ++micGen
        val ins = ParcelFileDescriptor.AutoCloseInputStream(pcm)
        micFeedIn = ins
        micFeeding = true
        Thread({
            try {
                val bytes = ByteArray(micFrame * 2)
                var eof = false
                while (!eof && gen == micGen && micOn) {
                    var n = 0
                    while (n < bytes.size) {
                        val r = ins.read(bytes, n, bytes.size - n)
                        if (r < 0) { eof = true; break }
                        n += r
                    }
                    if (n == 0) break
                    if (n < bytes.size) java.util.Arrays.fill(bytes, n, bytes.size, 0)
                    val fr = ShortArray(micFrame)
                    java.nio.ByteBuffer.wrap(bytes).order(java.nio.ByteOrder.LITTLE_ENDIAN).asShortBuffer().get(fr)
                    while (gen == micGen && micOn && !micQueue.offer(fr, 100, TimeUnit.MILLISECONDS)) { }
                }
            } catch (_: Throwable) {
            } finally {
                try { ins.close() } catch (_: Throwable) { }
                if (gen == micGen) micFeeding = false
            }
        }, "here-micread").start()
        return ""
    }

    private fun micCancelInternal() {
        micGen++
        try { micFeedIn?.close() } catch (_: Throwable) { }
        micFeedIn = null
        micQueue.clear()
        micFeeding = false
    }

    override fun micCancel() = micCancelInternal()

    override fun micFx(mask: Int, semitones: Float) = micFx.set(mask, semitones)

    override fun micGain(file: Float, mic: Float) {
        micFileGain = file.coerceIn(0f, 4f)
        micRealGain = mic.coerceIn(0f, 4f)
    }

    override fun micStatus(): String {
        var rec = -1
        try {
            val am = shellCtx().getSystemService(AudioManager::class.java)
            rec = am.activeRecordingConfigurations.size
        } catch (_: Throwable) { }
        return "open=$micOn;feeding=$micFeeding;realmic=${micRec != null};recorders=$rec;note=$micNote"
    }

    @Synchronized
    override fun micClose() {
        micTeardown()
    }

    private fun micTeardown() {
        micOn = false
        micCancelInternal()
        try { micThread?.join(500) } catch (_: Throwable) { }
        micThread = null
        try { micRec?.stop() } catch (_: Throwable) { }
        try { micRec?.release() } catch (_: Throwable) { }
        micRec = null
        try { micTrack?.stop() } catch (_: Throwable) { }
        try { micTrack?.release() } catch (_: Throwable) { }
        micTrack = null
        val pol = micPolicy
        if (pol != null) {
            try {
                val am = shellCtx().getSystemService(AudioManager::class.java)
                val policyCls = Class.forName("android.media.audiopolicy.AudioPolicy")
                try {
                    AudioManager::class.java.getMethod("unregisterAudioPolicy", policyCls).invoke(am, pol)
                } catch (_: NoSuchMethodException) {
                    AudioManager::class.java.getMethod("unregisterAudioPolicyAsync", policyCls).invoke(am, pol)
                }
            } catch (_: Throwable) { }
        }
        micPolicy = null
        try { micLooper?.quitSafely() } catch (_: Throwable) { }
        micLooper = null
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
        micClose()
        stopMirror()
        System.exit(0)
    }

    private class ShellContext(base: Context) : ContextWrapper(base) {
        override fun getPackageName(): String = "com.android.shell"

        override fun getOpPackageName(): String = "com.android.shell"

        override fun getApplicationContext(): Context = this

        override fun getAttributionSource(): android.content.AttributionSource =
            android.content.AttributionSource.Builder(2000).setPackageName("com.android.shell").build()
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
        val sc = ShellContext(sys)
        // خدمة الصوت تتحقق من (uid, package) لمن ينشئ AudioTrack؛ بلا تطبيق مرتبط يكون الاسم فارغًا
        // فيُرفض بـ EX_SECURITY. نملأ بيانات تطبيق وهمي باسم com.android.shell كما يفعل scrcpy.
        try {
            val f = atc.getDeclaredField("mBoundApplication").apply { isAccessible = true }
            val bd = Class.forName("android.app.ActivityThread\$AppBindData")
            val cur = f.get(at)
            val afield = bd.getDeclaredField("appInfo").apply { isAccessible = true }
            val data = cur ?: bd.getDeclaredConstructor().apply { isAccessible = true }.newInstance()
            // Shizuku يربط الخدمة باسم حزمة تطبيقنا مع uid=2000 فيرفضها AudioFlinger؛ نفرض اسم shell دائمًا.
            val old = afield.get(data) as? android.content.pm.ApplicationInfo
            val ai = if (old != null) android.content.pm.ApplicationInfo(old) else android.content.pm.ApplicationInfo()
            ai.packageName = "com.android.shell"
            afield.set(data, ai)
            if (cur == null) f.set(at, data)
            val fi = atc.getDeclaredField("mInitialApplication").apply { isAccessible = true }
            val app = android.app.Application()
            ContextWrapper::class.java.getDeclaredMethod("attachBaseContext", Context::class.java)
                .apply { isAccessible = true }.invoke(app, sc)
            fi.set(at, app)
        } catch (e: Throwable) {
            micNote += "تعذّر تجهيز هوية shell: ${root(e)}. "
        }
        return sc.also { shellContext = it }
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
