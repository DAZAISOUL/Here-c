package com.here.audiobridge

import android.os.SystemClock
import android.view.MotionEvent

/**
 * مركز موحّد لنقاط اللمس على الشاشة الخارجية: أصابعك الحقيقية (معرّفات 0..15)
 * ونقاط اللمس الافتراضية القادمة من ربط اليد/الكيبورد/الماوس (معرّفات 20..31)
 * تُرسل معًا كحدث متعدد الأصابع واحد، فلا تتعارض.
 */
class TouchHub(private val displayId: Int) {

    companion object {
        const val VIRTUAL_BASE = 20
    }

    private val ids = ArrayList<Int>()
    private val xs = ArrayList<Float>()
    private val ys = ArrayList<Float>()
    private var downTime = 0L

    /** للتسجيل: (action, ids, xs, ys, downTime). */
    @Volatile
    var recorder: ((Int, IntArray, FloatArray, FloatArray, Long) -> Unit)? = null

    @Synchronized
    fun isDown(id: Int) = ids.contains(id)

    @Synchronized
    fun down(id: Int, x: Float, y: Float) {
        if (ids.contains(id)) {
            set(id, x, y)
            flushMove()
            return
        }
        if (ids.size >= 16) return
        val first = ids.isEmpty()
        if (first) downTime = SystemClock.uptimeMillis()
        ids.add(id); xs.add(x); ys.add(y)
        send(
            if (first) MotionEvent.ACTION_DOWN
            else MotionEvent.ACTION_POINTER_DOWN or ((ids.size - 1) shl MotionEvent.ACTION_POINTER_INDEX_SHIFT)
        )
    }

    /** يحدّث موضع نقطة دون إرسال (لتجميع عدة نقاط في حدث MOVE واحد). */
    @Synchronized
    fun set(id: Int, x: Float, y: Float) {
        val i = ids.indexOf(id)
        if (i >= 0) {
            xs[i] = x
            ys[i] = y
        }
    }

    @Synchronized
    fun flushMove() {
        if (ids.isNotEmpty()) send(MotionEvent.ACTION_MOVE)
    }

    @Synchronized
    fun move(id: Int, x: Float, y: Float) {
        if (!ids.contains(id)) return
        set(id, x, y)
        flushMove()
    }

    @Synchronized
    fun up(id: Int) {
        val i = ids.indexOf(id)
        if (i < 0) return
        send(
            if (ids.size == 1) MotionEvent.ACTION_UP
            else MotionEvent.ACTION_POINTER_UP or (i shl MotionEvent.ACTION_POINTER_INDEX_SHIFT)
        )
        ids.removeAt(i); xs.removeAt(i); ys.removeAt(i)
    }

    @Synchronized
    fun cancelAll() {
        if (ids.isEmpty()) return
        send(MotionEvent.ACTION_CANCEL)
        ids.clear(); xs.clear(); ys.clear()
    }

    private fun send(action: Int) {
        val r = RemoteClient.remote ?: return
        val a = ids.toIntArray()
        val x = xs.toFloatArray()
        val y = ys.toFloatArray()
        try {
            r.touch(action, displayId, a, x, y, downTime)
        } catch (_: Throwable) {
        }
        recorder?.invoke(action, a, x, y, downTime)
    }
}

/** تسجيل حركات لمس وإعادتها (مثل جمع الموارد المتكرر). */
class Macro {
    class Ev(val t: Long, val action: Int, val ids: IntArray, val xs: FloatArray, val ys: FloatArray, val dt: Long)

    val events = ArrayList<Ev>()

    fun encode(): String = events.joinToString("\n") { e ->
        "${e.t};${e.action};${e.dt};" + e.ids.indices.joinToString(",") { "${e.ids[it]}:${e.xs[it]}:${e.ys[it]}" }
    }

    companion object {
        fun decode(s: String?): Macro {
            val m = Macro()
            if (s.isNullOrBlank()) return m
            try {
                for (line in s.split("\n")) {
                    val p = line.split(";")
                    if (p.size < 4) continue
                    val pts = p[3].split(",").filter { it.isNotEmpty() }.map { it.split(":") }
                    m.events += Ev(
                        p[0].toLong(), p[1].toInt(),
                        IntArray(pts.size) { pts[it][0].toInt() },
                        FloatArray(pts.size) { pts[it][1].toFloat() },
                        FloatArray(pts.size) { pts[it][2].toFloat() },
                        p[2].toLong()
                    )
                }
            } catch (_: Exception) {
                m.events.clear()
            }
            return m
        }
    }
}

/** يسجّل ويعيد تشغيل Macro عبر TouchHub/RemoteClient. */
class MacroPlayer(private val displayId: Int) {
    @Volatile
    var macro = Macro()

    @Volatile
    var recording = false
        private set

    @Volatile
    var playing = false
        private set

    @Volatile
    var repeat = false

    private var recStart = 0L
    private var thread: Thread? = null

    fun startRecording(hub: TouchHub) {
        val m = Macro()
        recStart = SystemClock.uptimeMillis()
        hub.recorder = { action, ids, xs, ys, downTime ->
            m.events += Macro.Ev(SystemClock.uptimeMillis() - recStart, action, ids, xs, ys, downTime - recStart)
        }
        macro = m
        recording = true
    }

    fun stopRecording(hub: TouchHub) {
        hub.recorder = null
        recording = false
    }

    fun play(onEnd: () -> Unit) {
        val m = macro
        if (m.events.isEmpty() || playing) return
        playing = true
        thread = Thread {
            try {
                do {
                    val base = SystemClock.uptimeMillis()
                    var last: Macro.Ev? = null
                    for (e in m.events) {
                        if (!playing) break
                        val wait = base + e.t - SystemClock.uptimeMillis()
                        if (wait > 0) Thread.sleep(wait)
                        RemoteClient.remote?.touch(e.action, displayId, e.ids, e.xs, e.ys, base + e.dt)
                        last = e
                    }
                    // لو أُوقف في منتصف لمسة نُلغيها كي لا تبقى أصابع عالقة
                    val l = last
                    if (l != null && l.action != MotionEvent.ACTION_UP && l.action != MotionEvent.ACTION_CANCEL) {
                        RemoteClient.remote?.touch(MotionEvent.ACTION_CANCEL, displayId, l.ids, l.xs, l.ys, base + l.dt)
                    }
                    if (playing && repeat) Thread.sleep(300)
                } while (playing && repeat)
            } catch (_: InterruptedException) {
            } catch (_: Throwable) {
            } finally {
                playing = false
                onEnd()
            }
        }.also { it.start() }
    }

    fun stop() {
        playing = false
        thread?.interrupt()
    }
}
