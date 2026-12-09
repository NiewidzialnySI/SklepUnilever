package shopunilever.dominik.pl.firebase

import shopunilever.dominik.pl.BuildConfig

/**
 * Stałe Firebase projektu sklepunilever-app (własny projekt aplikacji Sklep Unilever).
 *
 * Wartości są wstrzykiwane przy buildzie z google-services.json do BuildConfig
 * (patrz app/build.gradle.kts). NIE czytamy local.properties w runtime —
 * na telefonie ten plik nie istnieje, co powodowało crash:
 * IllegalStateException: Brak klucza Firebase 'firebase.databaseUrl'...
 */
object StaleFirebase {
    const val NAZWA_APKI = "sklepUnilever"

    val API_KEY_ANDROID: String = BuildConfig.FIREBASE_API_KEY
    val APP_ID_ANDROID: String = BuildConfig.FIREBASE_APP_ID
    val PROJECT_ID: String = BuildConfig.FIREBASE_PROJECT_ID
    val AUTH_DOMAIN: String = BuildConfig.FIREBASE_AUTH_DOMAIN
    val STORAGE_BUCKET: String = BuildConfig.FIREBASE_STORAGE_BUCKET
    val DATABASE_URL: String = BuildConfig.FIREBASE_DATABASE_URL
    val MESSAGING_SENDER_ID: String = BuildConfig.FIREBASE_MESSAGING_SENDER_ID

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
        // pc_pins removed (audit): nieużywany, 6-cyfrowy PIN dawał się brute-force'ować.
        // Aktywny jest wyłącznie PC_PAIR_CODES (8 znaków + wrap AES + PBKDF2).
        /** Kod 8 znaków z [ALFABET] → sessionId + owinięty klucz AES (PBKDF2). */
        const val PC_PAIR_CODES = "pc_pair_codes"
    }

    /** Długość kodu do wpisania na telefonie (obok skanu QR). */
    const val DLUGOSC_KODU_PC = 8
    const val PBKDF2_ITERACJE_KODU_PC = 131_072
}
