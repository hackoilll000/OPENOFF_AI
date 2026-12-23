# Dependency Inventory, License Audit & Native Binary Report

Generated from `./gradlew :app:dependencies --configuration distRuntimeClasspath` and static inspection of `APK_Release/LocalVault-v1.3.6.apk` (`26,178,687 bytes`).  
Machine-readable SBOM: [`metadata/sbom-dependencies.cdx.json`](../metadata/sbom-dependencies.cdx.json) (CycloneDX 1.5).

---

## 1. Direct Runtime Dependencies (`distRuntimeClasspath`)

| Group:Artifact | Resolved Version | License | Telemetry / GMS | Notes |
| :--- | :--- | :--- | :---: | :--- |
| `androidx.activity:activity-compose` | `1.10.1` | Apache-2.0 | None | Edge-to-edge & Compose host |
| `androidx.camera:camera-camera2` | `1.5.0` | Apache-2.0 | None | CameraX backend |
| `androidx.camera:camera-core` | `1.5.0` | Apache-2.0 | None | CameraX core |
| `androidx.camera:camera-lifecycle` | `1.5.0` | Apache-2.0 | None | CameraX lifecycle binding |
| `androidx.camera:camera-view` | `1.5.0` | Apache-2.0 | None | CameraX PreviewView |
| `androidx.compose:compose-bom` | `2026.06.01` | Apache-2.0 | None | Compose version alignment |
| `androidx.compose.material:material-icons-core` | `1.7.8` | Apache-2.0 | None | Material icons |
| `androidx.compose.material:material-icons-extended` | `1.7.8` | Apache-2.0 | None | Extended icons (R8-shrunk in `dist`) |
| `androidx.compose.material3:material3` | `1.4.0` | Apache-2.0 | None | Material Design 3 |
| `androidx.compose.ui:ui` | `1.11.4` | Apache-2.0 | None | Compose UI |
| `androidx.compose.ui:ui-graphics` | `1.11.4` | Apache-2.0 | None | Compose graphics |
| `androidx.compose.ui:ui-tooling-preview` | `1.11.4` | Apache-2.0 | None | Preview annotations |
| `androidx.core:core-ktx` | `1.18.0` | Apache-2.0 | None | AndroidX Kotlin extensions |
| `androidx.core:core-splashscreen` | `1.0.1` | Apache-2.0 | None | Official SplashScreen API |
| `androidx.datastore:datastore-preferences` | `1.1.7` | Apache-2.0 | None | Local preferences |
| `androidx.lifecycle:lifecycle-runtime-compose` | `2.9.4` | Apache-2.0 | None | `collectAsStateWithLifecycle` |
| `androidx.lifecycle:lifecycle-runtime-ktx` | `2.9.4` | Apache-2.0 | None | Lifecycle coroutines |
| `androidx.lifecycle:lifecycle-viewmodel-compose` | `2.9.4` | Apache-2.0 | None | ViewModel integration |
| `androidx.room:room-ktx` | `2.7.0` | Apache-2.0 | None | Local SQLite DB coroutines |
| `androidx.room:room-runtime` | `2.7.0` | Apache-2.0 | None | Local SQLite DB |
| `androidx.work:work-runtime-ktx` | `2.10.0` | Apache-2.0 | None | Resumable download scheduling (adds `RECEIVE_BOOT_COMPLETED`) |
| `com.microsoft.onnxruntime:onnxruntime-android` | `1.21.0` | MIT | None | Prebuilt native `.so` inside Maven AAR |
| `com.squareup.moshi:moshi-kotlin` | `1.15.2` | Apache-2.0 | None | JSON serialization |
| `com.squareup.okhttp3:okhttp` | `4.12.0` | Apache-2.0 | None | HTTPS client + `VaultNetworkLock` interceptor |
| `com.squareup.retrofit2:converter-moshi` | `2.12.0` | Apache-2.0 | None | Hugging Face API converter |
| `com.squareup.retrofit2:retrofit` | `2.12.0` | Apache-2.0 | None | Hugging Face Hub API client |
| `io.coil-kt:coil-compose` | `2.7.0` | Apache-2.0 | None | Image loading |
| `io.github.ljcamargo:llamacpp-kotlin` | `0.5.3` | MIT | None | Bundles 6 ARM64 SIMD `librnllama*.so` |
| `org.jetbrains.kotlin:kotlin-stdlib` | `2.4.21` | Apache-2.0 | None | Kotlin runtime |
| `org.jetbrains.kotlinx:kotlinx-coroutines-android` | `1.10.2` | Apache-2.0 | None | Async coroutines |
| `org.jetbrains.kotlinx:kotlinx-coroutines-core` | `1.10.2` | Apache-2.0 | None | Coroutines core |
| `org.tensorflow:tensorflow-lite` | `2.16.1` | Apache-2.0 | None | Prebuilt native `.so` inside Maven AAR |

