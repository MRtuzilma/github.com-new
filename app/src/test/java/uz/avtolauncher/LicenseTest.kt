package uz.avtolauncher

import org.junit.Assert.assertEquals
import org.junit.Test

/** Ilova va sotuvchining kod generatori (tools/kod_generator.html) bir xil kod chiqarishi shart. */
class LicenseTest {
    @Test
    fun sameAsGenerator() {
        assertEquals("54-62", License.code("AK", 0, 0))
        assertEquals("68-05", License.code("AK", 1, 11))
        assertEquals("55-52", License.code("ZX", 2, 11))
        assertEquals("31-73", License.code("MR", 1, 30))
        assertEquals(1660360550L, License.fnv("abc#0#harf"))
    }

    @Test
    fun lettersAreValid() {
        for (g in 0..20) {
            val l = License.lettersFor("device-$g", g)
            assertEquals(2, l.length)
            l.forEach { assert(it in "ABCDEFGHJKLMNPQRSTUVWXYZ") }
        }
    }
}
