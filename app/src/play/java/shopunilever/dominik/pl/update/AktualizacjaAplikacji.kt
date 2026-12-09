package shopunilever.dominik.pl.update

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import com.google.android.play.core.appupdate.AppUpdateInfo
import com.google.android.play.core.appupdate.AppUpdateManager
import com.google.android.play.core.appupdate.AppUpdateManagerFactory
import com.google.android.play.core.appupdate.AppUpdateOptions
import com.google.android.play.core.install.InstallStateUpdatedListener
import com.google.android.play.core.install.model.AppUpdateType
import com.google.android.play.core.install.model.InstallStatus
import com.google.android.play.core.install.model.UpdateAvailability
import java.io.File
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.tasks.await
import shopunilever.dominik.pl.BuildConfig

/** Play: Flexible In-App Update. Ten sam kontrakt co sideload (GitHub).
 *
 * WAŻNE (lifecycle): registerForActivityResult musi powstać PRZED stanem
 * STARTED - launcher rejestruje podlaczActivity() wolane z MainActivity.onCreate.
 * Poprzednia wersja rejestrowala go w pobierz() (aktywnosc RESUMED) ->
 * IllegalStateException. Jeden AppUpdateManager na caly proces. */
object AktualizacjaAplikacji {
    data class InfoWersji(
        val versionCode: Int,
        val versionName: String,
        val apkUrl: String = "",
        val changelog: String = "",
        val sha256: String = ""
    )

    sealed class Stan {
        data object Bezczynny : Stan()
        data object Sprawdzanie : Stan()
        data class Dostepna(val info: InfoWersji) : Stan()
        data object Aktualna : Stan()
        data class Pobieranie(val postep01: Float, val info: InfoWersji) : Stan()
        data class GotowaDoInstalacji(val plik: File, val info: InfoWersji) : Stan()
        data class WymagaUprawnienia(val plik: File?, val info: InfoWersji) : Stan()
        data class Blad(val komunikat: String) : Stan()
    }

    private val _stan = MutableStateFlow<Stan>(Stan.Bezczynny)
    val stan: StateFlow<Stan> = _stan.asStateFlow()
    @Volatile private var manager: AppUpdateManager? = null
    @Volatile private var launcher: ActivityResultLauncher<androidx.activity.result.IntentSenderRequest>? = null
    private var infoPlay: InfoWersji? = null
    private var listener: InstallStateUpdatedListener? = null

