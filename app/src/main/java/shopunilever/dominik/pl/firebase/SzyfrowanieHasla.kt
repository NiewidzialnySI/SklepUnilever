package shopunilever.dominik.pl.firebase

import android.util.Base64
import org.json.JSONObject
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * Szyfrowanie hasła sklepiku przed zapisem do Firebase RTDB (SEC-03 — audyt).
 *
 * Klucz AES-256 jest wyprowadzany z kodu parowania (8 znaków, PBKDF2-HmacSHA256,
 * 131 072 iteracji, losowa sól 16 B) — ten sam wzorzec co wrap klucza sesji PC
 * ([SzyfrowanieSesjiPc]). Plaintext to JSON {email, haslo}; format przechowywany:
 * base64url(iv(12) || ciphertext || tag(16)). AAD = UID nadajnika, więc wpis
 * podmieniony pod inny węzeł nie da się odszyfrować.
 *
 * Bezpieczeństwo opiera się na tajemnicy kodu parowania — kod znają wyłącznie
 * nadajnik i sparowane (zatwierdzone) urządzenia. Jawne hasło NIE trafia do RTDB.
 *
 * Ten sam wzorzec szyfruje krótki kod SMS w relay (osobny AAD `smsRelay:$uid`,
 * plaintext = same cyfry kodu, bez JSON-a) — patrz [szyfrujTekst]/[odszyfrujTekst].
 */
object SzyfrowanieHasla {

    private const val IV_LEN = 12
    private const val TAG_BITS = 128
    private const val KEY_LEN = 32
    private const val SALT_LEN = 16
    private const val ALG = "AES-256-GCM/PBKDF2"
    private val random = SecureRandom()

    /** Wynik szyfrowania gotowy do zapisu w węźle `credentials`. */
    data class Zaszyfrowane(
        val enc: String,
        val salt: String,
        val alg: String,
        val iter: Int
    )

    private fun kluczZKodu(kod: String, salt: ByteArray): ByteArray {
        val factory = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
        val spec = PBEKeySpec(
            kod.trim().uppercase().toCharArray(),
            salt,
            StaleFirebase.PBKDF2_ITERACJE_KODU_PC,
            KEY_LEN * 8
        )
        return factory.generateSecret(spec).encoded
    }

    private fun kodujUrl(bytes: ByteArray): String =
        Base64.encodeToString(bytes, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)

    private fun dekodujUrl(raw: String): ByteArray =
        Base64.decode(raw.trim(), Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)

    /**
     * Szyfruje parę (email, hasło) kodem parowania.
     * @param aad UID nadajnika — wiąże ciphertext z węzłem właściciela.
     */
    fun szyfruj(email: String, haslo: String, kodParowania: String, aad: String): Zaszyfrowane {
        require(kodParowania.trim().length == StaleFirebase.DLUGOSC_KODU) {
            "Kod parowania musi mieć ${StaleFirebase.DLUGOSC_KODU} znaków"
        }
        val salt = ByteArray(SALT_LEN).also { random.nextBytes(it) }
        val iv = ByteArray(IV_LEN).also { random.nextBytes(it) }
        val plain = JSONObject()
            .put("e", email)
            .put("p", haslo)
            .toString()
            .toByteArray(Charsets.UTF_8)

        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(kluczZKodu(kodParowania, salt), "AES"), GCMParameterSpec(TAG_BITS, iv))
        cipher.updateAAD(aad.toByteArray(Charsets.UTF_8))
        val out = cipher.doFinal(plain)

        val packed = ByteArray(iv.size + out.size)
        System.arraycopy(iv, 0, packed, 0, iv.size)
        System.arraycopy(out, 0, packed, iv.size, out.size)

