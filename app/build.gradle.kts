plugins {
    id("com.android.application")
}

android {
    namespace = "uz.mr.wifiyuklash"
    compileSdk = 34

    defaultConfig {
        applicationId = "uz.mr.wifiyuklash"
        minSdk = 23
        targetSdk = 34
        versionCode = 3
        versionName = "2.1"
    }

    // Doimiy imzo: yangi versiyalar eskisining ustidan o'rnatiladi
    signingConfigs {
        create("wy") {
            storeFile = file("wy.keystore")
            storePassword = "android"
            keyAlias = "wy"
            keyPassword = "android"
        }
    }
    buildTypes {
        getByName("debug") { signingConfig = signingConfigs.getByName("wy") }
        getByName("release") {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("wy")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}
