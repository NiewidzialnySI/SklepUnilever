package shopunilever.dominik.pl.onboarding

import android.Manifest
import android.os.Build

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Notifications
import androidx.compose.material.icons.rounded.SystemUpdate

import androidx.compose.ui.graphics.vector.ImageVector

enum class RodzajProsby {
    RUNTIME,
    INSTALACJA_APK
}

data class PozycjaUprawnienia(
    val id: String,
    val tytul: String,
    val opis: String,
    val ikona: ImageVector,
    val rodzaj: RodzajProsby,
    val wymagane: Boolean = false,
    val uprawnieniaRuntime: List<String> = emptyList()
)

object KatalogUprawnien {

    fun dlaRoli(
        rola: RolaUzytkownika
    ): List<PozycjaUprawnienia> {

        return ZasadyUprawnien.dostepneOpcje(rola).map { id ->
            when (id) {
                ZasadyUprawnien.POWIADOMIENIA ->
                    pozycjaPowiadomienia()

                ZasadyUprawnien.INSTALACJA ->
                    pozycjaAktualizacji()

                else -> error("Nieznana opcja uprawnień: $id")
            }
        }
    }

    private fun pozycjaPowiadomienia(): PozycjaUprawnienia {

        val runtime =
            if (Build.VERSION.SDK_INT >= 33) {
                listOf(
                    Manifest.permission.POST_NOTIFICATIONS
                )
            } else {
                emptyList()
            }

        return PozycjaUprawnienia(
            id = ZasadyUprawnien.POWIADOMIENIA,
            tytul = "Powiadomienia",
            opis = "Opcjonalna zgoda na powiadomienia. " +
                "Nie jest wymagana do korzystania z aplikacji.",
            ikona = Icons.Rounded.Notifications,
            rodzaj = RodzajProsby.RUNTIME,
            wymagane = false,
            uprawnieniaRuntime = runtime
        )
    }

    private fun pozycjaAktualizacji(): PozycjaUprawnienia {

        return PozycjaUprawnienia(
            id = ZasadyUprawnien.INSTALACJA,
            tytul = "Instalacja aktualizacji",
            opis = "Pozwala instalować pobrane aktualizacje APK. " +
                "Możesz pominąć tę opcję i włączyć ją później.",
            ikona = Icons.Rounded.SystemUpdate,
            rodzaj = RodzajProsby.INSTALACJA_APK,
            wymagane = false
        )
    }
}
