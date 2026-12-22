package com.here.audiobridge

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import java.nio.FloatBuffer
import java.nio.LongBuffer
import kotlin.random.Random

/** يقيس سرعة نماذج الصوت الأنثوي على هذا الجهاز لمعرفة هل يمكن تشغيلها لحظيًا. */
object RvcBench {

    // mode: 0 = CPU، 1 = XNNPACK، 2 = NNAPI (قد يستعمل معالج الرسوميات/NPU بدقة fp16)
    private fun opts(threads: Int, mode: Int): OrtSession.SessionOptions = OrtSession.SessionOptions().apply {
        setIntraOpNumThreads(threads)
        setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
        if (mode == 1) addXnnpack(mapOf("intra_op_num_threads" to threads.toString()))
        if (mode == 2) addNnapi(java.util.EnumSet.of(ai.onnxruntime.providers.NNAPIFlags.USE_FP16))
    }

    private inline fun median(runs: Int, f: () -> Unit): Long {
        val t = ArrayList<Long>()
        repeat(runs) { val s = System.nanoTime(); f(); t += (System.nanoTime() - s) / 1_000_000 }
        t.sort()
        return t[t.size / 2]
    }

    fun bench(ctx: android.content.Context, say: (String) -> Unit) {
        val env = OrtEnvironment.getEnvironment()
        val rnd = Random(1)
        for ((label, threads, mode) in listOf(Triple("CPU 3 خيوط", 3, 0), Triple("XNNPACK 4 خيوط", 4, 1), Triple("NNAPI (معالج رسوميات/NPU)", 4, 2))) {
            say("— $label —")
            try {
                val cpuMode = if (mode == 2) 0 else mode // NNAPI للمُولّد B فقط؛ ContentVec لا يدعمه
                val cv = env.createSession(VoiceModels.file(ctx, "contentvec.onnx").path, opts(threads, cpuMode))
                val ga = env.createSession(VoiceModels.file(ctx, "ga.onnx").path, opts(threads, cpuMode))
                val gb = env.createSession(VoiceModels.file(ctx, if (mode == 2) "gb40.onnx" else "gb.onnx").path, opts(threads, mode))
                val ds = OnnxTensor.createTensor(env, LongBuffer.wrap(longArrayOf(0)), longArrayOf(1))

                val n = 10000 // 0.6 ثانية عند 16 كيلوهرتز + هامش
                val wav = FloatArray(n) { (rnd.nextFloat() - 0.5f) * 0.05f }
                val cvMs = median(3) {
                    OnnxTensor.createTensor(env, FloatBuffer.wrap(wav), longArrayOf(1, n.toLong())).use { a ->
                        OnnxTensor.createTensor(env, LongBuffer.wrap(LongArray(n) { 1 }), longArrayOf(1, n.toLong())).use { m ->
                            cv.run(mapOf("input_values" to a, "attention_mask" to m)).close()
                        }
                    }
                }
                say("ContentVec (0.6 ث صوت): $cvMs م.ث")

                val T = 100
                val aMs = median(3) {
                    OnnxTensor.createTensor(env, FloatBuffer.wrap(FloatArray(T * 768) { rnd.nextFloat() }), longArrayOf(1, T.toLong(), 768)).use { ph ->
                        OnnxTensor.createTensor(env, LongBuffer.wrap(longArrayOf(T.toLong())), longArrayOf(1)).use { len ->
                            OnnxTensor.createTensor(env, LongBuffer.wrap(LongArray(T) { 100L }), longArrayOf(1, T.toLong())).use { p ->
                                ga.run(mapOf("phone" to ph, "phone_lengths" to len, "pitch" to p, "ds" to ds)).close()
                            }
                        }
                    }
                }
                say("المرحلة A (نافذة 1 ث): $aMs م.ث")

                val bt = HashMap<Int, Long>()
                for (tb in (if (mode == 2) intArrayOf(40) else intArrayOf(25, 40, 60))) {
                    bt[tb] = median(3) {
                        OnnxTensor.createTensor(env, FloatBuffer.wrap(FloatArray(192 * tb) { rnd.nextFloat() - 0.5f }), longArrayOf(1, 192, tb.toLong())).use { z ->
                            OnnxTensor.createTensor(env, FloatBuffer.wrap(FloatArray(tb) { 200f }), longArrayOf(1, tb.toLong())).use { f0 ->
                                gb.run(mapOf("z" to z, "pitchf" to f0, "ds" to ds)).close()
                            }
                        }
                    }
                    say("المرحلة B (${tb * 10} م.ث صوت): ${bt[tb]} م.ث")
                }
                // تقدير: كل خطوة بث = 0.3 ث صوت جديد → ContentVec(0.6) + A + B(40 إطار)
                val per = cvMs + aMs + (bt[40] ?: 0)
                val rtf = per / 300.0
                say("تقدير البث اللحظي: $per م.ث لكل 300 م.ث صوت ⇒ نسبة ${"%.2f".format(rtf)} " +
                    when { rtf < 0.8 -> "(مناسب للّحظي ✓)"; rtf < 1.0 -> "(حدّي)"; else -> "(أبطأ من اللحظي ✗)" })
                cv.close(); ga.close(); gb.close()
            } catch (t: Throwable) {
                say("تعذّر: ${t.message ?: t.javaClass.simpleName}")
            }
        }
    }
}
