import java.net.InetSocketAddress
import java.net.Socket
import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("com.google.devtools.ksp")
}

// Keep the Gemini key out of source. Put GEMINI_API_KEY=... in local.properties
// (gitignored) or provide the env variable in CI before building.
val localProps = Properties().apply {
    val file = rootProject.file("local.properties")
    if (file.exists()) file.inputStream().use { load(it) }
}
val rawGeminiKey = localProps.getProperty("GEMINI_API_KEY")?.takeIf { it.isNotBlank() }
    ?: System.getenv("GEMINI_API_KEY")?.takeIf { it.isNotBlank() }
    ?: ""
val geminiApiKey = rawGeminiKey.trim()
    .replace("\\", "\\\\")
    .replace("\"", "\\\"")
    .replace("\n", "\\n")

android {
    namespace = "com.anyaagent.app"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.anyaagent.app"
        // Android 8.0 (API 26) → Android 16 (API 36). Screenshots require Android 11+;
        // older devices fall back to the accessibility tree and typed gestures.
        minSdk = 26
        targetSdk = 36
        versionCode = 12
        versionName = "5.6"
        vectorDrawables { useSupportLibrary = true }
        // Chat + automation key: optionally supplied at build time; runtime Settings keys
        // still work as a fallback when this is blank.
        buildConfigField("String", "GEMINI_API_KEY", "\"$geminiApiKey\"")
        // Phone builds ship arm64 + 32-bit ARM only; dropping x86/x86_64 removes ~23 MB
        // of unused ML Kit OCR native libraries from the APK. For the absolute smallest
        // APK use listOf("arm64-v8a") only (32-bit phones would stop installing).
        ndk {
            abiFilters += listOf("arm64-v8a", "armeabi-v7a")
            // QA emulator builds (x86_64) pass -PemulatorAbi=true; normal phone builds stay ARM-only.
            if (project.findProperty("emulatorAbi")?.toString() == "true") {
                abiFilters += "x86_64"
            }
        }
    }

    buildTypes {
        debug {
            applicationIdSuffix = ".debug"
            isMinifyEnabled = false
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }

    testOptions {
        unitTests.isIncludeAndroidResources = true
        unitTests.all {
            // Robolectric 4.14 pulls Conscrypt 2.5.2, which ships no linux-aarch64 JNI
            // library; on ARM64 hosts (Termux / ARM CI) it crashes before any test runs.
            // The BC provider is enough for these unit + Compose UI tests.
            it.systemProperty("robolectric.conscryptMode", "OFF")
            // Robolectric downloads its android-all runtime jars on first use. Maven
            // Central rate-limits shared CI runner IPs with HTTP 429, so use Google's
            // official Maven Central mirror for those fetches.
            it.systemProperty("robolectric.dependency.repo.id", "google-maven-central")
            it.systemProperty(
                "robolectric.dependency.repo.url",
                "https://maven-central.storage-download.googleapis.com/maven2"
            )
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
        buildConfig = true
    }

    packaging {
        // Compress the ML Kit OCR native libraries inside the APK (~10 MB smaller download);
        // Android extracts them once at install time.
        jniLibs {
            useLegacyPackaging = true
        }
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }

    lint {
        // Release lint-vital is skipped so :app:assembleRelease does not require a
        // multi-GB lint process; run lint separately when needed.
        checkReleaseBuilds = false
        abortOnError = false
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.16.0")
    implementation("androidx.activity:activity-compose:1.10.1")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.9.0")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.9.0")

    implementation("androidx.compose.ui:ui:1.8.2")
    implementation("androidx.compose.ui:ui-graphics:1.8.2")
    implementation("androidx.compose.ui:ui-tooling-preview:1.8.2")
    implementation("androidx.compose.foundation:foundation:1.8.2")
    implementation("androidx.compose.material3:material3:1.3.2")
    implementation("androidx.compose.material:material-icons-core:1.7.8")

    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.2")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")

    // Bundled standalone ML Kit OCR: ~a few MB, but works without Google Play Services
    // (non-GMS/Chinese ROMs) instead of failing on missing Play Services.
    implementation("com.google.mlkit:text-recognition:16.0.1")

    implementation("androidx.room:room-runtime:2.7.1")
    implementation("androidx.room:room-ktx:2.7.1")
    ksp("androidx.room:room-compiler:2.7.1")

    debugImplementation("androidx.compose.ui:ui-tooling:1.8.2")

    // Voice input uses Android's SpeechRecognizer; voice output uses
    // Android TTS or the optional online TTS providers.

    testImplementation("junit:junit:4.13.2")
    // Unit tests run on the JVM, where the android.jar org.json is a stub. The real one
    // lets the action parser be tested without a device.
    testImplementation("org.json:json:20240303")
    // Robolectric: MainActivity ko JVM par chala kar startup crash pakadne ke liye.
    testImplementation("org.robolectric:robolectric:4.14.1")
    testImplementation("androidx.test:core:1.6.1")
    testImplementation("androidx.compose.ui:ui-test-junit4:1.8.2")
    debugImplementation("androidx.compose.ui:ui-test-manifest:1.8.2")
}


// Termux devices may route dependency downloads through a local proxy. Only configure
// it when that proxy is actually listening, so offline builds do not fail on a dead port.
if (System.getenv("CI") != "true" && System.getenv("TERMUX_VERSION") != null) {
    val proxyOpen = runCatching {
        Socket().use { socket ->
            socket.connect(InetSocketAddress("127.0.0.1", 3128), 250)
            true
        }
    }.getOrDefault(false)
    if (proxyOpen) {
        tasks.withType<Test>().configureEach {
            systemProperty("http.proxyHost", "127.0.0.1")
            systemProperty("http.proxyPort", "3128")
            systemProperty("https.proxyHost", "127.0.0.1")
            systemProperty("https.proxyPort", "3128")
        }
    }
}
