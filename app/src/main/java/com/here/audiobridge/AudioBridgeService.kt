package com.here.audiobridge

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioPlaybackCaptureConfiguration
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Process
import kotlin.math.max

/**
 * يلتقط صوت التطبيقات الأخرى (AudioPlaybackCapture) ويعيد تشغيله
 * عبر AudioTrack موجَّه إلى سماعة التابلت المدمجة.
 * الصوت الأصلي يذهب إلى HDMI ويضيع في الشاشة، فلا يحدث صدى.
 */
class AudioBridgeService : Service() {

    companion object {
        const val ACTION_START = "com.here.audiobridge.START"
        const val ACTION_STOP = "com.here.audiobridge.STOP"
        const val EXTRA_RESULT_CODE = "result_code"
        const val EXTRA_DATA = "data"

        private const val CHANNEL_ID = "bridge"
        private const val NOTIFICATION_ID = 1
        private const val SAMPLE_RATE = 48000

        @Volatile
        var running = false
            private set

        @Volatile
        var status: String = "متوقف"
            private set

        @Volatile
        var onStatusChanged: ((String) -> Unit)? = null

        private fun publish(text: String) {
            status = text
            onStatusChanged?.invoke(text)
        }

        // ---- تضخيم الصوت ----
        // مستوى الصوت في أندرويد يُحفظ لكل جهاز إخراج على حدة، فأزرار الجهاز تضبط HDMI
        // لا السماعة. لذلك نضخّم العينات برمجيًا بغض النظر عن مستوى النظام.
        const val MIN_GAIN = 0.5f
        const val MAX_GAIN = 6.0f
        private const val PREFS = "audiobridge"
        private const val KEY_GAIN = "gain"
        private const val KEY_OUT = "output"

        /** يُستدعى لإعادة توجيه الصوت فور تغيير المخرج من الواجهة. */
        @Volatile
        var reroute: (() -> Unit)? = null

        /** auto = سماعة سلكية/USB إن وُجدت وإلا سماعة التابلت، speaker = التابلت دائمًا، wired = السلكية. */
        fun loadOut(ctx: Context): String =
            ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_OUT, "auto") ?: "auto"

