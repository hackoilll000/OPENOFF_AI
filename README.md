<div align="center">

```text
  ██████╗ ██████╗ ███████╗███╗   ██╗ ██████╗ ███████╗███████╗     █████╗ ██╗
 ██╔═══██╗██╔══██╗██╔════╝████╗  ██║██╔═══██╗██╔════╝██╔════╝    ██╔══██╗██║
 ██║   ██║██████╔╝█████╗  ██╔██╗ ██║██║   ██║█████╗  █████╗      ███████║██║
 ██║   ██║██╔═══╝ ██╔══╝  ██║╚██╗██║██║   ██║██╔══╝  ██╔══╝      ██╔══██║██║
 ╚██████╔╝██║     ███████╗██║ ╚████║╚██████╔╝██║     ██║         ██║  ██║██║
  ╚═════╝ ╚═╝     ╚══════╝╚═╝  ╚═══╝ ╚═════╝ ╚═╝     ╚═╝         ╚═╝  ╚═╝╚═╝
                        L O C A L V A U L T   E D I T I O N
```

# LocalVault (`OPENOFF AI`) — Offline AI & Local LLM Runner for Android

**Run quantized GGUF, ONNX, and TensorFlow Lite models directly on your Android phone with zero telemetry, zero ads, and a hard-enforced Offline Vault Lock.**

