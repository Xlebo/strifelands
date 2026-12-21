#!/usr/bin/env bash
# Builds the Android APK and uploads it to Firebase App Distribution so testers can install it on their phones.
#
#   tools/distribute.sh                 # debug build against the Render server (default)
#   tools/distribute.sh "release notes" # with notes
#
# One-time setup (see CLAUDE.md, "Distributing to testers"): `firebase login`, a Firebase project with an Android app
# `com.strifelands.game`, a tester group; put the app id and group into tools/distribute.config.
set -euo pipefail
cd "$(dirname "$0")/.."

CONFIG="tools/distribute.config"
[ -f "$CONFIG" ] && source "$CONFIG"
: "${FIREBASE_APP_ID:?set FIREBASE_APP_ID in $CONFIG (Firebase console -> Project settings -> Your apps -> App ID)}"
GROUPS_LIST="${FIREBASE_GROUPS:-testers}"
NOTES="${1:-$(git log -1 --pretty=%s)}"

# versionCode must grow with every upload; the commit count is a simple monotonic number.
CODE="$(git rev-list --count HEAD)"
# clean first: BuildConfig.SERVER_URL is a constant that Kotlin inlines, and an incremental build can keep a stale URL
./gradlew :game:android:clean :game:android:assembleDebug "-PversionCode=$CODE" --no-daemon

APK="game/android/build/outputs/apk/debug/android-debug.apk"
[ -f "$APK" ] || APK="$(ls game/android/build/outputs/apk/debug/*.apk | head -1)"
echo "Uploading $APK (versionCode $CODE) to group(s): $GROUPS_LIST"
firebase appdistribution:distribute "$APK" --app "$FIREBASE_APP_ID" --groups "$GROUPS_LIST" ${FIREBASE_PROJECT:+--project "$FIREBASE_PROJECT"} --release-notes "$NOTES"
