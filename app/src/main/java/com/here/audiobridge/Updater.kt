package com.here.audiobridge

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.os.Build
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/**
 * التحديث التلقائي من GitHub Releases (الوسم latest).
 *
 * - الفحص: يقرأ رقم البناء من وصف الإصدار («build: N») ويقارنه بـ BuildConfig.BUILD_NUMBER.
 * - التنزيل: يطلب ملف الـ APK من واجهة GitHub، ثم يتبع التحويل إلى التخزين بدون ترويسة التوثيق.
 * - التثبيت: صامتًا عبر Shizuku إن كان جاهزًا، وإلا عبر PackageInstaller (تظهر نافذة تأكيد واحدة).
 */
object Updater {

    const val REPO = "DAZAISOUL/Here-c"
    const val TAG = "latest"
    const val ACTION_STATUS = "com.here.audiobridge.UPDATE_STATUS"
    private const val LOG = "/data/local/tmp/here_update.log"

    val current: Int get() = BuildConfig.BUILD_NUMBER

    class Info(val build: Int, val assetUrl: String, val size: Long)

    sealed class Check {
        class Newer(val info: Info) : Check()
        object UpToDate : Check()
        class NeedToken(val reason: String) : Check()
        class Error(val msg: String) : Check()
    }

    sealed class Install {
        object Started : Install()
        object NeedPermission : Install()
        class Failed(val msg: String) : Install()
    }

    /** يصل من مستقبِل التثبيت (UpdateReceiver) إلى الواجهة المفتوحة. */
    @Volatile
    var onInstallStatus: ((String) -> Unit)? = null

    // ---------- الإعدادات ----------

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("updater", Context.MODE_PRIVATE)

    fun token(ctx: Context): String = prefs(ctx).getString("token", "") ?: ""
    fun setToken(ctx: Context, t: String) = prefs(ctx).edit().putString("token", t.trim()).apply()

    fun autoEnabled(ctx: Context) = prefs(ctx).getBoolean("auto", true)
    fun setAuto(ctx: Context, on: Boolean) = prefs(ctx).edit().putBoolean("auto", on).apply()

    fun lastCheck(ctx: Context) = prefs(ctx).getLong("last_check", 0L)
    fun markChecked(ctx: Context) = prefs(ctx).edit().putLong("last_check", System.currentTimeMillis()).apply()

    /** أرقام بناء فشل تثبيتها تلقائيًا، فلا نعيدها تلقائيًا حتى يضغط المستخدم بنفسه. */
    fun failedBuild(ctx: Context) = prefs(ctx).getInt("failed_build", 0)
    fun markFailed(ctx: Context, build: Int) = prefs(ctx).edit().putInt("failed_build", build).apply()

    /** تتبّع التثبيت: لنعرف في التشغيل التالي هل نجح، ولنتحول إلى مثبّت النظام إن فشل الصامت. */
    private fun markInstalling(ctx: Context, build: Int, silent: Boolean) = prefs(ctx).edit()
        .putInt("installing_build", build).putBoolean("installing_silent", silent)
        .putLong("installing_at", System.currentTimeMillis()).apply()

    fun silentFailed(ctx: Context) = prefs(ctx).getBoolean("silent_failed", false)

    /** يُستدعى عند فتح التطبيق. يعيد رسالة نتيجة آخر تثبيت إن وُجدت. */
    fun settleInstall(ctx: Context): String? {
        val p = prefs(ctx)
        val b = p.getInt("installing_build", 0)
        if (b == 0) return null
        val silent = p.getBoolean("installing_silent", false)
        val age = System.currentTimeMillis() - p.getLong("installing_at", 0L)
        if (current >= b) {
            p.edit().remove("installing_build").putBoolean("silent_failed", false).apply()
            return "تم التحديث إلى build $current ✓" + if (silent) " (تثبيت صامت)" else ""
        }
        if (age < 90_000L) return null // ما زال التثبيت جاريًا
        p.edit().remove("installing_build").apply()
        if (silent) {
            p.edit().putBoolean("silent_failed", true).apply()
            return "لم يكتمل التثبيت الصامت لـ build $b. سأستعمل مثبّت النظام في المرة القادمة"
        }
        return "لم يكتمل تثبيت build $b"
    }

