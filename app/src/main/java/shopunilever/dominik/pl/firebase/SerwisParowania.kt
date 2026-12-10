package shopunilever.dominik.pl.firebase

import android.content.Context
import android.os.Build
import com.google.firebase.database.DataSnapshot
import com.google.firebase.database.DatabaseError
import com.google.firebase.database.ValueEventListener
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.tasks.await
import shopunilever.dominik.pl.dane.PreferencjeKonta
import shopunilever.dominik.pl.dane.PreferencjeOdbiorcy
import shopunilever.dominik.pl.dane.PreferencjeParowania

data class ProsbaDostepu(
    val id: String,
    val nazwaUrzadzenia: String,
    val createdAt: Long,
    val status: String
)

data class OdbiorcaPolaczony(
    val id: String,
    val nazwa: String,
    val zablokowany: Boolean,
    val autoLogowanie: Boolean = true
)

data class ProsbaLogowania(
    val id: String,
    val nazwaUrzadzenia: String,
    val createdAt: Long,
    val status: String
)

data class LogWejsciaUrzadzenia(
    val id: String,
    val deviceId: String,
    val nazwa: String,
    val ts: Long
)

data class DaneLogowaniaZdalne(
    val email: String,
    val haslo: String
)

data class PodgladPrzywracania(
    val kod: String,
    val uidNadajnika: String,
    val odbiorcy: List<OdbiorcaPolaczony>
)

/** Wpis katalogu kodów (long-press QR 10 s) — do znalezienia „swojego” po urządzeniach. */
data class WpisKataloguKodow(
    val kod: String,
    val uidNadajnika: String,
    val createdAt: Long,
    val liczbaUrzadzen: Int,
    val nazwyUrzadzen: List<String>,
    val emailNadajnika: String,
    val czyAktualny: Boolean,
    val czyMoznaPrzywrocic: Boolean
)

/** Wynik próby wejścia do sklepu z profilu rodziny. */
sealed class WynikWejsciaSklepu {
    data object MoznaWejsc : WynikWejsciaSklepu()
    data object CzekaNaAkceptacje : WynikWejsciaSklepu()
    data class Blad(val komunikat: String) : WynikWejsciaSklepu()
}

/**
 * Nadajnik (pracownik) + odbiorca (rodzina): kod, credentials, SMS relay.
 */
object SerwisParowania {

    /**
     * Kod parowania jest długoterminowy (QR u pracownika), a reguła odczytu
     * `pairing_codes/{kod}` wymaga `expiresAt > now`. Bez tego pola rodzina
     * dostaje `permission_denied` zaraz po zeskanowaniu kodu. TTL odnawiamy
     * przy każdym zapisie mirror (`zsynchronizujPodsumowanieKodu`).
     */
    private const val PAIRING_CODE_TTL_MS: Long = 30L * 24L * 60L * 60L * 1000L

    private fun wygasniecieKoduParowania(teraz: Long = System.currentTimeMillis()): Long =
        teraz + PAIRING_CODE_TTL_MS

    /** Kod z relay jest OK tylko gdy jego ts jest ściśle po momencie „Zaloguj”. */
    fun czyKodSmsNowszyNiz(tsKodu: Long, odKiedyMs: Long): Boolean =
        tsKodu > odKiedyMs

    suspend fun uruchomJakoNadajnik(context: Context): String {
        FirebaseSklepik.upewnijSie(context)
        val uid = FirebaseSklepik.zalogujAnonimowo(context)
        val istniejacy = PreferencjeParowania.kod(context)
        val kod = istniejacy.ifBlank { PreferencjeParowania.generujKod() }
        val db = FirebaseSklepik.baza(context).reference
        val email = PreferencjeKonta.email(context)

        db.child(StaleFirebase.Sciezki.TRANSMITTERS).child(uid).updateChildren(
            mapOf(
                "syncCode" to kod,
                "email" to email.ifBlank { null },
                "active" to true,
                "updatedAt" to System.currentTimeMillis(),
                "role" to "nadajnik"
            )
        ).await()

        val terazPairing = System.currentTimeMillis()
        db.child(StaleFirebase.Sciezki.PAIRING_CODES).child(kod).setValue(
            mapOf(
                "transmitterUid" to uid,
                "createdAt" to terazPairing,
                "expiresAt" to wygasniecieKoduParowania(terazPairing),
                "updatedAt" to terazPairing,
                "email" to email.ifBlank { null },
                "receiverCount" to 0,
                "receiverNames" to emptyList<String>()
            )
        ).await()

        PreferencjeParowania.zapisz(context, kod, uid)
        publikujDaneLogowania(context)
        runCatching { zsynchronizujPodsumowanieKodu(context) }
        runCatching {
            shopunilever.dominik.pl.tlo.SerwisTlaNadajnika.uruchomJesliTrzeba(context.applicationContext)
        }
        return kod
    }

    /** Maskuje nazwę urządzenia: „Sam…” → „Sa****” (katalog QR). */
    fun maskujNazweUrzadzenia(nazwa: String): String {
        val t = nazwa.trim()
        if (t.isEmpty()) return "—"
        if (t.length <= 2) return "*".repeat(t.length.coerceAtLeast(1))
        val widoczne = t.take(2)
        return widoczne + "*".repeat((t.length - 2).coerceIn(2, 10))
    }

    /**
     * Denormalizacja odbiorców na pairing_codes —
     * katalog + przejęcie kodu z innego telefonu bez odczytu cudzych credentials.
     */
    suspend fun zsynchronizujPodsumowanieKodu(context: Context) {
        FirebaseSklepik.upewnijSie(context)
        val uid = PreferencjeParowania.uid(context).ifBlank { return }
        val kod = PreferencjeParowania.kod(context).ifBlank { return }
        val baza = FirebaseSklepik.baza(context).reference
        val snap = baza
            .child(StaleFirebase.Sciezki.TRANSMITTERS)
            .child(uid)
            .child("receivers")
            .get()
            .await()
        val mapa = linkedMapOf<String, Any>()
        val nazwy = mutableListOf<String>()
        snap.children.forEach { dziecko ->
            val id = dziecko.key ?: return@forEach
            val nazwa = dziecko.child("deviceName").getValue(String::class.java)?.trim()
                ?.ifBlank { null } ?: "Urządzenie"
            nazwy.add(nazwa)
            mapa[id] = mapOf(
                "deviceName" to nazwa,
                "blocked" to (dziecko.child("blocked").getValue(Boolean::class.java) == true),
                "autoLogowanie" to (dziecko.child("autoLogowanie").getValue(Boolean::class.java) ?: true),
                "approvedAt" to (dziecko.child("approvedAt").getValue(Long::class.java) ?: 0L)
            )
        }
        nazwy.sort()
        val email = PreferencjeKonta.email(context).trim().ifBlank { null }
        val terazMirror = System.currentTimeMillis()
        val payload = mapOf(
            "transmitterUid" to uid,
            "updatedAt" to terazMirror,
            "expiresAt" to wygasniecieKoduParowania(terazMirror),
            "email" to email,
            "receiverCount" to nazwy.size,
            "receiverNames" to nazwy,
            "receivers" to mapa
        )
        // Mirror na aktualnym kodzie + wszystkich historycznych tego nadajnika.
        // Audyt: wcześniej odczytywano CAŁY węzeł pairing_codes (katalogowy odczyt) —
        // teraz iterujemy wyłącznie po lokalnej historii kodów tego nadajnika.
        baza.child(StaleFirebase.Sciezki.PAIRING_CODES).child(kod).updateChildren(payload).await()
        val historiaKodow = PreferencjeParowania.historiaDlaUid(context, uid)
            .map { it.kod }
            .filter { it != kod }
        for (inny in historiaKodow) {
            runCatching {
                baza.child(StaleFirebase.Sciezki.PAIRING_CODES).child(inny)
                    .updateChildren(payload)
                    .await()
            }
        }
    }

