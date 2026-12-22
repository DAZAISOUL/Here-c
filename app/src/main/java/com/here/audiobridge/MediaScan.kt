package com.here.audiobridge

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.provider.MediaStore

/** يجلب أحدث ملفات الصوت والفيديو من الجهاز (MediaStore) لعرضها في المايك الافتراضي. */
object MediaScan {

    fun permissions(): Array<String> =
        if (Build.VERSION.SDK_INT >= 33) arrayOf(Manifest.permission.READ_MEDIA_AUDIO, Manifest.permission.READ_MEDIA_VIDEO)
        else arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)

    fun granted(ctx: Context) = permissions().all { ctx.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }

    /** أحدث [limit] ملف (صوت وفيديو معًا) مرتبة من الأحدث. تُستدعى من خيط خلفي. */
    fun recent(ctx: Context, limit: Int = 40): List<MicBridge.Item> {
        if (!granted(ctx)) return emptyList()
        class Row(val item: MicBridge.Item, val added: Long)
        val rows = ArrayList<Row>()
        fun scan(base: android.net.Uri, video: Boolean) {
            try {
                ctx.contentResolver.query(
                    base,
                    arrayOf(MediaStore.MediaColumns._ID, MediaStore.MediaColumns.DISPLAY_NAME, MediaStore.MediaColumns.DATE_ADDED),
                    null, null, "${MediaStore.MediaColumns.DATE_ADDED} DESC"
                )?.use { c ->
                    var n = 0
                    while (c.moveToNext() && n < limit) {
                        val id = c.getLong(0)
                        val name = c.getString(1) ?: continue
                        rows += Row(MicBridge.Item(name, ContentUris.withAppendedId(base, id).toString(), video), c.getLong(2))
                        n++
                    }
                }
            } catch (_: Throwable) { }
        }
        scan(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, false)
        scan(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, true)
        return rows.sortedByDescending { it.added }.take(limit).map { it.item }
    }
}
