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

    private val BG = Color.parseColor("#0E1320")
    private val CARD = Color.parseColor("#151C2E")
    private val TEAL = Color.parseColor("#2DD4BF")
    private val MUTED = 0xFF9AA7BD.toInt()

    private fun card(title: String, sub: String? = null): LinearLayout {
        val c = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(16))
            background = GradientDrawable().apply { setColor(CARD); cornerRadius = dp(20).toFloat() }
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(14) }
        }
        c.addView(TextView(this).apply {
            text = title
            textSize = 17f
            setTextColor(Color.WHITE)
            setTypeface(typeface, Typeface.BOLD)
        })
        if (sub != null) c.addView(TextView(this).apply {
            text = sub
            textSize = 13f
            setTextColor(MUTED)
            setPadding(0, dp(2), 0, dp(4))
        })
        return c
    }

    private fun btn(label: String, accent: Boolean = false, onClick: (Button) -> Unit): Button =
        Button(this).apply {
            text = label
            isAllCaps = false
            textSize = 15f
            stateListAnimator = null
            setTextColor(if (accent) Color.parseColor("#04302B") else Color.WHITE)
            background = GradientDrawable().apply {
                cornerRadius = dp(14).toFloat()
                setColor(if (accent) TEAL else Color.parseColor("#1F2A44"))
            }
            setPadding(dp(16), dp(14), dp(16), dp(14))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(8) }
            setOnClickListener { onClick(this) }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = BG
        window.navigationBarColor = BG

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(36), dp(16), dp(28))
            setBackgroundColor(BG)
        }

        // الرأس: الشعار والعنوان
        root.addView(LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(ImageView(this@MainActivity).apply {
                setImageResource(R.drawable.ic_logo)
                layoutParams = LinearLayout.LayoutParams(dp(64), dp(64))
            })
            addView(LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(14), 0, 0, 0)
                addView(TextView(this@MainActivity).apply {
                    text = "جسر الصوت"
                    textSize = 26f
                    setTextColor(Color.WHITE)
                    setTypeface(typeface, Typeface.BOLD)
                })
                addView(TextView(this@MainActivity).apply {
                    text = "الصورة على الشاشة الكبيرة والصوت من التابلت"
                    textSize = 13f
                    setTextColor(MUTED)
                })
            })
        })

        // الصوت
        val audio = card("الصوت", "يحوّل صوت التطبيقات إلى سماعات التابلت.")
        toggle = btn("تشغيل", true) { onToggle() }.apply { textSize = 17f }
        audio.addView(toggle)
        val gainLabel = TextView(this).apply {
            textSize = 14f
            setTextColor(Color.WHITE)
            setPadding(0, dp(14), 0, 0)
        }
        val gainBar = SeekBar(this).apply {
            max = ((AudioBridgeService.MAX_GAIN - 0.5f) * 100).toInt() // التضخيم = (التقدم + 50) / 100
            progress = (AudioBridgeService.loadGain(this@MainActivity) * 100).toInt() - 50
            gainLabel.text = "تضخيم الصوت: ${(progress + 50)}%"
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar, p: Int, fromUser: Boolean) {
                    gainLabel.text = "تضخيم الصوت: ${p + 50}%"
                    if (fromUser) AudioBridgeService.setGain(this@MainActivity, (p + 50) / 100f)
                }

                override fun onStartTrackingTouch(sb: SeekBar) {}
                override fun onStopTrackingTouch(sb: SeekBar) {}
            })
        }
        fun outLabel() = when (AudioBridgeService.loadOut(this)) {
            "speaker" -> "مخرج الصوت: سماعة التابلت دائمًا"
            else -> "مخرج الصوت: تلقائي (سماعة سلكية/USB إن وُجدت)"
        }
        audio.addView(btn(outLabel()) { b ->
            AudioBridgeService.setOut(
                this, if (AudioBridgeService.loadOut(this) == "speaker") "auto" else "speaker"
            )
            b.text = outLabel()
        })
        audio.addView(gainLabel)
        audio.addView(gainBar)
        audio.addView(btn("تضخيم خاص بكل تطبيق") { showAppGains(gainBar) })
        root.addView(audio)

        // العرض
        val show = card("العرض على الشاشة الكبيرة", "افتح تطبيقاتك وتحكّم بها باللمس.")
        show.addView(btn("فتح شاشة العرض: لمس مباشر بملء الشاشة (Shizuku)", true) {
            startActivity(Intent(this, GameActivity::class.java))
        })
        show.addView(btn("مساحة العمل: عدة تطبيقات وتقسيم الشاشة") {
            startActivity(Intent(this, WorkspaceActivity::class.java))
        })
        fun followLabel() = if (TouchpadService.isFollowEnabled(this))
            "المتابعة التلقائية: مفعّلة ✓ (اضغط للإيقاف)" else "المتابعة التلقائية: متوقفة (اضغط للتشغيل)"
        show.addView(btn(followLabel()) { b ->
            if (TouchpadService.instance == null) {
                statusView.text = "فعّل «جسر الصوت» في إعدادات إمكانية الوصول أولًا ثم ارجع."
                startActivity(Intent(android.provider.Settings.ACTION_ACCESSIBILITY_SETTINGS))
            } else {
                TouchpadService.setFollowEnabled(this, !TouchpadService.isFollowEnabled(this))
                b.text = followLabel()
            }
        })
        show.addView(btn("اختيار تطبيق وفتحه على الشاشة الخارجية") { showAppPicker() })
        show.addView(btn("فتح آخر تطبيق استخدمته مباشرة") {
            val pkg = TouchpadService.instance?.lastApp
            if (pkg == null) {
                statusView.text = "لا يوجد تطبيق سابق. فعّل «جسر الصوت» في إمكانية الوصول، " +
                    "افتح التطبيق على التابلت ثم ارجع. أو استعمل زر «آخر تطبيق» داخل وضع العرض."
            } else {
                launchOnExternal(packageManager.getLaunchIntentForPackage(pkg))
            }
        })
        root.addView(show)

        // أدوات
        val tools = card("أدوات سريعة")
        tools.addView(btn("لوحة اللمس للتحكم بالماوس") {
            if (TouchpadService.instance == null) {
                statusView.text = "فعّل «جسر الصوت» في إعدادات إمكانية الوصول أولًا. " +
                    "إن كان الخيار رماديًا: الإعدادات ← التطبيقات ← جسر الصوت ← ⋮ ← السماح بالإعدادات المقيدة."
                startActivity(Intent(android.provider.Settings.ACTION_ACCESSIBILITY_SETTINGS))
            } else {
                startActivity(Intent(this, TouchpadActivity::class.java))
            }
        })
        tools.addView(btn("ربط اليد والكيبورد والماوس باللمس") {
            startActivity(Intent(this, MapperActivity::class.java))
        })
        tools.addView(btn("تشخيص المشاكل (يفحص كل شيء ويقترح الحل)") {
            startActivity(Intent(this, DiagnosticsActivity::class.java))
        })
        tools.addView(btn("فتح يوتيوب على الشاشة الخارجية") {
            launchOnExternal(packageManager.getLaunchIntentForPackage("com.google.android.youtube"))
        })
        tools.addView(btn("فتح المتصفح على الشاشة الخارجية") {
            launchOnExternal(Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_BROWSER))
        })
        root.addView(tools)

        // الحالة
        val st = card("الحالة")
        statusView = TextView(this).apply {
            textSize = 15f
            setTextColor(TEAL)
            setPadding(0, dp(6), 0, dp(4))
        }
        displayView = TextView(this).apply {
            textSize = 13f
            setTextColor(MUTED)
        }
        st.addView(statusView)
        st.addView(displayView)
        root.addView(st)

        root.addView(TextView(this).apply {
            text = "ملاحظات:\n" +
                "• وصّل الشاشة أولًا ثم شغّل الجسر.\n" +
                "• ارفع مستوى صوت الوسائط من أزرار الجهاز.\n" +
                "• بعض التطبيقات المحمية لا تسمح بالتقاط صوتها.\n" +
                "• لتفادي إيقاف HyperOS للخدمة: الإعدادات ← التطبيقات ← جسر الصوت ← " +
                "توفير البطارية ← بدون قيود."
            textSize = 12f
            setTextColor(MUTED)
            setPadding(dp(4), dp(18), dp(4), 0)
        })

        // يتكيّف مع كل الشاشات: عرض أقصى مريح على الشاشات الكبيرة، وكامل العرض على الهواتف
        val maxW = dp(640)
        val screenW = resources.displayMetrics.widthPixels
        setContentView(ScrollView(this).apply {
            setBackgroundColor(BG)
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
        toggle.text = if (AudioBridgeService.running) "إيقاف" else "تشغيل"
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
