# Security & Privacy Policy — LocalVault (`OPENOFF AI`)

## Zero-Telemetry & Air-Gapped Privacy Guarantee

LocalVault (`com.aistudio.localvault.qzrmxk`) is engineered so that **your prompts, conversations, attached images, drafts, and model outputs never leave your Android device**:

- **Zero Inference Network Calls:** Prompt formatting, tokenization, KV-cache management, and token generation execute strictly inside local on-device runtimes (`llama.cpp`, ONNX Runtime, TensorFlow Lite, and optional compiled `liblocalvault_core.so`). No external inference API is contacted.
- **Hard-Enforced Vault Lock:** Enabling the **Offline / Vault Lock** pill activates `VaultNetworkLock`, which blocks all outbound OkHttp requests inside the app process—including Hugging Face Hub search and downloads.
- **HTTPS Domain Allowlist:** When Vault Lock is OFF, `NetworkWhitelistInterceptor` permits HTTPS traffic strictly to Hugging Face Hub and official redirect hosts (`huggingface.co`, `hf.co`, `*.cloudfront.net`, `*.amazonaws.com`, `*.r2.cloudflarestorage.com`, `storage.googleapis.com`) and strips `Authorization` headers before CDN redirects.
- **Strict Permission Footprint:**
  - `INTERNET` / `ACCESS_NETWORK_STATE` / `WAKE_LOCK` / `FOREGROUND_SERVICE` / `FOREGROUND_SERVICE_DATA_SYNC`: Used **only** for user-initiated Hugging Face Hub browsing and resumable model downloads.
  - `RECORD_AUDIO`, `CAMERA`, `POST_NOTIFICATIONS`: Optional runtime permissions requested only when you use Voice Input, Live Object Detection, or download notifications.
  - `RECEIVE_BOOT_COMPLETED`: Merged transitively by `androidx.work:work-runtime-ktx` for WorkManager scheduling.
  - **Zero broad storage permissions** (`READ_EXTERNAL_STORAGE`, `READ_MEDIA_IMAGES`, `READ_MEDIA_VIDEO` are never requested). Local models use Android Storage Access Framework (SAF), and image prompts use the zero-permission Android Photo Picker.
- **Zero Tracking SDKs:** Verified via `./gradlew :app:dependencies --configuration distRuntimeClasspath` — zero Firebase, Google Analytics, Crashlytics, or advertising runtime SDKs are compiled into the APK.
- **Encrypted Local Storage:** Chat sessions, messages, per-model system prompts, drafts, and optional gated Hugging Face tokens are encrypted at rest with **AES-256-GCM** using keys generated inside Android Keystore (`KeystoreManager`). `android:allowBackup="false"`, `backup_rules.xml`, and `data_extraction_rules.xml` exclude local data from cloud backup and device transfer.
- **Cleartext Disabled:** `android:usesCleartextTraffic="false"` and `@xml/network_security_config` enforce HTTPS with system certificate authorities only.
- **Local Diagnostics Only:** Logs are written exclusively to `filesDir/localvault_diagnostics.log` and never uploaded automatically.

---

## Supported Versions

| Version | Supported |
| :--- | :---: |
| `1.3.x` / `main` | Yes |
| `< 1.3.0` | No (upgrade recommended) |

---

## Reporting a Vulnerability

If you discover a security vulnerability (for example: a bypass of `VaultNetworkLock`, an encryption flaw, an unsafe `Intent` / `ACTION_SEND` handling issue, or a malicious model header parser crash/DoS):

1. **Do NOT open a public GitHub issue** with active exploit details.
2. Report privately via **GitHub Security Advisories**:  
   `https://github.com/hackoilll000/OPENOFF_AI/security/advisories/new`
3. Include:
   - Affected file(s), version, or commit hash
   - Minimal reproduction steps or proof-of-concept input
   - Potential impact (data exposure, RCE, crash, network leak)
   - Any suggested remediation

We aim to acknowledge reports within **72 hours** and coordinate a patch and disclosure timeline promptly.
