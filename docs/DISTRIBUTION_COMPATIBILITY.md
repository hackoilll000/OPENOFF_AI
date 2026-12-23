# Universal Open-Source Android App Store Compatibility & Distribution Engineering Report

**Application:** LocalVault (`OPENOFF AI — LocalVault Edition`)  
**Package ID:** `com.aistudio.localvault.qzrmxk`  
**Current Version:** `1.3.6` (`versionCode: 9`, from `version.properties`)  
**Audit Date:** December 22, 2026  
**Verified Local Artifact:** `APK_Release/LocalVault-v1.3.6.apk` (`26,178,687 bytes` / ~25 MB, `dist` variant, `arm64-v8a`)

> This report evaluates only platforms whose current policies and technical requirements were verified directly. It does **not** fabricate store approvals, compatibility percentages, download counts, or unverified test results.

---

## 1. Master Platform Compatibility Matrix

| Platform | Category | Indie Dev Friendly | GitHub Supported | Artifact Format | Build Model | Signing Requirement | Size Limit / Note | Current Status | Key Blockers / Notes |
| :--- | :--- | :---: | :---: | :--- | :--- | :--- | :--- | :--- | :--- |
| **Direct APK (Repo / Self-Hosted)** | Direct distribution | Yes | Yes | Signed `.apk` | Developer-built | Consistent key for updates | Host-dependent | **Ready (Local)** | Currently in `APK_Release/LocalVault-v1.3.6.apk` (signed with `debugConfig`; switch to release key for public users). |
| **GitHub Releases** | Forge release system | Yes | Native | Signed `.apk` + `SHA256SUMS.txt` | Developer / CI | Consistent release key | 2 GB/asset | **Ready (Needs Release)** | Tag a GitHub Release & attach release-signed APK; avoids committing binaries to git history. |
| **Obtainium** | Direct-source updater | Yes | Yes | `.apk` on forge release | Developer / CI | Pins SHA-256 cert fingerprint | None | **Ready Once Released** | Works immediately once tagged GitHub/Codeberg/GitLab Releases attach an `.apk`. |
| **Orion Store** | Serverless FOSS catalog | Yes | Yes | `.apk` on forge release | Developer / CI | Consistent release key | None | **Eligible After Release** | Submit JSON entry to `RookieEnough/Orion-Data` pointing to public tagged Releases + real screenshots. |
| **IzzyOnDroid** | F-Droid-compatible repo | Yes | Yes | Prebuilt `.apk` on Releases | Developer-built | **Release key required** (no debug cert) | **≤ 30 MB preferred** (currently 25 MB!) | **Blocked (3 items)** | (1) Debug signing cert, (2) `LICENSE` vs `NOTICE`/`DISCLAIMER.md` conflict, (3) tagged GitHub Release with attached APK required (in-repo APK deprecated). |
| **F-Droid (Main Repo)** | Official FOSS store | Yes | Yes | Source-built APK | Built from source on F-Droid servers | F-Droid signs (or reproducible match) | Source build | **Blocked (5 items)** | (1) `LICENSE` vs `NOTICE`/`DISCLAIMER.md` conflict, (2) `google-services` Gradle plugin applied, (3) `vendor_deps.sh` clones unpinned `master`, (4) prebuilt native `.so` inside Maven AARs require source-build review, (5) `debugConfig` signing for reproducible match. |
| **Droid-ify / Neo Store** | F-Droid-compatible clients | Indirect | Indirect | Via F-Droid / IzzyOnDroid / custom repo | Follows upstream repo | Follows upstream repo | Follows repo | **Follows Upstream** | Automatically available once listed in F-Droid, IzzyOnDroid, or a self-hosted F-Droid repo. |
| **Codeberg / Forgejo Releases** | Independent forge | Yes | Mirrorable | Signed `.apk` | Developer / Forgejo Actions | Consistent release key | Instance-dependent | **Supported Architecture** | Ready if project mirrors repo and publishes tagged releases. |
| **GitLab Releases** | Independent forge | Yes | Mirrorable | Signed `.apk` | Developer / GitLab CI | Consistent release key | Instance-dependent | **Supported Architecture** | Ready if project mirrors repo and publishes tagged releases. |
| **Accrescent** | Security-first store | Allowlist | GitHub auth | **Split `.apks` bundle** via `bundletool` | Developer-built | **Key pinning, v2/v3/v3.1 only, NO debug cert** | ≤ 1 GiB `.apks` | **Blocked (3 items)** | (1) Monolithic APK not accepted — must build `.apks` via `bundletool`, (2) debug cert rejected, (3) allowlisted GitHub developer console registration required. |
| **Zapstore** | Decentralized Nostr store | Yes | Yes | Signed `.apk` + `zapstore.yaml` | Developer-built | C1 proof links APK cert to Nostr key | None | **Ready After Release Key** | Requires manual `zsp` wizard with production keystore + Nostr identity (`nsec`/NIP-46); never expose keys to CI agents. |
| **APKMirror** | Verified APK archive | Yes | N/A | `.apk` / `.apkm` | Developer-built | **Matches verified developer cert** | Manual review | **Blocked (Signing)** | Requires production release signing key and manual verification review (no debug certs). |
| **Uptodown** | Alternative marketplace | Yes | N/A | `.apk` | Developer-built | Consistent release key | ≤ 4 GB upload | **Eligible After Release Key** | Requires Uptodown Developers Console account, 256×256+ PNG icon (512×512 ready), real device screenshots, and release-signed APK. |
| **APKPure** | Alternative marketplace | Yes | N/A | `.apk` / `.xapk` | Developer-built | Strict cert match | Manual review | **Eligible After Release Key** | Requires APKPure Developer Console registration, matching cert, and compliant screenshot dimensions (320–3840 px). |
| **Aptoide** | Alternative marketplace | Yes | N/A | Base `.apk` (+ optional `.obb`) | Developer-built | Ownership proof & consistent cert | ≤ 4 GB APK (no `.aab`) | **Eligible After Release Key** | Requires Aptoide Connect account and proof of ownership; accepts raw `.apk` (not `.aab`). |
| **Samsung Galaxy Store** | OEM Android store | Yes (free) | N/A | `.apk` / `.aab` | Developer-built | Release key + ADV verification | **16 KB page-size required (Android 15+)** | **Blocked (3 items)** | (1) Debug cert, (2) 2 upstream AAR `.so` files are 4 KB aligned (`libonnxruntime4j_jni.so`, `libtensorflowlite_jni.so`), (3) Samsung Seller Portal + Android Developer Verification (ADV). |
| **Amazon Appstore** | Fire OS / Vega OS store | Yes | N/A | Fire OS `.apk`/`.aab` or Vega `.vpkg` | Developer-built | Release key | **Fire devices only** (mobile Android discontinued) | **Out of Target Scope** | Phone distribution discontinued; only targets Fire tablets / Fire TV / Vega OS. |