    /**
     * Katalog kodów — tylko kody znane temu urządzeniu (lokalna historia + aktualny).
     * Audyt bezpieczeństwa: wcześniej pobierano CAŁY węzeł `pairing_codes`
     * (wszystkie kody wszystkich użytkowników) — teraz reguły RTDB zabraniają
     * katalogowego odczytu, więc budujemy listę z historii zapisanej na telefonie.
     * Każdy wpis jest doczytywany pojedynczo po kluczu kodu.
     */
    suspend fun pobierzKatalogKodow(context: Context): List<WpisKataloguKodow> {
        FirebaseSklepik.upewnijSie(context)
        val uidAuth = FirebaseSklepik.zalogujAnonimowo(context)
        val kodAktualny = PreferencjeParowania.kod(context)
        PreferencjeParowania.zapiszUidNadajnika(context, uidAuth)
        val baza = FirebaseSklepik.baza(context).reference
        // Najpierw odśwież mirror własnego kodu (żeby katalog miał nazwy)
        runCatching { zsynchronizujPodsumowanieKodu(context) }

        // Znane kody: aktualny + historia lokalna (bez duplikatów)
        val znaneKody = LinkedHashSet<String>()
        kodAktualny.takeIf { it.isNotBlank() }?.let { znaneKody.add(it) }
        PreferencjeParowania.historia(context).forEach { znaneKody.add(it.kod) }

        // Doczytaj pojedynczo każdy znany kod (reguły pozwalają tylko na wpisy,
        // do których użytkownik ma uprawnienia: własne / sparowane / po kodzie).
        val dzieciKatalogu = znaneKody.mapNotNull { kod ->
            runCatching {
                baza.child(StaleFirebase.Sciezki.PAIRING_CODES).child(kod).get().await()
            }.getOrNull()?.takeIf { it.exists() }
        }
        val snap = object {
            val children: List<DataSnapshot> = dzieciKatalogu
        }

        val wlasneReceivers: List<OdbiorcaPolaczony> = runCatching {
            baza.child(StaleFirebase.Sciezki.TRANSMITTERS)
                .child(uidAuth)
                .child("receivers")
                .get()
                .await()
                .children
                .mapNotNull { dziecko ->
                    val id = dziecko.key ?: return@mapNotNull null
                    OdbiorcaPolaczony(
                        id = id,
                        nazwa = dziecko.child("deviceName").getValue(String::class.java) ?: "Urządzenie",
                        zablokowany = dziecko.child("blocked").getValue(Boolean::class.java) == true,
                        autoLogowanie = dziecko.child("autoLogowanie").getValue(Boolean::class.java) ?: true
                    )
                }
        }.getOrDefault(emptyList())

        return snap.children.mapNotNull { dziecko ->
            val kod = dziecko.key?.let { PreferencjeParowania.normalizuj(it) } ?: return@mapNotNull null
            if (kod.length != StaleFirebase.DLUGOSC_KODU) return@mapNotNull null
            val tx = dziecko.child("transmitterUid").getValue(String::class.java).orEmpty()
            if (tx.isBlank()) return@mapNotNull null
            val createdAt = dziecko.child("createdAt").getValue(Long::class.java) ?: 0L
            val email = dziecko.child("email").getValue(String::class.java).orEmpty()

            val nazwyZDenorm = dziecko.child("receiverNames").children.mapNotNull {
                it.getValue(String::class.java)?.trim()?.ifBlank { null }
            }.ifEmpty {
                dziecko.child("receivers").children.mapNotNull {
                    it.child("deviceName").getValue(String::class.java)?.trim()?.ifBlank { null }
                }
            }
            val countDenorm = dziecko.child("receiverCount").getValue(Int::class.java)
                ?: nazwyZDenorm.size

            val (liczba, nazwy) = if (tx == uidAuth) {
                // Ten sam nadajnik: zawsze żywe receivers (wspólne dla wszystkich jego kodów)
                val live = wlasneReceivers.map { it.nazwa }
                if (live.isNotEmpty()) live.size to live else countDenorm to nazwyZDenorm
            } else {
                countDenorm to nazwyZDenorm
            }

            WpisKataloguKodow(
                kod = kod,
                uidNadajnika = tx,
                createdAt = createdAt,
                liczbaUrzadzen = liczba,
                nazwyUrzadzen = nazwy.map { maskujNazweUrzadzenia(it) },
                emailNadajnika = email,
                czyAktualny = kod == kodAktualny,
                // Prywatna apka Dominika — każdy kod można przejąć na ten telefon
                czyMoznaPrzywrocic = true
            )
        }.sortedWith(
            compareByDescending<WpisKataloguKodow> { it.czyAktualny }
                .thenByDescending { it.liczbaUrzadzen }
                .thenByDescending { it.createdAt }
        )
    }

