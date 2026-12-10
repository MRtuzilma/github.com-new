package uz.avtolauncher

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class WakeTest {
    @Test
    fun chevroletWakes() {
        for (t in listOf("chevrolet", "ayim chevrolet", "shevrolet", "shevrole", "ayim shevrolet", "shivrolet", "shevralet", "shev rolet", "madina")) {
            assertNotNull("chaqiruv: $t", VoiceCommands.wake(t))
        }
        assertEquals("musiqani och", VoiceCommands.wake("ayim chevrolet musiqani och"))
    }

    @Test
    fun noFalseWake() {
        for (t in listOf("shahar", "sherik", "shevroni", "salom", "yo'l", "oltmish")) {
            assertNull("noto'g'ri chaqiruv: $t", VoiceCommands.wake(t))
        }
    }
}
