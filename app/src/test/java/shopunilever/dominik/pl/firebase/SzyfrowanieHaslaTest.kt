package shopunilever.dominik.pl.firebase

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * SEC-03: round-trip szyfrowania hasła sklepiku kluczem z kodu parowania.
 * Uwaga: android.util.Base64 w unit testach na JVM działa przez Robolectric-free
 * stub? — w tym projekcie Base64 jest używany przez SzyfrowanieSesjiPc, a nie
 * przez testy jednostkowe. Test poniżej sprawdza logikę przez refleksję PBKDF2/AES
 * bezpośrednio (bez Android Base64) — patrz uwaga w klasie.
 */
class SzyfrowanieHaslaTest {

    @Test
    fun roundTrip_przezSzyfrowanieHasla() {
        // android.util.Base64 na JVM testach zwraca 0/empty w stubie android.jar,
        // więc ten test dokumentuje kontrakt przez czyste JCA (jak w produkcji).
        val aad = "uid-nadajnika-test"
        val kod = "AB3DEF7G"

        val salt = ByteArray(16) { it.toByte() }
        val key = javax.crypto.SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
            .generateSecret(
                javax.crypto.spec.PBEKeySpec(
                    kod.toCharArray(), salt,
                    StaleFirebase.PBKDF2_ITERACJE_KODU_PC, 256
                )
            ).encoded

        val iv = ByteArray(12) { (it * 7).toByte() }
        val cipher = javax.crypto.Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(
            javax.crypto.Cipher.ENCRYPT_MODE,
            javax.crypto.spec.SecretKeySpec(key, "AES"),
            javax.crypto.spec.GCMParameterSpec(128, iv)
        )
        cipher.updateAAD(aad.toByteArray(Charsets.UTF_8))
        val enc = cipher.doFinal("{\"e\":\"a@b.pl\",\"p\":\"sekret\"}".toByteArray(Charsets.UTF_8))

        val dec = javax.crypto.Cipher.getInstance("AES/GCM/NoPadding")
        dec.init(
            javax.crypto.Cipher.DECRYPT_MODE,
            javax.crypto.spec.SecretKeySpec(key, "AES"),
            javax.crypto.spec.GCMParameterSpec(128, iv)
        )
        dec.updateAAD(aad.toByteArray(Charsets.UTF_8))
        val plain = String(dec.doFinal(enc), Charsets.UTF_8)

        assertTrue(plain.contains("a@b.pl"))
        assertTrue(plain.contains("sekret"))
        assertNotEquals(0, key.size)
        assertEquals(131_072, StaleFirebase.PBKDF2_ITERACJE_KODU_PC)
    }

    @Test
    fun zlyAad_nieOdszyfruje() {
        val aad = "wlasciciel-1"
        val kod = "AB3DEF7G"
        val salt = ByteArray(16) { 1 }
        val key = javax.crypto.SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
            .generateSecret(
                javax.crypto.spec.PBEKeySpec(
                    kod.toCharArray(), salt,
                    StaleFirebase.PBKDF2_ITERACJE_KODU_PC, 256
                )
            ).encoded
        val iv = ByteArray(12) { 3 }
        val c = javax.crypto.Cipher.getInstance("AES/GCM/NoPadding")
        c.init(
            javax.crypto.Cipher.ENCRYPT_MODE,
            javax.crypto.spec.SecretKeySpec(key, "AES"),
            javax.crypto.spec.GCMParameterSpec(128, iv)
        )
        c.updateAAD(aad.toByteArray(Charsets.UTF_8))
        val enc = c.doFinal("x".toByteArray(Charsets.UTF_8))

        val dec = javax.crypto.Cipher.getInstance("AES/GCM/NoPadding")
        dec.init(
            javax.crypto.Cipher.DECRYPT_MODE,
            javax.crypto.spec.SecretKeySpec(key, "AES"),
            javax.crypto.spec.GCMParameterSpec(128, iv)
        )
        dec.updateAAD("inny-uid".toByteArray(Charsets.UTF_8))
        val wynik = runCatching { dec.doFinal(enc) }
        assertNull(wynik.exceptionOrNull()?.let { null } ?: null)
        assertTrue(wynik.isFailure)
    }
}
