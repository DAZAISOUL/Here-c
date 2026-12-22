package com.here.audiobridge

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.OpenableColumns
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast

/** «المايك الافتراضي»: يشغّل أي مقطع صوت/فيديو ليسمعه أي تطبيق يسجّل من المايك كأنه صوتك. */
class VoiceActivity : Activity() {

    private val handler = Handler(Looper.getMainLooper())
    private lateinit var root: LinearLayout
    private lateinit var dot: Fx.PulseDot
    private lateinit var stateTitle: TextView
    private lateinit var stateSub: TextView
    private lateinit var mainBtn: LinearLayout
    private lateinit var listBox: LinearLayout
    private lateinit var nowText: TextView
    private var busy = false
    private lateinit var fxRow: LinearLayout
    private lateinit var rvcOut: TextView
    private val rvcLog = StringBuilder()
    private lateinit var recentBox: LinearLayout
    private var recent: List<MicBridge.Item> = emptyList()

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private val poll = object : Runnable {
        override fun run() {
            if (MicBridge.enabled) {
                Thread {
                    val s = MicBridge.status()
                    runOnUiThread { showStatus(s) }
                }.start()
            }
            handler.postDelayed(this, 1000)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = PandaUi.BAR
        window.navigationBarColor = PandaUi.BG_BOTTOM
        root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), 0, dp(14), dp(28))
        }
        root.addView(
            PandaUi.header(this, "المايك الافتراضي", "شغّل أي مقطع فيسمعه أي تطبيق كأنه صوتك", Ic.RECORD),
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        )

        // ---- الحالة والتفعيل ----
        val st = PandaUi.card(this)
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        dot = Fx.PulseDot(this)
        row.addView(dot, LinearLayout.LayoutParams(dp(22), dp(22)).apply { marginEnd = dp(10) })
        val col = PandaUi.column(this)
        stateTitle = PandaUi.text(this, "", 16f, PandaUi.INK, true)
        stateSub = PandaUi.text(this, "", 12f, PandaUi.SUB)
        col.addView(stateTitle); col.addView(stateSub)
        row.addView(col, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        st.addView(row)
        mainBtn = PandaUi.actionButton(this, "تفعيل المايك الافتراضي", Ic.RECORD, true) { toggle() }
        st.addView(mainBtn)
        st.addView(PandaUi.text(this,
            "أثناء التفعيل تسمع كل التطبيقات هذا المايك بدل المايك الحقيقي. مع «إبقاء صوتي الحقيقي» يُمزج صوتك مع المقطع.",
            11.5f, PandaUi.SUB).apply { setPadding(0, dp(10), 0, 0) })
        root.addView(st)

        // ---- المستويات ----
        val lv = PandaUi.card(this)
        lv.addView(PandaUi.seekRow(this, "مستوى المقطع", 0, 200, (MicBridge.fileGain * 100).toInt(), { "$it%" }) {
            MicBridge.fileGain = it / 100f; MicBridge.applyGain()
        })
        lv.addView(PandaUi.seekRow(this, "مستوى صوتي الحقيقي", 0, 200, (MicBridge.micGain * 100).toInt(), { "$it%" }) {
            MicBridge.micGain = it / 100f; MicBridge.applyGain()
        })
        lv.addView(PandaUi.switchRow(this, "إبقاء صوتي الحقيقي مع المقطع (يُطبَّق عند التفعيل)", MicBridge.passthrough(this)) {
            MicBridge.setPassthrough(this, it)
        })
        lv.addView(PandaUi.switchRow(this, "تكرار المقطع", MicBridge.loop) { MicBridge.loop = it })
        root.addView(lv)

        // ---- مغيّر الصوت ----
        MicBridge.loadFx(this)
        val fx = PandaUi.card(this)
        fx.addView(PandaUi.text(this, "مغيّر الصوت المباشر", 15f, PandaUi.INK, true))
        fx.addView(PandaUi.text(this,
            "يغيّر صوتك أثناء الكلام ويُرسل متغيّرًا لأي تطبيق. يعمل على صوتك الحقيقي، فاترك «إبقاء صوتي الحقيقي» مفعّلًا وأعد تفعيل المايك إن غيّرته.",
            11.5f, PandaUi.SUB).apply { setPadding(0, dp(4), 0, dp(8)) })
        fxRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        fx.addView(android.widget.HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; addView(fxRow) })
        fx.addView(PandaUi.seekRow(this, "درجة الصوت (نغمات)", -12, 12, MicBridge.fxSemi.toInt(), { if (it > 0) "+$it" else "$it" }) {
            MicBridge.setFx(this, -1, if (it == 0 && MicBridge.fxIndex == -1) 0 else 1, it.toFloat())
        })
        root.addView(fx)
        renderFx()

        // ---- الصوت الأنثوي الحقيقي (تجريبي) ----
        val rv = PandaUi.card(this)
        rv.addView(PandaUi.text(this, "الصوت الأنثوي الحقيقي (تجريبي)", 15f, PandaUi.INK, true))
        rv.addView(PandaUi.text(this,
            "نموذج RVC حقيقي يعمل على الهاتف. الخطوة الأولى: نزّل النماذج (حوالي 540 ميغابايت، مرة واحدة)، ثم اختبر سرعة جهازك لنعرف هل يصلح للّحظي.",
            11.5f, PandaUi.SUB).apply { setPadding(0, dp(4), 0, dp(8)) })
        rvcOut = PandaUi.text(this, "", 11.5f, PandaUi.ORANGE_DARK).apply { setPadding(0, 0, 0, dp(6)) }
        rv.addView(PandaUi.actionButton(this, "تنزيل نماذج الصوت الأنثوي", Ic.SYNC, false) { rvcDownload() })
        rv.addView(PandaUi.actionButton(this, "اختبار سرعة جهازي", Ic.BOLT, false) { rvcBench() })
        rv.addView(rvcOut)
        root.addView(rv)

        // ---- النافذة العائمة ----
        val ov = PandaUi.card(this)
        ov.addView(PandaUi.switchRow(this, "زر عائم للتحكم من أي تطبيق", MicBridge.overlayOn(this)) { setOverlay(it) })
        ov.addView(PandaUi.text(this,
            "يظهر زر صغير قابل للسحب فوق التطبيقات؛ يفتح لوحة فيها تفعيل المايك وأحدث الملفات في الجهاز ومقاطعك.",
            11.5f, PandaUi.SUB).apply { setPadding(0, dp(4), 0, 0) })
        root.addView(ov)

        // ---- أحدث ملفات الجهاز ----
        root.addView(PandaUi.text(this, "الأحدث على الجهاز", 15f, PandaUi.INK, true).apply { setPadding(dp(4), dp(18), 0, dp(2)) })
        val rc = PandaUi.card(this)
        recentBox = PandaUi.column(this)
        rc.addView(recentBox)
        root.addView(rc)

        // ---- المقاطع ----
        root.addView(PandaUi.text(this, "مقاطعي", 15f, PandaUi.INK, true).apply { setPadding(dp(4), dp(18), 0, dp(2)) })
        val cl = PandaUi.card(this)
        listBox = PandaUi.column(this)
        cl.addView(listBox)
        cl.addView(PandaUi.actionButton(this, "إضافة ملف صوت أو فيديو", Ic.PLUS, false) { pick() })
        nowText = PandaUi.text(this, "", 12.5f, PandaUi.ORANGE_DARK, true).apply { setPadding(0, dp(10), 0, 0) }
        cl.addView(nowText)
        val ctl = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, dp(8), 0, 0) }
        ctl.addView(PandaUi.chip(this, "إيقاف مؤقت / متابعة") { MicBridge.paused = !MicBridge.paused; refresh() })
        ctl.addView(View(this), LinearLayout.LayoutParams(dp(8), 1))
        ctl.addView(PandaUi.chip(this, "إيقاف المقطع") { MicBridge.stopPlay() })
        cl.addView(ctl)
        root.addView(cl)

        root.addView(PandaUi.text(this,
            "الخطوات: ١) فعّل المايك الافتراضي. ٢) افتح تطبيق التسجيل (واتساب، تيليغرام، مكالمة…) وابدأ التسجيل. " +
                "٣) ارجع هنا واضغط المقطع. يعمل عبر Shizuku فقط، وقد لا تدعمه بعض أنظمة الشركات.",
            11.5f, PandaUi.SUB).apply { setPadding(dp(6), dp(12), dp(6), 0) })

        val maxW = minOf(dp(640), resources.displayMetrics.widthPixels)
        setContentView(ScrollView(this).apply {
            background = PandaUi.pageBg()
            addView(root, android.widget.FrameLayout.LayoutParams(maxW, ViewGroup.LayoutParams.WRAP_CONTENT)
                .apply { gravity = Gravity.CENTER_HORIZONTAL })
        })
        MicBridge.onState = { runOnUiThread { refresh() } }
        Thread { RemoteClient.await(this, 3000) }.start()
        refresh()
        if (intent?.getBooleanExtra("ask_media", false) == true && !MediaScan.granted(this)) {
            requestPermissions(MediaScan.permissions(), 92)
        }
        loadRecent()
    }

    private fun rvcSay(m: String, replaceLast: Boolean = false) {
        runOnUiThread {
            if (replaceLast && rvcLog.isNotEmpty()) {
                val i = rvcLog.lastIndexOf("\n", rvcLog.length - 2)
                rvcLog.setLength(if (i < 0) 0 else i + 1)
            }
            rvcLog.append(m).append("\n")
            rvcOut.text = rvcLog.toString().trim()
        }
    }

    private fun rvcDownload() {
        if (VoiceModels.ready(this)) { rvcSay("النماذج منزّلة بالفعل."); return }
        rvcSay("يبدأ التنزيل…")
        Thread {
            try {
                var lastName = ""
                VoiceModels.download(applicationContext) { name, done, total ->
                    val pct = if (total > 0) (done * 100 / total).toInt() else 0
                    rvcSay("$name: $pct% (${done / 1_000_000} من ${total / 1_000_000} م.ب)", replaceLast = name == lastName)
                    lastName = name
                }
                rvcSay("اكتمل التنزيل ✓")
            } catch (t: Throwable) {
                rvcSay("فشل: ${t.message ?: t.javaClass.simpleName}")
            }
        }.start()
    }

    private fun rvcBench() {
        if (!VoiceModels.ready(this)) { rvcSay("نزّل النماذج أولًا."); return }
        rvcSay("جارٍ الاختبار (قد يستغرق دقيقة)…")
        Thread {
            RvcBench.bench(applicationContext) { rvcSay(it) }
            rvcSay("انتهى الاختبار. أرسل لي لقطة لهذه النتائج.")
        }.start()
    }

    private fun renderFx() {
        fxRow.removeAllViews()
        MicBridge.fxPresets.forEachIndexed { i, p ->
            fxRow.addView(PandaUi.chip(this, p.name, MicBridge.fxIndex == i) {
                MicBridge.setFx(this, i, p.mask, p.semi); renderFx()
            })
            fxRow.addView(View(this), LinearLayout.LayoutParams(dp(6), 1))
        }
    }

    private fun setOverlay(on: Boolean) {
        if (on && !android.provider.Settings.canDrawOverlays(this)) {
            Toast.makeText(this, "اسمح بالعرض فوق التطبيقات ثم ارجع", Toast.LENGTH_LONG).show()
            startActivity(Intent(android.provider.Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                android.net.Uri.parse("package:$packageName")))
            MicBridge.setOverlayOn(this, true) // يُفعَّل فعليًا عند الرجوع إن مُنح الإذن
            return
        }
        MicBridge.setOverlayOn(this, on)
        syncService()
    }

    private fun syncService() {
        val on = MicBridge.overlayOn(this) && android.provider.Settings.canDrawOverlays(this)
        if (on) startForegroundService(Intent(this, VoiceService::class.java).setAction(VoiceService.ACTION_OVERLAY))
        else if (!MicBridge.enabled) stopService(Intent(this, VoiceService::class.java))
        else startForegroundService(Intent(this, VoiceService::class.java).setAction(VoiceService.ACTION_REFRESH))
    }

    private fun loadRecent() {
        if (!MediaScan.granted(this)) { renderRecent(); return }
        Thread {
            val r = MediaScan.recent(applicationContext, 15)
            runOnUiThread { recent = r; renderRecent() }
        }.start()
    }

    private fun renderRecent() {
        recentBox.removeAllViews()
        if (!MediaScan.granted(this)) {
            recentBox.addView(PandaUi.text(this, "اسمح بالوصول للصوت والفيديو لعرض أحدث الملفات هنا وفي الزر العائم.", 12.5f, PandaUi.SUB))
            recentBox.addView(PandaUi.actionButton(this, "السماح بالوصول", Ic.CHECK, false) {
                requestPermissions(MediaScan.permissions(), 92)
            })
            return
        }
        if (recent.isEmpty()) {
            recentBox.addView(PandaUi.text(this, "لا توجد ملفات صوت أو فيديو حديثة.", 12.5f, PandaUi.SUB))
            return
        }
        for (it in recent) recentBox.addView(VoiceRows.row(this, it) {
            VoiceRows.toggle(this, it) { e -> runOnUiThread { Toast.makeText(this, e, Toast.LENGTH_LONG).show() } }
        })
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == 92) loadRecent()
    }

    override fun onResume() {
        super.onResume()
        MicBridge.onState = { runOnUiThread { refresh() } }
        handler.post(poll)
        refresh()
        if (MicBridge.overlayOn(this) && android.provider.Settings.canDrawOverlays(this)) syncService()
        if (::recentBox.isInitialized) loadRecent()
    }

    override fun onPause() {
        handler.removeCallbacks(poll)
        super.onPause()
    }

    private fun toggle() {
        if (busy) return
        if (MicBridge.enabled) { MicBridge.disable(this); refresh(); return }
        busy = true
        stateSub.text = "جارٍ التفعيل…"
        Thread {
            val e = MicBridge.enable(applicationContext)
            runOnUiThread {
                busy = false
                if (e.isNotEmpty()) Toast.makeText(this, e, Toast.LENGTH_LONG).show()
                refresh()
            }
        }.start()
    }

    private fun showStatus(s: String) {
        val m = s.split(";").associate { val k = it.substringBefore("="); k to it.substringAfter("=", "") }
        val rec = m["recorders"]?.toIntOrNull() ?: -1
        val real = m["realmic"] == "true"
        val note = m["note"] ?: ""
        stateSub.text = buildString {
            append(if (rec > 0) "يسجّل الآن: $rec تطبيق" else "لا يوجد تطبيق يسجّل حاليًا")
            append(if (real) " • صوتك الحقيقي ممزوج" else " • المقطع فقط")
            if (note.isNotEmpty()) append("\n").append(note)
        }
    }

    private fun refresh() {
        val on = MicBridge.enabled
        dot.color = if (on) PandaUi.C_GREEN else 0xFF9CA3AF.toInt()
        dot.pulsing = on
        stateTitle.text = if (on) "المايك الافتراضي مفعّل" else "المايك الافتراضي متوقف"
        if (!on) stateSub.text = if (MicBridge.lastMsg.isNotEmpty()) MicBridge.lastMsg else "فعّله ثم شغّل أي مقطع"
        ((mainBtn.getChildAt(1)) as? TextView)?.text = if (on) "إيقاف المايك الافتراضي" else "تفعيل المايك الافتراضي"
        val p = MicBridge.playing
        nowText.text = when {
            p == null -> ""
            MicBridge.paused -> "متوقف مؤقتًا: $p"
            else -> "يُشغَّل الآن: $p"
        }
        if (::recentBox.isInitialized) renderRecent()
        listBox.removeAllViews()
        val items = MicBridge.items(this)
        if (items.isEmpty()) {
            listBox.addView(PandaUi.text(this, "لا توجد مقاطع بعد. أضف ملفًا من الزر أدناه.", 12.5f, PandaUi.SUB)
                .apply { setPadding(0, 0, 0, dp(8)) })
        }
        for (it in items) {
            val r = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
            val isPlaying = MicBridge.playing == it.name
            r.addView(PandaUi.iconBox(this, if (isPlaying) Ic.STOP else Ic.PLAY, if (isPlaying) PandaUi.C_RED else PandaUi.C_GREEN, 40, 20, 12))
            r.addView(PandaUi.text(this, it.name, 14f, PandaUi.INK, isPlaying).apply {
                maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END; setPadding(dp(12), 0, dp(8), 0)
            }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            r.addView(PandaUi.iconButton(this, Ic.TRASH, PandaUi.SUB, 40) {
                val l = MicBridge.items(this); l.removeAll { x -> x.uri == it.uri }; MicBridge.saveItems(this, l); refresh()
            })
            r.setPadding(0, dp(6), 0, dp(6))
            r.isClickable = true
            val item = it
            r.setOnClickListener {
                if (MicBridge.playing == item.name) { MicBridge.stopPlay(); return@setOnClickListener }
                Thread {
                    val e = MicBridge.play(applicationContext, item)
                    if (e.isNotEmpty()) runOnUiThread { Toast.makeText(this, e, Toast.LENGTH_LONG).show() }
                }.start()
            }
            listBox.addView(r)
        }
    }

    private fun pick() {
        val i = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "*/*"
            putExtra(Intent.EXTRA_MIME_TYPES, arrayOf("audio/*", "video/*"))
            putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
        }
        startActivityForResult(i, 91)
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != 91 || resultCode != RESULT_OK || data == null) return
        val uris = ArrayList<android.net.Uri>()
        data.data?.let { uris += it }
        data.clipData?.let { c -> for (k in 0 until c.itemCount) uris += c.getItemAt(k).uri }
        val l = MicBridge.items(this)
        for (u in uris) {
            try { contentResolver.takePersistableUriPermission(u, Intent.FLAG_GRANT_READ_URI_PERMISSION) } catch (_: Throwable) { }
            var name = u.lastPathSegment ?: "مقطع"
            try {
                contentResolver.query(u, null, null, null, null)?.use { c ->
                    if (c.moveToFirst()) {
                        val ix = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                        if (ix >= 0) name = c.getString(ix)
                    }
                }
            } catch (_: Throwable) { }
            if (l.none { it.uri == u.toString() }) l += MicBridge.Item(name, u.toString())
        }
        MicBridge.saveItems(this, l)
        refresh()
    }
}
