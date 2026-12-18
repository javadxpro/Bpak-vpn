plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.bpak.vpn"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.bpak.vpn"
        minSdk = 23
        targetSdk = 35
        versionCode = 6
        versionName = "0.2.0"
        // No native libraries of our own. The GPL-3.0 libbox.aar is optional:
        // release builds source-build it from the pinned upstream commit, while
        // debug/PR builds can omit it. Local builds that need libbox must run
        // tools/build-libbox.sh first.
    }

    signingConfigs {
        // Release signing is only configured when GitHub Secrets are present.
        val keystore = System.getenv("SIGNING_KEYSTORE")
        if (!keystore.isNullOrBlank()) {
            create("ciRelease") {
                storeFile = rootProject.file(keystore)
                storePassword = System.getenv("SIGNING_STORE_PASSWORD")
                keyAlias = System.getenv("SIGNING_KEY_ALIAS")
                keyPassword = System.getenv("SIGNING_KEY_PASSWORD")
                enableV1Signing = true
                enableV2Signing = true
                enableV3Signing = true
            }
        }
    }

    buildTypes {
        debug {
            isMinifyEnabled = false
            applicationIdSuffix = ".debug"
            versionNameSuffix = "-debug"
        }
        release {
            isMinifyEnabled = false
            isShrinkResources = false
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            if (signingConfigs.findByName("ciRelease") != null) {
                signingConfig = signingConfigs.getByName("ciRelease")
            }
        }
    }

    splits {
        abi {
            isEnable = true
            reset()
            include("arm64-v8a", "armeabi-v7a", "x86", "x86_64")
            isUniversalApk = true
        }
    }

    compileOptions {
        isCoreLibraryDesugaringEnabled = true
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
    lint {
        abortOnError = false
        checkReleaseBuilds = false
    }
    packaging {
        resources.excludes += setOf("META-INF/DEPENDENCIES", "META-INF/LICENSE*", "META-INF/NOTICE*")
    }
}

dependencies {
    implementation(project(":core"))
    // Apache-2.0 QR decoder (pinned, resolved from Maven Central).
    implementation("com.google.zxing:core:3.5.3")
    // Apache-2.0 WireGuard userspace tunnel (pinned, Maven Central).
    // Includes wireguard-go native libs for arm64-v8a, armeabi-v7a, x86, x86_64.
    implementation("com.wireguard.android:tunnel:1.0.20250531")
    coreLibraryDesugaring("com.android.tools:desugar_jdk_libs:2.1.5")
    // Optional, verifiable upstream engine artifact (never committed to git).
    implementation(fileTree(mapOf("dir" to "libs", "include" to listOf("*.aar", "*.jar"))))
}
