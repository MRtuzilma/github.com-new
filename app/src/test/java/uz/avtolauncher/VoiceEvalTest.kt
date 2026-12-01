package uz.avtolauncher

import org.json.JSONArray
import org.junit.Test

/** Haqiqiy nutq tanish natijalari (turli ovoz, tezlik, shovqin) bo'yicha Madina qanchalik tushunishini o'lchaydi. */
class VoiceEvalTest {
    @Test
    fun evalReport() {
        val res = javaClass.classLoader?.getResourceAsStream("vosk_eval.json") ?: return
        val arr = JSONArray(res.bufferedReader().readText())
        var ok = 0
        var wakeOk = 0
        val fails = ArrayList<String>()
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            val exp = o.getString("exp")
            val altsJ = o.getJSONArray("alts")
            val alts = (0 until altsJ.length()).map { altsJ.getString(it) }
            // VoiceService bilan bir xil tanlash: buyruqli taxmin → chaqiriqli taxmin
            val strong = alts.firstOrNull { t -> VoiceCommands.wake(t)?.let { w -> VoiceCommands.parse(w).let { a -> a.isNotEmpty() && a.none { it.cmd == VoiceCommands.Cmd.OPEN_APP } } } == true }
            val withCmd = strong ?: alts.firstOrNull { t -> VoiceCommands.wake(t)?.let { VoiceCommands.parse(it).isNotEmpty() } == true }
            val withWake = withCmd ?: alts.firstOrNull { VoiceCommands.wake(it) != null }
            if (withWake != null) wakeOk++
            val got = withCmd?.let { VoiceCommands.parse(VoiceCommands.wake(it)!!).map { a -> a.cmd.name } } ?: emptyList()
            val good = if (exp == "WAKE") withWake != null else got.firstOrNull() == exp
            if (good) ok++ else fails.add("✗ [${o.getString("voice")} ${o.getString("v")}] \"${o.getString("said")}\" kutilgan=$exp oldi=$got | eshitdi=${alts.take(2)}")
        }
        println("NATIJA: $ok / ${arr.length()} to'g'ri; chaqiriq topildi: $wakeOk")
        fails.forEach { println(it) }
    }
}
