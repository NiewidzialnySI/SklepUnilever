package shopunilever.dominik.pl.firebase

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.Patterns
import com.google.firebase.database.ServerValue
import kotlinx.coroutines.tasks.await
import shopunilever.dominik.pl.dane.PreferencjeParowania
import java.security.SecureRandom

/**
 * Sesje PC: QR (`#k=`) albo kod 8 znaków (PBKDF2 → odwij AES).
 * RTDB trzyma ciphertext cookies; klucz nie leży w plaincie przy kodzie.
 */
object SerwisLogowaniaPc {

    private const val TAG = "LOGGING_IN"
    /** Copilot CRYPTO: TTL 5 min. */
    private const val TTL_MS = 5L * 60L * 1000L
    private val random = SecureRandom()

    data class WynikSkanu(
        val sessionId: String,
        val kluczAes: ByteArray
    )

    private fun refSesji(context: Context, sessionId: String) =
        FirebaseSklepik.baza(context)
            .reference
            .child(StaleFirebase.Sciezki.PC_SESSIONS)
            .child(sessionId)

    fun czyEmailPoprawny(email: String): Boolean =
        email.isNotBlank() && Patterns.EMAIL_ADDRESS.matcher(email.trim()).matches()

    fun generujSessionId(): String = buildString(StaleFirebase.DLUGOSC_SESJI_PC) {
        repeat(StaleFirebase.DLUGOSC_SESJI_PC) {
            append(StaleFirebase.ALFABET[random.nextInt(StaleFirebase.ALFABET.length)])
        }
    }

    /** Link mailowy BEZ `#k` — klucz tylko z QR na ekranie PC. */
    fun urlSesji(sessionId: String): String {
        val base = StaleFirebase.PC_LOGIN_PAGES_BASE.trimEnd('/')
        return "$base/?s=$sessionId&v=2"
    }

    fun wyodrebnijSessionId(tresc: String): String? {
        val raw = tresc.trim()
        if (raw.isBlank()) return null
        when {
            raw.startsWith(StaleFirebase.PREFIX_PC) -> {
                val id = raw.removePrefix(StaleFirebase.PREFIX_PC).trim()
                return id.takeIf { poprawnyId(it) }
            }
            "s=" in raw || raw.contains("http", ignoreCase = true) -> {
                val uri = runCatching { Uri.parse(raw) }.getOrNull() ?: return null
                val id = uri.getQueryParameter("s").orEmpty()
                return id.takeIf { poprawnyId(it) }
            }
            poprawnyId(raw) -> return raw
        }
        return null
    }

    fun wyodrebnijKluczZQr(tresc: String): ByteArray? {
        val uri = runCatching { Uri.parse(tresc.trim()) }.getOrNull() ?: return null
        val frag = uri.encodedFragment ?: uri.fragment ?: return null
        return runCatching { SzyfrowanieSesjiPc.dekodujKluczBase64Url(frag) }.getOrNull()
    }

    fun parsujSkanQr(tresc: String): WynikSkanu {
        val uri = Uri.parse(tresc.trim())
        val baza = Uri.parse(StaleFirebase.PC_LOGIN_PAGES_BASE)

        val pathOk = uri.path.isNullOrBlank() ||
            uri.path == "/" ||
            uri.path == baza.path ||
            uri.path?.trimEnd('/') == baza.path?.trimEnd('/')

        require(
            uri.scheme.equals("https", ignoreCase = true) &&
                uri.host.equals(baza.host, ignoreCase = true) &&
                uri.port == -1 &&
                uri.encodedAuthority?.contains('@') == false &&
                pathOk &&
                uri.getQueryParameter("v") == "2"
        ) {
            "Nieprawidłowy adres logowania PC"
        }

        val sessionId = uri.getQueryParameter("s")
            ?.takeIf(::poprawnyId)
            ?: throw IllegalArgumentException("Nieprawidłowy identyfikator sesji")

        val fragment = uri.fragment.orEmpty()
        require(fragment.startsWith("k=")) {
            "Zeskanuj pełny QR zawierający klucz"
        }

        val klucz = SzyfrowanieSesjiPc.dekodujKluczBase64Url(fragment)
        return WynikSkanu(sessionId = sessionId, kluczAes = klucz)
    }

