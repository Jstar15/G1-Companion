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

// 3. Release signing material lives OUTSIDE git: either a gitignored keystore.properties in the
// project root, or G1_KEYSTORE_* environment variables (CI). When neither is present the release
// build is signed with the debug key so `assembleRelease` still works locally and in CI; a public
// build must set the real keystore (see plan/hardening-v2.3/HANDOFF_STAGE3.md).
val keystoreProperties = Properties()
val keystorePropertiesFile = rootProject.file("keystore.properties")
if (keystorePropertiesFile.exists()) {
    keystoreProperties.load(keystorePropertiesFile.inputStream())
}

fun signingValue(key: String, env: String): String? =
    (keystoreProperties.getProperty(key) ?: System.getenv(env))?.takeIf { it.isNotBlank() }

val releaseStoreFile = signingValue("storeFile", "G1_KEYSTORE_PATH")
val releaseStorePassword = signingValue("storePassword", "G1_KEYSTORE_PASSWORD")
val releaseKeyAlias = signingValue("keyAlias", "G1_KEY_ALIAS")
val releaseKeyPassword = signingValue("keyPassword", "G1_KEY_PASSWORD")
val hasReleaseKeystore = releaseStoreFile != null && releaseStorePassword != null &&
    releaseKeyAlias != null && releaseKeyPassword != null

android {
    namespace = "com.jstar.g1companion"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.jstar.g1companion"
        minSdk = 28
        targetSdk = 35
        versionCode = 17
        versionName = "2.0.3"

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

        // QA hook: the `ui_route` deep link used by audio-lab/ui_shots.py is debug-only in shipped
        // builds. A minified release has to be walked through the same 26 routes to prove R8 did not
        // strip a screen, so -PVERIFY_BUILD enables just that hook. The shipping release is built
        // WITHOUT this flag (it stays false), so the public APK keeps the debug-only gate.
        val verifyBuild = project.hasProperty("VERIFY_BUILD")
        buildConfigField("boolean", "VERIFY_BUILD", verifyBuild.toString())
    }

    // 4. ABI split: the debug APK carried all four ABIs (~390 MB). The glasses and every supported
    // phone are 64-bit ARM, so the release ships arm64-v8a only. Pass -PUNIVERSAL_APK for a
    // one-APK build (e.g. to sideload onto an x86 emulator).
    splits {
        abi {
            isEnable = true
            reset()
            include("arm64-v8a")
            isUniversalApk = project.hasProperty("UNIVERSAL_APK")
        }
    }

    signingConfigs {
        create("release") {
            if (hasReleaseKeystore) {
                storeFile = rootProject.file(releaseStoreFile!!)
                storePassword = releaseStorePassword
                keyAlias = releaseKeyAlias
                keyPassword = releaseKeyPassword
            }
        }
    }

    buildTypes {
        release {
            // R8 + resource shrinking is what turns ~390 MB into a shippable download; the keep
            // rules in proguard-rules.pro are verified by running the minified APK on the Pixel 7.
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
            // Sign with the real keystore when configured, otherwise fall back to the debug key so
            // a local/CI release build still produces an installable APK.
            signingConfig = if (hasReleaseKeystore) {
                signingConfigs.getByName("release")
            } else {
                signingConfigs.getByName("debug")
            }
        }
        debug {
            // Debug stays unminified and multi-ABI: it is the build the Audio Lab and ui_shots use.
            isMinifyEnabled = false
        }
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
    // Model download extraction runs in a foreground CoroutineWorker (B-11: goAsync() ANR).
    implementation("androidx.work:work-runtime-ktx:2.9.1")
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
    // Neural adaptive speech DSP (DeepFilterNet3 + Silero VAD + gated AGC) as a standalone library.
    implementation("com.github.Jstar15:adaptive-speech-dsp:1.0.0")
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