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
import android.view.ViewGroup
import android.widget.Button
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView

class MainActivity : Activity() {

    private companion object {
        const val REQ_PERMISSIONS = 10
        const val REQ_PROJECTION = 11
    }

    private lateinit var statusView: TextView
    private lateinit var toggle: Button
    private lateinit var displayView: TextView

    private fun followSub() =
        if (TouchpadService.isFollowEnabled(this)) "مفعّلة ✓ — اضغط للإيقاف" else "متوقفة — اضغط للتشغيل"

    private fun card(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(16), dp(16), dp(16), dp(16))
        background = Ui.rounded(Ui.CARD, dp(22).toFloat(), Ui.withAlpha(Ui.TEAL, 60), dp(1))
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(6) }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = Ui.BG
        window.navigationBarColor = Ui.BG

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(34), dp(14), dp(28))
            setBackgroundColor(Ui.BG)
        }

        // ---- الرأس: شعار + اسم + حالة ----
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(16), dp(16), dp(16))
            background = GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                intArrayOf(Color.parseColor("#0F766E"), Color.parseColor("#1E3A8A"))
            ).apply { cornerRadius = dp(24).toFloat() }
        }
        header.addView(ImageView(this).apply {
            setImageResource(R.drawable.ic_logo)
            layoutParams = LinearLayout.LayoutParams(dp(60), dp(60))
        })
        header.addView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), 0, 0, 0)
            addView(TextView(context).apply {
                text = "جسر الصوت"
                textSize = 25f
                setTextColor(Color.WHITE)
                setTypeface(typeface, Typeface.BOLD)
            })
            statusView = TextView(context).apply {
                text = "جاهز"
                textSize = 12.5f
                setTextColor(Color.parseColor("#D1FAE5"))
                setPadding(0, dp(2), 0, 0)
            }
            addView(statusView)
        })
        root.addView(header)

        // ---- الصوت ----
        root.addView(Ui.section(this, "🔊  الصوت"))
        val audio = card()
        toggle = Button(this).apply {
            textSize = 17f
            setPadding(dp(16), dp(14), dp(16), dp(14))
            setOnClickListener { onToggle() }
        }
        Ui.styleButton(toggle, Ui.TEAL, true, 16)
        audio.addView(toggle, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        val gainLabel = TextView(this).apply {
            textSize = 13.5f
            setTextColor(Color.WHITE)
            setPadding(0, dp(16), 0, dp(2))
        }
        val gainBar = SeekBar(this).apply {
            max = ((AudioBridgeService.MAX_GAIN - 0.5f) * 100).toInt() // التضخيم = (التقدم + 50) / 100
            progress = (AudioBridgeService.loadGain(this@MainActivity) * 100).toInt() - 50
            gainLabel.text = "تضخيم الصوت: ${(progress + 50)}%"
            progressTintList = android.content.res.ColorStateList.valueOf(Ui.TEAL)
            thumbTintList = android.content.res.ColorStateList.valueOf(Ui.TEAL)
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
        audio.addView(Button(this).apply {
            text = "تضخيم خاص بكل تطبيق"
            textSize = 13.5f
            Ui.styleButton(this, Ui.TEAL, false)
            setOnClickListener { showAppGains(gainBar) }
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            .apply { topMargin = dp(10) })
        root.addView(audio)

        // ---- العرض ----
        root.addView(Ui.section(this, "🖥  العرض على الشاشة الكبيرة", Ui.BLUE))
        val follow = Ui.tile(this, "🔄", "المتابعة التلقائية", followSub(), Ui.AMBER) {}
        follow.view.setOnClickListener {
            if (TouchpadService.instance == null) {
                statusView.text = "فعّل «جسر الصوت» في إمكانية الوصول أولًا"
                startActivity(Intent(android.provider.Settings.ACTION_ACCESSIBILITY_SETTINGS))
            } else {
                TouchpadService.setFollowEnabled(this, !TouchpadService.isFollowEnabled(this))
                follow.subtitle.text = followSub()
            }
        }
        root.addView(
            Ui.grid(
                this, listOf(
                    Ui.tile(this, "🎮", "شاشة العرض", "لمس مباشر بملء الشاشة", Ui.TEAL) {
                        startActivity(Intent(this, GameActivity::class.java))
                    }.view,
                    Ui.tile(this, "🪟", "مساحة العمل", "عدة تطبيقات وتقسيم", Ui.VIOLET) {
                        startActivity(Intent(this, WorkspaceActivity::class.java))
                    }.view,
                    follow.view,
                    Ui.tile(this, "⏮", "آخر تطبيق", "افتحه مباشرة", Ui.BLUE) {
                        val pkg = TouchpadService.instance?.lastApp
                        if (pkg == null) {
                            statusView.text = "لا يوجد تطبيق سابق. فعّل إمكانية الوصول وافتح تطبيقًا ثم ارجع."
                        } else {
                            launchOnExternal(packageManager.getLaunchIntentForPackage(pkg))
                        }
                    }.view,
                    Ui.tile(this, "📱", "اختيار تطبيق", "من القائمة مع بحث", Ui.PINK) { showAppPicker() }.view,
                    Ui.tile(this, "🕹", "ربط الأزرار", "يد وكيبورد وماوس", Ui.AMBER) {
                        startActivity(Intent(this, MapperActivity::class.java))
                    }.view
                )
            )
        )

        // ---- أدوات ----
        root.addView(Ui.section(this, "🧰  أدوات سريعة", Ui.PINK))
        root.addView(
            Ui.grid(
                this, listOf(
                    Ui.tile(this, "🖱", "لوحة اللمس", "تحكم بالماوس", Ui.BLUE) {
                        if (TouchpadService.instance == null) {
                            statusView.text = "فعّل «جسر الصوت» في إعدادات إمكانية الوصول أولًا. " +
                                "إن كان رماديًا: التطبيقات ← جسر الصوت ← ⋮ ← السماح بالإعدادات المقيدة."
                            startActivity(Intent(android.provider.Settings.ACTION_ACCESSIBILITY_SETTINGS))
                        } else {
                            startActivity(Intent(this, TouchpadActivity::class.java))
                        }
                    }.view,
                    Ui.tile(this, "🩺", "التشخيص", "افحص كل شيء", Ui.GREEN) {
                        startActivity(Intent(this, DiagnosticsActivity::class.java))
                    }.view,
                    Ui.tile(this, "▶", "يوتيوب", "على الشاشة الكبيرة", Ui.RED) {
                        launchOnExternal(packageManager.getLaunchIntentForPackage("com.google.android.youtube"))
                    }.view,
                    Ui.tile(this, "🌐", "المتصفح", "على الشاشة الكبيرة", Ui.BLUE) {
                        launchOnExternal(Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_BROWSER))
                    }.view
                )
            )
        )

        // ---- الحالة ----
        root.addView(Ui.section(this, "📡  الحالة", Ui.GREEN))
        val st = card()
        displayView = TextView(this).apply {
            textSize = 13f
            setTextColor(Ui.MUTED)
        }
        st.addView(displayView)
        root.addView(st)

        root.addView(TextView(this).apply {
            text = "• وصّل الشاشة أولًا ثم شغّل الجسر.\n" +
                "• ارفع مستوى صوت الوسائط من أزرار الجهاز.\n" +
                "• بعض التطبيقات المحمية لا تسمح بالتقاط صوتها.\n" +
                "• لتفادي إيقاف HyperOS للخدمة: الإعدادات ← التطبيقات ← جسر الصوت ← توفير البطارية ← بدون قيود."
            textSize = 11.5f
            setTextColor(Ui.MUTED)
            setPadding(dp(6), dp(16), dp(6), 0)
        })

        // يتكيّف مع كل الشاشات: عرض أقصى مريح على الشاشات الكبيرة، وكامل العرض على الهواتف
        val maxW = dp(680)
        val screenW = resources.displayMetrics.widthPixels
        setContentView(ScrollView(this).apply {
            setBackgroundColor(Ui.BG)
            addView(
                root,
                android.widget.FrameLayout.LayoutParams(minOf(maxW, screenW), ViewGroup.LayoutParams.WRAP_CONTENT)
                    .apply { gravity = Gravity.CENTER_HORIZONTAL }
            )
        })
    }

    override fun onResume() {
        super.onResume()
        AudioBridgeService.onStatusChanged = { s -> runOnUiThread { render(s) } }
        render(AudioBridgeService.status)
        refreshDisplayInfo()
    }

    override fun onPause() {
        AudioBridgeService.onStatusChanged = null
        super.onPause()
    }

    private fun render(status: String) {
        statusView.text = status
        toggle.text = if (AudioBridgeService.running) "⏹  إيقاف الجسر" else "▶  تشغيل الجسر"
        Ui.styleButton(toggle, if (AudioBridgeService.running) Ui.RED else Ui.TEAL, true, 16)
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
