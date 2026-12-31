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
# Every call to a sleeping phone must light the screen and show who is calling.
for n in 1 2 3 4 5; do
  adb shell input keyevent KEYCODE_SLEEP; sleep 3
  adb emu gsm call +659111222$n
  SEEN=no
  for i in 1 2 3 4 5 6; do
    sleep 2
    adb shell rm -f /sdcard/ui.xml
    adb shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1 || true
    if adb shell cat /sdcard/ui.xml 2>/dev/null | grep -q 'content-desc="Answer"' && adb shell dumpsys power | grep -q 'mWakefulness=Awake'; then SEEN=yes; break; fi
  done
  echo "Sleeping phone, call $n: visible=$SEEN (look $i)"
  adb exec-out screencap -p > shots/release-locked-call-$n.png
  if [ $SEEN = no ]; then
    adb shell dumpsys activity activities | grep -E 'ResumedActivity|isSleeping' || true
    adb logcat -d -v time | grep -E 'START u0|FullScreen|fullscreen|Background activity|FATAL|PowerManagerService' | tail -40 | cut -c1-240
    exit 1
  fi
  adb emu gsm cancel +659111222$n; sleep 3
done
adb exec-out screencap -p > shots/release.png
adb logcat -d -v time > shots/release-logcat.txt
adb shell pidof com.ssingaram.wadialer
! grep -A20 "FATAL EXCEPTION" shots/release-logcat.txt
