package com.here.audiobridge

import org.json.JSONArray
import org.json.JSONObject

/** قوالب ربط جاهزة تُستورد بلمسة ثم تُعدَّل مواضعها بالسحب لتناسب اللعبة. */
object Templates {

    class Template(val title: String, val sub: String, val icon: Ic, val profileName: String, val items: List<JSONObject>) {
        fun json(): String = JSONObject().put("name", profileName).put("items", JSONArray(items)).toString()
    }

    private fun btn(x: Double, y: Double, input: String, r: Double = 0.07) =
        JSONObject().put("type", "BTN").put("x", x).put("y", y).put("r", r).put("in", input)

    private fun stick(x: Double, y: Double, input: String, r: Double = 0.16) =
        JSONObject().put("type", "STICK").put("x", x).put("y", y).put("r", r).put("in", input)

    private fun look(x: Double, y: Double, input: String, r: Double = 0.25) =
        JSONObject().put("type", "LOOK").put("x", x).put("y", y).put("r", r).put("in", input)

    private fun multi(x: Double, y: Double, input: String, rate: Int) =
        JSONObject().put("type", "MULTI").put("x", x).put("y", y).put("r", 0.07).put("in", input).put("rate", rate)

    val all: List<Template> = listOf(
        Template(
            "FPS — كيبورد وماوس", "WASD للحركة، الماوس للنظر، يسار للإطلاق ويمين للتصويب", Ic.CROSSHAIR, "قالب FPS (كيبورد)",
            listOf(
                stick(0.14, 0.72, "S:WASD"), look(0.68, 0.42, "M:LOOK"),
                btn(0.88, 0.62, "M:LEFT", 0.09), btn(0.78, 0.52, "M:RIGHT"),
                btn(0.93, 0.80, "K:SPACE"), btn(0.80, 0.88, "K:R"), btn(0.62, 0.88, "K:CTRL"),
                btn(0.30, 0.55, "K:SHIFT"), btn(0.66, 0.68, "K:E"), btn(0.94, 0.40, "K:G")
            )
        ),
        Template(
            "FPS — يد", "العصا اليسرى للحركة، اليمنى للنظر، الزنادان للإطلاق والتصويب", Ic.GAMEPAD, "قالب FPS (يد)",
            listOf(
                stick(0.14, 0.72, "S:LEFT"), look(0.68, 0.42, "S:RIGHT"),
                btn(0.88, 0.58, "A:R2", 0.09), btn(0.78, 0.46, "A:L2"),
                btn(0.93, 0.80, "K:BUTTON_A"), btn(0.85, 0.68, "K:BUTTON_B"),
                btn(0.80, 0.88, "K:BUTTON_X"), btn(0.94, 0.40, "K:BUTTON_Y"),
                btn(0.08, 0.45, "K:BUTTON_L1"), btn(0.60, 0.88, "K:BUTTON_R1"), btn(0.30, 0.62, "K:BUTTON_THUMBL")
            )
        ),
        Template(
            "سباق — يد", "اتجاه يمين/يسار، بنزين وفرامل بالزنادين، نيترو", Ic.REPEAT, "قالب سباق",
            listOf(
                btn(0.10, 0.80, "K:DPAD_LEFT", 0.09), btn(0.24, 0.80, "K:DPAD_RIGHT", 0.09),
                btn(0.92, 0.78, "A:R2", 0.10), btn(0.80, 0.84, "A:L2", 0.09),
                btn(0.88, 0.58, "K:BUTTON_A"), btn(0.76, 0.64, "K:BUTTON_X"), btn(0.93, 0.36, "K:BUTTON_Y")
            )
        ),
        Template(
            "MOBA / ألعاب المهارات — يد", "عصا حركة وأزرار مهارات حول زر الهجوم", Ic.JOYSTICK, "قالب MOBA",
            listOf(
                stick(0.14, 0.70, "S:LEFT"),
                btn(0.90, 0.80, "K:BUTTON_A", 0.10), btn(0.77, 0.84, "K:BUTTON_X"),
                btn(0.79, 0.66, "K:BUTTON_Y"), btn(0.92, 0.57, "K:BUTTON_B"),
                btn(0.66, 0.52, "K:BUTTON_R1"), btn(0.64, 0.88, "A:R2")
            )
        ),
        Template(
            "أزرار سريعة 1–6", "أرقام الكيبورد على صف في أسفل الشاشة (بطاقات/مهارات)", Ic.KEYBOARD, "قالب أزرار سريعة",
            listOf(
                btn(0.28, 0.92, "K:1"), btn(0.38, 0.92, "K:2"), btn(0.48, 0.92, "K:3"),
                btn(0.58, 0.92, "K:4"), btn(0.68, 0.92, "K:5"), btn(0.78, 0.92, "K:6")
            )
        ),
        Template(
            "نقر سريع (Auto-clicker)", "اضغط مطولًا زر الماوس الأيمن لتكرار النقر 12 مرة في الثانية", Ic.SWIPE, "قالب نقر سريع",
            listOf(multi(0.50, 0.50, "M:RIGHT", 12))
        )
    )
}
