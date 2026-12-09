package shopunilever.dominik.pl.nowosci

import android.annotation.SuppressLint
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.webkit.CookieManager
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import shopunilever.dominik.pl.dane.PreferencjeKonta
import shopunilever.dominik.pl.dane.PreferencjeParowania
import shopunilever.dominik.pl.firebase.FirebaseSklepik
import shopunilever.dominik.pl.firebase.ProduktNowosci
import shopunilever.dominik.pl.firebase.SerwisNowosci
import shopunilever.dominik.pl.sklep.SkryptySklepu
import shopunilever.dominik.pl.sklep.StaleSklepu
import kotlin.coroutines.resume

/**
 * Jednorazowa ekstrakcja NOWOŚCI przez WebView na wątku głównym.
 * Współdzieli CookieManager z Magento w apce.
 * Przechodzi kolejne strony paginacji Magento aż do limitu MAX_PRODUKTOW.
 * Nie wykonuje autologinu SMS — przy braku sesji zwraca NEEDS_LOGIN.
 */
object NowosciEkstraktor {

    private const val TAG = "NowosciEkstraktor"
    private const val TIMEOUT_MS = 180_000L
    private const val MAX_STRON = 15

    private const val JS_FIND_NOWOSCI_URL = """
(function(){
  function abs(h){
    try {
      var u = new URL(h, location.href);
      if (u.protocol !== 'https:') return '';
      var host = u.hostname.toLowerCase();
      if (host !== 'sklepfirmowyunilever.pl' && host !== 'www.sklepfirmowyunilever.pl') return '';
      u.hash = '';
      return u.href;
    } catch(e){ return ''; }
  }
  var links = document.querySelectorAll('a[href]');
  var best = '';
  for (var i=0;i<links.length;i++){
    var rawText = (links[i].textContent||'').replace(/\s+/g,' ').trim().toLowerCase();
    var hrefAttr = (links[i].getAttribute('href')||'').toLowerCase();
    var href = abs(links[i].getAttribute('href'));
    if (!href) continue;
    if (href.indexOf('nowosci.html') >= 0) continue;
    if (
      rawText === 'nowości' || rawText === 'nowosci' ||
      rawText.indexOf('nowości') === 0 || rawText.indexOf('nowosci') === 0 ||
      hrefAttr.indexOf('/nowosci') >= 0 ||
      hrefAttr.indexOf('nowosc') >= 0
    ) {
      best = href;
      break;
    }
  }
  return best;
})();
"""

    sealed interface Wynik {
        data class Ok(val produkty: List<ProduktNowosci>, val partial: Boolean) : Wynik
        data object NeedsLogin : Wynik
        data class Blad(val kod: String) : Wynik
    }

    private data class StronaJs(
        val status: String,
        val reason: String,
        val nextPageUrl: String,
        val produkty: List<ProduktNowosci>
    )

