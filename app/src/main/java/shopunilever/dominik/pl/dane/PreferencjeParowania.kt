package shopunilever.dominik.pl.dane

import android.content.Context
import androidx.core.content.edit
import org.json.JSONArray
import org.json.JSONObject
import shopunilever.dominik.pl.firebase.StaleFirebase
import java.security.SecureRandom

object PreferencjeParowania {
    private const val PREFS = "sklep_parowanie_secure"
    private const val K_KOD = "kod_parowania"
    private const val K_UID = "firebase_uid"
    private const val K_AKTYWNY = "parowanie_aktywne"
    private const val K_HISTORIA = "historia_kodow_v1"
    private const val MAX_HISTORIA = 10

    data class HistorycznyKod(
        val kod: String,
        val uid: String
    )

    private fun prefs(context: Context) = SzyfrowanePrefs.pobierz(context, PREFS)

    fun kod(context: Context): String =
        prefs(context).getString(K_KOD, "") ?: ""

    fun uid(context: Context): String =
        prefs(context).getString(K_UID, "") ?: ""

    fun czyAktywne(context: Context): Boolean =
        prefs(context).getBoolean(K_AKTYWNY, false) && kod(context).isNotBlank()

    private fun poprawnyKod(kod: String): Boolean =
        kod.length == StaleFirebase.DLUGOSC_KODU &&
            kod.all { it in StaleFirebase.ALFABET }

    fun historia(context: Context): List<HistorycznyKod> {
        val raw = prefs(context).getString(K_HISTORIA, "[]") ?: "[]"
        return runCatching {
            val json = JSONArray(raw)
            val wynik = mutableListOf<HistorycznyKod>()
            for (i in 0 until json.length()) {
                val obj = json.optJSONObject(i) ?: continue
                val k = obj.optString("kod")
                val u = obj.optString("uid")
                if (poprawnyKod(k) && u.isNotBlank()) {
                    wynik.add(HistorycznyKod(k, u))
                }
            }
            wynik.distinctBy { it.uid to it.kod }.take(MAX_HISTORIA)
        }.getOrDefault(emptyList())
    }

    fun historiaDlaUid(context: Context, uid: String): List<HistorycznyKod> {
        if (uid.isBlank()) return emptyList()
        return historia(context).filter { it.uid == uid }
    }

    private fun zapiszHistorie(context: Context, lista: List<HistorycznyKod>) {
        val json = JSONArray()
        lista.take(MAX_HISTORIA).forEach {
            json.put(
                JSONObject().apply {
                    put("kod", it.kod)
                    put("uid", it.uid)
                }
            )
        }
        prefs(context).edit {
            putString(K_HISTORIA, json.toString())
        }
    }

    fun dodajDoHistorii(context: Context, kod: String, uid: String) {
        require(poprawnyKod(kod))
        require(uid.isNotBlank())
        val nowy = HistorycznyKod(kod, uid)
        val lista = listOf(nowy) + historia(context).filterNot { it.kod == kod && it.uid == uid }
        zapiszHistorie(context, lista)
    }

    fun zapisz(context: Context, kod: String, uid: String) {
        require(poprawnyKod(kod))
        require(uid.isNotBlank())
        dodajDoHistorii(context, kod, uid)
        prefs(context).edit {
            putString(K_KOD, kod)
            putString(K_UID, uid)
            putBoolean(K_AKTYWNY, true)
        }
    }

    /**
     * UID Firebase nadajnika bez wymuszania aktywnego kodu QR.
     * Potrzebne do publikacji Nowości, gdy konto sklepu jest zapisane,
     * a parowanie jeszcze nie zostało uruchomione.
     */
    fun zapiszUidNadajnika(context: Context, uid: String) {
        require(uid.isNotBlank())
        prefs(context).edit {
            putString(K_UID, uid)
        }
    }

    /** Czyści aktywny kod, zostawia lokalną historię (przywracanie QR). */
    fun wyczysc(context: Context) {
        prefs(context).edit {
            remove(K_KOD)
            remove(K_UID)
            remove(K_AKTYWNY)
        }
    }

    fun generujKod(): String {
        // SEC: kod parowania jest sekretem — MUSI być SecureRandom (nie kotlin.Random,
        // którego stan da się odtworzyć z obserwowalnych wyjść).
        val alfabet = StaleFirebase.ALFABET
        val random = SecureRandom()
        return buildString(StaleFirebase.DLUGOSC_KODU) {
            repeat(StaleFirebase.DLUGOSC_KODU) {
                append(alfabet[random.nextInt(alfabet.length)])
            }
        }
    }

    fun normalizuj(kod: String): String =
        kod.uppercase()
            .replace(Regex("[^A-Z0-9]"), "")
            .take(StaleFirebase.DLUGOSC_KODU)
}
