package shopunilever.dominik.pl.sklep

object StaleSklepu {
    const val URL_SKLEPU = "https://sklepfirmowyunilever.pl"

    const val URL_NOWOSCI = "$URL_SKLEPU/nowosci"

    const val URL_LOGOWANIA = "$URL_SKLEPU/access-email"
    /** Po zalogowaniu — root sklepu. `/market` na żywej stronie kończy się 404. */
    const val URL_GLOWNA = "$URL_SKLEPU/"
    @Deprecated("Używaj URL_GLOWNA — /market nie istnieje na sklepie")
    const val URL_MARKET = URL_GLOWNA
    const val HOST_SKLEPU = "sklepfirmowyunilever.pl"

    /**
     * Hosty bramki płatności sklepiku (PayU + typowe przekierowania BLIK/3DS/bank).
     * Bez tej listy WebView odcina „Zapłać” i wraca na stronę główną.
     */
    private val HOSTY_BRAMKI_PLATNOSCI = listOf(
        "payu.com",
        "payu.pl",
        "secure.payu.com",
        "przelewy24.pl",
        "p24.pl",
        "paypal.com",
        "paypal.pl",
        "tpay.com",
        "dotpay.pl",
        "imoje.pl",
        "blik.com",
        "blik.pl",
        "cardinalcommerce.com",
        "3dsecure"
    )

    /**
     * Rozbiórka URL w czystym Kotlinie (BEZ android.net.Uri).
     * Audyt/testy: android.net.Uri w unit testach JVM zwraca puste wartości,
     * przez co testy PayU failowały mimo poprawnej logiki. Czyste parsowanie
     * zachowuje tę samą semantykę: https, host, opcjonalny port tylko 443,
     * authority bez '@', ścieżka hierarchiczna.
     */
    private data class RozbiorUrl(
        val scheme: String,
        val host: String?,
        val port: Int,
        val path: String,
        val hasUserInfo: Boolean,
        val isHierarchical: Boolean
    )

    private fun rozbierzUrl(url: String): RozbiorUrl? {
        // scheme://authority[path][?query][#fragment]
        val sep = url.indexOf("://")
        if (sep <= 0) return null
        val scheme = url.substring(0, sep)
        val rest = url.substring(sep + 3)
        if (rest.isEmpty() || rest.startsWith("/")) {
            // brak authority -> niehierarchiczny dla naszych celów
            return RozbiorUrl(scheme, null, -1, rest.substringBefore('?').substringBefore('#'), false, false)
        }
        val slash = rest.indexOfAny(charArrayOf('/', '?', '#'))
        val authority = if (slash >= 0) rest.substring(0, slash) else rest
        val afterAuthority = if (slash >= 0) rest.substring(slash) else ""
        val path = afterAuthority.substringBefore('?').substringBefore('#')
        val hasUserInfo = authority.contains('@')
        val hostPort = if (hasUserInfo) authority.substringAfterLast('@') else authority
        // port (IPv6 w nawiasach obsługiwany tylko podstawowo)
        val host: String
        var port = -1
        if (hostPort.startsWith("[")) {
            val close = hostPort.indexOf(']')
            if (close < 0) return null
            host = hostPort.substring(1, close)
            if (hostPort.length > close + 1 && hostPort[close + 1] == ':') {
                port = hostPort.substring(close + 2).toIntOrNull() ?: return null
            }
        } else {
            val colon = hostPort.lastIndexOf(':')
            if (colon >= 0) {
                val p = hostPort.substring(colon + 1).toIntOrNull() ?: return null
                port = p
                host = hostPort.substring(0, colon)
            } else {
                host = hostPort
            }
        }
        if (host.isEmpty()) return null
        return RozbiorUrl(scheme, host, port, path, hasUserInfo, true)
    }

