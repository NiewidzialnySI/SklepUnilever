package shopunilever.dominik.pl

import android.app.Application
import shopunilever.dominik.pl.firebase.FirebaseSklepik
import shopunilever.dominik.pl.firebase.PowiadomieniaParowania
import kotlinx.coroutines.launch
import shopunilever.dominik.pl.nowosci.NowosciHarmonogram

class AplikacjaSklepu : Application() {
    override fun onCreate() {
        super.onCreate()
        // Wczesna inicjalizacja z projectId — zanim Auth/RTDB dostaną „Missing project id”
        runCatching { FirebaseSklepik.upewnijSie(this) }
        runCatching { PowiadomieniaParowania.upewnijKanal(this) }
        runCatching {
            kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.IO).launch {
                shopunilever.dominik.pl.firebase.RejestracjaFcm.zarejestruj(this@AplikacjaSklepu)
            }
        }
        runCatching { NowosciHarmonogram.zaplanujJesliMozna(this) }
    }
}
