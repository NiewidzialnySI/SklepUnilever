package shopunilever.dominik.pl

import android.content.Intent
import android.content.pm.ActivityInfo
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch
import shopunilever.dominik.pl.dane.PreferencjeParowania
import shopunilever.dominik.pl.firebase.RepozytoriumParowaniaUi
import shopunilever.dominik.pl.sklep.SmsZgodaKoordynator
import shopunilever.dominik.pl.tlo.SerwisTlaNadajnika
import shopunilever.dominik.pl.ui.IntentyNawigacji
import shopunilever.dominik.pl.ui.NawigacjaAplikacji
import shopunilever.dominik.pl.ui.theme.SklepUnileverTheme
import shopunilever.dominik.pl.update.AktualizacjaAplikacji

class MainActivity : ComponentActivity() {

    private val smsZgodaLauncher =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { wynik ->
            SmsZgodaKoordynator.onWynikZgody(wynik.resultCode, wynik.data)
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        SmsZgodaKoordynator.podlacz(this, smsZgodaLauncher)
        // Play flavor: rejestracja launchera Play Update przed STARTED (sideload: no-op).
        AktualizacjaAplikacji.podlaczActivity(this)
        zablokujObrotNaTelefonie()
        enableEdgeToEdge()
        obsluzIntentParowania(intent)

        setContent {
            SklepUnileverTheme {
                NawigacjaAplikacji()
            }
        }
    }

    override fun onDestroy() {
        SmsZgodaKoordynator.odlacz()
        super.onDestroy()
    }

    /** Telefon: tylko portret. Tablet (sw≥600dp): obrót dozwolony. */
    private fun zablokujObrotNaTelefonie() {
        val swDp = resources.configuration.smallestScreenWidthDp
        requestedOrientation = if (swDp >= 600) {
            ActivityInfo.SCREEN_ORIENTATION_FULL_USER
        } else {
            ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        obsluzIntentParowania(intent)
    }

    override fun onResume() {
        super.onResume()
        // Każde wejście / powrót do apki — pracownik i rodzina (overlay globalny).
        lifecycleScope.launch {
            AktualizacjaAplikacji.sprawdzPrzyStarcie(this@MainActivity)
        }
        // SEC-02 / Etap5: po resume (np. wrót z ustawień SMS) odśwież FGS wg aktywnych odbiorców
        if (PreferencjeParowania.czyAktywne(this)) {
            val aktywnych = RepozytoriumParowaniaUi.odbiorcy.value.count { !it.zablokowany }
            runCatching { SerwisTlaNadajnika.odswiezWgOdbiorcow(this, aktywnych) }
        }
    }

    private fun obsluzIntentParowania(intent: Intent?) {
        if (intent?.getBooleanExtra("otworz_urzadzenia", false) == true) {
            IntentyNawigacji.zadajOtworzUrzadzenia()
            intent.removeExtra("otworz_urzadzenia")
        }
    }
}
