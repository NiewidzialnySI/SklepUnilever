package shopunilever.dominik.pl.firebase

import android.content.Context
import android.net.Uri

import com.google.firebase.database.DataSnapshot
import com.google.firebase.database.DatabaseError
import com.google.firebase.database.ServerValue
import com.google.firebase.database.ValueEventListener

import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.tasks.await

import shopunilever.dominik.pl.dane.PreferencjeNowosci
import shopunilever.dominik.pl.dane.PreferencjeOdbiorcy
import shopunilever.dominik.pl.dane.PreferencjeParowania
import shopunilever.dominik.pl.sklep.StaleSklepu

data class ProduktNowosci(
    val id: String,
    val nazwa: String,
    val marka: String,
    val cenaTekst: String,
    val cenaGrosze: Long?,
    val waluta: String,
    val obrazUrl: String,
    val produktUrl: String,
    val sku: String?,
    /** Kod EAN/GTIN z Magento, jeśli dostępny (nie zgadywany z SKU). */
    val ean: String? = null
)

data class SnapshotNowosci(
    val schemaVersion: Int = 1,
    val source: String = "MAGENTO",
    val category: String = "NOWOSCI",
    val updatedAt: Long = 0L,
    val produkty: List<ProduktNowosci> = emptyList(),
    val marki: List<String> = emptyList()
)

sealed interface StanNowosci {

    data object Ladowanie : StanNowosci

    data class Dane(
        val snapshot: SnapshotNowosci,
        val zCache: Boolean
    ) : StanNowosci

    data object BrakDanych : StanNowosci

    data class Blad(
        val komunikat: String,
        val ostatniSnapshot: SnapshotNowosci?
    ) : StanNowosci
}

object SerwisNowosci {

    const val MAX_PRODUKTOW = 200

    private const val MAX_NAZWA = 200
    private const val MAX_MARKA = 80
    private const val MAX_CENA = 40
    private const val MAX_SKU = 100
    private const val MAX_EAN = 18
    private const val MAX_URL = 2048
    private const val MAX_ID = 160

    private const val SCHEMA_VERSION = 1

    /**
     * UID węzła snapshotu Nowości.
     *
     * Rodzina/znajomi najpierw: sparowane urządzenie odbiorcy ma w prefs
     * UID pracownika (`PreferencjeOdbiorcy.uidNadajnika`). Wcześniejsza
     * kolejność (własne UID nadajnika pierwsze) powodowała, że po pierwszym
     * uruchomieniu rodziny anonimowe logowanie zapisywało jej własne UID
     * jako „nadajnika” i listener czytał pusty węzeł własnego konta →
     * ekran pokazywał „Brak produktów” mimo poprawnego snapshotu pracownika.
     */
    fun uidNadajnika(context: Context): String =
        PreferencjeOdbiorcy.uidNadajnika(context).ifBlank {
            PreferencjeParowania.uid(context)
        }

    /** Czy urządzenie jest sparowaną rodziną (ma UID pracownika w prefs odbiorcy). */
    fun czySparowanaRodzina(context: Context): Boolean =
        PreferencjeOdbiorcy.uidNadajnika(context).isNotBlank() ||
            PreferencjeOdbiorcy.czyZatwierdzony(context)

    /**
     * Odzyskuje UID pracownika z kodu parowania, gdy prefs rodziny są puste
     * albo zawierają własne UID (stary błąd zapisu sprzed poprawki).
     * Bezpieczne: pairing_codes/{kod}.transmitterUid jest publiczne dla
     * zalogowanego urządzenia, a zapis trafia wyłącznie do prefs odbiorcy.
     */
    suspend fun odswiezUidNadajnikaDlaRodziny(context: Context) {
        val tx = PreferencjeOdbiorcy.uidNadajnika(context)
        val wlasnyUid = PreferencjeOdbiorcy.uid(context)
        if (tx.isNotBlank() && tx != wlasnyUid) return
        val kod = PreferencjeOdbiorcy.kod(context).ifBlank { return }
        runCatching {
            FirebaseSklepik.zalogujAnonimowo(context)
            val pobrany = FirebaseSklepik.baza(context).reference
                .child(StaleFirebase.Sciezki.PAIRING_CODES)
                .child(PreferencjeParowania.normalizuj(kod))
                .child("transmitterUid")
                .get()
                .await()
                .getValue(String::class.java)
                .orEmpty()
            if (pobrany.isNotBlank() && pobrany != wlasnyUid) {
                PreferencjeOdbiorcy.ustawUidNadajnika(context, pobrany)
            }
        }
    }

