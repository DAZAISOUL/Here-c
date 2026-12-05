package com.here.audiobridge

import android.app.Activity
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Color
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import java.io.File
import java.text.DateFormat
import java.util.Date
import java.util.Locale

/**
 * بطاقة التحديث في الرئيسية: تفحص تلقائيًا عند الفتح، وتنزّل وتثبّت دون تدخّل،
 * مع زر يدوي وإعداد التوكن (للمستودع الخاص).
 */
class UpdateCard(private val act: Activity) {

    val view: LinearLayout
    private val handler = Handler(Looper.getMainLooper())
    private val statusView: TextView
    private val subView: TextView
    private val bar: ProgressBar
    private val mainBtn: TextView
    private val details: LinearLayout

    var onAttention: ((Boolean) -> Unit)? = null
    private var pending: Updater.Info? = null
    private var busy = false
    private var awaitingPermission = false
    private var lastInstallFile: File? = null

    private fun dp(v: Int) = (v * act.resources.displayMetrics.density).toInt()

    init {
        view = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(14))
            background = Ui.rounded(PandaUi.CARD, dp(20).toFloat(), PandaUi.LINE, dp(1))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(10) }
        }

        // ---- الصف العلوي (يفتح/يطوي الإعدادات) ----
        val top = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            isClickable = true
        }
        top.addView(PandaUi.iconBox(act, Ic.SYNC, PandaUi.C_ORANGE, 42, 22, 13))
        val col = PandaUi.column(act).apply { setPadding(dp(12), 0, dp(4), 0) }
        col.addView(PandaUi.text(act, "التحديث التلقائي", 14.5f, PandaUi.INK, true))
        subView = PandaUi.text(act, "", 11.5f, PandaUi.SUB)
        col.addView(subView)
        top.addView(col, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        view.addView(top)

        statusView = PandaUi.text(act, "", 12.5f, PandaUi.INK).apply { setPadding(0, dp(10), 0, 0) }
        view.addView(statusView)

        bar = ProgressBar(act, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            visibility = View.GONE
            progressTintList = ColorStateList.valueOf(PandaUi.ORANGE)
            indeterminateTintList = ColorStateList.valueOf(PandaUi.ORANGE)
        }
        view.addView(bar, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(10)).apply { topMargin = dp(8) })

        mainBtn = PandaUi.primary(act, "تحقق من التحديث") { onMainButton() }
        view.addView(mainBtn, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(12) })

        // ---- الإعدادات (مطويّة) ----
        details = PandaUi.column(act).apply { visibility = View.GONE }
        details.addView(PandaUi.divider(act))
        details.addView(PandaUi.switchRow(act, "تحديث تلقائي عند فتح التطبيق", Updater.autoEnabled(act)) {
            Updater.setAuto(act, it)
        })
        details.addView(PandaUi.actionButton(act, "ضبط توكن GitHub", Ic.PENCIL, false) { tokenDialog() })
        details.addView(
            PandaUi.text(
                act,
                "التثبيت صامت تمامًا إن كان Shizuku يعمل، وإلا تظهر نافذة تأكيد واحدة من النظام. " +
                    "لا يُثبَّت التحديث تلقائيًا أثناء تشغيل الجسر أو لعبة.",
                11f, PandaUi.SUB
            ).apply { setPadding(0, dp(10), 0, 0) }
        )
        view.addView(details)

        top.setOnClickListener {
            details.visibility = if (details.visibility == View.VISIBLE) View.GONE else View.VISIBLE
        }
        refreshLabels()
    }

    // ---------- دورة حياة الشاشة ----------

    fun onResume() {
        Thread {
            val note = Updater.settleInstall(act)
            Updater.cleanup(act)
            if (note != null) post { status(note) }
        }.start()
        Updater.onInstallStatus = { s -> act.runOnUiThread { status(s); stopBar() } }
        if (awaitingPermission && act.packageManager.canRequestPackageInstalls()) {
            awaitingPermission = false
            val f = lastInstallFile
            val info = pending
            if (f != null && f.exists() && info != null) {
                busy = true
                showBar(true)
                status("جارٍ التثبيت…")
                Thread { installFile(f, info, true) }.start()
                return
            }
        }
        refreshLabels()
        val stale = System.currentTimeMillis() - Updater.lastCheck(act) > 30 * 60 * 1000L
        if (Updater.autoEnabled(act) && !busy && stale) run(false)
    }

    fun onPause() {
        Updater.onInstallStatus = null
    }

    // ---------- الواجهة ----------

    private fun post(r: () -> Unit) = act.runOnUiThread { r() }

    private fun status(s: String) {
        statusView.text = s
    }

    private fun showBar(indeterminate: Boolean) {
        bar.visibility = View.VISIBLE
        bar.isIndeterminate = indeterminate
        if (!indeterminate) bar.progress = 0
    }

    private fun stopBar() {
        bar.visibility = View.GONE
    }

    private fun refreshLabels() {
        val tokenTxt = if (Updater.token(act).isEmpty()) "بدون توكن" else "التوكن مُدخل"
        subView.text = "الإصدار الحالي: build ${Updater.current} • $tokenTxt"
        val p = pending
        mainBtn.text = when {
            busy -> "جارٍ العمل…"
            p != null -> "تحديث الآن (build ${p.build})"
            else -> "تحقق من التحديث"
        }
        mainBtn.alpha = if (busy) 0.5f else 1f
        onAttention?.invoke(busy || p != null)
        if (!busy && statusView.text.isNullOrEmpty()) {
            val last = Updater.lastCheck(act)
            status(
                if (last == 0L) "لم يُفحص بعد"
                else "آخر فحص: " + DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(last))
            )
        }
    }

    private fun onMainButton() {
        if (busy) return
        val p = pending
        if (p != null) start(p, true) else run(true)
    }

    private fun mb(n: Long) = String.format(Locale.US, "%.1f", n / 1048576.0)

    // ---------- الفحص ----------

    private fun run(manual: Boolean) {
        if (busy) return
        busy = true
        refreshLabels()
        status("جارٍ البحث عن تحديث…")
        showBar(true)
        Thread {
            val r = Updater.check(act)
            post { onChecked(r, manual) }
        }.start()
    }

    private fun onChecked(r: Updater.Check, manual: Boolean) {
        busy = false
        stopBar()
        when (r) {
            is Updater.Check.UpToDate -> {
                pending = null
                status("أنت على آخر إصدار ✓ (build ${Updater.current})")
            }
            is Updater.Check.Error -> status(r.msg)
            is Updater.Check.NeedToken -> {
                status(r.reason)
                details.visibility = View.VISIBLE
                if (manual) tokenDialog()
            }
            is Updater.Check.Newer -> {
                pending = r.info
                val b = r.info.build
                when {
                    manual -> {
                        start(r.info, true)
                        return
                    }
                    !Updater.autoEnabled(act) -> status("يتوفر تحديث (build $b) — اضغط «تحديث الآن»")
                    Updater.failedBuild(act) == b -> status("فشل تثبيت build $b سابقًا — اضغط «تحديث الآن» للمحاولة من جديد")
                    !safeNow() -> status("يتوفر تحديث (build $b). لن أثبّته أثناء الجسر أو اللعبة؛ اضغط «تحديث الآن» متى شئت")
                    else -> {
                        start(r.info, false)
                        return
                    }
                }
            }
        }
        refreshLabels()
    }

    private fun safeNow() = !AudioBridgeService.running && !GameActivity.active

    // ---------- التنزيل والتثبيت ----------

    private fun start(info: Updater.Info, manual: Boolean) {
        if (busy) return
        busy = true
        refreshLabels()
        showBar(false)
        status("جارٍ تنزيل build ${info.build}…")
        Thread {
            try {
                val f = Updater.download(act, info) { d, t ->
                    post {
                        if (t > 0) {
                            bar.progress = (d * 100 / t).toInt()
                            status("جارٍ تنزيل build ${info.build}: ${mb(d)} من ${mb(t)} ميغابايت")
                        }
                    }
                }
                post { showBar(true); status("جارٍ التحقق والتثبيت…") }
                installFile(f, info, manual)
            } catch (t: Throwable) {
                post { fail(info, "تعذّر التنزيل: ${t.message ?: t.javaClass.simpleName}", manual) }
            }
        }.start()
    }

    /** يعمل في خيط خلفي. */
    private fun installFile(f: File, info: Updater.Info, manual: Boolean) {
        val err = Updater.verify(act, f)
        if (err != null) {
            post { fail(info, err, manual) }
            return
        }
        lastInstallFile = f
        val r = Updater.install(act, f, info.build) { s -> post { status(s) } }
        post {
            when (r) {
                is Updater.Install.Started -> {
                    busy = false
                    status(Updater.silentNote + "جارٍ التثبيت… إن ظهرت نافذة من النظام فاضغط «تثبيت/تحديث»")
                    refreshLabels()
                }
                is Updater.Install.NeedPermission -> {
                    busy = false
                    stopBar()
                    awaitingPermission = true
                    status(Updater.silentNote + "اسمح لـ «جسر الصوت» بتثبيت التطبيقات في الصفحة التي ستفتح، ثم ارجع وسأكمل")
                    refreshLabels()
                    try {
                        act.startActivity(
                            Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${act.packageName}"))
                        )
                    } catch (_: Throwable) {
                    }
                }
                is Updater.Install.Failed -> fail(info, "فشل التثبيت: ${r.msg}", manual)
            }
        }
    }

    private fun fail(info: Updater.Info, msg: String, manual: Boolean) {
        busy = false
        stopBar()
        if (!manual) Updater.markFailed(act, info.build)
        status(msg)
        details.visibility = View.VISIBLE
        refreshLabels()
    }

    // ---------- التوكن ----------

    private fun tokenDialog() {
        val col = PandaUi.column(act)
        col.addView(
            PandaUi.text(
                act,
                "المستودع خاص، لذلك يحتاج التطبيق توكن قراءة فقط (مرة واحدة):\n" +
                    "١) GitHub ← Settings ← Developer settings ← Personal access tokens ← Fine-grained tokens ← Generate new token\n" +
                    "٢) Repository access ← Only select repositories ← Here-c\n" +
                    "٣) Permissions ← Repository permissions ← Contents ← Read-only\n" +
                    "٤) انسخ التوكن والصقه هنا.\n" +
                    "إن جعلت المستودع عامًا فلا حاجة للتوكن.",
                12f, PandaUi.SUB
            )
        )
        val et = EditText(act).apply {
            hint = "github_pat_…"
            textSize = 13f
            setSingleLine()
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            layoutDirection = View.LAYOUT_DIRECTION_LTR
            setText(Updater.token(act))
            setPadding(dp(12), dp(10), dp(12), dp(10))
            background = Ui.rounded(PandaUi.BG, dp(12).toFloat(), PandaUi.LINE, dp(1))
        }
        col.addView(et, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(12) })
        val row = LinearLayout(act).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, dp(10), 0, 0) }
        row.addView(PandaUi.chip(act, "لصق من الحافظة") {
            val cm = act.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            val t = cm.primaryClip?.getItemAt(0)?.coerceToText(act)?.toString() ?: ""
            if (t.isNotEmpty()) et.setText(t.replace(Regex("\\s"), ""))
        })
        row.addView(View(act), LinearLayout.LayoutParams(dp(8), 1))
        row.addView(PandaUi.chip(act, "مسح التوكن") { et.setText("") })
        col.addView(row)
        PandaUi.dialog(act, "توكن التحديث", col, ok = "حفظ وفحص", cancel = "إلغاء") {
            Updater.setToken(act, et.text.toString().replace(Regex("\\s"), ""))
            pending = null
            refreshLabels()
            run(true)
        }.show()
    }
}
