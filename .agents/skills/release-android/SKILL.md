---
name: release-android
description: >-
  Build, test, sign, and publish a new release APK for CipherDeck Android.
  Use when bumping Android versions, running Gradle tests, signing release APKs,
  or creating a GitHub release.
---

# Release CipherDeck Android

## Environment
- `JAVA_HOME="$HOME/jdk21"` (system `/usr/lib/jvm` does not have JDK 21)
- `ANDROID_HOME="$HOME/Android/Sdk"` (`build-tools/35.0.0`)
- Keystore: `~/keystores/android-release.jks` with credentials in `~/keystores/android-release.txt` (`storepass`, `keypass`, `alias`). Never print or echo passwords.

## Steps
1. **Bump version** in `app/build.gradle.kts`: check `git describe --tags --abbrev=0` and increment `versionName` by one **patch** version (unless instructed otherwise) while incrementing `versionCode`.
2. **Run unit tests:**
   ```bash
   JAVA_HOME="$HOME/jdk21" ANDROID_HOME="$HOME/Android/Sdk" ./gradlew test
   ```
3. **Build release APK:**
   ```bash
   JAVA_HOME="$HOME/jdk21" ANDROID_HOME="$HOME/Android/Sdk" ./gradlew :app:assembleRelease
   ```
   *(AGP outputs `app/build/outputs/apk/release/CipherDeck-v<versionName>.apk`.)*
4. **Align, sign, and verify** (sourcing `android-release.txt` silently with `set +x`):
   ```bash
   set +x; set -eu
   . "$HOME/keystores/android-release.txt"
   BT="$HOME/Android/Sdk/build-tools/35.0.0"
   IN="app/build/outputs/apk/release/CipherDeck-v<versionName>.apk"
   ALIGNED="app/build/outputs/apk/release/CipherDeck-v<versionName>-aligned.apk"
   "$BT/zipalign" -p -f 4 "$IN" "$ALIGNED"
   "$BT/apksigner" sign --ks "$HOME/keystores/android-release.jks" \
     --ks-key-alias "$alias" --ks-pass "pass:$storepass" --key-pass "pass:$keypass" \
     --out "$IN" "$ALIGNED"
   rm -f "$ALIGNED"
   "$BT/apksigner" verify --print-certs "$IN"
   ```
5. **Tag & release:** Push `main`, create annotated tag `v<versionName>`, and run `gh release create v<versionName> -R Smiley-McSmiles/CipherDeck-Android` attaching `CipherDeck-v<versionName>.apk`.
