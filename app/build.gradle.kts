plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "com.cailin.assistant"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.cailin.assistant"
        minSdk = 26
        targetSdk = 35
        versionCode = 16
        versionName = "6.6.0"
    }

    val keystorePath = System.getenv("CAILIN_KEYSTORE_PATH")
        ?: (project.findProperty("CAILIN_KEYSTORE_PATH") as String?)
    val keystorePassword = System.getenv("CAILIN_KEYSTORE_PASSWORD")
        ?: (project.findProperty("CAILIN_KEYSTORE_PASSWORD") as String?)
    val keyAliasName = System.getenv("CAILIN_KEY_ALIAS")
        ?: (project.findProperty("CAILIN_KEY_ALIAS") as String?)
    val keyPasswordVal = System.getenv("CAILIN_KEY_PASSWORD")
        ?: (project.findProperty("CAILIN_KEY_PASSWORD") as String?)

    signingConfigs {
        if (!keystorePath.isNullOrBlank() &&
            !keystorePassword.isNullOrBlank() &&
            !keyAliasName.isNullOrBlank() &&
            !keyPasswordVal.isNullOrBlank()
        ) {
            create("cailinPermanent") {
                storeFile = file(keystorePath)
                storePassword = keystorePassword
                keyAlias = keyAliasName
                keyPassword = keyPasswordVal
            }
        }
    }

    buildTypes {
        val permanentSigning = signingConfigs.findByName("cailinPermanent")
        debug {
            isMinifyEnabled = false
            if (permanentSigning != null) {
                signingConfig = permanentSigning
            }
        }
        release {
            isMinifyEnabled = false
            if (permanentSigning != null) {
                signingConfig = permanentSigning
            }
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    buildFeatures {
        compose = true
    }

    androidResources {
        noCompress += listOf("mdl", "fst", "int", "stats", "dubm", "ie", "mat", "conf")
    }

    packaging {
        resources {
            excludes += listOf("/META-INF/{AL2.0,LGPL2.1}")
        }
    }
}

dependencies {
    implementation(platform("androidx.compose:compose-bom:2024.10.00"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")

    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.fragment:fragment-ktx:1.8.4")
    implementation("androidx.biometric:biometric:1.1.0")
    implementation("androidx.security:security-crypto:1.1.0-alpha06")
    implementation("androidx.work:work-runtime-ktx:2.9.1")

    implementation("androidx.camera:camera-core:1.4.0")
    implementation("androidx.camera:camera-camera2:1.4.0")
    implementation("androidx.camera:camera-lifecycle:1.4.0")
    implementation("androidx.camera:camera-view:1.4.0")
    implementation("com.google.mlkit:text-recognition:16.0.1")

    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("com.google.code.gson:gson:2.11.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")

    implementation("com.alphacephei:vosk-android:0.3.75@aar")
    implementation("net.java.dev.jna:jna:5.18.1@aar")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
}
