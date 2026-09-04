import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
}

val localProperties = Properties()
val localPropertiesFile = rootProject.file("local.properties")
if (localPropertiesFile.exists()) {
    localProperties.load(localPropertiesFile.inputStream())
}

android {
    namespace = "com.g1.companion.v2"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.g1.companion.v2"
        minSdk = 28
        targetSdk = 35
        versionCode = 1
        versionName = "2.0"

        externalNativeBuild {
            cmake {
                cppFlags += ""
            }
        }

        val apiKey = localProperties.getProperty("OPENAI_API_KEY") ?: "KEY_NOT_FOUND"
        buildConfigField("String", "OPENAI_API_KEY", "\"$apiKey\"")
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    composeOptions {
        kotlinCompilerExtensionVersion = "1.5.14"
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    externalNativeBuild {
        cmake {
            path = file("../app/src/main/cpp/CMakeLists.txt")
            version = "3.22.1"
        }
    }
}

dependencies {
    // Core AndroidX & Coroutines
    implementation("androidx.core:core-splashscreen:1.0.1")
    implementation(libs.androidx.core.ktx)
    implementation(libs.coroutines.android)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(platform(libs.androidx.compose.bom))

    // Jetpack Compose Material 3 & Navigation
    implementation(libs.androidx.ui)
    implementation(libs.androidx.ui.graphics)
    implementation(libs.androidx.ui.tooling.preview)
    implementation(libs.androidx.material3)
    implementation(libs.androidx.navigation.compose)
    implementation(libs.androidx.icons.extended)

    // DataStore Preferences
    implementation("androidx.datastore:datastore-preferences:1.1.1")

    // Network & AI Services
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("com.google.mlkit:translate:17.0.2")
    implementation("com.google.mlkit:language-id:17.0.4")

    // Audio & VAD
    implementation("com.github.gkonovalov.android-vad:webrtc:2.0.6")

    // Nordic BLE
    implementation(libs.nordic.ble.ktx)
    implementation(libs.nordic.ble.common)
    implementation(libs.nordic.scanner)

    // Testing
    testImplementation("junit:junit:4.13.2")
}
