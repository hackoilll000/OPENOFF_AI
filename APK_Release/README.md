# LocalVault APK Releases

This folder always contains the latest compiled, optimized Android APK for **OPENOFF AI (`LocalVault`)**, automatically updated and versioned from [`version.properties`](../version.properties).

## Latest Build
- **Version:** `v1.2.0` (`versionCode: 2`)
- **APK File:** [`LocalVault-v1.2.0.apk`](./LocalVault-v1.2.0.apk) (~24 MB, R8-optimized & resource-shrunk)
- **Checksums:** [`SHA256SUMS.txt`](./SHA256SUMS.txt)
- **Min Android:** Android 8.0 Oreo (API 26)
- **Included ABIs:** `arm64-v8a` (64-bit ARM with `dotprod` / `i8mm` / `fp16`), `armeabi-v7a`, `x86_64`

## What's New in v1.2.0
- **Direct In-App Recommended Downloads:** Download every recommended AI model directly inside the app (no external browser redirects) across all 8 Hub categories and Studio Image/Video lists.
- **Universal GGUF Pre-Flight Smart Router:** Automatically detects LLMs, MoE, Vision VLMs (auto-pairing `mmproj-*.gguf`), and Embedding models while blocking incomplete/split/corrupted files before native load.
- **Multi-Tab Chat Workspace:** `+` button to create, switch, and individually delete isolated chat tabs per AI model.
- **Dedicated Studio Image & Video Lists:** Separate offline Image and Video generator catalogs with device-ranked **Best Fit**, **Fastest**, and **Easy** recommendations.

## Verify APK Integrity
```bash
sha256sum -c SHA256SUMS.txt
```