---

## 2. Detailed Compatibility Registry Notes

### 15-Point Criteria Summary (Key FOSS Ecosystems)

- **Official F-Droid:** Accepts indie devs · Supports GitHub · Builds strictly from source (no prebuilt `.apk` upload) · Does **not** accept `.aab` · Strongly encourages reproducible builds · F-Droid signs APKs (unless verified reproducible upstream build) · Auto-updates via tags/VersionCode · Supports ARM (`arm64-v8a`, `armeabi-v7a`) · Requires Fastlane metadata (`fastlane/metadata/android/<locale>/`) · No strict 30 MB cap (size reasonable for source builds) · Privacy policy / transparent anti-features expected · Strict OSI/FSF libre license (no conflicting clauses) · Manual review via `fdroiddata` MR.
- **IzzyOnDroid:** Accepts indie devs · Supports GitHub/GitLab/Codeberg/Gitea · Requires prebuilt signed `.apk` attached to tagged Releases (in-repo APKs deprecated) · No `.aab` · No source build required (reproducibility is a bonus) · Requires valid **non-debug** release signing key (no `debuggable`/`testOnly`) · Daily automated update checks · Supports ARM · Reads Fastlane metadata automatically · **~30 MB APK soft cap** (`LocalVault-v1.3.6.apk` is **25 MB**, well under cap!) · Active maintenance (< 12 months) · OSI/FSF libre license required · Manual inclusion review via issue tracker.
- **Obtainium:** Accepts any indie dev directly · Supports GitHub, GitLab, Codeberg, Forgejo, F-Droid, IzzyOnDroid, HTML fallback · Tracks `.apk` release assets · No source/reproducible build mandate · Pins APK SHA-256 cert fingerprint locally on user device · Auto-updates via periodic checks (GitHub API rate limit note: users can supply a read-only PAT) · Supports ARM regex asset filters · No store metadata mandate · No size limit · No manual review.
- **Accrescent:** Allowlisted indie devs (GitHub auth) · Requires `bundletool` **`.apks` split APK set** (≤ 1 GiB) · **Rejects monolithic APKs, debug certs, and v1-only signatures** · Enforces App Signing Key Pinning (v2/v3/v3.1, single signer) · Auto-updates · Supports `arm64`, `armeabi-v7a`, `x86_64`, `x86` (64-bit mandatory if 32-bit present) · Requires 512×512 PNG icon · Automated validation checks + allowlist review.
- **Zapstore:** Accepts indie devs · Reads GitHub/GitLab/Codeberg/F-Droid/direct `.apk` · Requires `zapstore.yaml` + Nostr identity (`nsec`/NIP-46) · Requires **C1 cryptographic proof** linking keystore cert to Nostr pubkey (perform manually; never expose keys to automation/AI agents) · Auto-updates via relays · Supports `arm64-v8a` · Pulls Fastlane metadata automatically.
- **Orion Store:** Accepts indie devs via JSON entry in `RookieEnough/Orion-Data` or in-app form · Fetches directly from GitHub/GitLab/Codeberg Releases · Needs unique ID, name, description, author, release link, and real screenshot URLs.

