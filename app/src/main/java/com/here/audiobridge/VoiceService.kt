package com.here.audiobridge

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder

/** خدمة أمامية صغيرة تُبقي عملية التطبيق حيّة ما دام المايك الافتراضي مفعّلًا (حتى لو فتحت تطبيقًا آخر). */
class VoiceService : Service() {

    companion object {
        const val ACTION_START = "com.here.audiobridge.VOICE_START"
        const val ACTION_OVERLAY = "com.here.audiobridge.VOICE_OVERLAY"
        const val ACTION_REFRESH = "com.here.audiobridge.VOICE_REFRESH"
        const val ACTION_STOP = "com.here.audiobridge.VOICE_STOP"
        private const val CHANNEL = "voice"
        private const val ID = 71
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            MicBridge.setOverlayOn(this, false)
            VoiceOverlay.hide()
            MicBridge.disable(this)
            stopSelf()
            return START_NOT_STICKY
        }
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "المايك الافتراضي", NotificationManager.IMPORTANCE_LOW))
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, VoiceActivity::class.java), PendingIntent.FLAG_IMMUTABLE
        )
        val stop = PendingIntent.getService(
            this, 1, Intent(this, VoiceService::class.java).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE
        )
        val n = Notification.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentTitle(if (MicBridge.enabled) "المايك الافتراضي مفعّل" else "نافذة المايك الافتراضي")
            .setContentText(
                if (MicBridge.enabled) "التطبيقات التي تسجّل الصوت تسمع المقاطع التي تشغّلها"
                else "اضغط الزر العائم لتفعيل المايك وتشغيل المقاطع"
            )
            .setContentIntent(open)
            .setOngoing(true)
            .addAction(Notification.Action.Builder(null, "إيقاف", stop).build())
            .build()
        startForeground(ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)
        if (MicBridge.overlayOn(this) && android.provider.Settings.canDrawOverlays(this)) VoiceOverlay.show(this)
        else VoiceOverlay.hide()
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        VoiceOverlay.hide()
        super.onDestroy()
    }
}
