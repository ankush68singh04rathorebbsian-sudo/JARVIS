plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

val jarvisKeystorePath = System.getenv("JARVIS_KEYSTORE_FILE")
val jarvisKeystoreFile = jarvisKeystorePath?.let { file(it) }
val hasStableJarvisSigning = jarvisKeystoreFile?.isFile == true

android {
    namespace = "com.jarvis.android"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.jarvis.android"
        minSdk = 26
        targetSdk = 35
        versionCode = 7
        versionName = "0.7.0"
    }

    signingConfigs {
        if (hasStableJarvisSigning) {
            create("jarvisStable") {
                storeFile = jarvisKeystoreFile
                storePassword = System.getenv("JARVIS_KEYSTORE_PASSWORD")
                keyAlias = System.getenv("JARVIS_KEY_ALIAS")
                keyPassword = System.getenv("JARVIS_KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        debug {
            if (hasStableJarvisSigning) {
                signingConfig = signingConfigs.getByName("jarvisStable")
            }
        }
        release {
            isMinifyEnabled = false
            if (hasStableJarvisSigning) {
                signingConfig = signingConfigs.getByName("jarvisStable")
            } else {
                // Local development fallback only. CI warns when this is used.
                signingConfig = signingConfigs.getByName("debug")
            }
        }
    }

    buildFeatures {
        compose = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }
}

dependencies {
    implementation("com.capacitorjs:android:9.2.0")
    implementation(platform("androidx.compose:compose-bom:2024.12.01"))
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    debugImplementation("androidx.compose.ui:ui-tooling")
    testImplementation("junit:junit:4.13.2")
}
