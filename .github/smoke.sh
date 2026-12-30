#!/bin/bash
# Installs the finished APK, opens it, and fails on any crash or missing Android Auto entry.
set -e
mkdir -p shots
AAPT=$(ls -d "$ANDROID_HOME"/build-tools/*/aapt2 | tail -1)
"$AAPT" dump xmltree --file AndroidManifest.xml WADialer-*.apk > shots/manifest.txt
grep -q 'android.media.browse.MediaBrowserService' shots/manifest.txt
if grep -E 'READ_SMS|RECEIVE_SMS|NOTIFICATION_LISTENER|BIND_ACCESSIBILITY' shots/manifest.txt; then echo "::error::Play Protect would block this"; exit 1; fi
adb install WADialer-*.apk
adb shell pm grant com.ssingaram.wadialer android.permission.READ_CONTACTS
adb logcat -c
adb shell am start -W -n com.ssingaram.wadialer/.ui.MainActivity
sleep 10
# The shrunk release build must ring too.
adb shell cmd role add-role-holder android.app.role.DIALER com.ssingaram.wadialer
adb shell pm grant com.ssingaram.wadialer android.permission.POST_NOTIFICATIONS
adb shell input keyevent KEYCODE_SLEEP; sleep 2
adb emu gsm call +6591112222; sleep 6
adb exec-out screencap -p > shots/release-locked-call.png
adb shell uiautomator dump /sdcard/ui.xml >/dev/null; adb shell cat /sdcard/ui.xml | grep -q 'content-desc="Answer"'
adb emu gsm cancel +6591112222; sleep 2
adb exec-out screencap -p > shots/release.png
adb logcat -d -v time > shots/release-logcat.txt
adb shell pidof com.ssingaram.wadialer
! grep -A20 "FATAL EXCEPTION" shots/release-logcat.txt