    private fun poprawnyHost(
        adres: String,
        tylkoSklep: Boolean
    ): Boolean {
        if (adres.isBlank() || adres.length > MAX_URL) {
            return false
        }

        if (adres != adres.trim()) {
            return false
        }

        if (adres.any {
                it.isWhitespace() || it.isISOControl()
            }
        ) {
            return false
        }

        return runCatching {
            val uri = Uri.parse(adres)

            val host = uri.host?.lowercase()
                ?: return@runCatching false

            if (!uri.isHierarchical) {
                return@runCatching false
            }

            if (!uri.scheme.equals("https", true)) {
                return@runCatching false
            }

            if (uri.port != -1 && uri.port != 443) {
                return@runCatching false
            }

            if (uri.encodedAuthority?.contains('@') == true) {
                return@runCatching false
            }

            if (uri.userInfo != null) {
                return@runCatching false
            }

            if (tylkoSklep) {
                host == StaleSklepu.HOST_SKLEPU ||
                    host == "www.${StaleSklepu.HOST_SKLEPU}"
            } else {
                // Obrazy mogą pochodzić z CDN Magento.
                // Nadal wymagamy poprawnego HTTPS.
                host.isNotBlank() &&
                    !host.endsWith(".local") &&
                    host != "localhost"
            }

        }.getOrDefault(false)
    }

    fun czyPoprawnyUrlProduktu(url: String): Boolean =
        poprawnyHost(url, tylkoSklep = true)

    fun czyPoprawnyUrlObrazu(url: String): Boolean =
        url.isBlank() ||
            poprawnyHost(url, tylkoSklep = false)

    private fun walidujProdukt(
        produkt: ProduktNowosci
    ) {
        require(
            produkt.id.isNotBlank() &&
                produkt.id.length <= MAX_ID
        ) {
            "Nieprawidłowy identyfikator produktu"
        }

        require(
            produkt.nazwa.isNotBlank() &&
                produkt.nazwa.length <= MAX_NAZWA
        ) {
            "Nieprawidłowa nazwa produktu"
        }

        require(produkt.marka.length <= MAX_MARKA) {
            "Nieprawidłowa marka"
        }

        require(produkt.cenaTekst.length <= MAX_CENA) {
            "Nieprawidłowa cena"
        }

        require(
            produkt.sku == null ||
                produkt.sku.length <= MAX_SKU
        ) {
            "Nieprawidłowe SKU"
        }

        require(
            produkt.ean == null ||
                (produkt.ean.length in 8..MAX_EAN &&
                    produkt.ean.all { it.isDigit() })
        ) {
            "Nieprawidłowy EAN"
        }

        require(czyPoprawnyUrlProduktu(produkt.produktUrl)) {
            "Nieprawidłowy adres produktu"
        }

        require(czyPoprawnyUrlObrazu(produkt.obrazUrl)) {
            "Nieprawidłowy adres zdjęcia"
        }

        require(
            produkt.cenaGrosze == null ||
                produkt.cenaGrosze >= 0L
        ) {
            "Nieprawidłowa cena liczbowa"
        }

        require(
            produkt.waluta == "PLN"
        ) {
            "Nieobsługiwana waluta"
        }
    }

    private fun walidujSnapshot(
        produkty: List<ProduktNowosci>
    ) {
        require(
            produkty.isNotEmpty() &&
                produkty.size <= MAX_PRODUKTOW
        ) {
            "Snapshot musi zawierać 1–80 produktów"
        }

        produkty.forEach(::walidujProdukt)

        require(
            produkty.map { it.id }.distinct().size ==
                produkty.size
        ) {
            "Zduplikowane identyfikatory produktów"
        }
    }

    private fun produktDoMapy(
        produkt: ProduktNowosci
    ): Map<String, Any?> =
        mapOf(
            "id" to produkt.id,
            "name" to produkt.nazwa,
            "brand" to produkt.marka,
            "priceText" to produkt.cenaTekst,
            "priceMinor" to produkt.cenaGrosze,
            "currency" to produkt.waluta,
            "imageUrl" to produkt.obrazUrl,
            "productUrl" to produkt.produktUrl,
            "sku" to produkt.sku,
            "ean" to produkt.ean
        )

