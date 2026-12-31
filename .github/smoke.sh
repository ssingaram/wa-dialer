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
adb emu gsm call +6591112222; sleep 4
# Reading the screen can fail for a moment while it changes, so look several times during one long ring.
SEEN=no
for i in 1 2 3 4 5 6; do
  adb shell rm -f /sdcard/ui.xml
  adb shell uiautomator dump /sdcard/ui.xml || true
  if adb shell cat /sdcard/ui.xml 2>/dev/null | grep -q 'content-desc="Answer"'; then SEEN=yes; break; fi
  sleep 2
done
adb exec-out screencap -p > shots/release-locked-call.png
echo "Locked ring visible: $SEEN (look $i)"
if [ $SEEN = no ]; then
  adb shell dumpsys activity activities | grep -E 'ResumedActivity|mSleeping|isSleeping' || true
  adb shell dumpsys power | grep -E 'mWakefulness=' || true
  adb shell cat /sdcard/ui.xml | head -c 3000 || true; echo
  adb logcat -d -v time | grep -E 'wadialer|FATAL|InCallActivity|fullScreen|gsm|Telecom.*RING' | tail -60 | cut -c1-240
  exit 1
fi
adb emu gsm cancel +6591112222; sleep 2
adb exec-out screencap -p > shots/release.png
adb logcat -d -v time > shots/release-logcat.txt
adb shell pidof com.ssingaram.wadialer
! grep -A20 "FATAL EXCEPTION" shots/release-logcat.txt
