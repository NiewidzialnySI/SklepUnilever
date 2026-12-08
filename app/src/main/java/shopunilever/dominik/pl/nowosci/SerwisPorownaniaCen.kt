package shopunilever.dominik.pl.nowosci

import android.util.Log
import androidx.compose.ui.graphics.Color
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import org.json.JSONObject
import shopunilever.dominik.pl.firebase.ProduktNowosci
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.time.LocalDate
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

enum class SklepSieciowy(
    val etykieta: String,
    val kolor: Long,
    val skrot: String
) {
    BIEDRONKA("Biedronka", 0xFFE30613, "B"),
    LIDL("Lidl", 0xFF0050AA, "L"),
    AUCHAN("Auchan", 0xFFE4012B, "A"),
    CARREFOUR("Carrefour", 0xFF0057A0, "C"),
    STOKROTKA("Stokrotka", 0xFF7AB51D, "S"),
    KAUFLAND("Kaufland", 0xFFE10915, "K"),
    ROSSMANN("Rossmann", 0xFFC60C30, "R"),
    HEBE("Hebe", 0xFFE91E8C, "H"),
    INNY("Inny sklep", 0xFF64748B, "?");

    fun kolorCompose(): Color = Color(kolor)
}

data class OfertaSklepu(
    val sklep: SklepSieciowy,
    val cenaGrosze: Long,
    val cenaTekst: String,
    val nazwaTrafienia: String = "",
    val url: String = ""
)

/**
 * Ranking cen rynkowych + najtańsza oferta do kafelka.
 */
data class RankingCen(
    val oferty: List<OfertaSklepu>,
    val pobranoMs: Long = System.currentTimeMillis()
) {
    val najtansza: OfertaSklepu? get() = oferty.minByOrNull { it.cenaGrosze }

    fun oszczednoscFirmowy(cenaSklepuGrosze: Long?): Long? {
        val rynek = najtansza?.cenaGrosze ?: return null
        if (cenaSklepuGrosze == null || cenaSklepuGrosze <= 0L) return null
        val diff = rynek - cenaSklepuGrosze
        return if (diff > 0L) diff else null
    }

    fun oIleTaniejNaRynku(cenaSklepuGrosze: Long?): Long? {
        val rynek = najtansza?.cenaGrosze ?: return null
        if (cenaSklepuGrosze == null || cenaSklepuGrosze <= 0L) return null
        val diff = cenaSklepuGrosze - rynek
        return if (diff > 0L) diff else null
    }
}

/** Kompatybilność ze starym UI — najtańsza oferta. */
data class PorownanieCeny(
    val cenaGrosze: Long,
    val cenaTekst: String,
    val zrodlo: String,
    val urlOferty: String,
    val pobranoMs: Long = System.currentTimeMillis(),
    val ranking: RankingCen? = null
) {
    fun oszczednoscGrosze(cenaSklepuGrosze: Long?): Long? {
        if (cenaSklepuGrosze == null || cenaSklepuGrosze <= 0L) return null
        val diff = cenaGrosze - cenaSklepuGrosze
        return if (diff > 0L) diff else null
    }
}

object SerwisPorownaniaCen {

    private const val TAG = "PorownanieCen"
    private const val CACHE_TTL_MS = 4L * 60L * 60L * 1000L

    private data class CacheEntry(val wartosc: RankingCen?, val ms: Long)

    private val cache = ConcurrentHashMap<String, CacheEntry>()

    private val SIECI_DOCELOWE = listOf(
        SklepSieciowy.BIEDRONKA,
        SklepSieciowy.LIDL,
        SklepSieciowy.AUCHAN,
        SklepSieciowy.CARREFOUR,
        SklepSieciowy.STOKROTKA,
        SklepSieciowy.KAUFLAND,
        SklepSieciowy.ROSSMANN
    )

    fun formatujGrosze(grosze: Long): String {
        val zl = grosze / 100.0
        return String.format(Locale("pl", "PL"), "%.2f zł", zl)
    }

    suspend fun szukajNajnizszej(produkt: ProduktNowosci): PorownanieCeny? {
        val ranking = szukajSzybko(produkt) ?: return null
        val best = ranking.najtansza ?: return null
        return PorownanieCeny(
            cenaGrosze = best.cenaGrosze,
            cenaTekst = best.cenaTekst,
            zrodlo = best.sklep.etykieta,
            urlOferty = best.url,
            ranking = ranking
        )
    }

