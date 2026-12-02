package shopunilever.dominik.pl.onboarding

/**
 * Profil wybrany podczas pierwszego uruchomienia.
 *
 * Wybór profilu nie wymusza żadnych uprawnień.
 * Klucze pozostają zgodne z istniejącymi SharedPreferences.
 */
enum class RolaUzytkownika(
    val klucz: String,
    val etykieta: String,
    val opis: String
) {
    PRACOWNIK(
        klucz = "pracownik",
        etykieta = "Pracownik",
        opis = "Profil pracownika aplikacji Sklep Unilever."
    ),

    RODZINA(
        klucz = "rodzina",
        etykieta = "Rodzina / znajomi",
        opis = "Profil rodzinny aplikacji Sklep Unilever."
    );

    companion object {
        fun zKlucza(klucz: String?): RolaUzytkownika? =
            entries.firstOrNull { it.klucz == klucz }
    }
}
