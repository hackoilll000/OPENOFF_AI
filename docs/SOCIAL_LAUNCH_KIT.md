# Social Launch & Community Sharing Kit

Copy-paste ready templates for announcing **LocalVault (`OPENOFF AI`)**. No exaggerated claims, fake stats, or spam—customize links after publishing a tagged GitHub Release.

---

## 1. Reddit (`r/LocalLLaMA`, `r/androidapps`, `r/FOSS`)

**Title:** `LocalVault v1.3.6 — Offline Android AI Runner (llama.cpp + ONNX + TFLite, zero telemetry, AES-256-GCM vault)`

**Body:**
> I built **LocalVault**, an Android app for running local open-weight models directly on your phone using Kotlin + Jetpack Compose (M3), `llama.cpp`, ONNX Runtime, and TensorFlow Lite—with zero analytics, ads, Firebase runtime deps, or accounts.
>
> **What's inside right now:**
> - Offline GGUF chat via bundled `llama.cpp` (`arm64-v8a`, 6 SIMD variants)
> - Hugging Face Hub browser with remote GGUF header inspection, resumable foreground downloads, and SHA-256 checks
> - Local `.gguf` / `.onnx` / `.tflite` import via Android SAF (no broad storage permissions)
> - Top-bar **Offline / Vault Lock** that hard-blocks all outbound OkHttp calls inside the app
> - AES-256-GCM encrypted local chats, drafts, and system prompts (Android Keystore; `allowBackup="false"`)
> - Hardware-aware RAM guardrails, thermal monitoring, and an **Optimize** zero-FX mode to cut lag and heat
> - CameraX live object detection screen + ONNX/TFLite pipelines
>
> **Transparency note:** No model weights are bundled. The prebuilt `dist` APK (`~25 MB`, `arm64-v8a`) does not bundle `liblocalvault_core.so` (`stable-diffusion.cpp` / `whisper.cpp`) yet unless built via CI/NDK with vendored sources.
>
> Repo: https://github.com/hackoilll000/OPENOFF_AI
> Feedback, device benchmarks, and PRs (especially on Android 15/16 devices and low-RAM phones) are very welcome!

---

## 2. Hacker News (`Show HN`)

**Title:** `Show HN: LocalVault – Offline Android runner for GGUF, ONNX, and TFLite models`

**Comment:**
> Hi HN, I'm Ayush (creator of OPENOFF AI / LocalVault). I built an Android app in Kotlin + Jetpack Compose to run quantized open-weight models locally without cloud accounts, telemetry, or broad storage permissions.
>
> Highlights:
> - Bundled `llama.cpp` (0.5.3), ONNX Runtime (1.21.0), and TensorFlow Lite (2.16.1) in a ~25 MB `arm64-v8a` R8-shrunk APK
> - OkHttp domain allowlist + one-tap hard Offline Vault Lock
> - Android Keystore AES-256-GCM encrypted local chats and drafts (`allowBackup=false`)
> - Hardware probing (RAM budget, SIMD flags, thermal throttling) + zero-FX `Optimize` UI mode
>
> Known trade-offs documented honestly in the repo: local container APKs don't yet include `liblocalvault_core.so` (`stable-diffusion.cpp` / `whisper.cpp`), two upstream Maven AAR JNI libs are still 4 KB aligned (`libonnxruntime4j_jni.so`, `libtensorflowlite_jni.so`), and a dedicated production release signing key is queued before F-Droid/IzzyOnDroid submission.
>
> Source & compatibility audit: https://github.com/hackoilll000/OPENOFF_AI

---

## 3. X / Twitter

> Built **LocalVault v1.3.6** — an offline-first Android AI runner for local GGUF, ONNX & TFLite models.
>
> - Zero telemetry / ads / accounts
> - One-tap OkHttp Offline Vault Lock
> - AES-256-GCM encrypted chats
> - 25 MB `arm64-v8a` APK
> - Open source + Fastlane metadata
>
> https://github.com/hackoilll000/OPENOFF_AI
>
> #Android #LocalLLM #OfflineAI #OpenSource #LlamaCpp #Privacy

---

## 4. LinkedIn

> Excited to share **LocalVault (`OPENOFF AI`) v1.3.6**, an offline-first Android AI runner built with Kotlin, Jetpack Compose (Material 3), `llama.cpp`, ONNX Runtime, and TensorFlow Lite.
>
> Key engineering focus areas:
> • **Privacy & isolation:** zero Firebase/analytics runtime SDKs, HTTPS allowlist, one-tap Vault Network Lock, and Android Keystore AES-256-GCM encrypted local storage.
> • **Performance on real phones:** hardware-aware RAM guardrails, `mmap` budgeting, thermal monitoring, tab state caching, and a zero-FX `Optimize` graphics mode.
> • **Distribution readiness:** Fastlane metadata, CycloneDX SBOM, 16 KB ELF page-size audit, and an honest cross-store compatibility matrix covering F-Droid, IzzyOnDroid, Obtainium, Accrescent, and more.
>
> Explore the repository: https://github.com/hackoilll000/OPENOFF_AI
>
> #AndroidDev #Kotlin #JetpackCompose #OnDeviceAI #PrivacyEngineering #OpenSource

---

## 5. GitHub Discussions / Release Announcement Template

**Title:** `LocalVault v1.3.6 — Distribution Compatibility, Optimize Mode & Metadata Upgrade`

- **APK:** `APK_Release/LocalVault-v1.3.6.apk` (`25 MB`, `arm64-v8a`, `minSdk 26`, `targetSdk 37`)
- **SHA-256:** `df58b0042084cb83a8ce687a05751e65b05736c68f81bb67e1e2833deba660e5`
- **Highlights:** Zero-FX `Optimize` mode, 3 new accent presets, high-contrast snackbar theme, Fastlane metadata, CycloneDX SBOM, and full Phase 15 compatibility audit (`docs/DISTRIBUTION_COMPATIBILITY.md`).
- **Known Limitations:** `NATIVE_CORE_ENABLED=false` in the local prebuilt APK; local `dist` APK uses `debugConfig` signing until a dedicated release keystore is wired in CI.

---

## 6. FOSS / Privacy Communities (Mastodon, Lemmy, Matrix)

> Introducing **LocalVault (`OPENOFF AI`) v1.3.6**: an Android runner for local GGUF, ONNX, and TFLite models with zero telemetry, zero ads, no GMS/Firebase runtime dependencies, SAF/Photo Picker file access, and a hard-enforced Offline Vault Lock. Full F-Droid/IzzyOnDroid/Obtainium audit & Fastlane metadata included honestly in `docs/DISTRIBUTION_COMPATIBILITY.md`.
>
> https://github.com/hackoilll000/OPENOFF_AI
