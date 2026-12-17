import com.google.gms.googleservices.GoogleServicesPlugin.MissingGoogleServicesStrategy

// Single source of truth for the app version. Bump `appVersionName` for every
// release; CI tags it as `v<appVersionName>` and verifies the tag matches.
// `versionCode` is derived from it: MAJOR * 10000 + MINOR * 100 + PATCH.
val appVersionName = "1.0.0"

fun semverCode(name: String): Int {
  val match = Regex("""^(\d+)\.(\d+)\.(\d+)$""").matchEntire(name)
    ?: throw GradleException("Version must be MAJOR.MINOR.PATCH, got '$name'.")
  val (major, minor, patch) = match.destructured
  return major.toInt() * 10000 + minor.toInt() * 100 + patch.toInt()
}

val appVersionCode = semverCode(appVersionName)

// CI sets RELEASE_TAG (and PREVIOUS_TAG when a previous release exists) so a
// mismatched tag or a non-increasing version fails the build before packaging.
providers.environmentVariable("RELEASE_TAG").orNull?.takeIf { it.isNotBlank() }?.let { releaseTag ->
  val expectedTag = "v$appVersionName"
  if (releaseTag != expectedTag) {
    throw GradleException(
      "RELEASE_TAG '$releaseTag' does not match appVersionName '$appVersionName' (expected '$expectedTag').",
    )
  }
  providers.environmentVariable("PREVIOUS_TAG").orNull?.takeIf { it.isNotBlank() }?.let { previousTag ->
    val previousName = previousTag.removePrefix("v")
    val previousCode = semverCode(previousName)
    if (appVersionCode <= previousCode) {
      throw GradleException(
        "versionCode $appVersionCode for '$appVersionName' must be greater than previous release '$previousTag' ($previousCode). Bump appVersionName.",
      )
    }
  }
}

plugins {
  alias(libs.plugins.android.application)
  alias(libs.plugins.kotlin.compose)
  alias(libs.plugins.google.devtools.ksp)
  alias(libs.plugins.secrets)
  alias(libs.plugins.google.services)
  alias(libs.plugins.ktlint)
}

ktlint {
  version.set(libs.versions.ktlint.get())
  android.set(true)
  outputToConsole.set(true)
}

android {
  namespace = "com.example"
  compileSdk { version = release(36) { minorApiLevel = 1 } }

  defaultConfig {
    applicationId = "com.aistudio.obsync.vxqmkz"
    minSdk = 24
    targetSdk = 36
    versionCode = appVersionCode
    versionName = appVersionName

    testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    buildConfigField("String", "GITHUB_APP_SLUG", "\"obsisync\"")
    ndk {
      abiFilters += listOf("arm64-v8a", "x86_64")
    }
  }

  packaging {
    jniLibs {
      useLegacyPackaging = true
    }
  }

  // Do not remove or modify these signingConfigs. They are necessary for building, installing,
  // and updating Android apps in AI Studio.
  signingConfigs {
    create("release") {
      val keystorePath = System.getenv("KEYSTORE_PATH") ?: "$rootDir/my-upload-key.jks"
      storeFile = file(keystorePath)
      storePassword = System.getenv("STORE_PASSWORD")
      keyAlias = "upload"
      keyPassword = System.getenv("KEY_PASSWORD")
    }
    create("github") {
      val keystorePath = System.getenv("GITHUB_KEYSTORE_PATH") ?: "$rootDir/my-github-key.jks"
      storeFile = file(keystorePath)
      storePassword = System.getenv("GITHUB_STORE_PASSWORD")
      keyAlias = System.getenv("GITHUB_KEY_ALIAS") ?: "github"
      keyPassword = System.getenv("GITHUB_KEY_PASSWORD")
    }
    create("debugConfig") {
      storeFile = file("$rootDir/debug.keystore")
      storePassword = "android"
      keyAlias = "androiddebugkey"
      keyPassword = "android"
    }
  }

  flavorDimensions += "distribution"
  productFlavors {
    create("play") {
      dimension = "distribution"
      isDefault = true
    }
    create("github") {
      dimension = "distribution"
    }
  }

  buildTypes {
    release {
      isCrunchPngs = false
      isMinifyEnabled = true
      isShrinkResources = true
      proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
      // Do not remove or modify this signingConfig assignment. It is necessary for Android apps in
      // AI Studio.
      signingConfig = signingConfigs.getByName("release")
    }
    debug {
      // Do not remove or modify this signingConfig assignment. It is necessary for Android apps in
      // AI Studio.
      signingConfig = signingConfigs.getByName("debugConfig")
    }
  }
  compileOptions {
    sourceCompatibility = JavaVersion.VERSION_11
    targetCompatibility = JavaVersion.VERSION_11
  }
  buildFeatures {
    compose = true
    buildConfig = true
  }
  sourceSets {
    getByName("androidTest").assets.srcDir("$projectDir/schemas")
  }
  testOptions {
    managedDevices {
      localDevices {
        create("pixel2Api36") {
          device = "Pixel 2"
          apiLevel = 36
          systemImageSource = "google_apis"
        }
        create("pixel2Api24") {
          device = "Pixel 2"
          apiLevel = 24
          systemImageSource = "google_apis"
        }
      }
    }
    unitTests {
      isIncludeAndroidResources = true
      all {
        val record = providers.gradleProperty("roborazzi.test.record").getOrElse("false")
        val verify = providers.gradleProperty("roborazzi.test.verify").getOrElse("false")
        it.systemProperty("roborazzi.test.record", record)
        it.systemProperty("roborazzi.test.verify", verify)
        it.systemProperty("roborazzi.output.dir", layout.buildDirectory.dir("outputs/roborazzi").get().asFile.absolutePath)
        it.systemProperty(
          "roborazzi.compare.output.dir",
          layout.buildDirectory.dir("outputs/roborazzi/compare").get().asFile.absolutePath,
        )
      }
    }
  }
  dependenciesInfo {
    includeInApk = false
    includeInBundle = true
  }
}

