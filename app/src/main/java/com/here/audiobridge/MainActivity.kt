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
import android.widget.Button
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

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val pad = dp(20)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad * 2, pad, pad)
            gravity = Gravity.CENTER_HORIZONTAL
        }

        root.addView(TextView(this).apply {
            text = "جسر الصوت"
            textSize = 28f
            gravity = Gravity.CENTER
        })

        root.addView(TextView(this).apply {
            text = "يحوّل صوت التطبيقات إلى سماعات التابلت بينما الصورة على الشاشة الخارجية."
            textSize = 15f
            gravity = Gravity.CENTER
            setPadding(0, dp(12), 0, dp(24))
        })

        toggle = Button(this).apply {
            textSize = 18f
            setOnClickListener { onToggle() }
        }
        root.addView(toggle)

        val gainLabel = TextView(this).apply {
            textSize = 15f
            gravity = Gravity.CENTER
            setPadding(0, dp(16), 0, 0)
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
        root.addView(gainLabel)
        root.addView(gainBar)

        root.addView(Button(this).apply {
            text = "اختيار أي تطبيق وفتحه على الشاشة الخارجية"
            setOnClickListener { showAppPicker() }
        })
        root.addView(Button(this).apply {
            fun label() = if (TouchpadService.isFollowEnabled(context))
                "المتابعة التلقائية: مفعّلة (اضغط للإيقاف)" else "المتابعة التلقائية: متوقفة (اضغط للتشغيل)"
            text = label()
            setOnClickListener {
                if (TouchpadService.instance == null) {
                    statusView.text = "فعّل «جسر الصوت» في إعدادات إمكانية الوصول أولًا ثم ارجع."
                    startActivity(Intent(android.provider.Settings.ACTION_ACCESSIBILITY_SETTINGS))
                } else {
                    TouchpadService.setFollowEnabled(context, !TouchpadService.isFollowEnabled(context))
                    text = label()
                }
            }
        })
        root.addView(Button(this).apply {
            text = "فتح آخر تطبيق استخدمته على الشاشة الخارجية مباشرة"
            setOnClickListener {
                val pkg = TouchpadService.instance?.lastApp
                if (pkg == null) {
                    statusView.text = "لا يوجد تطبيق سابق. فعّل «جسر الصوت» في إمكانية الوصول، " +
                        "افتح التطبيق على التابلت ثم ارجع. أو استعمل زر «آخر تطبيق» داخل وضع العرض."
                } else {
                    launchOnExternal(packageManager.getLaunchIntentForPackage(pkg))
                }
            }
        })
        root.addView(Button(this).apply {
            text = "فتح شاشة العرض: لمس مباشر متعدد الأصابع بملء الشاشة (يتطلب Shizuku)"
            setOnClickListener { startActivity(Intent(this@MainActivity, GameActivity::class.java)) }
        })
        root.addView(Button(this).apply {
            text = "لوحة اللمس للتحكم بالشاشة الخارجية"
            setOnClickListener {
                if (TouchpadService.instance == null) {
                    statusView.text = "فعّل «جسر الصوت» في إعدادات إمكانية الوصول أولًا. " +
                        "إن كان الخيار رماديًا: الإعدادات ← التطبيقات ← جسر الصوت ← ⋮ ← السماح بالإعدادات المقيدة."
                    startActivity(Intent(android.provider.Settings.ACTION_ACCESSIBILITY_SETTINGS))
                } else {
                    startActivity(Intent(this@MainActivity, TouchpadActivity::class.java))
                }
            }
        })
        root.addView(Button(this).apply {
            text = "فتح يوتيوب على الشاشة الخارجية"
            setOnClickListener {
                launchOnExternal(packageManager.getLaunchIntentForPackage("com.google.android.youtube"))
            }
        })
        root.addView(Button(this).apply {
            text = "فتح المتصفح على الشاشة الخارجية"
            setOnClickListener {
                launchOnExternal(
                    Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_BROWSER)
                )
            }
        })

        statusView = TextView(this).apply {
            textSize = 16f
            gravity = Gravity.CENTER
            setPadding(0, dp(24), 0, dp(24))
        }
        root.addView(statusView)

        displayView = TextView(this).apply {
            textSize = 14f
            gravity = Gravity.CENTER
            setPadding(0, 0, 0, dp(24))
        }
        root.addView(displayView)

        root.addView(TextView(this).apply {
            text = "ملاحظات:\n" +
                "• وصّل الشاشة أولًا ثم شغّل الجسر.\n" +
                "• ارفع مستوى صوت الوسائط من أزرار الجهاز.\n" +
                "• بعض التطبيقات المحمية لا تسمح بالتقاط صوتها.\n" +
                "• لتفادي إيقاف HyperOS للخدمة: الإعدادات ← التطبيقات ← جسر الصوت ← " +
                "توفير البطارية ← بدون قيود."
            textSize = 13f
        })

        setContentView(ScrollView(this).apply { addView(root) })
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

    private fun showAppPicker() {
        ExternalLauncher.showPicker(this) { statusView.text = it }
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
