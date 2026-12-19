# Contributing to OPENOFF AI (`LocalVault`)

Thank you for helping build private, zero-telemetry, offline AI on Android!

## Ground Rules
1. **Zero Telemetry:** Never add analytics, crash reporting SDKs, tracking pixels, remote config, or unnecessary permissions.
2. **Offline-First Inference:** Any feature that touches prompts, chat history, or generation **must** execute 100% locally and respect `VaultNetworkLock`.
3. **Low-RAM Respect:** Always keep `UiPerformanceProfile` gating intact so `TIER_LOW` (<= 3 GB RAM) devices stay responsive and cool.
4. **No Placeholder Stubs:** Submit working, self-contained code with unit tests where practical.

---

## Reporting Bugs (Especially Device-Specific Inference Issues)

Because Android SoCs, drivers, and RAM pressure vary wildly, please include the following when opening an issue:

- **App version / APK source:** (e.g. `v1.2.0` / commit SHA / custom native build?)
- **Device model & Android version:** (e.g. `Redmi Note 12 · Android 14 · API 34`)
- **RAM & Storage:** Total RAM, free RAM before load, and free internal storage
- **SoC / ABI:** (e.g. `Snapdragon 778G / arm64-v8a` or `Dimensity 7020 / arm64-v8a`)
- **Model file:** Exact Hugging Face repo + filename + quant (e.g. `Qwen2.5-1.5B-Instruct-Q4_K_M.gguf`)
- **Settings:** `n_ctx`, `n_threads`, `chatTemplateOverride`, Vulkan GPU toggle, Graphics Mode (`Auto / Smooth / Battery`)
- **Local Diagnostic Log:** Copy directly from **Monitor -> View Local Diagnostic Log** (stored locally only; redact anything personal before posting)
- **Steps to reproduce** and expected vs. actual behavior

---

## Submitting Pull Requests

1. Fork [`hackoilll000/OPENOFF_AI`](https://github.com/hackoilll000/OPENOFF_AI) and create a descriptive branch (`feat/rag-pdf`, `fix/gemma-stop-token`, `perf/low-ram-shimmer`).
2. Keep changes focused and modular—avoid modifying unrelated files or signing configs.
3. Run the verification suite locally before pushing:
   ```bash
   ./gradlew :app:testDebugUnitTest
   ./gradlew assembleDebug
   ```
4. If you modify UI screens:
   - Verify both **Gunmetal Cream** (Dark) and **Creamy Gunmetal** (Light) themes.
   - Confirm minimum `48.dp` touch targets and `contentDescription` on interactive icons.
   - Gate blur/spring animations through `UiPerformanceProfile`.
5. Open a Pull Request summarizing **what changed**, **why**, and **which devices/tests verified it**.

---

## Code of Conduct
Be respectful, technical, and constructive. Help newcomers debug their first Android or `llama.cpp` build.
