package uz.avtolauncher

import org.junit.Test
import java.io.File

class MapStyleTest {
    @Test
    fun styleJson() {
        for (dark in listOf(false, true)) {
            val s = MapStyle.build(dark, "/data/user/0/uz.avtolauncher/files/uz.pmtiles")
            File(System.getProperty("java.io.tmpdir"), "style_${if (dark) "night" else "day"}.json").writeText(s)
        }
    }
}
