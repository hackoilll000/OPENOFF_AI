import com.google.gms.googleservices.GoogleServicesPlugin.MissingGoogleServicesStrategy
import java.security.MessageDigest
import java.util.Properties

plugins {
  alias(libs.plugins.android.application)
  alias(libs.plugins.kotlin.compose)
  alias(libs.plugins.google.devtools.ksp)
  alias(libs.plugins.secrets)
  alias(libs.plugins.google.services)
}

val versionPropsFile = rootProject.file("version.properties")
val versionProps = Properties().apply {
  if (versionPropsFile.exists()) {
    versionPropsFile.inputStream().use { load(it) }
  }
}
val appVersionMajor = versionProps.getProperty("VERSION_MAJOR", "1").trim().toIntOrNull() ?: 1
val appVersionMinor = versionProps.getProperty("VERSION_MINOR", "2").trim().toIntOrNull() ?: 2
val appVersionPatch = versionProps.getProperty("VERSION_PATCH", "0").trim().toIntOrNull() ?: 0
val appVersionCode = versionProps.getProperty("VERSION_CODE", "2").trim().toIntOrNull() ?: 2
val appVersionName = "$appVersionMajor.$appVersionMinor.$appVersionPatch"

// Native C++20 inference build:
//   - Defaults to enableNativeBuild=true (set in gradle.properties and defaulted here).
//   - Strictly requires complete native-core/CMakeLists.txt + stable-diffusion.cpp (CMakeLists.txt + src/ + ggml/)
//     when -PstrictNativeBuild=true (enforced in GitHub Actions CI).
//   - Override explicitly with `-PenableNativeBuild=false` only for pure Kotlin/JVM dev builds.
val explicitNativeFlag: Boolean? =
    providers.gradleProperty("enableNativeBuild").orNull?.toBooleanStrictOrNull()
val enableNativeBuild: Boolean =
    explicitNativeFlag ?: true
val strictNativeBuild: Boolean =
    providers.gradleProperty("strictNativeBuild").orNull?.toBooleanStrictOrNull() ?: false
val nativeCoreCmakeFile = file("${rootDir}/native-core/CMakeLists.txt")
val nativeCorePresent: Boolean =
    nativeCoreCmakeFile.exists()
val sdDir = file("${rootDir}/native-core/third_party/stable-diffusion.cpp")
val sdSourcePresent: Boolean =
    file("${sdDir}/CMakeLists.txt").exists() &&
        file("${sdDir}/src").isDirectory &&
        file("${sdDir}/ggml/CMakeLists.txt").exists()
val whisperSourcePresent: Boolean =
    file("${rootDir}/native-core/third_party/whisper.cpp/CMakeLists.txt").exists() &&
        file("${rootDir}/native-core/third_party/whisper.cpp/src").isDirectory
val sherpaPrebuiltPresent: Boolean =
    file("${rootDir}/native-core/third_party/sherpa-onnx").listFiles()?.isNotEmpty() == true
val llamaCoreSourcePresent: Boolean =
    file("${rootDir}/native-core/third_party/llama.cpp/CMakeLists.txt").exists() &&
        file("${rootDir}/native-core/third_party/llama.cpp/src").isDirectory
val llamaLatestSourcePresent: Boolean =
    file("${projectDir}/src/main/cpp/llama.cpp/CMakeLists.txt").exists() ||
        file("${projectDir}/src/main/cpp/llama_latest/CMakeLists.txt").exists() ||
        file("${rootDir}/native-core/third_party/llama_latest/CMakeLists.txt").exists()
val sdkRootPath: String? = System.getenv("ANDROID_SDK_ROOT") ?: System.getenv("ANDROID_HOME")
val hasNdkToolchain: Boolean = sdkRootPath?.let { root ->
    file("${root}/ndk").listFiles()?.isNotEmpty() == true &&
        file("${root}/cmake").listFiles()?.isNotEmpty() == true
} ?: false
val useNativeCoreCmake: Boolean =
    enableNativeBuild && nativeCorePresent && (sdSourcePresent || llamaCoreSourcePresent || whisperSourcePresent) && hasNdkToolchain

if (strictNativeBuild && (!enableNativeBuild || !useNativeCoreCmake || !sdSourcePresent)) {
    throw GradleException(
        "Strict native build gate failed: enableNativeBuild=$enableNativeBuild, " +
            "nativeCorePresent=$nativeCorePresent, sdSourcePresent=$sdSourcePresent " +
            "(requires CMakeLists.txt, src/, and ggml/CMakeLists.txt under ${sdDir}), " +
            "hasNdkToolchain=$hasNdkToolchain. Run ./native-core/scripts/vendor_deps.sh first."
    )
}
if (!useNativeCoreCmake) {
    logger.warn(
        "LocalVault WARNING: liblocalvault_core.so will NOT be compiled (NATIVE_CORE_ENABLED=false). " +
            "enableNativeBuild=$enableNativeBuild, nativeCorePresent=$nativeCorePresent, " +
            "sdSourcePresent=$sdSourcePresent (missing src/ or ggml/ in ${sdDir}), " +
            "hasNdkToolchain=$hasNdkToolchain. Run ./native-core/scripts/vendor_deps.sh and build with -PstrictNativeBuild=true."
    )
}
val enableVulkanBackend: Boolean =
    providers.gradleProperty("enableVulkan").orNull?.toBooleanStrictOrNull() ?: false
