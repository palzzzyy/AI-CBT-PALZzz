plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.wabot.ai"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.wabot.ai"
        minSdk = 26
        targetSdk = 34
        versionCode = 13
        versionName = "3.2"
        ndk { abiFilters += listOf("arm64-v8a") }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }

    sourceSets["main"].jniLibs.srcDir("src/main/jniLibs")

    packaging {
        resources {
            excludes += setOf(
                "META-INF/versions/**", "META-INF/AL2.0", "META-INF/LGPL2.1",
                "META-INF/DEPENDENCIES", "META-INF/LICENSE*", "META-INF/NOTICE*"
            )
        }
    }
}

// libadb membawa BouncyCastle varian jdk15to18 yang kelasnya sama dengan jdk18on
configurations.all {
    exclude(group = "org.bouncycastle", module = "bcprov-jdk15to18")
    exclude(group = "org.bouncycastle", module = "bcutil-jdk15to18")
    exclude(group = "org.bouncycastle", module = "bcpkix-jdk15to18")
    // Kunci semua BouncyCastle ke 1.81 agar Gradle tidak perlu membaca maven-metadata.xml
    // untuk rentang versi [1.81,1.82) (penyebab error 429 Too Many Requests dari Maven Central)
    resolutionStrategy.eachDependency {
        if (requested.group == "org.bouncycastle" && requested.name.endsWith("jdk18on")) {
            useVersion("1.81")
            because("hindari resolusi rentang versi dinamis")
        }
    }
}

dependencies {
    // ADB nirkabel (pairing + shell) untuk fitur Auto Jawab
    implementation("com.github.MuntashirAkon:libadb-android:3.1.1")
    implementation("org.conscrypt:conscrypt-android:2.5.3")
    implementation("org.bouncycastle:bcprov-jdk18on:1.81")
    implementation("org.bouncycastle:bcpkix-jdk18on:1.81")
    implementation("org.bouncycastle:bcutil-jdk18on:1.81")
    // OCR on-device (model Latin ikut di dalam APK) untuk fitur Scanning Google AI
    implementation("com.google.mlkit:text-recognition:16.0.1")
}