    private fun poprawnyId(id: String): Boolean =
        id.length in 16..40 && id.all { it in StaleFirebase.ALFABET || it.isLetterOrDigit() }

    private fun poprawnyKodPc(kod: String): Boolean {
        val k = kod.trim().uppercase()
        return k.length == StaleFirebase.DLUGOSC_KODU_PC &&
            k.all { it in StaleFirebase.ALFABET }
    }

    /**
     * Wpisanie kodu z ekranu PC (8 znaków): odczyt `pc_pair_codes` + PBKDF2 unwrap AES.
     * Jednorazowe — po sukcesie wpis kodu jest usuwany.
     */
    suspend fun polaczPoKodzie(context: Context, kodSurowy: String): WynikSkanu {
        val kod = kodSurowy.trim().uppercase()
        require(poprawnyKodPc(kod)) {
            "Wpisz ${StaleFirebase.DLUGOSC_KODU_PC}-znakowy kod z ekranu PC"
        }
        FirebaseSklepik.zalogujAnonimowo(context)
        val ref = FirebaseSklepik.baza(context).reference
            .child(StaleFirebase.Sciezki.PC_PAIR_CODES)
            .child(kod)
        val snap = ref.get().await()
        require(snap.exists()) { "Nieznany lub wygasły kod" }
        val expiresAt = snap.child("expiresAt").getValue(Long::class.java) ?: 0L
        require(expiresAt > System.currentTimeMillis()) { "Kod wygasł — na PC kliknij „Nowy kod”" }
        val sessionId = snap.child("sessionId").getValue(String::class.java).orEmpty()
        require(poprawnyId(sessionId)) { "Uszkodzony wpis kodu" }
        val salt = snap.child("salt").getValue(String::class.java).orEmpty()
        val wrap = snap.child("wrap").getValue(String::class.java).orEmpty()
        require(salt.isNotBlank() && wrap.isNotBlank()) { "Brak materiału klucza przy kodzie" }
        val klucz = SzyfrowanieSesjiPc.odwinKluczSesji(kod, sessionId, salt, wrap)
        runCatching { ref.removeValue().await() }
        return WynikSkanu(sessionId = sessionId, kluczAes = klucz)
    }

    /** Alias pod starą nazwę UI. */
    suspend fun polaczPoPinie(context: Context, pinSurowy: String): WynikSkanu =
        polaczPoKodzie(context, pinSurowy)

    suspend fun utworzSesjeZTelefonu(context: Context): String {
        FirebaseSklepik.zalogujAnonimowo(context)
        val uid = PreferencjeParowania.uid(context).ifBlank {
            FirebaseSklepik.auth(context).currentUser?.uid.orEmpty()
        }
        require(uid.isNotBlank()) { "Brak tożsamości nadajnika" }
        val sessionId = generujSessionId()
        val teraz = System.currentTimeMillis()
        refSesji(context, sessionId).setValue(
            mapOf(
                "v" to 2,
                "status" to "claimed",
                "transmitterUid" to uid,
                "createdAt" to teraz,
                "expiresAt" to teraz + TTL_MS,
                "mirror" to mapOf(
                    "etap" to "OCZEKIWANIE",
                    "status" to "Otwórz link na PC i ZESKANUJ QR z ekranu (klucz #k)",
                    "oczekujeSms" to false
                ),
                "updatedAt" to ServerValue.TIMESTAMP
            )
        ).await()
        return sessionId
    }

    suspend fun przypnijSesje(context: Context, sessionId: String) {
        FirebaseSklepik.zalogujAnonimowo(context)
        val uid = PreferencjeParowania.uid(context).ifBlank {
            FirebaseSklepik.auth(context).currentUser?.uid.orEmpty()
        }
        require(uid.isNotBlank()) { "Brak tożsamości nadajnika" }
        require(poprawnyId(sessionId)) { "Nieprawidłowy identyfikator sesji PC" }
        val ref = refSesji(context, sessionId)
        // SEC-02: brak odczytu przed claim — TTL/status egzekwują reguły RTDB przy zapisie.
        // Znajomość sessionId sama w sobie nie jest wystarczającym uprawnieniem (do domknięcia w regułach).
        // Nie nadpisuj createdAt/expiresAt/pcUid/v — reguły wymagają zachowania pierwotnych pól.
        ref.updateChildren(
            mapOf(
                "status" to "claimed",
                "transmitterUid" to uid,
                "mirror" to mapOf(
                    "etap" to "CLAIMED",
                    "status" to "Logowanie w tle (konto służbowe + SMS)…",
                    "oczekujeSms" to false
                ),
                "updatedAt" to ServerValue.TIMESTAMP
            )
        ).await()
    }

