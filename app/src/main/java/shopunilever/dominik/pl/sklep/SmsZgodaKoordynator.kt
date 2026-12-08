package shopunilever.dominik.pl.sklep

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.activity.result.ActivityResultLauncher
import androidx.core.content.ContextCompat
import com.google.android.gms.auth.api.phone.SmsRetriever
import com.google.android.gms.common.api.CommonStatusCodes
import com.google.android.gms.common.api.Status
import shopunilever.dominik.pl.BuildConfig

/**
 * Play-compliant odczyt jednorazowego SMS (SMS User Consent API) — bez READ_SMS / RECEIVE_SMS.
 * Podłącz launcher z [MainActivity] przez [podlacz].
 *
 * Flavor sideload z FEATURE_SMS_INBOX używa [NasluchSms] (skrzynka).
 */
object SmsZgodaKoordynator {

    private const val TAG = "SmsZgoda"

    private val mainHandler = Handler(Looper.getMainLooper())

    @Volatile
    private var launcher: ActivityResultLauncher<Intent>? = null

    @Volatile
    private var appContext: Context? = null

    @Volatile
    private var aktywny = false

    @Volatile
    private var odKiedyMs = 0L

    @Volatile
    private var onKod: ((String, Long) -> Unit)? = null

    private var odbiornikZarejestrowany = false

    private val odbiorca = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (!aktywny || intent?.action != SmsRetriever.SMS_RETRIEVED_ACTION) return
            val extras = intent.extras ?: return
            val status = if (Build.VERSION.SDK_INT >= 33) {
                extras.getParcelable(SmsRetriever.EXTRA_STATUS, Status::class.java)
            } else {
                @Suppress("DEPRECATION")
                extras.getParcelable(SmsRetriever.EXTRA_STATUS) as? Status
            } ?: return

            when (status.statusCode) {
                CommonStatusCodes.SUCCESS -> {
                    val consent = if (Build.VERSION.SDK_INT >= 33) {
                        extras.getParcelable(
                            SmsRetriever.EXTRA_CONSENT_INTENT,
                            Intent::class.java
                        )
                    } else {
                        @Suppress("DEPRECATION")
                        extras.getParcelable(SmsRetriever.EXTRA_CONSENT_INTENT) as? Intent
                    }
                    if (consent != null) {
                        uruchomZgode(consent)
                    } else {
                        obsluzTresc(extras.getString(SmsRetriever.EXTRA_SMS_MESSAGE).orEmpty())
                    }
                }
                CommonStatusCodes.TIMEOUT -> Log.i(TAG, "Timeout User Consent")
                else -> Log.w(TAG, "Status SMS: ${status.statusCode}")
            }
        }
    }

    fun podlacz(activity: Activity, consentLauncher: ActivityResultLauncher<Intent>) {
        appContext = activity.applicationContext
        launcher = consentLauncher
    }

    fun odlacz() {
        stop()
        launcher = null
        appContext = null
    }

    fun onWynikZgody(resultCode: Int, data: Intent?) {
        if (resultCode != Activity.RESULT_OK || data == null) {
            Log.i(TAG, "Użytkownik odrzucił zgodę na SMS")
            return
        }
        obsluzTresc(data.getStringExtra(SmsRetriever.EXTRA_SMS_MESSAGE).orEmpty())
    }

    fun start(odKiedyMs: Long, onKod: (String, Long) -> Unit) {
        if (BuildConfig.FEATURE_SMS_INBOX) {
            Log.i(TAG, "FEATURE_SMS_INBOX — User Consent pominięty")
            return
        }
        val ctx = appContext
        if (ctx == null || launcher == null) {
            Log.w(TAG, "Brak podłączenia MainActivity — tylko ręczne wpisanie kodu")
            return
        }
        stop()
        this.odKiedyMs = odKiedyMs
        this.onKod = onKod
        aktywny = true
        zarejestrujOdbiornik(ctx)
        SmsRetriever.getClient(ctx).startSmsUserConsent(null)
            .addOnSuccessListener { Log.i(TAG, "User Consent nasłuch uruchomiony") }
            .addOnFailureListener { e -> Log.w(TAG, "User Consent start fail", e) }
    }

    fun stop() {
        aktywny = false
        onKod = null
        val ctx = appContext
        if (odbiornikZarejestrowany && ctx != null) {
            runCatching { ctx.unregisterReceiver(odbiorca) }
            odbiornikZarejestrowany = false
        }
    }

    private fun zarejestrujOdbiornik(ctx: Context) {
        if (odbiornikZarejestrowany) return
        val filter = IntentFilter(SmsRetriever.SMS_RETRIEVED_ACTION)
        ContextCompat.registerReceiver(
            ctx,
            odbiorca,
            filter,
            SmsRetriever.SEND_PERMISSION,
            mainHandler,
            ContextCompat.RECEIVER_EXPORTED
        )
        odbiornikZarejestrowany = true
    }

    private fun uruchomZgode(consentIntent: Intent) {
        val l = launcher
        if (l == null) {
            Log.w(TAG, "Launcher niegotowy")
            return
        }
        try {
            mainHandler.post { l.launch(consentIntent) }
        } catch (e: ActivityNotFoundException) {
            Log.w(TAG, "Brak aktywności zgody SMS", e)
        } catch (e: Exception) {
            Log.w(TAG, "Nie udało się otworzyć zgody SMS", e)
        }
    }

    private fun obsluzTresc(tresc: String) {
        if (!aktywny || tresc.isBlank()) return
        val czas = System.currentTimeMillis()
        if (czas < odKiedyMs) return
        val kod = NasluchSms.wyciagnijKod(tresc) ?: return
        Log.i(TAG, "Kod z User Consent")
        BusSms.emituj(kod, czas)
        val cb = onKod
        mainHandler.post {
            if (aktywny) cb?.invoke(kod, czas)
        }
    }
}
