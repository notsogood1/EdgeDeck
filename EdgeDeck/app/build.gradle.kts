import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}
android {
    namespace = "com.edgedeck.app"
    compileSdk { version = release(37) { minorApiLevel = 2 } }
    defaultConfig {
        applicationId = "com.edgedeck.app"
        minSdk = 31            // LiteRT NPU requires API 31+
        targetSdk = 37
        versionCode = 11
        versionName = "0.5.0"
        // GitHub repository checked for in-app updates (user-initiated).
        buildConfigField("String", "UPDATE_REPO", "\"notsogood1/EdgeDeck\"")
        ndk { abiFilters += "arm64-v8a" }   // Pixel 10 / Tensor G5; NPU is arm64-only
    }
    // Release signing key is kept OUT of git. Gradle reads the path of a properties file
    // (storeFile, storePassword, keyAlias, keyPassword) from the machine-local Gradle property
    // `edgedeck.signing.properties` (e.g. in ~/.gradle/gradle.properties).
    val signingProps = (findProperty("edgedeck.signing.properties") as String?)
        ?.let { file(it) }?.takeIf { it.isFile }
        ?.let { f -> Properties().apply { f.inputStream().use { load(it) } } }
    signingConfigs {
        if (signingProps != null) {
            create("release") {
                storeFile = file(signingProps.getProperty("storeFile"))
                storePassword = signingProps.getProperty("storePassword")
                keyAlias = signingProps.getProperty("keyAlias")
                keyPassword = signingProps.getProperty("keyPassword")
                enableV2Signing = true
                enableV3Signing = true
            }
        }
    }
    buildTypes {
        debug { applicationIdSuffix = ".debug" }
        release {
            isMinifyEnabled = false   // LiteRT/LiteRT-LM use JNI + reflection; keep classes intact
            isDebuggable = false
            signingConfig = signingConfigs.findByName("release")
        }
    }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    buildFeatures { compose = true; buildConfig = true }
    packaging {
        // Qualcomm QNN runtime (only when bundled): keep the HTP backend and the Hexagon generations
        // EdgeDeck targets (V73 SM8550, V75 SM8650, V79 SM8750, V81 SM8850); drop DSP/GPU backends and
        // other Hexagon versions.
        jniLibs.excludes += listOf(
            "**/libQnnDsp.so", "**/libQnnDspV66Skel.so", "**/libQnnDspV66Stub.so", "**/libQnnGpu.so",
            "**/libQnnHtpV68Skel.so", "**/libQnnHtpV68Stub.so", "**/libQnnHtpV69Skel.so", "**/libQnnHtpV69Stub.so",
            "**/libQnnHtpV85Skel.so", "**/libQnnHtpV85Stub.so",
        )
        // Extract native libs to nativeLibraryDir so LiteRT can dlopen the
        // Google Tensor dispatch library from a real filesystem path.
        jniLibs { useLegacyPackaging = true }
    }
    testOptions { unitTests.isReturnDefaultValues = true }
}

// Qualcomm's QNN runtime is proprietary (Qualcomm AI Hub Model License, redistribution only as part of an
// application; license accepted by the project owner for v0.3.0). Bundled by default so ONE APK serves both
// Google Tensor and Snapdragon devices; build without it with -Pedgedeck.bundleQnn=false.
val bundleQnn = (findProperty("edgedeck.bundleQnn") as String?)?.toBoolean() ?: true

dependencies {
    if (bundleQnn) implementation(libs.qnn.runtime)
    implementation(project(":domain"))
    implementation(project(":data"))
    implementation(project(":inference"))
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.ui.graphics)
    implementation(libs.compose.ui.tooling.preview)
    implementation(libs.compose.foundation)
    implementation(libs.compose.material3)
    implementation(libs.compose.material.icons.extended)
    implementation(libs.activity.compose)
    implementation(libs.lifecycle.runtime.compose)
    implementation(libs.lifecycle.viewmodel.compose)
    implementation(libs.navigation.compose)
    implementation(libs.core.ktx)
    implementation(libs.lifecycle.process)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.koin.android)
    implementation(libs.koin.androidx.compose)
    implementation(libs.camerax.core)
    implementation(libs.camerax.camera2)
    implementation(libs.camerax.lifecycle)
    implementation(libs.camerax.view)
    debugImplementation(libs.compose.ui.tooling)
    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
}