    fun lokalnaWersja(): String = "${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})"
    fun autoSprawdzaj(context: Context): Boolean = true
    fun ustawAutoSprawdzaj(context: Context, wlacz: Boolean) = Unit
    fun githubToken(context: Context): String = ""
    fun zamknijNaTeSesje() { _stan.value = Stan.Bezczynny }
    fun anulujPobieranie() { _stan.value = Stan.Bezczynny }
    fun czyMoznaInstalowac(context: Context): Boolean = true
    fun intentUstawienNieznaneZrodla(context: Context): Intent =
        Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}"))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    /** Wolane z MainActivity.onCreate - rejestracja launchera przed STARTED.
     *  OK = user zatwierdzil pobranie (listener prowadzi stan dalej);
     *  CANCELED/ERROR = powrot do Dostepna, zeby okno dalo sie ponowic. */
    fun podlaczActivity(activity: ComponentActivity) {
        if (launcher != null) return
        launcher = activity.registerForActivityResult(
            ActivityResultContracts.StartIntentSenderForResult()
        ) { wynik ->
            val info = infoPlay
            if (wynik.resultCode == Activity.RESULT_OK) {
                if (info != null && _stan.value !is Stan.GotowaDoInstalacji) {
                    _stan.value = Stan.Pobieranie(0.05f, info)
                }
            } else if (info != null) {
                _stan.value = Stan.Dostepna(info)
            }
        }
    }

    private fun manager(context: Context): AppUpdateManager {
        manager?.let { return it }
        val m = AppUpdateManagerFactory.create(context.applicationContext)
        manager = m
        zarejestrujListener(m)
        return m
    }

    suspend fun sprawdzPrzyStarcie(context: Context) { sprawdz(context, true) }

    suspend fun sprawdz(context: Context, cichyGdyAktualna: Boolean = false): Stan {
        _stan.value = Stan.Sprawdzanie
        return try {
            val info: AppUpdateInfo = manager(context).getAppUpdateInfo().await()
            val code = info.availableVersionCode()
            if (code > 0) infoPlay = InfoWersji(code, code.toString())
            val wynik: Stan = when {
                info.installStatus() == InstallStatus.DOWNLOADED && code > 0 ->
                    Stan.GotowaDoInstalacji(File("play-update.marker"), InfoWersji(code, code.toString()))
                info.updateAvailability() == UpdateAvailability.UPDATE_AVAILABLE && code > BuildConfig.VERSION_CODE ->
                    Stan.Dostepna(InfoWersji(code, code.toString()))
                else -> Stan.Aktualna
            }
            _stan.value = if (cichyGdyAktualna && wynik is Stan.Aktualna) Stan.Bezczynny else wynik
            wynik
        } catch (e: Exception) {
            val b = Stan.Blad("Sklep Play: nie mozna sprawdzic aktualizacji")
            _stan.value = if (cichyGdyAktualna) Stan.Bezczynny else b
            b
        }
    }

    suspend fun pobierz(context: Context, info: InfoWersji): Boolean {
        val l = launcher ?: run {
            _stan.value = Stan.Blad("Aktualizacja Play niedostepna: brak zarejestrowanego launchera")
            return false
        }
        return try {
            infoPlay = info
            val m = manager(context)
            val appInfo = m.getAppUpdateInfo().await()
            if (appInfo.installStatus() == InstallStatus.DOWNLOADED) {
                _stan.value = Stan.GotowaDoInstalacji(File("play-update.marker"), info)
                return true
            }
            if (appInfo.updateAvailability() != UpdateAvailability.UPDATE_AVAILABLE) {
                _stan.value = Stan.Blad("Sklep Play: aktualizacja jest juz aktualna")
                return false
            }
            val options = AppUpdateOptions.newBuilder(AppUpdateType.FLEXIBLE).build()
            val started = m.startUpdateFlowForResult(appInfo, l, options)
            if (!started) {
                _stan.value = Stan.Blad("Sklep Play: aktualizacja niedostepna")
                return false
            }
            _stan.value = Stan.Pobieranie(0.05f, info)
            true
        } catch (e: Exception) {
            _stan.value = Stan.Blad("Sklep Play: nie udalo sie rozpoczac aktualizacji")
            false
        }
    }

    suspend fun otworzWyborInstalatora(context: Context, info: InfoWersji): Boolean = pobierz(context, info)

    fun zainstalujZWyborem(context: Context, plik: File, pominSprawdzenieUprawnien: Boolean = false) {
        zainstalujPlay(context)
    }

    fun zainstalujSystemowo(context: Context, plik: File) = zainstalujZWyborem(context, plik)

    private fun zainstalujPlay(context: Context): Boolean = try {
        manager(context).completeUpdate()
        val i = infoPlay ?: InfoWersji(BuildConfig.VERSION_CODE, BuildConfig.VERSION_NAME)
        _stan.value = Stan.GotowaDoInstalacji(File("play-update.marker"), i)
        true
    } catch (e: Exception) {
        _stan.value = Stan.Blad("Sklep Play: instalacja niedostepna")
        false
    }

    private fun zarejestrujListener(m: AppUpdateManager) {
        if (listener != null) return
        val l = InstallStateUpdatedListener { state ->
            val info = infoPlay ?: return@InstallStateUpdatedListener
            when (state.installStatus()) {
                InstallStatus.DOWNLOADING -> {
                    val t = state.totalBytesToDownload()
                    val d = state.bytesDownloaded()
                    _stan.value = Stan.Pobieranie(if (t > 0) (d.toFloat() / t.toFloat()).coerceIn(0.02f, 0.99f) else 0.05f, info)
                }
                InstallStatus.DOWNLOADED -> _stan.value = Stan.GotowaDoInstalacji(File("play-update.marker"), info)
                InstallStatus.INSTALLED -> _stan.value = Stan.Aktualna
                InstallStatus.FAILED, InstallStatus.CANCELED -> _stan.value = Stan.Dostepna(info)
                else -> Unit
            }
        }
        listener = l
        m.registerListener(l)
    }
}