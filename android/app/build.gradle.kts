import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ksp)
    alias(libs.plugins.hilt)
}

// Firebase config is supplied by the project owner (see docs/android/03-FIREBASE-PLAN.md).
// The plugin is applied only when the file exists, so the project still compiles without it.
if (file("google-services.json").exists()) {
    apply(plugin = "com.google.gms.google-services")
}

// Published music sheet CSV (web: VITE_MUSIC_SHEET_CSV_URL). Taken from, in order: the MUSIC_SHEET_CSV_URL
// Gradle property or environment variable, `frost.musicSheetCsvUrl` in local.properties, then the web app's
// ../.env so both clients share one setting. Empty means the picker shows "not configured".
val musicSheetCsvUrl: String = run {
    fun fromProps(f: File, key: String): String? = if (f.exists()) Properties().apply { f.inputStream().use { load(it) } }.getProperty(key) else null
    listOf(
        findProperty("MUSIC_SHEET_CSV_URL") as String?,
        System.getenv("MUSIC_SHEET_CSV_URL"),
        fromProps(rootProject.file("local.properties"), "frost.musicSheetCsvUrl"),
        fromProps(rootProject.file("../.env"), "VITE_MUSIC_SHEET_CSV_URL"),
    ).firstOrNull { !it.isNullOrBlank() } ?: ""
}.trim().trim('"')

val keystoreProps = Properties().apply {
    val f = rootProject.file("keystore.properties")
    if (f.exists()) f.inputStream().use { load(it) }
}

android {
    namespace = "com.frostactive.aura"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.frostactive.aura"
        minSdk = 26
        targetSdk = 35
        versionCode = 1
        versionName = "1.0.0"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        vectorDrawables { useSupportLibrary = true }
        // BLE UUIDs come from frost.py / ble.ts (no hardware protocol changes).
        buildConfigField("String", "FROST_CHAR_UUID", "\"4af12345-6789-abcd-ef12-3456789abcde\"")
        buildConfigField("String", "FIRMWARE_MANIFEST_URL", "\"https://raw.githubusercontent.com/Jeevuppendra/frost-ota/refs/heads/main/version.json\"")
        buildConfigField("String", "MUSIC_SHEET_CSV_URL", "\"${musicSheetCsvUrl.replace("\\", "\\\\").replace("\"", "\\\"")}\"")
        buildConfigField("String", "AURA_AI_URL", "\"https://frost-ai-eehc.onrender.com/parse\"")
    }

    signingConfigs {
        if (keystoreProps.containsKey("storeFile")) {
            create("release") {
                storeFile = rootProject.file(keystoreProps.getProperty("storeFile"))
                storePassword = keystoreProps.getProperty("storePassword")
                keyAlias = keystoreProps.getProperty("keyAlias")
                keyPassword = keystoreProps.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        debug {
            applicationIdSuffix = ".debug"
            versionNameSuffix = "-debug"
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfigs.findByName("release")?.let { signingConfig = it }
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    packaging { resources.excludes += "/META-INF/{AL2.0,LGPL2.1}" }

    testOptions { unitTests.isReturnDefaultValues = true }
}

ksp {
    arg("room.schemaLocation", "$projectDir/schemas")
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime)
    implementation(libs.androidx.lifecycle.viewmodel)
    implementation(libs.androidx.navigation)

    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material.icons)
    debugImplementation(libs.androidx.compose.ui.tooling)

    implementation(libs.hilt.android)
    ksp(libs.hilt.compiler)
    implementation(libs.androidx.hilt.navigation)
    implementation(libs.androidx.hilt.work)
    ksp(libs.androidx.hilt.compiler)

    implementation(libs.androidx.room.runtime)
    implementation(libs.androidx.room.ktx)
    ksp(libs.androidx.room.compiler)
    implementation(libs.androidx.datastore)
    implementation(libs.androidx.work)

    implementation(platform(libs.firebase.bom))
    implementation(libs.firebase.auth)
    implementation(libs.firebase.firestore)
    implementation(libs.firebase.functions)
    implementation(libs.firebase.analytics)
    implementation(libs.androidx.credentials)
    implementation(libs.androidx.credentials.play)
    implementation(libs.googleid)

    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.kotlinx.coroutines.play)
    implementation(libs.kotlinx.serialization.json)

    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.turbine)
}