    /** Kafelek: tylko szybkie źródło (Rossmann), bez wolnych scrapów. */
    suspend fun szukajSzybko(produkt: ProduktNowosci): RankingCen? =
        szukajRankingu(produkt, pelny = false)

    /** Dialog: pełny ranking (wolniejsze źródła). */
    suspend fun szukajRankingu(
        produkt: ProduktNowosci,
        pelny: Boolean = true
    ): RankingCen? = withContext(Dispatchers.IO) {
        val klucz = buildString {
            append(if (pelny) "v8f:" else "v8q:")
            append(produkt.id)
            append(':')
            append(produkt.ean.orEmpty())
            append(':')
            append(produkt.nazwa)
            append(':')
            append(produkt.marka)
        }
        val teraz = System.currentTimeMillis()
        val cached = cache[klucz]
        if (cached != null && teraz - cached.ms in 0 until CACHE_TTL_MS) {
            return@withContext cached.wartosc
        }

        val ranking = runCatching {
            kotlinx.coroutines.withTimeoutOrNull(if (pelny) 18_000L else 2_500L) {
                zbierzOferty(produkt, pelny = pelny)
            }
        }.getOrElse {
            Log.d(TAG, "zbierz fail: ${it.javaClass.simpleName}")
            null
        }

        Log.i(
            TAG,
            if (ranking != null && ranking.oferty.isNotEmpty()) {
                "OK${if (pelny) "F" else "Q"} ${produkt.nazwa.take(36)} -> " +
                    "${ranking.oferty.size} sklepów, min ${ranking.najtansza?.cenaTekst} " +
                    "(${ranking.najtansza?.sklep?.etykieta})"
            } else {
                "BRAK${if (pelny) "F" else "Q"} ${produkt.nazwa.take(40)}"
            }
        )

        cache[klucz] = CacheEntry(ranking, System.currentTimeMillis())
        ranking
    }

    private suspend fun zbierzOferty(
        produkt: ProduktNowosci,
        pelny: Boolean
    ): RankingCen? = coroutineScope {
        val fraza = zbudujFrazy(produkt) ?: return@coroutineScope null

        val rossmannJob = async { szukajRossmann(produkt, fraza) }
        val openPricesJob = async {
            if (!pelny) emptyList()
            else zbierzOpenPrices(produkt)
        }

        val zebrane = mutableListOf<OfertaSklepu>()
        zebrane += rossmannJob.await().filter {
            it.cenaGrosze > 0L &&
                it.nazwaTrafienia.isNotBlank() &&
                czyCenaWSzasownymZakresie(produkt.cenaGrosze, it.cenaGrosze) &&
                ocenDopasowanie(produkt, "", it.nazwaTrafienia) >= 75
        }
        zebrane += openPricesJob.await().filter {
            it.cenaGrosze > 0L &&
                czyCenaWSzasownymZakresie(produkt.cenaGrosze, it.cenaGrosze)
        }

        val poprawne = zebrane
            .groupBy { it.sklep }
            .mapNotNull { (_, lista) -> lista.minByOrNull { it.cenaGrosze } }
            .sortedBy { it.cenaGrosze }

        if (poprawne.isEmpty()) null else RankingCen(oferty = poprawne)
    }

    private fun zbierzOpenPrices(produkt: ProduktNowosci): List<OfertaSklepu> {
        val eany = mutableListOf<String>()
        produkt.ean?.takeIf { it.length in 8..18 }?.let { eany += it }
        eany += znajdzEanyOpenFacts(produkt)
        val unikalne = eany.distinct().take(4)
        if (unikalne.isEmpty()) {
            Log.d(TAG, "OpenPrices: brak EAN dla ${produkt.nazwa.take(40)}")
            return emptyList()
        }
        for (ean in unikalne) {
            val oferty = szukajOpenPrices(ean)
            if (oferty.isNotEmpty()) {
                Log.i(
                    TAG,
                    "OpenPrices EAN $ean -> ${oferty.size} ofert " +
                        "(${oferty.map { it.sklep.etykieta }.distinct().joinToString()})"
                )
                return oferty
            }
            Log.d(TAG, "OpenPrices EAN $ean: 0 ofert PL")
        }
        return emptyList()
    }

