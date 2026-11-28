plugins {
    alias(libs.plugins.android.library)
}
android {
    namespace = "com.edgedeck.inference"
    compileSdk { version = release(37) { minorApiLevel = 2 } }
    defaultConfig { minSdk = 31 }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    testOptions { unitTests.isReturnDefaultValues = true }
}

dependencies {
    api(project(":domain"))
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.litertlm.android)
    implementation(libs.litert)
    implementation(libs.litert.gpu)
    implementation(libs.litert.npu.google.tensor)
    implementation(libs.litert.npu.qualcomm)
    implementation(libs.koin.android)
    implementation(libs.core.ktx)
    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
}
