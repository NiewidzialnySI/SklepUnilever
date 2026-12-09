package shopunilever.dominik.pl.firebase

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import shopunilever.dominik.pl.MainActivity
import shopunilever.dominik.pl.R
import shopunilever.dominik.pl.dane.PreferencjeParowania
import shopunilever.dominik.pl.firebase.StaleFirebase

object PowiadomieniaParowania {
    private const val KANAL = "parowanie_prosby"
    private const val ID_BAZA = 7100

    /**
     * Stabilny identyfikator powiadomienia dla klucza prośby
     * (`pair:{id}` / `login-{id}` / kotwica push). Wąski zakres 0..255 powodował
     * kolizje i wiszące duplikaty — hashCode rozciągamy na większą przestrzeń,
     * zachowując dodatni zakres obok ID_BAZA.
     */
    private fun idPowiadomienia(klucz: String): Int =
        ID_BAZA + (klucz.hashCode().mod(60_000))

    /** Akcje przycisków powiadomień — obsługuje [OdbiornikAkcjiProsb]. */
    const val AKCJA_AKCEPTUJ = "shopunilever.dominik.pl.AKCJA_AKCEPTUJ_PROSBE"
    const val AKCJA_ODRZUC = "shopunilever.dominik.pl.AKCJA_ODRZUC_PROSBE"
    const val EXTRA_TYP = "typ_prosby"
    const val EXTRA_ID = "id_prosby"
    const val EXTRA_KLUCZ = "klucz_pow"