    /** Szuka EAN w Beauty/OFF v2 / Open Prices products (preferuj 590…). */
    private fun znajdzEanyOpenFacts(produkt: ProduktNowosci): List<String> {
        val markaNorm = produkt.marka.trim()
        val tokenNazwy = produkt.nazwa.split(Regex("\\s+"))
            .map { it.trim('(', ')', ',', '.', '"', '\'') }
            .filter { t ->
                t.length >= 4 &&
                    !t.equals(markaNorm, ignoreCase = true) &&
                    t.lowercase(Locale.ROOT) !in setOf(
                        "zestaw", "nawilzajacy", "dezodorant", "prysznic", "opakowanie"
                    )
            }
            .sortedByDescending { it.length }
            .take(2)
        val frazaKrotka = (listOf(markaNorm) + tokenNazwy)
            .filter { it.isNotBlank() }
            .distinctBy { it.lowercase(Locale.ROOT) }
            .joinToString(" ")
            .take(70)
        if (frazaKrotka.length < 4) return emptyList()
        val encoded = URLEncoder.encode(frazaKrotka, Charsets.UTF_8.name())
        val markaTag = markaNorm.lowercase(Locale.ROOT)
            .replace(Regex("[^a-z0-9]+"), "-")
            .trim('-')

        // Open Prices katalog pierwszy (stabilny); Beauty/OFF jako fallback (często 503/timeout).
        val urls = buildList {
            if (markaNorm.isNotBlank()) {
                val markiWarianty = listOf(
                    markaNorm,
                    markaNorm.replace("'", "").replace("'", "")
                ).distinct()
                for (markaW in markiWarianty) {
                    val brandQ = URLEncoder.encode(markaW, Charsets.UTF_8.name())
                    for (tok in tokenNazwy.take(1)) {
                        val nameQ = URLEncoder.encode(tok, Charsets.UTF_8.name())
                        add(
                            "https://prices.openfoodfacts.org/api/v1/products" +
                                "?brands__like=$brandQ&product_name__like=$nameQ&size=15"
                        )
                    }
                }
            }
            add(
                "https://world.openbeautyfacts.org/cgi/search.pl?search_terms=$encoded" +
                    "&search_simple=1&action=process&json=1&page_size=8"
            )
            if (markaTag.length >= 3) {
                add(
                    "https://world.openfoodfacts.org/api/v2/search?brands_tags=$markaTag" +
                        "&page_size=20&fields=code,product_name,brands"
                )
            }
        }
        val kandydaci = mutableListOf<String>()
        for (url in urls) {
            val raw = pobierzTekst(url, acceptJson = true) ?: continue
            runCatching {
                val root = JSONObject(raw)
                val arr = root.optJSONArray("products")
                    ?: root.optJSONArray("items")
                    ?: return@runCatching
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val code = o.optString("code")
                        .ifBlank { o.optString("product_code") }
                        .filter { it.isDigit() }
                    if (code.length !in 8..18) continue
                    val brand = o.optString("brands").ifBlank { produkt.marka }
                    val name = o.optString("product_name")
                        .ifBlank { o.optString("name") }
                    // brands__like zwraca dużo pozycji — wymagaj sensownego dopasowania nazwy
                    if (ocenDopasowanie(produkt, brand, "$brand $name") < 45) continue
                    if (code !in kandydaci) kandydaci += code
                }
            }
            if (kandydaci.size >= 4) break
        }
        val pl = kandydaci.filter { it.startsWith("590") }
        return (pl + kandydaci.filterNot { it.startsWith("590") }).distinct()
    }

    private fun szukajOpenPrices(ean: String): List<OfertaSklepu> {
        val od = LocalDate.now().minusDays(90).toString()
        val url =
            "https://prices.openfoodfacts.org/api/v1/prices?product_code=$ean" +
                "&location__osm_address_country_code=PL&date__gte=$od&size=40&order_by=-date"
        val raw = pobierzTekst(url, acceptJson = true) ?: return emptyList()
        val out = mutableListOf<OfertaSklepu>()
        runCatching {
            val items = JSONObject(raw).optJSONArray("items") ?: return@runCatching
            for (i in 0 until items.length()) {
                val o = items.optJSONObject(i) ?: continue
                if (!o.optString("currency", "PLN").equals("PLN", ignoreCase = true) &&
                    o.optString("currency").isNotBlank()
                ) {
                    continue
                }
                val price = o.optDouble("price", Double.NaN)
                if (!price.isFinite() || price <= 0) continue
                val loc = o.optJSONObject("location")
                val osm = loc?.optString("osm_name").orEmpty()
                val sklep = mapujNazweOpenPrices(osm) ?: continue
                val grosze = Math.round(price * 100.0)
                out += OfertaSklepu(
                    sklep = sklep,
                    cenaGrosze = grosze,
                    cenaTekst = formatujGrosze(grosze),
                    nazwaTrafienia = "EAN $ean · $osm".take(120),
                    url = "https://prices.openfoodfacts.org/products/$ean"
                )
            }
        }
        return out
    }

    private fun mapujNazweOpenPrices(nazwa: String): SklepSieciowy? {
        val n = nazwa.lowercase(Locale.getDefault())
        return when {
            "biedronka" in n -> SklepSieciowy.BIEDRONKA
            "lidl" in n -> SklepSieciowy.LIDL
            "auchan" in n -> SklepSieciowy.AUCHAN
            "carrefour" in n -> SklepSieciowy.CARREFOUR
            "stokrotka" in n -> SklepSieciowy.STOKROTKA
            "kaufland" in n -> SklepSieciowy.KAUFLAND
            "rossmann" in n -> SklepSieciowy.ROSSMANN
            "hebe" in n -> SklepSieciowy.HEBE
            else -> null
        }
    }

    private fun szukajRossmann(produkt: ProduktNowosci, fraza: String): List<OfertaSklepu> {
        val zapytania = zbudujZapytaniaRossmann(produkt, fraza)
        val out = mutableListOf<OfertaSklepu>()
        for (q in zapytania) {
            val encoded = URLEncoder.encode(q, Charsets.UTF_8.name())
            val url =
                "https://www.rossmann.pl/products/v3/api/Products?pageSize=24&page=1&search=$encoded"
            val raw = pobierzTekst(url, acceptJson = true) ?: continue
            runCatching {
                val json = JSONObject(raw)
                val arr = json.optJSONObject("data")?.optJSONArray("products") ?: return@runCatching
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val brand = o.optString("brand")
                    // Wymagaj zgodnej marki — unikamy trafień „zestaw” innych marek.
                    if (
                        produkt.marka.isNotBlank() &&
                        !brand.equals(produkt.marka, ignoreCase = true) &&
                        !brand.contains(produkt.marka, ignoreCase = true)
                    ) {
                        continue
                    }
                    val caption = listOf(
                        o.optString("name"),
                        o.optString("caption"),
                        o.optString("fallbackName"),
                        o.optString("fallbackCaption")
                    ).filter { it.isNotBlank() }.joinToString(" ")
                    val nazwa = "$brand $caption".trim()
                    if (ocenDopasowanie(produkt, brand, nazwa) < 75) continue
                    val price = o.optDouble("price", Double.NaN)
                    if (!price.isFinite() || price <= 0) continue
                    val grosze = Math.round(price * 100.0)
                    out += OfertaSklepu(
                        sklep = SklepSieciowy.ROSSMANN,
                        cenaGrosze = grosze,
                        cenaTekst = formatujGrosze(grosze),
                        nazwaTrafienia = nazwa.take(120),
                        url = "https://www.rossmann.pl/szukaj?Query=$encoded"
                    )
                }
            }
            if (out.isNotEmpty()) break
        }
        return out
    }

    private fun zbudujZapytaniaRossmann(produkt: ProduktNowosci, fraza: String): List<String> {
        val stop = setOf(
            "zestaw", "plus", "żel", "zel", "pod", "prysznic", "ml", "szt"
        )
        val marka = produkt.marka.trim()
        val markaN = normalizujNazwe(marka)
        val tokeny = produkt.nazwa
            .replace(Regex("[^\\p{L}\\p{N}\\s+]"), " ")
            .split(Regex("\\s+"))
            .filter {
                it.length >= 3 &&
                    it.lowercase(Locale.getDefault()) !in stop &&
                    normalizujNazwe(it) != markaN
            }
        val lista = linkedSetOf<String>()
        if (marka.isNotBlank() && tokeny.isNotEmpty()) {
            lista += "$marka ${tokeny.first()}"
            if (tokeny.size >= 2) lista += "$marka ${tokeny[0]} ${tokeny[1]}"
        }
        lista += fraza
        // Max 2 — bez wyszukiwania samej marki (dawniej dawało obce warianty).
        return lista
            .filter {
                it.isNotBlank() &&
                    normalizujNazwe(it) != markaN
            }
            .distinct()
            .take(2)
    }

    private fun szukajLidl(produkt: ProduktNowosci, fraza: String): List<OfertaSklepu> {
        val encoded = URLEncoder.encode(fraza, Charsets.UTF_8.name())
        val url = "https://www.lidl.pl/q/search?q=$encoded"
        val html = pobierzTekst(url) ?: return emptyList()
        val oferty = mutableListOf<OfertaSklepu>()
        // Lidl bywa SPA — próbujemy typowych pól JSON.
        val pat = Regex(
            "\"(?:fullTitle|title|productName)\"\\s*:\\s*\"([^\"]{4,120})\"[\\s\\S]{0,500}?" +
                "\"(?:price|currentPrice)\"\\s*:\\s*(?:\\{\\s*\"price\"\\s*:\\s*)?([0-9]+(?:[.,][0-9]+)?)",
            RegexOption.IGNORE_CASE
        )
        for (m in pat.findAll(html)) {
            val nazwa = m.groupValues[1]
            if (ocenDopasowanie(produkt, "", nazwa) < 2) continue
            val grosze = parsujCeneDoGroszy(m.groupValues[2]) ?: continue
            oferty += OfertaSklepu(
                sklep = SklepSieciowy.LIDL,
                cenaGrosze = grosze,
                cenaTekst = formatujGrosze(grosze),
                nazwaTrafienia = nazwa.take(120),
                url = url
            )
        }
        return oferty
    }

    private fun szukajAuchan(produkt: ProduktNowosci, fraza: String): List<OfertaSklepu> {
        val encoded = URLEncoder.encode(fraza, Charsets.UTF_8.name())
        val url = "https://zakupy.auchan.pl/search?text=$encoded"
        val html = pobierzTekst(url) ?: return emptyList()
        // Często SPA — wyciągamy pary name/price z osadzonego JSON gdy są.
        val oferty = mutableListOf<OfertaSklepu>()
        val wzorce = listOf(
            Regex(
                "\"name\"\\s*:\\s*\"([^\"]{4,100})\"[\\s\\S]{0,400}?\"(?:value|price)\"\\s*:\\s*([0-9]+(?:[.,][0-9]+)?)",
                RegexOption.IGNORE_CASE
            ),
            Regex(
                "\"(?:value|price)\"\\s*:\\s*([0-9]+(?:[.,][0-9]+)?)[\\s\\S]{0,400}?\"name\"\\s*:\\s*\"([^\"]{4,100})\"",
                RegexOption.IGNORE_CASE
            )
        )
        for (w in wzorce) {
            for (m in w.findAll(html)) {
                val (nazwa, cenaRaw) = if (m.groupValues[1].any { it.isLetter() }) {
                    m.groupValues[1] to m.groupValues[2]
                } else {
                    m.groupValues[2] to m.groupValues[1]
                }
                if (ocenDopasowanie(produkt, "", nazwa) < 2) continue
                val grosze = parsujCeneDoGroszy(cenaRaw) ?: continue
                oferty += OfertaSklepu(
                    sklep = SklepSieciowy.AUCHAN,
                    cenaGrosze = grosze,
                    cenaTekst = formatujGrosze(grosze),
                    nazwaTrafienia = nazwa.take(120),
                    url = url
                )
            }
        }
        return oferty
    }

    /**
     * Skąpiec — oferty dealerów; mapujemy nazwy na sieci gdy się da.
     */
    private fun szukajSkapiecSieci(produkt: ProduktNowosci, fraza: String): List<OfertaSklepu> {
        val encoded = URLEncoder.encode(fraza, Charsets.UTF_8.name())
        val url = "https://www.skapiec.pl/szukaj/w_calym_serwisie/$encoded"
        val html = pobierzTekst(url) ?: return emptyList()

        val oferty = mutableListOf<OfertaSklepu>()
        val pat = Regex(
            "\"price\"\\s*:\\s*([0-9.]+)[\\s\\S]{0,260}?\"dealer\"\\s*:\\s*\\{\\s*\"name\"\\s*:\\s*\"([^\"]+)\"",
            RegexOption.IGNORE_CASE
        )
        for (m in pat.findAll(html)) {
            val grosze = parsujCeneDoGroszy(m.groupValues[1]) ?: continue
            val dealer = m.groupValues[2]
            val sklep = mapujDealera(dealer) ?: continue
            if (sklep !in SIECI_DOCELOWE && sklep != SklepSieciowy.ROSSMANN && sklep != SklepSieciowy.HEBE) {
                continue
            }
            if (!czyCenaWSzasownymZakresie(produkt.cenaGrosze, grosze)) continue
            oferty += OfertaSklepu(
                sklep = sklep,
                cenaGrosze = grosze,
                cenaTekst = formatujGrosze(grosze),
                nazwaTrafienia = dealer,
                url = url
            )
        }

        // Bez 4× dodatkowych requestów „+sieć” — zabijały czas na pagerze.
        return oferty
    }

    private fun mapujDealera(nazwa: String): SklepSieciowy? {
        val n = nazwa.lowercase(Locale.getDefault())
        return when {
            "biedronka" in n -> SklepSieciowy.BIEDRONKA
            "lidl" in n -> SklepSieciowy.LIDL
            "auchan" in n -> SklepSieciowy.AUCHAN
            "carrefour" in n -> SklepSieciowy.CARREFOUR
            "stokrotka" in n -> SklepSieciowy.STOKROTKA
            "kaufland" in n -> SklepSieciowy.KAUFLAND
            "rossmann" in n -> SklepSieciowy.ROSSMANN
            "hebe" in n -> SklepSieciowy.HEBE
            else -> null
        }
    }

    private fun zbudujFrazy(produkt: ProduktNowosci): String? {
        val baza = listOf(produkt.marka, produkt.nazwa)
            .filter { it.isNotBlank() }
            .joinToString(" ")
            .replace(Regex("\\s+"), " ")
            .trim()
        if (baza.length < 4) return null
        return baza.split(' ')
            .filter { it.length > 1 }
            .take(5)
            .joinToString(" ")
            .take(70)
    }

    private fun pobierzTekst(adres: String, acceptJson: Boolean = false): String? {
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL(adres).openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = true
                // API: krótki timeout — wolne hosty (OFF 503) nie mogą zjadać budżetu rankingu.
                connectTimeout = if (acceptJson) 2_500 else 1_500
                readTimeout = if (acceptJson) 3_500 else 2_000
                requestMethod = "GET"
                setRequestProperty(
                    "User-Agent",
                    if (acceptJson) {
                        "SklepUnilever/1.0 (Android; OpenPrices+OFF)"
                    } else {
                        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 " +
                            "(KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36"
                    }
                )
                setRequestProperty(
                    "Accept",
                    if (acceptJson) "application/json,text/plain,*/*"
                    else "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8"
                )
                setRequestProperty("Accept-Language", "pl-PL,pl;q=0.9")
                setRequestProperty("Accept-Encoding", "identity")
            }
            if (conn.responseCode !in 200..299) {
                Log.d(TAG, "HTTP ${conn.responseCode} ${adres.take(70)}")
                return null
            }
            val max = 1_800_000
            conn.inputStream.bufferedReader(Charsets.UTF_8).use { reader ->
                val sb = StringBuilder()
                val buf = CharArray(8 * 1024)
                var suma = 0
                while (true) {
                    val n = reader.read(buf)
                    if (n < 0) break
                    suma += n
                    if (suma > max) break
                    sb.append(buf, 0, n)
                }
                sb.toString()
            }
        } catch (e: Exception) {
            Log.d(TAG, "fetch ${e.javaClass.simpleName}")
            null
        } finally {
            conn?.disconnect()
        }
    }

    private fun czyCenaWSzasownymZakresie(cenaSklepu: Long?, cenaRynku: Long): Boolean {
        if (cenaRynku !in 50L..200_000L) return false
        if (cenaSklepu == null || cenaSklepu <= 0L) return true
        val min = (cenaSklepu * 0.4).toLong().coerceAtLeast(50L)
        val max = (cenaSklepu * 10L).coerceAtLeast(cenaSklepu + 8_000L)
        return cenaRynku in min..max
    }

    private fun normalizujNazwe(tekst: String): String {
        val bezAkcentow = java.text.Normalizer.normalize(
            tekst.lowercase(Locale.ROOT),
            java.text.Normalizer.Form.NFD
        ).replace(Regex("\\p{M}+"), "")
        return bezAkcentow
            .replace(Regex("[^a-z0-9]+"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
    }

    private fun tokenyProduktu(tekst: String): Set<String> {
        val stop = setOf(
            "dla", "oraz", "pod", "prysznic",
            "produkt", "promocja", "gratis"
        )
        return normalizujNazwe(tekst)
            .split(' ')
            .filter {
                it.length >= 3 &&
                    it !in stop &&
                    it.any(Char::isLetter)
            }
            .toSet()
    }

    private fun jednostkiProduktu(tekst: String): Set<String> {
        val tekstNorm = normalizujNazwe(tekst)
        val regex = Regex("""(\d+(?:[.,]\d+)?)\s*(ml|l|g|kg|szt|sztuk|pak|pack)\b""")

        fun normalizujIlosc(wartosc: String, jednostka: String): String {
            val liczba = wartosc.replace(',', '.').toBigDecimalOrNull()
                ?: return "$wartosc:$jednostka"
            val przelicznik = when (jednostka) {
                "l", "kg" -> java.math.BigDecimal(1000)
                else -> java.math.BigDecimal.ONE
            }
            val jednostkaBazowa = when (jednostka) {
                "l", "ml" -> "ml"
                "kg", "g" -> "g"
                else -> "szt"
            }
            return liczba.multiply(przelicznik)
                .stripTrailingZeros()
                .toPlainString() + ":" + jednostkaBazowa
        }

        return regex.findAll(tekstNorm)
            .map { normalizujIlosc(it.groupValues[1], it.groupValues[2]) }
            .toSet()
    }

    /** 0 = odrzuć; ≥75 = akceptuj (pokrycie tokenów + marka + wariant). */
    private fun ocenDopasowanie(
        produkt: ProduktNowosci,
        brand: String,
        nazwa: String
    ): Int {
        val nazwaProduktu = normalizujNazwe(produkt.nazwa)
        val nazwaOferty = normalizujNazwe(nazwa)
        if (nazwaProduktu.isBlank() || nazwaOferty.isBlank()) return 0

        val marka = normalizujNazwe(produkt.marka)
        if (marka.isNotBlank()) {
            val markaOferty = normalizujNazwe(brand)
            if (!nazwaOferty.contains(marka) && markaOferty != marka) {
                return 0
            }
        }

        val ilosciProduktu = jednostkiProduktu(produkt.nazwa)
        val ilosciOferty = jednostkiProduktu(nazwa)
        // Porównuj pojemność tylko gdy obie strony ją podają (API Rossmann często pomija ml).
        if (
            ilosciProduktu.isNotEmpty() &&
            ilosciOferty.isNotEmpty() &&
            ilosciProduktu != ilosciOferty
        ) {
            return 0
        }

        val zestawRe = Regex("""\b(zestaw|dwupak|multipak|2\s*x|3\s*x)\b""")
        if (zestawRe.containsMatchIn(nazwaProduktu) != zestawRe.containsMatchIn(nazwaOferty)) {
            return 0
        }

        val tokeny = tokenyProduktu(produkt.nazwa)
            .filterNot { it in tokenyProduktu(produkt.marka) }
            .toSet()
        if (tokeny.isEmpty()) return 0

        val zgodne = tokeny.intersect(tokenyProduktu(nazwa))
        val pokrycie = zgodne.size.toDouble() / tokeny.size.toDouble()
        // 1 mocny token (np. Africa) + marka wystarczy.
        if (tokeny.size == 1) {
            return if (zgodne.size == 1) 100 else 0
        }
        // ≥2 wspólne tokeny i sensowne pokrycie — „advanced/protection” bywa tylko w Magento.
        if (zgodne.size < 2 || pokrycie < 0.5) return 0
        return (pokrycie * 100).toInt()
    }

    private fun parsujCeneDoGroszy(raw: String): Long? {
        val cleaned = raw.replace("\\s".toRegex(), "").replace("[^\\d,.]".toRegex(), "")
        if (cleaned.isBlank()) return null
        val normalized = if (cleaned.contains(',') && cleaned.contains('.')) {
            cleaned.replace(".", "").replace(',', '.')
        } else {
            cleaned.replace(',', '.')
        }
        val number = normalized.toDoubleOrNull() ?: return null
        if (number < 0) return null
        // Skąpiec czasem podaje grosze jako 189 (bez części dziesiętnej) = 189 zł gdy > 50?
        // Trzymamy się: jeśli brak separatora i liczba całkowita < 1000 → złote.
        return if (!normalized.contains('.') && number >= 1) {
            Math.round(number * 100.0)
        } else {
            Math.round(number * 100.0)
        }
    }
}
