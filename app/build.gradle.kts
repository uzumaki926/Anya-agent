import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
}

// Optional release signing loader: reads ignored root `keystore.properties` OR CI env vars
// ONLY when the keystore file exists on disk. Never commits secrets; falls back safely if missing.
val keystorePropsFile = rootProject.file("keystore.properties")
val keystoreProps = Properties().apply {
    if (keystorePropsFile.exists()) {
        keystorePropsFile.inputStream().use { load(it) }
    }
}
val releaseStorePath: String? = (keystoreProps.getProperty("storeFile")
    ?: System.getenv("RELEASE_KEYSTORE_PATH"))?.takeIf { it.isNotBlank() }
val releaseStoreFile = releaseStorePath?.let { path ->
    val f = file(path)
    if (f.exists()) f else rootProject.file(path).takeIf { it.exists() }
}
val releaseStorePassword: String? = (keystoreProps.getProperty("storePassword")
    ?: System.getenv("KEYSTORE_PASSWORD"))?.takeIf { it.isNotBlank() }
val releaseKeyAlias: String? = (keystoreProps.getProperty("keyAlias")
    ?: System.getenv("KEY_ALIAS"))?.takeIf { it.isNotBlank() }
val releaseKeyPassword: String? = (keystoreProps.getProperty("keyPassword")
    ?: System.getenv("KEY_PASSWORD")
    ?: releaseStorePassword)?.takeIf { it.isNotBlank() }
val hasReleaseSigning = releaseStoreFile != null &&
    releaseStorePassword != null &&
    releaseKeyAlias != null &&
    releaseKeyPassword != null

android {
    namespace = "com.turbospork.agent"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.turbospork.agent"
        minSdk = 30
        targetSdk = 35
        // Strictly kept on v2 — do not bump
        versionCode = 2
        versionName = "2.0.0"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        vectorDrawables {
            useSupportLibrary = true
        }
    }

    signingConfigs {
        if (hasReleaseSigning) {
            create("release") {
                storeFile = releaseStoreFile
                storePassword = releaseStorePassword
                keyAlias = releaseKeyAlias
                keyPassword = releaseKeyPassword
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
            // Safe fallback: attaches release signingConfig whenever keystore is present
            if (hasReleaseSigning) {
                signingConfig = signingConfigs.getByName("release")
            }
        }
        debug {
            isMinifyEnabled = false
            applicationIdSuffix = ""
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
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }

    testOptions {
        unitTests.isReturnDefaultValues = true
    }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.navigation.compose)

    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material.icons.core)

    implementation(libs.okhttp)
    implementation(libs.kotlinx.coroutines.android)

    debugImplementation(libs.androidx.compose.ui.tooling)

    testImplementation(libs.junit)
    testImplementation(libs.org.json)
    testImplementation(libs.kotlinx.coroutines.test)
}
