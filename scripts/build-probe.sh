#!/usr/bin/env bash
set -euo pipefail
cd -- "$(dirname -- "$0")/.."
sdk=${ANDROID_HOME:-${ANDROID_SDK_ROOT:-}}
android_jar=${ANDROID_JAR:-${sdk:+$sdk/platforms/android-33/android.jar}}
if [[ ! -f "$android_jar" ]]; then
  printf 'Install Android SDK Platform 33 and set ANDROID_HOME or ANDROID_JAR.\n' >&2
  exit 1
fi
if [[ -n "$sdk" ]]; then
  export PATH="$sdk/build-tools/${ANDROID_BUILD_TOOLS_VERSION:-35.0.0}:$PATH"
fi
source_dir=app/src/main
out=$(mktemp -d "${TMPDIR:-/tmp}/brainrot-build.XXXXXX")
trap 'rm -rf -- "$out"' EXIT
mkdir -p build "$out/classes" "$out/dex"
aapt2 compile --dir "$source_dir/res" -o "$out/resources.zip"
aapt2 link -I "$android_jar" --manifest "$source_dir/AndroidManifest.xml" \
  --version-code 7 --version-name 0.7.0-viewer-probe -o "$out/unsigned.apk" "$out/resources.zip"
javac --release 8 -Xlint:all -Werror -classpath "$android_jar" -d "$out/classes" \
  "$source_dir"/java/io/github/csadow/brainrotfilter/*.java
jar cf "$out/classes.jar" -C "$out/classes" .
if [[ -n "${ANDROID_D8_JAR:-}" ]]; then
  dexer=(java -cp "$ANDROID_D8_JAR" com.android.tools.r8.D8)
else
  dexer=(d8)
fi
"${dexer[@]}" --min-api 33 --lib "$android_jar" --output "$out/dex" "$out/classes.jar"
(cd "$out/dex" && aapt add "$out/unsigned.apk" classes.dex)
zipalign -f 4 "$out/unsigned.apk" "$out/aligned.apk"
key=${PROBE_DEBUG_KEYSTORE:-build/probe-debug.keystore}
if [[ ! -f "$key" ]]; then
  if [[ -n "${PROBE_DEBUG_KEYSTORE:-}" ]]; then
    printf 'Specified probe debug key does not exist: %s\n' "$key" >&2
    exit 1
  fi
  keytool -genkeypair -keystore "$key" -storepass android -keypass android \
    -alias probe-debug -keyalg RSA -keysize 2048 -validity 3650 \
    -dname 'CN=Brainrot Probe Debug' >/dev/null
fi
apk=build/brainrot-probe-debug.apk
apksigner sign --ks "$key" --ks-pass pass:android --ks-key-alias probe-debug \
  --key-pass pass:android --out "$out/signed.apk" "$out/aligned.apk"
apksigner verify --verbose "$out/signed.apk"
zipalign -c 4 "$out/signed.apk"
mv -- "$out/signed.apk" "$apk"
printf 'APK: %s/%s\n' "$PWD" "$apk"