    /**
     * Podgląd dowolnego kodu (także z innego telefonu) — urządzenia z mirror / transmitters.
     */
    suspend fun sprawdzKodDoPrzywrocenia(
        context: Context,
        surowyKod: String
    ): PodgladPrzywracania {
        val kod = PreferencjeParowania.normalizuj(surowyKod)
        require(
            kod.length == StaleFirebase.DLUGOSC_KODU &&
                kod.all { it in StaleFirebase.ALFABET }
        ) { "Nieprawidłowy format kodu" }

        FirebaseSklepik.upewnijSie(context)
        val uidAuth = FirebaseSklepik.zalogujAnonimowo(context)
        PreferencjeParowania.zapiszUidNadajnika(context, uidAuth)

        val baza = FirebaseSklepik.baza(context).reference
        val przypisanie = baza
            .child(StaleFirebase.Sciezki.PAIRING_CODES)
            .child(kod)
            .get()
            .await()
        require(przypisanie.exists()) { "Nie znaleziono kodu w bazie" }
        val wlasciciel = przypisanie.child("transmitterUid").getValue(String::class.java)
            ?: throw IllegalStateException("Kod bez nadajnika")

        val odbiorcyZMirror = przypisanie.child("receivers").children.mapNotNull { dziecko ->
            val id = dziecko.key ?: return@mapNotNull null
            OdbiorcaPolaczony(
                id = id,
                nazwa = dziecko.child("deviceName").getValue(String::class.java) ?: "Urządzenie",
                zablokowany = dziecko.child("blocked").getValue(Boolean::class.java) == true,
                autoLogowanie = dziecko.child("autoLogowanie").getValue(Boolean::class.java) ?: true
            )
        }
        val odbiorcy = if (odbiorcyZMirror.isNotEmpty()) {
            odbiorcyZMirror
        } else if (wlasciciel == uidAuth) {
            baza.child(StaleFirebase.Sciezki.TRANSMITTERS)
                .child(uidAuth)
                .child("receivers")
                .get()
                .await()
                .children
                .mapNotNull { dziecko ->
                    val id = dziecko.key ?: return@mapNotNull null
                    OdbiorcaPolaczony(
                        id = id,
                        nazwa = dziecko.child("deviceName").getValue(String::class.java) ?: "Urządzenie",
                        zablokowany = dziecko.child("blocked").getValue(Boolean::class.java) == true,
                        autoLogowanie = dziecko.child("autoLogowanie").getValue(Boolean::class.java) ?: true
                    )
                }
        } else {
            przypisanie.child("receiverNames").children.mapIndexedNotNull { idx, n ->
                val nazwa = n.getValue(String::class.java)?.trim()?.ifBlank { null } ?: return@mapIndexedNotNull null
                OdbiorcaPolaczony(id = "n$idx", nazwa = nazwa, zablokowany = false)
            }
        }

        return PodgladPrzywracania(
            kod = kod,
            uidNadajnika = wlasciciel,
            odbiorcy = odbiorcy
        )
    }

    /**
     * Przywraca kod na tym telefonie ALBO przejmuje kod z innego smartfona:
     * kopiuje odbiorców z mirror pairing_codes → nowy nadajnik, przepina kod.
     */
    suspend fun przywrocKodParowania(context: Context, surowyKod: String): String {
        val podglad = sprawdzKodDoPrzywrocenia(context, surowyKod)
        val kod = podglad.kod
        val staryUid = podglad.uidNadajnika
        FirebaseSklepik.upewnijSie(context)
        val nowyUid = FirebaseSklepik.zalogujAnonimowo(context)
        val baza = FirebaseSklepik.baza(context).reference
        val email = PreferencjeKonta.email(context)

        if (staryUid == nowyUid) {
            baza.child(StaleFirebase.Sciezki.TRANSMITTERS).child(nowyUid).updateChildren(
                mapOf(
                    "syncCode" to kod,
                    "updatedAt" to System.currentTimeMillis(),
                    "active" to true,
                    "email" to email.ifBlank { null },
                    "role" to "nadajnik"
                )
            ).await()
        } else {
            // Przejęcie z innego telefonu — odbiorcy z mirror (lub pusta lista)
            val mirror = baza.child(StaleFirebase.Sciezki.PAIRING_CODES).child(kod).get().await()
            val receiversRef = baza.child(StaleFirebase.Sciezki.TRANSMITTERS)
                .child(nowyUid)
                .child("receivers")
            val updates = hashMapOf<String, Any?>()
            mirror.child("receivers").children.forEach { dziecko ->
                val id = dziecko.key ?: return@forEach
                updates[id] = mapOf(
                    "deviceName" to (dziecko.child("deviceName").getValue(String::class.java) ?: "Urządzenie"),
                    "blocked" to (dziecko.child("blocked").getValue(Boolean::class.java) == true),
                    "autoLogowanie" to (dziecko.child("autoLogowanie").getValue(Boolean::class.java) ?: true),
                    "approvedAt" to (dziecko.child("approvedAt").getValue(Long::class.java)
                        ?: System.currentTimeMillis())
                )
            }
            // Fallback: same-uid live copy already handled; cross-phone names-only
            if (updates.isEmpty()) {
                podglad.odbiorcy.forEach { o ->
                    if (o.id.startsWith("n")) return@forEach
                    updates[o.id] = mapOf(
                        "deviceName" to o.nazwa,
                        "blocked" to o.zablokowany,
                        "autoLogowanie" to o.autoLogowanie,
                        "approvedAt" to System.currentTimeMillis()
                    )
                }
            }
            if (updates.isNotEmpty()) {
                receiversRef.updateChildren(updates).await()
            }
            baza.child(StaleFirebase.Sciezki.TRANSMITTERS).child(nowyUid).updateChildren(
                mapOf(
                    "syncCode" to kod,
                    "updatedAt" to System.currentTimeMillis(),
                    "active" to true,
                    "email" to email.ifBlank { null },
                    "role" to "nadajnik"
                )
            ).await()
            // Stary nadajnik — oznacz nieaktywny (best-effort)
            runCatching {
                baza.child(StaleFirebase.Sciezki.TRANSMITTERS).child(staryUid).updateChildren(
                    mapOf(
                        "active" to false,
                        "updatedAt" to System.currentTimeMillis()
                    )
                ).await()
            }
        }

        val terazPrzepiecia = System.currentTimeMillis()
        baza.child(StaleFirebase.Sciezki.PAIRING_CODES).child(kod).updateChildren(
            mapOf(
                "transmitterUid" to nowyUid,
                "updatedAt" to terazPrzepiecia,
                "expiresAt" to wygasniecieKoduParowania(terazPrzepiecia),
                "email" to email.ifBlank { null }
            )
        ).await()

        PreferencjeParowania.zapisz(context, kod, nowyUid)
        runCatching { publikujDaneLogowania(context) }
        runCatching { zsynchronizujPodsumowanieKodu(context) }
        return kod
    }

    /** Rodzina: odśwież UID nadajnika z pairing_codes (po przejęciu kodu na nowy telefon). */
    suspend fun odswiezUidNadajnikaDlaOdbiorcy(context: Context) {
        val kod = PreferencjeOdbiorcy.kod(context).ifBlank { return }
        FirebaseSklepik.upewnijSie(context)
        FirebaseSklepik.zalogujAnonimowo(context)
        val tx = FirebaseSklepik.baza(context).reference
            .child(StaleFirebase.Sciezki.PAIRING_CODES)
            .child(PreferencjeParowania.normalizuj(kod))
            .child("transmitterUid")
            .get()
            .await()
            .getValue(String::class.java)
            .orEmpty()
        if (tx.isNotBlank() && tx != PreferencjeOdbiorcy.uidNadajnika(context)) {
            PreferencjeOdbiorcy.ustawUidNadajnika(context, tx)
        }
    }