// The GitHub APK release is signed with its own key, isolated from the Play
// upload key. Only the githubRelease variant overrides the build type default.
val githubReleaseSigning = android.signingConfigs.getByName("github")

androidComponents {
  onVariants { variant ->
    if (variant.name == "githubRelease") {
      variant.signingConfig?.setConfig(githubReleaseSigning)
    }
  }
}

ksp {
  arg("room.schemaLocation", "$projectDir/schemas")
}

// Configure the Secrets Gradle Plugin to use .env and .env.example files
// to match the convention used in Web projects.
secrets {
  propertiesFileName = ".env"
  defaultPropertiesFileName = ".env.example"
  ignoreList.add("FIREBASE_APPCHECK_DEBUG_TOKEN")
}

googleServices { missingGoogleServicesStrategy = MissingGoogleServicesStrategy.WARN }

dependencies {
  implementation(platform(libs.androidx.compose.bom))
  implementation(libs.androidx.activity.compose)
  implementation(libs.androidx.browser)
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
  implementation(libs.androidx.room.ktx)
  implementation(libs.androidx.room.runtime)
  implementation(libs.androidx.work.runtime.ktx)
  implementation(libs.coil.compose)
  implementation(libs.converter.moshi)

  // Firebase auth, App Check and Google Credential Manager only ship in the
  // Play flavor; the github flavor is PAT-only and de-Googled.
  "playImplementation"(platform(libs.firebase.bom))
  "playImplementation"(libs.firebase.auth)
  "playImplementation"(libs.androidx.credentials)
  "playImplementation"(libs.androidx.credentials.play.services)
  "playImplementation"(libs.googleid)
  implementation(libs.kotlinx.coroutines.android)
  implementation(libs.kotlinx.coroutines.core)
  implementation(libs.logging.interceptor)
  implementation(libs.okhttp)
  implementation(libs.retrofit)
  testImplementation(libs.androidx.compose.ui.test.junit4)
  testImplementation(libs.roborazzi)
  testImplementation(libs.roborazzi.compose)
  testImplementation(libs.androidx.core)
  testImplementation(libs.androidx.junit)
  testImplementation(libs.androidx.work.testing)
  testImplementation(libs.junit)
  testImplementation(libs.kotlinx.coroutines.test)
  testImplementation(libs.robolectric)
  androidTestImplementation(platform(libs.androidx.compose.bom))
  androidTestImplementation(libs.androidx.compose.ui.test.junit4)
  androidTestImplementation(libs.androidx.espresso.core)
  androidTestImplementation(libs.androidx.junit)
  androidTestImplementation(libs.androidx.runner)
  androidTestImplementation(libs.androidx.room.testing)
  debugImplementation(libs.androidx.compose.ui.test.manifest)
  debugImplementation(libs.androidx.compose.ui.tooling)
  "ksp"(libs.androidx.room.compiler)
  "ksp"(libs.moshi.kotlin.codegen)
}

// Flavor+build-type configurations are created after evaluation by AGP.
afterEvaluate {
  dependencies {
    "playReleaseImplementation"(libs.firebase.appcheck.playintegrity)
    "playDebugImplementation"(libs.firebase.appcheck.debug)
  }
}
