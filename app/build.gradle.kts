plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "ar.com.seincomp.vozordenes"
    compileSdk = 35

    defaultConfig {
        applicationId = "ar.com.seincomp.vozordenes"
        minSdk = 26
        targetSdk = 35
        versionCode = 1
        versionName = "0.1"
        // true = clientes inventados, no se conecta a Action Sales.
        buildConfigField("boolean", "USAR_DATOS_DE_PRUEBA", "false")
    }

    buildFeatures { buildConfig = true; viewBinding = true }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
}

dependencies {
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("com.google.android.material:material:1.12.0")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("androidx.security:security-crypto:1.1.0-alpha06")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    testImplementation("org.json:json:20240303")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    testImplementation("junit:junit:4.13.2")
}
