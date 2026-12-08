package shopunilever.dominik.pl.ui.pracownik

import androidx.compose.foundation.Image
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Computer
import androidx.compose.material.icons.rounded.Smartphone
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import shopunilever.dominik.pl.R
import shopunilever.dominik.pl.dane.PreferencjeKonta
import shopunilever.dominik.pl.dane.PreferencjeParowania
import shopunilever.dominik.pl.ui.components.SzkloKarta
import shopunilever.dominik.pl.ui.nowosci.SekcjaNowosci
import shopunilever.dominik.pl.ui.theme.AkcentMorski
import shopunilever.dominik.pl.ui.theme.AkcentNeon
import shopunilever.dominik.pl.ui.theme.TekstDrugi
import shopunilever.dominik.pl.ui.theme.TekstGlowny
import shopunilever.dominik.pl.ui.theme.TekstNaAkcencie

@Composable
fun EkranHomePracownika(
    onOtworzSklep: () -> Unit,
    onLogowaniePcWTle: () -> Unit = onOtworzSklep,
    modifier: Modifier = Modifier,
    widoczna: Boolean = true
) {
    val kontekst = LocalContext.current
    var maDane by remember { mutableStateOf(PreferencjeKonta.czyDaneZapisane(kontekst)) }
    var pokazDialog by remember { mutableStateOf(false) }
    var pokazLogowaniePc by remember { mutableStateOf(false) }
    var poDialoguOtworzPc by remember { mutableStateOf(false) }
    var parowanieAktywne by remember { mutableStateOf(PreferencjeParowania.czyAktywne(kontekst)) }
    var kodParowania by remember { mutableStateOf(PreferencjeParowania.kod(kontekst)) }

    LaunchedEffect(widoczna) {
        if (widoczna) {
            maDane = PreferencjeKonta.czyDaneZapisane(kontekst)
            parowanieAktywne = PreferencjeParowania.czyAktywne(kontekst)
            kodParowania = PreferencjeParowania.kod(kontekst)
            if (maDane) {
                runCatching {
                    shopunilever.dominik.pl.nowosci.NowosciHarmonogram.zaplanujJesliMozna(kontekst)
                    shopunilever.dominik.pl.nowosci.NowosciHarmonogram.odswiezTeraz(kontekst)
                }
            }
        }
    }

    if (pokazDialog) {
        DialogDanychSluzbowych(
            emailPoczatkowy = "",
            hasloPoczatkowe = "",
            onAnuluj = {
                pokazDialog = false
                poDialoguOtworzPc = false
            },
            onZapisz = { email, haslo ->
                PreferencjeKonta.zapiszDane(kontekst, email, haslo)
                maDane = true
                pokazDialog = false
                if (poDialoguOtworzPc) {
                    poDialoguOtworzPc = false
                    pokazLogowaniePc = true
                } else {
                    onOtworzSklep()
                }
            }
        )
    }

    if (pokazLogowaniePc) {
        ArkuszLogowaniaPc(
            onZamknij = { pokazLogowaniePc = false },
            onUruchomLogowanieSklepu = onLogowaniePcWTle
        )
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .statusBarsPadding()
            .padding(horizontal = 24.dp, vertical = 20.dp)
            .verticalScroll(rememberScrollState())
    ) {
        Text(
            text = "Sklep firmowy",
            color = TekstGlowny,
            fontSize = 30.sp,
            fontWeight = FontWeight.Bold
        )
        Spacer(modifier = Modifier.height(22.dp))

        SzkloKarta {
            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Box(
                    modifier = Modifier
                        .size(72.dp)
                        .clip(CircleShape),
                    contentAlignment = Alignment.Center
                ) {
                    Image(
                        painter = painterResource(id = R.drawable.ic_launcher_background),
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize()
                    )
                    Image(
                        painter = painterResource(id = R.drawable.ic_launcher_foreground),
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize()
                    )
                }
                Spacer(modifier = Modifier.height(14.dp))
                Text(
                    text = "Zaloguj się do sklepiku",
                    color = TekstGlowny,
                    fontWeight = FontWeight.Bold,
                    fontSize = 17.sp,
                    textAlign = TextAlign.Center
                )
                if (!maDane) {
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = "Uzupełnij email i hasło w Ustawieniach albo tutaj przy pierwszym logowaniu.",
                        color = TekstDrugi,
                        fontSize = 13.sp,
                        lineHeight = 18.sp,
                        textAlign = TextAlign.Center
                    )
                }
                Spacer(modifier = Modifier.height(18.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    PrzyciskLogowaniaKanal(
                        modifier = Modifier.weight(1f),
                        ikona = Icons.Rounded.Computer,
                        etykieta = "PC",
                        gradient = listOf(AkcentMorski, AkcentNeon),
                        onClick = {
                            if (maDane) {
                                pokazLogowaniePc = true
                            } else {
                                poDialoguOtworzPc = true
                                pokazDialog = true
                            }
                        }
                    )
                    PrzyciskLogowaniaKanal(
                        modifier = Modifier.weight(1f),
                        ikona = Icons.Rounded.Smartphone,
                        etykieta = "Telefon",
                        gradient = listOf(AkcentNeon, AkcentMorski),
                        onClick = {
                            if (maDane) onOtworzSklep() else {
                                poDialoguOtworzPc = false
                                pokazDialog = true
                            }
                        }
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(20.dp))

        SekcjaNowosci(czyNadajnik = true)
    }
}

@Composable
private fun PrzyciskLogowaniaKanal(
    modifier: Modifier,
    ikona: androidx.compose.ui.graphics.vector.ImageVector,
    etykieta: String,
    gradient: List<androidx.compose.ui.graphics.Color>,
    onClick: () -> Unit
) {
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(16.dp))
            .background(Brush.horizontalGradient(gradient))
            .clickable(onClick = onClick)
            .padding(vertical = 15.dp),
        contentAlignment = Alignment.Center
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Icon(
                imageVector = ikona,
                contentDescription = null,
                tint = TekstNaAkcencie
            )
            Text(
                text = etykieta,
                color = TekstNaAkcencie,
                fontWeight = FontWeight.Bold,
                fontSize = 15.sp
            )
        }
    }
}