val enableMultimodalBackend: Boolean =
    providers.gradleProperty("enableMultimodal").orNull?.toBooleanStrictOrNull() ?: true
val nativeAbiList: List<String> = providers.gradleProperty("nativeAbis")
    .orNull
    ?.split(",")
    ?.map { it.trim() }
    ?.filter { it.isNotEmpty() }
    ?: listOf("arm64-v8a")

android {
  namespace = "com.example"
  compileSdk { version = release(37) { minorApiLevel = 0 } }

  defaultConfig {
    applicationId = "com.aistudio.localvault.qzrmxk"
    minSdk = 26
    targetSdk = 37
    versionCode = appVersionCode
    versionName = appVersionName

    testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"

    buildConfigField("boolean", "NATIVE_CORE_ENABLED", useNativeCoreCmake.toString())
    buildConfigField("boolean", "NATIVE_SD_ENABLED", (useNativeCoreCmake && sdSourcePresent).toString())
    buildConfigField("boolean", "NATIVE_LATEST_ENABLED", (enableNativeBuild && !useNativeCoreCmake && llamaLatestSourcePresent).toString())
    buildConfigField("boolean", "NATIVE_LEGACY_ENABLED", "false")
    buildConfigField("boolean", "NATIVE_MULTIMODAL_ENABLED", (useNativeCoreCmake && enableMultimodalBackend).toString())
    buildConfigField("boolean", "STRICT_ZERO_TELEMETRY", "true")

    if (enableNativeBuild) {
      ndk {
        abiFilters += nativeAbiList
      }
    }

    if (useNativeCoreCmake) {
      externalNativeBuild {
        cmake {
          cppFlags += listOf("-std=c++20", "-O3", "-fvisibility=hidden", "-ffunction-sections", "-fdata-sections")
          arguments += listOf(
              "-DCMAKE_BUILD_TYPE=Release",
              "-DANDROID_STL=c++_shared",
              "-DANDROID_PLATFORM=android-26",
              "-DLOCALVAULT_ENABLE_SD=${if (sdSourcePresent) "ON" else "OFF"}",
              "-DLOCALVAULT_ENABLE_LLAMA=${if (llamaCoreSourcePresent) "ON" else "OFF"}",
              "-DLOCALVAULT_ENABLE_WHISPER=${if (whisperSourcePresent) "ON" else "OFF"}",
              "-DLOCALVAULT_ENABLE_SHERPA=${if (sherpaPrebuiltPresent) "ON" else "OFF"}",
              "-DLOCALVAULT_ENABLE_VULKAN=${if (enableVulkanBackend) "ON" else "OFF"}",
              "-DLOCALVAULT_ENABLE_KLEIDIAI=OFF",
          )
        }
      }
    }
  }

  if (useNativeCoreCmake) {
    externalNativeBuild {
      cmake {
        path = nativeCoreCmakeFile
        version = "3.22.1"
      }
    }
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
    create("dist") {
      initWith(getByName("release"))
      signingConfig = signingConfigs.getByName("debugConfig")
      isMinifyEnabled = true
      isShrinkResources = true
      ndk {
        abiFilters.clear()
        abiFilters += listOf("arm64-v8a")
      }
      matchingFallbacks += listOf("release", "debug")
      proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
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

  packaging {
    jniLibs {
      // Extract .so files on install so dlopen() finds native libraries reliably on SDK 26–35+
      // while CMake still links with -Wl,-z,max-page-size=16384 for Android 15+/16+ 16 KB pages.
      useLegacyPackaging = true
      // Exclude legacy 32-bit x86 emulator lib (keeps arm64-v8a, armeabi-v7a, and x86_64).
      excludes += "**/x86/*.so"
    }
    resources {
      excludes += "/META-INF/{AL2.0,LGPL2.1}"
    }
  }

  testOptions { unitTests { isIncludeAndroidResources = true } }

  dependenciesInfo {
    includeInApk = false
    includeInBundle = true
  }
}

// Configure the Secrets Gradle Plugin to use .env and .env.example files
secrets {
  propertiesFileName = ".env"
  defaultPropertiesFileName = ".env.example"
  ignoreList.add("FIREBASE_APPCHECK_DEBUG_TOKEN")
}

googleServices { missingGoogleServicesStrategy = MissingGoogleServicesStrategy.WARN }

// Zero telemetry / zero tracking: Firebase, Analytics, Crashlytics, and Ads SDKs are intentionally
// excluded from this build configuration.
dependencies {
  implementation(platform(libs.androidx.compose.bom))
  implementation(libs.androidx.activity.compose)
  implementation(libs.androidx.compose.material.icons.core)
  implementation(libs.androidx.compose.material.icons.extended)
  implementation(libs.androidx.compose.material3)
  implementation(libs.androidx.compose.ui)
  implementation(libs.androidx.compose.ui.graphics)
  implementation(libs.androidx.compose.ui.tooling.preview)
  implementation(libs.androidx.core.ktx)
  implementation(libs.androidx.core.splashscreen)
  implementation(libs.androidx.datastore.preferences)
  implementation(libs.androidx.lifecycle.runtime.compose)
  implementation(libs.androidx.lifecycle.runtime.ktx)
  implementation(libs.androidx.lifecycle.viewmodel.compose)
  // implementation(libs.androidx.navigation.compose) // Unused (tab state switching in MainActivity)
  implementation(libs.androidx.room.ktx)
  implementation(libs.androidx.room.runtime)
  implementation(libs.coil.compose)
  implementation(libs.converter.moshi)
  implementation(libs.kotlinx.coroutines.android)
  implementation(libs.kotlinx.coroutines.core)
  implementation(libs.llamacpp.kotlin)
  implementation(libs.onnxruntime.android)
  implementation(libs.tensorflow.lite)
  implementation(libs.androidx.work.runtime.ktx)
  implementation(libs.androidx.camera.core)
  implementation(libs.androidx.camera.camera2)
  implementation(libs.androidx.camera.lifecycle)
  implementation(libs.androidx.camera.view)
  implementation(libs.moshi.kotlin)
  implementation(libs.okhttp)
  implementation(libs.retrofit)

  // Intentionally disabled to guarantee zero Firebase, tracking, or telemetry dependencies:
  // implementation(platform(libs.firebase.bom))
  // implementation(libs.firebase.ai)
  // implementation(libs.firebase.firestore)
  // implementation(libs.firebase.auth)
  // implementation(libs.firebase.appcheck.recaptcha)
  // implementation(libs.firebase.appcheck.debug)
  // implementation(libs.logging.interceptor) // Disabled in production to avoid leaking prompts/tokens

  testImplementation(libs.androidx.compose.ui.test.junit4)
  testImplementation(libs.androidx.core)
  testImplementation(libs.androidx.junit)
  testImplementation(libs.junit)
  testImplementation(libs.kotlinx.coroutines.test)
  testImplementation(libs.robolectric)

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

abstract class PublishApkTask : org.gradle.api.DefaultTask() {
  @get:org.gradle.api.tasks.InputFile
  abstract val sourceApk: org.gradle.api.file.RegularFileProperty

  @get:org.gradle.api.tasks.OutputDirectory
  abstract val releaseDir: org.gradle.api.file.DirectoryProperty

  @get:org.gradle.api.tasks.Input
  abstract val targetApkName: org.gradle.api.provider.Property<String>

  @org.gradle.api.tasks.TaskAction
  fun publish() {
    val src = sourceApk.get().asFile
    if (!src.exists()) return
    val dir = releaseDir.get().asFile
    dir.mkdirs()
    val outName = targetApkName.get()
    dir.listFiles { f -> f.isFile && f.extension.equals("apk", ignoreCase = true) }
        ?.forEach { if (it.name != outName) it.delete() }
    val dst = dir.resolve(outName)
    src.copyTo(dst, overwrite = true)

    val digest = MessageDigest.getInstance("SHA-256")
    dst.inputStream().use { input ->
      val buf = ByteArray(64 * 1024)
      while (true) {
        val n = input.read(buf)
        if (n <= 0) break
        digest.update(buf, 0, n)
      }
    }
    val sha = digest.digest().joinToString("") { "%02x".format(it) }
    dir.resolve("SHA256SUMS.txt").writeText("$sha  $outName\n")
  }
}

val publishDebugApkToReleaseFolder = tasks.register<PublishApkTask>("publishDebugApkToReleaseFolder") {
  group = "distribution"
  description = "Copies the latest debug APK into /APK_Release/LocalVault-v<version>.apk and updates SHA256SUMS.txt."
  dependsOn("packageDebug")
  sourceApk.set(layout.buildDirectory.file("outputs/apk/debug/app-debug.apk"))
  releaseDir.set(rootProject.layout.projectDirectory.dir("APK_Release"))
  targetApkName.set("LocalVault-v${appVersionName}.apk")
}

val publishDistApkToReleaseFolder = tasks.register<PublishApkTask>("publishDistApkToReleaseFolder") {
  group = "distribution"
  description = "Copies the R8-optimized dist APK into /APK_Release/LocalVault-v<version>.apk and updates SHA256SUMS.txt."
  mustRunAfter("packageDist")
  sourceApk.set(layout.buildDirectory.file("outputs/apk/dist/app-dist.apk"))
  releaseDir.set(rootProject.layout.projectDirectory.dir("APK_Release"))
  targetApkName.set("LocalVault-v${appVersionName}.apk")
}

tasks.configureEach {
  if (name == "assembleDist") {
    finalizedBy(publishDistApkToReleaseFolder)
  }
}

