package com.here.audiobridge

import android.content.Context
import android.content.Intent
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import android.os.ParcelFileDescriptor
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.io.OutputStream
import java.nio.ByteOrder

/**
 * محرّك «المايك الافتراضي» في جهة التطبيق: يفكّ ترميز أي ملف صوت أو فيديو إلى PCM أحادي 48 كيلوهرتز
 * ويمرّره عبر أنبوب إلى خدمة Shizuku التي تحقنه في تسجيل المايك لكل التطبيقات.
 */
object MicBridge {

    class Item(val name: String, val uri: String, val video: Boolean = false)

    private const val RATE = 48000

    @Volatile var enabled = false
    @Volatile var playing: String? = null
    @Volatile var paused = false
    @Volatile var loop = false
    @Volatile var fileGain = 1f
    @Volatile var micGain = 1f
    @Volatile var lastMsg = ""
    var onState: (() -> Unit)? = null
    @Volatile var overlayState: (() -> Unit)? = null

    private fun fire() { onState?.invoke(); overlayState?.invoke() }

    @Volatile private var gen = 0
    private var out: OutputStream? = null

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("voice", Context.MODE_PRIVATE)

    // ---------- المقاطع المحفوظة ----------

    fun items(ctx: Context): MutableList<Item> {
        val l = ArrayList<Item>()
        try {
            val a = JSONArray(prefs(ctx).getString("items", "[]"))
            for (i in 0 until a.length()) {
                val o = a.getJSONObject(i)
                l += Item(o.getString("n"), o.getString("u"))
            }
        } catch (_: Throwable) { }
        return l
    }

    fun saveItems(ctx: Context, l: List<Item>) {
        val a = JSONArray()
        for (i in l) a.put(JSONObject().put("n", i.name).put("u", i.uri))
        prefs(ctx).edit().putString("items", a.toString()).apply()
    }

    // ---------- مغيّر الصوت ----------
    class Fx(val name: String, val mask: Int, val semi: Float)
    val fxPresets = listOf(
        Fx("بدون", 0, 0f), Fx("عميق", 1, -5f), Fx("وحش", 1 or 4, -9f), Fx("أنثوي", 1, 4f),
        Fx("طفل", 1, 7f), Fx("روبوت", 2, 0f), Fx("فضائي", 1 or 2, 5f), Fx("صدى", 4, 0f)
    )
    @Volatile var fxMask = 0
    @Volatile var fxSemi = 0f
    @Volatile var fxIndex = 0 // -1 = مخصّص

    fun loadFx(ctx: Context) {
        val p = prefs(ctx)
        fxIndex = p.getInt("fx_i", 0); fxMask = p.getInt("fx_m", 0); fxSemi = p.getFloat("fx_s", 0f)
    }

    fun setFx(ctx: Context, index: Int, mask: Int, semi: Float) {
        fxIndex = index; fxMask = mask; fxSemi = semi
        prefs(ctx).edit().putInt("fx_i", index).putInt("fx_m", mask).putFloat("fx_s", semi).apply()
        applyFx()
        fire()
    }

    fun applyFx() {
        try { RemoteClient.remote?.micFx(fxMask, fxSemi) } catch (_: Throwable) { }
    }

    fun overlayOn(ctx: Context) = prefs(ctx).getBoolean("overlay", false)
    fun setOverlayOn(ctx: Context, v: Boolean) = prefs(ctx).edit().putBoolean("overlay", v).apply()

    fun passthrough(ctx: Context) = prefs(ctx).getBoolean("pass", true)
    fun setPassthrough(ctx: Context, v: Boolean) = prefs(ctx).edit().putBoolean("pass", v).apply()

    // ---------- التفعيل ----------

    /** من خيط خلفي. يعيد "" عند النجاح أو سبب الفشل. */
    fun enable(ctx: Context): String {
        val r = RemoteClient.await(ctx) ?: return "Shizuku غير متصل: شغّله أولًا ثم أعد المحاولة"
        val e = try { r.micOpen(passthrough(ctx)) } catch (t: Throwable) { "تعذّر الاتصال بالخدمة: ${t.message}" }
        if (e.isEmpty()) {
            enabled = true
            try { r.micGain(fileGain, micGain) } catch (_: Throwable) { }
            loadFx(ctx); applyFx()
            ctx.startForegroundService(Intent(ctx, VoiceService::class.java).setAction(VoiceService.ACTION_START))
        }
        lastMsg = e
        fire()
        return e
    }

    fun disable(ctx: Context) {
        stopPlay()
        try { RemoteClient.remote?.micClose() } catch (_: Throwable) { }
        enabled = false
        try {
            if (overlayOn(ctx)) {
                // النافذة العائمة ما زالت مطلوبة: أبقِ الخدمة وحدّث الإشعار فقط
                ctx.startForegroundService(Intent(ctx, VoiceService::class.java).setAction(VoiceService.ACTION_REFRESH))
            } else ctx.stopService(Intent(ctx, VoiceService::class.java))
        } catch (_: Throwable) { }
        fire()
    }

    fun status(): String = try { RemoteClient.remote?.micStatus() ?: "" } catch (_: Throwable) { "" }

