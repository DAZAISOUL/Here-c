package com.here.audiobridge;

import android.view.Surface;
import android.os.ParcelFileDescriptor;

// تعمل الخدمة بصلاحيات shell عبر Shizuku.
// ملاحظة: يجب إعطاء رقم لكل الدوال (شرط AIDL عند وجود رقم صريح).
interface IRemote {
    // مطلوبة من Shizuku
    void destroy() = 16777114;

    // يبدأ نسخ الشاشة الخارجية إلى surface. يعيد "" عند النجاح أو سبب الفشل.
    String startMirror(int displayId, in Surface surface, int width, int height) = 2;

    void stopMirror() = 3;

    // حدث لمس متعدد الأصابع. الإحداثيات بوحدة بكسل الشاشة الهدف.
    oneway void touch(int action, int displayId, in int[] ids, in float[] xs, in float[] ys, long downTime) = 4;

    // آخر خطأ في الحقن، أو "".
    String lastError() = 5;

    String info() = 6;

    // ضغطة زر (رجوع/الرئيسية/الأخيرة) على الشاشة المحددة.
    oneway void key(int keyCode, int displayId) = 7;

    // ينفّذ أمر shell ويعيد ناتجه (للأوامر القصيرة مثل wm وam).
    String shell(String cmd) = 8;

    // ---- المايك الافتراضي: يعترض تسجيل المايك في كل التطبيقات ويغذّيه بصوت يختاره المستخدم ----
    // يعيد "" عند النجاح أو سبب الفشل. passthrough: إبقاء المايك الحقيقي ممزوجًا.
    String micOpen(boolean passthrough) = 9;

    // يبدأ تغذية الصوت من أنبوب: PCM 16 بت أحادي 48000 هرتز. يستمر حتى نهاية الأنبوب أو micCancel.
    String micFeed(in ParcelFileDescriptor pcm) = 10;

    void micCancel() = 11;

    void micClose() = 12;

    String micStatus() = 13;

    void micGain(float file, float mic) = 14;
    void micFx(int mask, float semitones) = 15;
}
