import java.util.Properties

plugins {
    id("com.google.devtools.ksp") version "2.0.21-1.0.28"
    id("com.google.gms.google-services") version "4.4.2" apply false
    id("com.android.application")
    kotlin("android")
    id("org.jetbrains.kotlin.plugin.compose")
}
if (file("google-services.json").isFile) apply(plugin = "com.google.gms.google-services")

// Set only in a trusted local build. Never accept token destinations from intents or QR codes.
val local = Properties()
rootProject.file("local.properties").takeIf { it.isFile }?.inputStream()?.use { local.load(it) }
val edgeOrigin = providers.gradleProperty("roadEdgeUrl").orNull
    ?: local.getProperty("roadEdgeUrl", "")
require(edgeOrigin.isEmpty() || edgeOrigin.matches(Regex("https://[a-zA-Z0-9.-]+(:[0-9]{1,5})?"))) {
    "roadEdgeUrl must be an HTTPS origin without a path"
}

android {
    namespace = "it.roadmapper"
    compileSdk = 35
    defaultConfig {
        applicationId = "it.roadmapper"
        buildConfigField("String", "EDGE_ORIGIN", "\"$edgeOrigin\"")
        minSdk = 26
        targetSdk = 35
        versionCode = 1
        versionName = "0.1"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}
kotlin { jvmToolchain(17) }
dependencies {
    implementation("com.google.ai.edge.litert:litert:1.2.0")
    implementation("org.osmdroid:osmdroid-android:6.1.20")
    debugImplementation("androidx.room:room-runtime:2.7.2")
    debugImplementation("androidx.room:room-ktx:2.7.2")
    add("kspDebug", "androidx.room:room-compiler:2.7.2")
    implementation("androidx.work:work-runtime-ktx:2.10.1")
    implementation("androidx.camera:camera-camera2:1.4.2")
    implementation("androidx.camera:camera-lifecycle:1.4.2")
    implementation("androidx.camera:camera-view:1.4.2")
    implementation("com.google.mlkit:face-detection:16.1.7")
    implementation("com.google.mlkit:text-recognition:16.0.1")
    implementation("org.opencv:opencv:4.12.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-play-services:1.9.0")
    androidTestImplementation(platform("androidx.compose:compose-bom:2024.12.01"))
    androidTestImplementation("androidx.compose.ui:ui-test-junit4")
    androidTestImplementation("androidx.test:runner:1.6.2")
    androidTestImplementation("androidx.test:rules:1.6.1")
    implementation("com.google.firebase:firebase-messaging:24.1.0")
    implementation("com.google.firebase:firebase-auth:23.1.0")
    implementation(project(":core"))
    implementation(platform("androidx.compose:compose-bom:2024.12.01"))
    implementation("androidx.compose.material3:material3")
    implementation("androidx.activity:activity-compose:1.10.0")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("androidx.navigation:navigation-compose:2.8.5")
}

ksp { arg("room.schemaLocation", "$projectDir/schemas") }
