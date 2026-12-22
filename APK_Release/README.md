# Local APK Release Folder (`APK_Release/`)

This folder stores the verified, R8-optimized `arm64-v8a` Android APK built locally inside this project for direct sideloading.

## Current Verified Build
- **Version:** `v1.3.6` (`versionCode: 9`, synced from `version.properties`)
- **APK File:** `LocalVault-v1.3.6.apk` (`dist` variant, R8-minified, resource-shrunk, `arm64-v8a`)
- **Size:** ~25 MB (`26,087,455` bytes)
- **Checksums:** `SHA256SUMS.txt` (`aa43572e95c8ec872583974ddbf7213854c99b1e0c12d9d1e37987517c95241b`)
- **Min / Target SDK:** Android 8.0 Oreo (API 26) / API 37
- **Signing Certificate (v2):** `CN=Android Debug, O=Android, C=US` (`958846f34641c028bb7f5558f9fa0e10b91d4756ff49b5912b3b79b8978ca980`) — *local sideload build; switch to a dedicated production release keystore before public store submissions.*
- **Bundled Native Runtimes:** `llama.cpp` (6 ARM64 SIMD `librnllama*.so`), ONNX Runtime `1.21.0`, TensorFlow Lite `2.16.1`, CameraX JNI libs. (`NATIVE_CORE_ENABLED=false` locally — `stable-diffusion.cpp` and `whisper.cpp` sources are not vendored in this container.)

## How to Download from Project File Explorer
1. Open `APK_Release/` in the Project File Explorer.
2. Open `LocalVault-v1.3.6.apk`.
3. Select **Raw View** (or **Download raw file**) to save the APK to your device.
4. Verify SHA-256 against `SHA256SUMS.txt`:
   ```bash
   sha256sum APK_Release/LocalVault-v1.3.6.apk
   ```

## Regenerate Locally
```bash
./gradlew :app:assembleDist -x lintVitalAnalyzeDist -x lintVitalDist --no-daemon
```
Gradle automatically updates `APK_Release/LocalVault-v<version>.apk` and `APK_Release/SHA256SUMS.txt` from `version.properties`.

See [`docs/DISTRIBUTION_COMPATIBILITY.md`](../docs/DISTRIBUTION_COMPATIBILITY.md) for the full store compatibility audit.
