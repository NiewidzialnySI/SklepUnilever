package shopunilever.dominik.pl.sklep

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import shopunilever.dominik.pl.MainActivity
import shopunilever.dominik.pl.R
import shopunilever.dominik.pl.dane.PreferencjeParowania
import shopunilever.dominik.pl.dane.PreferencjeRelaySms
import shopunilever.dominik.pl.firebase.SerwisParowania

/**
 * Play-only powiadomienie decyzji pracownika dla relay SMS.
 * Kod wykryty z powiadomienia aplikacji Wiadomości trafia najpierw do
 * lokalnych, szyfrowanych preferencji ([PreferencjeRelaySms]). Dopiero
 * kliknięcie „Przekaż do rodziny” publikuje go do RTDB ścieżką
 * [SerwisParowania.publikujKodSms] (ciphertext AES-256-GCM). „Nie przekazuj”
 * kasuje oczekujący kod lokalnie. Powiadomienie NIGDY nie zawiera kodu ani
 * treści SMS-a — wyłącznie informację, że kod czeka na decyzję.
 */
object PowiadomienieRelaySms {
    private const val KANAL = "relay_sms_decyzja"
    private const val ID_BASE = 7700
    private const val TAG = "RelaySmsDecyzja"

    const val AKCJA_PRZEKAZ = "shopunilever.dominik.pl.AKCJA_PRZEKAZ_KOD_SMS"
    const val AKCJA_ODRZUC = "shopunilever.dominik.pl.AKCJA_ODRZUC_KOD_SMS"
    const val EXTRA_ID = "id_oczekujacego_kodu"

    /** Stabilny ID powiadomienia per wpis (pozwala odświeżyć to samo powiadomienie). */
    fun idPowiadomienia(idWpisu: String): Int =
        ID_BASE + (idWpisu.hashCode().mod(50_000))

    fun upewnijKanal(context: Context) {
        val mgr = context.getSystemService(NotificationManager::class.java) ?: return
        val kanal = NotificationChannel(
            KANAL,
            "Kod SMS do przekazania",
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = "Decyzja pracownika o przekazaniu kodu SMS do sparowanych urządzeń"
            setShowBadge(true)
        }
        mgr.createNotificationChannel(kanal)
    }

    /** Pokazuje/aktualizuje powiadomienie decyzji dla wpisu [idWpisu]. */
    fun pokazDecyzje(context: Context, idWpisu: String) {
        val app = context.applicationContext
        upewnijKanal(app)
        val intentGlowny = Intent(app, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pendingGlowny = PendingIntent.getActivity(
            app,
            idPowiadomienia(idWpisu),
            intentGlowny,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val n = NotificationCompat.Builder(app, KANAL)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle("Kod logowania czeka")
            .setContentText("Sklep wysłał kod SMS. Przekazać go do sparowanych urządzeń?")
            .setStyle(
                NotificationCompat.BigTextStyle()
                    .bigText("Sklep wysłał kod SMS. Dotknij „Przekaż”, aby wysłać go do sparowanych urządzeń rodziny, albo „Nie przekazuj”, aby odrzucić.")
            )
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_MESSAGE)
            .setAutoCancel(false)
            .setContentIntent(pendingGlowny)
            .addAction(
                NotificationCompat.Action.Builder(
                    R.drawable.ic_notification,
                    "Przekaż do rodziny",
                    pendingDecyzji(app, AKCJA_PRZEKAZ, idWpisu)
                ).build()
            )
            .addAction(
                NotificationCompat.Action.Builder(
                    android.R.drawable.ic_menu_close_clear_cancel,
                    "Nie przekazuj",
                    pendingDecyzji(app, AKCJA_ODRZUC, idWpisu)
                ).build()
            )
            .build()
        runCatching {
            NotificationManagerCompat.from(app).notify(idPowiadomienia(idWpisu), n)
        }.onFailure { Log.w(TAG, "Nie udało się pokazać powiadomienia decyzji relay SMS") }
    }

    /** Anuluje powiadomienie decyzji dla wpisu (po przekazaniu/odrzuceniu/wygaśnięciu). */
    fun anuluj(context: Context, idWpisu: String) {
        if (idWpisu.isBlank()) return
        runCatching {
            NotificationManagerCompat.from(context.applicationContext)
                .cancel(idPowiadomienia(idWpisu))
        }
    }

    private fun pendingDecyzji(context: Context, akcja: String, idWpisu: String): PendingIntent {
        val intent = Intent(context, OdbiornikDecyzjiRelaySms::class.java).apply {
            this.action = akcja
            putExtra(EXTRA_ID, idWpisu)
        }
        val kod = (akcja + idWpisu).hashCode()
        return PendingIntent.getBroadcast(
            context,
            kod,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }
}

/**
 * Przyciski powiadomienia relay SMS (ścieżka ręczna — zamknięta kłódka).
 * Działa bez otwierania aplikacji. „Przekaż” publikuje oczekujący kod
 * WYŁĄCZNIE, gdy wpis nadal istnieje, nie wygasł i nadawca nadal ma
 * aktywnych odbiorców (fail-closed). „Nie przekazuj” tylko kasuje wpis
 * lokalny. W obu przypadkach powiadomienie jest anulowane, a kod (jeśli
 * przekazany) znika z preferencji. Otwarta (zielona) kłódka jest obsługiwana
 * automatycznie w listenerze — to powiadomienie wtedy nie powstaje.
 */
class OdbiornikDecyzjiRelaySms : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        val app = context.applicationContext
        val idWpisu = intent?.getStringExtra(PowiadomienieRelaySms.EXTRA_ID).orEmpty()
        if (idWpisu.isBlank()) return
        val przekaż = intent?.action == PowiadomienieRelaySms.AKCJA_PRZEKAZ
        PowiadomienieRelaySms.anuluj(app, idWpisu)

        val pending = goAsync()
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                val oczekujacy = PreferencjeRelaySms.pobierz(app) ?: return@launch
                val (kodSms, czasSms, idBiez) = oczekujacy
                if (idBiez != idWpisu) return@launch
                if (!PreferencjeParowania.czyAktywne(app)) {
                    PreferencjeRelaySms.wyczyscJesliId(app, idWpisu)
                    return@launch
                }
                if (przekaż) {
                    if (SerwisParowania.czyMaAktywnychOdbiorcow(app)) {
                        SerwisParowania.publikujKodSms(app, kodSms, czasSms)
                        Log.i(TAG, "Przekazano kod SMS do relay po decyzji pracownika")
                    } else {
                        Log.i(TAG, "Brak aktywnych odbiorców — nie przekazano kodu SMS")
                    }
                } else {
                    Log.i(TAG, "Pracownik odrzucił przekazanie kodu SMS")
                }
                PreferencjeRelaySms.wyczyscJesliId(app, idWpisu)
            } catch (e: Exception) {
                // Cicho: kod nie trafia do logów; pozostaje ręczny fallback w aplikacji.
                Log.w(TAG, "Decyzja relay SMS nieudana: ${e.javaClass.simpleName}")
            } finally {
                pending.finish()
            }
        }
    }

    private companion object {
        const val TAG = "RelaySmsDecyzja"
    }
}

