#!/usr/bin/env bash
set -euo pipefail
umask 077
# Only run on trusted owner PRs or main. No signing secrets are passed to Gradle.
for name in KEYSTORE_BASE64 KEYSTORE_PASSWORD KEY_ALIAS KEY_PASSWORD; do
    [[ -n "${!name:-}" ]] || { echo "::error::Missing signing secret: $name"; exit 1; }
done
SOURCE_APK="$1"
OUTPUT_APK="$2"
: "${EXPECTED_VERSION_NAME:?}" "${EXPECTED_VERSION_CODE:?}" "${EXPECTED_SHA:?}"
BT="$ANDROID_HOME/build-tools/36.0.0"
work="$(mktemp -d "$RUNNER_TEMP/sce-sign.XXXXXXXX")"
trap 'rm -rf "$work"' EXIT
printf '%s' "$KEYSTORE_BASE64" | base64 --decode > "$work/release.jks"
keytool -list -keystore "$work/release.jks" -storepass:env KEYSTORE_PASSWORD -alias "$KEY_ALIAS" >/dev/null
expected="$(keytool -exportcert -keystore "$work/release.jks" -storepass:env KEYSTORE_PASSWORD -alias "$KEY_ALIAS" | sha256sum | awk '{print $1}')"
mkdir -p "$(dirname "$OUTPUT_APK")"
"$BT/zipalign" -P 16 -f 4 "$SOURCE_APK" "$work/aligned.apk"
"$BT/apksigner" sign --ks "$work/release.jks" --ks-key-alias "$KEY_ALIAS" \
    --ks-pass env:KEYSTORE_PASSWORD --key-pass env:KEY_PASSWORD \
    --out "$OUTPUT_APK" "$work/aligned.apk"
report="$("$BT/apksigner" verify --verbose --print-certs "$OUTPUT_APK")"
printf '%s\n' "$report"
actual="$(awk '/^Signer #[0-9]+ certificate SHA-256 digest:/{print $NF; exit}' <<< "$report" | tr -d ':' | tr '[:upper:]' '[:lower:]')"
[[ -n "$actual" && "$actual" == "$expected" ]]
if grep -qi 'CN=Android Debug' <<< "$report"; then
    echo "::error::Debug certificate cannot sign official artifacts"; exit 1
fi
"$BT/zipalign" -c -P 16 4 "$OUTPUT_APK"
badging="$("$BT/aapt" dump badging "$OUTPUT_APK")"
package_line="${badging%%$'\n'*}"
[[ "$package_line" == *"name='${EXPECTED_PACKAGE:-com.igorcv88.samsungcameraenhancer}'"* ]]
[[ "$package_line" == *"versionCode='$EXPECTED_VERSION_CODE'"* ]]
[[ "$package_line" == *"versionName='$EXPECTED_VERSION_NAME'"* ]]
(
    cd "$(dirname "$OUTPUT_APK")"
    sha256sum "$(basename "$OUTPUT_APK")" > "$(basename "$OUTPUT_APK").sha256"
    printf 'SHA=%s\nVERSION_NAME=%s\nVERSION_CODE=%s\nSIGNER_SHA256=%s\n' \
        "$EXPECTED_SHA" "$EXPECTED_VERSION_NAME" "$EXPECTED_VERSION_CODE" "$actual" > build-info.txt
)
