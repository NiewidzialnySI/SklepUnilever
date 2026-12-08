package shopunilever.dominik.pl.ui.pracownik

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.LinkOff
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.LockOpen
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.PhoneAndroid
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.FilledTonalIconToggleButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import shopunilever.dominik.pl.dane.PreferencjeParowania
import shopunilever.dominik.pl.firebase.OdbiorcaPolaczony
import shopunilever.dominik.pl.firebase.PodgladPrzywracania
import shopunilever.dominik.pl.firebase.RepozytoriumParowaniaUi
import shopunilever.dominik.pl.firebase.SerwisParowania
import shopunilever.dominik.pl.firebase.StaleFirebase
import shopunilever.dominik.pl.firebase.WpisKataloguKodow
import shopunilever.dominik.pl.tlo.SerwisTlaNadajnika
import shopunilever.dominik.pl.ui.components.SzkloKarta
import shopunilever.dominik.pl.ui.theme.AkcentMorski
import shopunilever.dominik.pl.ui.theme.AkcentNeon
import shopunilever.dominik.pl.ui.theme.Blad
import shopunilever.dominik.pl.ui.theme.Ostrzezenie
import shopunilever.dominik.pl.ui.theme.RamkaKarty
import shopunilever.dominik.pl.ui.theme.Sukces
import shopunilever.dominik.pl.ui.theme.TekstDrugi
import shopunilever.dominik.pl.ui.theme.TekstGlowny
import shopunilever.dominik.pl.ui.theme.TekstNaAkcencie
import shopunilever.dominik.pl.ui.theme.TloKarty
import kotlinx.coroutines.coroutineScope

