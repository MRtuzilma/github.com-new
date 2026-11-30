package uz.avtolauncher

import org.junit.Assert.assertEquals
import org.junit.Test
import uz.avtolauncher.VoiceCommands.Cmd

class VoiceCommandsTest {
    private fun cmds(s: String) = VoiceCommands.parse(s).map { it.cmd }

    private fun check(s: String, vararg exp: Cmd) {
        val got = VoiceCommands.parse(s)
        println("%-55s → %s".format(s, got.joinToString { it.cmd.name + (it.arg?.let { a -> "[$a]" } ?: "") }))
        assertEquals(s, exp.toList(), got.map { it.cmd })
    }

    @Test
    fun commands() {
        check("youtubeni kattalashtir", Cmd.YT_BIG)
        check("youtube ni kattalashtirib", Cmd.YT_BIG)
        check("yotib endi kattalashdi", Cmd.YT_BIG)
        check("youtube ekranini kattalashtir", Cmd.YT_BIG)
        check("ekranni kattalashtir", Cmd.YT_BIG)
        check("yutubni kichraytir", Cmd.YT_SMALL)
        check("yandeks ekranni kattalashdi", Cmd.NAV_BIG)
        check("yandeks ekranni kichraytirib", Cmd.NAV_SMALL)
        check("telegramni och ovozni balandlat bluetoothga ulan", Cmd.TELEGRAM, Cmd.VOL_UP, Cmd.BLUETOOTH)
        check("telegramni och zvukni balandlashtir blutuzga ulan", Cmd.TELEGRAM, Cmd.VOL_UP, Cmd.BLUETOOTH)
        check("qo'shiqni o'chir", Cmd.PAUSE)
        check("qo'shiqni to'xtat", Cmd.PAUSE)
        check("qoshiqni yoq", Cmd.PLAY)
        check("davom et", Cmd.PLAY)
        check("qoshiqni otkaz", Cmd.NEXT)
        check("qoshiqni keyingisiga otkaz", Cmd.NEXT)
        check("keyingi qoshiqni qoy", Cmd.NEXT)
        check("qoshiqni qaytar", Cmd.PREV)
        check("oldingi qoshiqni qoy", Cmd.PREV)
        check("musiqani toxtat", Cmd.PAUSE)
        check("qoshiqni pauza qil", Cmd.PAUSE)
        check("qoshiqni qoy", Cmd.PLAY)
        check("keyingi qoshiq", Cmd.NEXT)
        check("oldingi qoshiq", Cmd.PREV)
        check("ovozini pasaytirib", Cmd.VOL_DOWN)
        check("ob-havoni ayt", Cmd.WEATHER)
        check("ob havo", Cmd.WEATHER)
        check("bluetooth ekran ilovasini o'chir", Cmd.BTEKRAN_OFF)
        check("bluetooth ekranni yoq", Cmd.BTEKRAN_ON)
        check("batareyka foizini ko'rsat", Cmd.SHOW_BATTERY)
        check("ovoz balandligini ko'rsat", Cmd.SHOW_VOLUME)
        check("soatni kattalashtirib ko'rsat", Cmd.CLOCK)
        check("ilovalar menyusini och", Cmd.APPS)
        check("menyuni och", Cmd.APPS)
        check("yandeks muzikaning och", Cmd.MUSIC)
        check("pantera dardni och", Cmd.RADAR)
        check("antaliya dardni och", Cmd.RADAR)
        check("vayfay ga ular", Cmd.WIFI)
        check("uyga yor", Cmd.ROUTE_HOME)
        check("youtubedan qidir", Cmd.YT_SEARCH)
        check("youtubedan xorazmcha qoshiqlar qidir", Cmd.YT_SEARCH)
        assertEquals("xorazmcha qoshiqlar", VoiceCommands.parse("youtubedan xorazmcha qoshiqlar qidir")[0].arg)
        assertEquals("", VoiceCommands.parse("youtubedan qidir")[0].arg)
        assertEquals("yandeks ekranni kattalashtir", VoiceCommands.wake("Madina, Yandeks ekranni kattalashtir"))
    }
}
