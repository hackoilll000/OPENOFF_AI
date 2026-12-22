# Contributing to LocalVault (`OPENOFF AI`)

Thank you for helping build private, zero-telemetry, offline AI on Android! Please also read our [Code of Conduct](CODE_OF_CONDUCT.md).

## Ground Rules
1. **Zero Telemetry:** Never add analytics, crash reporting SDKs, tracking pixels, remote config, ads, or unnecessary permissions.
2. **Offline-First Inference:** Any feature that touches prompts, chat history, or generation **must** execute 100% locally and respect `VaultNetworkLock`.
3. **Low-RAM Respect:** Keep `UiPerformanceProfile` gating and `GraphicsMode.OPTIMIZE` intact so low-RAM devices stay responsive and cool.
4. **No Secrets / Keystores:** Never commit `.jks`, `.keystore`, `.env`, passwords, or tokens. Do not alter `signingConfigs` in `app/build.gradle.kts`.
5. **Honest Documentation:** Never fabricate compatibility approvals, benchmarks, screenshots, or unsupported features.

---

## Reporting Bugs (Especially Device-Specific Inference Issues)

Use the structured [Bug Report template](.github/ISSUE_TEMPLATE/bug_report.yml) and include:

- **App version / APK source:** (e.g., `v1.3.6` / `versionCode 9` / `APK_Release/` or custom native build)
- **Device model, SoC, ABI & Android version:** (e.g., `Pixel 7 · Tensor G2 · arm64-v8a · Android 15 · API 35`)
- **RAM & Storage:** Total RAM, free RAM before load, and free internal storage
- **Model file:** Exact Hugging Face repo + filename + format/quant (e.g., `Qwen2.5-1.5B-Instruct-Q4_K_M.gguf`)
- **Settings:** `n_ctx`, `n_threads`, `chatTemplateOverride`, Vulkan GPU toggle, Graphics Mode (`Auto / Smooth / Fast / Optimize`)
- **Local Diagnostic Log:** Copy from **Monitor -> Local Diagnostic Log** (stored locally only; redact anything personal before posting)

---

## Submitting Pull Requests

1. Fork [`hackoilll000/OPENOFF_AI`](https://github.com/hackoilll000/OPENOFF_AI) and create a descriptive branch (`feat/...`, `fix/...`, `perf/...`, `docs/...`).
2. Keep changes focused and modular—avoid modifying unrelated files.
3. Run the verification suite locally before pushing:
   ```bash
   ./gradlew :app:testDebugUnitTest
   ./gradlew :app:assembleDebug
   ```
4. If you modify UI screens:
   - Verify both **Gunmetal** (Dark) and **Light** themes.
   - Confirm minimum `48.dp` touch targets and `contentDescription` on interactive icons.
   - Gate animations/effects through `UiPerformanceProfile` / `GraphicsMode.OPTIMIZE`.
5. If you modify distribution metadata or release versions:
   - Update `version.properties`, `CHANGELOG.md`, `metadata/app-metadata.json`, and `fastlane/metadata/android/en-US/`.
   - Review [`docs/DISTRIBUTION_COMPATIBILITY.md`](docs/DISTRIBUTION_COMPATIBILITY.md).
6. Fill out the [Pull Request template](.github/PULL_REQUEST_TEMPLATE.md).