    /**
     * Utrzymuje sesję Auth = UID nadajnika z preferencji.
     * Bez tego reguły RTDB blokują odczyt próśb (auth.uid musi = transmitterUid).
     * Domyślnie bez zapisu updatedAt — wcześniejszy await przy każdym wejściu w zakładkę lagował UI.
     */
    suspend fun upewnijSesjeNadajnika(
        context: Context,
        odswiezAktywnosc: Boolean = false
    ): String? {
        val kod = PreferencjeParowania.kod(context)
        if (kod.isBlank()) return null
        FirebaseSklepik.upewnijSie(context)
        val authUid = FirebaseSklepik.zalogujAnonimowo(context)
        val zapisany = PreferencjeParowania.uid(context)
        if (zapisany.isBlank() || zapisany != authUid) {
            return uruchomJakoNadajnik(context)
        }
        if (odswiezAktywnosc) {
            FirebaseSklepik.baza(context).reference
                .child(StaleFirebase.Sciezki.TRANSMITTERS)
                .child(authUid)
                .child("updatedAt")
                .setValue(System.currentTimeMillis())
                .await()
            PreferencjeParowania.zapisz(context, kod, authUid)
        }
        return authUid
    }

    suspend fun publikujDaneLogowania(context: Context) {
        val uid = PreferencjeParowania.uid(context).ifBlank { return }
        val email = PreferencjeKonta.email(context)
        val haslo = PreferencjeKonta.haslo(context)
        if (email.isBlank() || haslo.isBlank()) return
        val kod = PreferencjeParowania.kod(context)
        if (kod.isBlank()) return
        // SEC-03 (audyt): email+hasło szyfrowane AES-256-GCM kluczem z kodu parowania
        // (PBKDF2) — do RTDB trafia WYŁĄCZNIE ciphertext. Stary wpis z jawnym polem
        // "haslo" jest nadpisywany i znika po pierwszej publikacji nową wersją.
        val enc = SzyfrowanieHasla.szyfruj(email, haslo, kod, uid)
        FirebaseSklepik.baza(context).reference
            .child(StaleFirebase.Sciezki.TRANSMITTERS)
            .child(uid)
            .child("credentials")
            .setValue(
                mapOf(
                    "v" to 2,
                    "alg" to enc.alg,
                    "iter" to enc.iter,
                    "salt" to enc.salt,
                    "enc" to enc.enc,
                    "zaktualizowano" to System.currentTimeMillis(),
                    "syncCode" to kod
                )
            ).await()
    }

    /**
     * Bezpieczny relay: tylko krótkotrwały kod SMS + timestamp wiadomości, bez treści SMS.
     * Kod jest szyfrowany AES-256-GCM kluczem z kodu parowania (PBKDF2, AAD `smsRelay:$uid`)
     * — do RTDB trafia wyłącznie ciphertext; rodzina poznaje kod tylko dlatego, że zna
     * kod z QR. [otrzymanoMs] = czas SMS z telefonu pracownika — rodzina odrzuca kody
     * sprzed kliknięcia „Zaloguj”.
     */
    suspend fun publikujKodSms(
        context: Context,
        kodSms: String,
        otrzymanoMs: Long = System.currentTimeMillis()
    ) {
        // Reguła RTDB wymaga auth.uid == uid nadajnika. Po restarcie procesu
        // (odbiornik manifestowy, FGS) anonimowa sesja może być nieaktualna —
        // najpierw naprawiamy sesję do zapisanego UID, inaczej zapis pada
        // na PERMISSION_DENIED i kod nigdy nie trafia do rodziny.
        val uidSesji = upewnijSesjeNadajnika(context) ?: return
        if (!PreferencjeParowania.czyAktywne(context)) return
        val sync = PreferencjeParowania.kod(context)
        if (sync.isBlank()) return
        val enc = SzyfrowanieHasla.szyfrujTekst(kodSms, sync, "smsRelay:$uidSesji")
        val ref = FirebaseSklepik.baza(context).reference
            .child(StaleFirebase.Sciezki.TRANSMITTERS)
            .child(uidSesji)
            .child("smsRelay")
        val payload = mapOf<String, Any>(
            "v" to 2,
            "alg" to enc.alg,
            "iter" to enc.iter,
            "salt" to enc.salt,
            "enc" to enc.enc,
            "ts" to otrzymanoMs,
            "syncCode" to sync
        )
        try {
            ref.setValue(payload).await()
        } catch (_: Exception) {
            // Jednorazowa ponowna próba po odświeżeniu sesji (np. token
            // wygasł w trakcie szyfrowania) — bez pętli w nieskończoność.
            upewnijSesjeNadajnika(context)
            ref.setValue(payload).await()
        }
    }

    /**
     * Klasyfikacja odbiorców dla relay kodu SMS (Play Notification Listener):
     * - [TrybRelaySms.AUTO] — wszyscy niezablokowani odbiorcy mają otwartą
     *   kłódkę (`autoLogowanie=true`, zielona) → publikuj automatycznie.
     * - [TrybRelaySms.RECZNY] — co najmniej jeden aktywny odbiorca ma zamkniętą
     *   kłódkę → powiadomienie i decyzja pracownika. Jedna zielona kłódka
     *   nie może odblokować kodu dla odbiorcy, który wymaga potwierdzenia.
     * - [TrybRelaySms.BRAK] — brak niezablokowanych odbiorców → nie publikuj.
     * Czysta logika jest w [trybRelaySmsZListy] (testowalna na JVM).
     */
    enum class TrybRelaySms { AUTO, RECZNY, BRAK }

    /** Czysta klasyfikacja: pary (zablokowany, autoLogowanie) → tryb relay. */
    fun trybRelaySmsZListy(odbiorcy: List<Pair<Boolean, Boolean>>): TrybRelaySms {
        val aktywni = odbiorcy.filter { !it.first }
        if (aktywni.isEmpty()) return TrybRelaySms.BRAK
        return if (aktywni.all { it.second }) TrybRelaySms.AUTO else TrybRelaySms.RECZNY
    }

