# Local APK Output Folder (Personal Local Use)

This folder stores the ready-made, R8-optimized `arm64-v8a` Android APK generated directly inside the project file explorer for your personal use (not built by GitHub Actions).

## Current Local Build
- **Version:** `v1.3.0` (`versionCode: 3`)
- **APK File:** `LocalVault-v1.3.0.apk` (R8-optimized, resource-shrunk, `arm64-v8a`)
- **Checksums:** `SHA256SUMS.txt`
- **Min Android:** Android 8.0 Oreo (API 26)
- **What's New in v1.3.0:**
  - All-in-One Offline Multi-Modal AI Toolkit supporting **12 AI categories** across `llama.cpp`, `ONNX Runtime`, `TensorFlow Lite`, `whisper.cpp`, and `stable-diffusion.cpp`.
  - **Smart Guardrail & mmap + zRAM Budget:** Replaces hard block dialogs with `Cancel` / `Load Anyway (Risk Crash)` plus a persistent `Disable RAM Guardrail` toggle.
  - **Multi-Format Parser:** Accurately classifies GGUF (LLMs, Vision/VLMs, Diffusion/SD, Whisper), ONNX, TFLite (`TFL3`), and NCNN models.
  - **Pipeline Studio & 4-Slot Architecture:** Chain or parallelize models with `Memory-Saver` automatic unloading and `WorkManager` Range resume downloads.

## Regenerate Locally
```bash
./gradlew :app:assembleDist -x lintVitalAnalyzeDist -x lintVitalDist --no-daemon
```
Gradle automatically updates `APK_Release/LocalVault-v<version>.apk` and `APK_Release/SHA256SUMS.txt` from `version.properties`.