    /** سبب فشل التثبيت الصامت (للعرض). */
    @Volatile
    var silentNote: String = ""

    private fun updateDir(ctx: Context) = File(ctx.getExternalFilesDir(null) ?: ctx.cacheDir, "update").apply { mkdirs() }

    fun apkFile(ctx: Context) = File(updateDir(ctx), "HereAudioBridge.apk")

    /** يحذف ملف التحديث المنزَّل بعد أن صار مثبّتًا (أو أقدم من المثبّت). */
    fun cleanup(ctx: Context) {
        try {
            val f = apkFile(ctx)
            if (!f.exists()) return
            val pi = archiveInfo(ctx, f)
            if (pi == null || versionOf(pi) <= current) {
                f.delete()
                File(updateDir(ctx), "download.part").delete()
            }
        } catch (_: Throwable) {
        }
    }

    // ---------- الشبكة ----------

    private fun open(url: String, token: String, accept: String): HttpURLConnection {
        val u = URL(url)
        val c = u.openConnection() as HttpURLConnection
        c.instanceFollowRedirects = false
        c.connectTimeout = 15000
        c.readTimeout = 30000
        c.setRequestProperty("Accept", accept)
        c.setRequestProperty("User-Agent", "HereAudioBridge/$current")
        c.setRequestProperty("X-GitHub-Api-Version", "2022-11-28")
        // التوكن يُرسل إلى api.github.com فقط؛ رابط التخزين الموقّع بعد التحويل لا يجب أن يحمله.
        if (token.isNotEmpty() && u.host == "api.github.com") c.setRequestProperty("Authorization", "Bearer $token")
        return c
    }

    private fun parseBuild(s: String?): Int? =
        if (s == null) null else Regex("build\\D{0,3}(\\d+)", RegexOption.IGNORE_CASE).find(s)?.groupValues?.get(1)?.toIntOrNull()

    /** يفحص وجود نسخة أحدث. يُستدعى من خيط خلفي. */
    fun check(ctx: Context): Check {
        val token = token(ctx)
        return try {
            val c = open("https://api.github.com/repos/$REPO/releases/tags/$TAG", token, "application/vnd.github+json")
            val code = c.responseCode
            if (code == 403 && c.getHeaderField("X-RateLimit-Remaining") == "0") {
                return Check.Error("تجاوزت حدّ طلبات GitHub مؤقتًا، جرّب بعد قليل")
            }
            if (code == 401 || code == 403 || code == 404) {
                markChecked(ctx)
                return Check.NeedToken(
                    if (token.isEmpty()) "المستودع خاص: أدخل توكن القراءة مرة واحدة"
                    else "رفض GitHub التوكن (رمز $code): تأكد أنه يشمل المستودع وصلاحية Contents للقراءة"
                )
            }
            if (code != 200) return Check.Error("GitHub ردّ برمز $code")
            val json = JSONObject(c.inputStream.bufferedReader().use { it.readText() })
            val build = parseBuild(json.optString("body")) ?: parseBuild(json.optString("name"))
                ?: return Check.Error("لا أجد رقم البناء في الإصدار المنشور (يظهر بعد أول بناء جديد)")
            val assets = json.optJSONArray("assets") ?: return Check.Error("الإصدار بلا ملفات")
            var asset: JSONObject? = null
            for (i in 0 until assets.length()) {
                val a = assets.getJSONObject(i)
                if (a.optString("name").endsWith(".apk")) { asset = a; break }
            }
            if (asset == null) return Check.Error("لا يوجد ملف APK في الإصدار")
            markChecked(ctx)
            if (build > current) Check.Newer(Info(build, asset.getString("url"), asset.optLong("size", 0L)))
            else Check.UpToDate
        } catch (t: Throwable) {
            Check.Error("تعذّر الاتصال: ${t.message ?: t.javaClass.simpleName}")
        }
    }