    suspend fun pobierzIOpublikuj(context: Context): Wynik {
        val app = context.applicationContext
        if (!PreferencjeKonta.czyDaneZapisane(app)) {
            return Wynik.Blad("NO_CREDENTIALS")
        }

        val authUid = runCatching {
            FirebaseSklepik.zalogujAnonimowo(app)
        }.getOrElse {
            return Wynik.Blad("AUTH_FAILED")
        }
        if (PreferencjeParowania.uid(app).isBlank()) {
            PreferencjeParowania.zapiszUidNadajnika(app, authUid)
        }

        val wynik = withTimeoutOrNull(TIMEOUT_MS) {
            uruchomWebView(app)
        } ?: return Wynik.Blad("TIMEOUT")

        return when (wynik) {
            is Wynik.Ok -> {
                if (wynik.partial && wynik.produkty.isEmpty()) {
                    Wynik.Blad("PAGINATION_INCOMPLETE")
                } else {
                    runCatching {
                        SerwisNowosci.publikujSnapshot(app, wynik.produkty)
                    }.fold(
                        onSuccess = { wynik },
                        onFailure = {
                            Log.w(TAG, "Publikacja nieudana: ${it.javaClass.simpleName}")
                            Wynik.Blad("PUBLISH_FAILED")
                        }
                    )
                }
            }
            else -> wynik
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    private suspend fun uruchomWebView(app: Context): Wynik =
        suspendCancellableCoroutine { cont ->
            val main = Handler(Looper.getMainLooper())
            main.post {
                val web = WebView(app)
                try {
                    CookieManager.getInstance().setAcceptCookie(true)
                    CookieManager.getInstance().setAcceptThirdPartyCookies(web, true)

                    web.settings.javaScriptEnabled = true
                    web.settings.domStorageEnabled = true
                    web.settings.allowFileAccess = false
                    web.settings.allowContentAccess = false
                    @Suppress("DEPRECATION") web.settings.allowFileAccessFromFileURLs = false
                    @Suppress("DEPRECATION") web.settings.allowUniversalAccessFromFileURLs = false
                    web.settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                    web.settings.mediaPlaybackRequiresUserGesture = true
                    web.settings.setGeolocationEnabled(false)
                    web.settings.cacheMode = WebSettings.LOAD_DEFAULT
                    web.settings.userAgentString =
                        web.settings.userAgentString + " SklepUnileverNowosci/1"

                    var finished = false
                    // 0=home discover, 1=nowosci listing, 2=home fallback, 3=pagination pages
                    var etap = 0
                    var stron = 0
                    val zebrane = linkedMapOf<String, ProduktNowosci>()
                    var oczekujeKolejnej = false

                    fun finish(w: Wynik) {
                        if (finished) return
                        finished = true
                        runCatching { web.stopLoading(); web.destroy() }
                        if (cont.isActive) cont.resume(w)
                    }

                    cont.invokeOnCancellation {
                        main.post {
                            runCatching { web.stopLoading(); web.destroy() }
                        }
                    }

                    fun opublikujZebrane(partial: Boolean) {
                        val lista = zebrane.values.toList()
                            .take(SerwisNowosci.MAX_PRODUKTOW)
                        if (lista.isEmpty()) {
                            finish(Wynik.Blad("NO_VALID_PRODUCTS"))
                        } else {
                            finish(Wynik.Ok(produkty = lista, partial = partial))
                        }
                    }

                    fun extract(view: WebView) {
                        view.evaluateJavascript(
                            """
                            (function(){
                              try {
                                window.scrollTo(0, 900);
                                setTimeout(function(){ window.scrollTo(0, 1800); }, 350);
                              } catch (e) {}
                              return true;
                            })();
                            """.trimIndent()
                        ) { _ ->
                            main.postDelayed({
                                if (finished) return@postDelayed
                                view.evaluateJavascript(SkryptySklepu.EXTRACT_NOWOSCI) { raw ->
                                    val strona = parsujStroneJs(raw)
                                    when {
                                        strona == null -> {
                                            if (zebrane.isNotEmpty()) {
                                                opublikujZebrane(partial = true)
                                            } else if (etap < 2) {
                                                etap = 2
                                                view.loadUrl(StaleSklepu.URL_GLOWNA)
                                            } else {
                                                finish(Wynik.Blad("EMPTY_JS"))
                                            }
                                        }
                                        strona.status == "NEEDS_LOGIN" ->
                                            finish(Wynik.NeedsLogin)
                                        strona.status == "ERROR" -> {
                                            if (zebrane.isNotEmpty()) {
                                                opublikujZebrane(partial = true)
                                            } else if (etap < 2) {
                                                etap = 2
                                                view.loadUrl(StaleSklepu.URL_GLOWNA)
                                            } else {
                                                finish(
                                                    Wynik.Blad(
                                                        strona.reason.ifBlank { "ERROR" }
                                                    )
                                                )
                                            }
                                        }
                                        else -> {
                                            for (p in strona.produkty) {
                                                if (zebrane.size >= SerwisNowosci.MAX_PRODUKTOW) break
                                                val klucz = p.produktUrl.ifBlank { p.id }
                                                if (klucz.isNotBlank()) {
                                                    zebrane.putIfAbsent(klucz, p)
                                                }
                                            }
                                            stron++
                                            val next = strona.nextPageUrl
                                            Log.i(
                                                TAG,
                                                "strona=$stron status=${strona.status} " +
                                                    "pageItems=${strona.produkty.size} " +
                                                    "total=${zebrane.size} next=${next.take(120)}"
                                            )
                                            val limitujac =
                                                zebrane.size >= SerwisNowosci.MAX_PRODUKTOW ||
                                                    stron >= MAX_STRON
                                            if (
                                                strona.status == "PARTIAL" &&
                                                next.isNotBlank() &&
                                                !limitujac
                                            ) {
                                                etap = 3
                                                oczekujeKolejnej = true
                                                view.loadUrl(next)
                                            } else {
                                                opublikujZebrane(
                                                    partial = strona.status == "PARTIAL" &&
                                                        next.isNotBlank() &&
                                                        !limitujac
                                                )
                                            }
                                        }
                                    }
                                }
                            }, 2800L)
                        }
                    }

                    web.webViewClient = object : WebViewClient() {
                        override fun onPageFinished(view: WebView?, url: String?) {
                            val u = url.orEmpty().lowercase()
                            if (u.contains("/access") || u.contains("customer/account/login")) {
                                finish(Wynik.NeedsLogin)
                                return
                            }
                            val v = view ?: return
                            main.postDelayed({
                                if (finished) return@postDelayed
                                when (etap) {
                                    0 -> {
                                        v.evaluateJavascript(JS_FIND_NOWOSCI_URL) { raw ->
                                            val href = runCatching {
                                                org.json.JSONTokener(raw.trim()).nextValue() as? String
                                            }.getOrNull().orEmpty()
                                            if (href.isNotBlank() &&
                                                !href.contains("nowosci.html", ignoreCase = true)
                                            ) {
                                                etap = 1
                                                v.loadUrl(href)
                                            } else {
                                                etap = 1
                                                v.loadUrl(StaleSklepu.URL_NOWOSCI)
                                            }
                                        }
                                    }
                                    3 -> {
                                        if (oczekujeKolejnej) {
                                            oczekujeKolejnej = false
                                            extract(v)
                                        }
                                    }
                                    else -> extract(v)
                                }
                            }, 2200L)
                        }
                    }

                    web.loadUrl(StaleSklepu.URL_GLOWNA)
                } catch (t: Throwable) {
                    Log.w(TAG, "WebView start failed: ${t.javaClass.simpleName}")
                    runCatching { web.destroy() }
                    if (cont.isActive) cont.resume(Wynik.Blad("WEBVIEW_ERROR"))
                }
            }
        }

    private fun parsujStroneJs(raw: String?): StronaJs? {
        val trimmed = raw?.trim()?.takeIf { it.isNotBlank() && it != "null" }
            ?: return null

        return runCatching {
            val decoded = org.json.JSONTokener(trimmed).nextValue() as? String
                ?: trimmed
            val json = JSONObject(decoded)
            val status = json.optString("status")
            val nextRaw = json.optString("nextPageUrl")
            val nextPageUrl = nextRaw.takeIf {
                it.isNotBlank() && SerwisNowosci.czyPoprawnyUrlProduktu(it)
            }.orEmpty()

            val arr = json.optJSONArray("items")
            val lista = mutableListOf<ProduktNowosci>()
            if (arr != null) {
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val id = o.optString("id")
                    val name = o.optString("name")
                    val productUrl = o.optString("productUrl")
                    if (id.isBlank() || name.isBlank()) continue
                    if (!SerwisNowosci.czyPoprawnyUrlProduktu(productUrl)) continue
                    val image = o.optString("imageUrl")
                    lista += ProduktNowosci(
                        id = id.take(160),
                        nazwa = name.take(200),
                        marka = MarkiUnilever.rozpoznaj(
                            o.optString("brand"),
                            name
                        ).take(80),
                        cenaTekst = o.optString("priceText").take(40),
                        cenaGrosze = if (o.has("priceMinor") && !o.isNull("priceMinor")) {
                            o.optLong("priceMinor")
                        } else null,
                        waluta = o.optString("currency", "PLN").ifBlank { "PLN" },
                        obrazUrl = image.takeIf {
                            SerwisNowosci.czyPoprawnyUrlObrazu(it)
                        }.orEmpty(),
                        produktUrl = productUrl,
                        sku = o.optString("sku").ifBlank { null }?.take(100),
                        ean = o.optString("ean").ifBlank { null }
                            ?.filter { it.isDigit() }
                            ?.takeIf { it.length in 8..18 }
                    )
                }
            }

            StronaJs(
                status = status,
                reason = json.optString("reason"),
                nextPageUrl = nextPageUrl,
                produkty = lista
            )
        }.getOrElse {
            Log.w(TAG, "Parse JS failed: ${it.javaClass.simpleName}")
            null
        }
    }
}
