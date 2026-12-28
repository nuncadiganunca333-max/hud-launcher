plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}
android {
    namespace = "jp.hud.drive"
    compileSdk = 35
    defaultConfig {
        applicationId = "jp.hud.drive"
        minSdk = 30
        targetSdk = 35
        versionCode = 3
        versionName = "0.3"
    }
    signingConfigs {
        create("fixed") {
            storeFile = file("../app/hud.keystore")
            storePassword = "hudlauncher"
            keyAlias = "hud"
            keyPassword = "hudlauncher"
        }
    }
    buildTypes {
        debug { signingConfig = signingConfigs.getByName("fixed") }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
}

dependencies {
    implementation("androidx.core:core:1.13.1")
}
