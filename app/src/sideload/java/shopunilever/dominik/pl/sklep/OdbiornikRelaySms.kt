package shopunilever.dominik.pl.sklep

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.provider.Telephony
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import shopunilever.dominik.pl.dane.PreferencjeParowania
import shopunilever.dominik.pl.firebase.SerwisParowania

/**
 * Manifestowy odbiornik SMS — WYŁĄCZNIE flavor sideload (deklaracja w
 * src/sideload/AndroidManifest.xml; flavor play tej klasy nie zawiera).
 *
 * Po co: dotychczas SMS łapał tylko dynamiczny odbiornik rejestrowany przez
 * FGS/WebView. Gdy Realme uśpiło proces (agresywna optymalizacja baterii),
 * żaden SMS nie docierał do aplikacji i relay nigdy nie powstawał — rodzina
 * nie dostawała kodu. Odbiornik manifestowy jest budzony przez system przy
 * każdym SMS-ie, niezależnie od stanu procesu.
 *
 * Bezpieczeństwo / oszczędność baterii (fail-closed na każdym kroku):
 * 1) odrzuca wszystko poza nadawcą sklepu (MarketUL) i poprawnym kodem,
 * 2) działa tylko przy aktywnym parowaniu nadajnika,
 * 3) publikuje WYŁĄCZNIE, gdy istnieje ≥1 sparowany, niezablokowany odbiorca
 *    (odczyt RTDB przed zapisem relay),
 * 4) do RTDB trafia wyłącznie ciphertext AES-256-GCM kluczem z kodu
 *    parowania (AAD `smsRelay:$uid`) — wzorzec jak credentials/relay v2.
 * Treść SMS nigdy nie jest logowana ani wysyłana — tylko sam kod + ts.
 */
class OdbiornikRelaySms : BroadcastReceiver() {

    override fun onReceive(context: Context?, intent: Intent?) {
        val ctx = context ?: return
        if (intent?.action != Telephony.Sms.Intents.SMS_RECEIVED_ACTION) return
        if (!NasluchSms.czyMaUprawnieniaOdbioru(ctx)) return
        if (!PreferencjeParowania.czyAktywne(ctx)) return

        val msgs = Telephony.Sms.Intents.getMessagesFromIntent(intent) ?: return
        val nadawca = msgs.firstOrNull()?.originatingAddress.orEmpty()
        if (!NasluchSms.czyNadawcaSklepu(nadawca)) return
        val tresc = msgs.joinToString("") { it.messageBody.orEmpty() }
        val czas = msgs.maxOfOrNull { it.timestampMillis } ?: System.currentTimeMillis()
        val kod = NasluchSms.wyciagnijKod(tresc) ?: return

        // goAsync: daj korutynie czas na odczyt odbiorców + zapis relay bez
        // zabijania procesu zaraz po onReceive.
        val pending = goAsync()
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                if (SerwisParowania.czyMaAktywnychOdbiorcow(ctx)) {
                    SerwisParowania.publikujKodSms(ctx, kod, czas)
                    Log.i(TAG, "Opublikowano kod SMS do relay (manifest)")
                } else {
                    Log.i(TAG, "SMS sklepu odebrany, brak aktywnych odbiorców — bez publikacji")
                }
            } catch (e: Exception) {
                // Nigdy nie logujemy kodu ani treści SMS — tylko typ błędu.
                Log.w(TAG, "Publikacja relay SMS nieudana: ${e.javaClass.simpleName}")
            } finally {
                pending.finish()
            }
        }
    }

    companion object {
        private const val TAG = "OdbiornikRelaySms"

        /**
         * Jednorazowy skan skrzynki (lookback 5 min) — wywoływany np. przy
         * starcie aplikacji. Publikuje najnowszy kod sklepu, jeśli relay
         * wymaga odświeżenia. Zwraca true, gdy kod został opublikowany.
         * Bezpieczny do wołania z UI: wszystkie bramki fail-closed.
         */
        suspend fun opublikujNajnowszyKodZeSkrzynki(context: Context): Boolean {
            val ctx = context.applicationContext
            if (!NasluchSms.czyMozeCzytacSkrzynke(ctx)) return false
            if (!PreferencjeParowania.czyAktywne(ctx)) return false
            val od = System.currentTimeMillis() - OKNO_MS
            val (kod, czasSms) = NasluchSms.najnowszyKodSklepuOd(ctx, od) ?: return false
            if (!SerwisParowania.czyMaAktywnychOdbiorcow(ctx)) return false
            SerwisParowania.publikujKodSms(ctx, kod, czasSms)
            Log.i(TAG, "Opublikowano kod SMS ze skrzynki (lookback)")
            return true
        }

        private const val OKNO_MS = 5 * 60_000L
    }
}
