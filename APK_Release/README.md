# Local APK Output Folder (Personal Local Use)

This folder stores the locally compiled, R8-optimized Android APK generated directly inside the project explorer for your personal use. All `*.apk` files are ignored by `.gitignore` and are **not** uploaded to GitHub.

## Current Local Build
- **Version:** `v1.2.0` (`versionCode: 2`)
- **APK File:** `LocalVault-v1.2.0.apk` (~24 MB, R8-optimized & resource-shrunk)
- **Checksums:** `SHA256SUMS.txt`
- **Min Android:** Android 8.0 Oreo (API 26)
- **Included ABIs:** `arm64-v8a` (with `dotprod` / `i8mm` / `fp16`), `armeabi-v7a`, `x86_64`

## Regenerate Locally
```bash
./gradlew :app:assembleDist
```
Gradle automatically updates `APK_Release/LocalVault-v<version>.apk` and `APK_Release/SHA256SUMS.txt` from `version.properties`.
