import com.google.gms.googleservices.GoogleServicesPlugin.MissingGoogleServicesStrategy

plugins {
  alias(libs.plugins.android.application)
  alias(libs.plugins.kotlin.compose)
  alias(libs.plugins.google.devtools.ksp)
  alias(libs.plugins.secrets)
  alias(libs.plugins.google.services)
  alias(libs.plugins.roborazzi)
}

// Single source of truth for the app version. Bump `mykeep.versionName` in gradle.properties
// (semantic version MAJOR.MINOR.PATCH); versionCode is derived from it so the two always match
// the GitHub release tag `v<versionName>`.
val appVersionName: String = providers.gradleProperty("mykeep.versionName").get()
val appVersionCode: Int = run {
  val parts = appVersionName.split(".").map { it.toInt() }
  require(parts.size == 3 && parts.all { it in 0..999 }) {
    "mykeep.versionName must be MAJOR.MINOR.PATCH (each 0-999), was '$appVersionName'"
  }
  parts[0] * 1_000_000 + parts[1] * 1_000 + parts[2]
}
val githubRepo = "ddastoor/MyKeep"
val releaseTag = "v$appVersionName"
val apkFileName = "MyKeep-$releaseTag.apk"

android {
  namespace = "com.example"
  compileSdk { version = release(37) { minorApiLevel = 0 } }

  defaultConfig {
    applicationId = "com.aistudio.mykeep.vqtxnb"
    minSdk = 24
    targetSdk = 37
    versionCode = appVersionCode
    versionName = appVersionName

    buildConfigField("String", "RELEASE_TAG", "\"$releaseTag\"")
    buildConfigField(
      "String",
      "RELEASE_PAGE_URL",
      "\"https://github.com/$githubRepo/releases/tag/$releaseTag\"",
    )
    buildConfigField(
      "String",
      "RELEASE_APK_URL",
      "\"https://github.com/$githubRepo/releases/download/$releaseTag/$apkFileName\"",
    )

    testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
  }

  // Do not remove or modify these signingConfigs. They are necessary for building, installing,
  // and updating Android apps in AI Studio.
  signingConfigs {
    create("release") {
      val keystorePath = System.getenv("KEYSTORE_PATH") ?: "${rootDir}/my-upload-key.jks"
      storeFile = file(keystorePath)
      storePassword = System.getenv("STORE_PASSWORD")
      keyAlias = "upload"
      keyPassword = System.getenv("KEY_PASSWORD")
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
      isCrunchPngs = false
      isMinifyEnabled = false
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
  // Message format shared with the Wear OS app in :wear.
  sourceSets { getByName("main") { kotlin.directories.add("../wear-protocol/src") } }
  testOptions {
    unitTests {
      isIncludeAndroidResources = true
      all { test ->
        // Use Google's Maven Central GCS mirror for Robolectric android-all SDK jars so shared CI
        // runners aren't hit by repo1.maven.org HTTP 429 rate limits.
        val repoUrl = providers.systemProperty("robolectric.dependency.repo.url")
          .orElse("https://maven-central.storage-download.googleapis.com/maven2")
          .get()
        test.systemProperty("robolectric.dependency.repo.url", repoUrl)
      }
    }
  }
  dependenciesInfo {
    includeInApk = false
    includeInBundle = true
  }
}

// Configure the Secrets Gradle Plugin to use .env and .env.example files
// to match the convention used in Web projects.
secrets {
  propertiesFileName = ".env"
  defaultPropertiesFileName = ".env.example"
  ignoreList.add("FIREBASE_APPCHECK_DEBUG_TOKEN")
}

// Prints the version info used by the release workflow (.github/workflows/release.yml).
tasks.register("printVersion") {
  val name = appVersionName
  val code = appVersionCode
  val tag = releaseTag
  val apk = apkFileName
  doLast {
    println("VERSION_NAME=$name")
    println("VERSION_CODE=$code")
    println("RELEASE_TAG=$tag")
    println("APK_NAME=$apk")
    println("WEAR_APK_NAME=MyKeep-Wear-$tag.apk")
  }
}

// Room writes each database version's schema to app/schemas. Commit them: MyKeepMigrationTest
// builds old databases from these files to check that migrations keep users' notes.
ksp { arg("room.schemaLocation", "$projectDir/schemas") }

googleServices { missingGoogleServicesStrategy = MissingGoogleServicesStrategy.WARN }

// Some unused dependencies are commented out below instead of being removed.
// This makes it easy to add them back in the future if needed.
dependencies {
  implementation(platform(libs.androidx.compose.bom))
  // implementation(platform(libs.firebase.bom))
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
  implementation(libs.androidx.navigation.compose)
  implementation(libs.androidx.room.ktx)
  implementation(libs.androidx.room.runtime)
  implementation(libs.coil.compose)
  implementation(libs.converter.moshi)
  // implementation(libs.firebase.ai)
  // implementation(libs.firebase.firestore)
  // implementation(libs.firebase.auth)
  // implementation(libs.androidx.credentials)
  // implementation(libs.androidx.credentials.play.services)
  // implementation(libs.googleid)
  // implementation(libs.firebase.appcheck.recaptcha)
  // implementation(libs.firebase.appcheck.debug)
  implementation(libs.kotlinx.coroutines.android)
  implementation(libs.kotlinx.coroutines.core)
  implementation(libs.logging.interceptor)
  implementation(libs.moshi.kotlin)
  implementation(libs.okhttp)
  implementation(libs.play.services.location)
  implementation(libs.play.services.auth)
  implementation(libs.mlkit.document.scanner)
  // QR codes for "Show as QR code" (pure Java, no camera needed).
  implementation(libs.zxing.core)
  implementation(libs.androidx.biometric)
  // Argon2id for PIN- and password-based keys (Bouncy Castle's pure-Java Argon2BytesGenerator).
  implementation(libs.bouncycastle.prov)
  // On-device OCR and QR code scanning for photos. Models are delivered by Google Play services
  // (requested at install time in the manifest) instead of inflating the APK.
  implementation(libs.play.services.mlkit.text.recognition)
  implementation(libs.play.services.mlkit.barcode.scanning)
  implementation(libs.androidx.documentfile)
  implementation(libs.play.services.wearable)
  implementation(libs.kotlinx.coroutines.play.services)
  implementation(libs.retrofit)
  // Background two-way sync with Google Tasks.
  implementation(libs.androidx.work.runtime.ktx)
  // Shrinks camera videos to 720p before they are kept and synced.
  implementation(libs.androidx.media3.transformer)
  implementation(libs.androidx.media3.effect)
  implementation(libs.androidx.media3.common)
  testImplementation(libs.androidx.compose.ui.test.junit4)
  testImplementation(libs.androidx.core)
  testImplementation(libs.androidx.junit)
  testImplementation(libs.junit)
  testImplementation(libs.kotlinx.coroutines.test)
  testImplementation(libs.robolectric)
  testImplementation(libs.androidx.work.testing)
  testImplementation(libs.roborazzi)
  testImplementation(libs.roborazzi.compose)
  testImplementation(libs.roborazzi.junit.rule)
  testImplementation(libs.roborazzi.accessibility.check)
  androidTestImplementation(platform(libs.androidx.compose.bom))
  androidTestImplementation(libs.androidx.compose.ui.test.junit4)
  androidTestImplementation(libs.androidx.espresso.core)
  androidTestImplementation(libs.androidx.junit)
  androidTestImplementation(libs.androidx.runner)
  debugImplementation(libs.androidx.compose.ui.test.manifest)
  debugImplementation(libs.androidx.compose.ui.tooling)
  "ksp"(libs.androidx.room.compiler)
  "ksp"(libs.moshi.kotlin.codegen)
}

// Headless UI checks (see TESTING.md). Layout-lint violations such as one-letter-per-line text,
// clipped text or squeezed buttons fail the tests; pass -PlayoutLintStrict=false to only report them.
tasks.withType<Test>().configureEach {
  systemProperty("layoutLint.strict", providers.gradleProperty("layoutLintStrict").getOrElse("true"))
}
