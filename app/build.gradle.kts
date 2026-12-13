// 1. Import Properties to read the file
import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    // Removed the broken secrets plugin
}

// 2. Read local.properties manually
val localProperties = Properties()
val localPropertiesFile = rootProject.file("local.properties")
if (localPropertiesFile.exists()) {
    localProperties.load(localPropertiesFile.inputStream())
}

android {
    namespace = "com.example.fahrplan"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.example.fahrplan"
        minSdk = 28
        targetSdk = 35
        versionCode = 13
        versionName = "2.2"

        externalNativeBuild {
            cmake {
                cppFlags += ""
            }
        }

        // 3. Embedded API keys are opt-in. A developer who wants one embedded in a local build
        // passes -PDEV_EMBED_KEY=<key> (or DEV_EMBED_KEY=... in gradle.properties). Everything else
        // - including release builds - ships with an empty default and reads the key from Settings,
        // so a public build can never carry a key by accident.
        val embeddedKey = (project.findProperty("DEV_EMBED_KEY") as String?)
            ?.takeIf { !project.hasProperty("PUBLIC_BUILD") }
            ?: ""
        buildConfigField("String", "OPENAI_API_KEY", "\"$embeddedKey\"")
    }

    buildFeatures {
        compose = true
        buildConfig = true // Keep this so BuildConfig is generated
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

    packaging {
        jniLibs {
            pickFirsts += "**/libonnxruntime.so"
        }
    }

    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            version = "3.22.1"
        }
    }
}

dependencies {
    // AndroidX & Compose Base
    implementation("androidx.core:core-splashscreen:1.0.1")
    implementation(libs.androidx.core.ktx)
    implementation(libs.coroutines.android)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(platform(libs.androidx.compose.bom))

    // Compose UI Components
    implementation(libs.androidx.ui)
    implementation(libs.androidx.ui.graphics)
    implementation(libs.androidx.ui.tooling.preview)
    implementation(libs.androidx.material3)
    implementation(libs.androidx.navigation.compose)
    implementation(libs.androidx.icons.extended)
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("com.google.mlkit:language-id:17.0.4")
    implementation("com.google.mlkit:translate:17.0.2")
    // ONNX Runtime
    implementation("com.microsoft.onnxruntime:onnxruntime-android:1.19.0")
    implementation("com.microsoft.onnxruntime:onnxruntime-extensions-android:0.12.4")
    // Sherpa-ONNX offline ASR (static-linked ORT avoids libonnxruntime.so conflict)
    implementation(files("libs/sherpa-onnx-static-link-onnxruntime-2.0.3.aar"))
    implementation("org.apache.commons:commons-compress:1.26.2")
    // Core Module Dependency
    implementation("com.github.gkonovalov.android-vad:webrtc:2.0.6")
    implementation("org.tensorflow:tensorflow-lite-task-audio:0.4.4")
    // BLE
    implementation(libs.nordic.ble.ktx)
    implementation(libs.nordic.ble.common)
    implementation(libs.nordic.scanner)
    // Even-G1 asset pipeline: SVG icons recovered from the reference APK
    implementation("io.coil-kt:coil-compose:2.7.0")
    implementation("io.coil-kt:coil-svg:2.7.0")
    // Recovered Lottie motion (listening / chevron / head-up / loading)
    implementation("com.airbnb.android:lottie-compose:${libs.versions.lottieCompose.get()}")

    // Unit Testing
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20231013")
}