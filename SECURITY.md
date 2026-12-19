# Security & Privacy Policy — OPENOFF AI (`LocalVault`)

## Zero-Telemetry & Air-Gapped Privacy Guarantee

OPENOFF AI (`LocalVault`) is engineered so that **your prompts, conversations, attached images, drafts, and model outputs never leave your Android device**:

- **Zero Inference Network Calls:** Prompt formatting, tokenization, KV-cache management, and token generation execute strictly inside the local on-device `llama.cpp` runtime. No external server, relay, or cloud API is ever contacted.
- **Hard-Enforced Vault Lock:** Enabling the **Offline / Vault Lock** pill activates `VaultNetworkLock`, which blocks all outbound OkHttp requests inside the app process—even Hugging Face Hub search and downloads.
- **Strict Permission Footprint:**
  - `INTERNET` / `ACCESS_NETWORK_STATE` / `FOREGROUND_SERVICE_DATA_SYNC`: Used **only** for user-initiated Hugging Face Hub browsing and resumable model downloads.
  - `RECORD_AUDIO` / `POST_NOTIFICATIONS`: Optional runtime permissions requested only when you tap Voice Input or start a download.
  - **Zero broad storage permissions** (`READ_EXTERNAL_STORAGE`, `READ_MEDIA_IMAGES`, `READ_MEDIA_VIDEO` are never requested). Local models use Android Storage Access Framework (SAF), and vision prompts use the zero-permission Android Photo Picker.
- **Zero Tracking SDKs:** Firebase, Google Analytics, Crashlytics, and advertising SDKs are intentionally excluded from `app/build.gradle.kts`.
- **Encrypted Local Storage:** Chat sessions, messages, per-model system prompts, drafts, and optional gated Hugging Face tokens are encrypted at rest with **AES-256-GCM** using keys generated inside Android Keystore. `android:allowBackup="false"` prevents automatic cloud backups of private data.
- **Cleartext Disabled:** `android:usesCleartextTraffic="false"` and `@xml/network_security_config` enforce HTTPS for optional Hub downloads.
- **Local Diagnostics Only:** Crash and native engine logs are written exclusively to `filesDir/localvault_diagnostics.log` and never uploaded automatically.

---

## Supported Versions

| Version | Supported |
| :--- | :---: |
| `1.0.x` / `main` | Yes |
| `< 1.0.0` | No |

---

## Reporting a Vulnerability

If you discover a security vulnerability (for example: a bypass of `VaultNetworkLock`, an encryption flaw, an unsafe `Intent` / `ACTION_SEND` handling issue, or a malicious GGUF header parser crash/DoS):

1. **Do NOT open a public GitHub issue** with active exploit details.
2. Report privately via **GitHub Security Advisories**:  
   `https://github.com/hackoilll000/OPENOFF_AI/security/advisories/new`
3. Include:
   - Affected file(s), version, or commit hash
   - Minimal reproduction steps or proof-of-concept input
   - Potential impact (data exposure, RCE, crash, network leak)
   - Any suggested remediation

We aim to acknowledge reports within **72 hours** and coordinate a patch and disclosure timeline promptly.
