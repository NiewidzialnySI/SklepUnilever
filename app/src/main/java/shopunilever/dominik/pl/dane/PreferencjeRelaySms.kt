package shopunilever.dominik.pl.dane

import android.content.Context
import androidx.core.content.edit

/**
 * Play-only: oczekujący kod SMS wykryty z powiadomienia aplikacji Wiadomości
 * (NotificationListenerService), ZANIM pracownik zdecyduje o przekazaniu.
 *
 * Kod jest trzymany WYŁĄCZNIE lokalnie, w szyfrowanych preferencjach
 * (AES256-GCM), przez maksymalnie [OKNO_MS] (5 min — zgodnie z regułą RTDB
 * `ts > now - 300000`). Do Firebase nic nie trafia, dopóki pracownik nie
 * kliknie „Przekaż do rodziny”. Pełna treść SMS-a nigdy nie jest zapisywana.
 */
object PreferencjeRelaySms {
    private const val PREFS = "sklep_relay_sms_secure"
    private const val K_KOD = "oczekujacy_kod_sms"
    private const val K_TS = "oczekujacy_kod_ts"
    private const val K_ID = "oczekujacy_kod_id"

    /** Okno ważności oczekiwanego kodu (zgodne z walidacją smsRelay w RTDB). */
    const val OKNO_MS: Long = 5 * 60_000L

    private fun prefs(context: Context) = SzyfrowanePrefs.pobierz(context, PREFS)

    /** Zapisuje nowy oczekujący kod (nadpisuje poprzedni). Zwraca znacznik wpisu. */
    @Synchronized
    fun zapisz(context: Context, kod: String, czasOtrzymaniaMs: Long, idWpisu: String): String {
        require(kod.length in 4..12) { "Nieprawidłowy kod SMS" }
        prefs(context).edit {
            putString(K_KOD, kod)
            putLong(K_TS, czasOtrzymaniaMs)
            putString(K_ID, idWpisu)
        }
        return idWpisu
    }

    /** Oczekujący kod, jeśli istnieje i nie przekroczył okna 5 minut. */
    fun pobierz(context: Context): Triple<String, Long, String>? {
        val p = prefs(context)
        val kod = p.getString(K_KOD, "") ?: ""
        val ts = p.getLong(K_TS, 0L)
        val id = p.getString(K_ID, "") ?: ""
        if (kod.length !in 4..12 || id.isBlank() || ts <= 0L) return null
        val teraz = System.currentTimeMillis()
        if (ts > teraz || ts <= teraz - OKNO_MS) {
            wyczysc(context)
            return null
        }
        return Triple(kod, ts, id)
    }

    /** Identyfikator bieżącego wpisu (do decyzji z powiadomienia). */
    fun idBiezacy(context: Context): String =
        prefs(context).getString(K_ID, "") ?: ""

    /** Czyści oczekujący kod tylko, gdy wpis nadal ma oczekiwany identyfikator. */
    @Synchronized
    fun wyczyscJesliId(context: Context, idWpisu: String): Boolean {
        if (idWpisu.isNotBlank() && idBiezacy(context) != idWpisu) return false
        wyczysc(context)
        return true
    }

    fun wyczysc(context: Context) {
        prefs(context).edit {
            remove(K_KOD)
            remove(K_TS)
            remove(K_ID)
        }
    }
}
