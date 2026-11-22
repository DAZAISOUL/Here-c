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
