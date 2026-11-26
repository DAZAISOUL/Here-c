package com.here.audiobridge

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Point
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.PowerManager
import android.view.Gravity
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import rikka.shizuku.Shizuku

/** يفحص كل ما يعتمد عليه التطبيق ويقول بوضوح ما الناقص وكيف يُصلَح. */
class DiagnosticsActivity : Activity() {

    private lateinit var box: LinearLayout

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = Color.parseColor("#0E1320")
        window.navigationBarColor = Color.parseColor("#0E1320")
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(36), dp(16), dp(24))
            setBackgroundColor(Color.parseColor("#0E1320"))
        }
        root.addView(TextView(this).apply {
            text = "التشخيص"
            textSize = 26f
            setTextColor(Color.WHITE)
            setTypeface(typeface, Typeface.BOLD)
        })
        box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        root.addView(box)
        root.addView(Button(this).apply {
            text = "إعادة الفحص"
            isAllCaps = false
            setTextColor(Color.parseColor("#04302B"))
            background = GradientDrawable().apply { cornerRadius = dp(14).toFloat(); setColor(Color.parseColor("#2DD4BF")) }
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                .apply { topMargin = dp(14) }
            setOnClickListener { run() }
        })
        val maxW = minOf(dp(640), resources.displayMetrics.widthPixels)
        setContentView(ScrollView(this).apply {
            setBackgroundColor(Color.parseColor("#0E1320"))
            addView(root, android.widget.FrameLayout.LayoutParams(maxW, ViewGroup.LayoutParams.WRAP_CONTENT)
                .apply { gravity = Gravity.CENTER_HORIZONTAL })
        })
    }

    override fun onResume() {
        super.onResume()
        run()
    }

    private fun row(ok: Boolean?, title: String, detail: String) {
        val c = when (ok) {
            true -> "#2DD4BF"; false -> "#F87171"; null -> "#FBBF24"
        }
        val mark = when (ok) {
            true -> Ic.CHECK; false -> Ic.CLOSE; null -> Ic.ALERT
        }
        box.addView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(10), dp(14), dp(12))
            background = GradientDrawable().apply { cornerRadius = dp(14).toFloat(); setColor(Color.parseColor("#151C2E")) }
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                .apply { topMargin = dp(10) }
            addView(LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                addView(android.widget.ImageView(context).apply { setImageDrawable(Icons.drawable(context, mark, Color.parseColor(c), 20)) },
                    LinearLayout.LayoutParams(dp(20), dp(20)).apply { marginEnd = dp(8) })
                addView(TextView(context).apply {
                    text = title
                    textSize = 16f
                    setTextColor(Color.parseColor(c))
                    setTypeface(typeface, Typeface.BOLD)
                })
            })
            if (detail.isNotEmpty()) addView(TextView(context).apply {
                text = detail
                textSize = 13f
                setTextColor(0xFF9AA7BD.toInt())
                setPadding(0, dp(3), 0, 0)
            })
        })
    }

    private fun run() {
        box.removeAllViews()
        val ext = ExternalLauncher.externalDisplay(this)
        if (ext == null) {
            row(false, "الشاشة الخارجية", "لا تظهر كشاشة مستقلة. فعّل وضع سطح المكتب/التمديد في خيارات المطوّر وتأكد من الكيبل.")
        } else {
            val p = Point()
            @Suppress("DEPRECATION")
            ext.getRealSize(p)
            row(true, "الشاشة الخارجية", "${ext.name}: ${p.x}×${p.y}")
        }

        val binder = try { Shizuku.pingBinder() } catch (_: Throwable) { false }
        row(
            binder, "تشغيل Shizuku",
            if (binder) "" else "افتح تطبيق Shizuku وشغّله (التصحيح اللاسلكي)، ويلزم بعد كل إعادة تشغيل."
        )
        val perm = try { binder && Shizuku.checkSelfPermission() == android.content.pm.PackageManager.PERMISSION_GRANTED } catch (_: Throwable) { false }
        row(perm, "إذن Shizuku لهذا التطبيق", if (perm) "" else "افتح «شاشة العرض» واضغط سماح عند الطلب.")
        val remote = RemoteClient.remote != null
        row(remote, "خدمة اللمس المتعدد", if (remote) "متصلة" else "غير متصلة. افتح «شاشة العرض» مرة لتتصل.")

        val acc = TouchpadService.instance != null
        row(acc, "إمكانية الوصول (المتابعة التلقائية)",
            if (acc) "" else "فعّلها: الإعدادات ← إمكانية الوصول ← جسر الصوت. وإن كانت رمادية: التطبيقات ← جسر الصوت ← ⋮ ← السماح بالإعدادات المقيدة.")

        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        val batt = pm.isIgnoringBatteryOptimizations(packageName)
        row(if (batt) true else null, "توفير البطارية",
            if (batt) "مستثنى" else "قد يوقف HyperOS الخدمة: الإعدادات ← التطبيقات ← جسر الصوت ← توفير البطارية ← بدون قيود.")
        row(if (AudioBridgeService.running) true else null, "جسر الصوت", AudioBridgeService.status)

        if (remote) {
            Thread {
                val r = RemoteClient.remote
                val free = try { r?.shell("settings get global enable_freeform_support")?.trim() } catch (_: Throwable) { null }
                val desk = try { r?.shell("settings get global force_desktop_mode_on_external_displays")?.trim() } catch (_: Throwable) { null }
                val rs = try { r?.shell("settings get global force_resizable_activities")?.trim() } catch (_: Throwable) { null }
                runOnUiThread {
                    row(free == "1", "النوافذ الحرّة (لتقسيم الشاشة)",
                        if (free == "1") "" else "فعّل «Enable freeform windows» من خيارات المطوّر ثم أعد التشغيل.")
                    row(desk == "1", "وضع سطح المكتب على الشاشة الخارجية",
                        if (desk == "1") "" else "فعّل «Force desktop mode» من خيارات المطوّر.")
                    row(if (rs == "1") true else null, "فرض قابلية تغيير حجم التطبيقات",
                        if (rs == "1") "" else "فعّل «Force activities to be resizable» وأعد التشغيل لتقبل الألعاب الأحجام الجزئية.")
                }
            }.start()
        } else {
            row(null, "إعدادات النوافذ", "اتصل بخدمة اللمس أولًا لفحص النوافذ الحرّة وسطح المكتب.")
        }
    }
}
