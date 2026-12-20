plugins {
    alias(libs.plugins.android.application)
}

val resolvedVersionCode = (findProperty("credguardVersionCode") as String?)
    ?.toIntOrNull()
    ?: System.getenv("CREDGUARD_VERSION_CODE")?.toIntOrNull()
    ?: 7
val resolvedVersionName = (findProperty("credguardVersionName") as String?)
    ?.takeIf { it.isNotBlank() }
    ?: System.getenv("CREDGUARD_VERSION_NAME")?.takeIf { it.isNotBlank() }
    ?: "0.4.0-beta.1"

val keystorePath = System.getenv("ANDROID_KEYSTORE_PATH")?.takeIf { it.isNotBlank() }
val keystorePassword = System.getenv("ANDROID_KEYSTORE_PASSWORD")?.takeIf { it.isNotBlank() }
val keystoreAlias = System.getenv("ANDROID_KEY_ALIAS")?.takeIf { it.isNotBlank() }
val keystoreKeyPassword = System.getenv("ANDROID_KEY_PASSWORD")?.takeIf { it.isNotBlank() }
val hasReleaseSigning = keystorePath != null &&
    file(keystorePath).isFile &&
    keystorePassword != null &&
    keystoreAlias != null &&
    keystoreKeyPassword != null

android {
    namespace = "com.credguard.probe"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.credguard.probe"
        minSdk = 31
        targetSdk = 36
        versionCode = resolvedVersionCode
        versionName = resolvedVersionName
    }

    signingConfigs {
        if (hasReleaseSigning) {
            create("release") {
                storeFile = file(keystorePath!!)
                storePassword = keystorePassword
                keyAlias = keystoreAlias
                keyPassword = keystoreKeyPassword
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            signingConfig = if (hasReleaseSigning) {
                signingConfigs.getByName("release")
            } else {
                signingConfigs.getByName("debug")
            }
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    packaging {
        jniLibs {
            useLegacyPackaging = true
        }
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}
