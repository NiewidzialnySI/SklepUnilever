package shopunilever.dominik.pl.sklep

import android.app.Notification
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.provider.Settings
import android.provider.Telephony
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.util.Log
import shopunilever.dominik.pl.dane.PreferencjeParowania
import shopunilever.dominik.pl.dane.PreferencjeRelaySms
import java.util.UUID

/**
 * Play-only wykrywanie kodu SMS z POWIADOMIENIA aplikacji Wiadomości.
 * Dlaczego: flavor Play nie ma READ_SMS/RECEIVE_SMS (polityka Play), a SMS
 * User Consent wymaga otwartej aplikacji. Ten listener jest wywoływany
 * przez system także przy zablokowanym ekranie i po zamknięciu aplikacji —
 * pod warunkiem ręcznego włączenia dostępu do powiadomień w ustawieniach.
 *
 * Bezpieczeństwo / prywatność (fail-closed):
 * - reaguje wyłącznie na pakiety aplikacji Wiadomości i nadawcę sklepu,
 * - wyodrębnia WYŁĄCZNIE kod ([NasluchSms.wyciagnijKod]); treść SMS-a nigdy
 *   nie jest logowana ani wysyłana,
 * - kod trafia tylko do lokalnych szyfrowanych preferencji; publikacja do
 *   RTDB dopiero po kliknięciu pracownika ([PowiadomienieRelaySms]),
 * - dedup po czasie powiadomienia; odrzuca wpisy starsze niż 5 minut.
 */
class NasluchPowiadomienSms : NotificationListenerService() {

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        val sbn = sbn ?: return
        if (sbn.packageName == packageName) return

        val extras = sbn.notification?.extras ?: return
        // Parsujemy PRZED bramką pakietu: powiadomienia SMS na ColorOS/Realme
        // używają MessagingStyle (treść w EXTRA_MESSAGES, nadawca w tytule
        // konwersacji) — samo EXTRA_TEXT często jest puste. Akceptujemy, gdy
        // pakiet to aplikacja Wiadomości (domyślna SMS albo znany producent)
        // LUB nadawca to sklep z kodem (parser potwierdza nadawcę).
        val wynik = KodZPowiadomienia.parsuj(extras) ?: return
        val czyPakiet = czyPakietWiadomosci(this, sbn.packageName)
        // Fail-closed: wymagamy pakietu Wiadomości ALBO potwierdzonego nadawcy
        // sklepu. Parser zwraca kod z obcego pakietu tylko przy mocnym formacie
        // KOD: ###### lub potwierdzonym nadawcy — obie przesłanki wystarczają.
        if (!czyPakiet && !wynik.czyOdSklepu) return

        val czas = sbn.postTime.takeIf { it > 0L } ?: System.currentTimeMillis()
        val teraz = System.currentTimeMillis()
        if (czas > teraz || czas <= teraz - PreferencjeRelaySms.OKNO_MS) return

        // Zapis lokalny SYNCHRONICZNIE i BEZ sieci: jedyna bramka to aktywne
        // parowanie. Wcześniej odczyt odbiorców z RTDB przed zapisem potrafił
        // po cichu odrzucić kod przy nieaktualnej sesji Auth — bramka
        // odbiorców jest dopiero przy publikacji po kliknięciu pracownika.
        try {
            if (!PreferencjeParowania.czyAktywne(this)) return
            val biezacy = PreferencjeRelaySms.pobierz(this)
            if (biezacy != null && biezacy.second == czas && biezacy.first == wynik.kod) return
            val idWpisu = "${sbn.packageName}|${sbn.key}|$czas|${UUID.randomUUID()}"
            PreferencjeRelaySms.zapisz(this, wynik.kod, czas, idWpisu)
            // Pracownik logujący się lokalnie w WebView dostaje kod od razu
            // (BusSms) — nie musi przepisywać go z SMS-a ręcznie.
            BusSms.emituj(wynik.kod, czas)
            PowiadomienieRelaySms.pokazDecyzje(this, idWpisu)
            Log.i(TAG, "Wykryto kod SMS z powiadomienia — oczekuje na decyzję pracownika")
        } catch (e: Exception) {
            Log.w(TAG, "Wykrywanie kodu SMS z powiadomienia nieudane: ${e.javaClass.simpleName}")
        }
    }

    companion object {
        private const val TAG = "RelaySmsListener"

        /** Pakiety aplikacji Wiadomości obsługiwane na najczęstszych dystrybucjach Androida. */
        private val ZNANE_PAKIETY_WIADOMOSCI = setOf(
            "com.google.android.apps.messaging",
            "com.android.mms",
            "com.samsung.android.messaging",
            "com.oneplus.message",
            "com.coloros.mms",
            "com.coloros.messaging",
            "com.oplus.message",
            "com.oplus.mms",
            "com.heytap.mms",
            "com.miui.smsextra",
            "com.huawei.message.app",
            "org.lineageos.etar"
        )

        /** Domyślna aplikacja SMS z urządzenia (dodatkowo do listy producentów). */
        fun pakietDomyslnejAplikacjiSms(context: Context): String? =
            runCatching { Telephony.Sms.getDefaultSmsPackage(context) }
                .getOrNull()?.takeIf { it.isNotBlank() }

        /** Czy pakiet jest aplikacją Wiadomości (domyślna SMS albo znany producent). */
        fun czyPakietWiadomosci(context: Context, pakiet: String): Boolean {
            if (pakiet.isBlank()) return false
            if (pakiet in ZNANE_PAKIETY_WIADOMOSCI) return true
            return pakiet == pakietDomyslnejAplikacjiSms(context)
        }

        fun czyPakietWiadomosci(pakiet: String): Boolean =
            pakiet.isNotBlank() && pakiet in ZNANE_PAKIETY_WIADOMOSCI

        /**
         * Czy użytkownik włączył dostęp do powiadomień dla tego listenera.
         * Android wymaga ręcznego włączenia w ustawieniach systemowych —
         * aplikacja nie może przyznać tego sama.
         */
        fun czyWlaczony(context: Context): Boolean {
            val wlaczony = Settings.Secure.getString(
                context.contentResolver,
                "enabled_notification_listeners"
            ) ?: return false
            val nasz = ComponentName(context, NasluchPowiadomienSms::class.java)
            return wlaczony.split(':').any { czesc ->
                runCatching { ComponentName.unflattenFromString(czesc) == nasz }
                    .getOrDefault(false)
            }
        }

        /** Intent do systemowych ustawień dostępu do powiadomień. */
        fun intentUstawien(): Intent =
            Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

        /** Bezpieczne otwarcie ustawień (Realme/OEM bywają kapryśne). */
        fun otworzUstawienia(context: Context): Boolean {
            val mozna = runCatching {
                context.packageManager.resolveActivity(
                    intentUstawien(),
                    PackageManager.MATCH_DEFAULT_ONLY
                ) != null
            }.getOrDefault(false)
            if (!mozna) return false
            return runCatching {
                context.startActivity(intentUstawien())
                true
            }.getOrDefault(false)
        }
    }
}