    fun czyUrlSklepu(url: String?): Boolean {
        if (url.isNullOrBlank()) return false

        return runCatching {
            val u = rozbierzUrl(url) ?: return@runCatching false

            if (!u.isHierarchical) {
                return@runCatching false
            }

            if (!u.scheme.equals("https", ignoreCase = true)) {
                return@runCatching false
            }

            val host = u.host?.lowercase()
                ?: return@runCatching false

            if (
                host != HOST_SKLEPU &&
                host != "www.$HOST_SKLEPU"
            ) {
                return@runCatching false
            }

            if (u.port != -1 && u.port != 443) {
                return@runCatching false
            }

            if (u.hasUserInfo) {
                return@runCatching false
            }

            true
        }.getOrDefault(false)
    }

    /** Zewnętrzna bramka płatności (PayU itd.) — wolno otworzyć w tym samym WebView. */
    fun czyUrlBramkiPlatnosci(url: String?): Boolean {
        if (url.isNullOrBlank()) return false

        return runCatching {
            val u = rozbierzUrl(url) ?: return@runCatching false

            if (!u.isHierarchical) {
                return@runCatching false
            }

            if (!u.scheme.equals("https", ignoreCase = true)) {
                return@runCatching false
            }

            val host = u.host?.lowercase()
                ?: return@runCatching false

            if (u.port != -1 && u.port != 443) {
                return@runCatching false
            }

            if (u.hasUserInfo) {
                return@runCatching false
            }

            if (czyUrlSklepu(url)) {
                return@runCatching false
            }

            HOSTY_BRAMKI_PLATNOSCI.any { domena ->
                host == domena ||
                    host.endsWith(".$domena")
            } ||
                host.contains("3dsecure") ||
                host.startsWith("acs.") ||
                u.path.contains("/acs/", ignoreCase = true)
        }.getOrDefault(false)
    }

    /**
     * Czy WebView może zostać na tym URL zamiast wymuszać powrót na sklep.
     * [sesjaPlatnosci] = true po wejściu w PayU, żeby przepuścić też strony banków (BLIK/przelew).
     */
    fun czyDozwolonaNawigacja(url: String?, sesjaPlatnosci: Boolean): Boolean {
        if (url.isNullOrBlank()) return true
        if (czyUrlSklepu(url)) return true
        if (czyUrlBramkiPlatnosci(url)) return true
        return sesjaPlatnosci
    }

    /** Magento po SMS: /customer/account/login?access-email=… — ekran hasła. */
    fun czyStronaHasla(url: String?): Boolean {
        val u = url?.lowercase().orEmpty()
        return u.contains("customer/account/login") ||
            (u.contains("/login") && u.contains("access-email"))
    }

    /** Bramka tożsamości (wybór metody / email / kod SMS). */
    fun czyBramkaAccess(url: String?): Boolean {
        val u = url?.lowercase().orEmpty()
        if (u.contains("customer/account/login")) return false
        return u.contains("/access") ||
            u.contains("access-email") ||
            u.contains("access-code") ||
            u.contains("validate-token-sms")
    }

    /** Strona z polem kodu SMS (żywy Magento: /validate-token-sms). */
    fun czyStronaKoduSms(url: String?): Boolean {
        val u = url?.lowercase().orEmpty()
        return u.contains("validate-token-sms") || u.contains("access-code")
    }

    fun czyGlownaSklepu(url: String?): Boolean {
        val u = url?.lowercase()?.substringBefore('?')?.trimEnd('/').orEmpty()
        return u == URL_SKLEPU.lowercase() ||
            u == "${URL_SKLEPU.lowercase()}/" ||
            u.endsWith("/access") ||
            u.endsWith("/access-email")
    }

    /** Czy URL wygląda na „martwą” stronę CMS / 404 sklepu. */
    fun czyPodejrzany404(url: String?): Boolean {
        val u = url?.lowercase().orEmpty()
        return u.contains("/market") ||
            u.contains("noroute") ||
            u.contains("page-not-found") ||
            u.contains("/404")
    }
}
