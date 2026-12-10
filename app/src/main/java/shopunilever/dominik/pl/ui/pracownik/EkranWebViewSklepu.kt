package shopunilever.dominik.pl.ui.pracownik

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.ViewGroup
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.DarkMode
import androidx.compose.material.icons.rounded.LightMode
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import shopunilever.dominik.pl.ui.theme.NiebieskiGleboki
import shopunilever.dominik.pl.ui.theme.NiebieskiJasny
import shopunilever.dominik.pl.ui.theme.NiebieskiMiet
import shopunilever.dominik.pl.ui.theme.Blad as KolorBlad
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import shopunilever.dominik.pl.BuildConfig
import shopunilever.dominik.pl.dane.PozycjaKoszyka
import shopunilever.dominik.pl.dane.PreferencjeKonta
import shopunilever.dominik.pl.dane.PreferencjeKoszykow
import shopunilever.dominik.pl.dane.PreferencjeMotywuSklepu
import shopunilever.dominik.pl.dane.PreferencjeOdbiorcy
import shopunilever.dominik.pl.dane.PreferencjeParowania
import shopunilever.dominik.pl.dane.SesjaLogowaniaPc
import shopunilever.dominik.pl.tlo.SerwisTlaNadajnika
import shopunilever.dominik.pl.firebase.SerwisLogowaniaPc
import shopunilever.dominik.pl.firebase.SerwisParowania
import android.webkit.CookieManager
import shopunilever.dominik.pl.sklep.BusSms
import shopunilever.dominik.pl.sklep.NasluchSms
import shopunilever.dominik.pl.sklep.SmsZgodaKoordynator
import shopunilever.dominik.pl.sklep.SkryptyKoszyka
import shopunilever.dominik.pl.sklep.SkryptySklepu
import shopunilever.dominik.pl.sklep.StaleSklepu
import shopunilever.dominik.pl.ui.theme.AkcentNeon
import shopunilever.dominik.pl.ui.theme.Ostrzezenie
import shopunilever.dominik.pl.ui.theme.TekstDrugi
import shopunilever.dominik.pl.ui.theme.TekstGlowny
import shopunilever.dominik.pl.ui.theme.TloAmoled
import shopunilever.dominik.pl.ui.theme.TloWarstwa
import java.util.ArrayDeque
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference

/** Kolor tła Magento (--su-bg) — WebView + FOUC przed CIEMNY_MOTYW. */
private val KOLOR_TLA_SKLEPU = android.graphics.Color.rgb(11, 16, 24)
private val KOLOR_TLA_SKLEPU_COMPOSE = Color(0xFF0B1018)

private val ORIGINY_SKLEPU_CIEMNE = setOf(
    "https://sklepfirmowyunilever.pl",
    "https://www.sklepfirmowyunilever.pl"
)

/** Cookie + localStorage flaga — Document Start czyta ją zanim Magento namaluje body. */
private fun zsynchronizujCookieMotywu(ciemny: Boolean) {
    val cm = CookieManager.getInstance()
    val v = if (ciemny) "1" else "0"
    val maxAge = if (ciemny) 31536000 else 0
    listOf(
        "https://sklepfirmowyunilever.pl/",
        "https://www.sklepfirmowyunilever.pl/"
    ).forEach { origin ->
        cm.setCookie(origin, "su_ciemny=$v; Path=/; Max-Age=$maxAge; Secure")
    }
    cm.flush()
}

/**
 * Tło WebView + Document Start anti-FOUC.
 * Skrypt Document Start sam sprawdza su_ciemny — przy jasnym motywie nic nie maluje.
 */
private fun WebView.przygotujTloMotywuSklepu(ciemny: Boolean) {
    setBackgroundColor(
        if (ciemny) KOLOR_TLA_SKLEPU else android.graphics.Color.WHITE
    )
    zsynchronizujCookieMotywu(ciemny)
    if (WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
        WebViewCompat.addDocumentStartJavaScript(
            this,
            SkryptySklepu.CIEMNY_MOTYW_WCZESNY,
            ORIGINY_SKLEPU_CIEMNE
        )
    }
}

/** Fallback FOUC: onPageStarted + krótkie retry zanim dojdzie pełny CIEMNY_MOTYW. */
private fun WebView.wstrzyknijWczesnyCiemnyMotyw(url: String?, wlaczone: Boolean) {
    if (!wlaczone || !czyDomenaCiemnegoMotywu(url)) return
    evaluateJavascript(SkryptySklepu.CIEMNY_MOTYW_WCZESNY, null)
    listOf(16L, 48L, 120L).forEach { ms ->
        postDelayed({
            val aktualny = this.url ?: url
            if (czyDomenaCiemnegoMotywu(aktualny)) {
                evaluateJavascript(SkryptySklepu.CIEMNY_MOTYW_WCZESNY, null)
            }
        }, ms)
    }
}

private enum class EtapLogowania {
    LADOWANIE,
    EMAIL,
    SMS,
    HASLO,
    GOTOWE,
    BLAD
}

private fun postepEtapuPc(etap: EtapLogowania): Float = when (etap) {
    EtapLogowania.LADOWANIE -> 0.18f
    EtapLogowania.EMAIL -> 0.36f
    EtapLogowania.SMS -> 0.54f
    EtapLogowania.HASLO -> 0.72f
    EtapLogowania.GOTOWE -> 0.94f
    EtapLogowania.BLAD -> 0.2f
}

@Composable
private fun PasekPostępuLogowaniaPc(
    postep: Float,
    modifier: Modifier = Modifier
) {
    val anim by animateFloatAsState(
        targetValue = postep.coerceIn(0.06f, 1f),
        animationSpec = tween(durationMillis = 550),
        label = "pcLoginProgress"
    )
    val sheen = rememberInfiniteTransition(label = "pcLoginSheen")
    val sheenX by sheen.animateFloat(
        initialValue = -0.4f,
        targetValue = 1.6f,
        animationSpec = infiniteRepeatable(
            animation = tween(1600, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "pcLoginSheenX"
    )
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(8.dp)
            .clip(RoundedCornerShape(999.dp))
            .background(NiebieskiMiet.copy(alpha = 0.14f))
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth(anim)
                .height(8.dp)
                .clip(RoundedCornerShape(999.dp))
                .background(
                    Brush.horizontalGradient(
                        listOf(NiebieskiGleboki, AkcentNeon, NiebieskiJasny, NiebieskiMiet)
                    )
                )
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .offset(x = (sheenX * 220).dp)
                    .width(56.dp)
                    .background(
                        Brush.horizontalGradient(
                            listOf(
                                Color.Transparent,
                                Color.White.copy(alpha = 0.28f),
                                Color.Transparent
                            )
                        )
                    )
            )
        }
    }
}

/** Tag Logcat — filtr: `SklepLogin` */
private const val TAG_LOGIN = "SklepLogin"

private const val MAX_JS_BRIDGE_CHARS = 131072
private const val MAX_JS_CART_ITEMS = 200
private const val MAX_JS_CART_NAME = 300
private const val MAX_JS_CART_URL = 4096
private const val MAX_JS_CART_SKU = 160
private const val MAX_JS_CART_PRICE = 80
private const val MAX_JS_LOG_MESSAGE = 512

/**
 * Ciemny motyw wyłącznie na domenie Magento.
 *
 * Nie stosować do PayU ani zewnętrznych banków.
 */
private fun czyDomenaCiemnegoMotywu(
    url: String?
): Boolean {
    if (url.isNullOrBlank()) return false

    return runCatching {
        val uri = Uri.parse(url)

        val host = uri.host?.lowercase()

        uri.scheme.equals("https", ignoreCase = true) &&
            (
                host == "sklepfirmowyunilever.pl" ||
                host == "www.sklepfirmowyunilever.pl"
            )
    }.getOrDefault(false)
}

/**
 * SEC-18: walidacja adresów używanych przez automatyzację koszyka.
 * Nie stosować do przekierowań PayU i banków.
 */
private fun czyBezpiecznyUrlProduktu(adres: String): Boolean {
    if (adres.isBlank() || adres.length > 4096) return false
    if (adres != adres.trim()) return false
    if (adres.any { it.isWhitespace() || it.isISOControl() }) return false

    return try {
        val uri = Uri.parse(adres)
        val wzorzec = Uri.parse(StaleSklepu.URL_SKLEPU)

        uri.isHierarchical &&
            uri.scheme.equals("https", ignoreCase = true) &&
            uri.host.equals(wzorzec.host, ignoreCase = true) &&
            uri.port == -1 &&
            uri.encodedAuthority?.contains('@') != true &&
            uri.encodedPath.orEmpty().startsWith("/") &&
            uri.encodedPath.orEmpty().isNotEmpty()
    } catch (_: Exception) {
        false
    }
}

private fun czyPoprawnaWiadomoscJs(dane: String): Boolean {
    if (dane.isBlank() || dane.length > MAX_JS_BRIDGE_CHARS) {
        return false
    }

    return try {
        val obj = JSONObject(dane)

        val typ = obj.opt("type") as? String
            ?: return false

        fun tekst(
            pole: String,
            limit: Int,
            wymagany: Boolean = false
        ): Boolean {
            if (!obj.has(pole)) {
                return !wymagany
            }

            val wartosc = obj.opt(pole)

            if (wartosc !is String) {
                return false
            }

            return wartosc.length <= limit &&
                (!wymagany || wartosc.isNotBlank())
        }

        when (typ) {
            "LOG" -> {
                tekst("msg", MAX_JS_LOG_MESSAGE)
            }

            "DIAG" -> {
                tekst("blad", 128)
            }

            "EMAIL_WYNIK" -> {
                tekst("wynik", 80, true) &&
                    obj.optString("wynik") in setOf(
                        "EMAIL_SENT"
                    )
            }

            "WYKRYJ" -> {
                tekst("wynik", 80, true) &&
                    obj.optString("wynik") in setOf(
                        "COOKIE_BANNER",
                        "ACCESS_METHOD_CHOICE",
                        "EMAIL_FIELD",
                        "SMS_TOKEN_FIELD",
                        "PASSWORD_FIELD",
                        "ALREADY_LOGGED_IN",
                        "NO_RECOGNIZED_ELEMENTS"
                    )
            }

            "SESJA" -> {
                tekst("wynik", 80, true) &&
                    obj.optString("wynik") in setOf(
                        "LOGGED_IN",
                        "NOT_FOUND",
                        "NEEDS_LOGIN",
                        "UNKNOWN"
                    )
            }

            "KROK" -> {
                tekst("krok", 80, true) &&
                    obj.optString("krok") in setOf(
                        "ciasteczka",
                        "wybor",
                        "email",
                        "sms",
                        "haslo"
                    ) &&
                    obj.opt("sukces") is Boolean &&
                    tekst("info", 256)
            }

            "KOSZYK_DODANO" -> {
                obj.opt("sukces") is Boolean &&
                    tekst("info", 256) &&
                    (!obj.has("licznik") || obj.opt("licznik") is Number)
            }

            "KOSZYK_ODSWIEZONY" -> {
                (!obj.has("licznik") || obj.opt("licznik") is Number)
            }

            "KOSZYK_EXPORT" -> {
                val pozycje = obj.optJSONArray("pozycje")
                    ?: return false

                if (pozycje.length() > MAX_JS_CART_ITEMS) {
                    return false
                }

                for (i in 0 until pozycje.length()) {
                    val produkt = pozycje.optJSONObject(i)
                        ?: return false

                    fun poleProduktu(
                        nazwa: String,
                        limit: Int
                    ): Boolean {
                        if (!produkt.has(nazwa)) {
                            return true
                        }

                        val wartosc = produkt.opt(nazwa)

                        return wartosc is String &&
                            wartosc.length <= limit
                    }

                    if (
                        !poleProduktu("nazwa", MAX_JS_CART_NAME) ||
                        !poleProduktu("sku", MAX_JS_CART_SKU) ||
                        !poleProduktu("url", MAX_JS_CART_URL) ||
                        !poleProduktu("cena", MAX_JS_CART_PRICE)
                    ) {
                        return false
                    }

                    if (produkt.has("ilosc")) {
                        val ilosc = produkt.opt("ilosc")

                        if (
                            ilosc !is Number ||
                            ilosc.toDouble() < 1.0 ||
                            ilosc.toDouble() > 10000.0 ||
                            ilosc.toDouble() % 1.0 != 0.0
                        ) {
                            return false
                        }
                    }
                }

                true
            }

            else -> false
        }
    } catch (_: Exception) {
        false
    }
}

