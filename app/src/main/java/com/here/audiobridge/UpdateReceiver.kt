package com.here.audiobridge

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.Build

/** يستقبل حالة PackageInstaller: يفتح نافذة التأكيد، ويبلّغ الواجهة بالنتيجة. */
class UpdateReceiver : BroadcastReceiver() {

    @Suppress("DEPRECATION")
    override fun onReceive(ctx: Context, i: Intent) {
        val status = i.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
        val msg = i.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE) ?: ""
        when (status) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                val confirm: Intent? = if (Build.VERSION.SDK_INT >= 33)
                    i.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)
                else i.getParcelableExtra(Intent.EXTRA_INTENT)
                if (confirm != null) {
                    confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    try { ctx.startActivity(confirm) } catch (_: Throwable) {}
                    Updater.onInstallStatus?.invoke("أكّد التثبيت في النافذة التي ظهرت")
                }
            }
            PackageInstaller.STATUS_SUCCESS ->
                Updater.onInstallStatus?.invoke("تم التثبيت")
            else ->
                Updater.onInstallStatus?.invoke("فشل التثبيت: ${msg.ifEmpty { "رمز $status" }}")
        }
    }
}
