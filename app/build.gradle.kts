plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}
android {
    namespace = "com.often.zhuyin"
    compileSdk = 34
    defaultConfig {
        applicationId = "com.often.zhuyin"
        minSdk = 24
        targetSdk = 34
        versionCode = 3
        versionName = "1.2"
    }
    signingConfigs {
        create("ime") {
            storeFile = file("ime.jks")
            storePassword = "zhuyinime123"
            keyAlias = "ime"
            keyPassword = "zhuyinime123"
        }
    }
    buildTypes {
        debug { signingConfig = signingConfigs.getByName("ime") }
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("ime")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    androidResources { noCompress += listOf("tsv") }
}
dependencies {
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("com.google.mlkit:digital-ink-recognition:18.1.0")
}
