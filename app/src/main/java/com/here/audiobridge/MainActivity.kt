package com.here.audiobridge

import android.Manifest
import android.app.Activity
import android.app.ActivityOptions
import android.app.AlertDialog
import android.graphics.Point
import android.graphics.Rect
import android.content.Context
import android.hardware.display.DisplayManager
import android.net.Uri
import android.view.Display
import android.content.Intent
import android.content.pm.PackageManager
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast

class MainActivity : Activity() {

    private companion object {
        const val REQ_PERMISSIONS = 10
        const val REQ_PROJECTION = 11
        const val REQ_SHIZUKU = 12
    }

    private lateinit var statusView: TextView
    private lateinit var toggle: Button
    private lateinit var displayView: TextView
    private lateinit var gamesBox: LinearLayout
    private lateinit var devRow: StatusRow
    private lateinit var shzRow: StatusRow
    private lateinit var extRow: StatusRow
    private val handler = android.os.Handler(android.os.Looper.getMainLooper())
    private lateinit var updateCard: UpdateCard

    private val prefs by lazy { getSharedPreferences("audiobridge", Context.MODE_PRIVATE) }

    private fun followSub() =
        if (TouchpadService.isFollowEnabled(this)) "مفعّلة — اضغط للإيقاف" else "متوقفة — اضغط للتشغيل"

    private class StatusRow(val view: LinearLayout, val value: TextView, val dot: View)

