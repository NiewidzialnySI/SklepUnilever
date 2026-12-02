package shopunilever.dominik.pl.onboarding

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ZasadyUprawnienTest {

    @Test
    fun pracownikBezUprawnienMozeWejsc() {
        val wynik = ZasadyUprawnien.moznaWejsc(
            RolaUzytkownika.PRACOWNIK,
            emptyMap()
        )

        assertTrue(wynik)
    }

    @Test
    fun rodzinaBezUprawnienMozeWejsc() {
        val wynik = ZasadyUprawnien.moznaWejsc(
            RolaUzytkownika.RODZINA,
            emptyMap()
        )

        assertTrue(wynik)
    }

    @Test
    fun odmowaPowiadomienNieBlokujePracownika() {
        val wynik = ZasadyUprawnien.moznaWejsc(
            RolaUzytkownika.PRACOWNIK,
            mapOf(
                ZasadyUprawnien.POWIADOMIENIA to false,
                ZasadyUprawnien.INSTALACJA to true
            )
        )

        assertTrue(wynik)
    }

    @Test
    fun odmowaInstalacjiNieBlokujeRodziny() {
        val wynik = ZasadyUprawnien.moznaWejsc(
            RolaUzytkownika.RODZINA,
            mapOf(
                ZasadyUprawnien.POWIADOMIENIA to true,
                ZasadyUprawnien.INSTALACJA to false
            )
        )

        assertTrue(wynik)
    }

    @Test
    fun odmowaWszystkichUprawnienNieBlokujeWejscia() {
        for (rola in RolaUzytkownika.entries) {
            val wynik = ZasadyUprawnien.moznaWejsc(
                rola,
                mapOf(
                    ZasadyUprawnien.POWIADOMIENIA to false,
                    ZasadyUprawnien.INSTALACJA to false
                )
            )

            assertTrue(wynik)
        }
    }

    @Test
    fun wszystkiePrzyznanePozwalajaWejsc() {
        for (rola in RolaUzytkownika.entries) {
            val wynik = ZasadyUprawnien.moznaWejsc(
                rola,
                mapOf(
                    ZasadyUprawnien.POWIADOMIENIA to true,
                    ZasadyUprawnien.INSTALACJA to true
                )
            )

            assertTrue(wynik)
        }
    }

    @Test
    fun obieRoleMajaTeSameOpcje() {
        val pracownik = ZasadyUprawnien.dostepneOpcje(
            RolaUzytkownika.PRACOWNIK
        )

        val rodzina = ZasadyUprawnien.dostepneOpcje(
            RolaUzytkownika.RODZINA
        )

        assertEquals(pracownik, rodzina)
    }

    @Test
    fun katalogZawieraTylkoDwieOpcje() {
        for (rola in RolaUzytkownika.entries) {
            val opcje = ZasadyUprawnien.dostepneOpcje(rola)

            assertEquals(2, opcje.size)
            assertEquals(
                listOf(
                    ZasadyUprawnien.POWIADOMIENIA,
                    ZasadyUprawnien.INSTALACJA
                ),
                opcje
            )
        }
    }

    @Test
    fun katalogNieZawieraSmsAniBaterii() {
        for (rola in RolaUzytkownika.entries) {
            val opcje = ZasadyUprawnien.dostepneOpcje(rola)

            assertFalse(opcje.contains("sms"))
            assertFalse(opcje.contains("bateria"))
        }
    }

    @Test
    fun kluczeRolPozostajaZgodne() {
        assertEquals(
            "pracownik",
            RolaUzytkownika.PRACOWNIK.klucz
        )

        assertEquals(
            "rodzina",
            RolaUzytkownika.RODZINA.klucz
        )
    }

    @Test
    fun odczytZapisanejRoliDziala() {
        assertEquals(
            RolaUzytkownika.PRACOWNIK,
            RolaUzytkownika.zKlucza("pracownik")
        )

        assertEquals(
            RolaUzytkownika.RODZINA,
            RolaUzytkownika.zKlucza("rodzina")
        )
    }

    @Test
    fun nieznanaRolaNieJestAkceptowana() {
        assertEquals(
            null,
            RolaUzytkownika.zKlucza("nieznana")
        )

        assertEquals(
            null,
            RolaUzytkownika.zKlucza(null)
        )
    }
}