    private fun markiZProduktow(
        produkty: List<ProduktNowosci>
    ): List<String> =
        produkty
            .map {
                shopunilever.dominik.pl.nowosci.MarkiUnilever.rozpoznaj(
                    it.marka,
                    it.nazwa
                )
            }
            .filter { it.isNotBlank() }
            .distinctBy { it.lowercase() }
            .sortedBy { it.lowercase() }

    suspend fun publikujSnapshot(
        context: Context,
        produkty: List<ProduktNowosci>
    ) {
        walidujSnapshot(produkty)

        val uidLokalny = PreferencjeParowania.uid(context)

        require(uidLokalny.isNotBlank()) {
            "Brak tożsamości nadajnika"
        }

        val uidAuth = FirebaseSklepik.auth(context)
            .currentUser?.uid
            ?: throw IllegalStateException("Nadajnik nie jest zalogowany")

        require(uidAuth == uidLokalny) {
            "UID Firebase nie odpowiada nadajnikowi"
        }

        val marki = markiZProduktow(produkty)

        val dane = mapOf(
            "meta" to mapOf(
                "schemaVersion" to SCHEMA_VERSION,
                "source" to "MAGENTO",
                "category" to "NOWOSCI",
                "count" to produkty.size,
                "updatedAt" to ServerValue.TIMESTAMP
            ),
            "brands" to marki,
            "items" to produkty.map(::produktDoMapy)
        )

        val ref = FirebaseSklepik.baza(context)
            .reference
            .child(StaleFirebase.Sciezki.TRANSMITTERS)
            .child(uidAuth)
            .child(StaleFirebase.Sciezki.NOWOSCI)

        // Jedno zastąpienie całego snapshotu.
        // W razie błędu poprzedni snapshot pozostaje.
        ref.setValue(dane).await()
    }

    private fun odczytajProdukt(
        snapshot: DataSnapshot
    ): ProduktNowosci? {
        val id = snapshot.child("id")
            .getValue(String::class.java)
            .orEmpty()

        val nazwa = snapshot.child("name")
            .getValue(String::class.java)
            .orEmpty()

        val produktUrl = snapshot.child("productUrl")
            .getValue(String::class.java)
            .orEmpty()

        if (id.isBlank() || nazwa.isBlank()) {
            return null
        }

        if (!czyPoprawnyUrlProduktu(produktUrl)) {
            return null
        }

        val obraz = snapshot.child("imageUrl")
            .getValue(String::class.java)
            .orEmpty()

        val markaSurowa = snapshot.child("brand")
            .getValue(String::class.java)
            .orEmpty()

        return ProduktNowosci(
            id = id,
            nazwa = nazwa,
            marka = shopunilever.dominik.pl.nowosci.MarkiUnilever
                .rozpoznaj(markaSurowa, nazwa),
            cenaTekst = snapshot.child("priceText")
                .getValue(String::class.java)
                .orEmpty(),
            cenaGrosze = snapshot.child("priceMinor")
                .getValue(Long::class.java),
            waluta = snapshot.child("currency")
                .getValue(String::class.java)
                ?: "PLN",
            obrazUrl = obraz.takeIf {
                czyPoprawnyUrlObrazu(it)
            }.orEmpty(),
            produktUrl = produktUrl,
            sku = snapshot.child("sku")
                .getValue(String::class.java),
            ean = snapshot.child("ean")
                .getValue(String::class.java)
                ?.takeIf { it.all(Char::isDigit) && it.length in 8..MAX_EAN }
        )
    }