---

## 3. F-Droid & IzzyOnDroid Eligibility Audit

### What Already Passes
- **Zero telemetry / zero tracking:** Zero Firebase, Analytics, Crashlytics, or Ads dependencies in `distRuntimeClasspath` (verified via `./gradlew :app:dependencies --configuration distRuntimeClasspath`).
- **Google dependency metadata disabled:** `dependenciesInfo { includeInApk = false; includeInBundle = true }` is already set in `app/build.gradle.kts` (line 219–222).
- **Zero broad storage permissions:** Uses SAF (`OpenDocument`) and Android Photo Picker (`PickVisualMedia`).
- **Fastlane metadata initialized:** `fastlane/metadata/android/en-US/{title.txt,short_description.txt,full_description.txt,changelogs/9.txt,images/icon.png}`.
- **Under IzzyOnDroid 30 MB guideline:** `APK_Release/LocalVault-v1.3.6.apk` is **25 MB (`26,178,687` bytes)**.
- **Auto Backup disabled & cleartext blocked:** `android:allowBackup="false"`, `android:usesCleartextTraffic="false"`, hardened `network_security_config.xml`.

### Exact Blockers Requiring Maintainer Action
1. **[CRITICAL] Conflicting License / Copyright Statements:**
   - `LICENSE` grants the **MIT License** (FOSS-approved).
   - `NOTICE` (lines 10–13) claims *"All Rights Reserved terms in LICENSE. Unauthorized copying, cloning, rebranding, redistribution, or commercial sale is prohibited"*.
   - `DISCLAIMER.md` (lines 10–12) repeats *"Do NOT copy, steal, rebrand, mirror, or redistribute this app"*.
   - **Resolution:** Maintainer must choose **one** legal model. To be eligible for F-Droid, IzzyOnDroid, or open-source forks, remove the contradictory "All Rights Reserved / do not redistribute" clauses from `NOTICE` and `DISCLAIMER.md` so they match MIT (or if choosing proprietary/All Rights Reserved, update `LICENSE` and drop FOSS store submissions).
2. **[CRITICAL] Production Signing Key Required:**
   - `APK_Release/LocalVault-v1.3.6.apk` is currently signed with `CN=Android Debug, O=Android, C=US` (`debugConfig`).
   - Rejected by IzzyOnDroid, Accrescent, APKMirror, Uptodown, APKPure, Aptoide, Samsung Galaxy Store, and unsafe for public distribution.
3. **[HIGH] `com.google.gms.google-services` Gradle Plugin Still Applied:**
   - Applied in root `build.gradle.kts` line 7 and `app/build.gradle.kts` line 10 (with `MissingGoogleServicesStrategy.WARN`). Even though Firebase runtime libraries are commented out, F-Droid's scanner flags proprietary Google plugins during source-build checks.
   - **Note:** Left untouched here to preserve AI Studio environment template compatibility; consider gating it behind a Gradle property (e.g., `-PuseGoogleServices=false`) or removing it on the standalone FOSS branch.
