plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

val vCode = (project.findProperty("versionCodeOverride") as String?)?.toIntOrNull() ?: 1400
val vName = (project.findProperty("versionNameOverride") as String?) ?: "14.0.0"

android {
    namespace = "ir.zirgozar.aether"
    compileSdk = 34

    defaultConfig {
        applicationId = "ir.zirgozar.aether"
        minSdk = 29
        targetSdk = 34
        versionCode = vCode
        versionName = vName


    }

    splits {
        abi {
            isEnable = true
            reset()
            include("arm64-v8a", "armeabi-v7a")
            isUniversalApk = true
        }
    }

    signingConfigs {
        create("release") {
            val ks = file("release.jks")
            // No default passwords. Values come only from the environment (CI secrets).
            if (ks.exists()) {
                storeFile = ks
                storePassword = System.getenv("ZIRGOZAR_STORE_PASS")
                keyAlias = System.getenv("ZIRGOZAR_KEY_ALIAS")
                keyPassword = System.getenv("ZIRGOZAR_KEY_PASS")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
            signingConfig = signingConfigs.getByName("release")
        }
        debug {
            isMinifyEnabled = false
        }
    }

    // A release APK must be signed with the project key. Fail fast instead of silently
    // producing an unsigned or differently-signed build (breaks in-app updates).
    tasks.configureEach {
        if (name == "assembleRelease" || name == "bundleRelease") {
            doFirst {
                check(file("release.jks").exists()) { "release.jks missing: provide the project keystore for release builds" }
                check(!System.getenv("ZIRGOZAR_STORE_PASS").isNullOrEmpty()) { "ZIRGOZAR_STORE_PASS is not set" }
                check(!System.getenv("ZIRGOZAR_KEY_ALIAS").isNullOrEmpty()) { "ZIRGOZAR_KEY_ALIAS is not set" }
                check(!System.getenv("ZIRGOZAR_KEY_PASS").isNullOrEmpty()) { "ZIRGOZAR_KEY_PASS is not set" }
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

    testOptions {
        unitTests.isReturnDefaultValues = true
    }

    packaging {
        jniLibs {
            useLegacyPackaging = true
        }
    }
}

dependencies {
    implementation(files("libs/hev-socks5-tunnel.aar"))
    implementation("com.journeyapps:zxing-android-embedded:4.3.0")
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("androidx.webkit:webkit:1.11.0")
    implementation("androidx.biometric:biometric:1.1.0")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
}
