package shopunilever.dominik.pl.firebase

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import shopunilever.dominik.pl.sklep.KodZPowiadomienia
import shopunilever.dominik.pl.sklep.NasluchSms
import org.junit.Test

/**
 * Reguła relay SMS dla rodziny/znajomych:
 * kod jest ważny tylko gdy jego ts jest nowszy niż kliknięcie „Zaloguj do sklepu”.
 */
class KodSmsRelayTest {

    @Test
    fun staryKodPracownikaJestOdrzucany() {
        val klikZaloguj = 1_000_000L
        val staryKodTs = klikZaloguj - 60_000L
        assertFalse(SerwisParowania.czyKodSmsNowszyNiz(staryKodTs, klikZaloguj))
    }

    @Test
    fun kodZTejSamejChwiliCoKlikJestOdrzucany() {
        val klikZaloguj = 1_000_000L
        assertFalse(SerwisParowania.czyKodSmsNowszyNiz(klikZaloguj, klikZaloguj))
    }

    @Test
    fun swiezyKodPoKliknieciuJestAkceptowany() {
        val klikZaloguj = 1_000_000L
        val nowyKodTs = klikZaloguj + 5_000L
        assertTrue(SerwisParowania.czyKodSmsNowszyNiz(nowyKodTs, klikZaloguj))
    }

    /**
     * Relay v2: kod SMS szyfrowany tym samym wzorcem PBKDF2/AES-GCM co credentials,
     * z osobnym AAD `smsRelay:$uid`. Ten test odwzorowuje kontrakt JCA helpera
     * [SzyfrowanieHasla.szyfrujTekst] bez android.util.Base64 (stub na JVM):
     * poprawny kod parowania odszyfrowuje, błędny kod lub zły AAD — odrzuca.
     */
    @Test
    fun relayV2_szyfrowanieSms_prawidlowyKodOdszyfrujeZlyOdrzuci() {
        val kodParowania = "AB3DEF7G"
        val aad = "smsRelay:uid-nadajnika-test"
        val kodSms = "483920"
        val salt = ByteArray(16) { it.toByte() }
        val key = javax.crypto.SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
            .generateSecret(
                javax.crypto.spec.PBEKeySpec(
                    kodParowania.toCharArray(), salt,
                    StaleFirebase.PBKDF2_ITERACJE_KODU_PC, 256
                )
            ).encoded
        val iv = ByteArray(12) { (it * 5).toByte() }
        val encCipher = javax.crypto.Cipher.getInstance("AES/GCM/NoPadding")
        encCipher.init(
            javax.crypto.Cipher.ENCRYPT_MODE,
            javax.crypto.spec.SecretKeySpec(key, "AES"),
            javax.crypto.spec.GCMParameterSpec(128, iv)
        )
        encCipher.updateAAD(aad.toByteArray(Charsets.UTF_8))
        val enc = encCipher.doFinal(kodSms.toByteArray(Charsets.UTF_8))

        fun sprobujOdszyfrowac(kod: String, aadUzyty: String): String? = runCatching {
            val k = javax.crypto.SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
                .generateSecret(
                    javax.crypto.spec.PBEKeySpec(
                        kod.toCharArray(), salt,
                        StaleFirebase.PBKDF2_ITERACJE_KODU_PC, 256
                    )
                ).encoded
            val dec = javax.crypto.Cipher.getInstance("AES/GCM/NoPadding")
            dec.init(
                javax.crypto.Cipher.DECRYPT_MODE,
                javax.crypto.spec.SecretKeySpec(k, "AES"),
                javax.crypto.spec.GCMParameterSpec(128, iv)
            )
            dec.updateAAD(aadUzyty.toByteArray(Charsets.UTF_8))
            String(dec.doFinal(enc), Charsets.UTF_8)
        }.getOrNull()

        assertTrue(sprobujOdszyfrowac(kodParowania, aad) == kodSms)
        assertTrue(sprobujOdszyfrowac("ZZZZZZZZ", aad) == null)
        assertTrue(sprobujOdszyfrowac(kodParowania, "smsRelay:inny-uid") == null)
    }

    /**
     * Ekstrakcja kodu z treści SMS sklepu (odporność po 1.0.39): klasyczny
     * format `KOD: 123456`, wariant bez dwukropka/z myślnikiem oraz fallback
     * „Twój kod to 123456”. Wiadomości bez kodu i zbyt krótkie liczby muszą
     * zwracać null — inaczej relay mógłby opublikować śmieci.
     */
    /**
     * Bramki Play relay z powiadomień (Notification Listener): kod jest
     * akceptowany tylko od nadawcy sklepu. Lista pakietów aplikacji
     * Wiadomości żyje w klasie Play-only (`NasluchPowiadomienSms`), więc
     * tu testujemy wyłącznie wspólne helpery main: nadawcę i ekstrakcję.
     */
    @Test
    fun bramkaNadawcy_playRelayOdrzucaObcych() {
        assertTrue(NasluchSms.czyNadawcaSklepu("MarketUL"))
        assertTrue(NasluchSms.czyNadawcaSklepu("marketul"))
        assertFalse(NasluchSms.czyNadawcaSklepu("TwojBank"))
        assertFalse(NasluchSms.czyNadawcaSklepu(""))
        assertFalse(NasluchSms.czyNadawcaSklepu("+48123456789"))
        // Treść powiadomienia od MarketUL z kodem:
        assertEquals("482915", NasluchSms.wyciagnijKod("MarketUL: KOD: 482915"))
        assertEquals("482915", NasluchSms.wyciagnijKod("Twoj kod to 482915"))
    }