4. **[HIGH] Unpinned Third-Party Native Refs (`vendor_deps.sh`):**
   - `native-core/scripts/vendor_deps.sh` defaults `SD_REF`, `LLAMA_REF`, and `WHISPER_REF` to mutable `master` branches. Reproducible builds and F-Droid require **pinned commit SHAs or signed release tags**.
5. **[MEDIUM] Prebuilt Native Binaries Inside Maven AARs:**
   - `llamacpp-kotlin`, `onnxruntime-android`, and `tensorflow-lite` ship precompiled `.so` binaries inside Maven Central AARs. F-Droid main repo may require building these from source or explicitly auditing their provenance (IzzyOnDroid is generally more permissive for Maven Central open-source artifacts when verified).
6. **[MEDIUM] Missing Real Device Screenshots:**
   - `docs/screenshots/*.jpg` are explicitly labeled as illustrative design preview mockups in `DISCLAIMER.md`. F-Droid, IzzyOnDroid, Orion Store, Uptodown, and APKPure strongly prefer (or require) **authentic screenshots captured from a real Android device**. No fake screenshots were added to `fastlane/metadata/android/en-US/images/phoneScreenshots/`.

---

## 4. Security & Privacy Audit Summary

- **Permissions Verified in APK (`aapt2 dump badging`):**
  - `INTERNET`, `ACCESS_NETWORK_STATE`, `WAKE_LOCK`: Optional Hugging Face Hub search & resumable downloads only.
  - `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_DATA_SYNC`: Resumable model download service (`ModelDownloadService`, `exported="false"`).
  - `POST_NOTIFICATIONS`, `RECORD_AUDIO`, `CAMERA`: Optional runtime permissions requested on user action.
  - `REQUEST_INSTALL_PACKAGES`: Used strictly by the verified GitHub Releases self-updater (`ApkUpdateInstaller`) after SHA-256, package ID, anti-downgrade, and signing-certificate verification.
  - `RECEIVE_BOOT_COMPLETED`: Merged transitively by `androidx.work:work-runtime-ktx` for WorkManager rescheduling.
  - `com.aistudio.localvault.qzrmxk.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION`: Standard AndroidX internal receiver permission.
- **Implied Hardware Feature Caveat:** Declaring `CAMERA` without `<uses-feature android:name="android.hardware.camera" android:required="false" />` causes `aapt2` to emit an implied `android.hardware.camera` feature (even though `android.hardware.camera.any` is already marked `required="false"`).
- **Network Security:** `VaultNetworkLock` enforces global hard-block when toggled ON, HTTPS-only, strict host allowlists (`huggingface.co`, `hf.co`, `*.cloudfront.net`, `*.amazonaws.com`, `*.r2.cloudflarestorage.com`, `storage.googleapis.com` for Hub; `api.github.com`, `github.com`, `*.githubusercontent.com` for Release updates), and strips `Authorization` headers before CDN redirects.
- **Storage Security:** `KeystoreManager` uses Android Keystore AES-256-GCM (`localvault_aes256_master`) for encrypted local chats/drafts/prompts/tokens. `allowBackup="false"`, `backup_rules.xml`, and `data_extraction_rules.xml` exclude all app storage domains.
- **Secrets Check:** `.env` and `debug.keystore` are in `.gitignore`. **Note:** `debug.keystore.base64` exists in the repo root (standard AI Studio template file for debug signing; **do not** store production release keystores inside git).

---

## 5. Signing, Update Identity & Key Management Guide

### Current Local APK Certificate (Verified via `apksigner`)
- **Variant:** `dist` (`signingConfig = debugConfig`)
- **Scheme:** APK Signature Scheme v2
- **Subject DN:** `CN=Android Debug, O=Android, C=US`
- **SHA-256 Digest:** `958846f34641c028bb7f5558f9fa0e10b91d4756ff49b5912b3b79b8978ca980`
- **SHA-1 Digest:** `353d0071a3b7b8ddda8c2c2968fb5ce270e01c2b`