    /**
     * Tryb relay SMS na podstawie żywych odbiorców z RTDB.
     * Fail-closed: błąd odczytu/sesji = [TrybRelaySms.BRAK], żeby proces
     * budzony każdym SMS-em nie pisał do RTDB bez celu.
     */
    suspend fun trybRelaySms(context: Context): TrybRelaySms {
        if (!PreferencjeParowania.czyAktywne(context)) return TrybRelaySms.BRAK
        // Reguły RTDB wymagają auth.uid == uid nadajnika. Po restarcie procesu
        // (listener/odbiornik w tle) bieżąca sesja może być innym użytkownikiem
        // — najpierw naprawiamy sesję, dopiero potem czytamy receivers.
        // Wcześniej odczyt padał po cichu i kod był odrzucany mimo sparowania.
        val uid = upewnijSesjeNadajnika(context) ?: return TrybRelaySms.BRAK
        return runCatching {
            val snap = FirebaseSklepik.baza(context).reference
                .child(StaleFirebase.Sciezki.TRANSMITTERS)
                .child(uid)
                .child("receivers")
                .get()
                .await()
            trybRelaySmsZListy(
                snap.children.map { dziecko ->
                    (dziecko.child("blocked").getValue(Boolean::class.java) == true) to
                        (dziecko.child("autoLogowanie").getValue(Boolean::class.java) ?: true)
                }
            )
        }.getOrDefault(TrybRelaySms.BRAK)
    }

    /**
     * Czy nadajnik ma co najmniej jednego sparowanego, niezablokowanego
     * odbiorcę (relay ma sens tylko wtedy). Fail-closed: błąd odczytu =
     * false. Używane przez manifestowy odbiornik relay SMS (sideload).
     */
    suspend fun czyMaAktywnychOdbiorcow(context: Context): Boolean =
        trybRelaySms(context) != TrybRelaySms.BRAK

    /** Usuwa stary kod z relay — przed nowym logowaniem / startem nasłuchu. */
    suspend fun wyczyscKodSms(context: Context) {
        val uid = PreferencjeParowania.uid(context).ifBlank { return }
        if (!PreferencjeParowania.czyAktywne(context)) return
        FirebaseSklepik.baza(context).reference
            .child(StaleFirebase.Sciezki.TRANSMITTERS)
            .child(uid)
            .child("smsRelay")
            .removeValue()
            .await()
    }

    /**
     * Rodzina: zeskanuj / wpisz kod → prośba o dostęp u nadajnika.
     */
    suspend fun dolaczJakoOdbiorca(context: Context, surowyKod: String): String {
        FirebaseSklepik.upewnijSie(context)
        val kod = wyodrebnijKodZQr(surowyKod)
        require(kod.length == StaleFirebase.DLUGOSC_KODU) {
            "Kod powinien mieć ${StaleFirebase.DLUGOSC_KODU} znaków"
        }

        val uid = FirebaseSklepik.zalogujAnonimowo(context)
        val snap = FirebaseSklepik.baza(context).reference
            .child(StaleFirebase.Sciezki.PAIRING_CODES)
            .child(kod)
            .get()
            .await()
        val txUid = snap.child("transmitterUid").getValue(String::class.java)
            ?: throw IllegalStateException("Nie znaleziono kodu parowania — poproś pracownika o nowy QR")

        val nazwa = Build.MODEL.ifBlank { "Telefon rodziny" }
        FirebaseSklepik.baza(context).reference
            .child(StaleFirebase.Sciezki.TRANSMITTERS)
            .child(txUid)
            .child("accessRequests")
            .child(uid)
            .setValue(
                mapOf(
                    "deviceName" to nazwa,
                    "requesterUid" to uid,
                    "status" to "pending",
                    "createdAt" to System.currentTimeMillis(),
                    "syncCode" to kod
                )
            ).await()

        PreferencjeOdbiorcy.zapiszProsbe(context, kod, uid, txUid, nazwa)
        return kod
    }

    suspend fun pobierzDaneLogowania(context: Context): DaneLogowaniaZdalne? {
        val tx = PreferencjeOdbiorcy.uidNadajnika(context).ifBlank { return null }
        val snap = FirebaseSklepik.baza(context).reference
            .child(StaleFirebase.Sciezki.TRANSMITTERS)
            .child(tx)
            .child("credentials")
            .get()
            .await()
        // SEC-03 (audyt): nowy format v2 — ciphertext odwijany kodem parowania
        // (rodzina zna kod z QR). Stary format (jawne email/haslo) czytamy tylko
        // awaryjnie, żeby urządzenia z wersjami <30 nie straciły dostępu;
        // nadajnik z nową wersją nadpisze wpis formatem v2 przy kolejnej publikacji.
        val v = snap.child("v").getValue(Int::class.java) ?: 0
        if (v >= 2) {
            val enc = snap.child("enc").getValue(String::class.java).orEmpty()
            val salt = snap.child("salt").getValue(String::class.java).orEmpty()
            val kod = PreferencjeOdbiorcy.kod(context)
            if (enc.isBlank() || salt.isBlank() || kod.isBlank()) return null
            val para = SzyfrowanieHasla.odszyfruj(enc, salt, kod, tx) ?: return null
            if (para.first.isBlank() || para.second.isBlank()) return null
            return DaneLogowaniaZdalne(para.first, para.second)
        }
        val email = snap.child("email").getValue(String::class.java).orEmpty()
        val haslo = snap.child("haslo").getValue(String::class.java).orEmpty()
        if (email.isBlank() || haslo.isBlank()) return null
        return DaneLogowaniaZdalne(email, haslo)
    }

    suspend fun zatwierdzProsbe(context: Context, prosbaId: String) {
        val uid = PreferencjeParowania.uid(context).ifBlank { return }
        val ref = FirebaseSklepik.baza(context).reference
            .child(StaleFirebase.Sciezki.TRANSMITTERS)
            .child(uid)
        // Najpierw receivers, potem status — inaczej rodzina widzi approved bez receivers → fałszywy „revoked”
        val snap = ref.child("accessRequests").child(prosbaId).get().await()
        val nazwa = snap.child("deviceName").getValue(String::class.java) ?: "Urządzenie"
        val ts = System.currentTimeMillis()
        ref.child("receivers").child(prosbaId).setValue(
            mapOf(
                "deviceName" to nazwa,
                "approvedAt" to ts,
                "blocked" to false,
                "autoLogowanie" to true
            )
        ).await()
        ref.child("accessRequests").child(prosbaId).updateChildren(
            mapOf(
                "status" to "approved",
                "approvedAt" to ts
            )
        ).await()
        // Upewnij się, że rodzina ma świeże dane logowania
        runCatching { publikujDaneLogowania(context) }
        runCatching { zsynchronizujPodsumowanieKodu(context) }
    }

    suspend fun odrzucProsbe(context: Context, prosbaId: String) {
        val uid = PreferencjeParowania.uid(context).ifBlank { return }
        FirebaseSklepik.baza(context).reference
            .child(StaleFirebase.Sciezki.TRANSMITTERS)
            .child(uid)
            .child("accessRequests")
            .child(prosbaId)
            .updateChildren(
                mapOf(
                    "status" to "rejected",
                    "rejectedAt" to System.currentTimeMillis()
                )
            ).await()
    }