    suspend fun aktualizujMirror(
        context: Context,
        sessionId: String,
        etap: String,
        status: String,
        oczekujeSms: Boolean = false
    ) {
        if (!poprawnyId(sessionId)) return
        FirebaseSklepik.zalogujAnonimowo(context)
        val ref = refSesji(context, sessionId)
        ref.child("mirror").setValue(
            mapOf(
                "etap" to etap,
                "status" to status,
                "oczekujeSms" to oczekujeSms
            )
        ).await()
        ref.child("status").setValue("logging_in").await()
    }

    /**
     * Szyfruje cookie header kluczem z QR/PIN i publikuje TYLKO ciphertext w `payload`.
     * Kod PIN w `pc_pair_codes` jest jednorazowy (apka usuwa po claim).
     */
    suspend fun opublikujCookies(
        context: Context,
        sessionId: String,
        cookieHeader: String,
        kluczAes: ByteArray
    ) {
        require(poprawnyId(sessionId)) { "Nieprawidłowa sesja PC" }
        require(cookieHeader.isNotBlank()) { "Brak cookies Magento" }
        require(kluczAes.size == 32) { "Brak klucza AES z QR" }
        FirebaseSklepik.zalogujAnonimowo(context)

        val snap = refSesji(context, sessionId).get().await()
        require(snap.exists()) { "Sesja PC nie istnieje" }

        val expiresAt = snap.child("expiresAt").getValue(Long::class.java) ?: 0L
        require(expiresAt > System.currentTimeMillis()) { "Sesja PC wygasła" }

        require(
            snap.child("status").getValue(String::class.java)
                in setOf("claimed", "logging_in")
        ) {
            "Sesja PC nie jest gotowa"
        }

        require(
            snap.child("pcUid").getValue(String::class.java).orEmpty().isNotBlank()
        ) {
            "Brak właściciela sesji PC"
        }

        val payload = SzyfrowanieSesjiPc.zaszyfrujPayload(kluczAes, sessionId, cookieHeader)
        refSesji(context, sessionId).updateChildren(
            mapOf(
                "v" to 2,
                "status" to "ready",
                "payload" to payload,
                "mirror" to mapOf(
                    "etap" to "GOTOWE",
                    "status" to "Zalogowano — otwieram sklep na PC…",
                    "oczekujeSms" to false
                ),
                "updatedAt" to ServerValue.TIMESTAMP
            )
        ).await()
    }

    suspend fun oznaczConsumed(context: Context, sessionId: String) {
        // Audyt: bez error() — sesję consumed oznacza wyłącznie PC (po zastosowaniu
        // cookies) oraz funkcja pcApi. Tutaj tylko walidacja + no-op z logiem.
        require(sessionId.isNotBlank()) { "Brak identyfikatora sesji PC" }
        android.util.Log.w(
            TAG,
            "oznaczConsumed z aplikacji pominięte (consumed ustawia PC/pcApi)"
        )
    }

    fun otworzMailto(context: Context, email: String, sessionId: String) {
        val link = urlSesji(sessionId)
        val temat = Uri.encode("Logowanie do sklepiku Unilever (PC)")
        val cialo = Uri.encode(
            "1) Otwórz link na komputerze:\n$link\n\n" +
                "2) Na telefonie: PC → zeskanuj QR z ekranu " +
                "(sam link z maila i kod PIN nie wystarczą).\n\n" +
                "Ważne ok. 5 minut."
        )
        val intent = Intent(Intent.ACTION_SENDTO).apply {
            data = Uri.parse("mailto:${email.trim()}?subject=$temat&body=$cialo")
        }
        context.startActivity(Intent.createChooser(intent, "Wyślij link logowania PC"))
    }
}
