plugins {
    alias(libs.plugins.android.application)
}

android {
    namespace = "com.credguard.probe"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.credguard.probe"
        minSdk = 31
        targetSdk = 36
        versionCode = 6
        versionName = "0.4.0-alpha.3"
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            signingConfig = signingConfigs.getByName("debug")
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
