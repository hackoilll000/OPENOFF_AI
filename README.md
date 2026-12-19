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

### **OPENOFF AI (`LocalVault`)**
**100% Offline, Air-Gapped Local LLM & AI Model Runner for Android**

[![License: MIT](https://img.shields.io/badge/License-MIT-F5F1E8?style=for-the-badge&labelColor=141619)](LICENSE)
[![Platform: Android](https://img.shields.io/badge/Platform-Android%208.0%2B%20(API%2026%2B)-F5F1E8?style=for-the-badge&logo=android&logoColor=F5F1E8&labelColor=141619)](app/build.gradle.kts)
[![Offline-First](https://img.shields.io/badge/Privacy-100%25%20Offline%20%2F%20Air--Gapped-10B981?style=for-the-badge&labelColor=141619)](SECURITY.md)
[![Kotlin](https://img.shields.io/badge/Kotlin-Jetpack%20Compose%20M3-F5F1E8?style=for-the-badge&logo=kotlin&logoColor=F5F1E8&labelColor=141619)](app/src/main/java/com/example)
[![C++ Native Core](https://img.shields.io/badge/Engine-C%2B%2B%20llama.cpp%20%2F%20JNI-F5F1E8?style=for-the-badge&logo=cplusplus&logoColor=F5F1E8&labelColor=141619)](native-core)
[![PRs Welcome](https://img.shields.io/badge/PRs-Welcome-D4AF37?style=for-the-badge&labelColor=141619)](CONTRIBUTING.md)

[Architecture](#architecture-overview) · [Build Local APK](#getting-started--build-instructions) · [Security](SECURITY.md) · [Contributing](CONTRIBUTING.md)

</div>

---

## Overview & Philosophy

Cloud AI assistants trade convenience for subscriptions, rate limits, censorship filters, and constant prompt surveillance. Every question you type travels to remote servers you do not control.

**OPENOFF AI** (internally referenced as **LocalVault**) moves inference back onto hardware you physically own: your Android phone. Once a quantized model is stored locally, **zero bytes leave the device during inference**—even in Airplane Mode. There are no accounts, no API keys, no analytics SDKs, no ads, and no cloud kill-switches.

Designed around a signature **Gun Metallic Black & Creamy White** interface (`#141619` / `#F5F1E8`), the app pairs an ultra-lean adaptive UI engine (smooth from low-RAM phones up to 120 Hz flagships) with a production `llama.cpp` native execution pipeline.

---

## Screenshots

| Chat UI (Offline) | Model Hub | Local Vault | Hardware Monitor |
| :---: | :---: | :---: | :---: |
| ![Chat Preview](docs/screenshots/chat_preview.jpg) | ![Hub Preview](docs/screenshots/hub_preview.jpg) | ![Vault Preview](docs/screenshots/vault_preview.jpg) | ![Monitor Preview](docs/screenshots/monitor_preview.jpg) |

> **Tip for Releases:** Replace or supplement with live Airplane Mode & Model Settings captures from a physical Android device inside `docs/screenshots/`.

---

## Key Features

- **Offline Inference Engine:** Runs quantized GGUF models directly on-device via `llama.cpp` (`arm64-v8a`, `armeabi-v7a`, `x86_64`) with zero network dependency during prompt processing or token generation.
- **Hugging Face Model Hub Browser:** Search, filter (`LLM`, `Code`, `Vision`, `Uncensored`, `Audio`, `TTS`, `Image`), inspect remote GGUF headers via HTTP Range requests, and download models with resumable foreground notifications (Pause / Resume / Cancel) and SHA-256 verification.
- **Uncensored & Custom Model Support:** Download standard open-weights or uncensored/abliterated GGUF models straight from Hugging Face, or import your own `.gguf` / `.onnx` files from device storage via Android SAF (no broad storage permissions required).
- **Auto-GGUF Metadata & Template Analyzer:** Parses `general.architecture`, `tokenizer.chat_template`, `tokenizer.ggml.eos_token_id`, context length, and quantization type on load; auto-extracts stop tokens (`<|im_end|>`, `<|eot_id|>`, `<end_of_turn>`, `<|end|>`, `</s>`) and provides manual fallback templates (`ChatML`, `Llama-3`, `Gemma`, `Phi`, `Mistral`).
- **Hardware-Aware Safety & Acceleration:** Dynamically probes RAM, CPU P/E cores, SIMD flags (`dotprod`, `fp16`, `i8mm`, `bf16`, `sve`), and thermals. Safely caps `n_ctx` (`2048–4096`), selects optimal thread counts, keeps Flash Attention opt-in for older ARM GPU stability, supports optional Vulkan GPU offload, and blocks risky loads before Android's Low Memory Killer triggers.
- **Zero-Telemetry Privacy & Vault Lock:** No Firebase Analytics, Crashlytics, Ads, or tracking SDKs. Toggle the top-bar **Offline / Vault Lock** pill anytime to hard-block every outbound network call inside OkHttp. Chats, drafts, system prompts, and optional HF tokens are encrypted at rest with **AES-256-GCM** backed by Android Keystore.
- **Adaptive Performance Engine (`UiPerformanceProfile`):** Automatically classifies devices into `TIER_LOW` (<= 3 GB RAM / Power Saver / Reduce Motion), `TIER_BALANCED` (4–6 GB RAM), and `TIER_HIGH` (8 GB+ RAM, Android 12+) to eliminate frame drops and battery drain across every hardware tier.
- **Signature Theme & OS Polish:** Ships with **Gunmetal Cream** (default dark) and **Creamy Gunmetal** (default light), optional True AMOLED Pitch Black, Obsidian Gold, Rose Quartz, Deep Emerald, Monochrome, Electric Slate, and Material You Dynamic Color—plus `core-splashscreen`, Android 13+ monochrome themed icon, launcher shortcuts, Home Screen Widget, `ACTION_SEND` share target, smart haptics, and opt-in `SoundPool` cues.
- **Zero-Jank Chat Workspace:** Throttled 40 ms token batching, smart auto-scroll with floating *Jump to bottom* pill, off-main-thread Markdown AST + syntax-highlighting LRU cache, collapsible `<think>` blocks, per-conversation auto-saved drafts, swipe-to-pin / swipe-to-delete history with 5-second Undo, copy/edit/regenerate actions, and Markdown export.

---

## Architecture Overview

```text
+-------------------------------------------------------------------------+
|                    Android Presentation Layer (Kotlin)                  |
|  Jetpack Compose (M3) · AppThemeEngine · UiPerformanceProfile           |
|  Chat / Hub / Vault / Studio / Monitor · Splash · Shortcuts · Widget    |
+-----------------------------------+-------------------------------------+
                                    | StateFlow (40ms batched tokens)
+-----------------------------------v-------------------------------------+
|                    Application & Persistence Layer                      |
|  MainViewModel · FeedbackController · UiSoundEngine (SoundPool)         |
|  Room DB (AES-256-GCM encrypted chats/drafts) · DataStore Preferences   |
|  VaultNetworkLock (OkHttp Hard-Block) · HuggingFaceRepository · SAF     |
+-----------------------------------+-------------------------------------+
                                    | Dispatchers.IO / Dispatchers.Default
+-----------------------------------v-------------------------------------+
|                   Analysis & Memory Guardrail Layer                     |
|  GgufHeaderParser (EOS/BOS, template, stops) · RamBudgetCalculator      |
|  CrashLoopWatchdog · ThermalMonitor · Off-Main Markdown LRU Cache       |
+-----------------------------------+-------------------------------------+
                                    | JNI / ParcelFileDescriptor (model_fd)
+-----------------------------------v-------------------------------------+
|                   Native Inference Layer (C++ / native-core)            |
|  Bundled multi-ABI llama.cpp (librnllama*.so: arm64-v8a/v7a/x86_64)     |
|  Optional custom C++20 liblocalvault_core.so (-PenableNativeBuild=true) |
|  Zero network sockets ·mmap/no-mmap fallback · CPU/Vulkan backends      |
+-------------------------------------------------------------------------+
```

---

## Local APK Output (Personal Use)

- **Local Folder:** `APK_Release/LocalVault-v1.2.0.apk` (`versionCode: 2`, ~24 MB, R8-optimized & resource-shrunk, multi-ABI bundled `llama.cpp`)
- **GitHub Exclusion:** `*.apk` binaries are excluded via `.gitignore` so APKs stay strictly in your local project explorer.
- **Min Android:** Android 8.0 Oreo (API 26)
- **Recommended RAM:** 4 GB+ for 0.5B–1.5B (`Q4_K_M`), 6 GB+ for 1.5B–3B (`Q4_K_M`), 8 GB+ for 4B–8B (`IQ3_M` / `Q4_K_M`)

<details>
<summary>Latest Local APK SHA-256 Checksum</summary>

```text
31498e3436b5da6eec8aee8e86e5ec7964697388b0554e23e5326904371d8b11
```

Verify locally:
```bash
sha256sum APK_Release/LocalVault-v1.2.0.apk
```
</details>

---

## Getting Started & Build Instructions

### Prerequisites
- **Android Studio** (Meerkat / Narwhal or newer)
- **JDK 17** (or compatible bundled JBR)
- **Android SDK** (compileSdk 37, minSdk 26)
- **Optional (custom C++ native build only):** Android NDK `27.2.12479018` & CMake `3.22.1`

### 1. Clone the Repository
```bash
git clone https://github.com/hackoilll000/OPENOFF_AI.git
cd OPENOFF_AI
```

### 2. Build the Debug APK (uses bundled multi-ABI `llama.cpp`)
```bash
./gradlew assembleDebug
```
Output APK: `app/build/outputs/apk/debug/app-debug.apk`

### 3. Run Unit & Robolectric Tests
```bash
./gradlew :app:testDebugUnitTest
```

### 4. Optional: Build Custom C++ `native-core` (`liblocalvault_core.so`)
If `native-core/third_party/llama.cpp` sources and the Android NDK/CMake are installed:
```bash
./gradlew assembleDebug -PenableNativeBuild=true
# Optional Vulkan GPU backend:
./gradlew assembleDebug -PenableNativeBuild=true -PenableVulkan=true
```

---

## Roadmap

- [x] 100% offline GGUF inference via bundled multi-ABI `llama.cpp`
- [x] Auto-GGUF metadata parser (architecture, chat template, EOS/BOS tokens, stop sequences)
- [x] Hardware-aware RAM guardrails, thermal throttling protection, and crash-loop watchdog
- [x] Gunmetal Cream & Creamy Gunmetal signature theme + AMOLED & curated accent presets
- [x] Adaptive `UiPerformanceProfile` (`TIER_LOW` / `TIER_BALANCED` / `TIER_HIGH`)
- [x] Official `core-splashscreen`, monochrome themed icon, launcher shortcuts, widget, and `ACTION_SEND` share target
- [x] Multi-session encrypted chat history with auto-saved drafts, swipe-to-pin/delete, Undo, and Markdown export
- [x] Throttled 40 ms streaming, smart auto-scroll, and off-main-thread Markdown AST + syntax highlighting cache
- [ ] Local RAG / PDF & TXT document chat with on-device embeddings
- [ ] Multimodal vision (`mmproj`) end-to-end camera & gallery Q&A acceleration
- [ ] Fully offline Whisper.cpp voice-to-text input pipeline
- [ ] On-device Stable Diffusion (`stable-diffusion.cpp`) image generation pack
- [ ] Baseline Profile generation module for even faster cold-start on Android 13+

---

## GitHub Repository Setup Checklist

- **About Description (<= 160 chars):**
  `100% offline, air-gapped Android AI runner powered by llama.cpp & Kotlin Compose. Run GGUF & uncensored models locally with zero telemetry.`
- **Recommended Topics (14):**
  `offline-ai` · `local-llm` · `android` · `gguf` · `llama-cpp` · `privacy-first` · `huggingface` · `on-device-ai` · `jetpack-compose` · `kotlin` · `zero-telemetry` · `air-gapped` · `uncensored-ai` · `open-source-ai`
- **Source-Only Repository:** `.apk` binaries are gitignored and generated locally inside `APK_Release/` via `./gradlew :app:assembleDist`.
- **Template Cleanup (for standalone GitHub pushes):** Remove `metadata.json` and `public/assets/aistudio/` when exporting out of the AI Studio template workspace.

---

## Disclaimer

OPENOFF AI / LocalVault is open-source software that executes user-selected AI model files locally on your device. **The maintainers do not host, train, censor, endorse, or distribute model weights.** Users are solely responsible for ensuring they have the legal right and comply with applicable laws and model licenses when downloading, importing, or running any model (including uncensored or abliterated weights). On-device LLM inference can consume significant RAM, battery, and CPU resources; always observe thermal and memory warnings.

---

## Contributing & Credits

Contributions, device benchmarks, and bug reports are welcome—please read [CONTRIBUTING.md](CONTRIBUTING.md) and [SECURITY.md](SECURITY.md) first.

Originally created by **Ayush Mondal** (YouTube: **TRB FireOps**, December 19, 2026) and open-sourced at [`github.com/hackoilll000/OPENOFF_AI`](https://github.com/hackoilll000/OPENOFF_AI).

## License

Released under the [MIT License](LICENSE).