    suspend fun zmienNazweOdbiorcy(context: Context, odbiorcaId: String, nazwa: String) {
        val uid = PreferencjeParowania.uid(context).ifBlank { return }
        val czysta = nazwa.trim().ifBlank { "Urządzenie" }
        FirebaseSklepik.baza(context).reference
            .child(StaleFirebase.Sciezki.TRANSMITTERS)
            .child(uid)
            .child("receivers")
            .child(odbiorcaId)
            .child("deviceName")
            .setValue(czysta)
            .await()
        runCatching { zsynchronizujPodsumowanieKodu(context) }
    }

    suspend fun ustawAutoLogowanie(context: Context, odbiorcaId: String, wlacz: Boolean) {
        val uid = PreferencjeParowania.uid(context).ifBlank { return }
        FirebaseSklepik.baza(context).reference
            .child(StaleFirebase.Sciezki.TRANSMITTERS)
            .child(uid)
            .child("receivers")
            .child(odbiorcaId)
            .child("autoLogowanie")
            .setValue(wlacz)
            .await()
    }

    suspend fun usunOdbiorce(context: Context, odbiorcaId: String) {
        val uid = PreferencjeParowania.uid(context).ifBlank { return }
        val ref = FirebaseSklepik.baza(context).reference
            .child(StaleFirebase.Sciezki.TRANSMITTERS)
            .child(uid)
        ref.child("receivers").child(odbiorcaId).removeValue().await()
        ref.child("accessRequests").child(odbiorcaId).removeValue().await()
        ref.child("loginRequests").child(odbiorcaId).removeValue().await()
        runCatching { zsynchronizujPodsumowanieKodu(context) }
    }

    /** Nowy kod QR — kasuje wszystkie sparowane urządzenia i prośby. */
    suspend fun usunWszystkichOdbiorcow(context: Context) {
        val uid = PreferencjeParowania.uid(context).ifBlank { return }
        val ref = FirebaseSklepik.baza(context).reference
            .child(StaleFirebase.Sciezki.TRANSMITTERS)
            .child(uid)
        ref.child("receivers").removeValue().await()
        ref.child("accessRequests").removeValue().await()
        ref.child("loginRequests").removeValue().await()
        runCatching { zsynchronizujPodsumowanieKodu(context) }
    }

    /** Rodzina: zapis wejścia do sklepu (bez urządzenia pracownika). */
    suspend fun zapiszLogWejscia(context: Context) {
        val tx = PreferencjeOdbiorcy.uidNadajnika(context).ifBlank { return }
        val uid = PreferencjeOdbiorcy.uid(context).ifBlank { return }
        // Nadajnik nie loguje siebie — ta ścieżka jest tylko dla odbiorcy.
        if (PreferencjeParowania.czyAktywne(context) && PreferencjeParowania.uid(context) == uid) return
        val nazwa = PreferencjeOdbiorcy.nazwaUrzadzenia(context).ifBlank {
            Build.MODEL.ifBlank { "Urządzenie" }
        }
        FirebaseSklepik.baza(context).reference
            .child(StaleFirebase.Sciezki.TRANSMITTERS)
            .child(tx)
            .child("loginLogs")
            .push()
            .setValue(
                mapOf(
                    "deviceId" to uid,
                    "deviceName" to nazwa,
                    "ts" to System.currentTimeMillis()
                )
            ).await()
    }

    fun obserwujLogiWejsc(context: Context): Flow<List<LogWejsciaUrzadzenia>> = callbackFlow {
        val uid = PreferencjeParowania.uid(context)
        if (uid.isBlank()) {
            trySend(emptyList())
            close()
            return@callbackFlow
        }
        val ref = FirebaseSklepik.baza(context).reference
            .child(StaleFirebase.Sciezki.TRANSMITTERS)
            .child(uid)
            .child("loginLogs")
            .orderByChild("ts")
            .limitToLast(40)
        val listener = object : ValueEventListener {
            override fun onDataChange(snapshot: DataSnapshot) {
                val lista = snapshot.children.mapNotNull { dziecko ->
                    val id = dziecko.key ?: return@mapNotNull null
                    val deviceId = dziecko.child("deviceId").getValue(String::class.java).orEmpty()
                    // Pomiń ewentualne wpisy samego nadajnika
                    if (deviceId.isNotBlank() && deviceId == uid) return@mapNotNull null
                    LogWejsciaUrzadzenia(
                        id = id,
                        deviceId = deviceId,
                        nazwa = dziecko.child("deviceName").getValue(String::class.java)
                            ?: "Urządzenie",
                        ts = dziecko.child("ts").getValue(Long::class.java) ?: 0L
                    )
                }.sortedByDescending { it.ts }
                trySend(lista)
            }

            override fun onCancelled(error: DatabaseError) {
                trySend(emptyList())
            }
        }
        ref.addValueEventListener(listener)
        awaitClose { ref.removeEventListener(listener) }
    }.distinctUntilChanged()

    suspend fun wyczyscLogiWejsc(context: Context) {
        val uid = PreferencjeParowania.uid(context).ifBlank { return }
        FirebaseSklepik.baza(context).reference
            .child(StaleFirebase.Sciezki.TRANSMITTERS)
            .child(uid)
            .child("loginLogs")
            .removeValue()
            .await()
    }

    /**
     * Rodzina chce wejść do sklepu.
     * autoLogowanie=true → od razu; false → prośba do pracownika.
     */
    suspend fun przygotujWejscieDoSklepu(context: Context): WynikWejsciaSklepu {
        val tx = PreferencjeOdbiorcy.uidNadajnika(context).ifBlank {
            return WynikWejsciaSklepu.Blad("Brak połączenia z pracownikiem")
        }
        val uid = PreferencjeOdbiorcy.uid(context).ifBlank {
            return WynikWejsciaSklepu.Blad("Brak identyfikatora urządzenia")
        }
        val refOdb = FirebaseSklepik.baza(context).reference
            .child(StaleFirebase.Sciezki.TRANSMITTERS)
            .child(tx)
            .child("receivers")
            .child(uid)
        val snap = runCatching { refOdb.get().await() }.getOrNull()
            ?: return WynikWejsciaSklepu.Blad("Brak dostępu — zeskanuj nowy kod")
        if (!snap.exists() || snap.child("blocked").getValue(Boolean::class.java) == true) {
            return WynikWejsciaSklepu.Blad("Urządzenie odłączone — zeskanuj nowy kod")
        }
        val auto = snap.child("autoLogowanie").getValue(Boolean::class.java) ?: true
        if (auto) return WynikWejsciaSklepu.MoznaWejsc

        val nazwa = PreferencjeOdbiorcy.nazwaUrzadzenia(context).ifBlank {
            snap.child("deviceName").getValue(String::class.java) ?: "Urządzenie rodziny"
        }
        FirebaseSklepik.baza(context).reference
            .child(StaleFirebase.Sciezki.TRANSMITTERS)
            .child(tx)
            .child("loginRequests")
            .child(uid)
            .setValue(
                mapOf(
                    "deviceName" to nazwa,
                    "status" to "pending",
                    "createdAt" to System.currentTimeMillis()
                )
            ).await()
        return WynikWejsciaSklepu.CzekaNaAkceptacje
    }