    /** ينزّل الملف إلى مجلد التطبيق ويتحقق منه. يرمي IOException عند الفشل. */
    fun download(ctx: Context, info: Info, onProgress: (Long, Long) -> Unit): File {
        val token = token(ctx)
        val dir = updateDir(ctx)
        val part = File(dir, "download.part")
        val out = apkFile(ctx)
        var url = info.assetUrl
        for (hop in 0..6) {
            val c = open(url, token, "application/octet-stream")
            val code = c.responseCode
            if (code == 301 || code == 302 || code == 303 || code == 307 || code == 308) {
                url = c.getHeaderField("Location") ?: throw IOException("تحويل بلا وجهة")
                c.disconnect()
                continue
            }
            if (code != 200) throw IOException("فشل التنزيل (رمز $code)")
            val total = if (c.contentLengthLong > 0) c.contentLengthLong else info.size
            var done = 0L
            c.inputStream.use { ins ->
                part.outputStream().use { os ->
                    val buf = ByteArray(64 * 1024)
                    var last = 0L
                    while (true) {
                        val n = ins.read(buf)
                        if (n < 0) break
                        os.write(buf, 0, n)
                        done += n
                        val now = System.currentTimeMillis()
                        if (now - last > 150) { last = now; onProgress(done, total) }
                    }
                }
            }
            onProgress(done, total)
            if (info.size > 0 && done != info.size) {
                part.delete()
                throw IOException("الملف المنزَّل ناقص ($done من ${info.size})")
            }
            out.delete()
            if (!part.renameTo(out)) throw IOException("تعذّر حفظ الملف")
            return out
        }
        throw IOException("تحويلات كثيرة")
    }

    // ---------- التحقق من الملف ----------

    @Suppress("DEPRECATION")
    private fun archiveInfo(ctx: Context, f: File) = ctx.packageManager.getPackageArchiveInfo(
        f.absolutePath, PackageManager.GET_SIGNING_CERTIFICATES
    )

    @Suppress("DEPRECATION")
    private fun versionOf(pi: android.content.pm.PackageInfo): Long =
        if (Build.VERSION.SDK_INT >= 28) pi.longVersionCode else pi.versionCode.toLong()

    private fun signers(pi: android.content.pm.PackageInfo?): Set<String>? {
        val si = pi?.signingInfo ?: return null
        val arr = if (si.hasMultipleSigners()) si.apkContentsSigners else si.signingCertificateHistory
        return arr?.map { it.toCharsString() }?.toSet()
    }

    /** يتأكد أن الملف تطبيقنا، وأحدث من المثبّت، وبنفس التوقيع. يعيد رسالة خطأ أو null. */
    fun verify(ctx: Context, f: File): String? {
        return try {
            val pi = archiveInfo(ctx, f) ?: return "الملف المنزَّل تالف"
            if (pi.packageName != ctx.packageName) return "الملف ليس لهذا التطبيق"
            if (versionOf(pi) <= current) return "الملف ليس أحدث من المثبّت"
            val mine = signers(ctx.packageManager.getPackageInfo(ctx.packageName, PackageManager.GET_SIGNING_CERTIFICATES))
            val theirs = signers(pi)
            if (mine != null && theirs != null && mine.intersect(theirs).isEmpty()) {
                "توقيع النسخة الجديدة يختلف عن المثبّتة، فلا يقبل أندرويد التحديث فوقها. " +
                    "احذف التطبيق ثبّت النسخة الجديدة يدويًا مرة واحدة فقط (بعدها تتحدث تلقائيًا)."
            } else null
        } catch (t: Throwable) {
            null // لا نمنع التثبيت إن تعذّر الفحص نفسه
        }
    }