    /**
     * Kłódka odbiorcy (autoLogowanie) steruje relayem SMS w Play:
     * zielona (auto=true) → automatyczna publikacja bez pytania pracownika;
     * wszystkie zamknięte → ręczna decyzja; brak/zablokowani → brak publikacji.
     * Para: (zablokowany, autoLogowanie).
     */
    @Test
    fun trybRelaySms_wgKlodkiOdbiorcy() {
        assertEquals(
            SerwisParowania.TrybRelaySms.BRAK,
            SerwisParowania.trybRelaySmsZListy(emptyList())
        )
        assertEquals(
            SerwisParowania.TrybRelaySms.BRAK,
            SerwisParowania.trybRelaySmsZListy(listOf(true to true))
        )
        assertEquals(
            SerwisParowania.TrybRelaySms.AUTO,
            SerwisParowania.trybRelaySmsZListy(listOf(false to true))
        )
        assertEquals(
            SerwisParowania.TrybRelaySms.RECZNY,
            SerwisParowania.trybRelaySmsZListy(listOf(false to false))
        )
        // Mieszanka: jedna zamknięta kłódka blokuje AUTO i wymusza decyzję pracownika.
        assertEquals(
            SerwisParowania.TrybRelaySms.RECZNY,
            SerwisParowania.trybRelaySmsZListy(listOf(false to false, false to true))
        )
        // Zablokowany z otwartą kłódką nie liczy się.
        assertEquals(
            SerwisParowania.TrybRelaySms.RECZNY,
            SerwisParowania.trybRelaySmsZListy(listOf(true to true, false to false))
        )
    }

    @Test
    fun wyciagnijKod_rozneFormatytresciSms() {
        assertEquals("482915", NasluchSms.wyciagnijKod("KOD: 482915"))
        assertEquals("482915", NasluchSms.wyciagnijKod("kod:482915"))
        assertEquals("482915", NasluchSms.wyciagnijKod("KOD 482915"))
        assertEquals("482915", NasluchSms.wyciagnijKod("KOD-482915"))
        assertEquals(
            "482915",
            NasluchSms.wyciagnijKod("Twoj kod do logowania to 482915. Wazny 5 minut.")
        )
        assertNull(NasluchSms.wyciagnijKod("Twoje zamowienie jest gotowe do odbioru"))
        assertNull(NasluchSms.wyciagnijKod("KOD: 12"))
        assertNull(NasluchSms.wyciagnijKod(""))
    }

    /**
     * Parser powiadomień (MessagingStyle, ColorOS/Realme): treść jest w
     * wiadomościach, nadawca w tytule konwersacji. Sama liczba od obcego
     * nadawcy (bez mocnego formatu KOD:) musi być odrzucana.
     */
    @Test
    fun parserPowiadomien_messagingStyleINadawcaSklepu() {
        // Klasyczny SMS MarketUL w MessagingStyle: tytuł = nadawca, treść w wiadomości.
        val a = KodZPowiadomienia.wybierz(
            tytul = "MarketUL",
            wiadomosci = listOf("MarketUL" to "KOD: 482915"),
            bigText = "",
            linie = emptyList(),
            tekst = "1 nowa wiadomość"
        )
        assertEquals("482915", a?.kod)
        assertTrue(a?.czyOdSklepu == true)

        // Fallback „Twój kod to …” akceptowany tylko od nadawcy sklepu.
        val b = KodZPowiadomienia.wybierz(
            tytul = "MarketUL",
            wiadomosci = listOf("MarketUL" to "Twoj kod to 482915"),
            bigText = "",
            linie = emptyList(),
            tekst = ""
        )
        assertEquals("482915", b?.kod)

        // Obcy nadawca + słaby format (sama liczba) — odrzuć.
        val c = KodZPowiadomienia.wybierz(
            tytul = "TwojBank",
            wiadomosci = listOf("TwojBank" to "Kod to 482915"),
            bigText = "",
            linie = emptyList(),
            tekst = ""
        )
        assertNull(c?.kod)

        // Mocny format KOD: akceptowany nawet bez potwierdzonego nadawcy
        // (np. gdy tytuł konwersacji jest numerem, a nadawca w wiadomości).
        val d = KodZPowiadomienia.wybierz(
            tytul = "+48123456789",
            wiadomosci = listOf("+48123456789" to "KOD: 482915"),
            bigText = "",
            linie = emptyList(),
            tekst = ""
        )
        assertEquals("482915", d?.kod)
        assertFalse(d?.czyOdSklepu == true)

        // Najświeższa wiadomość wygrywa (MessagingStyle dokleja na koniec).
        val e = KodZPowiadomienia.wybierz(
            tytul = "MarketUL",
            wiadomosci = listOf(
                "MarketUL" to "KOD: 111111",
                "MarketUL" to "KOD: 482915"
            ),
            bigText = "",
            linie = emptyList(),
            tekst = ""
        )
        assertEquals("482915", e?.kod)
    }
}
