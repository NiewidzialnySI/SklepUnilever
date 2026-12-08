package shopunilever.dominik.pl.nowosci

import android.content.Context
import android.util.Log
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import shopunilever.dominik.pl.dane.PreferencjeKonta

/**
 * Harmonogram co ~1h. Ekstrakcja przez [NowosciEkstraktor].
 * Przy NEEDS_LOGIN nie kasuje poprzedniego snapshotu i nie loguje SMS w tle.
 */
class NowosciWorker(
    context: Context,
    params: WorkerParameters
) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        val app = applicationContext
        if (!PreferencjeKonta.czyDaneZapisane(app)) {
            return Result.success()
        }

        return when (val w = NowosciEkstraktor.pobierzIOpublikuj(app)) {
            is NowosciEkstraktor.Wynik.Ok -> {
                Log.i(TAG, "OK count=${w.produkty.size} partial=${w.partial}")
                Result.success()
            }
            is NowosciEkstraktor.Wynik.NeedsLogin -> {
                Log.i(TAG, "NEEDS_LOGIN — pomijam, czekam na sesję z WebView sklepu")
                Result.success()
            }
            is NowosciEkstraktor.Wynik.Blad -> {
                Log.w(TAG, "BLAD kod=${w.kod}")
                // Nie retry agresywnie — kolejny cykl godzinny wystarczy.
                Result.success()
            }
        }
    }

    companion object {
        private const val TAG = "NowosciWorker"
    }
}
