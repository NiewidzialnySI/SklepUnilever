package shopunilever.dominik.pl.ui.pracownik

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.util.Patterns
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Email
import androidx.compose.material.icons.rounded.QrCodeScanner
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.autofill.ContentType
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.contentType
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.codescanner.GmsBarcodeScannerOptions
import com.google.mlkit.vision.codescanner.GmsBarcodeScanning
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import shopunilever.dominik.pl.dane.SesjaLogowaniaPc
import shopunilever.dominik.pl.firebase.SerwisLogowaniaPc
import shopunilever.dominik.pl.firebase.StaleFirebase
import shopunilever.dominik.pl.ui.theme.AkcentMorski
import shopunilever.dominik.pl.ui.theme.AkcentNeon
import shopunilever.dominik.pl.ui.theme.Sukces
import shopunilever.dominik.pl.ui.theme.TekstDrugi
import shopunilever.dominik.pl.ui.theme.TekstGlowny
import shopunilever.dominik.pl.ui.theme.TekstNaAkcencie

private val PinBlad = Color(0xFFFF6B7A)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ArkuszLogowaniaPc(
    onZamknij: () -> Unit,
    onUruchomLogowanieSklepu: () -> Unit
) {
    val kontekst = LocalContext.current
    val zakres = rememberCoroutineScope()
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val focusPin = remember { FocusRequester() }
    val focusEmail = remember { FocusRequester() }
    val klawiatura = LocalSoftwareKeyboardController.current
    val scroll = rememberScrollState()

    var pokazEmail by remember { mutableStateOf(false) }
    var email by remember { mutableStateOf("") }
    var bladQr by remember { mutableStateOf<String?>(null) }
    var ladowanie by remember { mutableStateOf(false) }
    /** Tylko blokuje ponowne submit PIN — nie wyłącza TextField (to zamyka klawiaturę). */
    var pinSprawdzany by remember { mutableStateOf(false) }
    var pin by remember { mutableStateOf("") }
    var pinBlad by remember { mutableStateOf(false) }
    var linkSkopiowany by remember { mutableStateOf(false) }

    val emailOk = SerwisLogowaniaPc.czyEmailPoprawny(email)
    val linkPc = StaleFirebase.PC_LOGIN_PAGES_BASE.trimEnd('/') + "/"

    fun poPrzypieciuSesji(sessionId: String, klucz: ByteArray?) {
        SesjaLogowaniaPc.ustaw(sessionId, klucz, wTle = true)
        onZamknij()
        onUruchomLogowanieSklepu()
    }

    fun kopiujLink() {
        val cm = kontekst.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText("pc_login", linkPc))
        linkSkopiowany = true
    }

    fun polaczKodem(kod: String) {
        val normalny = kod.trim().uppercase()
        if (ladowanie || pinSprawdzany || normalny.length != StaleFirebase.DLUGOSC_KODU_PC) return
        zakres.launch {
            pinSprawdzany = true
            pinBlad = false
            runCatching {
                val skan = SerwisLogowaniaPc.polaczPoKodzie(kontekst, normalny)
                SerwisLogowaniaPc.przypnijSesje(kontekst, skan.sessionId)
                klawiatura?.hide()
                pin = ""
                poPrzypieciuSesji(skan.sessionId, skan.kluczAes)
            }.onFailure {
                pin = ""
                pinBlad = true
                focusPin.requestFocus()
                klawiatura?.show()
            }
            pinSprawdzany = false
        }
    }

    LaunchedEffect(Unit) {
        delay(280)
        runCatching { focusPin.requestFocus() }
    }

    LaunchedEffect(pokazEmail) {
        if (!pokazEmail) return@LaunchedEffect
        delay(80)
        runCatching {
            focusEmail.requestFocus()
            klawiatura?.show()
        }
    }

    ModalBottomSheet(
        onDismissRequest = { if (!ladowanie) onZamknij() },
        sheetState = sheetState,
        contentWindowInsets = { WindowInsets(0, 0, 0, 0) },
        containerColor = Color(0xFF121A24)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(scroll)
                .padding(horizontal = 24.dp)
                .padding(top = 4.dp, bottom = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = "Logowanie PC",
                color = TekstGlowny,
                fontWeight = FontWeight.Bold,
                fontSize = 22.sp
            )

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(enabled = !ladowanie) { kopiujLink() }
                    .padding(vertical = 2.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(
                    text = linkPc.removePrefix("https://"),
                    color = AkcentNeon,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = if (linkSkopiowany) "Skopiowano" else "Dotknij, aby skopiować",
                    color = if (linkSkopiowany) Sukces else TekstDrugi,
                    fontSize = 12.sp,
                    modifier = Modifier.padding(top = 2.dp)
                )
            }

            Button(
                onClick = {
                    zakres.launch {
                        ladowanie = true
                        bladQr = null
                        pinBlad = false
                        klawiatura?.hide()
                        runCatching {
                            val opcje = GmsBarcodeScannerOptions.Builder()
                                .setBarcodeFormats(Barcode.FORMAT_QR_CODE)
                                .enableAutoZoom()
                                .build()
                            val skaner = GmsBarcodeScanning.getClient(kontekst, opcje)
                            val wynik = skaner.startScan().await()
                            val skan = SerwisLogowaniaPc.parsujSkanQr(wynik.rawValue.orEmpty())
                            SerwisLogowaniaPc.przypnijSesje(kontekst, skan.sessionId)
                            poPrzypieciuSesji(skan.sessionId, skan.kluczAes)
                        }.onFailure {
                            if (it.message?.contains("cancel", ignoreCase = true) != true) {
                                bladQr = it.message ?: "Skanowanie nie powiodło się"
                            }
                        }
                        ladowanie = false
                    }
                },
                enabled = !ladowanie,
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.buttonColors(containerColor = AkcentMorski)
            ) {
                Icon(Icons.Rounded.QrCodeScanner, contentDescription = null, tint = TekstNaAkcencie)
                Text(
                    text = if (ladowanie) "Skanuję…" else "Skanuj QR",
                    modifier = Modifier.padding(start = 8.dp, top = 4.dp, bottom = 4.dp),
                    color = TekstNaAkcencie,
                    fontWeight = FontWeight.Bold
                )
            }

            Box(
                modifier = Modifier.fillMaxWidth(),
                contentAlignment = Alignment.Center
            ) {
                BasicTextField(
                    value = pin,
                    onValueChange = { raw ->
                        val oczyszczony = raw.uppercase()
                            .filter { it in StaleFirebase.ALFABET }
                            .take(StaleFirebase.DLUGOSC_KODU_PC)
                        pin = oczyszczony
                        if (oczyszczony.isNotEmpty()) pinBlad = false
                        if (oczyszczony.length == StaleFirebase.DLUGOSC_KODU_PC) {
                            polaczKodem(oczyszczony)
                        }
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(56.dp)
                        .focusRequester(focusPin)
                        .alpha(0.02f)
                        .semantics { contentType = ContentType.SmsOtpCode },
                    enabled = true,
                    singleLine = true,
                    textStyle = TextStyle(color = TekstGlowny, fontSize = 1.sp),
                    cursorBrush = SolidColor(if (pinBlad) PinBlad else AkcentNeon),
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Ascii,
                        imeAction = ImeAction.Done,
                        autoCorrectEnabled = false
                    ),
                    keyboardActions = KeyboardActions(onDone = { polaczKodem(pin) })
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable {
                            focusPin.requestFocus()
                            klawiatura?.show()
                        },
                    horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterHorizontally)
                ) {
                    repeat(StaleFirebase.DLUGOSC_KODU_PC) { i ->
                        val znak = pin.getOrNull(i)?.toString().orEmpty()
                        val aktywny = pin.length == i && !pinBlad
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                                .border(
                                    width = if (aktywny || pinBlad) 2.dp else 1.dp,
                                    color = when {
                                        pinBlad -> PinBlad
                                        aktywny -> AkcentNeon
                                        znak.isNotEmpty() -> AkcentMorski
                                        else -> TekstDrugi.copy(alpha = 0.55f)
                                    },
                                    shape = RoundedCornerShape(10.dp)
                                )
                                .background(Color(0xFF0B121C), RoundedCornerShape(10.dp)),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = znak,
                                color = TekstGlowny,
                                fontSize = 16.sp,
                                fontWeight = FontWeight.Bold,
                                fontFamily = FontFamily.Monospace,
                                textAlign = TextAlign.Center
                            )
                        }
                    }
                }
            }

            Text(
                text = if (pinBlad) {
                    "Błędny lub wygasły kod — sprawdź ekran PC albo zeskanuj QR"
                } else {
                    "Opcja 1: skanuj QR · Opcja 2: wpisz 8-znakowy kod z PC"
                },
                color = if (pinBlad) PinBlad else TekstDrugi,
                fontSize = 12.sp,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth()
            )

            if (!pokazEmail) {
                TextButton(
                    onClick = {
                        email = ""
                        pokazEmail = true
                    },
                    enabled = !ladowanie
                ) {
                    Icon(Icons.Rounded.Email, contentDescription = null, tint = AkcentNeon)
                    Text(
                        text = "Wyślij link na e-mail",
                        modifier = Modifier.padding(start = 8.dp),
                        color = AkcentNeon,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            } else {
                OutlinedTextField(
                    value = email,
                    onValueChange = { raw ->
                        email = if (
                            raw.contains("://") ||
                            raw.contains("sklepunilever-app", ignoreCase = true)
                        ) {
                            ""
                        } else {
                            raw.trim()
                        }
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .focusRequester(focusEmail),
                    singleLine = true,
                    label = { Text("Adres e-mail") },
                    placeholder = { Text("jan@firma.pl") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = if (emailOk) Sukces else AkcentNeon,
                        unfocusedBorderColor = if (emailOk) Sukces else TekstDrugi,
                        focusedLabelColor = if (emailOk) Sukces else AkcentNeon,
                        cursorColor = AkcentNeon,
                        focusedTextColor = TekstGlowny,
                        unfocusedTextColor = TekstGlowny
                    )
                )
                Button(
                    onClick = {
                        zakres.launch {
                            ladowanie = true
                            bladQr = null
                            runCatching {
                                require(emailOk) { "Podaj poprawny e-mail" }
                                val sessionId = SerwisLogowaniaPc.utworzSesjeZTelefonu(kontekst)
                                SerwisLogowaniaPc.otworzMailto(kontekst, email.trim(), sessionId)
                                ladowanie = false
                                return@launch
                            }.onFailure {
                                bladQr = it.message ?: "Nie udało się wysłać"
                            }
                            ladowanie = false
                        }
                    },
                    enabled = !ladowanie && emailOk,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (emailOk) Sukces else TekstDrugi,
                        disabledContainerColor = TekstDrugi.copy(alpha = 0.35f)
                    )
                ) {
                    Text(
                        text = "Wyślij link na e-mail",
                        color = TekstNaAkcencie,
                        fontWeight = FontWeight.Bold
                    )
                }
            }

            bladQr?.let { bladTekst ->
                Text(text = bladTekst, color = PinBlad, fontSize = 13.sp)
            }
            Spacer(Modifier.height(4.dp))
        }
    }
}

/** Dla walidacji w testach / preview. */
internal fun czyEmailWygladaOk(email: String): Boolean =
    email.isNotBlank() && Patterns.EMAIL_ADDRESS.matcher(email.trim()).matches()
