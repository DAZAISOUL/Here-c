package com.here.audiobridge

import android.content.Context
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/** نماذج الصوت الأنثوي (ONNX) المنشورة في إصدار voice-models؛ تُنزَّل مرة واحدة إلى مجلد التطبيق. */
object VoiceModels {
    const val TAG = "voice-models"
    val NAMES = listOf("ga.onnx", "gb.onnx", "gb40.onnx", "contentvec.onnx")

    fun dir(ctx: Context) = File(ctx.getExternalFilesDir(null) ?: ctx.filesDir, "rvc").apply { mkdirs() }
    fun file(ctx: Context, name: String) = File(dir(ctx), name)

    fun ready(ctx: Context) = NAMES.all { file(ctx, it).let { f -> f.exists() && f.length() > 1_000_000 } }

    private fun open(url: String, token: String, accept: String): HttpURLConnection {
        val u = URL(url)
        return (u.openConnection() as HttpURLConnection).apply {
            instanceFollowRedirects = false
            connectTimeout = 15000
            readTimeout = 30000
            setRequestProperty("Accept", accept)
            setRequestProperty("User-Agent", "HereAudioBridge")
            if (token.isNotEmpty() && u.host == "api.github.com") setRequestProperty("Authorization", "Bearer $token")
        }
    }

    /** ينزّل الملفات الناقصة. يرمي IOException برسالة مفهومة. من خيط خلفي. */
    fun download(ctx: Context, onProgress: (String, Long, Long) -> Unit) {
        val token = Updater.token(ctx)
        val c = open("https://api.github.com/repos/${Updater.REPO}/releases/tags/$TAG", token, "application/vnd.github+json")
        val code = c.responseCode
        if (code == 401 || code == 403 || code == 404) {
            throw IOException(
                if (token.isEmpty()) "المستودع خاص: أدخل توكن القراءة أولًا (المزيد ← التحديث)"
                else "رفض GitHub الطلب (رمز $code) أو لم تُنشر النماذج بعد"
            )
        }
        if (code != 200) throw IOException("GitHub ردّ برمز $code")
        val assets = JSONObject(c.inputStream.bufferedReader().use { it.readText() }).getJSONArray("assets")
        for (name in NAMES) {
            var url: String? = null
            var size = 0L
            for (i in 0 until assets.length()) {
                val a = assets.getJSONObject(i)
                if (a.getString("name") == name) { url = a.getString("url"); size = a.optLong("size") }
            }
            if (url == null) throw IOException("الملف $name غير موجود في الإصدار")
            val out = file(ctx, name)
            if (out.exists() && out.length() == size) { onProgress(name, size, size); continue }
            val part = File(out.path + ".part")
            var u: String = url
            var ok = false
            for (hop in 0..6) {
                val h = open(u, token, "application/octet-stream")
                val rc = h.responseCode
                if (rc in intArrayOf(301, 302, 303, 307, 308)) {
                    u = h.getHeaderField("Location") ?: throw IOException("تحويل بلا وجهة"); h.disconnect(); continue
                }
                if (rc != 200) throw IOException("فشل تنزيل $name (رمز $rc)")
                h.readTimeout = 60000
                var done = 0L
                h.inputStream.use { ins ->
                    part.outputStream().use { os ->
                        val buf = ByteArray(128 * 1024)
                        var last = 0L
                        while (true) {
                            val n = ins.read(buf)
                            if (n < 0) break
                            os.write(buf, 0, n); done += n
                            val now = System.currentTimeMillis()
                            if (now - last > 200) { last = now; onProgress(name, done, size) }
                        }
                    }
                }
                if (size > 0 && done != size) { part.delete(); throw IOException("$name ناقص ($done من $size)") }
                out.delete()
                if (!part.renameTo(out)) throw IOException("تعذّر حفظ $name")
                ok = true
                break
            }
            if (!ok) throw IOException("تحويلات كثيرة")
            onProgress(name, size, size)
        }
    }
}
