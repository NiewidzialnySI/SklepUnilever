package shopunilever.dominik.pl.ui.pracownik

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.zIndex
import shopunilever.dominik.pl.dane.PreferencjeParowania
import shopunilever.dominik.pl.firebase.PowiadomieniaParowania
import shopunilever.dominik.pl.firebase.RepozytoriumParowaniaUi
import shopunilever.dominik.pl.tlo.SerwisTlaNadajnika
import shopunilever.dominik.pl.ui.IntentyNawigacji
import shopunilever.dominik.pl.ui.components.TloAplikacji

/**
 * Zachowuje composition, ale usuwa niewidoczną warstwę z obszaru hit-testingu.
 * Nie używać alpha=0 jako jedynej blokady dotyku (E24).
 */
private fun Modifier.warstwaInteraktywna(widoczna: Boolean): Modifier {
    val bazowy = this.layout { measurable, constraints ->
        val placeable = measurable.measure(constraints)
        layout(placeable.width, placeable.height) {
            if (widoczna) {
                placeable.placeRelative(0, 0)
            }
        }
    }
    return if (widoczna) bazowy else bazowy.clearAndSetSemantics { }
}

@Composable
fun EkranPracownika(modifier: Modifier = Modifier) {
    val kontekst = LocalContext.current
    var zakladka by remember { mutableStateOf(ZakladkaPracownika.DOM) }
    var pokazSklep by remember { mutableStateOf(false) }
    var logowaniePcWTle by remember { mutableStateOf(false) }
    var restartNasluchu by remember { mutableStateOf(0) }
    val juzPowiadomione = remember { mutableSetOf<String>() }
    // Po pierwszym wejściu zakładka zostaje w pamięci — bez zimnego startu (QR + Firebase).
    var odwiedzone by remember { mutableStateOf(setOf(ZakladkaPracownika.DOM)) }

    val onOtworzSklep = remember { { pokazSklep = true } }
    val onZamknijSklep = remember { { pokazSklep = false } }
    val onLogowaniePcWTle = remember {
        {
            pokazSklep = false
            logowaniePcWTle = true
        }
    }
    val onZamknijLogowaniePc = remember {
        {
            logowaniePcWTle = false
        }
    }
    val onParowanieZmienione = remember {
        {
            restartNasluchu++
            Unit
        }
    }
    val onZmianaZakladki = remember {
        { nowa: ZakladkaPracownika ->
            zakladka = nowa
        }
    }

    val badge by RepozytoriumParowaniaUi.badgeOczekujace.collectAsState()
    val prosby by RepozytoriumParowaniaUi.prosby.collectAsState()
    val prosbyLogowania by RepozytoriumParowaniaUi.prosbyLogowania.collectAsState()
    val odbiorcy by RepozytoriumParowaniaUi.odbiorcy.collectAsState()

    val chceUrzadzenia by IntentyNawigacji.otworzUrzadzenia.collectAsState()
    LaunchedEffect(chceUrzadzenia) {
        if (chceUrzadzenia) {
            pokazSklep = false
            logowaniePcWTle = false
            zakladka = ZakladkaPracownika.URZADZENIA
            IntentyNawigacji.skonsumujOtworzUrzadzenia()
        }
    }

    LaunchedEffect(zakladka) {
        odwiedzone = odwiedzone + zakladka
    }

    // Jeden zestaw listenerów RTDB
    LaunchedEffect(restartNasluchu) {
        if (PreferencjeParowania.czyAktywne(kontekst)) {
            RepozytoriumParowaniaUi.restart(kontekst)
        } else {
            runCatching { SerwisTlaNadajnika.zatrzymaj(kontekst) }
            RepozytoriumParowaniaUi.stop()
        }
    }

    // FGS SMS tylko gdy są sparowane, niezablokowane urządzenia (relay dla rodziny)
    val liczbaAktywnychOdbiorcow = odbiorcy.count { !it.zablokowany }
    LaunchedEffect(restartNasluchu, liczbaAktywnychOdbiorcow) {
        if (PreferencjeParowania.czyAktywne(kontekst)) {
            runCatching {
                SerwisTlaNadajnika.odswiezWgOdbiorcow(kontekst, liczbaAktywnychOdbiorcow)
            }
        } else {
            runCatching { SerwisTlaNadajnika.zatrzymaj(kontekst) }
        }
    }

    // Ciche powiadomienia o nowych prośbach (bez drugiego listenera)
    LaunchedEffect(prosby, prosbyLogowania) {
        prosby.filter { it.status == "pending" }.forEach { p ->
            if (juzPowiadomione.add("pair:${p.id}")) {
                PowiadomieniaParowania.pokazCichePrzypomnienie(kontekst, p.nazwaUrzadzenia, p.id)
            }
        }
        prosbyLogowania.filter { it.status == "pending" }.forEach { p ->
            if (juzPowiadomione.add("login:${p.id}")) {
                PowiadomieniaParowania.pokazCichePrzypomnienie(
                    kontekst,
                    p.nazwaUrzadzenia,
                    "login-${p.id}"
                )
            }
        }
        // Prośba zniknęła z pending (akceptacja/odrzucenie/usunięcie) — usuń też jej powiadomienie.
        val doUsuniecia = juzPowiadomione.filter { klucz ->
            when {
                klucz.startsWith("pair:") ->
                    prosby.none { it.status == "pending" && "pair:${it.id}" == klucz }
                klucz.startsWith("login:") ->
                    prosbyLogowania.none { it.status == "pending" && "login:${it.id}" == klucz }
                else -> false
            }
        }
        doUsuniecia.forEach { klucz ->
            val idProsby = klucz.substringAfter(':')
            val kluczPowiadomienia = if (klucz.startsWith("login:")) "login-$idProsby" else idProsby
            PowiadomieniaParowania.anulujProsbe(kontekst, kluczPowiadomienia)
            juzPowiadomione.remove(klucz)
        }
    }

    val warstwaDom = !pokazSklep && !logowaniePcWTle

    // Sklep / logowanie PC jako warstwa nad zakładkami — NIE niszczy keep-alive
    Box(modifier = modifier.fillMaxSize()) {
        TloAplikacji(
            modifier = Modifier
                .fillMaxSize()
                .zIndex(0f)
                .warstwaInteraktywna(warstwaDom)
        ) {
            Column(modifier = Modifier.fillMaxSize()) {
                Box(modifier = Modifier.weight(1f)) {
                    if (ZakladkaPracownika.DOM in odwiedzone) {
                        ZakladkaWarstwa(widoczna = zakladka == ZakladkaPracownika.DOM && warstwaDom) {
                            EkranHomePracownika(
                                onOtworzSklep = onOtworzSklep,
                                onLogowaniePcWTle = onLogowaniePcWTle,
                                widoczna = zakladka == ZakladkaPracownika.DOM && warstwaDom
                            )
                        }
                    }
                    if (ZakladkaPracownika.URZADZENIA in odwiedzone) {
                        ZakladkaWarstwa(widoczna = zakladka == ZakladkaPracownika.URZADZENIA && warstwaDom) {
                            EkranUrzadzen(onParowanieZmienione = onParowanieZmienione)
                        }
                    }
                    if (ZakladkaPracownika.USTAWIENIA in odwiedzone) {
                        ZakladkaWarstwa(widoczna = zakladka == ZakladkaPracownika.USTAWIENIA && warstwaDom) {
                            EkranUstawien()
                        }
                    }
                }
                if (warstwaDom) {
                    DolnyPasekPracownika(
                        aktywna = zakladka,
                        onZmiana = onZmianaZakladki,
                        badgeUrzadzenia = badge
                    )
                }
            }
        }

        if (pokazSklep) {
            EkranWebViewSklepu(
                onZamknij = onZamknijSklep,
                modifier = Modifier
                    .fillMaxSize()
                    .zIndex(2f)
            )
        }

        if (logowaniePcWTle) {
            EkranWebViewSklepu(
                onZamknij = onZamknijLogowaniePc,
                trybLogowaniaPc = true,
                onSesjaPcOpublikowana = onZamknijLogowaniePc,
                modifier = Modifier
                    .fillMaxSize()
                    .zIndex(3f)
            )
        }
    }
}

/** Zachowuje composition zakładki — niewidoczna bez hit-test (E24). */
@Composable
private fun ZakladkaWarstwa(
    widoczna: Boolean,
    content: @Composable () -> Unit
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .zIndex(if (widoczna) 1f else 0f)
            .warstwaInteraktywna(widoczna)
    ) {
        content()
    }
}
