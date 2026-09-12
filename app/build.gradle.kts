plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

// The tracked source remains buildable before the Firebase console is set up.
// google-services.json is intentionally untracked and activates this plugin
// only in configured developer/release builds.
if (file("google-services.json").exists()) {
    apply(plugin = "com.google.gms.google-services")
}

android {
    namespace = "hr.bozmund.symbiote"
    compileSdk = 35

    defaultConfig {
        applicationId = "hr.bozmund.symbiote"
        minSdk = 28
        targetSdk = 35
        versionCode = 12
        versionName = "0.9.3"
        // Required for the androidTest smoke test: without it AGP defaults to
        // the legacy android.test.InstrumentationTestRunner, which does a slow
        // full-DexFile APK scan at startup (ANR on emulators) and cannot run
        // JUnit4 tests.
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            // CI signs with the keystore from repo secrets, or with the
            // committed fallback key (see .github/workflows): AGP refuses
            // unsigned release builds.
            val ksFile = System.getenv("ANDROID_KEYSTORE")
            if (ksFile != null) {
                // Only the "debug" config exists by default — create "release".
                val release = signingConfigs.findByName("release") ?: signingConfigs.create("release")
                release.apply {
                    storeFile = file(ksFile)
                    storePassword = System.getenv("ANDROID_KEYSTORE_PASSWORD")
                    keyAlias = System.getenv("ANDROID_KEY_ALIAS")
                    keyPassword = System.getenv("ANDROID_KEY_PASSWORD")
                }
                signingConfig = release
            }
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
    buildFeatures {
        compose = true
    }
}

dependencies {
    implementation(platform("androidx.compose:compose-bom:2024.11.00"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.activity:activity-compose:1.9.2")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.6")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.6")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("org.json:json:20240303")
    implementation("androidx.security:security-crypto:1.1.0-alpha06")
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("com.google.firebase:firebase-messaging:24.0.3")
    implementation("com.journeyapps:zxing-android-embedded:4.3.0")

    // JVM unit tests (gradle testReleaseUnitTest; CI runs them before every release).
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")

    // Instrumentation smoke test (runs on the emulator via
    // gradle :app:connectedDebugAndroidTest — see README).
    androidTestImplementation(platform("androidx.compose:compose-bom:2024.11.00"))
    androidTestImplementation("androidx.compose.ui:ui-test-junit4")
    debugImplementation("androidx.compose.ui:ui-test-manifest")
}