### Production Release Key Protocol (Required Before Public Store Distribution)
1. **Generate a dedicated upload/release keystore offline** (never commit `.jks`/`.keystore` or passwords to git):
   ```bash
   keytool -genkeypair -v -keystore localvault-release.jks \
     -alias localvault -keyalg RSA -keysize 4096 -validity 10000
   ```
2. **Store secrets securely:** Pass `KEYSTORE_PATH`, `STORE_PASSWORD`, `KEY_ALIAS`, and `KEY_PASSWORD` via GitHub Actions Secrets or local environment variables (never inside source files or `local.properties`).
3. **Preserve update identity:** Changing the signing certificate or `applicationId` (`com.aistudio.localvault.qzrmxk`) breaks in-place updates for existing users across every Android store.
4. **Maintain encrypted offline backups** of your release keystore in at least two physically separate locations (losing the key prevents updating your app permanently on direct APK, Obtainium, IzzyOnDroid, Accrescent, and Aptoide).
5. **Note on AI Studio Template:** Keep `signingConfigs` in `app/build.gradle.kts` intact for AI Studio compatibility; supply your real release keystore only in your release CI environment when producing public release artifacts.

---

## 6. Device, Architecture & Android OS Test Matrix

| Target | Verification Status in This Container | Notes |
| :--- | :--- | :--- |
| **JVM & Robolectric Unit Tests (`testDebugUnitTest`)** | **Verified (97/97 PASS)** | Run in prior verification pass; zero code changes made in this documentation turn. |
| **Static APK Inspection (`aapt2`, `apksigner`, ELF parser)** | **Verified** | Checked permissions, SDK 26–37, v2 signature, `.so` list, and 16 KB `PT_LOAD` alignment. |
| **ABI: `arm64-v8a` (64-bit ARM)** | **Bundled in `dist` APK** | Primary target for modern Android phones; requires physical device smoke test. |
| **ABI: `armeabi-v7a` / `x86_64`** | **Not bundled in `dist` APK** | Excluded to keep APK at 25 MB; available in multi-ABI debug builds (`-PenableNativeBuild=false`). |
| **Android 8.0–14 (API 26–34)** | **Needs Physical Device Testing** | No emulator/ADB available in container. Verify SAF import, foreground downloads, splash screen, CameraX. |
| **Android 15–16+ (API 35–37, 16 KB page size)** | **Static Check Found 2 Warnings** | `libonnxruntime4j_jni.so` & `libtensorflowlite_jni.so` are 4 KB aligned (`0x1000`); update AARs and test on 16 KB kernel device. |
| **Low-RAM (3–4 GB) / Mid-RAM (6 GB) / High-RAM (8 GB+)** | **Needs Physical Device Testing** | Verify `UiPerformanceProfile` tiers, `GraphicsMode.OPTIMIZE`, and RAM guardrails. |
| **De-Googled OS (GrapheneOS / LineageOS / /e/OS)** | **High Static Compatibility** | Zero GMS/Firebase runtime dependencies; test `KeystoreManager` & CameraX on device. |

---

## 7. Release Management Checklist

- [ ] Bump `VERSION_MAJOR`, `VERSION_MINOR`, `VERSION_PATCH`, and `VERSION_CODE` in `version.properties`.
- [ ] Update `CHANGELOG.md`, `fastlane/metadata/android/en-US/changelogs/<versionCode>.txt`, and `metadata/app-metadata.json`.
- [ ] Ensure `vendor_deps.sh` pins exact commit SHAs for `stable-diffusion.cpp`, `llama.cpp`, and `whisper.cpp`.
- [ ] Run `./gradlew :app:testDebugUnitTest` and verify all tests pass.
- [ ] Build signed release APK (`arm64-v8a` and/or split APKs via `bundletool` for Accrescent).
- [ ] Verify APK with `apksigner verify --print-certs`, `aapt2 dump badging`, and 16 KB ELF alignment script.
- [ ] Generate `SHA256SUMS.txt`.
- [ ] Create tagged GitHub Release (`vX.Y.Z`) and attach APK + `SHA256SUMS.txt` (triggers Obtainium, Orion Store, and IzzyOnDroid tracking).
- [ ] Capture and update authentic device screenshots under `fastlane/metadata/android/en-US/images/phoneScreenshots/`.

---

## 8. Diagnostic Report (Severity Classification)

