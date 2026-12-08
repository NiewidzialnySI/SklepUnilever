package shopunilever.dominik.pl.firebase

/**
 * Stałe Firebase projektu sklepunilever-app (własny projekt aplikacji Sklep Unilever).
 */
object StaleFirebase {
    const val NAZWA_APKI = "sklepUnilever"

    // Klucze Firebase MUSZĄ być w local.properties (nie commitujemy ich do GITa!).
    // W local.properties dodaj:
    // firebase.apiKey=AIzaSy...
    // firebase.appId=1:...
    // firebase.projectId=sklepunilever-app
    // firebase.databaseUrl=https://...
    // firebase.messagingSenderId=...
    private fun readFirebaseProp(key: String): String {
        val propsFile = java.io.File(System.getProperty("user.dir"), "local.properties")
        if (propsFile.isFile) {
            val props = java.util.Properties()
            propsFile.inputStream().use { props.load(it) }
            val v = props.getProperty(key)
            if (v.isNotBlank()) return v
        }
        throw IllegalStateException("Brak klucza Firebase '$key' w local.properties")
    }

    // Wszystkie wartości Firebase są wymagane i muszą być w local.properties.
    val API_KEY_ANDROID: String by lazy { readFirebaseProp("firebase.apiKey") }
    val APP_ID_ANDROID: String by lazy { readFirebaseProp("firebase.appId") }
    val PROJECT_ID: String by lazy { readFirebaseProp("firebase.projectId") }
    val AUTH_DOMAIN: String by lazy { readFirebaseProp("firebase.authDomain") }
    val STORAGE_BUCKET: String by lazy { readFirebaseProp("firebase.storageBucket") }
    val DATABASE_URL: String by lazy { readFirebaseProp("firebase.databaseUrl") }
    val MESSAGING_SENDER_ID: String by lazy { readFirebaseProp("firebase.messagingSenderId") }

    const val DLUGOSC_KODU = 8
    const val PREFIX_QR = "SKLEP-UNILEVER:"
    /** Prefiks / URL sesji logowania PC (osobny od parowania rodziny). */
    const val PREFIX_PC = "SKLEP-PC:v1:"
    const val DLUGOSC_SESJI_PC = 22
    const val ALFABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"
    /** Hosting Firebase: docs/pc-login (deploy --only hosting). */
    const val PC_LOGIN_PAGES_BASE =
        "https://sklepunilever-app.web.app/"

    object Sciezki {
        const val TRANSMITTERS = "transmitters"
        const val PAIRING_CODES = "pairing_codes"
        const val RECEIVER_SESSIONS = "receiver_sessions"
        const val ANNOUNCEMENTS = "announcements"
        const val SHIPMENTS = "shipments"
        const val SHIPMENTS_ARCHIWUM = "shipmentsArchived"
        const val NOWOSCI = "nowosci"
        const val PC_SESSIONS = "pc_sessions"
        /** @deprecated Zastąpione przez [PC_PAIR_CODES] (8 znaków + wrap AES). */
        const val PC_PINS = "pc_pins"
        /** Kod 8 znaków z [ALFABET] → sessionId + owinięty klucz AES (PBKDF2). */
        const val PC_PAIR_CODES = "pc_pair_codes"
    }

    /** Długość kodu do wpisania na telefonie (obok skanu QR). */
    const val DLUGOSC_KODU_PC = 8
    const val PBKDF2_ITERACJE_KODU_PC = 131_072
}
