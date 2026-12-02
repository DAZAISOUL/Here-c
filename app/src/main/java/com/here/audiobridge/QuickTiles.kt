package com.here.audiobridge

import android.app.PendingIntent
import android.content.Intent
import android.graphics.drawable.Icon
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService

private fun TileService.openActivity(i: Intent) {
    i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    if (Build.VERSION.SDK_INT >= 34) {
        startActivityAndCollapse(PendingIntent.getActivity(this, 0, i, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
    } else {
        @Suppress("DEPRECATION")
        startActivityAndCollapse(i)
    }
}

/** بلاطة الإعدادات السريعة: تشغيل/إيقاف جسر الصوت بدون فتح التطبيق يدويًا. */
class BridgeTileService : TileService() {
    private val handler = Handler(Looper.getMainLooper())

    override fun onStartListening() = refresh()

    private fun refresh() {
        val t = qsTile ?: return
        val on = AudioBridgeService.running
        t.state = if (on) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        t.label = "جسر الصوت"
        if (Build.VERSION.SDK_INT >= 29) t.subtitle = if (on) "يعمل" else "متوقف"
        t.icon = Icon.createWithResource(this, R.drawable.i_volume)
        t.updateTile()
    }

    override fun onClick() {
        if (AudioBridgeService.running) {
            startService(Intent(this, AudioBridgeService::class.java).setAction(AudioBridgeService.ACTION_STOP))
            handler.postDelayed({ refresh() }, 700)
        } else {
            // التشغيل يحتاج موافقة التقاط الشاشة، فنفتح التطبيق ليطلبها
            openActivity(Intent(this, MainActivity::class.java).putExtra("do", "toggle_bridge"))
        }
    }
}

/** بلاطة تفتح شاشة العرض (اللمس والألعاب) مباشرة. */
class GameTileService : TileService() {
    override fun onStartListening() {
        val t = qsTile ?: return
        t.state = Tile.STATE_INACTIVE
        t.label = "شاشة العرض"
        if (Build.VERSION.SDK_INT >= 29) t.subtitle = "لمس وألعاب"
        t.icon = Icon.createWithResource(this, R.drawable.i_gamepad)
        t.updateTile()
    }

    override fun onClick() = openActivity(Intent(this, GameActivity::class.java))
}