@Composable
fun EkranUrzadzen(
    modifier: Modifier = Modifier,
    onParowanieZmienione: () -> Unit = {}
) {
    val kontekst = LocalContext.current
    val zakres = rememberCoroutineScope()

    var kod by remember { mutableStateOf(PreferencjeParowania.kod(kontekst)) }
    var aktywne by remember { mutableStateOf(PreferencjeParowania.czyAktywne(kontekst)) }
    var ladowanie by remember { mutableStateOf(false) }
    // Shared RTDB — bez drugiego zestawu ValueEventListener
    val prosby by RepozytoriumParowaniaUi.prosby.collectAsState()
    val prosbyLogowania by RepozytoriumParowaniaUi.prosbyLogowania.collectAsState()
    val odbiorcy by RepozytoriumParowaniaUi.odbiorcy.collectAsState()
    var akcjaProsby by remember { mutableStateOf<String?>(null) }

    var edytowanyOdbiorca by remember { mutableStateOf<OdbiorcaPolaczony?>(null) }
    var nazwaEdycji by remember { mutableStateOf("") }
    var doOdlaczenia by remember { mutableStateOf<OdbiorcaPolaczony?>(null) }
    var potwierdzNowyKod by remember { mutableStateOf(false) }

    var pokazPrzywracanie by remember { mutableStateOf(false) }
    var kodDoPrzywrocenia by remember { mutableStateOf("") }
    var podgladPrzywracania by remember { mutableStateOf<PodgladPrzywracania?>(null) }
    var bladPrzywracania by remember { mutableStateOf<String?>(null) }
    var trwaPrzywracanie by remember { mutableStateOf(false) }
    var katalogKodow by remember { mutableStateOf<List<WpisKataloguKodow>>(emptyList()) }
    var ladowanieKatalogu by remember { mutableStateOf(false) }

    val oczekujace = remember(prosby) { prosby.filter { it.status == "pending" } }
    val logowaniaOczekujace = remember(prosbyLogowania) {
        prosbyLogowania.filter { it.status == "pending" }
    }

    fun uruchomParowanie(nowyKod: Boolean, odlaczWszystkich: Boolean = false) {
        zakres.launch {
            ladowanie = true
            runCatching {
                if (odlaczWszystkich) {
                    runCatching { SerwisParowania.usunWszystkichOdbiorcow(kontekst) }
                }
                if (nowyKod) PreferencjeParowania.wyczysc(kontekst)
                SerwisParowania.uruchomJakoNadajnik(kontekst)
            }.onSuccess {
                kod = it
                aktywne = true
                // FGS dopiero gdy pojawią się odbiorcy (EkranPracownika.odswiezWgOdbiorcow)
                if (odlaczWszystkich) {
                    runCatching { SerwisTlaNadajnika.zatrzymaj(kontekst) }
                }
                onParowanieZmienione()
                RepozytoriumParowaniaUi.restart(kontekst)
                if (odlaczWszystkich) {
                    Toast.makeText(kontekst, "Nowy kod — urządzenia odłączone", Toast.LENGTH_SHORT).show()
                }
            }.onFailure {
                Toast.makeText(kontekst, it.message ?: "Błąd parowania", Toast.LENGTH_SHORT).show()
            }
            ladowanie = false
        }
    }

    if (potwierdzNowyKod) {
        AlertDialog(
            onDismissRequest = { potwierdzNowyKod = false },
            icon = {
                Icon(Icons.Rounded.Refresh, null, tint = Ostrzezenie, modifier = Modifier.size(28.dp))
            },
            title = { Text("Nowy kod?", fontWeight = FontWeight.Bold) },
            text = {
                Text(
                    if (odbiorcy.isEmpty()) {
                        "Wygenerujesz nowy kod QR."
                    } else {
                        "Wszystkie sparowane urządzenia (${odbiorcy.size}) stracą dostęp i muszą zostać dodane ponownie — zeskanują nowy kod."
                    }
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    potwierdzNowyKod = false
                    uruchomParowanie(nowyKod = true, odlaczWszystkich = true)
                }) {
                    Text("Nowy kod", color = Ostrzezenie, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { potwierdzNowyKod = false }) {
                    Text("Anuluj", color = TekstDrugi)
                }
            }
        )
    }

    edytowanyOdbiorca?.let { o ->
        AlertDialog(
            onDismissRequest = { edytowanyOdbiorca = null },
            title = { Text("Nazwa", fontWeight = FontWeight.Bold) },
            text = {
                OutlinedTextField(
                    value = nazwaEdycji,
                    onValueChange = { nazwaEdycji = it.take(40) },
                    singleLine = true,
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = AkcentNeon,
                        focusedLabelColor = AkcentNeon,
                        cursorColor = AkcentNeon
                    )
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    zakres.launch {
                        runCatching {
                            SerwisParowania.zmienNazweOdbiorcy(kontekst, o.id, nazwaEdycji)
                        }
                        edytowanyOdbiorca = null
                    }
                }) { Text("OK", color = AkcentNeon, fontWeight = FontWeight.Bold) }
            },
            dismissButton = {
                TextButton(onClick = { edytowanyOdbiorca = null }) {
                    Text("Anuluj", color = TekstDrugi)
                }
            }
        )
    }

    doOdlaczenia?.let { o ->
        AlertDialog(
            onDismissRequest = { doOdlaczenia = null },
            icon = {
                Icon(Icons.Rounded.LinkOff, null, tint = Blad, modifier = Modifier.size(28.dp))
            },
            title = { Text("Odłączyć?", fontWeight = FontWeight.Bold) },
            text = { Text("„${o.nazwa}” straci dostęp.") },
            confirmButton = {
                TextButton(onClick = {
                    zakres.launch {
                        runCatching { SerwisParowania.usunOdbiorce(kontekst, o.id) }
                        doOdlaczenia = null
                    }
                }) { Text("Odłącz", color = Blad, fontWeight = FontWeight.Bold) }
            },
            dismissButton = {
                TextButton(onClick = { doOdlaczenia = null }) {
                    Text("Anuluj", color = TekstDrugi)
                }
            }
        )
    }

    if (pokazPrzywracanie) {
        LaunchedEffect(Unit) {
            ladowanieKatalogu = true
            runCatching { SerwisParowania.zsynchronizujPodsumowanieKodu(kontekst) }
            katalogKodow = runCatching {
                SerwisParowania.pobierzKatalogKodow(kontekst)
            }.getOrDefault(emptyList())
            ladowanieKatalogu = false
        }
        AlertDialog(
            onDismissRequest = {
                if (!trwaPrzywracanie) {
                    pokazPrzywracanie = false
                    podgladPrzywracania = null
                    bladPrzywracania = null
                }
            },
            title = { Text("Wszystkie kody parowania", fontWeight = FontWeight.Bold) },
            text = {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 480.dp)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        "Przytrzymałeś QR 10 s. Wszystkie kody z bazy — liczba urządzeń i " +
                            "nazwy (częściowo ukryte). Możesz przejąć kod z innego telefonu " +
                            "na ten smartfon.",
                        color = TekstDrugi,
                        fontSize = 13.sp
                    )
                    if (ladowanieKatalogu) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.Center
                        ) {
                            CircularProgressIndicator(
                                color = AkcentNeon,
                                modifier = Modifier.size(28.dp)
                            )
                        }
                    } else if (katalogKodow.isEmpty()) {
                        Text(
                            "Brak kodów w bazie (albo brak uprawnień odczytu).",
                            color = Ostrzezenie,
                            fontSize = 13.sp
                        )
                    } else {
                        Text(
                            "Dostępne kody (${katalogKodow.size}):",
                            color = TekstGlowny,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 13.sp
                        )
                        katalogKodow.forEach { wpis ->
                            val tlo = if (wpis.czyAktualny) {
                                AkcentNeon.copy(alpha = 0.18f)
                            } else {
                                TloKarty
                            }
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(tlo)
                                    .clickable {
                                        kodDoPrzywrocenia = wpis.kod
                                        podgladPrzywracania = null
                                        bladPrzywracania = null
                                        val cm = kontekst.getSystemService(
                                            Context.CLIPBOARD_SERVICE
                                        ) as ClipboardManager
                                        cm.setPrimaryClip(
                                            ClipData.newPlainText("kod", wpis.kod)
                                        )
                                    }
                                    .padding(12.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = wpis.kod.chunked(4).joinToString(" "),
                                        color = TekstGlowny,
                                        fontFamily = FontFamily.Monospace,
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 16.sp
                                    )
                                    Text(
                                        text = "${wpis.liczbaUrzadzen} urz.",
                                        color = if (wpis.liczbaUrzadzen > 0) AkcentNeon else TekstDrugi,
                                        fontWeight = FontWeight.SemiBold,
                                        fontSize = 13.sp
                                    )
                                }
                                Text(
                                    if (wpis.czyAktualny) {
                                        "● aktualny — tap = kopiuj"
                                    } else {
                                        "○ można przejąć na ten telefon — tap = wybierz"
                                    },
                                    color = if (wpis.czyAktualny) Sukces else AkcentMorski,
                                    fontSize = 11.sp
                                )
                                if (wpis.emailNadajnika.isNotBlank()) {
                                    val e = wpis.emailNadajnika
                                    val masked = if (e.length <= 3) "***"
                                    else e.take(2) + "***" + e.substringAfter("@", "").let {
                                        if (it.isEmpty()) "" else "@$it"
                                    }
                                    Text(masked, color = TekstDrugi, fontSize = 11.sp, maxLines = 1)
                                }
                                if (wpis.nazwyUrzadzen.isEmpty()) {
                                    Text(
                                        "Brak listy urządzeń (otwórz Urządzenia na starym telefonie raz, żeby zsynchronizować)",
                                        color = Ostrzezenie,
                                        fontSize = 11.sp
                                    )
                                } else {
                                    Text(
                                        wpis.nazwyUrzadzen.joinToString(" · "),
                                        color = TekstGlowny,
                                        fontSize = 12.sp,
                                        maxLines = 3,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                    }
                    OutlinedTextField(
                        value = kodDoPrzywrocenia,
                        onValueChange = {
                            kodDoPrzywrocenia = PreferencjeParowania.normalizuj(it)
                            podgladPrzywracania = null
                            bladPrzywracania = null
                        },
                        label = { Text("Kod do przywrócenia") },
                        singleLine = true,
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = AkcentNeon,
                            focusedLabelColor = AkcentNeon,
                            cursorColor = AkcentNeon
                        )
                    )
                    TextButton(
                        enabled = !trwaPrzywracanie &&
                            kodDoPrzywrocenia.length == StaleFirebase.DLUGOSC_KODU,
                        onClick = {
                            zakres.launch {
                                trwaPrzywracanie = true
                                runCatching {
                                    SerwisParowania.sprawdzKodDoPrzywrocenia(
                                        kontekst,
                                        kodDoPrzywrocenia
                                    )
                                }.onSuccess {
                                    podgladPrzywracania = it
                                    bladPrzywracania = null
                                }.onFailure {
                                    podgladPrzywracania = null
                                    bladPrzywracania = it.message
                                        ?: "Nie znaleziono kodu w bazie."
                                }
                                trwaPrzywracanie = false
                            }
                        }
                    ) {
                        Text("Sprawdź kod", color = AkcentNeon)
                    }
                    podgladPrzywracania?.let { podglad ->
                        val zInnego = podglad.uidNadajnika != PreferencjeParowania.uid(kontekst)
                        Text(
                            if (zInnego) {
                                "Przejęcie z innego telefonu — urządzeń: ${podglad.odbiorcy.size}"
                            } else {
                                "Urządzenia przy tym kodzie: ${podglad.odbiorcy.size}"
                            },
                            color = TekstGlowny,
                            fontWeight = FontWeight.SemiBold
                        )
                        if (podglad.odbiorcy.isEmpty()) {
                            Text("Brak podpiętych urządzeń w mirrorze.", color = TekstDrugi, fontSize = 13.sp)
                        } else {
                            podglad.odbiorcy.forEach { o ->
                                Text(
                                    "• ${SerwisParowania.maskujNazweUrzadzenia(o.nazwa)}",
                                    color = TekstDrugi,
                                    fontSize = 13.sp
                                )
                            }
                        }
                    }
                    bladPrzywracania?.let {
                        Text(it, color = Blad, fontSize = 13.sp)
                    }
                }
            },
            confirmButton = {
                TextButton(
                    enabled = !trwaPrzywracanie && podgladPrzywracania != null,
                    onClick = {
                        val podglad = podgladPrzywracania ?: return@TextButton
                        zakres.launch {
                            trwaPrzywracanie = true
                            runCatching {
                                SerwisParowania.przywrocKodParowania(kontekst, podglad.kod)
                            }.onSuccess {
                                kod = it
                                aktywne = true
                                RepozytoriumParowaniaUi.restart(kontekst)
                                onParowanieZmienione()
                                pokazPrzywracanie = false
                                podgladPrzywracania = null
                                Toast.makeText(
                                    kontekst,
                                    "Przywrócono kod parowania",
                                    Toast.LENGTH_SHORT
                                ).show()
                            }.onFailure {
                                bladPrzywracania = "Nie udało się przywrócić kodu."
                            }
                            trwaPrzywracanie = false
                        }
                    }
                ) {
                    val zInnego = podgladPrzywracania?.uidNadajnika != PreferencjeParowania.uid(kontekst)
                    Text(
                        if (zInnego) "Przejmij na ten telefon" else "Przywróć ten kod",
                        color = AkcentNeon,
                        fontWeight = FontWeight.Bold
                    )
                }
            },
            dismissButton = {
                TextButton(
                    enabled = !trwaPrzywracanie,
                    onClick = {
                        pokazPrzywracanie = false
                        podgladPrzywracania = null
                        bladPrzywracania = null
                    }
                ) {
                    Text("Zamknij", color = TekstDrugi)
                }
            }
        )
    }

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .statusBarsPadding()
            .padding(horizontal = 24.dp, vertical = 20.dp)
    ) {
        item(key = "tytul") {
            Text(
                text = "Parowanie",
                color = TekstGlowny,
                fontSize = 30.sp,
                fontWeight = FontWeight.Bold
            )
            Spacer(modifier = Modifier.height(18.dp))
        }

        if (oczekujace.isNotEmpty()) {
            item(key = "prosby-hdr") {
                SzkloKarta {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Rounded.NotificationsActive, null, tint = Ostrzezenie)
                        Spacer(modifier = Modifier.size(10.dp))
                        Text("Parowanie", color = TekstGlowny, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                    }
                    Spacer(modifier = Modifier.height(12.dp))
                    oczekujace.forEach { p ->
                        KartaDecyzji(
                            tytul = p.nazwaUrzadzenia,
                            ladowanie = akcjaProsby == "pair:${p.id}",
                            onAkceptuj = {
                                zakres.launch {
                                    akcjaProsby = "pair:${p.id}"
                                    runCatching { SerwisParowania.zatwierdzProsbe(kontekst, p.id) }
                                    akcjaProsby = null
                                }
                            },
                            onOdrzuc = {
                                zakres.launch {
                                    akcjaProsby = "pair:${p.id}"
                                    runCatching { SerwisParowania.odrzucProsbe(kontekst, p.id) }
                                    akcjaProsby = null
                                }
                            }
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                    }
                }
                Spacer(modifier = Modifier.height(16.dp))
            }
        }

        if (logowaniaOczekujace.isNotEmpty()) {
            item(key = "logowania-hdr") {
                SzkloKarta {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Rounded.LockOpen, null, tint = AkcentMorski)
                        Spacer(modifier = Modifier.size(10.dp))
                        Text("Logowanie", color = TekstGlowny, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                    }
                    Spacer(modifier = Modifier.height(12.dp))
                    logowaniaOczekujace.forEach { p ->
                        KartaDecyzji(
                            tytul = p.nazwaUrzadzenia,
                            ladowanie = akcjaProsby == "login:${p.id}",
                            onAkceptuj = {
                                zakres.launch {
                                    akcjaProsby = "login:${p.id}"
                                    runCatching { SerwisParowania.zatwierdzLogowanie(kontekst, p.id) }
                                    akcjaProsby = null
                                }
                            },
                            onOdrzuc = {
                                zakres.launch {
                                    akcjaProsby = "login:${p.id}"
                                    runCatching { SerwisParowania.odrzucLogowanie(kontekst, p.id) }
                                    akcjaProsby = null
                                }
                            }
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                    }
                }
                Spacer(modifier = Modifier.height(16.dp))
            }
        }

        item(key = "qr") {
            SzkloKarta {
                if (kod.isNotBlank()) {
                    val trescQr = "${StaleFirebase.PREFIX_QR}$kod"
                    Box(modifier = Modifier.fillMaxWidth()) {
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            // Tap = kopiuj; przytrzymaj 10 s = panel przywracania starego kodu
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(12.dp))
                                    .pointerInput(kod) {
                                        detectTapGestures(
                                            onTap = {
                                                val cm = kontekst.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                                cm.setPrimaryClip(ClipData.newPlainText("kod", kod))
                                                Toast.makeText(kontekst, "Skopiowano kod", Toast.LENGTH_SHORT).show()
                                            },
                                            onPress = {
                                                coroutineScope {
                                                    val zadanie = launch {
                                                        delay(10_000L)
                                                        pokazPrzywracanie = true
                                                        bladPrzywracania = null
                                                        podgladPrzywracania = null
                                                        kodDoPrzywrocenia = ""
                                                    }
                                                    try {
                                                        tryAwaitRelease()
                                                    } finally {
                                                        zadanie.cancel()
                                                    }
                                                }
                                            }
                                        )
                                    }
                            ) {
                                KodQrParowania(tresc = trescQr, rozmiar = 200.dp)
                            }
                            Spacer(modifier = Modifier.height(14.dp))
                            Text(
                                text = kod.chunked(4).joinToString(" "),
                                color = TekstGlowny,
                                fontSize = 24.sp,
                                fontWeight = FontWeight.Bold,
                                fontFamily = FontFamily.Monospace,
                                letterSpacing = 2.sp,
                                textAlign = TextAlign.Center,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        val cm = kontekst.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                        cm.setPrimaryClip(ClipData.newPlainText("kod", kod))
                                        Toast.makeText(kontekst, "Skopiowano kod", Toast.LENGTH_SHORT).show()
                                    }
                            )
                            if (ladowanie) {
                                Spacer(modifier = Modifier.height(8.dp))
                                CircularProgressIndicator(color = AkcentNeon, modifier = Modifier.size(22.dp))
                            }
                        }
                        // Reset / nowy kod — róg karty
                        FilledTonalIconButton(
                            onClick = { potwierdzNowyKod = true },
                            enabled = !ladowanie,
                            modifier = Modifier
                                .align(Alignment.TopEnd)
                                .size(40.dp),
                            colors = IconButtonDefaults.filledTonalIconButtonColors(
                                contentColor = Ostrzezenie
                            )
                        ) {
                            Icon(Icons.Rounded.Refresh, contentDescription = "Nowy kod")
                        }
                    }
                } else if (ladowanie) {
                    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator(color = AkcentNeon, modifier = Modifier.size(28.dp))
                    }
                } else {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .background(Brush.horizontalGradient(listOf(AkcentNeon, AkcentMorski)))
                            .clickable { uruchomParowanie(nowyKod = false) }
                            .padding(vertical = 14.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(Icons.Rounded.Link, null, tint = TekstNaAkcencie, modifier = Modifier.size(22.dp))
                    }
                }
            }
        }

        if (odbiorcy.isNotEmpty()) {
            item(key = "urzadzenia") {
                Spacer(modifier = Modifier.height(16.dp))
                SzkloKarta {
                    Text(
                        "Urządzenia",
                        color = TekstGlowny,
                        fontWeight = FontWeight.Bold,
                        fontSize = 16.sp
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    odbiorcy.forEachIndexed { indeks, o ->
                        if (indeks > 0) {
                            HorizontalDivider(
                                color = RamkaKarty,
                                modifier = Modifier.padding(vertical = 4.dp)
                            )
                        }
                        WierszUrzadzenia(
                            odbiorca = o,
                            onEdytuj = {
                                nazwaEdycji = o.nazwa
                                edytowanyOdbiorca = o
                            },
                            onAutoLogowanie = { wlacz ->
                                zakres.launch {
                                    runCatching {
                                        SerwisParowania.ustawAutoLogowanie(kontekst, o.id, wlacz)
                                    }
                                }
                            },
                            onOdlacz = { doOdlaczenia = o }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun WierszUrzadzenia(
    odbiorca: OdbiorcaPolaczony,
    onEdytuj: () -> Unit,
    onAutoLogowanie: (Boolean) -> Unit,
    onOdlacz: () -> Unit
) {
    ListItem(
        headlineContent = {
            Text(
                text = odbiorca.nazwa,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        },
        leadingContent = {
            Icon(Icons.Rounded.PhoneAndroid, contentDescription = null)
        },
        trailingContent = {
            Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                FilledTonalIconButton(
                    onClick = onEdytuj,
                    modifier = Modifier.size(40.dp)
                ) {
                    Icon(Icons.Rounded.Edit, contentDescription = "Zmień nazwę")
                }
                FilledTonalIconToggleButton(
                    checked = odbiorca.autoLogowanie,
                    onCheckedChange = onAutoLogowanie,
                    modifier = Modifier.size(40.dp),
                    colors = IconButtonDefaults.filledTonalIconToggleButtonColors(
                        checkedContainerColor = Sukces.copy(alpha = 0.22f),
                        checkedContentColor = Sukces,
                        containerColor = Ostrzezenie.copy(alpha = 0.16f),
                        contentColor = Ostrzezenie
                    )
                ) {
                    Icon(
                        imageVector = if (odbiorca.autoLogowanie) {
                            Icons.Rounded.LockOpen
                        } else {
                            Icons.Rounded.Lock
                        },
                        contentDescription = if (odbiorca.autoLogowanie) {
                            "Auto-logowanie wł."
                        } else {
                            "Wymaga zgody"
                        }
                    )
                }
                FilledTonalIconButton(
                    onClick = onOdlacz,
                    modifier = Modifier.size(40.dp),
                    colors = IconButtonDefaults.filledTonalIconButtonColors(
                        containerColor = Blad.copy(alpha = 0.16f),
                        contentColor = Blad
                    )
                ) {
                    Icon(Icons.Rounded.LinkOff, contentDescription = "Odłącz")
                }
            }
        },
        colors = ListItemDefaults.colors(
            containerColor = Color.Transparent,
            headlineColor = TekstGlowny,
            leadingIconColor = AkcentNeon
        )
    )
}

@Composable
private fun KartaDecyzji(
    tytul: String,
    ladowanie: Boolean,
    onAkceptuj: () -> Unit,
    onOdrzuc: () -> Unit
) {
    ListItem(
        headlineContent = {
            Text(
                text = tytul,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        },
        leadingContent = {
            Icon(Icons.Rounded.PhoneAndroid, contentDescription = null)
        },
        trailingContent = {
            if (ladowanie) {
                CircularProgressIndicator(
                    color = AkcentNeon,
                    modifier = Modifier.size(20.dp),
                    strokeWidth = 2.dp
                )
            } else {
                Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                    FilledTonalIconButton(
                        onClick = onAkceptuj,
                        modifier = Modifier.size(40.dp),
                        colors = IconButtonDefaults.filledTonalIconButtonColors(
                            containerColor = Sukces.copy(alpha = 0.18f),
                            contentColor = Sukces
                        )
                    ) {
                        Icon(Icons.Rounded.Check, contentDescription = "Akceptuj")
                    }
                    FilledTonalIconButton(
                        onClick = onOdrzuc,
                        modifier = Modifier.size(40.dp),
                        colors = IconButtonDefaults.filledTonalIconButtonColors(
                            containerColor = Blad.copy(alpha = 0.16f),
                            contentColor = Blad
                        )
                    ) {
                        Icon(Icons.Rounded.Close, contentDescription = "Odrzuć")
                    }
                }
            }
        },
        colors = ListItemDefaults.colors(
            containerColor = Color.White.copy(alpha = 0.06f),
            headlineColor = TekstGlowny,
            leadingIconColor = TekstDrugi
        ),
        modifier = Modifier.clip(RoundedCornerShape(14.dp))
    )
}
