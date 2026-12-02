package com.here.audiobridge

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Point
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.view.Gravity
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import rikka.shizuku.Shizuku

/** يفحص كل ما يعتمد عليه التطبيق ويقول بوضوح ما الناقص، مع زر إصلاح مباشر حيث أمكن. */
class DiagnosticsActivity : Activity() {

    private lateinit var box: LinearLayout
    private lateinit var summaryIcon: android.widget.ImageView
    private lateinit var summaryTitle: TextView
    private lateinit var summarySub: TextView
    private var bad = 0
    private var warn = 0
    private var total = 0

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = PandaUi.ORANGE
        window.navigationBarColor = PandaUi.BG
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), 0, dp(14), dp(24))
            setBackgroundColor(PandaUi.BG)
        }
        root.addView(PandaUi.header(this, "التشخيص", "افحص كل ما يحتاجه التطبيق وأصلحه بضغطة", Ic.PULSE),
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        val sum = PandaUi.card(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        summaryIcon = android.widget.ImageView(this)
        sum.addView(summaryIcon, LinearLayout.LayoutParams(dp(32), dp(32)).apply { marginEnd = dp(12) })
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        summaryTitle = PandaUi.text(this, "جارٍ الفحص…", 17f, PandaUi.INK, true)
        summarySub = PandaUi.text(this, "", 12.5f, PandaUi.SUB)
        col.addView(summaryTitle); col.addView(summarySub)
        sum.addView(col, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        root.addView(sum)

        box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        root.addView(box)
        root.addView(PandaUi.actionButton(this, "إعادة الفحص", Ic.SYNC, true) { run() })

        val maxW = minOf(dp(640), resources.displayMetrics.widthPixels)
        setContentView(ScrollView(this).apply {
            setBackgroundColor(PandaUi.BG)
            addView(root, android.widget.FrameLayout.LayoutParams(maxW, ViewGroup.LayoutParams.WRAP_CONTENT)
                .apply { gravity = Gravity.CENTER_HORIZONTAL })
        })
    }

    override fun onResume() {
        super.onResume()
        run()
    }

    private fun updateSummary() {
        val (ic, col, title) = when {
            bad > 0 -> Triple(Ic.CLOSE, PandaUi.C_RED, "$bad مشكلة تحتاج إصلاحًا")
            warn > 0 -> Triple(Ic.ALERT, PandaUi.C_AMBER, "يعمل، مع $warn تنبيه")
            else -> Triple(Ic.CHECK, PandaUi.C_GREEN, "كل شيء جاهز")
        }
        summaryIcon.setImageDrawable(Icons.drawable(this, ic, col, 32))
        summaryTitle.text = title
        summaryTitle.setTextColor(col)
        summarySub.text = "تم فحص $total عنصرًا"
    }

    private fun row(ok: Boolean?, title: String, detail: String, fixLabel: String? = null, fix: (() -> Unit)? = null) {
        total++
        if (ok == false) bad++ else if (ok == null) warn++
        val accent = when (ok) { true -> PandaUi.C_GREEN; false -> PandaUi.C_RED; null -> PandaUi.C_AMBER }
        val mark = when (ok) { true -> Ic.CHECK; false -> Ic.CLOSE; null -> Ic.ALERT }
        val card = PandaUi.card(this).apply { orientation = LinearLayout.HORIZONTAL }
        card.addView(PandaUi.iconBox(this, mark, accent, 40, 20, 12))
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(12), 0, 0, 0) }
        col.addView(PandaUi.text(this, title, 15f, PandaUi.INK, true))
        if (detail.isNotEmpty()) col.addView(PandaUi.text(this, detail, 12.5f, PandaUi.SUB).apply { setPadding(0, dp(3), 0, 0) })
        if (ok != true && fixLabel != null && fix != null) {
            col.addView(PandaUi.chip(this, fixLabel, true) { fix() },
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(8) })
        }
        card.addView(col, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        box.addView(card)
        updateSummary()
    }

    private fun open(action: String) {
        try { startActivity(Intent(action)) } catch (_: Throwable) {}
    }

    private fun run() {
        box.removeAllViews()
        bad = 0; warn = 0; total = 0
        val ext = ExternalLauncher.externalDisplay(this)
        if (ext == null) {
            row(false, "الشاشة الخارجية", "لا تظهر كشاشة مستقلة. فعّل وضع سطح المكتب/التمديد في خيارات المطوّر وتأكد من الكيبل.",
                "فتح إعدادات العرض") { open(Settings.ACTION_DISPLAY_SETTINGS) }
        } else {
            val p = Point()
            @Suppress("DEPRECATION")
            ext.getRealSize(p)
            row(true, "الشاشة الخارجية", "${ext.name}: ${p.x}×${p.y}")
        }

        val binder = try { Shizuku.pingBinder() } catch (_: Throwable) { false }
        row(binder, "تشغيل Shizuku",
            if (binder) "" else "افتح تطبيق Shizuku وشغّله (التصحيح اللاسلكي)، ويلزم بعد كل إعادة تشغيل.",
            "فتح Shizuku") {
            packageManager.getLaunchIntentForPackage("moe.shizuku.privileged.api")?.let { startActivity(it) }
        }
        val perm = try { binder && Shizuku.checkSelfPermission() == android.content.pm.PackageManager.PERMISSION_GRANTED } catch (_: Throwable) { false }
        row(perm, "إذن Shizuku لهذا التطبيق", if (perm) "" else "اضغط منح الإذن ثم وافق في النافذة.",
            "منح الإذن") { try { Shizuku.requestPermission(31) } catch (_: Throwable) {} }
        val remote = RemoteClient.remote != null
        row(remote, "خدمة اللمس المتعدد", if (remote) "متصلة" else "غير متصلة. افتح «شاشة العرض» مرة لتتصل.",
            "فتح شاشة العرض") { startActivity(Intent(this, GameActivity::class.java)) }

        val acc = TouchpadService.instance != null
        row(acc, "إمكانية الوصول (المتابعة التلقائية)",
            if (acc) "" else "فعّلها: إمكانية الوصول ← جسر الصوت. وإن كانت رمادية: التطبيقات ← جسر الصوت ← ⋮ ← السماح بالإعدادات المقيدة.",
            "فتح إمكانية الوصول") { open(Settings.ACTION_ACCESSIBILITY_SETTINGS) }

        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        val batt = pm.isIgnoringBatteryOptimizations(packageName)
        row(if (batt) true else null, "توفير البطارية",
            if (batt) "مستثنى" else "قد يوقف HyperOS الخدمة: التطبيقات ← جسر الصوت ← توفير البطارية ← بدون قيود.",
            "فتح إعدادات البطارية") { open(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS) }
        row(if (AudioBridgeService.running) true else null, "جسر الصوت", AudioBridgeService.status)

        if (remote) {
            Thread {
                val r = RemoteClient.remote
                val free = try { r?.shell("settings get global enable_freeform_support")?.trim() } catch (_: Throwable) { null }
                val desk = try { r?.shell("settings get global force_desktop_mode_on_external_displays")?.trim() } catch (_: Throwable) { null }
                val rs = try { r?.shell("settings get global force_resizable_activities")?.trim() } catch (_: Throwable) { null }
                runOnUiThread {
                    row(free == "1", "النوافذ الحرّة (لتقسيم الشاشة)",
                        if (free == "1") "" else "فعّل «Enable freeform windows» من خيارات المطوّر ثم أعد التشغيل.",
                        "فتح خيارات المطوّر") { open(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS) }
                    row(desk == "1", "وضع سطح المكتب على الشاشة الخارجية",
                        if (desk == "1") "" else "فعّل «Force desktop mode» من خيارات المطوّر.",
                        "فتح خيارات المطوّر") { open(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS) }
                    row(if (rs == "1") true else null, "فرض قابلية تغيير حجم التطبيقات",
                        if (rs == "1") "" else "فعّل «Force activities to be resizable» وأعد التشغيل لتقبل الألعاب الأحجام الجزئية.",
                        "فتح خيارات المطوّر") { open(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS) }
                }
            }.start()
        } else {
            row(null, "إعدادات النوافذ", "اتصل بخدمة اللمس أولًا لفحص النوافذ الحرّة وسطح المكتب.")
        }
    }
}
