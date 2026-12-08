package shopunilever.dominik.pl.dane

/**
 * Aktualna sesja PC (QR/PIN) — WebView w tle szyfruje cookies; UI sklepu na telefonie ukryte.
 */
object SesjaLogowaniaPc {
    @Volatile
    var aktywnaSessionId: String? = null
        private set

    @Volatile
    var kluczAes: ByteArray? = null
        private set

    /** true = logowanie tylko pod PC (bez pokazywania sklepu na telefonie). */
    @Volatile
    var trybWTle: Boolean = false
        private set

    fun ustaw(sessionId: String?, klucz: ByteArray? = null, wTle: Boolean = true) {
        aktywnaSessionId = sessionId?.takeIf { it.isNotBlank() }
        kluczAes = klucz?.copyOf()
        trybWTle = wTle && aktywnaSessionId != null
    }

    fun wyczyść() {
        aktywnaSessionId = null
        kluczAes?.fill(0)
        kluczAes = null
        trybWTle = false
    }
}
