import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.kotlin.plugin.serialization")
}

// To sign releases with your own key, put its passwords in keystore.properties beside it. Git ignores both.
val signing = Properties().apply {
    rootProject.file("keystore.properties").takeIf { it.exists() }?.inputStream()?.use { load(it) }
}

android {
    namespace = "app.clearcast.android"
    compileSdk = 35

    defaultConfig {
        // Set by the flavor below: InkApps refuses a package name with "android" in it (Nov 27).
        minSdk = 26
        targetSdk = 34
        versionCode = 124
        versionName = "1.0.68"
        // The Kompakt's MediaTek MT6761 is ARM; this keeps Vosk's native code small.
        ndk { abiFilters += listOf("arm64-v8a", "armeabi-v7a") }
        // Where Settings › About › Report a problem posts a report: a Google Form with one paragraph question. Empty, the
        // screen says this version can't send reports. Set your own with -PreportUrl= and -PreportField=.
        buildConfigField("String", "REPORT_URL", "\"${findProperty("reportUrl")
            ?: ""}\"")
        buildConfigField("String", "REPORT_FIELD", "\"${findProperty("reportField") ?: ""}\"")
    }

    // Two builds of one app (Nov 27). InkApps refuses "android" as any part of a package name, so CompactCast is
    // app.kompakt.podcasts from 1.0.55, like app.kompakt.bible and .books. Android treats that as another app, so the
    // old ID gets one last update ("clearcast") that hands its library to the new one (Move.kt) and then steps aside.
    flavorDimensions += "id"
    productFlavors {
        create("kompakt") { dimension = "id"; applicationId = "app.kompakt.podcasts"; manifestPlaceholders["label"] = "@string/app_label" }
        // "Old Podcasts" (in the phone's language: strings_common.xml), so the two can't be mixed up while both are on the phone (the launcher cuts at about 9 letters).
        create("clearcast") { dimension = "id"; applicationId = "app.clearcast.android"; manifestPlaceholders["label"] = "@string/app_label_old" }
    }

    signingConfigs {
        create("release") {
            storeFile = rootProject.file(signing.getProperty("storeFile", "clearcast.keystore"))
            storePassword = signing.getProperty("storePassword")
            keyAlias = signing.getProperty("keyAlias", "clearcast")
            keyPassword = signing.getProperty("keyPassword")
        }
    }

    buildTypes {
        release {
            // R8 takes the app's code from 28 MB to a fraction of that, and Compose relies on its inlining for speed.
            isMinifyEnabled = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.getByName(if (signing.isEmpty) "debug" else "release")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
        // MMD's top bar and tabs build on Material 3 APIs marked experimental.
        freeCompilerArgs += listOf("-opt-in=androidx.compose.material3.ExperimentalMaterial3Api")
    }
    buildFeatures { compose = true; buildConfig = true }
    packaging { resources { excludes += "/META-INF/{AL2.0,LGPL2.1}" } }
}

dependencies {
    implementation(platform("androidx.compose:compose-bom:2024.10.01"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-core")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.core:core-ktx:1.13.1")

    // Mudita Mindful Design: E Ink components, Lato, black and white.
    implementation("com.mudita:MMD:1.0.2")

    testImplementation("junit:junit:4.13.2")
    // Android's own classes in unit tests (XML parsing, a Context for the library); nothing here ships in the app.
    testImplementation("org.robolectric:robolectric:4.13")

    implementation("androidx.media3:media3-exoplayer:1.5.1")
    implementation("androidx.media3:media3-session:1.5.1")
    implementation("androidx.work:work-runtime-ktx:2.9.1")

    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.7.3")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")

    // Scan setup QR (1.0.46): the camera only while that screen is open, and QR codes read on the phone itself
    // (ZXing, the same as Kamera Plus: no Google services, nothing sent anywhere).
    implementation("androidx.camera:camera-camera2:1.4.0")
    implementation("androidx.camera:camera-lifecycle:1.4.0")
    implementation("androidx.camera:camera-view:1.4.0")
    implementation("com.google.zxing:core:3.5.3")

    // Offline speech-to-text (no Google services).
    implementation("com.alphacephei:vosk-android:0.3.75")
    implementation("net.java.dev.jna:jna:5.13.0@aar")
}