    suspend fun zatwierdzLogowanie(context: Context, odbiorcaId: String) {
        val uid = PreferencjeParowania.uid(context).ifBlank { return }
        FirebaseSklepik.baza(context).reference
            .child(StaleFirebase.Sciezki.TRANSMITTERS)
            .child(uid)
            .child("loginRequests")
            .child(odbiorcaId)
            .updateChildren(
                mapOf(
                    "status" to "approved",
                    "approvedAt" to System.currentTimeMillis()
                )
            ).await()
        runCatching { publikujDaneLogowania(context) }
    }

    suspend fun odrzucLogowanie(context: Context, odbiorcaId: String) {
        val uid = PreferencjeParowania.uid(context).ifBlank { return }
        FirebaseSklepik.baza(context).reference
            .child(StaleFirebase.Sciezki.TRANSMITTERS)
            .child(uid)
            .child("loginRequests")
            .child(odbiorcaId)
            .updateChildren(
                mapOf(
                    "status" to "rejected",
                    "rejectedAt" to System.currentTimeMillis()
                )
            ).await()
    }

    /** Po wejściu do sklepu — jednorazowa zgoda zużyta. */
    suspend fun zuzyjZgodeLogowania(context: Context) {
        val tx = PreferencjeOdbiorcy.uidNadajnika(context).ifBlank { return }
        val uid = PreferencjeOdbiorcy.uid(context).ifBlank { return }
        FirebaseSklepik.baza(context).reference
            .child(StaleFirebase.Sciezki.TRANSMITTERS)
            .child(tx)
            .child("loginRequests")
            .child(uid)
            .removeValue()
            .await()
    }

    fun obserwujProsby(context: Context): Flow<List<ProsbaDostepu>> = callbackFlow {
        val uid = PreferencjeParowania.uid(context)
        if (uid.isBlank()) {
            trySend(emptyList())
            close()
            return@callbackFlow
        }
        val ref = FirebaseSklepik.baza(context).reference
            .child(StaleFirebase.Sciezki.TRANSMITTERS)
            .child(uid)
            .child("accessRequests")
        val listener = object : ValueEventListener {
            override fun onDataChange(snapshot: DataSnapshot) {
                val lista = snapshot.children.mapNotNull { dziecko ->
                    val id = dziecko.key ?: return@mapNotNull null
                    ProsbaDostepu(
                        id = id,
                        nazwaUrzadzenia = dziecko.child("deviceName").getValue(String::class.java)
                            ?: "Urządzenie",
                        createdAt = dziecko.child("createdAt").getValue(Long::class.java) ?: 0L,
                        status = dziecko.child("status").getValue(String::class.java) ?: "pending"
                    )
                }.sortedByDescending { it.createdAt }
                trySend(lista)
            }

            override fun onCancelled(error: DatabaseError) {
                trySend(emptyList())
            }
        }
        ref.addValueEventListener(listener)
        awaitClose { ref.removeEventListener(listener) }
    }.distinctUntilChanged()

    fun obserwujOdbiorcow(context: Context): Flow<List<OdbiorcaPolaczony>> = callbackFlow {
        val uid = PreferencjeParowania.uid(context)
        if (uid.isBlank()) {
            trySend(emptyList())
            close()
            return@callbackFlow
        }
        val ref = FirebaseSklepik.baza(context).reference
            .child(StaleFirebase.Sciezki.TRANSMITTERS)
            .child(uid)
            .child("receivers")
        val listener = object : ValueEventListener {
            override fun onDataChange(snapshot: DataSnapshot) {
                val lista = snapshot.children.mapNotNull { dziecko ->
                    val id = dziecko.key ?: return@mapNotNull null
                    OdbiorcaPolaczony(
                        id = id,
                        nazwa = dziecko.child("deviceName").getValue(String::class.java)
                            ?: dziecko.child("name").getValue(String::class.java)
                            ?: "Urządzenie",
                        zablokowany = dziecko.child("blocked").getValue(Boolean::class.java) == true,
                        autoLogowanie = dziecko.child("autoLogowanie").getValue(Boolean::class.java) ?: true
                    )
                }
                trySend(lista)
            }

            override fun onCancelled(error: DatabaseError) {
                trySend(emptyList())
            }
        }
        ref.addValueEventListener(listener)
        awaitClose { ref.removeEventListener(listener) }
    }.distinctUntilChanged()

    fun obserwujProsbyLogowania(context: Context): Flow<List<ProsbaLogowania>> = callbackFlow {
        val uid = PreferencjeParowania.uid(context)
        if (uid.isBlank()) {
            trySend(emptyList())
            close()
            return@callbackFlow
        }
        val ref = FirebaseSklepik.baza(context).reference
            .child(StaleFirebase.Sciezki.TRANSMITTERS)
            .child(uid)
            .child("loginRequests")
        val listener = object : ValueEventListener {
            override fun onDataChange(snapshot: DataSnapshot) {
                val lista = snapshot.children.mapNotNull { dziecko ->
                    val id = dziecko.key ?: return@mapNotNull null
                    ProsbaLogowania(
                        id = id,
                        nazwaUrzadzenia = dziecko.child("deviceName").getValue(String::class.java)
                            ?: "Urządzenie",
                        createdAt = dziecko.child("createdAt").getValue(Long::class.java) ?: 0L,
                        status = dziecko.child("status").getValue(String::class.java) ?: "pending"
                    )
                }.sortedByDescending { it.createdAt }
                trySend(lista)
            }

            override fun onCancelled(error: DatabaseError) {
                trySend(emptyList())
            }
        }
        ref.addValueEventListener(listener)
        awaitClose { ref.removeEventListener(listener) }
    }.distinctUntilChanged()

    /** Status prośby o logowanie (rodzina, gdy autoLogowanie=false). */
    fun obserwujStatusLogowania(context: Context): Flow<String> = callbackFlow {
        val tx = PreferencjeOdbiorcy.uidNadajnika(context)
        val uid = PreferencjeOdbiorcy.uid(context)
        if (tx.isBlank() || uid.isBlank()) {
            trySend("brak")
            close()
            return@callbackFlow
        }
        val ref = FirebaseSklepik.baza(context).reference
            .child(StaleFirebase.Sciezki.TRANSMITTERS)
            .child(tx)
            .child("loginRequests")
            .child(uid)
            .child("status")
        val listener = object : ValueEventListener {
            override fun onDataChange(snapshot: DataSnapshot) {
                trySend(snapshot.getValue(String::class.java) ?: "brak")
            }

            override fun onCancelled(error: DatabaseError) {
                trySend("brak")
            }
        }
        ref.addValueEventListener(listener)
        awaitClose { ref.removeEventListener(listener) }
    }.distinctUntilChanged()