### CRITICAL
1. **Conflicting License / Redistribution Terms** (`LICENSE` = MIT vs. `NOTICE` & `DISCLAIMER.md` = "All Rights Reserved / Do NOT redistribute"). Blocks F-Droid, IzzyOnDroid, and open-source store acceptance.
2. **Debug Keystore Used for `dist` APK** (`CN=Android Debug`, SHA-256 `958846f3...`). Blocks IzzyOnDroid, Accrescent, APKMirror, Uptodown, APKPure, Aptoide, Samsung Galaxy Store, and safe public distribution.

### HIGH
3. **4 KB ELF Alignment in Two Upstream Native Libraries** — `lib/arm64-v8a/libonnxruntime4j_jni.so` and `lib/arm64-v8a/libtensorflowlite_jni.so` have `PT_LOAD` alignment `0x1000` (4 KB) instead of `0x4000` (16 KB). Blocks Android 15+/16+ 16 KB page-size certification and Samsung Galaxy Store / Play requirements until upgraded to 16 KB-aligned releases (e.g., newer ONNX Runtime / LiteRT AARs).
4. **No Native `liblocalvault_core.so` in Local Container APK** — `native-core/third_party/stable-diffusion.cpp/src/` is absent locally, so `NATIVE_CORE_ENABLED=false` and `NATIVE_SD_ENABLED=false` in `APK_Release/LocalVault-v1.3.6.apk`. Users attempting SD/Whisper models in the local APK hit the documented error unless built via GitHub Actions (`build-android-release.yml`) with vendored sources.
5. **Unpinned `master` Branch Refs in `native-core/scripts/vendor_deps.sh`** — Breaks reproducible builds over time and blocks strict F-Droid source builds.
6. **Proprietary `com.google.gms.google-services` Plugin Still Applied** — Present in root and app Gradle files (with WARN passthrough), even though zero Firebase runtime libs are used. Flags automated F-Droid scanners.

### MEDIUM
7. **Implied `android.hardware.camera` Required Feature** — `aapt2 dump badging` infers `android.hardware.camera` because `CAMERA` permission is declared without an explicit `<uses-feature android:name="android.hardware.camera" android:required="false" />`. May hide the app from camera-less tablets/devices on some stores.
8. **Missing Real Device Screenshots in Fastlane** — `docs/screenshots/*.jpg` are illustrative mockups; real screenshots are needed under `fastlane/metadata/android/en-US/images/phoneScreenshots/`.
9. **No Tagged GitHub Release Yet** — APK lives inside the git tree (`APK_Release/`), which IzzyOnDroid deprecates and Obtainium/Orion cannot auto-track until attached to a tagged GitHub Release.
10. **Empty Test File** — `app/src/test/java/com/example/CompanionDependencyManagerTest.kt` is 0 bytes.
11. **Hardcoded `User-Agent` Version** — `VaultNetworkLock.kt:57` sends `LocalVault/1.0` instead of `BuildConfig.VERSION_NAME`.

### LOW
12. **Stale Version Strings Previously Found in Docs** — Fixed in this pass for `README.md`, `APK_Release/README.md`, `CONTRIBUTING.md`, `SECURITY.md`, and `CHANGELOG.md` (`DISCLAIMER.md` intentionally preserved pending maintainer license alignment).
13. **`Accrescent` Split-APK Requirement** — Requires a `bundletool` `.apks` build task if targeting Accrescent.
14. **Cloudflare R2 Domain Consistency** — `VaultNetworkLock.kt` allows `.r2.cloudflarestorage.com` while `network_security_config.xml` doesn't explicitly list it (still works under system CA `base-config`).

### INFORMATIONAL
15. **Zero Runtime Telemetry Verified** — `distRuntimeClasspath` contains 0 Firebase, GMS, Analytics, Crashlytics, or Ads dependencies.
16. **16 KB Alignment Passed for Core LLM Runtime** — All 6 `librnllama*.so` variants and `libonnxruntime.so` are properly `0x4000` (16 KB) aligned.
17. **APK Size Healthy for IzzyOnDroid** — `25 MB` (`26,178,687` bytes) is below IzzyOnDroid's ~30 MB guidance.
18. **`dependenciesInfo.includeInApk = false`** — Already configured properly for reproducible builds.
19. **No Local `.git` / Remote Credentials** — Container cannot push directly to GitHub; push via AI Studio's GitHub sync button or local git clone.