    private fun odczytajSnapshot(
        snapshot: DataSnapshot
    ): SnapshotNowosci? {
        if (!snapshot.exists()) {
            return null
        }

        val meta = snapshot.child("meta")

        val wersja = meta.child("schemaVersion")
            .getValue(Int::class.java)
            ?: return null

        if (wersja != SCHEMA_VERSION) {
            return null
        }

        val produkty = snapshot.child("items")
            .children
            .mapNotNull(::odczytajProdukt)
            .take(MAX_PRODUKTOW)
            .toList()

        if (produkty.isEmpty()) {
            return null
        }

        // Audyt: NIE odrzucaj całego snapshotu, gdy 1 produkt nie przejdzie walidacji
        // (np. zmieniony format URL w Magento). Pokazujemy poprawne produkty;
        // count ignorujemy jako źródło prawdy. Brakuje tylko, gdy żaden produkt
        // nie przeszedł walidacji (powyższy guard isEmpty).
        meta.child("count").getValue(Int::class.java)

        return SnapshotNowosci(
            schemaVersion = wersja,
            source = meta.child("source")
                .getValue(String::class.java)
                ?: "MAGENTO",
            category = meta.child("category")
                .getValue(String::class.java)
                ?: "NOWOSCI",
            updatedAt = meta.child("updatedAt")
                .getValue(Long::class.java)
                ?: 0L,
            produkty = produkty,
            marki = markiZProduktow(produkty)
        )
    }

    fun obserwuj(
        context: Context
    ): Flow<StanNowosci> = callbackFlow {

        val appContext = context.applicationContext

        // Rodzina po złej instalacji: odzyskaj UID pracownika z kodu parowania,
        // zanim wybierzemy węzeł/cache — inaczej nigdy nie trafimy we właściwy snapshot.
        odswiezUidNadajnikaDlaRodziny(appContext)

        // Audyt: na świeżej instalacji UID bywa pusty (jeszcze niezapisany),
        // a stary kod od razu kończył flow stanem BrakDanych — ekran pokazywał
        // „Brak produktów”, mimo że ekstrakcja w tle właśnie publikowała dane.
        // Zamiast tego: zaloguj anonimowo, zapisz UID i kontynuuj normalnie.
        var uid = uidNadajnika(appContext)
        if (uid.isBlank()) {
            // Audyt: bez runBlocking (blokował wątek kolekcji). Logowanie anonimowe
            // w tle korutyny flows; po sukcesie kontynuujemy normalnie.
            val uidPobrany = try {
                FirebaseSklepik.zalogujAnonimowo(appContext)
            } catch (_: Exception) {
                trySend(StanNowosci.BrakDanych)
                close()
                return@callbackFlow
            }
            uid = uidPobrany
            // Nie zapisuj własnego UID jako „nadajnika” na sparowanej rodzinie:
            // nadpisałoby to wybór UID pracownika powyżej i wrócił pusty węzeł.
            if (!czySparowanaRodzina(appContext)) {
                PreferencjeParowania.zapiszUidNadajnika(appContext, uid)
            }
        }

        val cache = PreferencjeNowosci.odczytaj(
            appContext,
            uid
        )

        if (cache != null) {
            trySend(
                StanNowosci.Dane(
                    snapshot = cache,
                    zCache = true
                )
            )
        } else {
            trySend(StanNowosci.Ladowanie)
        }

        val ref = FirebaseSklepik.baza(appContext)
            .reference
            .child(StaleFirebase.Sciezki.TRANSMITTERS)
            .child(uid)
            .child(StaleFirebase.Sciezki.NOWOSCI)

        val listener = object : ValueEventListener {

            override fun onDataChange(
                snapshot: DataSnapshot
            ) {
                val dane = odczytajSnapshot(snapshot)

                if (dane != null) {
                    PreferencjeNowosci.zapisz(
                        appContext,
                        uid,
                        dane
                    )

                    trySend(
                        StanNowosci.Dane(
                            snapshot = dane,
                            zCache = false
                        )
                    )
                } else {
                    val ostatni = PreferencjeNowosci.odczytaj(
                        appContext,
                        uid
                    )

                    if (ostatni != null) {
                        trySend(
                            StanNowosci.Blad(
                                komunikat =
                                    "Brak poprawnych danych z serwera",
                                ostatniSnapshot = ostatni
                            )
                        )
                    } else {
                        trySend(StanNowosci.BrakDanych)
                    }
                }
            }

            override fun onCancelled(
                error: DatabaseError
            ) {
                val ostatni = PreferencjeNowosci.odczytaj(
                    appContext,
                    uid
                )

                trySend(
                    StanNowosci.Blad(
                        komunikat =
                            "Nie udało się odczytać nowości",
                        ostatniSnapshot = ostatni
                    )
                )
            }
        }

        ref.addValueEventListener(listener)

        awaitClose {
            ref.removeEventListener(listener)
        }

    }.distinctUntilChanged()
}
