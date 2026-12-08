import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.google.services)
}

android {
    namespace = "shopunilever.dominik.pl"
    compileSdk {
        version = release(37)
    }

    defaultConfig {
        applicationId = "shopunilever.dominik.pl"
        minSdk = 26
        targetSdk = 37
        versionCode = 25
        versionName = "1.0.24"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"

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
            if (sideloadKeystore.isFile) {
                signingConfig = signingConfigs.getByName("sideloadUpload")
            }
        }
        create("play") {
            dimension = "distribution"
            buildConfigField("boolean", "PLAY_DISTRIBUTION", "true")
            buildConfigField("boolean", "FEATURE_SMS_INBOX", "false")
            buildConfigField("boolean", "FEATURE_SIDELOAD_UPDATE", "false")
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
            isMinifyEnabled = false
            optimization {
                enable = true
                packageScope = setOf("androidx.**", "kotlin.**", "kotlinx.**")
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
    implementation(libs.kotlinx.coroutines.play.services)
    implementation(libs.androidx.work.runtime.ktx)
    implementation(libs.zxing.core)
    implementation(libs.play.services.code.scanner)
    implementation(libs.play.services.auth.api.phone)
    testImplementation(libs.junit)
    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(libs.androidx.compose.ui.test.junit4)
    androidTestImplementation(libs.androidx.espresso.core)
    androidTestImplementation(libs.androidx.junit)
    debugImplementation(libs.androidx.compose.ui.test.manifest)
    debugImplementation(libs.androidx.compose.ui.tooling)
}