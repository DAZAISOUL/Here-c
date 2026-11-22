package com.here.audiobridge

import android.graphics.Rect
import android.graphics.RectF

/** تخطيطات توزيع النوافذ على الشاشة الخارجية (إحداثيات نسبية 0..1). */
object Layouts {

    class Layout(val id: String, val name: String, val slots: List<RectF>)

    val all: List<Layout> = listOf(
        Layout("full", "شاشة كاملة", listOf(RectF(0f, 0f, 1f, 1f))),
        Layout("split2", "نصفان", listOf(RectF(0f, 0f, .5f, 1f), RectF(.5f, 0f, 1f, 1f))),
        Layout(
            "main_side", "رئيسي + جانبيان",
            listOf(RectF(0f, 0f, .7f, 1f), RectF(.7f, 0f, 1f, .5f), RectF(.7f, .5f, 1f, 1f))
        ),
        Layout(
            "split3", "ثلاثة أعمدة",
            listOf(RectF(0f, 0f, 1f / 3, 1f), RectF(1f / 3, 0f, 2f / 3, 1f), RectF(2f / 3, 0f, 1f, 1f))
        ),
        Layout(
            "grid4", "أربعة (2×2)",
            listOf(RectF(0f, 0f, .5f, .5f), RectF(.5f, 0f, 1f, .5f), RectF(0f, .5f, .5f, 1f), RectF(.5f, .5f, 1f, 1f))
        ),
        Layout("rows2", "صفّان", listOf(RectF(0f, 0f, 1f, .5f), RectF(0f, .5f, 1f, 1f)))
    )

    fun byId(id: String?): Layout = all.firstOrNull { it.id == id } ?: all[0]

    fun isFull(f: RectF) = f.left <= 0f && f.top <= 0f && f.right >= 1f && f.bottom >= 1f

    fun bounds(f: RectF, w: Int, h: Int) = Rect(
        Math.round(f.left * w), Math.round(f.top * h), Math.round(f.right * w), Math.round(f.bottom * h)
    )
}
