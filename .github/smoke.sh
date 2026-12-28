#!/bin/bash
# Installs the finished APK, opens it, and fails on any crash or missing Android Auto entry.
set -e
mkdir -p shots
AAPT=$(ls -d "$ANDROID_HOME"/build-tools/*/aapt2 | tail -1)
"$AAPT" dump xmltree --file AndroidManifest.xml WADialer-*-main.apk > shots/manifest.txt
grep -q 'androidx.car.app.category.CALLING' shots/manifest.txt
"$AAPT" dump xmltree --file AndroidManifest.xml WADialer-*-fallback.apk | grep -q 'androidx.car.app.category.IOT'
if grep -E 'READ_SMS|RECEIVE_SMS|NOTIFICATION_LISTENER|BIND_ACCESSIBILITY' shots/manifest.txt; then echo "::error::Play Protect would block this"; exit 1; fi
adb install WADialer-*-fallback.apk
adb install -r WADialer-*-main.apk
adb shell pm grant com.ssingaram.wadialer android.permission.READ_CONTACTS
adb logcat -c
adb shell am start -W -n com.ssingaram.wadialer/.ui.MainActivity
sleep 10
adb exec-out screencap -p > shots/release.png
adb logcat -d -v time > shots/release-logcat.txt
adb shell pidof com.ssingaram.wadialer
! grep -A20 "FATAL EXCEPTION" shots/release-logcat.txt
