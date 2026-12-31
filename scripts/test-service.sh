#!/usr/bin/env bash
set -euo pipefail
cd -- "$(dirname -- "$0")/.."
sdk=${ANDROID_HOME:-${ANDROID_SDK_ROOT:-}}
android_jar=${ANDROID_JAR:-${sdk:+$sdk/platforms/android-33/android.jar}}
if [[ ! -f "$android_jar" ]]; then
  printf 'Install Android SDK Platform 33 and set ANDROID_HOME or ANDROID_JAR.\n' >&2
  exit 1
fi
out=$(mktemp -d "${TMPDIR:-/tmp}/brainrot-service-test.XXXXXX")
trap 'rm -rf -- "$out"' EXIT
package=io/github/csadow/brainrotfilter
javac -Xlint:all -Werror -classpath "$android_jar" -d "$out" \
  tests/android-stubs/android/*/*.java tests/android-stubs/android/view/accessibility/*.java \
  "app/src/main/java/$package/"{ProbePolicy,ProbeService,ViewerBlocker}.java \
  tests/ProbeServiceTest.java tests/ProbeServiceScanTest.java
java -cp "$out:$android_jar" io.github.csadow.brainrotfilter.ProbeServiceTest
java -cp "$out:$android_jar" io.github.csadow.brainrotfilter.ProbeServiceScanTest "$@"
if [[ $# -eq 0 ]]; then
  java -cp "$out:$android_jar" io.github.csadow.brainrotfilter.ProbeServiceScanTest watch
  java -cp "$out:$android_jar" io.github.csadow.brainrotfilter.ProbeServiceScanTest scope
fi
