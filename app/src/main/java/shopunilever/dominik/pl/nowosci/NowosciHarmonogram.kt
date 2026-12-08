package shopunilever.dominik.pl.nowosci

import android.content.Context
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import shopunilever.dominik.pl.dane.PreferencjeKonta
import shopunilever.dominik.pl.dane.PreferencjeParowania
import java.util.concurrent.TimeUnit

object NowosciHarmonogram {

    private const val UNIQUE_PERIODIC = "nowosci_periodic_v1"
    private const val UNIQUE_MANUAL = "nowosci_manual_v1"

    fun zaplanujJesliMozna(context: Context) {
        val app = context.applicationContext
        if (!PreferencjeKonta.czyDaneZapisane(app)) return
        // UID może pojawić się dopiero przy pierwszej ekstrakcji (auth anon).

        val constraints = Constraints.Builder()
            .setRequiredNetworkType(NetworkType.CONNECTED)
            .build()

        val request = PeriodicWorkRequestBuilder<NowosciWorker>(
            1, TimeUnit.HOURS,
            15, TimeUnit.MINUTES
        )
            .setConstraints(constraints)
            .build()

        WorkManager.getInstance(app).enqueueUniquePeriodicWork(
            UNIQUE_PERIODIC,
            ExistingPeriodicWorkPolicy.UPDATE,
            request
        )
    }

    fun anuluj(context: Context) {
        WorkManager.getInstance(context.applicationContext)
            .cancelUniqueWork(UNIQUE_PERIODIC)
    }

    fun odswiezTeraz(context: Context) {
        val app = context.applicationContext
        if (!PreferencjeKonta.czyDaneZapisane(app)) return

        val request = OneTimeWorkRequestBuilder<NowosciWorker>()
            .setConstraints(
                Constraints.Builder()
                    .setRequiredNetworkType(NetworkType.CONNECTED)
                    .build()
            )
            .build()

        WorkManager.getInstance(app).enqueueUniqueWork(
            UNIQUE_MANUAL,
            ExistingWorkPolicy.REPLACE,
            request
        )
    }
}
