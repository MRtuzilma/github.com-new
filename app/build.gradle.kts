plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "uz.avtolauncher"
    compileSdk = 34

    defaultConfig {
        applicationId = "uz.avtolauncher"
        minSdk = 23
        targetSdk = 34
        versionCode = 103
        // Ovozli boshqaruv (Vosk) — faqat planshetlarda ishlatiladigan protsessor turlari (hajm kichikroq)
        ndk {
            abiFilters += listOf("armeabi-v7a", "arm64-v8a")
            if (project.hasProperty("withX86")) abiFilters += listOf("x86_64")
        }
        versionName = "9.11.3"
    }

    // Eski formatdagi xarita (uz_map.bin) faqat eski versiyalar internetdan yuklashi uchun omborda turadi —
    // ilovaga qo'shilmaydi (yangi versiya uz_map2.bin dan foydalanadi)
    androidResources {
        ignoreAssetsPattern = "!.svn:!.git:!.ds_store:!*.scc:.*:!CVS:!thumbs.db:!picasa.ini:!*~:!uz_map.bin"
        noCompress += "pmtiles"
    }

    // Doimiy sinov imzosi: har bir yangi versiya eskisining ustidan o'rnatiladi.
    // (Sotishdan oldin alohida, maxfiy release kaliti qo'yiladi.)
    signingConfigs {
        getByName("debug") {
            storeFile = file("debug.keystore")
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
        }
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
    // Oflayn o'zbekcha nutqni tanish (Madina ovozli boshqaruvi)
    implementation("org.maplibre.gl:android-sdk:11.13.5")
    implementation("com.google.android.gms:play-services-location:21.0.1")
    implementation("com.alphacephei:vosk-android:0.3.47@aar")
    implementation("net.java.dev.jna:jna:5.13.0@aar")
}

dependencies {
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20231013")
}
