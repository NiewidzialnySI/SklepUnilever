package shopunilever.dominik.pl.sklep

import android.Manifest
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.database.ContentObserver
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.provider.Telephony
import android.util.Log
import androidx.core.content.ContextCompat
import shopunilever.dominik.pl.BuildConfig

/**
 * Odczyt kodu logowania z przychodzących SMS.
 * Broadcast RECEIVE_SMS + ContentObserver; awaryjny polling na wątku IO (nie UI).
 *
 * Tylko SMS nowsze niż [odKiedyMs] — bez „podbierania” starego kodu z inboxu.
 * PERF: wątek IO startuje w [start], kończy w [stop].
 * FGS ([trybTla]): tylko broadcast + observer, bez pollingu.
 */
class NasluchSms(
    private val kontekst: Context,
    private val odKiedyMs: Long,
    /** true = FGS nadajnika: broadcast + observer, bez pollingu awaryjnego (PERF-05). */
    private val trybTla: Boolean = false,
    private val onKod: (kod: String, otrzymanoMs: Long) -> Unit
) {
    private val mainHandler = Handler(Looper.getMainLooper())

    private var watekIo: HandlerThread? = null

    @Volatile
    private var ioHandler: Handler? = null

    @Volatile
    private var aktywny = false

    @Volatile
    private var startMs = 0L

    private var odbiornikZarejestrowany = false
    private var obserwatorZarejestrowany = false

    private var ostatniZgloszony: String? = null

    private val blokada = Any()

    /** PERF-05: debounce — content://sms zmienia się kilka razy na jeden SMS. */
    private val skanPoZmianie = Runnable {
        if (aktywny) skanujSkrzynke()
    }

    /** false = brak uprawnień albo zatrzymany (tryb ograniczony). */
    val czyAktywny: Boolean
        get() = aktywny

    private val odbiorca = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (!aktywny || intent?.action != Telephony.Sms.Intents.SMS_RECEIVED_ACTION) return
            val msgs = Telephony.Sms.Intents.getMessagesFromIntent(intent) ?: return
            val nadawca = msgs.firstOrNull()?.originatingAddress.orEmpty()
            if (!czyNadawcaSklepu(nadawca)) return
            val tresc = msgs.joinToString("") { it.messageBody.orEmpty() }
            val czas = msgs.maxOfOrNull { it.timestampMillis } ?: System.currentTimeMillis()
            if (czas < odKiedyMs) return
            wyciagnijKod(tresc)?.let { zglos(it, czas) }
        }
    }

    private val obserwator = object : ContentObserver(mainHandler) {
        override fun onChange(selfChange: Boolean) {
            if (!aktywny) return
            val h = ioHandler ?: return
            h.removeCallbacks(skanPoZmianie)
            h.postDelayed(skanPoZmianie, DEBOUNCE_OBSERWATORA_MS)
        }
    }

    private val polling = object : Runnable {
        override fun run() {
            if (!aktywny) return
            // PERF-05: polling tylko awaryjnie i tylko w oknie oczekiwania na kod
            if (System.currentTimeMillis() - startMs > OKNO_POLLINGU_MS) {
                Log.i(TAG, "Polling awaryjny zakończony (limit czasu)")
                return
            }
            skanujSkrzynke()
            if (aktywny) {
                ioHandler?.postDelayed(this, INTERWAL_POLLINGU_MS)
            }
        }
    }

    fun start() {
        synchronized(blokada) {
            if (aktywny) return

            val mozeOdbierac = czyMozeOdbierac(kontekst)
            val mozeCzytac = czyMozeCzytacSkrzynke(kontekst)
            if (!mozeOdbierac && !mozeCzytac) {
                // UX-01: tryb ograniczony — kod wpisywany ręcznie, bez SecurityException
                Log.i(TAG, "Brak uprawnień SMS — nasłuch nieaktywny")
                return
            }

            val thread = HandlerThread("NasluchSms-IO")
            thread.start()
            watekIo = thread
            ioHandler = Handler(thread.looper)
            startMs = System.currentTimeMillis()
            aktywny = true

            if (mozeOdbierac) {
                try {
                    val filtr = IntentFilter(Telephony.Sms.Intents.SMS_RECEIVED_ACTION)
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        kontekst.registerReceiver(odbiorca, filtr, Context.RECEIVER_EXPORTED)
                    } else {
                        @Suppress("UnspecifiedRegisterReceiverFlag")
                        kontekst.registerReceiver(odbiorca, filtr)
                    }
                    odbiornikZarejestrowany = true
                } catch (_: Exception) {
                    Log.w(TAG, "Nie udało się zarejestrować odbiornika SMS")
                }
            }

            if (mozeCzytac) {
                try {
                    kontekst.contentResolver.registerContentObserver(
                        Uri.parse("content://sms"),
                        true,
                        obserwator
                    )
                    obserwatorZarejestrowany = true
                } catch (_: Exception) {
                    Log.w(TAG, "Nie udało się zarejestrować obserwatora SMS")
                }

                ioHandler?.post {
                    if (aktywny) skanujSkrzynke()
                }
                // PERF-05: FGS bez pollingu — broadcast + observer wystarczą
                if (!trybTla) {
                    ioHandler?.postDelayed(polling, INTERWAL_POLLINGU_MS)
                }
            }
        }
    }

    fun stop() {
        synchronized(blokada) {
            aktywny = false
            ioHandler?.removeCallbacksAndMessages(null)

            if (odbiornikZarejestrowany) {
                try {
                    kontekst.unregisterReceiver(odbiorca)
                } catch (_: Exception) {
                }
                odbiornikZarejestrowany = false
            }

            if (obserwatorZarejestrowany) {
                try {
                    kontekst.contentResolver.unregisterContentObserver(obserwator)
                } catch (_: Exception) {
                }
                obserwatorZarejestrowany = false
            }

            watekIo?.quitSafely()
            watekIo = null
            ioHandler = null
            mainHandler.removeCallbacksAndMessages(null)
        }
    }

    private fun skanujSkrzynke() {
        if (!aktywny) return
        try {
            val uri = Uri.parse("content://sms/inbox")
            kontekst.contentResolver.query(
                uri,
                arrayOf("address", "body", "date"),
                "date >= ?",
                arrayOf(odKiedyMs.toString()),
                "date DESC"
            )?.use { c ->
                val iAddr = c.getColumnIndex("address")
                val iBody = c.getColumnIndex("body")
                val iDate = c.getColumnIndex("date")
                if (iBody < 0) return
                var odczytane = 0
                while (c.moveToNext() && odczytane < 12) {
                    if (!aktywny) return
                    odczytane++
                    val nadawca = if (iAddr >= 0) c.getString(iAddr).orEmpty() else ""
                    if (!czyNadawcaSklepu(nadawca)) continue
                    val body = c.getString(iBody).orEmpty()
                    val data = if (iDate >= 0) c.getLong(iDate) else System.currentTimeMillis()
                    if (data < odKiedyMs) continue
                    wyciagnijKod(body)?.let {
                        zglos(it, data)
                        return
                    }
                }
            }
        } catch (_: Exception) {
            Log.w(TAG, "Nie udało się odczytać skrzynki SMS")
        }
    }

    private fun zglos(kod: String, otrzymanoMs: Long) {
        synchronized(blokada) {
            if (!aktywny) return
            if (kod == ostatniZgloszony) return
            ostatniZgloszony = kod
        }

        Log.i(TAG, "Odebrano nowy kod SMS")

        if (!aktywny) return
        BusSms.emituj(kod, otrzymanoMs)

        mainHandler.post {
            if (aktywny) onKod(kod, otrzymanoMs)
        }
    }

    companion object {
        private const val TAG = "NasluchSms"
        private const val INTERWAL_POLLINGU_MS = 30_000L
        /** Polling awaryjny max 5 min (≈10 skanów) zamiast bez końca. */
        private const val OKNO_POLLINGU_MS = 5 * 60_000L
        private const val DEBOUNCE_OBSERWATORA_MS = 400L

        /** Realme inbox: address=MarketUL, body=`KOD: 123456`. */
        private val WZORZEC_KODU_SKLEPU =
            Regex("""(?i)\bKOD:?[\s\-]*(\d{4,8})\b""")

        /**
         * Fallback dla wariantów treści od nadawcy sklepu (np. „Twój kod do
         * logowania to 123456”): samotna grupa 4–8 cyfr w krótkiej wiadomości
         * ze słowem „kod”. Używany WYŁĄCZNIE po odrzuceniu głównego wzorca,
         * więc cudze SMS-y z liczbami nie są mylone z kodem sklepu.
         */
        private val WZORZEC_KOD_FALLBACK =
            Regex("""(?i)\bkod\b[^\d]{0,40}?(\d{4,8})\b""")

        fun czyMozeOdbierac(context: Context): Boolean =
            BuildConfig.FEATURE_SMS_INBOX &&
                ContextCompat.checkSelfPermission(context, Manifest.permission.RECEIVE_SMS) ==
                PackageManager.PERMISSION_GRANTED

        fun czyMozeCzytacSkrzynke(context: Context): Boolean =
            BuildConfig.FEATURE_SMS_INBOX &&
                ContextCompat.checkSelfPermission(context, Manifest.permission.READ_SMS) ==
                PackageManager.PERMISSION_GRANTED

        /**
         * Sideload: uprawnienia skrzynki. Play: User Consent nie wymaga runtime SMS —
         * zwraca false (tryb ręczny / [SmsZgodaKoordynator]).
         */
        fun czyMaUprawnieniaOdbioru(context: Context): Boolean =
            czyMozeOdbierac(context) || czyMozeCzytacSkrzynke(context)

        /** true = build z odczytem skrzynki (nie Play). */
        fun czySkrzynkaDostepna(): Boolean = BuildConfig.FEATURE_SMS_INBOX

        fun czyNadawcaSklepu(address: String): Boolean {
            val a = address.trim()
            if (a.isEmpty()) return false
            return a.equals("MarketUL", ignoreCase = true) ||
                a.contains("MarketUL", ignoreCase = true)
        }

        /** Czy treść zawiera MOCNY format `KOD: ######` (główny wzorzec sklepu). */
        fun czyMocnyFormatKodu(tresc: String): Boolean =
            WZORZEC_KODU_SKLEPU.containsMatchIn(tresc.trim())

        fun wyciagnijKod(tresc: String): String? {
            val t = tresc.trim()
            WZORZEC_KODU_SKLEPU.find(t)?.groupValues?.getOrNull(1)?.let { return it }
            // Warianty typu „Kod: 123456” / „Twój kod to 123456” — tylko od
            // nadawcy sklepu (wywołujący sprawdza czyNadawcaSklepu), więc
            // ryzyko pomyłki z cudzą liczbą jest minimalne.
            if (t.length <= 300) {
                WZORZEC_KOD_FALLBACK.find(t)?.groupValues?.getOrNull(1)?.let { return it }
            }
            return null
        }

        /**
         * Jednorazowy skan skrzynki (lookback) — najnowszy kod sklepu nie
         * starszy niż [odKiedyMs]. Zwraca parę (kod, dataSms) albo null.
         * Używany przez manifestowy odbiornik relay oraz przy starcie FGS,
         * gdy SMS przyszedł zanim usługa zdążyła się zarejestrować.
         * Wymaga READ_SMS; bez uprawnienia zwraca null (cicho).
         */
        fun najnowszyKodSklepuOd(context: Context, odKiedyMs: Long): Pair<String, Long>? {
            if (!czyMozeCzytacSkrzynke(context)) return null
            return try {
                val uri = Uri.parse("content://sms/inbox")
                context.contentResolver.query(
                    uri,
                    arrayOf("address", "body", "date"),
                    "date >= ?",
                    arrayOf(odKiedyMs.toString()),
                    "date DESC"
                )?.use { c ->
                    val iAddr = c.getColumnIndex("address")
                    val iBody = c.getColumnIndex("body")
                    val iDate = c.getColumnIndex("date")
                    if (iBody < 0) return null
                    var odczytane = 0
                    var wynik: Pair<String, Long>? = null
                    while (c.moveToNext() && odczytane < 12 && wynik == null) {
                        odczytane++
                        val nadawca = if (iAddr >= 0) c.getString(iAddr).orEmpty() else ""
                        if (!czyNadawcaSklepu(nadawca)) continue
                        val body = c.getString(iBody).orEmpty()
                        val data = if (iDate >= 0) c.getLong(iDate) else System.currentTimeMillis()
                        if (data < odKiedyMs) continue
                        wyciagnijKod(body)?.let { wynik = it to data }
                    }
                    wynik
                }
            } catch (_: Exception) {
                null
            }
        }
    }
}
