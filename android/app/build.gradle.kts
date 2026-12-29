plugins {
  alias(libs.plugins.android.application)
  alias(libs.plugins.compose.compiler)
}

val resolvedVersionCode = (findProperty("credguardVersionCode") as String?)
  ?.toIntOrNull()
  ?: System.getenv("CREDGUARD_VERSION_CODE")?.toIntOrNull()
  ?: 4009000
val resolvedVersionName = (findProperty("credguardVersionName") as String?)
  ?.takeIf { it.isNotBlank() }
  ?: System.getenv("CREDGUARD_VERSION_NAME")?.takeIf { it.isNotBlank() }
  ?: "0.4.0"
val resolvedChannelBadge = (findProperty("credguardChannelBadge") as String?)
  ?.takeIf { it.isNotBlank() }
  ?: System.getenv("CREDGUARD_CHANNEL_BADGE")?.takeIf { it.isNotBlank() }
  ?: "[E]"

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
  namespace = "com.credguard.app"
  compileSdk {
    version = release(37) { minorApiLevel = 1 }
  }
  defaultConfig {
    applicationId = "com.credguard.app"
    minSdk = 31
    targetSdk = 37
    testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    versionCode = resolvedVersionCode
    versionName = resolvedVersionName
    resValue("string", "app_version_badge", "v$resolvedVersionName $resolvedChannelBadge")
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
  buildFeatures {
    compose = true
    aidl = false
    buildConfig = false
    resValues = true
    shaders = false
  }

  // The offline language picker must work even on split APK installs.
  bundle {
    language {
      enableSplit = false
    }
  }

  packaging {
    resources {
      excludes += "/META-INF/{AL2.0,LGPL2.1}"
    }
  }
}

kotlin {
  compilerOptions {
    jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
  }
}

dependencies {
  val composeBom = platform(libs.androidx.compose.bom)
  implementation(composeBom)
  androidTestImplementation(composeBom)

  // Core Android dependencies
  implementation(libs.androidx.core.ktx)
  implementation(libs.androidx.lifecycle.runtime.ktx)
  implementation(libs.androidx.activity.compose)

  // Arch Components
  implementation(libs.androidx.lifecycle.runtime.compose)
  implementation(libs.androidx.lifecycle.viewmodel.compose)

  // Compose
  implementation(libs.androidx.compose.ui)
  implementation(libs.androidx.compose.ui.tooling.preview)
  implementation(libs.androidx.compose.material3)
  implementation(libs.androidx.compose.material.icons.extended)
  // Tooling
  debugImplementation(libs.androidx.compose.ui.tooling)
  // Instrumented tests
  androidTestImplementation(libs.androidx.compose.ui.test.junit4)
  debugImplementation(libs.androidx.compose.ui.test.manifest)

  // Local JVM tests
  testImplementation(libs.junit)
  testImplementation(libs.json)

  // Instrumented tests: jUnit rules and runners
  androidTestImplementation(libs.androidx.test.core)
  androidTestImplementation(libs.androidx.test.ext.junit)
  androidTestImplementation(libs.androidx.test.runner)
  androidTestImplementation(libs.androidx.test.espresso.core)
}