    fun applyGain() {
        try { RemoteClient.remote?.micGain(fileGain, micGain) } catch (_: Throwable) { }
    }

    // ---------- التشغيل ----------

    fun stopPlay() {
        gen++
        try { out?.close() } catch (_: Throwable) { }
        out = null
        try { RemoteClient.remote?.micCancel() } catch (_: Throwable) { }
        playing = null
        paused = false
        fire()
    }

    /** من أي خيط. يعيد "" أو سبب الفشل. */
    fun play(ctx: Context, item: Item): String {
        val r = RemoteClient.remote ?: return "Shizuku غير متصل"
        if (!enabled) return "فعّل المايك الافتراضي أولًا"
        stopPlay()
        val pipe = try { ParcelFileDescriptor.createPipe() } catch (t: Throwable) { return "تعذّر إنشاء الأنبوب" }
        val err = try { r.micFeed(pipe[0]) } catch (t: Throwable) { "تعذّر الاتصال: ${t.message}" }
        try { pipe[0].close() } catch (_: Throwable) { }
        if (err.isNotEmpty()) {
            try { pipe[1].close() } catch (_: Throwable) { }
            return err
        }
        val os = ParcelFileDescriptor.AutoCloseOutputStream(pipe[1])
        out = os
        val g = ++gen
        playing = item.name
        paused = false
        val app = ctx.applicationContext
        Thread({
            var msg = ""
            try {
                do {
                    decodeOnce(app, Uri.parse(item.uri), os, g)
                } while (loop && g == gen)
            } catch (_: IOException) {
                // أُغلق الأنبوب (إيقاف) — طبيعي
            } catch (t: Throwable) {
                msg = "تعذّر فك الترميز: ${t.message ?: t.javaClass.simpleName}"
            }
            if (g == gen) {
                try { os.close() } catch (_: Throwable) { }
                playing = null
                if (msg.isNotEmpty()) lastMsg = msg
                fire()
            }
        }, "here-decode").start()
        fire()
        return ""
    }

    /** يفكّ ترميز الملف مرة واحدة ويكتب PCM16 أحادي 48k إلى الأنبوب. */
    private fun decodeOnce(ctx: Context, uri: Uri, os: OutputStream, g: Int) {
        val ex = MediaExtractor()
        var codec: MediaCodec? = null
        try {
            ex.setDataSource(ctx, uri, null)
            var ti = -1
            for (i in 0 until ex.trackCount) {
                if (ex.getTrackFormat(i).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true) { ti = i; break }
            }
            if (ti < 0) throw IOException("لا يوجد مسار صوت في الملف")
            ex.selectTrack(ti)
            val fmt = ex.getTrackFormat(ti)
            val mime = fmt.getString(MediaFormat.KEY_MIME)!!
            codec = MediaCodec.createDecoderByType(mime)
            codec.configure(fmt, null, null, 0)
            codec.start()

            var sr = fmt.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            var ch = fmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            val info = MediaCodec.BufferInfo()
            var inDone = false
            var outDone = false
            var prev = 0f
            var t = 0.0
            val chunk = ByteArray(8192)
            var cn = 0

            while (!outDone && g == gen) {
                while (paused && g == gen) Thread.sleep(40)
                if (!inDone) {
                    val ii = codec.dequeueInputBuffer(10000)
                    if (ii >= 0) {
                        val ib = codec.getInputBuffer(ii)!!
                        val n = ex.readSampleData(ib, 0)
                        if (n < 0) {
                            codec.queueInputBuffer(ii, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inDone = true
                        } else {
                            codec.queueInputBuffer(ii, 0, n, ex.sampleTime, 0)
                            ex.advance()
                        }
                    }
                }
                val oi = codec.dequeueOutputBuffer(info, 10000)
                if (oi >= 0) {
                    val ob = codec.getOutputBuffer(oi)!!
                    ob.position(info.offset)
                    ob.limit(info.offset + info.size)
                    val sb = ob.order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
                    val step = sr / RATE.toDouble()
                    val c = if (ch < 1) 1 else ch
                    while (sb.remaining() >= c) {
                        var sum = 0
                        for (k in 0 until c) sum += sb.get()
                        val cur = sum / c.toFloat()
                        while (t < 1.0) {
                            val v = prev + (cur - prev) * t.toFloat()
                            val s = v.toInt().coerceIn(-32768, 32767)
                            chunk[cn++] = (s and 0xFF).toByte()
                            chunk[cn++] = ((s shr 8) and 0xFF).toByte()
                            if (cn == chunk.size) { os.write(chunk, 0, cn); cn = 0 }
                            t += step
                        }
                        t -= 1.0
                        prev = cur
                    }
                    codec.releaseOutputBuffer(oi, false)
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) outDone = true
                } else if (oi == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    val f = codec.outputFormat
                    sr = f.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                    ch = f.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                }
            }
            if (cn > 0 && g == gen) os.write(chunk, 0, cn)
        } finally {
            try { codec?.stop() } catch (_: Throwable) { }
            try { codec?.release() } catch (_: Throwable) { }
            try { ex.release() } catch (_: Throwable) { }
        }
    }
}
