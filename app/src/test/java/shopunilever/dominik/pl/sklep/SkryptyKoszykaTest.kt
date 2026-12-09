package shopunilever.dominik.pl.sklep

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SkryptyKoszykaTest {

    @Test
    fun eksport_polls_i_raportuje_puste_ostatecznie() {
        // Polling zamiast jednej próby po 700 ms; pusty wynik dopiero po czasie/stronie koszyka.
        assertTrue(SkryptyKoszyka.EKSPORT.contains("setInterval"))
        assertTrue(SkryptyKoszyka.EKSPORT.contains("czyPusty"))
        assertTrue(SkryptyKoszyka.EKSPORT.contains("PUSTY_KOSZYK"))
        assertTrue(SkryptyKoszyka.EKSPORT.contains("#shopping-cart-table tr"))
    }

    @Test
    fun dodawanie_czeka_na_potwierdzenie_magento() {
        val js = SkryptyKoszyka.KLIKNIJ_DODAJ_DO_KOSZYKA
        // Sukces dopiero po tekście/liczniku/stronie koszyka — nie po samym kliku.
        assertTrue(js.contains("obserwujPotwierdzenie"))
        assertTrue(js.contains("dodano do koszyka"))
        assertTrue(js.contains("OK_LICZNIK"))
        assertTrue(js.contains("BRAK_POTWIERDZENIA"))
        assertTrue(js.contains("/checkout/cart"))
        assertFalse(js.contains("post(true, 'OK')\n                    return"))
        // SKIP_DUP nie jest już zgłaszany jako sukces.
        assertFalse(js.contains("'KOSZYK_DODANO', sukces: true"))
    }

    @Test
    fun odswiezenie_sekcji_koszyka_uzywa_customer_data() {
        assertTrue(SkryptyKoszyka.ODŚWIEŻ_SEKCJĘ_KOSZYKA.contains("Magento_Customer/js/customer-data"))
        assertTrue(SkryptyKoszyka.ODŚWIEŻ_SEKCJĘ_KOSZYKA.contains("invalidate"))
        assertTrue(SkryptyKoszyka.ODŚWIEŻ_SEKCJĘ_KOSZYKA.contains("KOSZYK_ODSWIEZONY"))
        assertTrue(SkryptyKoszyka.OBSERWATOR_DODAWANIA.contains("__sklepikKoszykObs"))
        assertTrue(SkryptyKoszyka.OBSERWATOR_DODAWANIA.contains("/checkout/cart/add"))
    }

    @Test
    fun ilosc_jest_ograniczona_i_wstrzykiwana() {
        // org.json.quote jest stubowane na JVM — ilość nie może zależeć od Android JSON.
        val js = SkryptyKoszyka.skryptKliknijDodajZIloscia(3)
        assertTrue(js.contains("\"3\""))
        assertTrue(js.contains("#qty.qty"))
        // Ekstremalne wartości są przycinane w Kotlinie (coerceIn 1..10000).
        assertTrue(SkryptyKoszyka.skryptKliknijDodajZIloscia(99999).contains("\"10000\""))
        assertTrue(SkryptyKoszyka.skryptKliknijDodajZIloscia(0).contains("\"1\""))
    }
}