    // ---------- التثبيت ----------

    /** يثبّت الملف. صامتًا عبر Shizuku إن أمكن، وإلا عبر PackageInstaller. من خيط خلفي. */
    fun install(ctx: Context, apk: File, build: Int, say: (String) -> Unit): Install {
        silentNote = ""
        if (shizukuReady() && !silentFailed(ctx)) {
            say("تثبيت صامت عبر Shizuku…")
            markInstalling(ctx, build, true)
            when (val r = installViaShizuku(ctx, apk)) {
                null -> return Install.Started
                else -> {
                    silentNote = "التثبيت الصامت فشل ($r) فاستعملت مثبّت النظام. "
                    prefs(ctx).edit().putBoolean("silent_failed", true).remove("installing_build").apply()
                    say(silentNote)
                }
            }
        }
        markInstalling(ctx, build, false)
        val r = installViaSession(ctx, apk)
        if (r !is Install.Started) prefs(ctx).edit().remove("installing_build").apply()
        return r
    }

    private fun shizukuReady(): Boolean = try {
        rikka.shizuku.Shizuku.pingBinder() &&
            rikka.shizuku.Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
    } catch (_: Throwable) {
        false
    }

    private fun waitRemote(ctx: Context): IRemote? {
        try { RemoteClient.bind(ctx) } catch (_: Throwable) { return null }
        for (i in 0 until 30) {
            RemoteClient.remote?.let { return it }
            Thread.sleep(150)
        }
        return RemoteClient.remote
    }

    /** يعيد null عند البدء بنجاح، أو سبب الفشل. */
    private fun installViaShizuku(ctx: Context, apk: File): String? {
        val r = waitRemote(ctx) ?: return "الخدمة غير متصلة"
        return try {
            val path = apk.absolutePath
            if (r.shell("[ -r $path ] && echo ok || echo no").trim() != "ok") return "الملف غير مقروء من صلاحية shell"
            r.shell("rm -f $LOG")
            // العملية تستمر بعد أن يقتل التثبيتُ عمليةَ التطبيق، وتعيد فتح التطبيق بالنسخة الجديدة.
            r.shell(
                "nohup sh -c \"pm install -r $path > $LOG 2>&1; " +
                    "grep -q Success $LOG && am start -n ${ctx.packageName}/.MainActivity >> $LOG 2>&1\" " +
                    "< /dev/null > /dev/null 2>&1 &"
            )
            for (i in 0 until 50) {
                Thread.sleep(400)
                val log = r.shell("cat $LOG 2>/dev/null")
                if (log.contains("Failure", true)) return log.lineSequence().firstOrNull { it.contains("Failure", true) }
                if (log.contains("Success", true)) return null
            }
            "انتهت المهلة دون نتيجة"
        } catch (t: Throwable) {
            null // انقطاع الاتصال هنا يعني غالبًا أن التطبيق قُتل لأن التثبيت نجح
        }
    }

    private fun installViaSession(ctx: Context, apk: File): Install {
        val pm = ctx.packageManager
        if (!pm.canRequestPackageInstalls()) return Install.NeedPermission
        return try {
            val inst = pm.packageInstaller
            val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
            params.setAppPackageName(ctx.packageName)
            if (Build.VERSION.SDK_INT >= 31) {
                params.setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
            }
            val id = inst.createSession(params)
            inst.openSession(id).use { s ->
                apk.inputStream().use { ins ->
                    s.openWrite("here.apk", 0, apk.length()).use { os ->
                        ins.copyTo(os)
                        s.fsync(os)
                    }
                }
                val pi = PendingIntent.getBroadcast(
                    ctx, id,
                    Intent(ctx, UpdateReceiver::class.java).setAction(ACTION_STATUS),
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
                )
                s.commit(pi.intentSender)
            }
            Install.Started
        } catch (t: Throwable) {
            Install.Failed(t.message ?: t.javaClass.simpleName)
        }
    }
}
