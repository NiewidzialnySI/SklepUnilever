package shopunilever.dominik.pl.onboarding

import android.Manifest
import android.os.Build
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.BatteryChargingFull
import androidx.compose.material.icons.rounded.Notifications
import androidx.compose.material.icons.rounded.Sms
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.ui.graphics.vector.ImageVector
import shopunilever.dominik.pl.BuildConfig

enum class RodzajProsby {
    /** Klasyczne runtime permissions (Activity Result). */
    RUNTIME,

    /** Ustawienia systemowe: nieznane źródła / instalacja APK. */
    INSTALACJA_APK,

    /** Ustawienia: wyłączenie optymalizacji baterii. */
    BATERIA,

    /** Ustawienia systemowe: dostęp do powiadomień (Notification Listener, Play relay SMS). */
    DOSTEP_POWIADOMIEN
}

/**
 * Jedna pozycja na ekranie uprawnień — zależna od roli.
 */
data class PozycjaUprawnienia(
    val id: String,
    val tytul: String,
    val opis: String,
    val ikona: ImageVector,
    val rodzaj: RodzajProsby,
    /** Jeśli false — nie blokuje wejścia do sklepu. */
    val wymagane: Boolean = true,
    val uprawnieniaRuntime: List<String> = emptyList()
)

object KatalogUprawnien {

    fun dlaRoli(rola: RolaUzytkownika): List<PozycjaUprawnienia> = when (rola) {
        RolaUzytkownika.PRACOWNIK -> pracownik()
        RolaUzytkownika.RODZINA -> rodzina()
    }

    /** Pracownik — pełny dostęp; SMS skrzynki tylko sideload (Play = User Consent). */
    private fun pracownik(): List<PozycjaUprawnienia> = buildList {
        if (BuildConfig.FEATURE_SMS_INBOX) {
            add(
                PozycjaUprawnienia(
                    id = "sms",
                    tytul = "SMS",
                    opis = "Odczyt kodu logowania ze sklepu firmowego (auto-logowanie) oraz przekazanie kodu urządzeniom rodziny. Bez tego: kod wpisujesz ręcznie, rodzina nie dostanie go automatycznie.",
                    ikona = Icons.Rounded.Sms,
                    rodzaj = RodzajProsby.RUNTIME,
                    wymagane = false,
                    uprawnieniaRuntime = listOf(
                        Manifest.permission.RECEIVE_SMS,
                        Manifest.permission.READ_SMS
                    )
                )
            )
        }
        add(pozycjaPowiadomienia(opisRodziny = false))
        if (BuildConfig.FEATURE_NOTIFICATION_SMS_RELAY) {
            // Play: bez READ_SMS — pracownik włącza dostęp do powiadomień
            // aplikacji Wiadomości; kod trafia do rodziny dopiero po jego zgodzie.
            add(
                PozycjaUprawnienia(
                    id = "dostep_powiadomien_sms",
                    tytul = "Dostęp do powiadomień",
                    opis = "Pozwala wykryć kod logowania z powiadomienia aplikacji Wiadomości także przy zamkniętej aplikacji i zablokowanym telefonie. Kod nie jest wysyłany do rodziny, dopóki nie dotkniesz „Przekaż”. Możesz pominąć — kod wpiszesz wtedy ręcznie.",
                    ikona = Icons.Rounded.Sms,
                    rodzaj = RodzajProsby.DOSTEP_POWIADOMIEN,
                    wymagane = false
                )
            )
        }
        if (BuildConfig.FEATURE_SIDELOAD_UPDATE) {
            add(pozycjaAktualizacji())
            // Audyt Play: prośba o wyłączenie optymalizacji baterii WYŁĄCZNIE w sideload
            // (Play odrzuca deklarację REQUEST_IGNORE_BATTERY_OPTIMIZATIONS bez uzasadnienia).
            // W wersji Play pozycja nie występuje — sync/powiadomienia działają bez niej.
            add(
                PozycjaUprawnienia(
                    id = "bateria",
                    tytul = "Praca w tle",
                    opis = "Wyłączenie optymalizacji baterii, żeby sync i powiadomienia działały także gdy telefon śpi.",
                    ikona = Icons.Rounded.BatteryChargingFull,
                    rodzaj = RodzajProsby.BATERIA,
                    wymagane = false
                )
            )
        }
    }

    /** Rodzina / znajomi — bez SMS; aktualizacja APK tylko sideload. */
    private fun rodzina(): List<PozycjaUprawnienia> = buildList {
        add(pozycjaPowiadomienia(opisRodziny = true))
        if (BuildConfig.FEATURE_SIDELOAD_UPDATE) {
            add(pozycjaAktualizacji())
        }
    }

    private fun pozycjaPowiadomienia(opisRodziny: Boolean): PozycjaUprawnienia {
        val runtime = if (Build.VERSION.SDK_INT >= 33) {
            listOf(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            emptyList()
        }
        return PozycjaUprawnienia(
            id = "powiadomienia",
            tytul = "Powiadomienia",
            opis = if (opisRodziny) {
                "Informacje o dostępie do sklepu, parowaniu z telefonem pracownika i statusie zakupów."
            } else {
                "Alerty o logowaniu, prośbach o dostęp od rodziny oraz statusie synchronizacji."
            },
            ikona = Icons.Rounded.Notifications,
            rodzaj = RodzajProsby.RUNTIME,
            wymagane = false,
            uprawnieniaRuntime = runtime
        )
    }

    private fun pozycjaAktualizacji() = PozycjaUprawnienia(
        id = "instalacja",
        tytul = "Instalacja aktualizacji",
        opis = "Pozwala zainstalować nową wersję aplikacji bezpośrednio z okna aktualizacji. Możesz pominąć i włączyć później.",
        ikona = Icons.Rounded.SystemUpdate,
        rodzaj = RodzajProsby.INSTALACJA_APK,
        wymagane = false
    )
}