/**
 * Maszyna stanów auto-logowania.
 * Decyzje po DOM (WYKRYJ), nie po samym URL — jak w Harmonogramie.
 *
 * trybReczny = false → auto (klik SMS / email / kod / hasło + GDPR).
 * trybReczny = true → tylko WYKRYJ + DIAG do Logcat (bez wypełniania).
 */
private class StanLogowaniaSklepu(
    val kontekstAplikacji: android.content.Context,
    val email: String,
    val haslo: String
) {
    private val zakresTla = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val handlerUi = Handler(Looper.getMainLooper())
    private val opoznione = CopyOnWriteArrayList<Runnable>()
    private val aktualnyUrlRef = AtomicReference(StaleSklepu.URL_LOGOWANIA)
    var webView: WebView? = null
    val emailWyslany = AtomicBoolean(false)
    val emailWstrzykniety = AtomicBoolean(false)
    val hasloWstrzykniete = AtomicBoolean(false)
    val smsWstrzykniety = AtomicBoolean(false)
    /** Byliśmy już na SMS/haśle — powrót na email = ponów wypełnienie. */
    val bylNaSmsLubHasle = AtomicBoolean(false)
    val zalogowany = AtomicBoolean(false)
    /** Ile razy UNKNOWN na katalogu — po 2. uznaj sesję (logout bywa w DOM ukryty). */
    private val probySesjiUnknown = AtomicInteger(0)
    val smsOdKiedyMs = AtomicLong(0L)
    /** Cooldown po nieudanym / wczesnym Zaloguj — nie wstrzykuj hasła zanim captcha zdąży wrócić. */
    private val hasloPonowOdMs = AtomicLong(0L)
    val oczekujeEksportuKoszyka = AtomicBoolean(false)
    private val kolejkaDodawania = ArrayDeque<PozycjaKoszyka>()
    private val dodawanieTrwa = AtomicBoolean(false)
    private val oczekujeDodaniaDoKoszyka = AtomicBoolean(false)
    private val ciasteczkaWstrzykniete = AtomicBoolean(false)
    private val retryCookies = CopyOnWriteArrayList<Runnable>()

    private fun anulujRetryCookies() {
        val kopia = retryCookies.toList()
        retryCookies.clear()
        kopia.forEach { r ->
            webView?.removeCallbacks(r)
            handlerUi.removeCallbacks(r)
        }
    }

    private fun uruchomCookiesPoZalogowaniu() {
        anulujRetryCookies()
        val opoznienia = longArrayOf(0L, 900L, 2200L, 4500L)
        opoznienia.forEach { opoznienie ->
            val r = object : Runnable {
                override fun run() {
                    retryCookies.remove(this)
                    val wv = webView ?: return
                    if (!zalogowany.get()) return
                    if (!StaleSklepu.czyUrlSklepu(wv.url)) return
                    wstrzyknij(SkryptySklepu.MOSTEK)
                    wstrzyknij(SkryptySklepu.CIASTECZKA)
                }
            }
            retryCookies.add(r)
            val wv = webView
            if (wv != null) wv.postDelayed(r, opoznienie) else handlerUi.postDelayed(r, opoznienie)
        }
    }

    /** false = auto-login (klik/wypełnianie); true = tylko DIAG do Logcat. */
    val trybReczny = false
    private val diagWlaczone: Boolean
        get() = trybReczny || BuildConfig.DEBUG

    var etap by mutableStateOf(EtapLogowania.LADOWANIE)
    var status by mutableStateOf("Ładowanie sklepu…")
    var blad by mutableStateOf<String?>(null)
    var oczekujeSms by mutableStateOf(false)
    var kodSms by mutableStateOf("")
    var ukryjNakladke by mutableStateOf(false)
    /** Logowanie PC w tle — po opublikowaniu payloadu wracamy na Home. */
    var pcSesjaOpublikowana by mutableStateOf(false)
    /** Magento WebView: false = jasny (domyślnie), true = ciemny — zapamiętane. */
    var ciemnyMotyw by mutableStateOf(PreferencjeMotywuSklepu.czyCiemny(kontekstAplikacji))
    var aktualnyUrl by mutableStateOf(StaleSklepu.URL_LOGOWANIA)
        private set

    /**
     * Po wejściu w PayU/bramkę — true, dopóki nie wrócimy na domenę sklepu.
     * Dzięki temu kolejne przekierowania banków (BLIK/przelew) nie wracają na główną.
     */
    var sesjaPlatnosci by mutableStateOf(false)
        private set

    fun ustawUrl(url: String?) {
        val u = url ?: return
        aktualnyUrlRef.set(u)
        aktualizujSesjePlatnosci(u)
        // Snapshot Compose tylko gdy UI faktycznie potrzebuje (tytuł nie zależy od URL)
        if (aktualnyUrl != u) aktualnyUrl = u
    }

    private fun aktualizujSesjePlatnosci(url: String) {
        when {
            StaleSklepu.czyUrlBramkiPlatnosci(url) -> sesjaPlatnosci = true
            StaleSklepu.czyUrlSklepu(url) -> sesjaPlatnosci = false
        }
    }

    fun toast(tekst: String) {
        handlerUi.post {
            Toast.makeText(kontekstAplikacji, tekst, Toast.LENGTH_SHORT).show()
        }
    }

    fun wstrzyknij(skrypt: String) {
        webView?.evaluateJavascript(skrypt, null)
    }

    /** Odroczone zadanie z możliwością anulowania (nawigacja / dispose). */
    fun opoznij(ms: Long, blok: () -> Unit) {
        val r = object : Runnable {
            override fun run() {
                opoznione.remove(this)
                if (zalogowany.get() && etap == EtapLogowania.GOTOWE) return
                blok()
            }
        }
        opoznione.add(r)
        val wv = webView
        if (wv != null) wv.postDelayed(r, ms) else handlerUi.postDelayed(r, ms)
    }

    fun anulujOpoznione() {
        val kopia = opoznione.toList()
        opoznione.clear()
        kopia.forEach { r ->
            webView?.removeCallbacks(r)
            handlerUi.removeCallbacks(r)
        }
    }

    fun zwolnij() {
        anulujOpoznione()
        anulujRetryCookies()
        zakresTla.cancel()
        val wv = webView
        webView = null
        wv?.apply {
            stopLoading()
            loadUrl("about:blank")
            removeAllViews()
            destroy()
        }
    }

    fun odswiez() {
        hasloPonowOdMs.set(0L)
        webView?.reload()
    }

    /** Przełącz jasny ↔ ciemny Magento; zapamiętaj; bez białego flasha przy ciemnym. */
    fun przelaczMotyw() {
        val nowy = !ciemnyMotyw
        ciemnyMotyw = nowy
        PreferencjeMotywuSklepu.ustawCiemny(kontekstAplikacji, nowy)
        zsynchronizujCookieMotywu(nowy)
        val wv = webView
        wv?.setBackgroundColor(
            if (nowy) KOLOR_TLA_SKLEPU else android.graphics.Color.WHITE
        )
        if (!StaleSklepu.czyUrlSklepu(wv?.url ?: aktualnyUrl)) return
        if (nowy) {
            wstrzyknij(SkryptySklepu.skryptUstawFlageCiemnego(true))
            wstrzyknij(SkryptySklepu.CIEMNY_MOTYW)
            wstrzyknij(SkryptySklepu.UKRYJ_BANERY_PROMO)
        } else {
            wstrzyknij(SkryptySklepu.JASNY_MOTYW)
            hasloPonowOdMs.set(0L)
            wv?.reload()
        }
    }

    /** Wstecz w obrębie sklepu / bramki płatności — nigdy nie zamyka ekranu. */
    fun obsluzWstecz() {
        val wv = webView ?: return
        if (wv.canGoBack()) {
            wv.goBack()
            wv.postDelayed({
                val url = wv.url
                if (StaleSklepu.czyPodejrzany404(url)) {
                    wv.loadUrl(StaleSklepu.URL_GLOWNA)
                    return@postDelayed
                }
                // Nie wyrzucaj z PayU/banku z powrotem na główną sklepu
                if (!StaleSklepu.czyDozwolonaNawigacja(url, sesjaPlatnosci)) {
                    wv.loadUrl(StaleSklepu.URL_GLOWNA)
                }
            }, 350)
            return
        }
        if (sesjaPlatnosci) {
            // Koniec historii bramki — wróć do koszyka, nie zamykaj sklepu
            sesjaPlatnosci = false
            wv.loadUrl(SkryptyKoszyka.URL_KOSZYKA)
            return
        }
        if (!StaleSklepu.czyGlownaSklepu(aktualnyUrl)) {
            wv.loadUrl(StaleSklepu.URL_GLOWNA)
        }
    }

    @Volatile
    private var nazwaKoszykaDoZapisu: String = ""

    private val pominięteProdukty = mutableListOf<String>()
    private var aktualnyProduktUrl: String = ""

    @Volatile
    private var aktualnaIloscDoDodania: Int = 1
    /** Żeby nie wstrzykiwać skryptu dodawania przy każdym iframe/onPageFinished. */
    private val skryptDodawaniaWstrzykniety = AtomicBoolean(false)
    private var awariaDodawania: Runnable? = null

    fun zapiszAktualnyKoszyk(nazwa: String) {
        nazwaKoszykaDoZapisu = nazwa.trim().ifBlank {
            "Koszyk ${PreferencjeKoszykow.lista(kontekstAplikacji).size + 1}"
        }
        oczekujeEksportuKoszyka.set(true)
        toast("Zbieram produkty z koszyka…")
        wstrzyknij(SkryptySklepu.MOSTEK)
        wstrzyknij(SkryptyKoszyka.EKSPORT)
        // Pusty eksport z mini-carta bywa fałszywy (sekcja cart jeszcze się
        // nie wyrenderowała) — fallback: strona koszyka + drugi eksport.
        webView?.postDelayed({
            if (!oczekujeEksportuKoszyka.get()) return@postDelayed
            webView?.loadUrl(SkryptyKoszyka.URL_KOSZYKA)
            webView?.postDelayed({
                if (oczekujeEksportuKoszyka.get()) {
                    wstrzyknij(SkryptySklepu.MOSTEK)
                    wstrzyknij(SkryptyKoszyka.EKSPORT)
                }
            }, 1200)
        }, 6000)
    }

    fun otworzKoszykSklepu() {
        val wv = webView ?: return
        // Najpierw wymuś świeżą sekcję cart (inaczej minicart ma stary licznik),
        // potem pokaż stronę koszyka — bez tego "nie odświeża po dodaniu".
        wstrzyknij(SkryptySklepu.MOSTEK)
        wstrzyknij(SkryptyKoszyka.ODŚWIEŻ_SEKCJĘ_KOSZYKA)
        wv.postDelayed({ wv.loadUrl(SkryptyKoszyka.URL_KOSZYKA) }, 700L)
    }

    /** Po ręcznym dodaniu (przycisk Magento) — pokaż świeże pozycje. */
    fun odswiezWidokKoszyka() {
        wstrzyknij(SkryptySklepu.MOSTEK)
        wstrzyknij(SkryptyKoszyka.ODŚWIEŻ_SEKCJĘ_KOSZYKA)
    }

    fun dodajZapisaneDoKoszyka(pozycjeBazowe: List<PozycjaKoszyka>) {
        if (dodawanieTrwa.get()) {
            toast("Dodawanie już trwa…")
            return
        }
        // Agreguj po URL (dawniej distinct() gubił ilosc > 1 i duplikaty pozycji).
        val byUrl = LinkedHashMap<String, PozycjaKoszyka>()
        for (p in pozycjeBazowe) {
            val url = p.url.trim()
            if (!czyBezpiecznyUrlProduktu(url)) continue
            val istniejaca = byUrl[url]
            byUrl[url] = if (istniejaca == null) {
                p.copy(ilosc = p.ilosc.coerceIn(1, 10000))
            } else {
                istniejaca.copy(ilosc = (istniejaca.ilosc + p.ilosc.coerceIn(1, 10000)).coerceAtMost(10000))
            }
        }
        val pozycje = byUrl.values.toList()
        if (pozycje.isEmpty()) {
            toast("Brak linków produktów — nie da się dodać automatycznie")
            return
        }
        kolejkaDodawania.clear()
        kolejkaDodawania.addAll(pozycje)
        pominięteProdukty.clear()
        dodawanieTrwa.set(true)
        toast("Dodaję ${pozycje.size} produkt(ów) do koszyka…")
        nastepnyProduktZKolejki()
    }

    private fun anulujAwariaDodawania() {
        awariaDodawania?.let { r ->
            webView?.removeCallbacks(r)
            handlerUi.removeCallbacks(r)
        }
        awariaDodawania = null
    }

    private fun nastepnyProduktZKolejki() {
        val wv = webView ?: return
        if (!dodawanieTrwa.get()) return
        anulujAwariaDodawania()
        skryptDodawaniaWstrzykniety.set(false)
        val pozycja = kolejkaDodawania.pollFirst()
        if (pozycja == null) {
            dodawanieTrwa.set(false)
            oczekujeDodaniaDoKoszyka.set(false)
            val pominięte = pominięteProdukty.toList()
            if (pominięte.isNotEmpty()) {
                toast(
                    "Gotowe. Pominięto ${pominięte.size} niedostępnych: " +
                        pominięte.take(2).joinToString(", ") +
                        if (pominięte.size > 2) "…" else ""
                )
            } else {
                toast("Gotowe — odświeżam koszyk")
            }
            // Odśwież sekcję cart i pokaż stronę koszyka (nie stary snapshot).
            otworzKoszykSklepu()
            return
        }
        val url = pozycja.url.trim()
        if (!czyBezpiecznyUrlProduktu(url)) {
            pominięteProdukty.add("Nieprawidłowy adres produktu")
            nastepnyProduktZKolejki()
            return
        }
        aktualnyProduktUrl = url
        oczekujeDodaniaDoKoszyka.set(true)
        // Klik dopiero po onPageFinished + retry w JS (nie na ślepo po 1,4 s)
        wv.loadUrl(url)
        val bezpiecznaIlosc = pozycja.ilosc.coerceIn(1, 10000)
        aktualnaIloscDoDodania = bezpiecznaIlosc
        val awaria = Runnable {
            if (oczekujeDodaniaDoKoszyka.compareAndSet(true, false)) {
                Log.w(TAG_LOGIN, "Timeout dodawania produktu do koszyka")
                pominięteProdukty.add("timeout")
                nastepnyProduktZKolejki()
            }
        }
        awariaDodawania = awaria
        // JS: do 18 s na klik + do 10 s na potwierdzenie Magento.
        wv.postDelayed(awaria, 30_000L)
    }

    /** Wywołane z onPageFinished — strona produktu musi się załadować zanim klikniemy. */
    private fun sprobujDodacPoZaladowaniuStrony(url: String?) {
        if (!dodawanieTrwa.get() || !oczekujeDodaniaDoKoszyka.get()) return
        val u = url.orEmpty()
        if (u.isBlank()) return
        // Jeszcze przekierowanie / koszyk / konto — czekaj na właściwą kartę produktu
        val lower = u.lowercase()
        if (lower.contains("/checkout/cart") ||
            lower.contains("/customer/") ||
            lower.contains("/access")
        ) {
            return
        }
        if (!skryptDodawaniaWstrzykniety.compareAndSet(false, true)) return
        Log.i(TAG_LOGIN, "Wstrzykuję skrypt dodawania produktu")
        wstrzyknij(SkryptySklepu.MOSTEK)
        // Reset flagi z poprzedniego produktu (ten sam WebView / window)
        wstrzyknij("window.__sklepikDodajeTeraz = false; true;")
        val ilosc = aktualnaIloscDoDodania.coerceIn(1, 10000)
        val skrypt = if (ilosc > 1) {
            SkryptyKoszyka.skryptKliknijDodajZIloscia(ilosc)
        } else {
            SkryptyKoszyka.KLIKNIJ_DODAJ_DO_KOSZYKA
        }
        // Krótka pauza: Magento dokłada widgety tuż po onPageFinished
        webView?.postDelayed({
            if (!dodawanieTrwa.get() || !oczekujeDodaniaDoKoszyka.get()) return@postDelayed
            wstrzyknij(skrypt)
        }, 600L)
    }

    fun poDodaniuDoKoszyka() {
        if (!oczekujeDodaniaDoKoszyka.compareAndSet(true, false)) return
        anulujAwariaDodawania()
        skryptDodawaniaWstrzykniety.set(false)
        // Daj czas na AJAX Magento + wymuś świeży licznik koszyka.
        odswiezWidokKoszyka()
        webView?.postDelayed({ nastepnyProduktZKolejki() }, 2600L)
    }

    /** Przejście na stronę koszyka Magento = potwierdzenie dodania (fallback). */
    fun poWejsciuNaStroneKoszyka(url: String?) {
        if (!dodawanieTrwa.get() || !oczekujeDodaniaDoKoszyka.get()) return
        val u = url?.lowercase().orEmpty()
        if (u.contains("/checkout/cart")) {
            poDodaniuDoKoszyka()
        }
    }

    private fun synchroPcMirror() {
        val sid = SesjaLogowaniaPc.aktywnaSessionId ?: return
        val etapNazwa = etap.name
        val statusTekst = status
        val sms = oczekujeSms
        val ctx = kontekstAplikacji
        zakresTla.launch {
            runCatching {
                SerwisLogowaniaPc.aktualizujMirror(ctx, sid, etapNazwa, statusTekst, sms)
            }
        }
    }

    private fun publikujCookiesPcJesliTrzeba() {
        val sid = SesjaLogowaniaPc.aktywnaSessionId ?: return
        val klucz = SesjaLogowaniaPc.kluczAes
        if (klucz == null) {
            status = "Zeskanuj QR z ekranu PC (brak klucza #k)…"
            synchroPcMirror()
            return
        }
        val cookies = CookieManager.getInstance()
            .getCookie(StaleSklepu.URL_GLOWNA)
            .orEmpty()
        if (cookies.isBlank()) {
            synchroPcMirror()
            return
        }
        val ctx = kontekstAplikacji
        zakresTla.launch {
            runCatching {
                SerwisLogowaniaPc.opublikujCookies(ctx, sid, cookies, klucz)
            }.onSuccess {
                Log.i(TAG_LOGIN, "PC cookies AES opublikowane")
                SesjaLogowaniaPc.wyczyść()
                Handler(Looper.getMainLooper()).post {
                    pcSesjaOpublikowana = true
                    status = "Wysłano na PC — wracam…"
                }
            }.onFailure {
                Log.w(TAG_LOGIN, "PC publish: ${it.javaClass.simpleName}")
            }
        }
    }

    fun poZalogowaniu() {
        if (!zalogowany.compareAndSet(false, true)) return
        anulujOpoznione()
        oczekujeSms = false
        probySesjiUnknown.set(0)
        etap = EtapLogowania.GOTOWE
        status = "Zalogowano"
        ukryjNakladke = true
        publikujCookiesPcJesliTrzeba()
        // Nie pchamy na /market (404). Zostaw aktualną stronę albo wejdź na root sklepu.
        val teraz = aktualnyUrl.lowercase()
        if (StaleSklepu.czyPodejrzany404(teraz) ||
            StaleSklepu.czyBramkaAccess(teraz) ||
            StaleSklepu.czyStronaHasla(teraz)
        ) {
            wstrzyknij(SkryptySklepu.skryptPrzekieruj(StaleSklepu.URL_GLOWNA))
        } else {
            uruchomCookiesPoZalogowaniu()
        }
        // Po świeżej sesji Magento — odśwież snapshot NOWOŚCI (bez SMS w Workera).
        runCatching {
            shopunilever.dominik.pl.nowosci.NowosciHarmonogram.zaplanujJesliMozna(
                kontekstAplikacji
            )
            shopunilever.dominik.pl.nowosci.NowosciHarmonogram.odswiezTeraz(
                kontekstAplikacji
            )
        }
    }

    fun napraw404JesliTrzeba(url: String?) {
        if (!StaleSklepu.czyPodejrzany404(url)) return
        status = "Błędny adres sklepu — wracam na stronę główną…"
        webView?.loadUrl(StaleSklepu.URL_GLOWNA)
    }

    /** Po powrocie na /access-email (błąd SMS itd.) — odblokuj ponowne wpisanie. */
    fun przygotujPonowneWpisanieEmail() {
        emailWyslany.set(false)
        emailWstrzykniety.set(false)
        smsWstrzykniety.set(false)
        hasloWstrzykniete.set(false)
        bylNaSmsLubHasle.set(false)
        oczekujeSms = false
        smsOdKiedyMs.set(0L)
        // Flagi JS z poprzedniej próby (ten sam WebView)
        hasloPonowOdMs.set(0L)
        wstrzyknij(
            """
            window.__sklepikEmailWyslany = false;
            window.__sklepikEmailWTrakcie = false;
            window.__sklepikSmsWyslany = false;
            window.__sklepikSmsWTrakcie = false;
            window.isProcessingLogin = false;
            window.__sklepikHasloTs = 0;
            true;
            """.trimIndent()
        )
    }

    fun wstrzyknijEmail() {
        if (trybReczny) {
            Log.i(TAG_LOGIN, "POMINIĘTO wstrzyknijEmail (trybReczny)")
            return
        }
        if (emailWyslany.get() || !emailWstrzykniety.compareAndSet(false, true)) return
        etap = EtapLogowania.EMAIL
        status = "Wpisuję email służbowy…"
        oczekujeSms = false
        wstrzyknij(SkryptySklepu.skryptWypelnijEmail(email))
    }

    fun wstrzyknijHaslo() {
        if (trybReczny) {
            Log.i(TAG_LOGIN, "POMINIĘTO wstrzyknijHaslo (trybReczny)")
            return
        }
        val ponowOd = hasloPonowOdMs.get()
        if (ponowOd > 0L && System.currentTimeMillis() < ponowOd) {
            val zostalo = ponowOd - System.currentTimeMillis()
            Log.i(TAG_LOGIN, "POMINIĘTO wstrzyknijHaslo (cooldown ${zostalo}ms — czekam na captcha)")
            status = "Czekam aż załaduje się captcha…"
            opoznij(zostalo.coerceIn(400L, 4000L)) {
                if (!zalogowany.get() && !hasloWstrzykniete.get()) wstrzyknijHaslo()
            }
            return
        }
        if (!hasloWstrzykniete.compareAndSet(false, true)) return
        oczekujeSms = false
        emailWyslany.set(true)
        smsWstrzykniety.set(true)
        etap = EtapLogowania.HASLO
        status = "Wpisuję hasło — potem czekam na captcha…"
        wstrzyknij(SkryptySklepu.skryptWypelnijHaslo(haslo, email))
    }

    /** Po SMS Magento → /customer/account/login?access-email=… */
    fun naStronieHaslaWymusz(url: String? = aktualnyUrl) {
        if (!StaleSklepu.czyStronaHasla(url) || zalogowany.get()) return
        emailWyslany.set(true)
        smsWstrzykniety.set(true)
        if (trybReczny) {
            Log.i(TAG_LOGIN, "POMINIĘTO naStronieHaslaWymusz (trybReczny)")
            return
        }
        if (haslo.isBlank()) {
            etap = EtapLogowania.BLAD
            blad = "Brak hasła w aplikacji"
            status = "Brak danych logowania"
            return
        }
        if (hasloWstrzykniete.get()) return
        status = "Strona hasła — wpisuję dane…"
        wstrzyknijHaslo()
    }

    fun zacznijOczekiwanieSms() {
        // Nie resetuj smsWstrzykniety — inaczej NasluchSms wstrzyknie kod drugi raz
        // zanim captcha zdąży się załadować.
        if (smsWstrzykniety.get()) {
            oczekujeSms = false
            etap = EtapLogowania.SMS
            return
        }
        if (smsOdKiedyMs.get() == 0L) {
            smsOdKiedyMs.set(System.currentTimeMillis())
        }
        // Celowo NIE czyścimy relay asynchronicznie: wcześniejsze launch{}
        // ścigało się ze świeżą publikacją i kasowało NOWY kod (to była jedna
        // z przyczyn niedochodzenia SMS do rodziny). Nowy kod sam nadpisze
        // relay, a odbiorca odrzuca stare wpisy po polu ts > jego kliknięcie.
        oczekujeSms = true
        etap = EtapLogowania.SMS
        status = when {
            NasluchSms.czyMaUprawnieniaOdbioru(kontekstAplikacji) ->
                "Odczytuję kod z SMS — wpisze się sam…"
            !BuildConfig.FEATURE_SMS_INBOX ->
                "Gdy przyjdzie SMS — potwierdź podgląd albo wpisz kod…"
            else ->
                "Tryb ograniczony — wpisz kod z SMS ręcznie…"
        }
    }

    fun naKodSms(kod: String, otrzymanoMs: Long = System.currentTimeMillis()) {
        if (kod.length < 4 || zalogowany.get()) return
        val od = smsOdKiedyMs.get()
        if (od > 0L && otrzymanoMs < od) {
            Log.i(TAG_LOGIN, "POMINIĘTO stary kod SMS")
            return
        }
        if (trybReczny) {
            Log.i(TAG_LOGIN, "POMINIĘTO naKodSms (trybReczny)")
            if (PreferencjeParowania.czyAktywne(kontekstAplikacji)) {
                zakresTla.launch {
                    runCatching {
                        SerwisParowania.publikujKodSms(kontekstAplikacji, kod, otrzymanoMs)
                    }
                }
            }
            return
        }
        if (!smsWstrzykniety.compareAndSet(false, true)) {
            Log.i(TAG_LOGIN, "POMINIĘTO naKodSms (już wstrzyknięty)")
            return
        }
        kodSms = kod
        oczekujeSms = false
        status = "Wpisuję kod SMS — czekam na captcha…"
        wstrzyknij(SkryptySklepu.skryptWypelnijSms(kod))
        if (PreferencjeParowania.czyAktywne(kontekstAplikacji)) {
            zakresTla.launch {
                runCatching {
                    SerwisParowania.publikujKodSms(kontekstAplikacji, kod, otrzymanoMs)
                }
            }
        }
    }

    /** Po załadowaniu: cookies + diagnostyka; auto-akcje tylko gdy !trybReczny. */
    fun poZaladowaniuStrony(url: String?) {
        Log.i(TAG_LOGIN, "onPageFinished trybReczny=$trybReczny")
        anulujOpoznione()
        ustawUrl(url)

        // PERF-02 / SEC: nie wstrzykuj skryptów Magento poza domeną sklepu (PayU/banki)
        if (!StaleSklepu.czyUrlSklepu(url)) {
            return
        }

        wstrzyknij(SkryptySklepu.MOSTEK)
        wstrzyknij(SkryptySklepu.RESPONSYWNOSC)
        // Po ręcznym "Dodaj do koszyka" Magento ma odświeżyć sekcję cart/minicart.
        wstrzyknij(SkryptyKoszyka.OBSERWATOR_DODAWANIA)

        // FEAT_SKLEP_DARK_V1 — tylko gdy użytkownik włączył ciemny (domyślnie jasny).
        // Retry poza opoznij() — to pomija zadania gdy zalogowany+GOTOWE,
        // a Magento (NineBits) i tak dokłada białe CSS menu po loadzie.
        if (ciemnyMotyw && czyDomenaCiemnegoMotywu(url)) {
            wstrzyknij(SkryptySklepu.skryptUstawFlageCiemnego(true))
            wstrzyknij(SkryptySklepu.CIEMNY_MOTYW)
            wstrzyknij(SkryptySklepu.UKRYJ_BANERY_PROMO)
            val wvMotyw = webView
            listOf(400L, 1200L, 2800L, 5200L, 9000L).forEach { ms ->
                wvMotyw?.postDelayed(
                    {
                        if (!ciemnyMotyw) return@postDelayed
                        wstrzyknij(SkryptySklepu.CIEMNY_MOTYW)
                        wstrzyknij(SkryptySklepu.UKRYJ_BANERY_PROMO)
                    },
                    ms
                )
            }
        }

        // Auto-dodawanie z zapisanych koszyków — zawsze po pełnym load, nie na timerze
        sprobujDodacPoZaladowaniuStrony(url)
        // Magento po dodaniu może przekierować na stronę koszyka = potwierdzenie.
        poWejsciuNaStroneKoszyka(url)

        if (zalogowany.get()) {
            ukryjNakladke = true
            etap = EtapLogowania.GOTOWE
            publikujCookiesPcJesliTrzeba()
            // Po zalogowaniu nie skanuj formularzy — nadal Meetanshi/Amasty
            uruchomCookiesPoZalogowaniu()
            return
        }

        if (ciasteczkaWstrzykniete.compareAndSet(false, true)) {
            wstrzyknij(SkryptySklepu.CIASTECZKA)
        }

        val u = url?.lowercase().orEmpty()
        val toBramka = StaleSklepu.czyBramkaAccess(u) || StaleSklepu.czyStronaHasla(u)
        status = when {
            trybReczny -> "Tryb ręczny — wpisuj sam (Logcat: SklepLogin)"
            toBramka -> "Sprawdzam bramkę logowania…"
            else -> "Sprawdzam, czy jesteś już zalogowany…"
        }

        var diagnostykaWykonana = false

        fun skanDiagnostyczny(zDiag: Boolean = diagWlaczone) {
            if (zalogowany.get()) return

            val wv = webView ?: return

            if (!StaleSklepu.czyUrlSklepu(wv.url)) {
                return
            }

            wstrzyknij(SkryptySklepu.SESJA)
            wstrzyknij(SkryptySklepu.WYKRYJ)

            if (zDiag && !diagnostykaWykonana) {
                diagnostykaWykonana = true
                wstrzyknij(SkryptySklepu.DIAG_STRONY)
            }
        }

        if (trybReczny) {
            opoznij(500L) { skanDiagnostyczny(true) }
            opoznij(2000L) { skanDiagnostyczny(true) }
            return
        }

        if (StaleSklepu.czyStronaKoduSms(u) || StaleSklepu.czyStronaHasla(u)) {
            bylNaSmsLubHasle.set(true)
        }

        // Po SMS celuj w hasło, ale daj reCAPTCHA czas na iframe/badge (nie 400ms)
        if (StaleSklepu.czyStronaHasla(u)) {
            status = "Strona hasła — czekam na formularz i captcha…"
            emailWyslany.set(true)
            smsWstrzykniety.set(true)
            // Reset flagi dopiero tu (po load), nie w onPageStarted — unika pętli przed captcha
            if (!zalogowany.get()) {
                hasloWstrzykniete.set(false)
            }
            opoznij(1800L) {
                if (!zalogowany.get() && !hasloWstrzykniete.get()) naStronieHaslaWymusz(aktualnyUrlRef.get())
            }
            opoznij(3500L) {
                if (!zalogowany.get() && !hasloWstrzykniete.get()) naStronieHaslaWymusz(aktualnyUrlRef.get())
            }
            return
        }

        // Po wpisaniu SMS: nie spamuj WYKRYJ — skrypt JS czeka na captcha i kliknie sam
        if (StaleSklepu.czyStronaKoduSms(u) && smsWstrzykniety.get()) {
            status = "Kod SMS wpisany — czekam aż captcha się załaduje…"
            return
        }

        // 1 skan + 1 retry (zamiast 3× pełnego DIAG)
        opoznij(450L) { skanDiagnostyczny() }
        opoznij(1600L) { skanDiagnostyczny() }
    }

    fun obsluzWiadomosc(json: String) {
        // Audyt SEC: mostek JS przetwarza wiadomości WYŁĄCZNIE, gdy bieżący URL
        // WebView jest domeną sklepu (nigdy PayU/banki/obce originy wstrzyknięte
        // przez skrypty trzecie). Strona płatności nie wymaga mostka.
        if (!StaleSklepu.czyUrlSklepu(aktualnyUrl)) return
        try {
            val obj = JSONObject(json)
            when (obj.optString("type")) {
                "KOSZYK_EXPORT" -> {
                    // Tylko gdy użytkownik kliknął „Zapisz” (flaga ustawiona)
                    if (!oczekujeEksportuKoszyka.get()) return
                    val arr = obj.optJSONArray("pozycje") ?: JSONArray()
                    val pusty = obj.optBoolean("czyPusty", arr.length() == 0)
                    val licznik = if (obj.has("licznik")) obj.optInt("licznik", -1) else -1
                    // Pusty eksport z mini-carta może być fałszywy (sekcja cart
                    // jeszcze się renderuje) — nie zatwierdzaj od razu; fallback
                    // w zapiszAktualnyKoszyk otworzy stronę koszyka i ponowi.
                    if (arr.length() == 0 && pusty) {
                        val naStronieKoszyka = aktualnyUrl.lowercase().contains("/checkout/cart")
                        val info = obj.optString("info")
                        if (!naStronieKoszyka && info != "PUSTY_KOSZYK") return
                        if (licznik > 0 && !naStronieKoszyka) return
                        oczekujeEksportuKoszyka.set(false)
                    } else {
                        if (!oczekujeEksportuKoszyka.getAndSet(false)) return
                    }
                    val pozycje = buildList {
                        for (i in 0 until arr.length()) {
                            val p = arr.optJSONObject(i) ?: continue
                            add(
                                PozycjaKoszyka(
                                    nazwa = p.optString("nazwa").ifBlank { "Produkt ${i + 1}" },
                                    sku = p.optString("sku"),
                                    ilosc = p.optInt("ilosc", 1).coerceAtLeast(1),
                                    url = p.optString("url"),
                                    cena = p.optString("cena")
                                )
                            )
                        }
                    }
                    if (pozycje.isEmpty()) {
                        toast("Koszyk pusty albo nie znaleziono produktów — otwórz koszyk i spróbuj ponownie")
                        return
                    }
                    val nazwa = nazwaKoszykaDoZapisu.ifBlank {
                        "Koszyk ${PreferencjeKoszykow.lista(kontekstAplikacji).size + 1}"
                    }
                    nazwaKoszykaDoZapisu = ""
                    val zapis = PreferencjeKoszykow.zapisz(
                        kontekstAplikacji,
                        nazwa = nazwa,
                        pozycje = pozycje
                    )
                    toast("Zapisano „${zapis.nazwa}” (${pozycje.size} poz.)")
                    return
                }

                "KOSZYK_DODANO" -> {
                    val sukces = obj.optBoolean("sukces", false)
                    val info = obj.optString("info")
                    if (!sukces && info in setOf(
                            "BRAK_PRODUKTU", "BRAK_PRZYCISKU", "STRONA_404",
                            "BRAK_POTWIERDZENIA", "SKIP_DUP"
                        )
                    ) {
                        val skrot = aktualnyProduktUrl
                            .substringAfterLast('/')
                            .substringBefore('?')
                            .ifBlank { "produkt" }
                        pominięteProdukty.add(skrot)
                    }
                    // Sukces tylko po potwierdzeniu Magento (tekst licznika/komunikat)
                    // albo po przejściu na stronę koszyka — patrz poWejsciuNaStroneKoszyka.
                    if (sukces) {
                        poDodaniuDoKoszyka()
                    } else if (info in setOf(
                            "BRAK_PRODUKTU", "BRAK_PRZYCISKU", "STRONA_404",
                            "BRAK_POTWIERDZENIA"
                        )
                    ) {
                        // Jawna porażka — przejdź dalej bez czekania na timeout 30 s.
                        if (oczekujeDodaniaDoKoszyka.compareAndSet(true, false)) {
                            anulujAwariaDodawania()
                            skryptDodawaniaWstrzykniety.set(false)
                            webView?.postDelayed({ nastepnyProduktZKolejki() }, 800L)
                        }
                    }
                    return
                }

                "KOSZYK_ODSWIEZONY" -> {
                    // Sekcja cart odświeżona — licznik jest aktualny; nic więcej nie trzeba.
                    return
                }

                "LOG" -> {
                    Log.d(TAG_LOGIN, "JS: zdarzenie diagnostyczne")
                }
            }
        } catch (_: Exception) {
            return
        }

        if (zalogowany.get()) return

        try {
            val obj = JSONObject(json)
            val typ = obj.optString("type")
            when (typ) {
                "DIAG" -> {
                    if (diagWlaczone) {
                        Log.i(TAG_LOGIN, "DIAG: odebrano diagnostykę DOM")
                    }
                    return
                }
                "EMAIL_WYNIK" -> {
                    Log.i(TAG_LOGIN, "EMAIL_WYNIK wynik=${obj.optString("wynik")} trybReczny=$trybReczny")
                    if (trybReczny) return
                    if (obj.optString("wynik") == "EMAIL_SENT" && emailWyslany.compareAndSet(false, true)) {
                        // Nie nadpisuj — rodzina ustawia od przy kliknięciu „Zaloguj”
                        if (smsOdKiedyMs.get() == 0L) {
                            smsOdKiedyMs.set(System.currentTimeMillis())
                        }
                        zacznijOczekiwanieSms()
                    }
                }

                "WYKRYJ" -> {
                    val wynik = obj.optString("wynik")
                    Log.i(
                        TAG_LOGIN,
                        "WYKRYJ=$wynik etap=$etap trybReczny=$trybReczny"
                    )
                    if (trybReczny) {
                        // Tylko obserwacja — cookies nadal zamykamy, reszty nie ruszamy
                        if (wynik == "COOKIE_BANNER") {
                            wstrzyknij(SkryptySklepu.CIASTECZKA)
                        }
                        return
                    }
                    when (wynik) {
                    "COOKIE_BANNER" -> {
                        status = "Akceptuję cookies…"
                        wstrzyknij(SkryptySklepu.CIASTECZKA)
                        webView?.postDelayed({
                            wstrzyknij(SkryptySklepu.CIASTECZKA)
                            wstrzyknij(SkryptySklepu.WYKRYJ)
                        }, 1500)
                    }
                    "ACCESS_METHOD_CHOICE" -> {
                        if (StaleSklepu.czyStronaHasla(aktualnyUrl)) {
                            naStronieHaslaWymusz()
                            return
                        }
                        // Po błędzie Magento wraca na /access — zresetuj flagi i znów „Kod SMS”
                        if (bylNaSmsLubHasle.get() || emailWyslany.get() || smsWstrzykniety.get()) {
                            Log.i(TAG_LOGIN, "ACCESS_METHOD_CHOICE po błędzie — restart od Kod SMS")
                            przygotujPonowneWpisanieEmail()
                        }
                        // /access: Autologowanie | Kod SMS | Karta → zawsze Kod SMS
                        status = "Wybieram logowanie kodem SMS…"
                        wstrzyknij(SkryptySklepu.WYBIERZ_KOD_SMS)
                        webView?.postDelayed({
                            if (!zalogowany.get() && !emailWyslany.get() &&
                                !smsWstrzykniety.get() && !hasloWstrzykniete.get()
                            ) {
                                val u = aktualnyUrl.lowercase()
                                if (!u.contains("access-email")) {
                                    webView?.loadUrl(StaleSklepu.URL_LOGOWANIA)
                                }
                            }
                        }, 2500)
                    }
                    "EMAIL_FIELD" -> {
                        if (email.isBlank() || haslo.isBlank()) {
                            etap = EtapLogowania.BLAD
                            blad = "Brak email/hasła — zapisz dane u pracownika w Ustawieniach"
                            status = "Brak danych logowania"
                            return
                        }
                        val wracamyPoSmsLubHasle = bylNaSmsLubHasle.get() ||
                            smsWstrzykniety.get() ||
                            hasloWstrzykniete.get()
                        when {
                            // Wróciliśmy na email PO stronie SMS/hasła — wpisz i kliknij od nowa
                            wracamyPoSmsLubHasle -> {
                                Log.i(TAG_LOGIN, "EMAIL_FIELD po SMS/hasle — restart email")
                                status = "Ponawiam wpisanie email…"
                                przygotujPonowneWpisanieEmail()
                                wstrzyknijEmail()
                            }
                            !emailWyslany.get() && !emailWstrzykniety.get() -> wstrzyknijEmail()
                            else -> {
                                // Pierwsze wypełnianie w toku / tuż po EMAIL_SENT — nie spamuj
                            }
                        }
                    }
                    "SMS_TOKEN_FIELD" -> {
                        // Nawet bez wcześniejszego EMAIL_SENT — jesteśmy na ekranie tokenu
                        emailWyslany.set(true)
                        bylNaSmsLubHasle.set(true)
                        if (smsWstrzykniety.get()) {
                            // Kod już wpisany — czekamy na captcha / przejście, nie resetuj
                            status = "Kod SMS wpisany — czekam na captcha…"
                            return
                        }
                        zacznijOczekiwanieSms()
                    }
                    "PASSWORD_FIELD" -> {
                        if (haslo.isBlank()) {
                            etap = EtapLogowania.BLAD
                            blad = "Brak hasła w aplikacji"
                            status = "Brak danych logowania"
                            return
                        }
                        emailWyslany.set(true)
                        smsWstrzykniety.set(true)
                        bylNaSmsLubHasle.set(true)
                        wstrzyknijHaslo()
                    }
                    "ALREADY_LOGGED_IN" -> {
                        status = "Jesteś już zalogowany…"
                        poZalogowaniu()
                    }
                    "NO_RECOGNIZED_ELEMENTS" -> {
                        val u = aktualnyUrl.lowercase()
                        val poSmsLubHasle = smsWstrzykniety.get() ||
                            hasloWstrzykniete.get() ||
                            etap == EtapLogowania.HASLO ||
                            emailWyslany.get()
                        val naWyborze = u.contains("/access") &&
                            !u.contains("access-email") &&
                            !u.contains("access-code") &&
                            !u.contains("validate-token-sms") &&
                            !u.contains("customer/account")
                        when {
                            StaleSklepu.czyStronaHasla(u) -> naStronieHaslaWymusz()
                            poSmsLubHasle -> {
                                // Nie wracaj do wyboru metody / URL_LOGOWANIA
                                status = "Szukam formularza hasła…"
                                webView?.postDelayed({
                                    if (!zalogowany.get()) wstrzyknij(SkryptySklepu.WYKRYJ)
                                }, 800)
                            }
                            naWyborze -> {
                                status = "Wybieram logowanie kodem SMS…"
                                wstrzyknij(SkryptySklepu.WYBIERZ_KOD_SMS)
                            }
                            // Root sklepu bez formularzy — daj DOM chwilę (logout bywa w dropdownie)
                            else -> {
                                val naKatalogu = StaleSklepu.czyUrlSklepu(aktualnyUrl) &&
                                    !StaleSklepu.czyBramkaAccess(u) &&
                                    !StaleSklepu.czyStronaHasla(u)
                                if (naKatalogu) {
                                    status = "Sprawdzam sesję sklepu…"
                                    webView?.postDelayed({
                                        if (!zalogowany.get()) wstrzyknij(SkryptySklepu.SESJA)
                                    }, 900)
                                } else {
                                    status = "Przechodzę do logowania SMS…"
                                    wstrzyknij(SkryptySklepu.skryptPrzekieruj(StaleSklepu.URL_LOGOWANIA))
                                }
                            }
                        }
                    }
                    } // when (wynik)
                } // WYKRYJ

                "SESJA" -> {
                    val wynik = obj.optString("wynik")
                    Log.i(
                        TAG_LOGIN,
                        "SESJA=$wynik trybReczny=$trybReczny"
                    )
                    if (trybReczny) return
                    when (wynik) {
                    "LOGGED_IN" -> {
                        status = "Jesteś już zalogowany…"
                        poZalogowaniu()
                    }
                    "NOT_FOUND" -> {
                        status = "Strona nie istnieje — wracam na główną sklepu…"
                        webView?.loadUrl(StaleSklepu.URL_GLOWNA)
                    }
                    "NEEDS_LOGIN" -> {
                        val u = aktualnyUrl.lowercase()
                        val poSmsLubHasle = smsWstrzykniety.get() ||
                            hasloWstrzykniete.get() ||
                            etap == EtapLogowania.HASLO ||
                            emailWyslany.get()
                        when {
                            StaleSklepu.czyStronaHasla(u) -> naStronieHaslaWymusz()
                            u.contains("access-email") ||
                                u.contains("access-code") ||
                                u.contains("validate-token-sms") -> {
                                wstrzyknij(SkryptySklepu.WYKRYJ)
                            }
                            poSmsLubHasle -> {
                                // Po SMS URL często nadal ma „access” — nie restartuj wyboru metody
                                status = "Szukam formularza hasła…"
                                wstrzyknij(SkryptySklepu.WYKRYJ)
                            }
                            u.contains("/access") && !u.contains("customer/account") -> {
                                status = "Wybieram logowanie kodem SMS…"
                                wstrzyknij(SkryptySklepu.WYBIERZ_KOD_SMS)
                            }
                            else -> {
                                status = "Brak sesji — logowanie kodem SMS…"
                                wstrzyknij(SkryptySklepu.skryptPrzekieruj(StaleSklepu.URL_LOGOWANIA))
                            }
                        }
                    }
                    "UNKNOWN" -> {
                        val u = aktualnyUrl.lowercase()
                        val naKatalogu = StaleSklepu.czyUrlSklepu(aktualnyUrl) &&
                            !StaleSklepu.czyBramkaAccess(u) &&
                            !StaleSklepu.czyStronaHasla(u)
                        if (naKatalogu) {
                            val nr = probySesjiUnknown.incrementAndGet()
                            if (nr >= 2) {
                                // Root sklepu bez bramki — uznaj sesję (logout w dropdownie Magento)
                                status = "Sesja aktywna — otwieram sklep…"
                                poZalogowaniu()
                            } else {
                                status = "Sprawdzam znaczniki zalogowania…"
                                webView?.postDelayed({
                                    if (!zalogowany.get()) wstrzyknij(SkryptySklepu.SESJA)
                                }, 1200)
                            }
                        } else {
                            wstrzyknij(SkryptySklepu.WYKRYJ)
                        }
                    }
                    else -> wstrzyknij(SkryptySklepu.WYKRYJ)
                    }
                }

                "KROK" -> {
                    val krok = obj.optString("krok")
                    val sukces = obj.optBoolean("sukces", true)
                    val info = obj.optString("info")
                    if (krok == "haslo" && info == "LOGIN_DIAG") {
                        val diag = obj.optJSONObject("diag")
                        if (diag != null) {
                            Log.i(
                                TAG_LOGIN,
                                "LOGIN_DIAG " +
                                    "buttonExists=${diag.optBoolean("buttonExists")} " +
                                    "buttonDisabled=${diag.optBoolean("buttonDisabled")} " +
                                    "ariaDisabled=${diag.optBoolean("buttonAriaDisabled")} " +
                                    "classDisabled=${diag.optBoolean("buttonClassDisabled")} " +
                                    "formExists=${diag.optBoolean("formExists")} " +
                                    "passwordFieldExists=${diag.optBoolean("passwordFieldExists")} " +
                                    "passwordFieldDisabled=${diag.optBoolean("passwordFieldDisabled")} " +
                                    "captchaElementExists=${diag.optBoolean("captchaElementExists")} " +
                                    "captchaTokenPresent=${diag.optBoolean("captchaTokenPresent")}"
                            )
                        }
                        return
                    }
                    val bezpieczneInfo = setOf(
                        "HASLO_WPISANE",
                        "EMAIL_LOGIN_WPISANY",
                        "CHECKBOX_ZAZNACZONY",
                        "CAPTCHA_GOTOWA_CZEKAM",
                        "CAPTCHA_TIMEOUT_KLIK",
                        "PRZYCISK_ZALOGUJ",
                        "HASLO_WYSLANE",
                        "LOGIN_CLICK_DISPATCHED",
                        "LOGIN_CLICK_FAILED",
                        "LOGIN_BUTTON_NOT_READY",
                        "LOGIN_BUTTON_DISABLED_TIMEOUT",
                        "LOGIN_DIAG",
                        "LOGIN_DIAG_FAILED",
                        "PASS_FIELD_NOT_FOUND",
                        "PASSWORD_VALUE_NOT_SET",
                        "SEND2_NOT_FOUND"
                    )
                    val infoLog = info.takeIf { it in bezpieczneInfo } ?: "OTHER"
                    Log.i(TAG_LOGIN, "KROK krok=$krok sukces=$sukces info=$infoLog")
                    if (trybReczny) return
                    if (!sukces) {
                        if (info in setOf(
                                "PASS_FIELD_NOT_FOUND",
                                "EMAIL_FIELD_NOT_FOUND",
                                "SMS_FIELD_NOT_FOUND"
                            )
                        ) {
                            // Strona mogła się zmienić — zwolnij flagi i ponów wykrycie
                            when (info) {
                                "PASS_FIELD_NOT_FOUND" -> {
                                    hasloWstrzykniete.set(false)
                                    wstrzyknij(SkryptySklepu.WYKRYJ)
                                }
                                "SMS_FIELD_NOT_FOUND" -> {
                                    smsWstrzykniety.set(false)
                                    wstrzyknij(SkryptySklepu.WYKRYJ)
                                }
                                "EMAIL_FIELD_NOT_FOUND" -> {
                                    emailWstrzykniety.set(false)
                                    wstrzyknij(SkryptySklepu.WYKRYJ)
                                }
                            }
                            return
                        }
                        etap = EtapLogowania.BLAD
                        blad = when (info) {
                            "LOGIN_BUTTON_DISABLED_TIMEOUT",
                            "EMAIL_CAPTCHA_TIMEOUT",
                            "SMS_CAPTCHA_TIMEOUT" ->
                                "Captcha nie zdążyła się załadować. Odśwież stronę i spróbuj ponownie."
                            "LOGIN_BUTTON_NOT_READY" ->
                                "Formularz logowania nie był gotowy. Odśwież stronę i spróbuj ponownie."
                            "LOGIN_CLICK_FAILED" ->
                                "Nie udało się nacisnąć przycisku Zaloguj się."
                            "PASSWORD_VALUE_NOT_SET" ->
                                "Nie udało się wpisać hasła do formularza."
                            else ->
                                "Nie udało się dokończyć logowania."
                        }
                        status = "Czekam na captcha przed ponowieniem…"
                        if (info in setOf(
                                "LOGIN_BUTTON_DISABLED_TIMEOUT",
                                "LOGIN_BUTTON_NOT_READY",
                                "LOGIN_CLICK_FAILED",
                                "PASSWORD_VALUE_NOT_SET",
                                "EMAIL_CAPTCHA_TIMEOUT",
                                "SMS_CAPTCHA_TIMEOUT"
                            )
                        ) {
                            // 2.5s cooldown — Magento po błędzie odświeża DOM zanim captcha wróci
                            hasloPonowOdMs.set(System.currentTimeMillis() + 2500L)
                            hasloWstrzykniete.set(false)
                            if (info == "SMS_CAPTCHA_TIMEOUT") {
                                smsWstrzykniety.set(false)
                            }
                            if (info == "EMAIL_CAPTCHA_TIMEOUT") {
                                emailWstrzykniety.set(false)
                                emailWyslany.set(false)
                            }
                        }
                    } else when (krok) {
                        "ciasteczka" -> {
                            if (info.contains("PRZEJDZ") || info.contains("TEKST:przejd")) {
                                status = "Kliknięto Przejdź do sklepu…"
                            }
                        }
                        "wybor" -> {
                            status = "Przechodzę do formularza email / SMS…"
                        }
                        "sms" -> {
                            oczekujeSms = false
                            when (info) {
                                "SMS_WPISANY_CZEKAM_CAPTCHA", "CZEKAM_CAPTCHA" -> {
                                    status = "Kod wpisany — czekam aż załaduje się captcha…"
                                }
                                "SMS_CODE_INJECTED" -> {
                                    status = "Kod SMS wysłany — czekam na stronę hasła…"
                                    // Nie odpalaj WYKRYJ od razu na tej samej stronie —
                                    // poczekaj na onPageFinished /customer/account/login
                                    hasloWstrzykniete.set(false)
                                }
                                else -> status = "Krok SMS: $info"
                            }
                        }
                        "haslo" -> status = when (info) {
                            "HASLO_WPISANE" -> "Hasło wpisane…"
                            "CHECKBOX_ZAZNACZONY" -> "Zaznaczam zgodę / politykę…"
                            "CAPTCHA_GOTOWA_CZEKAM" -> "Captcha załadowana — czekam przed Zaloguj…"
                            "PRZYCISK_ZALOGUJ" -> "Klikam Zaloguj się…"
                            "HASLO_WYSLANE" -> "Hasło wysłane — kończę logowanie…"
                            else -> "Finalizowanie logowania…"
                        }
                    }
                }
            }
        } catch (_: Exception) {
        }
    }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
fun EkranWebViewSklepu(
    onZamknij: () -> Unit,
    trybOdbiorcy: Boolean = false,
    /** Ukryty WebView + ekran „Logowanie na PC” → Home po publish cookies. */
    trybLogowaniaPc: Boolean = false,
    onSesjaPcOpublikowana: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    val kontekst = LocalContext.current
    val stan = remember(trybOdbiorcy) {
        StanLogowaniaSklepu(
            kontekstAplikacji = kontekst.applicationContext,
            email = PreferencjeKonta.email(kontekst),
            haslo = PreferencjeKonta.haslo(kontekst)
        ).also { s ->
            // Rodzina/znajomi: punkt odniesienia = kliknięcie „Zaloguj do sklepu”
            // (otwarcie WebView) — stary smsRelay pracownika musi być odrzucony.
            if (trybOdbiorcy) {
                s.smsOdKiedyMs.set(System.currentTimeMillis())
            }
        }
    }

    // PERF-06: start/stop FGS w trakcie oczekiwania → przełącz źródło kodu bez utraty SMS.
    val fgsDziala by SerwisTlaNadajnika.stanDzialania.collectAsState()

    // Pracownik: FGS → BusSms. Bez FGS: sideload=NasluchSms, play=SMS User Consent. Rodzina: Firebase.
    DisposableEffect(stan.oczekujeSms, trybOdbiorcy, fgsDziala) {
        if (!stan.oczekujeSms || trybOdbiorcy) {
            return@DisposableEffect onDispose { }
        }
        if (fgsDziala) {
            return@DisposableEffect onDispose { }
        }
        val od = stan.smsOdKiedyMs.get().takeIf { it > 0L } ?: System.currentTimeMillis()
        if (BuildConfig.FEATURE_SMS_INBOX) {
            val nasluch = NasluchSms(
                kontekst = kontekst.applicationContext,
                odKiedyMs = od,
                onKod = { kod, otrzymanoMs -> stan.naKodSms(kod, otrzymanoMs) }
            )
            nasluch.start()
            onDispose { nasluch.stop() }
        } else {
            SmsZgodaKoordynator.start(od) { kod, otrzymanoMs ->
                stan.naKodSms(kod, otrzymanoMs)
            }
            onDispose { SmsZgodaKoordynator.stop() }
        }
    }

    LaunchedEffect(stan.oczekujeSms, trybOdbiorcy, fgsDziala) {
        if (!stan.oczekujeSms) return@LaunchedEffect
        val od = stan.smsOdKiedyMs.get().takeIf { it > 0L } ?: System.currentTimeMillis()
        if (trybOdbiorcy) {
            if (!PreferencjeOdbiorcy.czyZatwierdzony(kontekst) &&
                PreferencjeOdbiorcy.uidNadajnika(kontekst).isBlank()
            ) return@LaunchedEffect
            // Tylko kody nowsze niż kliknięcie „Zaloguj do sklepu”
            SerwisParowania.obserwujKodSms(kontekst, odKiedyMs = od).collectLatest { kod ->
                stan.naKodSms(kod)
            }
        } else if (fgsDziala) {
            BusSms.kody.collectLatest { odebrany ->
                stan.naKodSms(odebrany.kod, odebrany.otrzymanoMs)
            }
        }
    }

    DisposableEffect(Unit) {
        onDispose { stan.zwolnij() }
    }

    LaunchedEffect(stan.pcSesjaOpublikowana, trybLogowaniaPc) {
        if (trybLogowaniaPc && stan.pcSesjaOpublikowana) {
            onSesjaPcOpublikowana()
        }
    }

    BackHandler {
        if (trybLogowaniaPc) {
            SesjaLogowaniaPc.wyczyść()
            onZamknij()
            return@BackHandler
        }
        val wv = stan.webView
        when {
            wv != null && wv.canGoBack() -> stan.obsluzWstecz()
            !StaleSklepu.czyGlownaSklepu(stan.aktualnyUrl) -> stan.obsluzWstecz()
            // Na stronie głównej sklepu — wróć do apki, nie zamykaj procesu
            else -> onZamknij()
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(TloAmoled)
    ) {
    if (trybLogowaniaPc) {
        // WebView niewidoczny (alpha 0) — Magento loguje w tle, UI tylko status PC
        Box(
            modifier = Modifier
                .fillMaxSize()
                .alpha(0f)
        ) {
            AndroidView(
                factory = { ctx ->
                    WebView(ctx).apply {
                        layoutParams = ViewGroup.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.MATCH_PARENT
                        )
                        przygotujTloMotywuSklepu(stan.ciemnyMotyw)
                        settings.javaScriptEnabled = true
                        settings.domStorageEnabled = true
                        settings.allowFileAccess = false
                        settings.allowContentAccess = false
                        @Suppress("DEPRECATION") settings.allowFileAccessFromFileURLs = false
                        @Suppress("DEPRECATION") settings.allowUniversalAccessFromFileURLs = false
                        settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                        settings.setGeolocationEnabled(false)
                        CookieManager.getInstance().setAcceptCookie(true)
                        CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
                        webChromeClient = WebChromeClient()
                        addJavascriptInterface(
                            object {
                                @JavascriptInterface
                                fun onWiadomosc(dane: String) {
                                    if (!czyPoprawnaWiadomoscJs(dane)) return
                                    post {
                                        if (stan.webView === this@apply) {
                                            stan.obsluzWiadomosc(dane)
                                        }
                                    }
                                }
                            },
                            "AndroidBridge"
                        )
                        webViewClient = object : WebViewClient() {
                            override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                                view?.wstrzyknijWczesnyCiemnyMotyw(url, stan.ciemnyMotyw)
                            }

                            override fun onPageFinished(view: WebView?, url: String?) {
                                val u = url?.lowercase().orEmpty()
                                if (stan.hasloWstrzykniete.get() &&
                                    StaleSklepu.czyUrlSklepu(u) &&
                                    !u.contains("access") &&
                                    !u.contains("login")
                                ) {
                                    stan.poZalogowaniu()
                                }
                                stan.poZaladowaniuStrony(url)
                            }
                        }
                        stan.webView = this
                        loadUrl(StaleSklepu.URL_GLOWNA)
                    }
                },
                modifier = Modifier.fillMaxSize(),
                update = { stan.webView = it }
            )
        }
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .padding(horizontal = 36.dp, vertical = 28.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            if (stan.etap != EtapLogowania.BLAD) {
                PasekPostępuLogowaniaPc(
                    postep = postepEtapuPc(stan.etap),
                    modifier = Modifier.width(260.dp)
                )
            }
            stan.blad?.let {
                Spacer(modifier = Modifier.height(16.dp))
                Text(
                    text = it,
                    color = KolorBlad,
                    fontSize = 13.sp,
                    textAlign = TextAlign.Center
                )
            }
            if (stan.oczekujeSms) {
                Spacer(modifier = Modifier.height(20.dp))
                OutlinedTextField(
                    value = stan.kodSms,
                    onValueChange = { nowy ->
                        stan.kodSms = nowy.filter { c -> c.isDigit() }.take(8)
                    },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("Kod SMS") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = AkcentNeon,
                        unfocusedBorderColor = TekstDrugi.copy(alpha = 0.35f),
                        focusedTextColor = TekstGlowny,
                        unfocusedTextColor = TekstGlowny,
                        cursorColor = AkcentNeon
                    ),
                    shape = RoundedCornerShape(14.dp)
                )
                TextButton(
                    onClick = {
                        if (stan.kodSms.length >= 4) {
                            stan.smsWstrzykniety.set(false)
                            stan.naKodSms(stan.kodSms, System.currentTimeMillis())
                        }
                    }
                ) {
                    Text("Wyślij kod", color = AkcentNeon, fontWeight = FontWeight.Bold)
                }
            }
            Spacer(modifier = Modifier.height(28.dp))
            TextButton(
                onClick = {
                    SesjaLogowaniaPc.wyczyść()
                    onZamknij()
                }
            ) {
                Text("Anuluj", color = TekstDrugi)
            }
        }
        return@Box
    }

    Column(modifier = Modifier.fillMaxSize()) {
        // Pasek pod status/wycięciem — spycha WebView w dół
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(TloWarstwa)
                .statusBarsPadding()
                .padding(horizontal = 4.dp, vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            PrzyciskAnimowanySklepu(
                ikona = IkonaWyjsciaSklepu,
                opis = "Wyjdź ze sklepu",
                kolor = TekstGlowny,
                animacja = AnimacjaPrzyciskuSklepu.PULSE,
                onClick = onZamknij
            )
            PrzyciskAnimowanySklepu(
                ikona = Icons.AutoMirrored.Rounded.ArrowBack,
                opis = "Wstecz",
                kolor = TekstDrugi,
                animacja = AnimacjaPrzyciskuSklepu.COFNIECIE,
                onClick = { stan.obsluzWstecz() }
            )
            Text(
                text = when {
                    stan.sesjaPlatnosci -> "Płatność"
                    stan.trybReczny -> "Sklep — tryb ręczny"
                    else -> "Sklep firmowy"
                },
                color = when {
                    stan.sesjaPlatnosci -> AkcentNeon
                    stan.trybReczny -> Ostrzezenie
                    else -> TekstGlowny
                },
                fontWeight = FontWeight.SemiBold,
                fontSize = 15.sp,
                modifier = Modifier.weight(1f),
                maxLines = 1
            )
            PrzyciskAnimowanySklepu(
                ikona = if (stan.ciemnyMotyw) {
                    Icons.Rounded.LightMode
                } else {
                    Icons.Rounded.DarkMode
                },
                opis = if (stan.ciemnyMotyw) "Jasny motyw" else "Ciemny motyw",
                kolor = AkcentNeon,
                animacja = AnimacjaPrzyciskuSklepu.PULSE,
                onClick = { stan.przelaczMotyw() }
            )
            PrzyciskAnimowanySklepu(
                ikona = Icons.Rounded.Refresh,
                opis = "Odśwież",
                kolor = AkcentNeon,
                animacja = AnimacjaPrzyciskuSklepu.OBROT,
                onClick = { stan.odswiez() }
            )
        }

        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .background(
                    if (stan.ciemnyMotyw) KOLOR_TLA_SKLEPU_COMPOSE else Color.White
                )
        ) {
            AndroidView(
                factory = { ctx ->
                    WebView(ctx).apply {
                        layoutParams = ViewGroup.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.MATCH_PARENT
                        )

                        // Tło + Document Start anti-FOUC (skrypt sam sprawdza su_ciemny).
                        przygotujTloMotywuSklepu(stan.ciemnyMotyw)

                        settings.javaScriptEnabled = true
                        settings.domStorageEnabled = true
                        // SEC-08: brak dostępu strony do lokalnych plików Androida.
                        settings.allowFileAccess = false
                        settings.allowContentAccess = false
                        @Suppress("DEPRECATION")
                        settings.allowFileAccessFromFileURLs = false
                        @Suppress("DEPRECATION")
                        settings.allowUniversalAccessFromFileURLs = false
                        settings.useWideViewPort = true
                        settings.loadWithOverviewMode = true
                        settings.setSupportZoom(true)
                        settings.builtInZoomControls = true
                        settings.displayZoomControls = false
                        settings.textZoom = 100
                        settings.cacheMode = WebSettings.LOAD_DEFAULT
                        // SEC-08: strona HTTPS nie może ładować zasobów HTTP.
                        settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                        @Suppress("DEPRECATION")
                        settings.layoutAlgorithm = WebSettings.LayoutAlgorithm.TEXT_AUTOSIZING
                        settings.mediaPlaybackRequiresUserGesture = true
                        isVerticalScrollBarEnabled = true
                        isHorizontalScrollBarEnabled = false
                        webChromeClient = WebChromeClient()
                        addJavascriptInterface(
                            object {
                                @JavascriptInterface
                                fun onWiadomosc(dane: String) {
                                    if (!czyPoprawnaWiadomoscJs(dane)) {
                                        return
                                    }
                                    post {
                                        if (stan.webView === this@apply) {
                                            stan.obsluzWiadomosc(dane)
                                        }
                                    }
                                }
                            },
                            "AndroidBridge"
                        )
                        webViewClient = object : WebViewClient() {
                            override fun shouldOverrideUrlLoading(
                                view: WebView?,
                                request: WebResourceRequest?
                            ): Boolean {
                                val url = request?.url?.toString().orEmpty()
                                if (url.isBlank()) return false
                                // PayU / banki w sesji płatności — ładuj w tym WebView
                                if (StaleSklepu.czyDozwolonaNawigacja(url, stan.sesjaPlatnosci)) {
                                    if (StaleSklepu.czyUrlBramkiPlatnosci(url)) {
                                        stan.ustawUrl(url)
                                    }
                                    if (StaleSklepu.czyUrlSklepu(url) &&
                                        StaleSklepu.czyPodejrzany404(url)
                                    ) {
                                        view?.loadUrl(StaleSklepu.URL_GLOWNA)
                                        return true
                                    }
                                    return false
                                }
                                // Obcy link poza sklepem i poza płatnością — zostań w sklepie
                                view?.loadUrl(StaleSklepu.URL_GLOWNA)
                                return true
                            }

                            override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                                if (!url.isNullOrBlank()) {
                                    stan.ustawUrl(url)
                                    // Nie resetuj hasloWstrzykniete tutaj — za wcześnie vs captcha.
                                    // Reset + wstrzyknięcie dopiero w onPageFinished (po ~1.8s).
                                }
                                if (!stan.zalogowany.get() &&
                                    stan.etap != EtapLogowania.SMS &&
                                    stan.etap != EtapLogowania.HASLO
                                ) {
                                    stan.etap = EtapLogowania.LADOWANIE
                                    stan.status = "Ładowanie…"
                                }
                                // Mostek JS tylko na domenie sklepu (nie na PayU)
                                if (StaleSklepu.czyUrlSklepu(url)) {
                                    view?.evaluateJavascript(SkryptySklepu.MOSTEK, null)
                                    if (stan.ciemnyMotyw) {
                                        view?.evaluateJavascript(
                                            SkryptySklepu.skryptUstawFlageCiemnego(true),
                                            null
                                        )
                                    }
                                }
                                // FOUC: wczesny ciemny paint tylko przy włączonym ciemnym
                                view?.wstrzyknijWczesnyCiemnyMotyw(url, stan.ciemnyMotyw)
                            }

                            override fun onPageFinished(view: WebView?, url: String?) {
                                if (!url.isNullOrBlank()) stan.ustawUrl(url)
                                if (StaleSklepu.czyPodejrzany404(url)) {
                                    stan.napraw404JesliTrzeba(url)
                                    return
                                }
                                // Bramka PayU / bank: nie wracaj na główną sklepu
                                if (!StaleSklepu.czyUrlSklepu(url)) {
                                    return
                                }
                                // Po udanym logowaniu Magento samo prowadzi na sklep —
                                // jeśli jesteśmy poza access/login, schowaj nakładkę.
                                val u = url?.lowercase().orEmpty()
                                if (stan.hasloWstrzykniete.get() &&
                                    StaleSklepu.czyUrlSklepu(u) &&
                                    !u.contains("access") &&
                                    !u.contains("login")
                                ) {
                                    stan.poZalogowaniu()
                                }
                                stan.poZaladowaniuStrony(url)
                            }
                        }
                        stan.webView = this
                        // Najpierw strona główna — jeśli sesja żyje, nakładka znika od razu
                        loadUrl(StaleSklepu.URL_GLOWNA)
                    }
                },
                modifier = Modifier.fillMaxSize(),
                update = { stan.webView = it }
            )

            if (!stan.ukryjNakladke && stan.etap != EtapLogowania.GOTOWE) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color.Black.copy(alpha = 0.72f)),
                    contentAlignment = Alignment.Center
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(28.dp)
                            .clip(RoundedCornerShape(22.dp))
                            .background(TloWarstwa)
                            .padding(22.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        if (stan.etap != EtapLogowania.BLAD) {
                            CircularProgressIndicator(color = AkcentNeon)
                            Spacer(modifier = Modifier.height(16.dp))
                        }
                        Text(
                            text = "Auto-logowanie",
                            color = TekstGlowny,
                            fontWeight = FontWeight.Bold,
                            fontSize = 18.sp
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(text = stan.status, color = TekstDrugi, fontSize = 13.sp)
                        stan.blad?.let {
                            Spacer(modifier = Modifier.height(8.dp))
                            Text(text = it, color = Color(0xFFF87171), fontSize = 12.sp)
                        }

                        if (stan.oczekujeSms) {
                            Spacer(modifier = Modifier.height(16.dp))
                            Text(
                                text = when {
                                    trybOdbiorcy ->
                                        "Czekam na kod z telefonu pracownika. Awaryjnie wpisz poniżej:"
                                    NasluchSms.czyMaUprawnieniaOdbioru(kontekst) ->
                                        "Kod z SMS wpisze się automatycznie. Awaryjnie wpisz poniżej:"
                                    !BuildConfig.FEATURE_SMS_INBOX ->
                                        "Po SMS pojawi się prośba o podgląd wiadomości — albo wpisz kod poniżej:"
                                    else ->
                                        "Tryb ograniczony (brak uprawnień SMS) — wpisz kod z SMS poniżej:"
                                },
                                color = TekstDrugi,
                                fontSize = 12.sp
                            )
                            Spacer(modifier = Modifier.height(8.dp))
                            OutlinedTextField(
                                value = stan.kodSms,
                                onValueChange = { nowy ->
                                    stan.kodSms = nowy.filter { c -> c.isDigit() }.take(8)
                                },
                                modifier = Modifier.fillMaxWidth(),
                                label = { Text("Kod SMS") },
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                colors = OutlinedTextFieldDefaults.colors(
                                    focusedBorderColor = AkcentNeon,
                                    unfocusedBorderColor = TekstDrugi.copy(alpha = 0.35f),
                                    focusedTextColor = TekstGlowny,
                                    unfocusedTextColor = TekstGlowny,
                                    cursorColor = AkcentNeon,
                                    focusedLabelColor = AkcentNeon,
                                    unfocusedLabelColor = TekstDrugi
                                ),
                                shape = RoundedCornerShape(14.dp)
                            )
                            TextButton(
                                onClick = {
                                    if (stan.kodSms.length >= 4) {
                                        stan.smsWstrzykniety.set(false)
                                        stan.naKodSms(stan.kodSms, System.currentTimeMillis())
                                    }
                                }
                            ) {
                                Text("Wyślij kod", color = AkcentNeon, fontWeight = FontWeight.Bold)
                            }
                        }

                        Spacer(modifier = Modifier.height(8.dp))
                        TextButton(onClick = { stan.ukryjNakladke = true }) {
                            Text("Pokaż stronę", color = TekstDrugi)
                        }
                    }
                }
            }
        }

        // miejsce na wysokość dolnego paska (panel nakłada się overlayem)
        if (!stan.sesjaPlatnosci) {
            Spacer(modifier = Modifier.height(72.dp))
        }
    }

        // Na PayU/banku chowamy pasek koszyka — nie zasłania bramki
        if (!stan.sesjaPlatnosci) {
            DolnyPasekSklepu(
                onZapiszKoszyk = { nazwa -> stan.zapiszAktualnyKoszyk(nazwa) },
                onOtworzKoszykSklepu = { stan.otworzKoszykSklepu() },
                onDodajPozycje = { pozycje -> stan.dodajZapisaneDoKoszyka(pozycje) },
                modifier = Modifier.fillMaxSize()
            )
        }
    }
}
