package com.here.audiobridge

import kotlin.math.PI
import kotlin.math.pow
import kotlin.math.sin

/**
 * مغيّر صوت لحظي (48 كيلوهرتز، أحادي). يعمل على إطارات صغيرة بتأخير ~25 مللي ثانية.
 * mask: 1 = تغيير طبقة الصوت، 2 = روبوت، 4 = صدى. semitones: مقدار تغيير الطبقة.
 */
class VoiceFx(private val rate: Int = 48000) {
    @Volatile private var mask = 0
    @Volatile private var ratio = 1.0

    private val n = 8192
    private val buf = FloatArray(n)
    private var w = 0
    private var phase = 0.0
    private val win = 2048.0

    private var ring = 0.0
    private val echo = FloatArray(16384)
    private var ep = 0
    private val echoLen = rate / 4 // 250 مللي ثانية

    fun set(m: Int, semitones: Float) {
        mask = m
        ratio = 2.0.pow(semitones / 12.0)
    }

    private fun read(d: Double): Float {
        val p = w - d
        val i0 = Math.floor(p).toInt()
        val f = (p - i0).toFloat()
        val a = buf[i0 and (n - 1)]
        val b = buf[(i0 + 1) and (n - 1)]
        return a + (b - a) * f
    }

    fun process(x: ShortArray) {
        val m = mask
        if (m == 0) return
        val r = ratio
        for (i in x.indices) {
            var s = x[i].toFloat()
            if (m and 1 != 0) {
                buf[w] = s
                val d1 = phase
                var d2 = phase + win / 2
                if (d2 >= win) d2 -= win
                val s1 = sin(PI * d1 / win).toFloat()
                val s2 = sin(PI * d2 / win).toFloat()
                s = read(d1) * s1 * s1 + read(d2) * s2 * s2
                phase += 1.0 - r
                if (phase >= win) phase -= win
                if (phase < 0) phase += win
                w = (w + 1) and (n - 1)
            }
            if (m and 2 != 0) {
                s *= sin(ring).toFloat() * 1.4f
                ring += 2 * PI * 60 / rate
                if (ring > 2 * PI) ring -= 2 * PI
            }
            if (m and 4 != 0) {
                val e = echo[ep]
                val o = s + 0.45f * e
                echo[ep] = s + 0.4f * e
                ep++
                if (ep >= echoLen) ep = 0
                s = o
            }
            x[i] = s.coerceIn(-32768f, 32767f).toInt().toShort()
        }
    }
}