        return Zaszyfrowane(
            enc = kodujUrl(packed),
            salt = kodujUrl(salt),
            alg = ALG,
            iter = StaleFirebase.PBKDF2_ITERACJE_KODU_PC
        )
    }

    /**
     * Odszyfrowuje parę (email, hasło).
     * @return Pair(email, hasło) albo null, gdy kod/AAD nie pasują (np. zły kod).
     */
    fun odszyfruj(encBase64Url: String, saltBase64Url: String, kodParowania: String, aad: String): Pair<String, String>? {
        return runCatching {
            val salt = dekodujUrl(saltBase64Url)
            val packed = dekodujUrl(encBase64Url)
            require(salt.size == SALT_LEN) { "Zła sól" }
            require(packed.size > IV_LEN + 16) { "Uszkodzony ciphertext" }
            val iv = packed.copyOfRange(0, IV_LEN)
            val rest = packed.copyOfRange(IV_LEN, packed.size)

            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(
                Cipher.DECRYPT_MODE,
                SecretKeySpec(kluczZKodu(kodParowania, salt), "AES"),
                GCMParameterSpec(TAG_BITS, iv)
            )
            cipher.updateAAD(aad.toByteArray(Charsets.UTF_8))
            val plain = cipher.doFinal(rest)
            val obj = JSONObject(String(plain, Charsets.UTF_8))
            obj.optString("e") to obj.optString("p")
        }.getOrNull()?.takeIf { it.second.isNotBlank() }
    }

    /**
     * Szyfruje krótki tekst (kod SMS z relay) tym samym kluczem z kodu parowania.
     * Plaintext to same cyfry kodu — bez JSON-a, żeby odbiorca mógł odszyfrować
     * niezależnie od formatu [szyfruj]. AAD caller podaje osobno (np. `smsRelay:$uid`).
     */
    fun szyfrujTekst(tekst: String, kodParowania: String, aad: String): Zaszyfrowane {
        require(kodParowania.trim().length == StaleFirebase.DLUGOSC_KODU) {
            "Kod parowania musi mieć ${StaleFirebase.DLUGOSC_KODU} znaków"
        }
        val salt = ByteArray(SALT_LEN).also { random.nextBytes(it) }
        val iv = ByteArray(IV_LEN).also { random.nextBytes(it) }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(
            Cipher.ENCRYPT_MODE,
            SecretKeySpec(kluczZKodu(kodParowania, salt), "AES"),
            GCMParameterSpec(TAG_BITS, iv)
        )
        cipher.updateAAD(aad.toByteArray(Charsets.UTF_8))
        val out = cipher.doFinal(tekst.toByteArray(Charsets.UTF_8))
        val packed = ByteArray(iv.size + out.size)
        System.arraycopy(iv, 0, packed, 0, iv.size)
        System.arraycopy(out, 0, packed, iv.size, out.size)
        return Zaszyfrowane(
            enc = kodujUrl(packed),
            salt = kodujUrl(salt),
            alg = ALG,
            iter = StaleFirebase.PBKDF2_ITERACJE_KODU_PC
        )
    }

    /** Odszyfrowuje tekst z [szyfrujTekst]; null przy złym kodzie/AAD lub uszkodzonym wpisie. */
    fun odszyfrujTekst(encBase64Url: String, saltBase64Url: String, kodParowania: String, aad: String): String? {
        return runCatching {
            val salt = dekodujUrl(saltBase64Url)
            val packed = dekodujUrl(encBase64Url)
            require(salt.size == SALT_LEN) { "Zła sól" }
            require(packed.size > IV_LEN + 16) { "Uszkodzony ciphertext" }
            val iv = packed.copyOfRange(0, IV_LEN)
            val rest = packed.copyOfRange(IV_LEN, packed.size)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(
                Cipher.DECRYPT_MODE,
                SecretKeySpec(kluczZKodu(kodParowania, salt), "AES"),
                GCMParameterSpec(TAG_BITS, iv)
            )
            cipher.updateAAD(aad.toByteArray(Charsets.UTF_8))
            String(cipher.doFinal(rest), Charsets.UTF_8)
        }.getOrNull()?.takeIf { it.isNotBlank() }
    }
}
