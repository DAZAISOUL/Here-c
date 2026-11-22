package com.here.audiobridge

import android.app.Activity
import android.app.ActivityOptions
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.graphics.Point
import android.graphics.Rect
import android.graphics.RectF
import android.hardware.display.DisplayManager
import android.view.Display

/** فتح التطبيقات على الشاشة الخارجية المستقلة (وضع التمديد/سطح المكتب). */
object ExternalLauncher {

    /** آخر تطبيق فتحناه على الشاشة الخارجية. */
    @Volatile
    var lastPkg: String? = null


    fun externalDisplay(ctx: Context): Display? {
        val dm = ctx.getSystemService(Context.DISPLAY_SERVICE) as DisplayManager
        return dm.displays.firstOrNull { it.displayId != Display.DEFAULT_DISPLAY }
    }

    /** يعيد رسالة حالة جاهزة للعرض. */
    fun launch(activity: Context, intent: Intent?, frac: RectF? = null): String {
        if (intent == null) return "التطبيق غير مثبّت"
        val ext = externalDisplay(activity)
            ?: return "لا توجد شاشة خارجية مستقلة. الشاشة في وضع النسخ، فعّل وضع سطح المكتب أولًا."
        return try {
            val size = Point()
            @Suppress("DEPRECATION")
            ext.getRealSize(size)
            val opts = ActivityOptions.makeBasic()
                .setLaunchDisplayId(ext.displayId)
                .setLaunchBounds(
                    if (frac == null) Rect(0, 0, size.x, size.y) // نافذة بحجم الشاشة كاملة
                    else Layouts.bounds(frac, size.x, size.y)
                )
            if (frac != null && !Layouts.isFull(frac)) {
                // نافذة حرّة كي تُحترم الحدود الجزئية (واجهة مخفية؛ نتجاهل الفشل)
                try {
                    ActivityOptions::class.java.getMethod("setLaunchWindowingMode", Int::class.javaPrimitiveType)
                        .invoke(opts, 5)
                } catch (_: Throwable) {
                }
            }
            // بدون MULTIPLE_TASK: إعادة الفتح تُرجع النافذة الموجودة بدل نسخة جديدة
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            activity.startActivity(intent, opts.toBundle())
            lastPkg = intent.component?.packageName ?: intent.`package` ?: lastPkg
            "فُتح على الشاشة الخارجية (${ext.name})"
        } catch (e: Exception) {
            "رفض النظام الفتح على الشاشة الخارجية: ${e.message}"
        }
    }

    private fun taskIdFor(dump: String, pkg: String): Int? =
        Regex("#(\\d+)[^}\\n]*?A=\\d+:" + Regex.escape(pkg)).find(dump)?.groupValues?.get(1)?.toIntOrNull()

    /**
     * فتح تطبيق في موضع جزئي (تقسيم الشاشة). عبر Shizuku نبدأه بوضع النوافذ الحرّة
     * ثم نضبط حدود مهمّته بـ am task resize؛ وبدونه نعود للطريقة العادية.
     */
    fun launchSlot(ctx: Context, intent: Intent?, frac: RectF?, done: (String) -> Unit = {}) {
        val r = RemoteClient.remote
        val ext = externalDisplay(ctx)
        val comp = intent?.component
        if (intent == null || frac == null || Layouts.isFull(frac) || r == null || ext == null || comp == null) {
            done(launch(ctx, intent, frac))
            return
        }
        val p = Point()
        @Suppress("DEPRECATION")
        ext.getRealSize(p)
        val b = Layouts.bounds(frac, p.x, p.y)
        val pkg = comp.packageName
        Thread {
            val msg = try {
                r.shell("am start --display ${ext.displayId} --windowingMode 5 -n ${comp.flattenToShortString()}")
                var id: Int? = null
                for (i in 0 until 8) {
                    Thread.sleep(450)
                    id = taskIdFor(r.shell("dumpsys activity recents"), pkg)
                    if (id != null) break
                }
                if (id == null) {
                    "فُتح $pkg لكن لم أجد مهمّته لضبط موضعها"
                } else {
                    r.shell("am task resize $id ${b.left} ${b.top} ${b.right} ${b.bottom}")
                    lastPkg = pkg
                    "وُضع $pkg في الموضع المحدد"
                }
            } catch (t: Throwable) {
                "تعذّر التقسيم: ${t.message}"
            }
            done(msg)
        }.start()
    }

    fun showPicker(activity: Activity, onResult: (String) -> Unit) {
        val pm = activity.packageManager
        val apps = pm.queryIntentActivities(
            Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0
        )
            .filter { it.activityInfo.packageName != activity.packageName }
            .sortedBy { it.loadLabel(pm).toString().lowercase() }
        val names = apps.map { it.loadLabel(pm).toString() }.toTypedArray()
        AlertDialog.Builder(activity)
            .setTitle("اختر تطبيقًا")
            .setItems(names) { _, i ->
                val ai = apps[i].activityInfo
                onResult(
                    launch(
                        activity,
                        Intent(Intent.ACTION_MAIN)
                            .addCategory(Intent.CATEGORY_LAUNCHER)
                            .setClassName(ai.packageName, ai.name)
                    )
                )
            }
            .show()
    }
}
