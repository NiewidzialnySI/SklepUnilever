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
 * AES-256-GCM dla transferu sesji PC.
 * Klucz: QR `#k=` albo odwijany z kodu 8 znaków (PBKDF2 + wrap).
 * Format enc/wrap: base64url(iv(12) || ciphertext || tag(16)).
 */
object SzyfrowanieSesjiPc {

    private const val IV_LEN = 12
    private const val TAG_BITS = 128
    private const val KEY_LEN = 32
    private const val SALT_LEN = 16
    private val random = SecureRandom()

    fun dekodujKluczBase64Url(fragmentLubK: String): ByteArray {
        var raw = fragmentLubK.trim()
        if ("k=" in raw) raw = raw.substringAfter("k=")
        if (raw.startsWith("k1.")) raw = raw.removePrefix("k1.")
        raw = raw.substringBefore('&').trim()
        val bytes = Base64.decode(raw, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
        require(bytes.size == KEY_LEN) { "Klucz sesji PC musi mieć 32 bajty" }
        return bytes
    }

    fun kodujKluczBase64Url(key: ByteArray): String {
        require(key.size == KEY_LEN)
        return Base64.encodeToString(key, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
    }

    fun generujKlucz(): ByteArray = ByteArray(KEY_LEN).also { random.nextBytes(it) }

    fun generujSol(): ByteArray = ByteArray(SALT_LEN).also { random.nextBytes(it) }

    fun dekodujBase64Url(raw: String): ByteArray =
        Base64.decode(
            raw.trim(),
            Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING
        )

    fun kodujBase64Url(bytes: ByteArray): String =
        Base64.encodeToString(bytes, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)

    /** Klucz AES-256 z kodu sesji PC (jak WhatsApp companion: PBKDF2 + short code). */
    fun kluczZKoduPc(kod: String, salt: ByteArray): ByteArray {
        val normalny = kod.trim().uppercase()
        require(normalny.length == StaleFirebase.DLUGOSC_KODU_PC) { "Kod musi mieć 8 znaków" }
        val factory = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
        val spec = PBEKeySpec(
            normalny.toCharArray(),
            salt,
            StaleFirebase.PBKDF2_ITERACJE_KODU_PC,
            KEY_LEN * 8
        )
        return factory.generateSecret(spec).encoded
    }

    /**
     * Odwija 32-bajtowy klucz sesji z wpisu `pc_pair_codes`.
     * [wrapB64] = base64url(iv || ciphertext || tag), AAD = sessionId.
     */
    fun odwinKluczSesji(
        kod: String,
        sessionId: String,
        saltB64: String,
        wrapB64: String
    ): ByteArray {
        val salt = dekodujBase64Url(saltB64)
        val wrapKey = kluczZKoduPc(kod, salt)
        val packed = dekodujBase64Url(wrapB64)
        require(packed.size > IV_LEN + 16) { "Uszkodzony wrap klucza" }
        val iv = packed.copyOfRange(0, IV_LEN)
        val rest = packed.copyOfRange(IV_LEN, packed.size)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(
            Cipher.DECRYPT_MODE,
            SecretKeySpec(wrapKey, "AES"),
            GCMParameterSpec(TAG_BITS, iv)
        )
        cipher.updateAAD(sessionId.toByteArray(Charsets.UTF_8))
        val key = cipher.doFinal(rest)
        require(key.size == KEY_LEN) { "Odzyskany klucz ma zły rozmiar" }
        return key
    }

    /**
     * @return mapa meta do RTDB: alg, enc_v, enc, aad, bytes, publishedAt
     */
    fun zaszyfrujPayload(
        klucz: ByteArray,
        sessionId: String,
        cookieHeader: String
    ): Map<String, Any> {
        require(klucz.size == KEY_LEN)
        val plainBytes = JSONObject()
            .put("v", 1)
            .put("sessionId", sessionId)
            .put("createdAt", System.currentTimeMillis())
            .put("cookies", cookieHeader)
            .toString()
            .toByteArray(Charsets.UTF_8)

        val iv = ByteArray(IV_LEN).also { random.nextBytes(it) }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(
            Cipher.ENCRYPT_MODE,
            SecretKeySpec(klucz, "AES"),
            GCMParameterSpec(TAG_BITS, iv)
        )
        cipher.updateAAD(sessionId.toByteArray(Charsets.UTF_8))
        val out = cipher.doFinal(plainBytes)
        val packed = ByteArray(iv.size + out.size)
        System.arraycopy(iv, 0, packed, 0, iv.size)
        System.arraycopy(out, 0, packed, iv.size, out.size)
        val enc = Base64.encodeToString(
            packed,
            Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING
        )
        return mapOf(
            "alg" to "AES-256-GCM",
            "enc_v" to 1,
            "enc" to enc,
            "aad" to sessionId,
            "bytes" to packed.size,
            "publishedAt" to System.currentTimeMillis()
        )
    }
}
