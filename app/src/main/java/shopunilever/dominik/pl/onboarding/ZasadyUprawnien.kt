package shopunilever.dominik.pl.onboarding

/**
 * Czysta logika onboardingu.
 *
 * Nie importuje Android SDK ani Compose.
 * Może być testowana lokalnie przez JUnit 4.
 */
object ZasadyUprawnien {

    const val POWIADOMIENIA = "powiadomienia"
    const val INSTALACJA = "instalacja"

    /**
     * Obie role otrzymują te same opcjonalne ustawienia.
     */
    fun dostepneOpcje(
        rola: RolaUzytkownika
    ): List<String> = when (rola) {
        RolaUzytkownika.PRACOWNIK -> listOf(
            POWIADOMIENIA,
            INSTALACJA
        )

        RolaUzytkownika.RODZINA -> listOf(
            POWIADOMIENIA,
            INSTALACJA
        )
    }

    /**
     * Żadne uprawnienie nie blokuje wejścia.
     *
     * Mapa zawiera rzeczywisty stan opcjonalnych uprawnień.
     * Pozostaje argumentem funkcji, aby zasada była jawna
     * i możliwa do testowania przy różnych odmowach.
     */
    @Suppress("UNUSED_PARAMETER")
    fun moznaWejsc(
        rola: RolaUzytkownika,
        przyznane: Map<String, Boolean>
    ): Boolean = true
}
