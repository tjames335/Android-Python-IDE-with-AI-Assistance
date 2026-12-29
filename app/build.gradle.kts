import java.util.Properties

plugins {
  id("com.chaquo.python") version "17.2.0"
  alias(libs.plugins.android.application)
  alias(libs.plugins.kotlin.compose)
  alias(libs.plugins.google.devtools.ksp)
}

val localEnvironment = Properties().apply {
  rootProject.file(".env").takeIf { it.exists() }?.inputStream()?.use { load(it) }
}
fun environmentValue(name: String): String = providers.environmentVariable(name).orNull
  ?: localEnvironment.getProperty(name, "")
fun quoted(value: String) = "\"" + value.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n").replace("\r", "") + "\""

val fullScience = providers.gradleProperty("fullScience").orNull.toBoolean()
val pythonVersion = if (fullScience) "3.10" else "3.11"
val pythonCommand = providers.gradleProperty("buildPythonPath").orNull
val wheelDirectory = providers.gradleProperty("pythonWheelDirectory").orNull
val androidAbis = listOf("arm64-v8a", "armeabi-v7a", "x86", "x86_64")
val deviceAbi = providers.gradleProperty("deviceAbi").orNull
require(deviceAbi == null || deviceAbi in androidAbis) { "Unsupported deviceAbi: $deviceAbi" }

chaquopy {
  defaultConfig {
    version = pythonVersion
    pythonCommand?.let { buildPython(it) }
    pyc { src = false; pip = false }
    pip {
      wheelDirectory?.let { options("--no-index", "--find-links", it) }
      install("-r", "requirements.txt")
      if (fullScience) {
        install("scipy==1.8.1")
        install("scikit-learn==1.3.2")
        install("joblib==1.4.2")
        install("threadpoolctl==3.5.0")
      }
    }
  }
}

android {
  namespace = "com.example"
  compileSdk { version = release(36) { minorApiLevel = 1 } }

  defaultConfig {
    applicationId = "com.aistudio.pypocket.krmxvp"
    minSdk = 24
    buildConfigField("String", "PYTHON_VERSION", quoted(pythonVersion))
    ndk { abiFilters += deviceAbi?.let { listOf(it) } ?: androidAbis }
    targetSdk = 36
    versionCode = 1
    versionName = "1.0"

    testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
  }

  // App updates must use the original release signing key.
  signingConfigs {
    create("release") {
      val keystorePath = environmentValue("KEYSTORE_PATH").ifBlank { "${rootDir}/my-upload-key.jks" }
      storeFile = rootProject.file(keystorePath)
      storePassword = environmentValue("STORE_PASSWORD").ifBlank { null }
      keyAlias = "upload"
      keyPassword = environmentValue("KEY_PASSWORD").ifBlank { null }
    }
    create("debugConfig") {
      storeFile = file("${rootDir}/debug.keystore")
      storePassword = "android"
      keyAlias = "androiddebugkey"
      keyPassword = "android"
    }
  }

  buildTypes {
    release {
      // Direct provider credentials belong only in local debug builds.
      buildConfigField("String", "GEMINI_API_KEY", quoted(""))
      isCrunchPngs = false
      isMinifyEnabled = true
      isShrinkResources = true
      proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
      signingConfig = signingConfigs.getByName("release")
    }
    debug {
      buildConfigField("String", "GEMINI_API_KEY", quoted(environmentValue("GEMINI_API_KEY")))
      signingConfig = signingConfigs.getByName(if (rootProject.file("debug.keystore").exists()) "debugConfig" else "debug")
    }
  }
  compileOptions {
    sourceCompatibility = JavaVersion.VERSION_11
    targetCompatibility = JavaVersion.VERSION_11
  }
  buildFeatures {
    aidl = true
    compose = true
    buildConfig = true
  }
  testOptions { unitTests { isIncludeAndroidResources = true } }
  dependenciesInfo {
    includeInApk = false
    includeInBundle = true
  }
}

// Some unused dependencies are commented out below instead of being removed.
// This makes it easy to add them back in the future if needed.
dependencies {
  implementation(platform(libs.androidx.compose.bom))
  // implementation(libs.accompanist.permissions)
  implementation(libs.androidx.activity.compose)
  // implementation(libs.androidx.camera.camera2)
  // implementation(libs.androidx.camera.core)
  // implementation(libs.androidx.camera.lifecycle)
  // implementation(libs.androidx.camera.view)
  implementation(libs.androidx.compose.material.icons.core)
  implementation(libs.androidx.compose.material.icons.extended)
  implementation(libs.androidx.compose.material3)
  implementation(libs.androidx.compose.ui)
  implementation(libs.androidx.compose.ui.graphics)
  implementation(libs.androidx.compose.ui.tooling.preview)
  implementation(libs.androidx.core.ktx)
  implementation(libs.androidx.datastore.preferences)
  implementation(libs.androidx.lifecycle.runtime.compose)
  implementation(libs.androidx.lifecycle.runtime.ktx)
  implementation(libs.androidx.lifecycle.viewmodel.compose)
  // implementation(libs.androidx.navigation.compose)
  // implementation(libs.androidx.room.ktx)
  // implementation(libs.androidx.room.runtime)
  // implementation(libs.coil.compose)
  // implementation(libs.converter.moshi)
  implementation(libs.kotlinx.coroutines.android)
  implementation(libs.kotlinx.coroutines.core)
  // implementation(libs.logging.interceptor)
  // implementation(libs.moshi.kotlin)
  // implementation(libs.okhttp)
  // implementation(libs.play.services.location)
  // implementation(libs.retrofit)
  testImplementation(libs.androidx.compose.ui.test.junit4)
  testImplementation(libs.androidx.core)
  testImplementation(libs.androidx.junit)
  testImplementation(libs.junit)
  testImplementation("org.json:json:20240303")
  testImplementation(libs.kotlinx.coroutines.test)
  testImplementation(libs.robolectric)
  androidTestImplementation(platform(libs.androidx.compose.bom))
  androidTestImplementation(libs.androidx.compose.ui.test.junit4)
  androidTestImplementation(libs.androidx.espresso.core)
  androidTestImplementation(libs.androidx.junit)
  androidTestImplementation(libs.androidx.runner)
  debugImplementation(libs.androidx.compose.ui.test.manifest)
  debugImplementation(libs.androidx.compose.ui.tooling)
  // "ksp"(libs.androidx.room.compiler)
  // "ksp"(libs.moshi.kotlin.codegen)
}

tasks.register<Copy>("exportDebugApk") {
  dependsOn("assembleDebug")
  from(layout.buildDirectory.file("outputs/apk/debug/app-debug.apk"))
  into(file("${rootDir}/apk"))
  rename { "PyPocket-debug.apk" }
}

tasks.register<Copy>("exportReleaseApk") {
  dependsOn("assembleRelease")
  from(layout.buildDirectory.file("outputs/apk/release/app-release.apk"))
  into(file("${rootDir}/apk"))
  rename { "PyPocket-release.apk" }
}