[![Version](https://img.shields.io/badge/Version-v1.3.6%20(code%209)-F5F1E8?style=for-the-badge&labelColor=141619)](CHANGELOG.md)
[![Android API 26+](https://img.shields.io/badge/Android-8.0%2B%20(API%2026%E2%80%9337)-F5F1E8?style=for-the-badge&logo=android&logoColor=F5F1E8&labelColor=141619)](app/build.gradle.kts)
[![Kotlin + Compose](https://img.shields.io/badge/Kotlin-Jetpack%20Compose%20M3-F5F1E8?style=for-the-badge&logo=kotlin&logoColor=F5F1E8&labelColor=141619)](app/src/main/java/com/example)
[![Zero Telemetry](https://img.shields.io/badge/Privacy-Zero%20Telemetry-10B981?style=for-the-badge&labelColor=141619)](SECURITY.md)
[![License File: MIT](https://img.shields.io/badge/LICENSE-MIT*-F5F1E8?style=for-the-badge&labelColor=141619)](LICENSE)
[![PRs Welcome](https://img.shields.io/badge/PRs-Welcome-D4AF37?style=for-the-badge&labelColor=141619)](CONTRIBUTING.md)
[![Subscribe on YouTube](https://img.shields.io/badge/Subscribe-TRB%20Fire%20Ops-FF0000?style=for-the-badge&logo=youtube&logoColor=white&labelColor=CC0000)](https://youtube.com/@trbfireops?si=guiDun6X6PYZ9Ri8)

[Download APK](#apk-download--verification) · [Features](#key-features) · [Screenshots](#screenshots) · [Build from Source](#build-from-source) · [Store Compatibility](docs/DISTRIBUTION_COMPATIBILITY.md) · [Security](SECURITY.md) · [Changelog](CHANGELOG.md) · [YouTube](https://youtube.com/@trbfireops?si=guiDun6X6PYZ9Ri8)

</div>

> **License Audit Note (`*`):** The root [`LICENSE`](LICENSE) file contains the MIT License, while [`NOTICE`](NOTICE) and [`DISCLAIMER.md`](DISCLAIMER.md) currently contain conflicting "All Rights Reserved" wording. See [`docs/DISTRIBUTION_COMPATIBILITY.md`](docs/DISTRIBUTION_COMPATIBILITY.md#3-f-droid--izzyondroid-eligibility-audit) before redistributing or submitting to F-Droid/IzzyOnDroid.

---

## Overview

**LocalVault** (`OPENOFF AI — LocalVault Edition`, package ID `com.aistudio.localvault.qzrmxk`) is an offline-first, privacy-focused Android application for running local open-weight AI models directly on-device—powered by **Kotlin**, **Jetpack Compose (Material 3)**, **`llama.cpp`**, **ONNX Runtime**, and **TensorFlow Lite**.

Once you download or import a compatible model file, **inference runs entirely on your phone with zero cloud accounts, zero API keys, zero ads, and zero analytics SDKs**. Toggle the top-bar **Offline / Vault Lock** at any time to hard-block every outbound network call inside the app process.

---

## APK Download & Verification

> **Important:** The verified `v1.3.6` APK is stored directly inside this repository at [`APK_Release/LocalVault-v1.3.6.apk`](APK_Release/LocalVault-v1.3.6.apk). It is **not** currently hosted on a GitHub Releases page, and it is signed with `debugConfig` for local sideloading (see [Signing & Store Status](docs/DISTRIBUTION_COMPATIBILITY.md#5-signing-update-identity--key-management-guide)).

### How to Download the APK Directly (Project File Explorer → Raw View)

1. Open the **Project File Explorer** (or repository file browser).
2. Navigate to the **`APK_Release/`** folder.
3. Click **`LocalVault-v1.3.6.apk`**.
4. Click **Raw View** (or **Download raw file**) to save the APK to your device.
5. Verify the SHA-256 checksum before installing (recommended).

| Property | Value |
| :--- | :--- |
| **File Path** | `APK_Release/LocalVault-v1.3.6.apk` |
| **Version** | `1.3.6` (`versionCode: 9`) |
| **Build Variant** | `dist` (R8-minified, resource-shrunk) |
| **ABI** | `arm64-v8a` |
| **Size** | **~25 MB** (`26,178,687` bytes) |
| **Min / Target SDK** | Android 8.0 (API 26) / API 37 |
| **SHA-256 Checksum** | `df58b0042084cb83a8ce687a05751e65b05736c68f81bb67e1e2833deba660e5` |
| **Checksums File** | [`APK_Release/SHA256SUMS.txt`](APK_Release/SHA256SUMS.txt) |
| **APK Signature (v2)** | `CN=Android Debug, O=Android, C=US` (`958846f34641c028bb7f5558f9fa0e10b91d4756ff49b5912b3b79b8978ca980`) |

```bash
sha256sum APK_Release/LocalVault-v1.3.6.apk
# Expected: df58b0042084cb83a8ce687a05751e65b05736c68f81bb67e1e2833deba660e5
```

---

## Key Features

### Implemented & Bundled in the Local `v1.3.6` APK
- **Offline LLM Inference (`llama.cpp` 0.5.3):** Runs quantized `.gguf` language models locally with 6 ARM64 SIMD variants (`librnllama*.so`: baseline, v8, v8.2, dotprod, i8mm, dotprod+i8mm).
- **Multi-Runtime Architecture:** Bundles `llama.cpp` (`0.5.3`), **ONNX Runtime** (`1.21.0`), and **TensorFlow Lite** (`2.16.1`) with unified routing across **Chat**, **Studio**, **Hub**, **Vault**, and **Monitor** tabs.
- **Hugging Face Model Hub Browser:** Search repositories, inspect remote GGUF headers via HTTP Range requests, and download user-selected models with resumable foreground notifications (`Pause` / `Resume` / `Cancel`), parallel range streams, and SHA-256 checks.
- **Zero-Permission Local Model Import:** Import local `.gguf`, `.onnx`, or `.tflite` files via Android Storage Access Framework (SAF). No `READ_EXTERNAL_STORAGE` or `READ_MEDIA_*` permissions requested.
- **Auto-GGUF Metadata & Template Parser:** Reads architecture, context length, quantization type, `tokenizer.chat_template`, EOS/BOS tokens, and stop tokens; includes manual overrides (`Auto`, `ChatML`, `Llama-3`, `Gemma`, `Phi`, `Mistral`).
- **CameraX Live Object Detection:** Dedicated `LiveObjectDetectorScreen` using Jetpack CameraX (`1.5.0`) + TFLite detection decoder (camera permission requested only when opened).
- **Hard-Enforced Offline Vault Lock:** Top-bar lock activates `VaultNetworkLock`, blocking all outbound OkHttp calls inside the app process—even Hub search and downloads.
- **Encrypted Local Storage:** Chats, drafts, system prompts, and optional gated Hugging Face tokens are encrypted at rest with **AES-256-GCM** via Android Keystore (`allowBackup="false"`, cleartext traffic disabled).
- **Hardware-Aware Guardrails & Thermal Monitor:** Probes RAM, CPU cores, SIMD flags, and thermal status; applies safe `n_ctx` caps, `mmap`/zRAM budgeting with an optional user override, and a crash-loop watchdog.
- **Adaptive Performance & Custom Styling:** Ships with 4 themes (`System`, `Light`, `Gunmetal`, `AMOLED`), 9 accent presets (`Signature`, `Obsidian Gold`, `Rose Quartz`, `Deep Emerald`, `Monochrome`, `Electric Slate`, `Nordic Ice`, `Amber Sand`, `Cyber Mint`), 3 message styles, 3 code block themes, and 4 graphics modes (`Auto`, `Smooth`, `Fast`, and zero-FX **`Optimize`** mode).
- **Android Platform Polish, Guided Intro & GitHub Self-Updater:** `core-splashscreen`, **Welcome Intro + 3-step Interactive Tutorial** (introducing what LocalVault is, its purpose, capabilities, and creator before starting the guided setup), Home Screen widget, launcher shortcuts, `ACTION_SEND` share target, off-main-thread Markdown rendering, local diagnostic logs, **GitHub Releases automatic & manual update manager** (HTTPS-only, SHA-256 & signing-certificate continuity check, anti-downgrade, Android `PackageInstaller`), and **TRB Fire Ops** YouTube About card.

### Conditional / Build-Time Native Backends (`liblocalvault_core.so`)
- **`stable-diffusion.cpp` (Image / Video Generation) & `whisper.cpp` (Native GGUF/BIN STT):** Wired into `native-core/CMakeLists.txt` and enforced in GitHub Actions (`.github/workflows/build-android-release.yml`) with `-PenableNativeBuild=true -PstrictNativeBuild=true`.
- **Local Container Status:** `native-core/third_party/stable-diffusion.cpp/src/` and `whisper.cpp` are **not vendored** in this workspace, so `APK_Release/LocalVault-v1.3.6.apk` has `NATIVE_CORE_ENABLED=false` and `NATIVE_SD_ENABLED=false`. Use ONNX/System STT or compile from source with vendored native repositories + NDK r27 for diffusion/Whisper C++ support.

---

## Screenshots

| Chat (Offline) | Model Hub | Local Vault | Hardware Monitor |
| :---: | :---: | :---: | :---: |
| ![Chat Preview](docs/screenshots/chat_preview.jpg) | ![Hub Preview](docs/screenshots/hub_preview.jpg) | ![Vault Preview](docs/screenshots/vault_preview.jpg) | ![Monitor Preview](docs/screenshots/monitor_preview.jpg) |

> **Preview Notice:** As documented in [`DISCLAIMER.md`](DISCLAIMER.md), the images above are illustrative design preview mockups. Real-device screenshots are still pending for `fastlane/metadata/android/en-US/images/phoneScreenshots/`.

---

## System Requirements & Model RAM Guide

| Requirement | Minimum | Recommended |
| :--- | :--- | :--- |
| **Android OS** | Android 8.0 Oreo (API 26) | Android 12–15+ |
| **CPU Architecture** | `arm64-v8a` (for `APK_Release` `dist` APK) | ARMv8.2+ with `dotprod` / `i8mm` |
| **RAM** | 4 GB (for 0.5B–1.5B `Q4_K_M`) | 6 GB+ (1.5B–4B) / 8 GB+ (7B–8B `IQ3_M`/`Q4_K_M`) |
| **Free Storage** | ~100 MB app + model size | 4 GB+ free for quantized models |

---

## Distribution & Open-Source App Store Compatibility

We maintain a verified, evidence-based compatibility audit across open-source and alternative Android distribution ecosystems (no fabricated approvals or percentages):

- **Full Matrix & F-Droid Audit:** [`docs/DISTRIBUTION_COMPATIBILITY.md`](docs/DISTRIBUTION_COMPATIBILITY.md)
- **Dependency Inventory, Licenses & 16 KB ELF Audit:** [`docs/DEPENDENCY_INVENTORY.md`](docs/DEPENDENCY_INVENTORY.md)
- **CycloneDX 1.5 SBOM:** [`metadata/sbom-dependencies.cdx.json`](metadata/sbom-dependencies.cdx.json)
- **Centralized Metadata:** [`metadata/app-metadata.json`](metadata/app-metadata.json)
- **Fastlane Store Metadata:** [`fastlane/metadata/android/en-US/`](fastlane/metadata/android/en-US/)

| Ecosystem | Current Readiness | Summary |
| :--- | :--- | :--- |
| **Direct APK (`APK_Release/`)** | Ready (Local) | `25 MB`, `arm64-v8a`, R8-minified, SHA-256 verified |
| **GitHub Releases / Obtainium / Orion** | Ready Once Released | Publish tagged Release with release-signed APK |
| **IzzyOnDroid** | 3 Blockers | Needs release key, license alignment, and tagged Release asset (already ≤ 30 MB!) |
| **F-Droid (Main Repo)** | 5 Blockers | License conflict, `google-services` plugin, unpinned `vendor_deps.sh`, prebuilt AAR `.so` audit, signing |
| **Accrescent** | 3 Blockers | Requires `bundletool` `.apks` split bundle, release key, allowlist registration |
| **Samsung Galaxy Store** | 3 Blockers | Release key, ADV verification, and 16 KB alignment update for 2 upstream AAR `.so` files |

---

## Installation Guide (Sideloading Local APK)

1. Download `APK_Release/LocalVault-v1.3.6.apk` via **Project File Explorer → `APK_Release/` → Raw View**.
2. Optionally verify the SHA-256 checksum matches `APK_Release/SHA256SUMS.txt`.
3. On your Android device, open the `.apk` file and allow **Install unknown apps** for your file manager when prompted.
4. Launch **LocalVault**, open **Hub** to download a quantized model (or **Vault** to import a local `.gguf`/`.onnx`/`.tflite` file via SAF), and toggle **Offline Lock** ON anytime for air-gapped use.

> Because this APK is sideloaded outside Google Play and currently uses a `debugConfig` signature, Android/Google Play Protect may display a standard unknown-developer prompt. Only install APKs from trusted sources whose checksum matches `SHA256SUMS.txt`.

---

## Build from Source

### Prerequisites
- **Android Studio** (modern release supporting AGP `9.1.1` / Gradle `9.3.1`)
- **JDK 17**
- **Android SDK** (`compileSdk 37`, `minSdk 26`)
- **Optional (custom `liblocalvault_core.so`):** Android NDK `27.2.12479018` & CMake `3.22.1`

### Build Commands
```bash
# 1. Clone repository
git clone https://github.com/hackoilll000/OPENOFF_AI.git
cd OPENOFF_AI

# 2. Run JVM & Robolectric unit tests
./gradlew :app:testDebugUnitTest

# 3. Build debug APK (bundled llama.cpp, ONNX Runtime, TFLite)
./gradlew :app:assembleDebug

# 4. Build R8-optimized arm64-v8a dist APK (auto-updates APK_Release/ & SHA256SUMS.txt)
./gradlew :app:assembleDist -x lintVitalAnalyzeDist -x lintVitalDist

# 5. Optional: Vendor native C++ sources & build strict native core (NDK r27 + CMake 3.22.1)
chmod +x native-core/scripts/vendor_deps.sh
./native-core/scripts/vendor_deps.sh
./gradlew :app:assembleDebug -PenableNativeBuild=true -PstrictNativeBuild=true
```

---

## Architecture Overview

```text
+-----------------------------------------------------------------------+
|                Presentation Layer (Kotlin / Jetpack Compose M3)       |
|  Chat · Studio · Hub · Vault · Monitor · LiveObjectDetector (CameraX) |
|  AppThemeEngine (4 modes, 9 accents) · UiPerformanceProfile           |
+----------------------------------+------------------------------------+
                                   | StateFlow (batched token updates)
+----------------------------------v------------------------------------+
|                   Application & Persistence Layer                     |
|  MainViewModel · LocalModelManager · PipelineManager                  |
|  Room DB + DataStore · KeystoreManager (AES-256-GCM)                  |
|  VaultNetworkLock (OkHttp allowlist & hard-block) · WorkManager · SAF |
+----------------------------------+------------------------------------+
                                   | Dispatchers.IO / Dispatchers.Default
+----------------------------------v------------------------------------+
|                  Hardware Guardrails & Diagnostics                    |
|  GgufHeaderParser · ModelMetadataParser · RamBudgetCalculator         |
|  ThermalMonitor · CrashLoopWatchdog · LocalDiagnosticLogger           |
+----------------------------------+------------------------------------+
                                   | JNI / AAR Runtimes
+----------------------------------v------------------------------------+
|                       On-Device Inference Layer                       |
|  Bundled: llama.cpp (librnllama*.so) · ONNX Runtime · TensorFlow Lite |
|  Optional C++20: liblocalvault_core.so (stable-diffusion / whisper)   |
+-----------------------------------------------------------------------+
```

See [`docs/ARCHITECTURE_BLUEPRINT.md`](docs/ARCHITECTURE_BLUEPRINT.md) for the full design blueprint.

---

## Privacy & Security Model

- **Zero Runtime Telemetry:** Confirmed via `distRuntimeClasspath` inspection — **0** Firebase, Google Play Services, Analytics, Crashlytics, or Ads runtime libraries.
- **Hard Network Lock:** `VaultNetworkLock` blocks every outbound OkHttp request when enabled; otherwise restricts Hugging Face Hub traffic to official HF/CDN hosts and restricts GitHub Release self-update checks/downloads strictly to `api.github.com`, `github.com`, and `*.githubusercontent.com` over HTTPS.
- **Local Encryption:** `KeystoreManager` encrypts chats, drafts, system prompts, and optional HF tokens with Android Keystore **AES-256-GCM**.
- **Backup & Cleartext Disabled:** `android:allowBackup="false"`, `android:usesCleartextTraffic="false"`, and strict `network_security_config.xml` / `data_extraction_rules.xml`.
- **Full Policy & Disclosure:** Read [`SECURITY.md`](SECURITY.md).

---

## Known Limitations & Troubleshooting

| Issue | Explanation / Fix |
| :--- | :--- |
| **"Native stable-diffusion.cpp backend is not compiled in this APK (`NATIVE_CORE_ENABLED=false`)"** | The local `APK_Release/LocalVault-v1.3.6.apk` does not include `liblocalvault_core.so` because `stable-diffusion.cpp/src/` is not vendored locally. Run `vendor_deps.sh` and build via CI (`.github/workflows/build-android-release.yml`) with `-PstrictNativeBuild=true`. |
| **"Native whisper.cpp decoder is not compiled in this APK"** | Use a single-file CTC/Transducer `.onnx` ASR model or enable **System Default STT** in **Monitor**, or vendor `whisper.cpp` and compile `native-core`. |
| **Lag / warmth during long sessions** | Switch Graphics Mode to **`Optimize`** (removes animations, sound effects, and haptics), lower `n_ctx` / thread count, or choose a smaller quantized model (e.g., `Q4_K_M` 0.5B–1.5B on 4–6 GB RAM phones). |
| **Cannot download models in Hub** | Check whether the top-bar **Offline / Vault Lock** is enabled. Toggle it off temporarily to browse/download from Hugging Face. |
| **16 KB page-size warning (Android 15+/16+)** | `librnllama*.so` and `libonnxruntime.so` are 16 KB aligned, while `libonnxruntime4j_jni.so` (1.21.0) and `libtensorflowlite_jni.so` (2.16.1) are currently 4 KB aligned (`0x1000`). See [`docs/DEPENDENCY_INVENTORY.md`](docs/DEPENDENCY_INVENTORY.md). |

---

## FAQ

**Does LocalVault bundle any AI model weights?**  
No. You choose which open-weight models to download from Hugging Face or import locally via SAF, and you are responsible for each model's license.

**Does it work in Airplane Mode?**  
Yes. Once a compatible model is saved locally, chat and supported local inference run without any internet connection.

**Is LocalVault on F-Droid or IzzyOnDroid yet?**  
Not yet. Fastlane metadata and a full eligibility audit are prepared in [`docs/DISTRIBUTION_COMPATIBILITY.md`](docs/DISTRIBUTION_COMPATIBILITY.md), with remaining blockers clearly documented (license conflict resolution, production signing key, tagged GitHub Release, and native ref pinning).

**Can I help verify LocalVault on my phone?**  
Yes! Open a [Bug Report](.github/ISSUE_TEMPLATE/bug_report.yml) or pull request with your device SoC, RAM, Android version, and model benchmark results.

---

## Roadmap

- [x] Offline GGUF inference via bundled `llama.cpp` + multi-runtime ONNX Runtime & TFLite
- [x] Zero-telemetry verified dependency graph + AES-256-GCM vault + `VaultNetworkLock`
- [x] Zero-FX `Optimize` graphics mode, 9 accent presets, tab state caching & parallel Range downloads
- [x] CameraX live object detection screen + splash screen, widget, shortcuts & `ACTION_SEND` share target
- [x] Fastlane metadata, CycloneDX SBOM, and 17-platform distribution compatibility audit
- [ ] Resolve `LICENSE` vs `NOTICE`/`DISCLAIMER.md` wording & cut production release-signed GitHub Release
- [ ] Upgrade ONNX Runtime / LiteRT AARs for full 16 KB ELF alignment across every `.so`
- [ ] Pin commit SHAs in `native-core/scripts/vendor_deps.sh` for reproducible native builds
- [ ] Add authentic real-device screenshots to `fastlane/metadata/android/en-US/images/phoneScreenshots/`
- [ ] Gate or remove `google-services` Gradle plugin on standalone FOSS branch
- [ ] Complete `CompanionDependencyManagerTest.kt` unit test coverage

---

## Contributing, Code of Conduct & Security

- **Contributing Guidelines:** [`CONTRIBUTING.md`](CONTRIBUTING.md)
- **Code of Conduct:** [`CODE_OF_CONDUCT.md`](CODE_OF_CONDUCT.md)
- **Security & Privacy Policy:** [`SECURITY.md`](SECURITY.md)
- **Changelog:** [`CHANGELOG.md`](CHANGELOG.md)
- **Social Launch Kit:** [`docs/SOCIAL_LAUNCH_KIT.md`](docs/SOCIAL_LAUNCH_KIT.md)

---

## Disclaimer, Credits & License

Originally created by **TRB Fire Ops** (**Ayush Mondal** — YouTube: [**TRB Fire Ops — Subscribe**](https://youtube.com/@trbfireops?si=guiDun6X6PYZ9Ri8), December 19, 2026).  
Maintainers do **not** host, train, censor, endorse, or distribute third-party AI model weights. See [`DISCLAIMER.md`](DISCLAIMER.md) and [`NOTICE`](NOTICE) for full notices and third-party attributions.

Repository license file: [`LICENSE`](LICENSE) (MIT License — see audit note above regarding conflicting wording in `NOTICE` and `DISCLAIMER.md`).