    private fun pendingAkcji(context: Context, akcja: String, typ: String, idProsby: String, klucz: String): PendingIntent {
        val intent = Intent(context, OdbiornikAkcjiProsb::class.java).apply {
            this.action = akcja
            putExtra(EXTRA_TYP, typ)
            putExtra(EXTRA_ID, idProsby)
            putExtra(EXTRA_KLUCZ, klucz)
        }
        val kod = (akcja + typ + idProsby).hashCode()
        return PendingIntent.getBroadcast(
            context,
            kod,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun dodajAkcjeDecyzji(
        builder: NotificationCompat.Builder,
        context: Context,
        typ: String,
        idProsby: String,
        klucz: String
    ): NotificationCompat.Builder {
        builder.addAction(
            NotificationCompat.Action.Builder(
                R.drawable.ic_notification,
                "Akceptuj",
                pendingAkcji(context, AKCJA_AKCEPTUJ, typ, idProsby, klucz)
            ).build()
        )
        builder.addAction(
            NotificationCompat.Action.Builder(
                android.R.drawable.ic_menu_close_clear_cancel,
                "Odrzuć",
                pendingAkcji(context, AKCJA_ODRZUC, typ, idProsby, klucz)
            ).build()
        )
        return builder
    }

    /** Anuluje powiadomienie wskazanej prośby (pair/login) — po akceptacji/odrzuceniu/usunięciu. */
    fun anulujProsbe(context: Context, klucz: String) {
        if (klucz.isBlank()) return
        runCatching {
            NotificationManagerCompat.from(context.applicationContext)
                .cancel(idPowiadomienia(klucz))
        }
    }

    /**
     * Czyści powiadomienia wskazanych próśb (np. przy usuwaniu danych).
     * Celowo nie używa `cancelAll()` — nie kasujemy powiadomień usługi w tle
     * ani aktualizacji aplikacji.
     */
    fun wyczyscProsby(context: Context, klucze: Collection<String>) {
        klucze.forEach { klucz -> anulujProsbe(context, klucz) }
    }

    /** FCM: zapis tokenu w RTDB (nadajnik pod transmitters/$uid, odbiorca pod receiver_sessions/$uid). */
    suspend fun zapiszToken(context: Context, token: String) {
        if (token.isBlank()) return
        val app = context.applicationContext
        runCatching {
            val uidN = shopunilever.dominik.pl.dane.PreferencjeParowania.uid(app)
            if (uidN.isNotBlank()) {
                FirebaseSklepik.baza(app).reference.child(StaleFirebase.Sciezki.TRANSMITTERS)
                    .child(uidN).child("fcmToken").setValue(token).await()
                return
            }
            val uidO = shopunilever.dominik.pl.dane.PreferencjeOdbiorcy.uid(app)
            if (uidO.isNotBlank()) {
                FirebaseSklepik.baza(app).reference.child(StaleFirebase.Sciezki.RECEIVER_SESSIONS)
                    .child(uidO).child("fcmToken").setValue(token).await()
            }
        }
    }

    suspend fun usunToken(context: Context) {
        val app = context.applicationContext
        runCatching {
            val uidN = shopunilever.dominik.pl.dane.PreferencjeParowania.uid(app)
            if (uidN.isNotBlank()) FirebaseSklepik.baza(app).reference.child(StaleFirebase.Sciezki.TRANSMITTERS).child(uidN).child("fcmToken").removeValue().await()
            val uidO = shopunilever.dominik.pl.dane.PreferencjeOdbiorcy.uid(app)
            if (uidO.isNotBlank()) FirebaseSklepik.baza(app).reference.child(StaleFirebase.Sciezki.RECEIVER_SESSIONS).child(uidO).child("fcmToken").removeValue().await()
        }
    }

    fun pokazZData(context: Context, tytul: String, tresc: String, kotwica: String) {
        upewnijKanal(context)
        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra("otworz_urzadzenia", true)
        }
        val pending = PendingIntent.getActivity(context, (kotwica.ifBlank { tytul }).hashCode(), intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val builder = NotificationCompat.Builder(context, KANAL)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(tytul.ifBlank { "Sklep Unilever" })
            .setContentText(tresc)
            .setStyle(NotificationCompat.BigTextStyle().bigText(tresc))
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setAutoCancel(true)
            .setContentIntent(pending)
        // FCM: przyciski decyzji tylko gdy znamy ID prośby (kotwica). Typ z tytułu push.
        if (kotwica.isNotBlank()) {
            val typProsby = if (tytul.contains("logowanie", ignoreCase = true)) "login" else "pair"
            dodajAkcjeDecyzji(builder, context, typProsby, kotwica, kotwica)
        }
        val n = builder.build()
        runCatching {
            NotificationManagerCompat.from(context)
                .notify(idPowiadomienia(kotwica.ifBlank { tytul }), n)
        }
    }

    fun upewnijKanal(context: Context) {
        val mgr = context.getSystemService(NotificationManager::class.java) ?: return
        val kanal = NotificationChannel(
            KANAL,
            "Prośby o dostęp",
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = "Ciche przypomnienie o oczekującej prośbie (bez dźwięku)"
            setShowBadge(true)
        }
        mgr.createNotificationChannel(kanal)
    }

    /** Ciche — bez dźwięku/wibracji, bez wymuszania otwarcia ekranu. */
    fun pokazCichePrzypomnienie(context: Context, nazwaUrzadzenia: String, prosbaId: String) {
        upewnijKanal(context)
        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra("otworz_urzadzenia", true)
        }
        val pending = PendingIntent.getActivity(
            context,
            prosbaId.hashCode(),
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val typProsby = if (prosbaId.startsWith("login-")) "login" else "pair"
        val idProsby = if (typProsby == "login") prosbaId.removePrefix("login-") else prosbaId
        val builder = NotificationCompat.Builder(context, KANAL)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(nazwaUrzadzenia)
            .setContentText("Czeka na akceptację")
            .setSilent(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setAutoCancel(true)
            .setContentIntent(pending)
        dodajAkcjeDecyzji(builder, context, typProsby, idProsby, prosbaId)
        val notyfikacja = builder.build()
        runCatching {
            NotificationManagerCompat.from(context)
                .notify(idPowiadomienia(prosbaId), notyfikacja)
        }
    }

    @Deprecated("Użyj pokazCichePrzypomnienie", ReplaceWith("pokazCichePrzypomnienie(context, nazwaUrzadzenia, prosbaId)"))
    fun pokazanowaProsbe(context: Context, nazwaUrzadzenia: String, prosbaId: String) {
        pokazCichePrzypomnienie(context, nazwaUrzadzenia, prosbaId)
    }
}

/**
 * Przyciski Akceptuj/Odrzuć na powiadomieniach próśb. Działa bez otwierania aplikacji:
 * anuluje powiadomienie i — tylko gdy prośba nadal jest `pending` — wykonuje tę samą
 * decyzję RTDB co przyciski w zakładce Urządzenia. Reguły RTDB nadal wymagają
 * zalogowanego właściciela (`auth.uid == transmitterUid`).
 */
class OdbiornikAkcjiProsb : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        val app = context.applicationContext
        val typ = intent?.getStringExtra(PowiadomieniaParowania.EXTRA_TYP).orEmpty()
        val idProsby = intent?.getStringExtra(PowiadomieniaParowania.EXTRA_ID).orEmpty()
        val klucz = intent?.getStringExtra(PowiadomieniaParowania.EXTRA_KLUCZ).orEmpty()
        if (klucz.isNotBlank()) PowiadomieniaParowania.anulujProsbe(app, klucz)
        if ((typ != "pair" && typ != "login") || idProsby.isBlank()) return
        val akceptuj = intent?.action == PowiadomieniaParowania.AKCJA_AKCEPTUJ
        val pendingResult = goAsync()
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                val uid = PreferencjeParowania.uid(app)
                if (uid.isBlank()) return@launch
                val nazwaWezla = if (typ == "pair") "accessRequests" else "loginRequests"
                val snap = FirebaseSklepik.baza(app).reference
                    .child(StaleFirebase.Sciezki.TRANSMITTERS)
                    .child(uid)
                    .child(nazwaWezla)
                    .child(idProsby)
                    .get()
                    .await()
                if (!snap.exists() || snap.child("status").getValue(String::class.java) != "pending") return@launch
                if (typ == "pair") {
                    if (akceptuj) SerwisParowania.zatwierdzProsbe(app, idProsby)
                    else SerwisParowania.odrzucProsbe(app, idProsby)
                } else {
                    if (akceptuj) SerwisParowania.zatwierdzLogowanie(app, idProsby)
                    else SerwisParowania.odrzucLogowanie(app, idProsby)
                }
            } catch (_: Exception) {
                // Cicho: powiadomienie już usunięte, zakładka Urządzenia pokazuje bieżący stan.
            } finally {
                pendingResult.finish()
            }
        }
    }
}
