<div align="center">
  <img src="assets/cipherdeck-icon.svg" alt="CipherDeck Icon" width="120" height="120" />
  <h1>CipherDeck for Android</h1>
  <p>
    <strong>An offline-first, cascade-encrypted password &amp; Markdown note vault for Android</strong><br />
    Built with Kotlin, Jetpack Compose, and Material 3 — fully interoperable with <a href="https://github.com/Smiley-McSmiles/CipherDeck">CipherDeck for Linux</a>.
  </p>

  <p>
    <img src="https://img.shields.io/badge/Kotlin-2.0-7F52FF?style=for-the-badge&logo=kotlin&logoColor=white" alt="Kotlin" />
    <img src="https://img.shields.io/badge/Jetpack%20Compose-Material%203-4285F4?style=for-the-badge&logo=jetpackcompose&logoColor=white" alt="Jetpack Compose Material 3" />
    <img src="https://img.shields.io/badge/Android-8.0%2B%20(API%2026)-3DDC84?style=for-the-badge&logo=android&logoColor=white" alt="Android 8.0+" />
    <img src="https://img.shields.io/badge/License-MIT-2ec27e?style=for-the-badge" alt="MIT License" />
    <img src="https://img.shields.io/badge/Crypto-Argon2id%20%2B%20AES--GCM%20%2B%20XChaCha20-62a0ea?style=for-the-badge" alt="Cascade Cryptography" />
    <img src="https://img.shields.io/badge/Signed-Ed25519-f6d32d?style=for-the-badge" alt="Ed25519 Signed" />
  </p>
</div>

---

## Screenshots

| Vault List | Markdown Note | Quick Actions | Settings |
| :---: | :---: | :---: | :---: |
| <img src="assets/screenshots/vault-list.png" alt="Vault List" width="210" /> | <img src="assets/screenshots/markdown-note.png" alt="Markdown Note" width="210" /> | <img src="assets/screenshots/quick-actions.png" alt="Quick Actions" width="210" /> | <img src="assets/screenshots/settings.png" alt="Settings" width="210" /> |

---

## Features

- **Cascade AEAD Encryption (`.cdeck`)** — Keys derived via **Argon2id** + optional **BLAKE3 keyfile** + **HKDF-SHA512**, then encrypted with **AES-256-GCM** wrapped inside **XChaCha20-Poly1305**. Vaults are binary-compatible with [CipherDeck](https://github.com/Smiley-McSmiles/CipherDeck) on Linux.
- **Ed25519 Signed &amp; Provenance-Tracked** — Every vault is signed with an Ed25519 device key, and each field revision records its author device and Hybrid Logical Clock (HLC).
- **Zero-Metadata Padding** — Zstd-compressed CBOR payloads are padded to 4 KiB buckets with CSPRNG bytes to obscure vault size.
- **Field-Level CRDT Sync &amp; Vault Merge** — Merge two or more `.cdeck` vaults without losing concurrent edits on different fields, while preserving full per-field revision history and tombstones.
- **Rich Interactive Markdown Notes** — Built-in Markdown editor and live preview with:
  - Interactive `[ ]` / `[x]` task checkboxes directly in preview
  - Fenced code blocks with syntax highlighting, language headers, and one-click **Copy** buttons
  - Clickable `` `inline code` `` snippets that copy directly to the clipboard
  - `[[Card Links]]` to jump between related cards
- **KeePass `.kdbx` Import** — Import existing KeePass databases directly on-device.
- **CSPRNG Password &amp; Passphrase Generator** — Entropy estimation, strength badges, and customizable character/passphrase rules.
- **Biometric Unlock &amp; Clipboard Safety** — Optional Android BiometricPrompt unlock, configurable auto-lock timeout, and auto-clearing clipboard.
- **Material 3 Customization** — Light/dark/system theme modes, accent color presets, and adjustable UI text scaling.

---

## Project Layout

| Package | Description |
| :--- | :--- |
| [`app/src/main/java/org/cipherdeck/android/core`](app/src/main/java/org/cipherdeck/android/core) | Cascade cryptography, `.cdeck` CBOR codec, CRDT merge engine, `.kdbx` importer, password generator |
| [`app/src/main/java/org/cipherdeck/android/ui`](app/src/main/java/org/cipherdeck/android/ui) | Jetpack Compose Material 3 screens, Markdown renderer, syntax highlighter, biometric/clipboard utilities |
| [`app/src/test/java/org/cipherdeck/android`](app/src/test/java/org/cipherdeck/android) | Unit tests for vault cryptography, CRDT round-trip/purge, and Markdown parsing |

---

## Building from Source

### Prerequisites

- **JDK 21** (with `JAVA_HOME` configured)
- **Android SDK** (Platform 35, Build-Tools 35.x, with `ANDROID_HOME` configured or `local.properties` pointing to `sdk.dir`)

### Run Unit Tests

```bash
./gradlew testDebugUnitTest --no-daemon
```

### Build Debug APK

```bash
./gradlew :app:assembleDebug --no-daemon
```

### Build Signed Release APK

Use [`build-apk.sh`](build-apk.sh) to build, `zipalign`, and `apksigner`-sign a release APK at `app/build/outputs/apk/release/app-release.apk` (generating a local release keystore if one does not already exist):

```bash
./build-apk.sh --no-daemon
```

---

## Cloud Sync &amp; Automatic Backups (`cipherdeck-server`)

CipherDeck for Android can sync your encrypted `.cdeck` vault with a self-hosted [`cipherdeck-server`](https://github.com/Smiley-McSmiles/cipherdeck-server):

1. **First Launch / Welcome Screen:** Choose **Sync to CipherDeck Sync Server** to sign in and pull an existing vault (or create a new synced vault), or **Use Local .cdeck Files Only**.
2. **Connect in Settings:** Open **Settings → Cloud Sync &amp; Backup**:
   - Enter your **Server URL** (e.g. `https://vault.example.com`).
   - Sign in with your **Username** + **Sync Password** (**Sign In &amp; Get Token** — keep your Sync Password separate from your Vault Master Password), or paste a static bearer token.
   - Enter a **Vault ID** (or tap **Browse Vaults** to pick an existing remote vault).
3. **Automatic Backups &amp; CRDT Merge-on-Sync:**
   - Choose **Off / Manual**, **Daily** (WorkManager 24h periodic sync), or **After Edits** (debounced background sync after adding/editing accounts).
   - Syncs use `If-Match` / `If-None-Match` and **CRDT-merge** concurrent edits from other devices when unlocked (if a remote change arrives while the vault is locked in the background, the worker refuses to overwrite and merges automatically on next unlock).
   - Optionally enable **Embed Sync Config in .cdeck** to store your Server URL, Vault ID, Username, and Token inside the encrypted `.cdeck` payload.

---

## License

Licensed under the [MIT License](LICENSE).
