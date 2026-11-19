#!/bin/sh
set -eu

export JAVA_HOME="${JAVA_HOME:-$HOME/jdk21}"
export ANDROID_HOME="${ANDROID_HOME:-$HOME/Android/Sdk}"

KEYSTORE_PATH="${KEYSTORE_PATH:-$HOME/.android/cipherdeck-release.jks}"
KEY_ALIAS="${KEY_ALIAS:-cipherdeck}"
KEYSTORE_PASS="${KEYSTORE_PASS:-cipherdeck-release}"
KEY_PASS="${KEY_PASS:-$KEYSTORE_PASS}"

BUILD_TOOLS_DIR="$(ls -d "$ANDROID_HOME"/build-tools/* 2>/dev/null | sort -V | tail -n 1 || true)"
if [ -z "$BUILD_TOOLS_DIR" ] || [ ! -x "$BUILD_TOOLS_DIR/apksigner" ] || [ ! -x "$BUILD_TOOLS_DIR/zipalign" ]; then
    echo "Error: Android SDK build-tools (apksigner/zipalign) not found under $ANDROID_HOME/build-tools" >&2
    exit 1
fi

if [ ! -f "$KEYSTORE_PATH" ]; then
    mkdir -p "$(dirname "$KEYSTORE_PATH")"
    echo "Generating release keystore at $KEYSTORE_PATH ..."
    "$JAVA_HOME/bin/keytool" -genkeypair -v \
        -keystore "$KEYSTORE_PATH" \
        -storepass "$KEYSTORE_PASS" \
        -keypass "$KEY_PASS" \
        -alias "$KEY_ALIAS" \
        -keyalg RSA \
        -keysize 2048 \
        -validity 10000 \
        -dname "CN=CipherDeck, OU=Android, O=CipherDeck, L=Unknown, ST=Unknown, C=US"
fi

./gradlew :app:assembleRelease "$@"

UNSIGNED_APK="app/build/outputs/apk/release/app-release-unsigned.apk"
ALIGNED_APK="app/build/outputs/apk/release/app-release-aligned.apk"
SIGNED_APK="app/build/outputs/apk/release/app-release.apk"

"$BUILD_TOOLS_DIR/zipalign" -p -f 4 "$UNSIGNED_APK" "$ALIGNED_APK"
"$BUILD_TOOLS_DIR/apksigner" sign \
    --ks "$KEYSTORE_PATH" \
    --ks-key-alias "$KEY_ALIAS" \
    --ks-pass "pass:$KEYSTORE_PASS" \
    --key-pass "pass:$KEY_PASS" \
    --out "$SIGNED_APK" \
    "$ALIGNED_APK"
rm -f "$ALIGNED_APK"

"$BUILD_TOOLS_DIR/apksigner" verify "$SIGNED_APK"
echo "Signed release APK: $SIGNED_APK"
