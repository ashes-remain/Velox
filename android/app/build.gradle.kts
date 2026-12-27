plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

val ksPath: String? = System.getenv("VELOX_KEYSTORE")
val ksPass: String? = System.getenv("KEY_PASSWORD")
val hasKey = !ksPath.isNullOrBlank() && file(ksPath!!).exists() && !ksPass.isNullOrBlank()

android {
    testOptions { unitTests.isReturnDefaultValues = true }
    namespace = "com.ashesremain.velox"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.ashesremain.velox"
        minSdk = 26
        targetSdk = 35
        versionCode = (System.getenv("VELOX_VERSION_CODE") ?: "1").toInt()
        versionName = System.getenv("VELOX_VERSION_NAME") ?: "0.1.0-beta"
    }

    signingConfigs {
        if (hasKey) {
            create("release") {
                storeFile = file(ksPath!!)
                storePassword = ksPass
                keyAlias = "velox"
                keyPassword = ksPass
                storeType = "pkcs12"
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfig = if (hasKey) signingConfigs.getByName("release") else signingConfigs.getByName("debug")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    buildFeatures { compose = true }
    lint { abortOnError = false; checkReleaseBuilds = false }
}

dependencies {
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
    val bom = platform("androidx.compose:compose-bom:2024.12.01")
    implementation(bom)
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    // QR pairing: camera scanner and code generator (no Google Play services needed)
    implementation("com.journeyapps:zxing-android-embedded:4.3.0")
}
