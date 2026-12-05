import java.net.URL

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("com.google.gms.google-services")
}

// Release builds must receive an explicitly approved production API URL.
// Debug builds use the Railway testing API; release builds must use a separate production host.
val fynxProductionBackendUrl = providers.gradleProperty("fynxProductionBackendUrl")
    .orElse(providers.environmentVariable("FYNX_PRODUCTION_BACKEND_URL"))
    .getOrElse("")
    .trim()
    .trimEnd('/')
require(fynxProductionBackendUrl.isBlank() || fynxProductionBackendUrl.startsWith("https://")) {
    "FYNX_PRODUCTION_BACKEND_URL must be an HTTPS URL."
}
val fynxProductionBackendHost = runCatching { URL(fynxProductionBackendUrl).host }.getOrNull()
val isReleaseTask = gradle.startParameter.taskNames.any { it.contains("Release", ignoreCase = true) }
require(!isReleaseTask || fynxProductionBackendUrl.isNotBlank()) {
    "FYNX_PRODUCTION_BACKEND_URL is required for release builds."
}
require(
    !fynxProductionBackendHost.equals("br-floral-shape-b5mbajl5-fynxapi.compute.c-7.us-east-2.aws.neon.tech", ignoreCase = true) &&
        !fynxProductionBackendHost.equals("fynx-backend-testing-testing.up.railway.app", ignoreCase = true)
) {
    "A testing backend host cannot be used as the production backend URL."
}

android {
    namespace = "com.fynx.app"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.fynx.app"
        minSdk = 26
        targetSdk = 36
        versionCode = (System.getenv("GITHUB_RUN_NUMBER") ?: "1").toInt()
        versionName = "1.0.${System.getenv("GITHUB_RUN_NUMBER") ?: "local"}"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        buildConfigField("String", "FYNX_PRODUCTION_BASE_URL", "\"$fynxProductionBackendUrl\"")
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
        // FynxRemoteFeatureFlags uses BuildConfig.DEBUG for the debug-only fetch cadence.
        buildConfig = true
    }
}

kotlin {
    compilerOptions {
        jvmTarget = org.jetbrains.kotlin.gradle.dsl.JvmTarget.fromTarget("17")
        optIn.add("androidx.compose.foundation.ExperimentalFoundationApi")
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("com.google.zxing:core:3.5.3")
    implementation("androidx.activity:activity:1.10.1")
    implementation("androidx.activity:activity-compose:1.10.1")
    implementation("androidx.fragment:fragment-ktx:1.8.9")
    implementation(platform("androidx.compose:compose-bom:2025.01.01"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-core")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("io.github.webrtc-sdk:android:144.7559.14")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("com.google.mlkit:face-detection:16.1.5")
    // Bundled, on-device subject segmentation for privacy-preserving camera backgrounds.
    implementation("com.google.mlkit:segmentation-selfie:16.0.0-beta6")
    implementation("androidx.media3:media3-transformer:1.11.1")
    implementation("androidx.media3:media3-effect:1.11.1")
    implementation("androidx.media3:media3-common:1.11.1")
    implementation("com.google.mlkit:genai-speech-recognition:1.0.0-alpha2")
    implementation("androidx.camera:camera-core:1.5.3")
    implementation("androidx.camera:camera-camera2:1.5.3")
    implementation("androidx.camera:camera-lifecycle:1.5.3")
    implementation("androidx.camera:camera-view:1.5.3")
    implementation("androidx.camera:camera-video:1.5.3")
    implementation("androidx.exifinterface:exifinterface:1.4.2")

    // Preserve existing on-device subject segmentation used by Marketplace product photos.
    implementation("com.google.android.gms:play-services-mlkit-subject-segmentation:16.0.0-beta1")

    implementation(platform("com.google.firebase:firebase-bom:34.19.0"))
    implementation("com.google.firebase:firebase-messaging")
    // Remote configuration only; Firebase Analytics is intentionally not added.
    implementation("com.google.firebase:firebase-config")

    debugImplementation("androidx.compose.ui:ui-tooling")

    testImplementation("junit:junit:4.13.2")
    // JVM unit tests use the reference JSON implementation, not Android stubs.
    testImplementation("org.json:json:20260719")
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
    androidTestImplementation("androidx.test:runner:1.6.2")
    // Android-test is a separate Gradle configuration; align Compose UI test artifacts with the app BOM.
    androidTestImplementation(platform("androidx.compose:compose-bom:2025.01.01"))
    androidTestImplementation("androidx.test.uiautomator:uiautomator:2.3.0")
    androidTestImplementation("androidx.compose.ui:ui-test-junit4")
    debugImplementation("androidx.compose.ui:ui-test-manifest")
}