    /**
     * Status dostępu rodziny.
     * Gdy pracownik kliknie „Odłącz”, węzły znikają — to NIE jest pending, tylko „revoked”.
     */
    fun obserwujStatusProsby(context: Context): Flow<String> = callbackFlow {
        val tx = PreferencjeOdbiorcy.uidNadajnika(context)
        val uid = PreferencjeOdbiorcy.uid(context)
        if (tx.isBlank() || uid.isBlank()) {
            trySend(PreferencjeOdbiorcy.status(context).ifBlank { "brak" })
            close()
            return@callbackFlow
        }
        val baza = FirebaseSklepik.baza(context).reference
            .child(StaleFirebase.Sciezki.TRANSMITTERS)
            .child(tx)
        val refProsba = baza.child("accessRequests").child(uid)
        val refOdbiorca = baza.child("receivers").child(uid)

        var snapProsba: DataSnapshot? = null
        var snapOdbiorca: DataSnapshot? = null
        var mamProsbe = false
        var mamOdbiorce = false

        fun przelicz() {
            if (!mamProsbe || !mamOdbiorce) return
            val prosba = snapProsba
            val odbiorca = snapOdbiorca
            val stProsby = prosba?.child("status")?.getValue(String::class.java)
            val istniejeOdbiorca = odbiorca?.exists() == true
            val zablokowany = odbiorca?.child("blocked")?.getValue(Boolean::class.java) == true

            val wynik = when {
                istniejeOdbiorca && !zablokowany -> "approved"
                istniejeOdbiorca && zablokowany -> "revoked"
                stProsby == "pending" -> "pending"
                // Race przy akceptacji: status już approved, receivers jeszcze nie — to NIE revoked
                stProsby == "approved" && !istniejeOdbiorca -> "pending"
                stProsby == "rejected" -> "rejected"
                prosba?.exists() != true -> {
                    // Usunięte przez pracownika — nie mylić z „pending”
                    val lokalny = PreferencjeOdbiorcy.status(context)
                    if (lokalny == "approved" || lokalny == "pending" || lokalny == "rejected") {
                        "revoked"
                    } else {
                        "brak"
                    }
                }
                else -> stProsby ?: "brak"
            }
            PreferencjeOdbiorcy.ustawStatus(context, wynik)
            trySend(wynik)
        }

        val listenerProsba = object : ValueEventListener {
            override fun onDataChange(snapshot: DataSnapshot) {
                snapProsba = snapshot
                mamProsbe = true
                przelicz()
            }

            override fun onCancelled(error: DatabaseError) {
                trySend(PreferencjeOdbiorcy.status(context))
            }
        }
        val listenerOdbiorca = object : ValueEventListener {
            override fun onDataChange(snapshot: DataSnapshot) {
                snapOdbiorca = snapshot
                mamOdbiorce = true
                przelicz()
            }

            override fun onCancelled(error: DatabaseError) {
                trySend(PreferencjeOdbiorcy.status(context))
            }
        }
        refProsba.addValueEventListener(listenerProsba)
        refOdbiorca.addValueEventListener(listenerOdbiorca)
        awaitClose {
            refProsba.removeEventListener(listenerProsba)
            refOdbiorca.removeEventListener(listenerOdbiorca)
        }
    }.distinctUntilChanged()

    /**
     * SMS relay z telefonu pracownika → rodzina.
     * Przyjmuje wyłącznie kody nowsze niż [odKiedyMs] (moment kliknięcia „Zaloguj do sklepu”),
     * żeby nie wciągać starego kodu po wcześniejszym logowaniu pracownika.
     */
    fun obserwujKodSms(
        context: Context,
        odKiedyMs: Long = System.currentTimeMillis()
    ): Flow<String> = callbackFlow {
        val tx = PreferencjeOdbiorcy.uidNadajnika(context)
        if (tx.isBlank()) {
            close()
            return@callbackFlow
        }
        val ref = FirebaseSklepik.baza(context).reference
            .child(StaleFirebase.Sciezki.TRANSMITTERS)
            .child(tx)
            .child("smsRelay")
        // Start od momentu „Zaloguj” — pierwszy snapshot ze starym kodem (ts <= odKiedyMs) odpada
        var ostatniTs = odKiedyMs
        val listener = object : ValueEventListener {
            override fun onDataChange(snapshot: DataSnapshot) {
                if (!snapshot.exists()) return
                // v2: kod SMS szyfrowany kodem parowania (rodzina zna go z QR).
                // Stary jawny `kod` czytamy tylko dla urządzeń sprzed tej zmiany.
                val kodZaszyfrowany = if (snapshot.child("v").getValue(Int::class.java) == 2) {
                    val kodParowania = PreferencjeOdbiorcy.kod(context)
                    val enc = snapshot.child("enc").getValue(String::class.java).orEmpty()
                    val salt = snapshot.child("salt").getValue(String::class.java).orEmpty()
                    if (kodParowania.isBlank() || enc.isBlank() || salt.isBlank()) {
                        null
                    } else {
                        SzyfrowanieHasla.odszyfrujTekst(enc, salt, kodParowania, "smsRelay:$tx")
                    }
                } else {
                    null
                }
                val kod = kodZaszyfrowany
                    ?: snapshot.child("kod").getValue(String::class.java).orEmpty()
                val ts = snapshot.child("ts").getValue(Long::class.java) ?: 0L
                val teraz = System.currentTimeMillis()
                val poprawnyWiek = ts <= teraz && ts > teraz - 300_000L
                if (
                    kod.length in 4..12 &&
                    poprawnyWiek &&
                    czyKodSmsNowszyNiz(ts, ostatniTs)
                ) {
                    ostatniTs = ts
                    trySend(kod)
                }
            }

            override fun onCancelled(error: DatabaseError) = Unit
        }
        ref.addValueEventListener(listener)
        awaitClose { ref.removeEventListener(listener) }
    }.distinctUntilChanged()

    fun wyodrebnijKodZQr(tresc: String): String {
        val raw = tresc.trim()
        val bezPrefiksu = when {
            raw.contains(':') -> raw.substringAfterLast(':')
            else -> raw
        }
        return PreferencjeParowania.normalizuj(bezPrefiksu)
            .take(StaleFirebase.DLUGOSC_KODU)
    }
}