    private fun card(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(16), dp(14), dp(16), dp(14))
        background = Ui.rounded(Color.WHITE, dp(20).toFloat(), PandaUi.LINE, dp(1))
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(6) }
    }

    private fun sectionTitle(t: String, ic: Ic) = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(4), dp(22), 0, dp(8))
        addView(PandaUi.iconView(this@MainActivity, ic, PandaUi.C_ORANGE, 20))
        addView(PandaUi.text(this@MainActivity, t, 16f, PandaUi.INK, true).apply { setPadding(dp(8), 0, 0, 0) })
    }

    /** بلاطة بيضاء بأسلوب Panda: أيقونة ملوّنة + عنوان + سطر صغير. */
    private class PTile(val view: LinearLayout, val subtitle: TextView)

    private fun pTile(ic: Ic, title: String, sub: String, accent: Int, onClick: () -> Unit): PTile {
        val icon = PandaUi.iconBox(this, ic, accent, 46, 24, 15)
        val t = PandaUi.text(this, title, 14.5f, PandaUi.INK, true).apply { setPadding(0, dp(10), 0, 0) }
        val s = PandaUi.text(this, sub, 11.5f, PandaUi.SUB).apply { setPadding(0, dp(2), 0, 0) }
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(16), dp(16), dp(16))
            background = Ui.ripple(Ui.rounded(Color.WHITE, dp(20).toFloat(), PandaUi.LINE, dp(1)), accent)
            isClickable = true
            setOnClickListener { onClick() }
            addView(icon); addView(t); addView(s)
        }
        return PTile(box, s)
    }

    private fun statusRow(ic: Ic, title: String, onClick: () -> Unit): StatusRow {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(10), 0, dp(10))
            isClickable = true
            setOnClickListener { onClick() }
        }
        row.addView(PandaUi.iconBox(this, ic, PandaUi.C_ORANGE, 42, 22, 13))
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(12), 0, dp(8), 0) }
        col.addView(PandaUi.text(this, title, 14.5f, PandaUi.INK, true))
        val v = PandaUi.text(this, "…", 12f, PandaUi.SUB)
        col.addView(v)
        row.addView(col, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        val dot = View(this).apply { background = Ui.rounded(0xFF9CA3AF.toInt(), dp(6).toFloat()) }
        row.addView(dot, LinearLayout.LayoutParams(dp(12), dp(12)))
        return StatusRow(row, v, dot)
    }

    private fun setDot(r: StatusRow, ok: Boolean) {
        r.dot.background = Ui.rounded(if (ok) PandaUi.C_GREEN else 0xFFEF4444.toInt(), dp(6).toFloat())
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = PandaUi.ORANGE
        window.navigationBarColor = PandaUi.BG

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(0), dp(14), dp(28))
            setBackgroundColor(PandaUi.BG)
        }

        // ---- الرأس البرتقالي ----
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(18), dp(40), dp(14), dp(20))
            background = GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                intArrayOf(Color.parseColor("#E5233A"), Color.parseColor("#A8101F"))
            ).apply { cornerRadii = floatArrayOf(0f, 0f, 0f, 0f, dp(26).toFloat(), dp(26).toFloat(), dp(26).toFloat(), dp(26).toFloat()) }
        }
        header.addView(ImageView(this).apply {
            setImageResource(R.drawable.ic_logo)
            background = Ui.rounded(Color.WHITE, dp(18).toFloat())
            setPadding(dp(5), dp(5), dp(5), dp(5))
            layoutParams = LinearLayout.LayoutParams(dp(60), dp(60))
        })
        header.addView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), 0, 0, 0)
            addView(TextView(context).apply {
                text = "جسر الصوت"
                textSize = 24f
                setTextColor(Color.WHITE)
                setTypeface(typeface, Typeface.BOLD)
            })
            statusView = TextView(context).apply {
                text = "جاهز"
                textSize = 12.5f
                setTextColor(Color.parseColor("#FFE3E6"))
                setPadding(0, dp(2), 0, 0)
            }
            addView(statusView)
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        header.addView(android.widget.FrameLayout(this).apply {
            background = Ui.rounded(0x33FFFFFF, dp(22).toFloat())
            addView(android.widget.ImageView(context).apply { setImageDrawable(Icons.drawable(context, Ic.GEAR, Color.WHITE, 22)) },
                android.widget.FrameLayout.LayoutParams(dp(22), dp(22), Gravity.CENTER))
            setOnClickListener {
                MapperSettingsDialog.show(this@MainActivity, onCalibrate = {
                    startActivity(Intent(this@MainActivity, CalibrationActivity::class.java))
                })
            }
        }, LinearLayout.LayoutParams(dp(44), dp(44)))
        root.addView(header, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        updateCard = UpdateCard(this)
        val home = PandaUi.column(this)
        val display = PandaUi.column(this)
        val tools = PandaUi.column(this)
        val more = PandaUi.column(this)
        val gcols = if (minOf(dp(680), resources.displayMetrics.widthPixels) >= dp(560)) 3 else 2
        pages = listOf(home, display, tools, more)
        root.addView(buildTabBar())
        for (pg in pages) root.addView(pg)
        updateCard.onAttention = { a -> attention = a; refreshTabLabels() }

        // ---- التحديث التلقائي ----
        more.addView(updateCard.view)

        // ---- الحالة: أجهزة / Shizuku / الشاشة ----
        val st = card()
        devRow = statusRow(Ic.GAMEPAD, "الأجهزة المتصلة (يد/كيبورد/ماوس)") {
            startActivity(Intent(this, CalibrationActivity::class.java))
        }
        shzRow = statusRow(Ic.BOLT, "التفعيل عبر Shizuku") { askShizuku() }
        extRow = statusRow(Ic.SCREEN, "الشاشة الخارجية") { startActivity(Intent(this, DiagnosticsActivity::class.java)) }
        st.addView(devRow.view); st.addView(PandaUi.divider(this))
        st.addView(shzRow.view); st.addView(PandaUi.divider(this))
        st.addView(extRow.view)
        home.addView(st)

        // ---- ألعابي ----
        home.addView(sectionTitle("ألعابي", Ic.TARGET))
        val gc = card()
        gamesBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        gc.addView(gamesBox)
        gc.addView(PandaUi.text(this, "اضغط للتشغيل على الشاشة الكبيرة  •  اضغط مطولًا للخيارات", 10.5f, PandaUi.SUB).apply { gravity = Gravity.CENTER; setPadding(0, dp(6), 0, 0) })
        home.addView(gc)
        renderGames()

        // ---- الصوت ----
        home.addView(sectionTitle("الصوت", Ic.VOLUME))
        val audio = card()
        toggle = Button(this).apply {
            textSize = 17f
            setPadding(dp(16), dp(14), dp(16), dp(14))
            setOnClickListener { onToggle() }
        }
        audio.addView(toggle, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        val gainLabel = PandaUi.text(this, "", 13.5f).apply { setPadding(0, dp(16), 0, dp(2)) }
        val gainBar = SeekBar(this).apply {
            max = ((AudioBridgeService.MAX_GAIN - 0.5f) * 100).toInt() // التضخيم = (التقدم + 50) / 100
            progress = (AudioBridgeService.loadGain(this@MainActivity) * 100).toInt() - 50
            gainLabel.text = "تضخيم الصوت: ${(progress + 50)}%"
            progressTintList = android.content.res.ColorStateList.valueOf(PandaUi.ORANGE)
            thumbTintList = android.content.res.ColorStateList.valueOf(PandaUi.ORANGE)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar, p: Int, fromUser: Boolean) {
                    gainLabel.text = "تضخيم الصوت: ${p + 50}%"
                    if (fromUser) AudioBridgeService.setGain(this@MainActivity, (p + 50) / 100f)
                }

                override fun onStartTrackingTouch(sb: SeekBar) {}
                override fun onStopTrackingTouch(sb: SeekBar) {}
            })
        }
        audio.addView(gainLabel)
        audio.addView(gainBar)
        audio.addView(PandaUi.chip(this, "تضخيم خاص بكل تطبيق") { showAppGains(gainBar) },
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(10) })
        home.addView(audio)

        // ---- العرض ----
        display.addView(sectionTitle("العرض على الشاشة الكبيرة", Ic.SCREEN))
        val follow = pTile(Ic.SYNC, "المتابعة التلقائية", followSub(), PandaUi.C_AMBER) {}
        follow.view.setOnClickListener {
            if (TouchpadService.instance == null) {
                statusView.text = "فعّل «جسر الصوت» في إمكانية الوصول أولًا"
                startActivity(Intent(android.provider.Settings.ACTION_ACCESSIBILITY_SETTINGS))
            } else {
                TouchpadService.setFollowEnabled(this, !TouchpadService.isFollowEnabled(this))
                follow.subtitle.text = followSub()
            }
        }
        display.addView(
            Ui.grid(
                this, listOf(
                    pTile(Ic.GAMEPAD, "شاشة العرض", "لمس مباشر بملء الشاشة", PandaUi.C_TEAL) {
                        startActivity(Intent(this, GameActivity::class.java))
                    }.view,
                    pTile(Ic.WINDOWS, "مساحة العمل", "عدة تطبيقات وتقسيم", PandaUi.C_VIOLET) {
                        startActivity(Intent(this, WorkspaceActivity::class.java))
                    }.view,
                    follow.view,
                    pTile(Ic.REWIND, "آخر تطبيق", "افتحه مباشرة", PandaUi.C_BLUE) {
                        val pkg = TouchpadService.instance?.lastApp
                        if (pkg == null) {
                            statusView.text = "لا يوجد تطبيق سابق. فعّل إمكانية الوصول وافتح تطبيقًا ثم ارجع."
                        } else {
                            launchOnExternal(packageManager.getLaunchIntentForPackage(pkg))
                        }
                    }.view,
                    pTile(Ic.APPS, "اختيار تطبيق", "من القائمة مع بحث", PandaUi.C_PINK) { showAppPicker() }.view,
                    pTile(Ic.JOYSTICK, "ربط الأزرار", "يد وكيبورد وماوس", PandaUi.C_AMBER) {
                        startActivity(Intent(this, MapperActivity::class.java))
                    }.view
                ), gcols
            )
        )

        // ---- أدوات ----
        tools.addView(sectionTitle("أدوات سريعة", Ic.SLIDERS))
        tools.addView(
            Ui.grid(
                this, listOf(
                    pTile(Ic.POINTER, "لوحة اللمس", "تحكم بالماوس", PandaUi.C_BLUE) {
                        if (TouchpadService.instance == null) {
                            statusView.text = "فعّل «جسر الصوت» في إعدادات إمكانية الوصول أولًا. " +
                                "إن كان رماديًا: التطبيقات ← جسر الصوت ← ⋮ ← السماح بالإعدادات المقيدة."
                            startActivity(Intent(android.provider.Settings.ACTION_ACCESSIBILITY_SETTINGS))
                        } else {
                            startActivity(Intent(this, TouchpadActivity::class.java))
                        }
                    }.view,
                    pTile(Ic.SLIDERS, "معايرة اليد", "مركز العصي واختبار الأزرار", PandaUi.C_VIOLET) {
                        startActivity(Intent(this, CalibrationActivity::class.java))
                    }.view,
                    pTile(Ic.PULSE, "التشخيص", "افحص كل شيء", PandaUi.C_GREEN) {
                        startActivity(Intent(this, DiagnosticsActivity::class.java))
                    }.view,
                    pTile(Ic.VIDEO, "يوتيوب", "على الشاشة الكبيرة", PandaUi.C_RED) {
                        launchOnExternal(packageManager.getLaunchIntentForPackage("com.google.android.youtube"))
                    }.view,
                    pTile(Ic.GLOBE, "المتصفح", "على الشاشة الكبيرة", PandaUi.C_BLUE) {
                        launchOnExternal(Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_BROWSER))
                    }.view
                ), gcols
            )
        )

        // ---- ملاحظات ----
        more.addView(sectionTitle("ملاحظات", Ic.PULSE))
        val nt = card()
        displayView = PandaUi.text(this, "", 13f, PandaUi.SUB)
        nt.addView(displayView)
        more.addView(nt)

        more.addView(TextView(this).apply {
            text = "• وصّل الشاشة أولًا ثم شغّل الجسر.\n" +
                "• ارفع مستوى صوت الوسائط من أزرار الجهاز.\n" +
                "• بعض التطبيقات المحمية لا تسمح بالتقاط صوتها.\n" +
                "• لتفادي إيقاف HyperOS للخدمة: الإعدادات ← التطبيقات ← جسر الصوت ← توفير البطارية ← بدون قيود.\n\nالإصدار: build ${BuildConfig.BUILD_NUMBER}"
            textSize = 11.5f
            setTextColor(PandaUi.SUB)
            setPadding(dp(6), dp(16), dp(6), 0)
        })

        handler.post { handleShortcut(intent) }

        // يتكيّف مع كل الشاشات: عرض أقصى مريح على الشاشات الكبيرة، وكامل العرض على الهواتف
        val maxW = dp(680)
        val screenW = resources.displayMetrics.widthPixels
        setContentView(ScrollView(this).apply {
            setBackgroundColor(PandaUi.BG)
            addView(
                root,
                android.widget.FrameLayout.LayoutParams(minOf(maxW, screenW), ViewGroup.LayoutParams.WRAP_CONTENT)
                    .apply { gravity = Gravity.CENTER_HORIZONTAL }
            )
        })
    }

    // ---------- ألعابي ----------

    private fun games(): MutableList<String> {
        val out = ArrayList<String>()
        try {
            val a = org.json.JSONArray(prefs.getString("my_games", "[]"))
            for (i in 0 until a.length()) out += a.getString(i)
        } catch (_: Exception) {
        }
        return out
    }

    private fun saveGames(l: List<String>) {
        prefs.edit().putString("my_games", org.json.JSONArray(l).toString()).apply()
    }

    private fun renderGames() {
        gamesBox.removeAllViews()
        val list = games().filter { packageManager.getLaunchIntentForPackage(it) != null }
        val cells = ArrayList<View>()
        for (pkg in list) cells += gameCell(pkg)
        cells += gameTile(
            iconView = android.widget.FrameLayout(this).apply {
                background = Ui.rounded(0xFFFDECEE.toInt(), dp(16).toFloat(), PandaUi.ORANGE, dp(1))
                addView(ImageView(context).apply { setImageDrawable(Icons.drawable(context, Ic.PLUS, PandaUi.C_ORANGE, 26)) },
                    android.widget.FrameLayout.LayoutParams(dp(26), dp(26), Gravity.CENTER))
            },
            name = "إضافة", sub = "", nameColor = PandaUi.SUB
        ).apply {
            setOnClickListener {
                AppPicker.pick(this@MainActivity, "أضف لعبة") { pkg ->
                    val l = games()
                    if (pkg !in l) { l += pkg; saveGames(l) }
                    renderGames()
                }
            }
        }
        val avail = minOf(dp(680), resources.displayMetrics.widthPixels) - dp(28) - dp(32)
        val cols = (avail / dp(76)).coerceIn(3, 6)
        for (chunk in cells.chunked(cols)) {
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, dp(6), 0, dp(6)) }
            for (c in chunk) row.addView(c, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            for (k in chunk.size until cols) row.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f))
            gamesBox.addView(row)
        }
    }

    /** خلية موحّدة: أيقونة 60dp + اسم + سطر ثانوي بارتفاع ثابت ليتحاذى كل شيء. */
    private fun gameTile(iconView: View, name: String, sub: String, nameColor: Int = PandaUi.INK): LinearLayout =
        LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            isClickable = true
            addView(iconView, LinearLayout.LayoutParams(dp(60), dp(60)))
            addView(PandaUi.text(context, name, 11.5f, nameColor, true).apply {
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
                gravity = Gravity.CENTER
                setPadding(dp(4), dp(6), dp(4), 0)
            }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            addView(PandaUi.text(context, if (sub.isEmpty()) " " else sub, 9.5f, PandaUi.ORANGE_DARK).apply {
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
                gravity = Gravity.CENTER
                setPadding(dp(4), 0, dp(4), 0)
            }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }

    private fun gameCell(pkg: String): View = gameTile(
        iconView = ImageView(this).apply {
            setImageDrawable(AppPicker.icon(context, pkg))
            scaleType = ImageView.ScaleType.FIT_CENTER
        },
        name = AppPicker.label(this, pkg),
        sub = prefs.getString("gp_$pkg", null) ?: ""
    ).apply {
        setOnClickListener { playGame(pkg) }
        setOnLongClickListener { gameOptions(pkg); true }
    }

    // ---------- التبويبات ----------

    private lateinit var pages: List<View>
    private val tabViews = ArrayList<TextView>()
    private val tabNames = listOf("الرئيسية", "العرض", "الأدوات", "المزيد")
    private var attention = false

    private fun buildTabBar(): View {
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(4), dp(4), dp(4), dp(4))
            background = Ui.rounded(Color.WHITE, dp(18).toFloat(), PandaUi.LINE, dp(1))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(14) }
        }
        for (i in tabNames.indices) {
            val t = PandaUi.text(this, tabNames[i], 13.5f, PandaUi.SUB, true).apply {
                gravity = Gravity.CENTER
                setPadding(0, dp(10), 0, dp(10))
                isClickable = true
                setOnClickListener { selectTab(i) }
            }
            tabViews += t
            bar.addView(t, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        }
        selectTab(prefs.getInt("home_tab", 0).coerceIn(0, tabNames.size - 1))
        return bar
    }

    private fun selectTab(i: Int) {
        prefs.edit().putInt("home_tab", i).apply()
        pages.forEachIndexed { k, p -> p.visibility = if (k == i) View.VISIBLE else View.GONE }
        for ((k, t) in tabViews.withIndex()) {
            val on = k == i
            t.setTextColor(if (on) Color.WHITE else PandaUi.SUB)
            t.background = if (on) Ui.rounded(PandaUi.ORANGE, dp(14).toFloat()) else null
        }
    }

    private fun refreshTabLabels() {
        val last = tabNames.size - 1
        if (tabViews.size > last) tabViews[last].text = if (attention) "المزيد  ●" else tabNames[last]
    }

    private fun playGame(pkg: String) {
        prefs.getString("gp_$pkg", null)?.let { Mapper.setActive(this, it); Mapper.setEnabled(this, true) }
        val msg = ExternalLauncher.launch(this, packageManager.getLaunchIntentForPackage(pkg))
        statusView.text = msg
        if (msg.startsWith("فُتح")) {
            handler.postDelayed({ startActivity(Intent(this, GameActivity::class.java)) }, 500)
        }
    }

    /** يشغّل اللعبة على الشاشة الكبيرة ثم يفتح المحرر فوق لقطة حيّة منها (ينشئ ملفًا باسم اللعبة إن لم يوجد). */
    private fun editOnGame(pkg: String) {
        var name = prefs.getString("gp_$pkg", null)
        val all = Mapper.load(this)
        if (name == null || all.none { it.name == name }) {
            name = AppPicker.label(this, pkg)
            if (all.none { it.name == name }) { all += Mapper.Profile(name); Mapper.save(this, all) }
            prefs.edit().putString("gp_$pkg", name).apply()
        }
        Mapper.setActive(this, name)
        val msg = ExternalLauncher.launch(this, packageManager.getLaunchIntentForPackage(pkg))
        statusView.text = msg
        if (!msg.startsWith("فُتح")) return
        Toast.makeText(this, "انتظر ظهور اللعبة على الشاشة الكبيرة…", Toast.LENGTH_LONG).show()
        handler.postDelayed({
            startActivity(Intent(this, MapperActivity::class.java).putExtra("profile", name))
        }, 4500)
        renderGames()
    }

    private fun gameOptions(pkg: String) {
        val body = PandaUi.column(this)
        lateinit var dlg: AlertDialog
        body.addView(PandaUi.iconChip(this, Ic.GAMEPAD, "اختيار ملف الربط لهذه اللعبة") { dlg.dismiss(); chooseGameProfile(pkg) },
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(6) })
        body.addView(PandaUi.iconChip(this, Ic.PENCIL, "تعديل الربط على اللعبة المفتوحة") { dlg.dismiss(); editOnGame(pkg) },
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(6) })
        body.addView(PandaUi.iconChip(this, Ic.TRASH, "إزالة من ألعابي", danger = true) {
            dlg.dismiss()
            saveGames(games().filter { it != pkg })
            prefs.edit().remove("gp_$pkg").apply()
            renderGames()
        })
        dlg = PandaUi.dialog(this, AppPicker.label(this, pkg), body, ok = null, cancel = "إغلاق")
        dlg.show()
    }

    private fun chooseGameProfile(pkg: String) {
        val body = PandaUi.column(this)
        lateinit var dlg: AlertDialog
        val cur = prefs.getString("gp_$pkg", null)
        body.addView(PandaUi.chip(this, "بدون (الملف النشط الحالي)", cur == null) {
            prefs.edit().remove("gp_$pkg").apply(); dlg.dismiss(); renderGames()
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(6) })
        for (p in Mapper.load(this)) {
            body.addView(PandaUi.chip(this, "${p.name}  (${p.items.size})", cur == p.name) {
                prefs.edit().putString("gp_$pkg", p.name).apply(); dlg.dismiss(); renderGames()
            }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(6) })
        }
        dlg = PandaUi.dialog(this, "ملف الربط", body, ok = null, cancel = "إغلاق")
        dlg.show()
    }

    // ---------- الحالة ----------

    private fun refreshStatusRows() {
        // الأجهزة
        val names = ArrayList<String>()
        for (id in android.view.InputDevice.getDeviceIds()) {
            val d = android.view.InputDevice.getDevice(id) ?: continue
            if (d.isVirtual) continue
            val s = d.sources
            val pad = s and android.view.InputDevice.SOURCE_GAMEPAD == android.view.InputDevice.SOURCE_GAMEPAD ||
                s and android.view.InputDevice.SOURCE_JOYSTICK == android.view.InputDevice.SOURCE_JOYSTICK
            val mouse = s and android.view.InputDevice.SOURCE_MOUSE == android.view.InputDevice.SOURCE_MOUSE
            val kb = d.keyboardType == android.view.InputDevice.KEYBOARD_TYPE_ALPHABETIC
            if (pad || mouse || kb) names += d.name
        }
        devRow.value.text = if (names.isEmpty()) "لا توجد أجهزة إدخال خارجية" else names.distinct().joinToString("، ")
        setDot(devRow, names.isNotEmpty())
        // Shizuku
        val (txt, ok) = try {
            when {
                !rikka.shizuku.Shizuku.pingBinder() -> "غير مشغّل — اضغط لفتح Shizuku" to false
                rikka.shizuku.Shizuku.checkSelfPermission() != PackageManager.PERMISSION_GRANTED -> "يحتاج إذنًا — اضغط للمنح" to false
                else -> "مفعّل" to true
            }
        } catch (_: Throwable) {
            "غير متاح" to false
        }
        shzRow.value.text = txt
        setDot(shzRow, ok)
        // الشاشة الخارجية
        val ext = ExternalLauncher.externalDisplay(this)
        extRow.value.text = if (ext == null) "غير ظاهرة كشاشة مستقلة (وضع نسخ أو غير موصولة)"
        else "${ext.mode.physicalWidth}×${ext.mode.physicalHeight} @ ${ext.mode.refreshRate.toInt()}Hz"
        setDot(extRow, ext != null)
    }

    private fun askShizuku() {
        try {
            if (!rikka.shizuku.Shizuku.pingBinder()) {
                packageManager.getLaunchIntentForPackage("moe.shizuku.privileged.api")?.let { startActivity(it) }
                    ?: run { statusView.text = "Shizuku غير مثبّت" }
            } else if (rikka.shizuku.Shizuku.checkSelfPermission() != PackageManager.PERMISSION_GRANTED) {
                rikka.shizuku.Shizuku.requestPermission(REQ_SHIZUKU)
            }
        } catch (_: Throwable) {
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleShortcut(intent)
    }

    /** يدعم البلاطة السريعة واختصارات الأيقونة: do=toggle_bridge يشغّل الجسر إن كان متوقفًا. */
    private fun handleShortcut(i: Intent?) {
        if (i?.getStringExtra("do") == "toggle_bridge") {
            i.removeExtra("do")
            if (!AudioBridgeService.running) onToggle()
        }
    }

    override fun onResume() {
        super.onResume()
        AudioBridgeService.onStatusChanged = { s -> runOnUiThread { render(s) } }
        render(AudioBridgeService.status)
        refreshDisplayInfo()
        refreshStatusRows()
        renderGames()
        updateCard.onResume()
    }

    override fun onPause() {
        updateCard.onPause()
        AudioBridgeService.onStatusChanged = null
        super.onPause()
    }

    private fun render(status: String) {
        statusView.text = status
        toggle.text = if (AudioBridgeService.running) "  إيقاف الجسر" else "  تشغيل الجسر"
        toggle.setCompoundDrawablesRelativeWithIntrinsicBounds(
            Icons.drawable(this, if (AudioBridgeService.running) Ic.STOP else Ic.PLAY, Color.WHITE, 20), null, null, null
        )
        toggle.isAllCaps = false
        toggle.stateListAnimator = null
        toggle.setTextColor(Color.WHITE)
        toggle.background = Ui.ripple(
            Ui.rounded(if (AudioBridgeService.running) 0xFFEF4444.toInt() else PandaUi.ORANGE, dp(16).toFloat()), Color.WHITE
        )
    }

    private fun onToggle() {
        if (AudioBridgeService.running) {
            startService(
                Intent(this, AudioBridgeService::class.java)
                    .setAction(AudioBridgeService.ACTION_STOP)
            )
        } else {
            requestPermissionsThenProjection()
        }
    }

    private fun requestPermissionsThenProjection() {
        val needed = mutableListOf<String>()
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            needed += Manifest.permission.RECORD_AUDIO
        }
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            needed += Manifest.permission.POST_NOTIFICATIONS
        }
        if (needed.isEmpty()) {
            askProjection()
        } else {
            requestPermissions(needed.toTypedArray(), REQ_PERMISSIONS)
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onRequestPermissionsResult(
        requestCode: Int, permissions: Array<out String>, grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode != REQ_PERMISSIONS) return
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            askProjection()
        } else {
            statusView.text = "إذن تسجيل الصوت ضروري لالتقاط صوت التطبيقات"
        }
    }

    private fun askProjection() {
        val mpm = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        @Suppress("DEPRECATION")
        startActivityForResult(mpm.createScreenCaptureIntent(), REQ_PROJECTION)
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != REQ_PROJECTION) return
        if (resultCode == RESULT_OK && data != null) {
            val i = Intent(this, AudioBridgeService::class.java)
                .setAction(AudioBridgeService.ACTION_START)
                .putExtra(AudioBridgeService.EXTRA_RESULT_CODE, resultCode)
                .putExtra(AudioBridgeService.EXTRA_DATA, data)
            startForegroundService(i)
            statusView.text = "جارٍ التشغيل…"
        } else {
            statusView.text = "لم تمنح إذن الالتقاط"
        }
    }

    /** يفتح النشاط على الشاشة الخارجية إن ظهرت كشاشة مستقلة (وضع التمديد/سطح المكتب). */
    private fun launchOnExternal(intent: Intent?) {
        statusView.text = ExternalLauncher.launch(this, intent)
    }

    /** تضخيم محفوظ لكل تطبيق: يُطبَّق تلقائيًا عند فتح ذلك التطبيق. */
    private fun showAppGains(bar: SeekBar) {
        val saved = AudioBridgeService.loadAppGains(this).toList().sortedBy { it.first }
        val items = ArrayList<String>()
        items += "+ إضافة تطبيق بمستوى الشريط الحالي (${bar.progress + 50}%)"
        for ((pkg, g) in saved) items += "${AppPicker.label(this, pkg)} — ${(g * 100).toInt()}%  (اضغط للحذف)"
        AlertDialog.Builder(this).setTitle("التضخيم لكل تطبيق")
            .setItems(items.toTypedArray()) { _, i ->
                if (i == 0) {
                    AppPicker.pick(this, "اختر التطبيق") { pkg ->
                        AudioBridgeService.setAppGain(this, pkg, (bar.progress + 50) / 100f)
                        statusView.text = "حُفظ ${bar.progress + 50}% لـ ${AppPicker.label(this, pkg)}. " +
                            "يتطلب تفعيل «جسر الصوت» في إمكانية الوصول لمعرفة التطبيق الحالي."
                    }
                } else {
                    AudioBridgeService.setAppGain(this, saved[i - 1].first, null)
                }
            }.setNegativeButton("إغلاق", null).show()
    }

    private fun showAppPicker() {
        AppPicker.pick(this, "اختر تطبيقًا") { pkg -> launchOnExternal(packageManager.getLaunchIntentForPackage(pkg)) }
    }

    private fun refreshDisplayInfo() {
        val dm = getSystemService(Context.DISPLAY_SERVICE) as DisplayManager
        val ext = dm.displays.firstOrNull { it.displayId != Display.DEFAULT_DISPLAY }
        displayView.text = if (ext == null) {
            "الشاشة الخارجية: غير ظاهرة كشاشة مستقلة (وضع نسخ أو غير موصولة)"
        } else {
            val m = ext.mode
            "الشاشة الخارجية: ${m.physicalWidth}×${m.physicalHeight} @ ${m.refreshRate.toInt()}Hz"
        }
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
}