### Build-Time Plugin Note
- `com.google.gms.google-services` (`4.5.0`) is applied in root `build.gradle.kts` and `app/build.gradle.kts` with `MissingGoogleServicesStrategy.WARN`. **No Firebase runtime libraries are compiled into the APK**, but this plugin should be removed or gated off in standalone FOSS/F-Droid builds.
- `com.google.android.libraries.mapsplatform.secrets-gradle-plugin` (`2.0.1`) is applied for `.env` / `BuildConfig` support; no Google Maps SDK is included.

---

## 2. Bundled Native Libraries & 16 KB ELF Page-Size Audit (`APK_Release/LocalVault-v1.3.6.apk`)

Measured directly from ELF64 `PT_LOAD` program header `p_align` values:

| Library Path | Size (Bytes) | Min `PT_LOAD` Align | Android 15+/16+ 16 KB Ready | Source |
| :--- | ---: | :---: | :---: | :--- |
| `lib/arm64-v8a/libandroidx.graphics.path.so` | 10,096 | `0x4000` (16 KB) | **PASS** | AndroidX Graphics |
| `lib/arm64-v8a/libdatastore_shared_counter.so` | 7,112 | `0x4000` (16 KB) | **PASS** | AndroidX DataStore |
| `lib/arm64-v8a/libimage_processing_util_jni.so` | 32,544 | `0x4000` (16 KB) | **PASS** | CameraX |
| `lib/arm64-v8a/libsurface_util_jni.so` | 4,896 | `0x4000` (16 KB) | **PASS** | CameraX |
| `lib/arm64-v8a/libonnxruntime.so` | 19,158,736 | `0x4000` (16 KB) | **PASS** | ONNX Runtime 1.21.0 |
| `lib/arm64-v8a/libonnxruntime4j_jni.so` | 105,552 | `0x1000` (4 KB) | **WARN (Upgrade Needed)** | ONNX Runtime 1.21.0 |
| `lib/arm64-v8a/librnllama.so` | 5,561,224 | `0x4000` (16 KB) | **PASS** | `llamacpp-kotlin` 0.5.3 |
| `lib/arm64-v8a/librnllama_v8.so` | 5,562,856 | `0x4000` (16 KB) | **PASS** | `llamacpp-kotlin` 0.5.3 |
| `lib/arm64-v8a/librnllama_v8_2.so` | 5,570,824 | `0x4000` (16 KB) | **PASS** | `llamacpp-kotlin` 0.5.3 |
| `lib/arm64-v8a/librnllama_v8_2_dotprod.so` | 5,643,448 | `0x4000` (16 KB) | **PASS** | `llamacpp-kotlin` 0.5.3 |
| `lib/arm64-v8a/librnllama_v8_2_dotprod_i8mm.so` | 5,651,192 | `0x4000` (16 KB) | **PASS** | `llamacpp-kotlin` 0.5.3 |
| `lib/arm64-v8a/librnllama_v8_2_i8mm.so` | 5,636,792 | `0x4000` (16 KB) | **PASS** | `llamacpp-kotlin` 0.5.3 |
| `lib/arm64-v8a/libtensorflowlite_jni.so` | 3,401,672 | `0x1000` (4 KB) | **WARN (Upgrade Needed)** | TensorFlow Lite 2.16.1 |
| `lib/arm64-v8a/liblocalvault_core.so` | *Not bundled locally* | — | Configured (`-Wl,-z,max-page-size=16384`) | Requires vendored `stable-diffusion.cpp` + NDK r27 |

**Recommended Action:** Upgrade `onnxruntime-android` and migrate/upgrade `tensorflow-lite` (to a 16 KB-aligned LiteRT release) before submitting to Android 15+/16+ strict stores such as Samsung Galaxy Store.
