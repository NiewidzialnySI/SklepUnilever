import java.util.Properties
import groovy.json.JsonSlurper

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.google.services)
    alias(libs.plugins.firebase.crashlytics.plugin)
}

android {
    namespace = "shopunilever.dominik.pl"
    compileSdk {
        version = release(36)
    }

    defaultConfig {
        applicationId = "shopunilever.dominik.pl"
        minSdk = 26
        // 36 = wymog Play (2026). 34 bylby odrzucony, 37 powodowal problemy na urzadzeniach.
        targetSdk = 36
        versionCode = 43
        versionName = "1.0.42"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"

        // --- Firebase: wartosci z google-services.json -> BuildConfig ---
        // Wczesniej StaleFirebase czytal local.properties w runtime (pliku nie ma na telefonie)
        // -> crash "Brak klucza Firebase 'firebase.databaseUrl' w local.properties".
        val gsFile = file("google-services.json")
        val gs = JsonSlurper().parse(gsFile) as Map<*, *>
        val projectInfo = gs["project_info"] as Map<*, *>
        val gsProjectId = projectInfo["project_id"]?.toString().orEmpty()
        val gsProjectNumber = projectInfo["project_number"]?.toString().orEmpty()
        val gsStorageBucket = projectInfo["storage_bucket"]?.toString().orEmpty()
        val gsDatabaseUrl = projectInfo["firebase_url"]?.toString().orEmpty()
        val gsClients = gs["client"] as? List<*>
        val gsClient = (gsClients?.firstOrNull() as? Map<*, *>) ?: emptyMap<Any, Any>()
        val clientInfo = gsClient["client_info"] as? Map<*, *> ?: emptyMap<Any, Any>()
        val mobilesdkAppId = (clientInfo["mobilesdk_app_id"] as? String).orEmpty()
        val apiKeys = gsClient["api_key"] as? List<*>
        val gsApiKey = ((apiKeys?.firstOrNull() as? Map<*, *>)?.get("current_key") as? String).orEmpty()

        fun fbField(name: String, value: String) {
            buildConfigField("String", name, "\"" + value.replace("\"", "\\\"") + "\"")
        }
        fbField("FIREBASE_API_KEY", gsApiKey)
        fbField("FIREBASE_APP_ID", mobilesdkAppId)
        fbField("FIREBASE_PROJECT_ID", gsProjectId)
        fbField("FIREBASE_AUTH_DOMAIN", if (gsProjectId.isNotEmpty()) "$gsProjectId.firebaseapp.com" else "")
        fbField("FIREBASE_STORAGE_BUCKET", gsStorageBucket)
        fbField("FIREBASE_DATABASE_URL", gsDatabaseUrl)
        fbField("FIREBASE_MESSAGING_SENDER_ID", gsProjectNumber)

        buildConfigField(
            "String",
            "UPDATE_MANIFEST_URL",
            "\"https://api.github.com/repos/NiewidzialnySI/SklepUnilever/contents/update.json?ref=main\""
        )
    }

    // Sideload GitHub: cloud-upload.keystore. Play: play-upload.keystore (pass lokalnie w keystore/).
    val sideloadKeystore = rootProject.file("keystore/cloud-upload.keystore")
    val playKeystore = rootProject.file("keystore/play-upload.keystore")
    val playPassFile = rootProject.file("keystore/play-upload.pass.txt")

    // Hasła do keystore czytane z local.properties (nie commitujemy ich do GITa!)
    val propertiesFile = rootProject.file("local.properties")
    val props = Properties()
    var sideloadStorePassword: String? = null
    var sideloadKeyPassword: String? = null
    if (propertiesFile.isFile) {
        val input = propertiesFile.inputStream()
        try { props.load(input) } finally { input.close() }
        sideloadStorePassword = props.getProperty("sideload.store.password")
        sideloadKeyPassword = props.getProperty("sideload.key.password")
    }
    val playStorePassword = if (playPassFile.isFile) playPassFile.readText().trim() else ""

    signingConfigs {
        if (sideloadKeystore.isFile && sideloadStorePassword != null && sideloadKeyPassword != null) {
            create("sideloadUpload") {
                storeFile = sideloadKeystore
                storePassword = sideloadStorePassword!!
                keyAlias = "androiddebugkey"
                keyPassword = sideloadKeyPassword!!
            }
        }
        if (playKeystore.isFile && playStorePassword.isNotEmpty()) {
            create("playUpload") {
                storeFile = playKeystore
                storePassword = playStorePassword
                keyAlias = "play-upload"
                keyPassword = playStorePassword
            }
        }
    }

    // sideload = GitHub/APK. play = Google Play (bez READ_SMS / REQUEST_INSTALL).
    flavorDimensions += "distribution"
    productFlavors {
        create("sideload") {
            dimension = "distribution"
            isDefault = true
            buildConfigField("boolean", "PLAY_DISTRIBUTION", "false")
            buildConfigField("boolean", "FEATURE_SMS_INBOX", "true")
            buildConfigField("boolean", "FEATURE_SIDELOAD_UPDATE", "true")
            buildConfigField("boolean", "FEATURE_NOTIFICATION_SMS_RELAY", "false")
            if (sideloadKeystore.isFile) {
                signingConfig = signingConfigs.getByName("sideloadUpload")
            }
        }
        create("play") {
            dimension = "distribution"
            buildConfigField("boolean", "PLAY_DISTRIBUTION", "true")
            buildConfigField("boolean", "FEATURE_SMS_INBOX", "false")
            buildConfigField("boolean", "FEATURE_SIDELOAD_UPDATE", "false")
            // Play: relay kodu SMS wykrywany z powiadomien aplikacji Wiadomosci
            // (NotificationListenerService) — bez READ_SMS/RECEIVE_SMS. Publikacja
            // do RTDB następuje WYŁĄCZNIE po kliknięciu pracownika.
            buildConfigField("boolean", "FEATURE_NOTIFICATION_SMS_RELAY", "true")
            if (playKeystore.isFile && playStorePassword.isNotEmpty()) {
                signingConfig = signingConfigs.getByName("playUpload")
            }
        }
    }

    buildTypes {
        debug {
            if (sideloadKeystore.isFile) {
                signingConfig = signingConfigs.getByName("sideloadUpload")
            }
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            // WYLACZONE: optimization R8 przemianowywala klasy kotlin.text.* ->
            // IllegalAccessError: Class kotlin.text.h extended by class nn1 is inaccessible
            // (crash przy starcie FirebaseApp.<clinit> na urzadzeniach z Play).
            optimization {
                enable = false
            }
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
}

dependencies {
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.fragment.ktx)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material.icons.extended)
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.webkit)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.security.crypto)
    implementation(platform(libs.firebase.bom))
    implementation(libs.firebase.auth)
    implementation(libs.firebase.database)
    implementation(libs.firebase.messaging)
    implementation(libs.firebase.crashlytics)
    implementation(libs.kotlinx.coroutines.play.services)
    implementation(libs.androidx.work.runtime.ktx)
    implementation(libs.zxing.core)
    implementation(libs.play.services.code.scanner)
    implementation(libs.play.services.auth.api.phone)
    // Play In-App Updates WYŁĄCZNIE w flavorze play (oficjalna biblioteka Google,
    // flexible flow). W sideload aktualizacje robi AktualizacjaAplikacji (GitHub).
    add("playImplementation", libs.play.app.update)
    add("playImplementation", libs.play.app.update.ktx)
    testImplementation(libs.junit)
    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(libs.androidx.compose.ui.test.junit4)
    androidTestImplementation(libs.androidx.espresso.core)
    androidTestImplementation(libs.androidx.junit)
    debugImplementation(libs.androidx.compose.ui.test.manifest)
    debugImplementation(libs.androidx.compose.ui.tooling)
}