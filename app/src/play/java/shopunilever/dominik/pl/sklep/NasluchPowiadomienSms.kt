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
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import shopunilever.dominik.pl.dane.PreferencjeParowania
import shopunilever.dominik.pl.dane.PreferencjeRelaySms
import shopunilever.dominik.pl.firebase.SerwisParowania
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

    private val zakres = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        val sbn = sbn ?: return
        if (sbn.packageName == packageName) return
        if (!czyPakietWiadomosci(sbn.packageName)) return

        val extras = sbn.notification?.extras ?: return
        val tytul = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
        val tresc = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString().orEmpty()
        if (tresc.isBlank()) return
        if (!NasluchSms.czyNadawcaSklepu(tytul) && !NasluchSms.czyNadawcaSklepu(tresc)) return

        val kod = NasluchSms.wyciagnijKod(tresc) ?: return
        val czas = sbn.postTime.takeIf { it > 0L } ?: System.currentTimeMillis()
        val teraz = System.currentTimeMillis()
        if (czas > teraz || czas <= teraz - PreferencjeRelaySms.OKNO_MS) return

        zakres.launch {
            try {
                if (!PreferencjeParowania.czyAktywne(this@NasluchPowiadomienSms)) return@launch
                // Dedup: to samo powiadomienie (ten sam postTime) nie tworzy
                // nowego wpisu — decyzja pracownika dotyczy starego wpisu.
                val biezacy = PreferencjeRelaySms.pobierz(this@NasluchPowiadomienSms)
                if (biezacy != null && biezacy.second == czas) return@launch
                if (!SerwisParowania.czyMaAktywnychOdbiorcow(this@NasluchPowiadomienSms)) {
                    Log.i(TAG, "Kod SMS wykryty, brak aktywnych odbiorców — bez zapisu")
                    return@launch
                }
                val idWpisu = "${sbn.packageName}|${sbn.key}|$czas|${UUID.randomUUID()}"
                PreferencjeRelaySms.zapisz(this@NasluchPowiadomienSms, kod, czas, idWpisu)
                PowiadomienieRelaySms.pokazDecyzje(this@NasluchPowiadomienSms, idWpisu)
                Log.i(TAG, "Wykryto kod SMS z powiadomienia — oczekuje na decyzję pracownika")
            } catch (e: Exception) {
                Log.w(TAG, "Wykrywanie kodu SMS z powiadomienia nieudane: ${e.javaClass.simpleName}")
            }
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
            "com.oplus.message",
            "com.miui.smsextra",
            "com.huawei.message.app"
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
