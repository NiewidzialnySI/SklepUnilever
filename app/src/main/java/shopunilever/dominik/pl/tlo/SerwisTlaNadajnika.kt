package shopunilever.dominik.pl.tlo

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import shopunilever.dominik.pl.MainActivity
import shopunilever.dominik.pl.R
import shopunilever.dominik.pl.dane.PreferencjeParowania
import shopunilever.dominik.pl.firebase.SerwisParowania
import shopunilever.dominik.pl.sklep.BusSms
import shopunilever.dominik.pl.sklep.NasluchSms

/**
 * Tło pracownika tylko gdy są sparowane urządzenia (odbiorcy):
 * nasłuch SMS → publikacja kodu do Firebase (rodzina loguje się bez otwierania apki).
 * Bez odbiorców FGS jest wyłączony — pracownik używa lokalnego NasluchSms w WebView.
 * Cicha, stała notyfikacja (wymóg FGS) — bez spamowania o każdej prośbie.
 */
class SerwisTlaNadajnika : Service() {

    private val zakres = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var nasluchSms: NasluchSms? = null
    private var ostatniKod: String? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == AKCJA_STOP) {
            stopSelfSafe()
            return START_NOT_STICKY
        }

        // Po startForegroundService trzeba wejść w foreground, zanim się zatrzymamy.
        val wForeground = runCatching {
            startForegroundBezpiecznie(zbudujNotyfikacje())
        }.isSuccess
        if (!wForeground) {
            Log.w(TAG, "Nie udało się wejść w foreground — zatrzymuję")
            stopSelfSafe()
            return START_NOT_STICKY
        }

        if (!PreferencjeParowania.czyAktywne(this)) {
            stopSelfSafe()
            return START_NOT_STICKY
        }

        // UX-01: tryb ograniczony — bez uprawnień SMS nadajnik nie ma czego słuchać
        if (!NasluchSms.czyMaUprawnieniaOdbioru(this)) {
            Log.i(TAG, "Brak uprawnień SMS — nadajnik w tle wyłączony")
            stopSelfSafe()
            return START_NOT_STICKY
        }

        ustawDziala(true)

        if (nasluchSms?.czyAktywny != true) {
            nasluchSms?.stop()
            // Sekwencyjnie: najpierw sesja Auth = UID nadajnika, dopiero potem
            // nasłuch. Wcześniej czyszczenie relay było asynchroniczne i mogło
            // wykonać się PO świeżej publikacji (wyścig kasujący nowy kod) —
            // dlatego relay NIE jest tu czyszczony: nowy kod sam go nadpisze,
            // a rodzina i tak odrzuca stare wpisy po polu ts.
            BusSms.wyczysc()
            zakres.launch {
                // Stop w międzyczasie (zakres anulowany w onDestroy) przerywa
                // tę korutynę — nasłuch nie wstaje po zatrzymaniu usługi.
                runCatching { SerwisParowania.upewnijSesjeNadajnika(this@SerwisTlaNadajnika) }
                ensureActive()
                // Lookback 5 min: SMS, który przyszedł zanim FGS zdążył się
                // zarejestrować (np. po zabiciu procesu przez Realme), nie
                // przepada — publikujemy go teraz. Rodzina odrzuci go, jeśli
                // jest starszy niż jej kliknięcie „Zaloguj” (ts <= odKiedy).
                val od = System.currentTimeMillis() - LOOKBACK_MS
                nasluchSms = NasluchSms(
                    kontekst = applicationContext,
                    odKiedyMs = od,
                    trybTla = true,
                    onKod = { kod, otrzymanoMs -> naKodSms(kod, otrzymanoMs) }
                ).also { it.start() }
                if (nasluchSms?.czyAktywny == true) {
                    Log.i(TAG, "Nasłuch SMS w tle uruchomiony")
                } else {
                    Log.w(TAG, "Nasłuch SMS w tle nieaktywny")
                }
            }
        }

        return START_STICKY
    }

    private fun naKodSms(kod: String, otrzymanoMs: Long) {
        if (kod.length < 4 || kod == ostatniKod) return
        ostatniKod = kod
        // BusSms emit już w NasluchSms.zglos — tu tylko relay Firebase (ts = czas SMS)
        zakres.launch {
            runCatching {
                SerwisParowania.publikujKodSms(applicationContext, kod, otrzymanoMs)
                Log.i(TAG, "Opublikowano kod SMS do relay")
            }.onFailure {
                Log.w(TAG, "Nie udało się opublikować kodu SMS do relay")
            }
        }
    }

    private fun startForegroundBezpiecznie(notyfikacja: Notification) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(
                ID_NOTYFIKACJI,
                notyfikacja,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            )
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(ID_NOTYFIKACJI, notyfikacja)
        } else {
            @Suppress("DEPRECATION")
            startForeground(ID_NOTYFIKACJI, notyfikacja)
        }
    }

    private fun zbudujNotyfikacje(): Notification {
        upewnijKanal(this)
        val pending = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, KANAL)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle("Parowanie")
            .setContentText("SMS w tle")
            .setOngoing(true)
            .setSilent(true)
            .setShowWhen(false)
            .setPriority(NotificationCompat.PRIORITY_MIN)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setContentIntent(pending)
            .build()
    }

    private fun stopSelfSafe() {
        nasluchSms?.stop()
        nasluchSms = null
        ustawDziala(false)
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        nasluchSms?.stop()
        nasluchSms = null
        ustawDziala(false)
        zakres.cancel()
        super.onDestroy()
    }

    companion object {
        private const val TAG = "SerwisTlaNadajnika"
        private const val KANAL = "parowanie_tlo"
        private const val ID_NOTYFIKACJI = 7201
        /** Lookback skrzynki przy starcie FGS (zgodny z oknem ważności relay po stronie rodziny). */
        private const val LOOKBACK_MS = 5 * 60_000L
        private const val AKCJA_STOP = "shopunilever.STOP_TLO_NADAJNIKA"

        /** PERF-06: obserwowalny stan FGS — ekran sklepu przełącza źródło kodu w locie. */
        private val _stanDzialania = MutableStateFlow(false)
        val stanDzialania: StateFlow<Boolean> = _stanDzialania.asStateFlow()

        val dziala: Boolean
            get() = _stanDzialania.value

        private fun ustawDziala(wartosc: Boolean) {
            _stanDzialania.value = wartosc
        }

        fun upewnijKanal(context: Context) {
            val mgr = context.getSystemService(NotificationManager::class.java) ?: return
            val kanal = NotificationChannel(
                KANAL,
                "Parowanie w tle",
                NotificationManager.IMPORTANCE_MIN
            ).apply {
                description = "Cicha usługa przekazywania kodów SMS"
                setShowBadge(false)
            }
            mgr.createNotificationChannel(kanal)
        }

        /**
         * FGS tylko przy aktywnym parowaniu i ≥1 odbiorcy (relay SMS dla rodziny).
         * Sam kod QR bez sparowanych urządzeń nie trzyma pollingu SMS 24/7.
         */
        fun odswiezWgOdbiorcow(context: Context, liczbaOdbiorcow: Int) {
            if (!PreferencjeParowania.czyAktywne(context) ||
                liczbaOdbiorcow <= 0 ||
                !NasluchSms.czyMaUprawnieniaOdbioru(context)
            ) {
                zatrzymaj(context)
                return
            }
            if (dziala) return
            upewnijKanal(context)
            val intent = Intent(context, SerwisTlaNadajnika::class.java)
            ContextCompat.startForegroundService(context, intent)
        }

        /** Alias — bez liczby odbiorców nie startujemy (oszczędność baterii). */
        fun uruchomJesliTrzeba(context: Context) {
            // Bez wiedzy o odbiorcach nie włączaj FGS „na zapas”
            if (!PreferencjeParowania.czyAktywne(context)) {
                zatrzymaj(context)
            }
        }

        fun zatrzymaj(context: Context) {
            val intent = Intent(context, SerwisTlaNadajnika::class.java).apply {
                action = AKCJA_STOP
            }
            runCatching { context.startService(intent) }
            runCatching { context.stopService(Intent(context, SerwisTlaNadajnika::class.java)) }
            ustawDziala(false)
        }
    }
}
