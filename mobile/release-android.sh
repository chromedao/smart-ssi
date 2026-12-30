#!/usr/bin/env bash
# Builds the signed Android app for the Play Store, Chromes only (the proofs are not in it).
#
#   mobile/release-android.sh key    once: makes the upload key, and asks you for its password
#   mobile/release-android.sh        the bundle to give to Play Console; raise versionCode in app/build.gradle.kts first
#
# The upload key only proves to Google that the bundle comes from us: Google keeps the key phones trust (Play App
# Signing). Keep a copy of the file and its password; lost, Google can replace it on demand.
# Notifications need mobile/android/app/src/chromes/google-services.json (Firebase > Project settings > Your apps).
set -euo pipefail
cd "$(dirname "$0")/android"
export CHROMES_UPLOAD_KEY="${CHROMES_UPLOAD_KEY:-$HOME/.chromes/upload.jks}"
export JAVA_HOME="${JAVA_HOME:-/Applications/Android Studio.app/Contents/jbr/Contents/Home}"
export ANDROID_HOME="${ANDROID_HOME:-$HOME/Library/Android/sdk}"

if [ "${1:-}" = key ]; then
  [ -e "$CHROMES_UPLOAD_KEY" ] && { echo "There is a key already: $CHROMES_UPLOAD_KEY"; exit 1; }
  mkdir -p "$(dirname "$CHROMES_UPLOAD_KEY")"
  "$JAVA_HOME/bin/keytool" -genkeypair -keystore "$CHROMES_UPLOAD_KEY" -alias upload -keyalg RSA -keysize 4096 -validity 10000 -dname "CN=Chrome DAO"
  chmod 600 "$CHROMES_UPLOAD_KEY"
  echo "Made: $CHROMES_UPLOAD_KEY. Keep a copy of it, and its password, somewhere safe."
  exit
fi

[ -e "$CHROMES_UPLOAD_KEY" ] || { echo "No upload key yet: mobile/release-android.sh key"; exit 1; }
[ -e app/src/chromes/google-services.json ] || echo "No google-services.json: this version never mentions notifications."
if [ -z "${CHROMES_UPLOAD_PASSWORD:-}" ]; then
  read -r -s -p "Password of the upload key: " CHROMES_UPLOAD_PASSWORD; echo
fi
export CHROMES_UPLOAD_PASSWORD
# No daemon: the password leaves with the build.
./gradlew --no-daemon --max-workers=4 testChromesReleaseUnitTest bundleChromesRelease
echo "Ready: $PWD/app/build/outputs/bundle/chromesRelease/app-chromes-release.aab"
