import java.util.Properties

plugins {
  alias(libs.plugins.android.application)
  alias(libs.plugins.compose.compiler)
  alias(libs.plugins.kotlin.serialization)
}

// Signing credentials are loaded from keystore.properties (gitignored) or
// environment variables. Release builds are signed only when all four values
// are present; otherwise the release variant falls back to unsigned so local
// debug builds still succeed.
val keystoreProps = Properties().apply {
    val file = rootProject.file("keystore.properties")
    if (file.exists()) file.inputStream().use { load(it) }
}
fun cred(key: String): String? =
    keystoreProps.getProperty(key) ?: System.getenv(key)

val ksFile = cred("KEYSTORE_FILE")
val ksPassword = cred("KEYSTORE_PASSWORD")
val ksAlias = cred("KEY_ALIAS")
val ksKeyPassword = cred("KEY_PASSWORD")
val hasReleaseSigning = ksFile != null && ksPassword != null &&
    ksAlias != null && ksKeyPassword != null

android {
    namespace = "com.madeinhk.cantonesevoicekeyboard"
    compileSdk {
        version = release(37) { minorApiLevel = 0 }
    }

    defaultConfig {
        applicationId = "com.madeinhk.cantonesevoicekeyboard"
        minSdk = 32
        targetSdk = 36
        versionCode = 95
        versionName = "1.0"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        ndk {
            abiFilters += listOf("arm64-v8a")
        }
    }

    // The Qwen ASR model is delivered as THREE on-demand Play Asset Delivery
    // packs so each stays under Play's 512 MiB per-pack ceiling. Shard 1 +
    // tokenizer files live in :model_pack_a; shards 2..3 live in :model_pack_b..c.
    // See scripts/reshard_model.py for the build-time split.
    assetPacks += listOf(":model_pack_a", ":model_pack_b", ":model_pack_c")


    signingConfigs {
        if (hasReleaseSigning) {
            create("release") {
                storeFile = rootProject.file(ksFile!!)
                storePassword = ksPassword
                keyAlias = ksAlias
                keyPassword = ksKeyPassword
            }
        }
    }

    buildTypes {
        release {
            buildConfigField("boolean", "INTERNAL_TOOLS", "false")
            buildConfigField("boolean", "INTERNAL_TRACK", "false")
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro", "native-lm-rules.pro")
            if (hasReleaseSigning) {
                signingConfig = signingConfigs.getByName("release")
            }
        }
        create("internal") {
            initWith(getByName("release"))
            matchingFallbacks += listOf("release")
            buildConfigField("boolean", "INTERNAL_TOOLS", "false")
            buildConfigField("boolean", "INTERNAL_TRACK", "true")
            if (hasReleaseSigning) {
                signingConfig = signingConfigs.getByName("release")
            }
        }
        debug {
            buildConfigField("boolean", "INTERNAL_TOOLS", "true")
            buildConfigField("boolean", "INTERNAL_TRACK", "true")
            // Side-by-side diagnostics when the installed Play app has a different signing key.
            if (providers.gradleProperty("voiceBenchmark").orElse("false").get().toBoolean()) {
                applicationIdSuffix = ".voicebenchmark"
            }
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures {
      compose = true
      aidl = false
      buildConfig = true
      shaders = false
    }

    androidResources {
        val ignores = mutableListOf(
            "!.svn", "!.git", "!.ds_store", "!*.scc", ".*", "<dir>_*",
            "!CVS", "!thumbs.db", "!picasa.ini", "!*~",
            "*.md", "*.aff", "en_US.dic", "en_GB.dic", "README_en_US.txt",
            "compiled_vocabulary.json", "provenance.json",
            "revision.txt",
        )
        ignores.add("typing")
        ignoreAssetsPattern = ignores.joinToString(":")
        noCompress += listOf("ctbl")
    }

    packaging {
      resources {
        excludes += "/META-INF/{AL2.0,LGPL2.1}"
        excludes += "DebugProbesKt.bin"
      }
    }

    testOptions {
      unitTests.isIncludeAndroidResources = true

      screenshotTests.create("screenshotTest") {
        engineVersion = libs.versions.screenshot.get()
        targetVariants.add("debug")

        dependencies {
          implementation(libs.androidx.compose.ui.tooling)
          implementation(libs.screenshot.validation.api)
        }
      }
    }
}

androidComponents {
    onVariants { variant ->
        // The exact same scenario driver supplies unit assertions and screenshots.
        (variant as com.android.build.api.variant.HasHostTests).hostTests.values.forEach { hostTest ->
            hostTest.sources.kotlin?.addStaticSourceDirectory("src/scenarioTest/java")
        }
        (variant as com.android.build.api.variant.HasTestSuites).suites.values.forEach { suite ->
            suite.sources.filterIsInstance<com.android.build.api.variant.TestSuiteSourceSet.HostJar>().forEach { source ->
                source.kotlin?.addStaticSourceDirectory("src/scenarioTest/java")
            }
        }
    }

    beforeVariants(selector().withBuildType("release")) { variantBuilder ->
        (variantBuilder as com.android.build.api.variant.HasHostTestsBuilder)
            .hostTests
            .getValue(com.android.build.api.variant.HostTestBuilder.UNIT_TEST_TYPE)
            .enable = true
    }
    beforeVariants(selector().withBuildType("internal")) { variantBuilder ->
        (variantBuilder as com.android.build.api.variant.HasHostTestsBuilder)
            .hostTests
            .getValue(com.android.build.api.variant.HostTestBuilder.UNIT_TEST_TYPE)
            .enable = true
    }
}

kotlin {
    jvmToolchain(17)
}

dependencies {
  val composeBom = platform(libs.androidx.compose.bom)
  implementation(composeBom)
  androidTestImplementation(composeBom)

  // Play Asset Delivery (model download / location resolution)
  implementation(libs.play.asset.delivery)

  // Core Android dependencies
  implementation(libs.androidx.autofill)
  implementation(libs.androidx.core)
  implementation(libs.androidx.lifecycle.runtime)
  implementation(libs.androidx.activity.compose)
  implementation(libs.kotlinx.coroutines.android)

  // Arch Components
  implementation(libs.androidx.lifecycle.runtime.compose)
  implementation(libs.androidx.lifecycle.viewmodel)
  // Play Asset Delivery also uses WorkManager; pin its current runtime explicitly.
  implementation(libs.androidx.work.runtime)

  // Compose
  implementation(libs.androidx.compose.ui)
  implementation(libs.androidx.compose.ui.tooling.preview)
  implementation(libs.androidx.compose.material3)
  // Tooling
  debugImplementation(libs.androidx.compose.ui.tooling)
  // Instrumented tests
  androidTestImplementation(libs.androidx.compose.ui.test.junit4)
  debugImplementation(libs.androidx.compose.ui.test.manifest)

  // Local tests: jUnit, coroutines, Android runner
  testImplementation(libs.junit)
  testImplementation(libs.json)
  testImplementation(libs.kotlinx.coroutines.test)

  // Instrumented tests: jUnit rules and runners
  androidTestImplementation(libs.androidx.test.core)
  androidTestImplementation(libs.androidx.test.ext.junit)
  androidTestImplementation(libs.androidx.test.runner)

  // Navigation
  implementation(libs.androidx.navigation3.ui)
  implementation(libs.androidx.navigation3.runtime)
}

// Baseline updates are deliberately separate; this gate only validates checked-in images.
tasks.register("verifyKeyboard") {
    group = "verification"
    description = "Verify keyboard event sequences, screenshot baselines, and debug assembly."
    dependsOn("testDebugUnitTest", "testDebugScreenshotTestDefaultTestSuite", "assembleDebug")
}

tasks.register<Exec>("verifyReleaseAssets") {
    group = "verification"
    description = "Verify required distribution notices are present in source assets."
    commandLine("python3", rootProject.file("scripts/verify_release_assets.py").absolutePath,
        "--project", rootProject.projectDir.absolutePath)
}

tasks.register("verifyRelease") {
    group = "verification"
    description = "Verify keyboard regressions, release lint, and release unit tests."
    dependsOn("verifyKeyboard", "lintRelease", "testReleaseUnitTest", "verifyReleaseAssets")
}

// Opt-in host JNI integration tests use the same Rust exports as Android.
tasks.withType<Test>().configureEach {
    providers.gradleProperty("productEvalSessions").orNull?.let {
        inputs.file(File(it)).withPropertyName("productEvalSessionsFile")
        systemProperty("product.eval.sessions", it)
    }
    providers.gradleProperty("productEvalReport").orNull?.let {
        systemProperty("product.eval.report", it)
    }
    providers.gradleProperty("bilingualAssets").orNull?.let {
        inputs.dir(File(it)).withPropertyName("bilingualAssetsDir")
        systemProperty("bilingual.assets", it)
    }
    providers.gradleProperty("englishNativeLibrary").orNull?.let {
        inputs.file(File(it)).withPropertyName("englishNativeLib")
        systemProperty("english.native.library", it)
        systemProperty("java.library.path", File(it).parent)
    }
}