        fun setOut(ctx: Context, v: String) {
            ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY_OUT, v).apply()
            reroute?.invoke()
        }

        @Volatile
        var gain = 2.0f
            private set

        fun loadGain(ctx: Context): Float {
            gain = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getFloat(KEY_GAIN, 2.0f).coerceIn(MIN_GAIN, MAX_GAIN)
            return gain
        }

        // ---- تضخيم خاص بكل تطبيق ----
        private const val KEY_APP_GAINS = "app_gains"

        @Volatile
        private var appGains: Map<String, Float> = emptyMap()

        fun loadAppGains(ctx: Context): Map<String, Float> {
            val m = HashMap<String, Float>()
            try {
                val o = org.json.JSONObject(
                    ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_APP_GAINS, "{}")!!
                )
                for (k in o.keys()) m[k] = o.getDouble(k).toFloat().coerceIn(MIN_GAIN, MAX_GAIN)
            } catch (_: Exception) {
            }
            appGains = m
            return m
        }

        /** v = null يحذف التضخيم الخاص بالتطبيق. */
        fun setAppGain(ctx: Context, pkg: String, v: Float?) {
            val m = HashMap(loadAppGains(ctx))
            if (v == null) m.remove(pkg) else m[pkg] = v.coerceIn(MIN_GAIN, MAX_GAIN)
            val o = org.json.JSONObject()
            for ((k, g) in m) o.put(k, g.toDouble())
            ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY_APP_GAINS, o.toString()).apply()
            appGains = m
        }

        /** التضخيم الفعلي: الخاص بالتطبيق الحالي إن وُجد وإلا العام. */
        fun effectiveGain(): Float {
            val pkg = TouchpadService.instance?.lastApp
            return (if (pkg != null) appGains[pkg] else null) ?: gain
        }

        fun setGain(ctx: Context, v: Float) {
            gain = v.coerceIn(MIN_GAIN, MAX_GAIN)
            ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit().putFloat(KEY_GAIN, gain).apply()
        }
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    private lateinit var audioManager: AudioManager

    private var projection: MediaProjection? = null
    private var record: AudioRecord? = null
    private var track: AudioTrack? = null
    private var worker: Thread? = null

    @Volatile
    private var active = false

    private val projectionCallback = object : MediaProjection.Callback() {
        override fun onStop() {
            mainHandler.post { shutdown("أوقف النظام الالتقاط") }
        }
    }

    private val routingListener = AudioTrack.OnRoutingChangedListener { t ->
        val routed = t.routedDevice
        val target = findTarget()
        if (routed != null && target != null && routed.type != target.type) {
            // النظام وجّه الصوت إلى جهاز آخر (مثل HDMI)، نعيد طلب المخرج المختار
            t.setPreferredDevice(target)
        }
        updateStatus()
    }

    private val deviceCallback = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>) = reapplyRoute()
        override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>) = reapplyRoute()
    }

    override fun onCreate() {
        super.onCreate()
        audioManager = getSystemService(Context.AUDIO_SERVICE) as AudioManager
        loadGain(this)
        loadAppGains(this)
        reroute = { mainHandler.post { reapplyRoute() } }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                shutdown("متوقف")
                return START_NOT_STICKY
            }

            ACTION_START -> {
                startForegroundCompat()
                val code = intent.getIntExtra(EXTRA_RESULT_CODE, 0)
                @Suppress("DEPRECATION")
                val data = intent.getParcelableExtra<Intent>(EXTRA_DATA)
                if (data == null || active) {
                    if (data == null) shutdown("لم يصل إذن التقاط الصوت")
                    return START_NOT_STICKY
                }
                try {
                    startBridge(code, data)
                } catch (e: Exception) {
                    shutdown("فشل التشغيل: ${e.message}")
                }
            }
        }
        return START_NOT_STICKY
    }

    private fun startBridge(resultCode: Int, data: Intent) {
        val mpm = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        val mp = mpm.getMediaProjection(resultCode, data)
            ?: throw IllegalStateException("تعذّر الحصول على MediaProjection")
        mp.registerCallback(projectionCallback, mainHandler) // مطلوب من Android 14
        projection = mp

        val config = AudioPlaybackCaptureConfiguration.Builder(mp)
            .addMatchingUsage(AudioAttributes.USAGE_MEDIA)
            .addMatchingUsage(AudioAttributes.USAGE_GAME)
            .addMatchingUsage(AudioAttributes.USAGE_UNKNOWN)
            .excludeUid(Process.myUid()) // لا نلتقط صوتنا نحن
            .build()

        val inMask = AudioFormat.CHANNEL_IN_STEREO
        val outMask = AudioFormat.CHANNEL_OUT_STEREO
        val enc = AudioFormat.ENCODING_PCM_16BIT

        val minIn = AudioRecord.getMinBufferSize(SAMPLE_RATE, inMask, enc)
        val minOut = AudioTrack.getMinBufferSize(SAMPLE_RATE, outMask, enc)
        val chunk = max(minIn, 4096)

        @Suppress("MissingPermission") // RECORD_AUDIO يُطلب في MainActivity قبل البدء
        val rec = AudioRecord.Builder()
            .setAudioFormat(
                AudioFormat.Builder()
                    .setEncoding(enc)
                    .setSampleRate(SAMPLE_RATE)
                    .setChannelMask(inMask)
                    .build()
            )
            .setBufferSizeInBytes(chunk * 2)
            .setAudioPlaybackCaptureConfig(config)
            .build()

        val trk = AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build()
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setEncoding(enc)
                    .setSampleRate(SAMPLE_RATE)
                    .setChannelMask(outMask)
                    .build()
            )
            .setBufferSizeInBytes(max(minOut, chunk) * 2)
            .setTransferMode(AudioTrack.MODE_STREAM)
            .setPerformanceMode(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY)
            .build()

        findTarget()?.let { trk.setPreferredDevice(it) }
        trk.addOnRoutingChangedListener(routingListener, mainHandler)
        audioManager.registerAudioDeviceCallback(deviceCallback, mainHandler)

        record = rec
        track = trk
        active = true
        running = true

        rec.startRecording()
        trk.play()
        updateStatus()

        worker = Thread({
            val buffer = ByteArray(chunk)
            while (active) {
                val n = rec.read(buffer, 0, buffer.size)
                if (n > 0) {
                    val g = effectiveGain()
                    if (g != 1.0f) {
                        var i = 0
                        while (i + 1 < n) {
                            val s = (buffer[i + 1].toInt() shl 8) or (buffer[i].toInt() and 0xFF)
                            val v = (s * g).toInt().coerceIn(-32768, 32767)
                            buffer[i] = v.toByte()
                            buffer[i + 1] = (v shr 8).toByte()
                            i += 2
                        }
                    }
                    trk.write(buffer, 0, n)
                } else if (n < 0) {
                    mainHandler.post { shutdown("انقطع الالتقاط (خطأ $n)") }
                    break
                }
            }
        }, "audio-bridge").also { it.start() }
    }

    private fun findTarget(): AudioDeviceInfo? {
        val outs = audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
        val speaker = outs.firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER }
        val wired = outs.firstOrNull {
            it.type == AudioDeviceInfo.TYPE_WIRED_HEADPHONES || it.type == AudioDeviceInfo.TYPE_WIRED_HEADSET ||
                it.type == AudioDeviceInfo.TYPE_USB_HEADSET || it.type == AudioDeviceInfo.TYPE_USB_DEVICE
        }
        return when (loadOut(this)) {
            "speaker" -> speaker
            else -> wired ?: speaker
        }
    }

    private fun reapplyRoute() {
        val t = track ?: return
        findTarget()?.let { t.setPreferredDevice(it) }
        updateStatus()
    }

    private fun updateStatus() {
        val t = track ?: return
        val where = describe(t.routedDevice)
        publish("يعمل. الصوت الآن يخرج من: $where")
        updateNotification("الصوت يخرج من: $where")
    }

    private fun describe(d: AudioDeviceInfo?): String = when (d?.type) {
        null -> "غير معروف بعد"
        AudioDeviceInfo.TYPE_BUILTIN_SPEAKER -> "سماعة التابلت (يعمل)"
        AudioDeviceInfo.TYPE_HDMI, AudioDeviceInfo.TYPE_HDMI_ARC -> "HDMI (النظام تجاهل الطلب)"
        AudioDeviceInfo.TYPE_USB_DEVICE, AudioDeviceInfo.TYPE_USB_HEADSET -> "سماعة USB (يعمل)"
        AudioDeviceInfo.TYPE_WIRED_HEADPHONES, AudioDeviceInfo.TYPE_WIRED_HEADSET -> "سماعة سلكية"
        AudioDeviceInfo.TYPE_BLUETOOTH_A2DP -> "بلوتوث"
        else -> "جهاز آخر (نوع ${d.type})"
    }

    private fun shutdown(finalStatus: String) {
        active = false
        running = false
        try {
            worker?.join(500)
        } catch (_: InterruptedException) {
        }
        worker = null

        try { audioManager.unregisterAudioDeviceCallback(deviceCallback) } catch (_: Exception) {}
        track?.let {
            try { it.removeOnRoutingChangedListener(routingListener) } catch (_: Exception) {}
            try { it.stop() } catch (_: Exception) {}
            it.release()
        }
        track = null
        record?.let {
            try { it.stop() } catch (_: Exception) {}
            it.release()
        }
        record = null
        projection?.let {
            try { it.unregisterCallback(projectionCallback) } catch (_: Exception) {}
            try { it.stop() } catch (_: Exception) {}
        }
        projection = null

        publish(finalStatus)
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        reroute = null
        if (active) shutdown("متوقف")
        super.onDestroy()
    }

    // ---------- الإشعار ----------

    private fun buildNotification(text: String): Notification {
        val stop = PendingIntent.getService(
            this, 0,
            Intent(this, AudioBridgeService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE
        )
        val open = PendingIntent.getActivity(
            this, 1, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE
        )
        return Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_lock_silent_mode_off)
            .setContentTitle("جسر الصوت")
            .setContentText(text)
            .setContentIntent(open)
            .setOngoing(true)
            .addAction(Notification.Action.Builder(null, "إيقاف", stop).build())
            .build()
    }

    private fun startForegroundCompat() {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "جسر الصوت", NotificationManager.IMPORTANCE_LOW)
        )
        startForeground(
            NOTIFICATION_ID,
            buildNotification("جارٍ التشغيل…"),
            ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
        )
    }

    private fun updateNotification(text: String) {
        getSystemService(NotificationManager::class.java)
            .notify(NOTIFICATION_ID, buildNotification(text))
    }
}
