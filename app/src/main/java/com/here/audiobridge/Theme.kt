package com.here.audiobridge

import android.app.Application
import android.content.Context

/** المظاهر المتاحة وإعدادات الحركة. تُطبَّق على رموز الألوان في PandaUi عند بدء العملية وعند التبديل. */
object Theme {
    const val LIGHT = 0    // فاتح بتمييز أحمر
    const val PREMIUM = 1  // داكن أخضر مع برونز مصقول

    private fun p(ctx: Context) = ctx.getSharedPreferences("audiobridge", Context.MODE_PRIVATE)

    fun id(ctx: Context): Int = p(ctx).getInt("theme", LIGHT)

    fun set(ctx: Context, id: Int) {
        p(ctx).edit().putInt("theme", id).apply()
        apply(ctx)
    }

    fun animOn(ctx: Context): Boolean = p(ctx).getBoolean("anim_on", true)
    fun setAnim(ctx: Context, on: Boolean) = p(ctx).edit().putBoolean("anim_on", on).apply()

    fun onboarded(ctx: Context): Boolean = p(ctx).getBoolean("onboarded", false)
    fun setOnboarded(ctx: Context, v: Boolean) = p(ctx).edit().putBoolean("onboarded", v).apply()

    fun apply(ctx: Context) {
        val u = PandaUi
        if (id(ctx) == PREMIUM) {
            u.DARK = true
            u.ORANGE = 0xFFC8915D.toInt()
            u.ORANGE_DARK = 0xFF8E5B33.toInt()
            u.INK = 0xFFEAF3EE.toInt()
            u.SUB = 0xFF8FB3A3.toInt()
            u.PAPER = 0xFF0C3429.toInt()
            u.BG = 0xFF06291F.toInt()
            u.BG_TOP = 0xFF0B3A2D.toInt()
            u.BG_BOTTOM = 0xFF041F17.toInt()
            u.LINE = 0xFF1D5645.toInt()
            u.GREEN = 0xFF46D38A.toInt()
            u.CARD = 0xFF0E3C30.toInt()
            u.ON_ACCENT = 0xFF062018.toInt()
            u.BAR = 0xFF0A3A2D.toInt()
            u.HEAD_A = 0xFF11523F.toInt()
            u.HEAD_B = 0xFF06281F.toInt()
            u.C_ORANGE = 0xFFDDA56C.toInt()
            u.C_BLUE = 0xFF72B4E8.toInt()
            u.C_VIOLET = 0xFFAE9DEB.toInt()
            u.C_TEAL = 0xFF3FD0B0.toInt()
            u.C_PINK = 0xFFE78BB3.toInt()
            u.C_RED = 0xFFF0716B.toInt()
            u.C_GREEN = 0xFF46D38A.toInt()
            u.C_AMBER = 0xFFE6B04F.toInt()
        } else {
            u.DARK = false
            u.ORANGE = 0xFFE11D2E.toInt()
            u.ORANGE_DARK = 0xFFA3101F.toInt()
            u.INK = 0xFF1F2937.toInt()
            u.SUB = 0xFF6B7280.toInt()
            u.PAPER = 0xFFFFFFFF.toInt()
            u.BG = 0xFFF3F4F6.toInt()
            u.BG_TOP = 0xFFF3F4F6.toInt()
            u.BG_BOTTOM = 0xFFF3F4F6.toInt()
            u.LINE = 0xFFE5E7EB.toInt()
            u.GREEN = 0xFF22C55E.toInt()
            u.CARD = 0xFFFFFFFF.toInt()
            u.ON_ACCENT = 0xFFFFFFFF.toInt()
            u.BAR = 0xFFE11D2E.toInt()
            u.HEAD_A = 0xFFE5233A.toInt()
            u.HEAD_B = 0xFFA8101F.toInt()
            u.C_ORANGE = 0xFFD0152B.toInt()
            u.C_BLUE = 0xFF2563EB.toInt()
            u.C_VIOLET = 0xFF7C3AED.toInt()
            u.C_TEAL = 0xFF0D9488.toInt()
            u.C_PINK = 0xFFDB2777.toInt()
            u.C_RED = 0xFFDC2626.toInt()
            u.C_GREEN = 0xFF16A34A.toInt()
            u.C_AMBER = 0xFFD97706.toInt()
        }
    }
}

/** يطبّق المظهر قبل أي واجهة. */
class HereApp : Application() {
    override fun onCreate() {
        super.onCreate()
        Theme.apply(this)
    }
}
