package shopunilever.dominik.pl.ui.ekrany

import android.content.ActivityNotFoundException
import android.content.pm.PackageManager

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material3.Icon
import androidx.compose.material3.Text

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue

import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

import androidx.core.content.ContextCompat

import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner

import shopunilever.dominik.pl.onboarding.KatalogUprawnien
import shopunilever.dominik.pl.onboarding.PozycjaUprawnienia
import shopunilever.dominik.pl.onboarding.RodzajProsby
import shopunilever.dominik.pl.onboarding.RolaUzytkownika
import shopunilever.dominik.pl.onboarding.ZasadyUprawnien

import shopunilever.dominik.pl.ui.components.SzkloKarta
import shopunilever.dominik.pl.ui.components.TloAplikacji

import shopunilever.dominik.pl.ui.theme.AkcentMorski
import shopunilever.dominik.pl.ui.theme.AkcentNeon
import shopunilever.dominik.pl.ui.theme.Blad
import shopunilever.dominik.pl.ui.theme.Sukces
import shopunilever.dominik.pl.ui.theme.TekstDrugi
import shopunilever.dominik.pl.ui.theme.TekstGlowny
import shopunilever.dominik.pl.ui.theme.TekstNaAkcencie

import shopunilever.dominik.pl.update.AktualizacjaAplikacji

@Composable
fun EkranUprawnien(
    rola: RolaUzytkownika,
    onGotowe: () -> Unit,
    modifier: Modifier = Modifier
) {
    val kontekst = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current

    val lista = remember(rola) {
        KatalogUprawnien.dlaRoli(rola)
    }

    fun sprawdz(pozycja: PozycjaUprawnienia): Boolean {
        return when (pozycja.rodzaj) {

            RodzajProsby.RUNTIME -> {
                pozycja.uprawnieniaRuntime.all { permission ->
                    ContextCompat.checkSelfPermission(
                        kontekst,
                        permission
                    ) == PackageManager.PERMISSION_GRANTED
                }
            }

            RodzajProsby.INSTALACJA_APK -> {
                AktualizacjaAplikacji.czyMoznaInstalowac(kontekst)
            }
        }
    }

    var stan by remember(lista) {
        mutableStateOf(
            lista.associate { it.id to sprawdz(it) }
        )
    }

    var komunikatBledu by remember {
        mutableStateOf<String?>(null)
    }

    fun odswiezWszystkie() {
        stan = lista.associate { it.id to sprawdz(it) }
    }

    DisposableEffect(lifecycleOwner, lista) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                odswiezWszystkie()
            }
        }

        lifecycleOwner.lifecycle.addObserver(observer)

        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    val launcher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) {
        odswiezWszystkie()
    }

    fun popros(pozycja: PozycjaUprawnienia) {
        komunikatBledu = null

        when (pozycja.rodzaj) {

            RodzajProsby.RUNTIME -> {
                if (pozycja.uprawnieniaRuntime.isEmpty()) {
                    odswiezWszystkie()
                } else {
                    launcher.launch(
                        pozycja.uprawnieniaRuntime.toTypedArray()
                    )
                }
            }

            RodzajProsby.INSTALACJA_APK -> {
                try {
                    kontekst.startActivity(
                        AktualizacjaAplikacji
                            .intentUstawienNieznaneZrodla(kontekst)
                    )
                } catch (e: ActivityNotFoundException) {
                    komunikatBledu =
                        "Nie można otworzyć ustawień instalacji APK."
                } catch (e: SecurityException) {
                    komunikatBledu =
                        "System zablokował dostęp do ustawień instalacji."
                }
            }
        }
    }

    val moznaWejsc = ZasadyUprawnien.moznaWejsc(
        rola = rola,
        przyznane = stan
    )

    TloAplikacji(modifier = modifier) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .padding(horizontal = 24.dp, vertical = 20.dp)
        ) {

            Column(
                modifier = Modifier
                    .weight(1f)
                    .verticalScroll(rememberScrollState())
            ) {

                Text(
                    text = "UPRAWNIENIA",
                    color = AkcentNeon,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 2.sp
                )

                Spacer(modifier = Modifier.height(8.dp))

                Text(
                    text = if (rola == RolaUzytkownika.PRACOWNIK) {
                        "Profil pracownika"
                    } else {
                        "Profil rodzinny"
                    },
                    color = TekstGlowny,
                    fontSize = 30.sp,
                    fontWeight = FontWeight.Bold
                )

                Spacer(modifier = Modifier.height(12.dp))

                Text(
                    text = "Wszystkie poniższe uprawnienia są " +
                        "opcjonalne. Możesz przejść dalej bez ich włączania.",
                    color = TekstDrugi,
                    fontSize = 14.sp,
                    lineHeight = 20.sp
                )

                Spacer(modifier = Modifier.height(24.dp))

                lista.forEach { pozycja ->

                    val ok = stan[pozycja.id] == true

                    SzkloKarta(
                        zaznaczona = ok,
                        onClick = {
                            if (!ok) {
                                popros(pozycja)
                            }
                        }
                    ) {

                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement =
                                Arrangement.spacedBy(14.dp)
                        ) {

                            Box(
                                modifier = Modifier
                                    .size(46.dp)
                                    .clip(CircleShape)
                                    .background(
                                        AkcentNeon.copy(alpha = 0.14f)
                                    ),
                                contentAlignment = Alignment.Center
                            ) {

                                Icon(
                                    imageVector = if (ok) {
                                        Icons.Rounded.CheckCircle
                                    } else {
                                        pozycja.ikona
                                    },
                                    contentDescription = null,
                                    tint = if (ok) Sukces else AkcentNeon
                                )
                            }

                            Column(
                                modifier = Modifier.weight(1f)
                            ) {

                                Text(
                                    text = pozycja.tytul,
                                    color = TekstGlowny,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 16.sp
                                )

                                Spacer(modifier = Modifier.height(4.dp))

                                Text(
                                    text = pozycja.opis,
                                    color = TekstDrugi,
                                    fontSize = 13.sp,
                                    lineHeight = 18.sp
                                )

                                Spacer(modifier = Modifier.height(8.dp))

                                Text(
                                    text = if (ok) {
                                        "Włączone"
                                    } else {
                                        "Opcjonalne - dotknij, aby włączyć"
                                    },
                                    color = if (ok) Sukces else AkcentNeon,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(12.dp))
                }

                komunikatBledu?.let { komunikat ->

                    Spacer(modifier = Modifier.height(8.dp))

                    Text(
                        text = komunikat,
                        color = Blad,
                        fontSize = 13.sp,
                        lineHeight = 18.sp
                    )
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(18.dp))
                    .background(
                        Brush.horizontalGradient(
                            listOf(AkcentNeon, AkcentMorski)
                        )
                    )
                    .clickable(
                        enabled = moznaWejsc,
                        onClick = onGotowe
                    )
                    .padding(vertical = 16.dp),
                contentAlignment = Alignment.Center
            ) {

                Text(
                    text = "Wejdź do sklepu",
                    color = TekstNaAkcencie,
                    fontWeight = FontWeight.Bold,
                    fontSize = 16.sp
                )
            }
        }
    }
}
