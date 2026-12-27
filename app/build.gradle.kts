// Single source of truth for the app version. Bump `appVersionName` for every
// release; CI tags it as `v<appVersionName>` and verifies the tag matches.
// `versionCode` is derived from it: MAJOR * 10000 + MINOR * 100 + PATCH.
val appVersionName = "1.1.0"

fun semverCode(name: String): Int {
  val match = Regex("""^(\d+)\.(\d+)\.(\d+)$""").matchEntire(name)
    ?: throw GradleException("Version must be MAJOR.MINOR.PATCH, got '$name'.")
  val (major, minor, patch) = match.destructured
  return major.toInt() * 10000 + minor.toInt() * 100 + patch.toInt()
}

val appVersionCode = semverCode(appVersionName)

// Resolves a build secret for BuildConfig: CI environment variable first, then the
// local .env file, else empty. Unlike the secrets plugin (which emits an unquoted
// empty for blank .env values and generates invalid Java), this always returns a
// bare string so the buildConfigField call below can quote it unconditionally.
fun buildConfigSecret(name: String): String {
  System.getenv(name)?.let { return it.trim().trim('"') }
  val envFile = rootProject.file(".env")
  if (envFile.exists()) {
    envFile.useLines { lines ->
      for (raw in lines) {
        val line = raw.trim()
        if (line.isEmpty() || line.startsWith("#")) continue
        if (line.substringBefore('=').trim() == name) {
          return line.substringAfter('=').trim().trim('"')
        }
      }
    }
  }
  return ""
}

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
  alias(libs.plugins.kotlin.serialization)
  alias(libs.plugins.google.devtools.ksp)
  alias(libs.plugins.secrets)
  alias(libs.plugins.ktlint)
}

ktlint {
  version.set(libs.versions.ktlint.get())
  android.set(true)
  outputToConsole.set(true)
}

android {
  namespace = "com.hypr.obsync"
  compileSdk { version = release(36) { minorApiLevel = 1 } }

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
      buildConfigField("boolean", "IS_GITHUB_DIST", "false")
    }
    create("github") {
      dimension = "distribution"
      buildConfigField("boolean", "IS_GITHUB_DIST", "true")
      buildConfigField("String", "GITHUB_OAUTH_CLIENT_ID", "\"\"")
      buildConfigField("String", "OAUTH_FUNCTION_BASE_URL", "\"\"")
      buildConfigField("String", "PLAY_CLOUD_PROJECT_NUMBER", "\"\"")
      buildConfigField("String", "BETTER_STACK_HOST", "\"\"")
      buildConfigField("String", "BETTER_STACK_TOKEN", "\"\"")
      signingConfig = signingConfigs.getByName("github")
    }
  }

  defaultConfig {
    applicationId = "com.hypr.obsync"
    minSdk = 31
    targetSdk = 36
    versionCode = appVersionCode
    versionName = appVersionName

    testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    buildConfigField("String", "GITHUB_APP_SLUG", "\"ob-sync\"")
    // Host of the Firebase Hosting page that handles the GitHub App install
    // redirect (play flavor manifest). Staging overrides this via CI env.
    manifestPlaceholders["firebaseWebHost"] = (System.getenv("FIREBASE_WEB_HOST") ?: "").trim().trim('"')
      .ifEmpty { "gen-lang-client-0817493717.firebaseapp.com" }
    val playCloudProjectNumber = (System.getenv("PLAY_CLOUD_PROJECT_NUMBER") ?: "").trim().trim('"')
    val privacyPolicyUrl = (System.getenv("PRIVACY_POLICY_URL") ?: "").trim().trim('"')
    buildConfigField("String", "PLAY_CLOUD_PROJECT_NUMBER", "\"$playCloudProjectNumber\"")
    buildConfigField("String", "PRIVACY_POLICY_URL", "\"$privacyPolicyUrl\"")
    // Quoted here (not via the secrets plugin) so blank CI values compile to "".
    buildConfigField("String", "GITHUB_OAUTH_CLIENT_ID", "\"${buildConfigSecret("GITHUB_OAUTH_CLIENT_ID")}\"")
    buildConfigField("String", "OAUTH_FUNCTION_BASE_URL", "\"${buildConfigSecret("OAUTH_FUNCTION_BASE_URL")}\"")
    buildConfigField("String", "BETTER_STACK_HOST", "\"${buildConfigSecret("BETTER_STACK_HOST")}\"")
    buildConfigField("String", "BETTER_STACK_TOKEN", "\"${buildConfigSecret("BETTER_STACK_TOKEN")}\"")
    ndk {
      abiFilters += listOf("arm64-v8a", "x86_64")
    }
  }

  androidResources {
    localeFilters += listOf("en")
  }

  packaging {
    jniLibs {
      useLegacyPackaging = true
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
  lint {
    error += "HardcodedText"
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
        create("pixel2Api31") {
          device = "Pixel 2"
          apiLevel = 31
          systemImageSource = "google_apis"
        }
      }
    }
    unitTests {
      isIncludeAndroidResources = true
      all {
        // Print each test as it starts/passes/fails so CI logs name the exact test that stalls.
        it.testLogging {
          events("started", "passed", "failed", "skipped")
        }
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

// Product-flavor signingConfig is overridden by the build type's signingConfig,
// so pin the github release variant to the dedicated GitHub signing key.
androidComponents {
  onVariants { variant ->
    if (variant.flavorName == "github") {
      variant.signingConfig?.setConfig(android.signingConfigs.getByName("github"))
      // The secrets plugin injects .env entries on the build type, which would
      // otherwise shadow the github flavor's empty defaults.
      listOf(
        "GITHUB_OAUTH_CLIENT_ID",
        "OAUTH_FUNCTION_BASE_URL",
        "PLAY_CLOUD_PROJECT_NUMBER",
        "BETTER_STACK_HOST",
        "BETTER_STACK_TOKEN",
      ).forEach { name ->
        variant.buildConfigFields?.put(
          name,
          com.android.build.api.variant.BuildConfigField("String", "\"\"", null),
        )
      }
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
  ignoreList.add("PLAY_CLOUD_PROJECT_NUMBER")
  ignoreList.add("PRIVACY_POLICY_URL")
  // Injected by defaultConfig above via buildConfigSecret(); the plugin would
  // otherwise override them with unquoted empties for blank .env values.
  ignoreList.add("GITHUB_OAUTH_CLIENT_ID")
  ignoreList.add("OAUTH_FUNCTION_BASE_URL")
  ignoreList.add("BETTER_STACK_HOST")
  ignoreList.add("BETTER_STACK_TOKEN")
}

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
  implementation(libs.androidx.navigation.compose)
  implementation(libs.androidx.profileinstaller)
  implementation(libs.androidx.room.ktx)
  implementation(libs.androidx.room.runtime)
  implementation(libs.androidx.work.runtime.ktx)
  implementation(libs.coil.compose)
  implementation(libs.converter.moshi)
  implementation(libs.kotlinx.coroutines.android)
  implementation(libs.kotlinx.coroutines.core)
  implementation(libs.kotlinx.serialization.json)
  debugImplementation(libs.logging.interceptor)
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
  "playImplementation"(libs.google.play.integrity)
}
