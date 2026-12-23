# Changelog

All notable changes to **LocalVault (`OPENOFF AI`)** are documented in this file.  
Format follows [Keep a Changelog](https://keepachangelog.com/en/1.1.0/) and versions track `version.properties`.

## [1.3.6] — 2026-12-22 (`versionCode: 9`)

### Added
- **Fastlane Store Metadata:** `fastlane/metadata/android/en-US/` (`title.txt`, `short_description.txt`, `full_description.txt`, `changelogs/9.txt`, 512×512 `images/icon.png`).
- **Centralized App Metadata & SBOM:** `metadata/app-metadata.json` and CycloneDX 1.5 `metadata/sbom-dependencies.cdx.json`.
- **Distribution Compatibility Audit:** `docs/DISTRIBUTION_COMPATIBILITY.md` (17-platform matrix, F-Droid/IzzyOnDroid eligibility audit, signing/key management guide, device/OS test matrix, diagnostic report) and `docs/DEPENDENCY_INVENTORY.md` (including ELF 16 KB page-size audit).
- **Community & Repo Governance:** `CODE_OF_CONDUCT.md`, `CHANGELOG.md`, `.github/ISSUE_TEMPLATE/`, `.github/PULL_REQUEST_TEMPLATE.md`, `docs/SOCIAL_LAUNCH_KIT.md`, and `.github/workflows/validate-distribution.yml`.
- **Optimize Zero-FX Mode & Customization:** `GraphicsMode.OPTIMIZE`, high-contrast snackbar styling, and `Nordic Ice`, `Amber Sand`, and `Cyber Mint` accent presets.
- **Welcome Intro & Guided Tutorial:** Added a first-launch & replayable Welcome Intro stage (greeting users, explaining what LocalVault is, its offline-first purpose, core functions, and creator attribution for **TRB Fire Ops / Ayush Mondal**) that smoothly leads into the 3-step interactive tutorial.
- **GitHub Automatic Update Manager:** Startup, Settings-open, manual, and `WorkManager` periodic checks against `hackoilll000/OPENOFF_AI` GitHub Releases; HTTPS-only downloads, SHA-256 + package ID + signing certificate continuity + anti-downgrade verification via `ApkVerifier`, `PackageInstaller` session handoff (`REQUEST_INSTALL_PACKAGES`), notification deduplication, and persistent Update History.
- **Developer About Upgrade — TRB Fire Ops:** Official YouTube vector mark, TRB Fire Ops identity, and single red **SUBSCRIBE** action in Settings (`Monitor`) and Chat `/about` that launches the YouTube app or falls back cleanly to a browser.
- **Performance & Multimodal Upgrades:** Tab state caching, parallel HTTP Range downloads, CameraX live object detection screen (`LiveObjectDetectorScreen.kt`), and strict native CI build gates (`-PenableNativeBuild=true -PstrictNativeBuild=true`).

### Changed
- Upgraded `README.md`, `APK_Release/README.md`, `CONTRIBUTING.md`, and `SECURITY.md` to accurately reflect `v1.3.6` (`versionCode: 9`), verified runtime dependencies, and honest native/signing status.

### Verified Artifact
- `APK_Release/LocalVault-v1.3.6.apk` (`26,178,687` bytes / ~25 MB, `dist`, `arm64-v8a`, R8-minified, resource-shrunk)
- SHA-256: `df58b0042084cb83a8ce687a05751e65b05736c68f81bb67e1e2833deba660e5`
- Known local build notes: `NATIVE_CORE_ENABLED=false` locally (absent `stable-diffusion.cpp/src/`); signed with `debugConfig`.

## [1.3.0] — Earlier Milestone (`versionCode: 3`)

### Added
- Multi-modal toolkit architecture covering 12 AI categories across `llama.cpp`, `ONNX Runtime`, `TensorFlow Lite`, `whisper.cpp`, and `stable-diffusion.cpp`.
- Smart RAM guardrail with `mmap` + zRAM budgeting and user override toggle.
- Multi-format parser (GGUF, ONNX, TFLite `TFL3`, NCNN) and `WorkManager` Range resume downloads.
- Pipeline Studio & 4-slot model routing architecture.

## [1.2.0] — Earlier Milestone (`versionCode: 2`)

### Added
- 100% offline GGUF inference via bundled multi-ABI `llama.cpp`.
- Auto-GGUF metadata parser (architecture, chat template, EOS/BOS tokens, stop sequences).
- Gunmetal Cream / Creamy Gunmetal signature themes, AMOLED mode, `core-splashscreen`, launcher shortcuts, Home Screen widget, and `ACTION_SEND` share target.
- Encrypted Room chat history (AES-256-GCM via Android Keystore), drafts, Undo delete, and Markdown export.
