#!/bin/bash
# Installs the finished APK, opens it, and fails on any crash or missing Android Auto entry.
set -e
mkdir -p shots
AAPT=$(ls -d "$ANDROID_HOME"/build-tools/*/aapt2 | tail -1)
"$AAPT" dump xmltree --file AndroidManifest.xml WADialer-*.apk > shots/manifest.txt
grep -q 'android.media.browse.MediaBrowserService' shots/manifest.txt
if grep -E 'READ_SMS|RECEIVE_SMS|NOTIFICATION_LISTENER|BIND_ACCESSIBILITY' shots/manifest.txt; then echo "::error::Play Protect would block this"; exit 1; fi
"$AAPT" dump xmltree --file AndroidManifest.xml WADialer_helper-*.apk | grep -q BIND_ACCESSIBILITY_SERVICE
"$AAPT" dump xmltree --file res/xml/helper.xml WADialer_helper-*.apk > shots/helper.txt || true
adb install WADialer-*.apk
adb shell pm grant com.ssingaram.wadialer android.permission.READ_CONTACTS
adb logcat -c
adb shell am start -W -n com.ssingaram.wadialer/.ui.MainActivity
sleep 10
# The shrunk release build must ring too.
adb shell cmd role add-role-holder android.app.role.DIALER com.ssingaram.wadialer
adb shell pm grant com.ssingaram.wadialer android.permission.POST_NOTIFICATIONS
adb shell input keyevent KEYCODE_SLEEP; sleep 2
# Every call to a sleeping phone must light the screen and put the call screen in front, by Android's own account.
# Reading the buttons is a second check; that tool sometimes fails on a busy emulator, so one miss in five is let through.
sleep 30
READ=0
for n in 1 2 3 4 5; do
  adb shell input keyevent KEYCODE_SLEEP; sleep 3
  adb shell dumpsys power | grep -q 'mWakefulness=A[sw]' || true
  adb emu gsm call +659111222$n
  FRONT=no; ANSWER=no; FOCUS=
  for i in 1 2 3 4 5 6; do
    sleep 2
    FOCUS=$(adb shell dumpsys window | grep -m1 mCurrentFocus || true)
    AWAKE=$(adb shell dumpsys power | grep -m1 'mWakefulness=' || true)
    if [[ "$FOCUS" == *InCallActivity* && "$AWAKE" == *Awake* ]]; then FRONT=yes; fi
    adb shell rm -f /sdcard/ui.xml
    SAID=$(adb shell uiautomator dump /sdcard/ui.xml 2>&1 || true)
    if adb shell cat /sdcard/ui.xml 2>/dev/null | grep -q 'content-desc="Answer"'; then ANSWER=yes; fi
    if [ $FRONT = yes ] && [ $ANSWER = yes ]; then break; fi
  done
  [ $ANSWER = yes ] && READ=$((READ+1))
  echo "Sleeping phone, call $n: in front=$FRONT, Answer button read=$ANSWER (look $i) $FOCUS"
  [ $ANSWER = yes ] || { echo "reader said: $SAID"; adb shell cat /sdcard/ui.xml 2>/dev/null | grep -oE '(text|content-desc)="[^"]+"' | head -20 || true; }
  if [ $FRONT = no ]; then
    adb logcat -d -v time | grep -E 'START u0|FullScreen|Background activity|FATAL|PowerManagerService|ANR' | tail -40 | cut -c1-240
    exit 1
  fi
  adb emu gsm cancel +659111222$n; sleep 3
done
[ $READ -ge 4 ] || { echo "::error::The Answer button was readable in only $READ of 5 calls"; exit 1; }
adb exec-out screencap -p > shots/release.png
adb logcat -d -v time > shots/release-logcat.txt
adb shell pidof com.ssingaram.wadialer
! grep -A20 "FATAL EXCEPTION" shots/release-logcat.txt
# The helper APK goes on top, its helper switches on, and nothing crashes.
adb logcat -c
adb install -r WADialer_helper-*.apk
adb shell settings put secure enabled_accessibility_services com.ssingaram.wadialer/com.ssingaram.wadialer.HelperService
adb shell settings put secure accessibility_enabled 1
adb shell am start -W -n com.ssingaram.wadialer/.ui.MainActivity
sleep 6
adb shell dumpsys accessibility > shots/accessibility.txt
grep -iE 'bound services|WA Dialer call helper' shots/accessibility.txt | head
grep -q 'WA Dialer call helper' shots/accessibility.txt
adb shell pidof com.ssingaram.wadialer
adb logcat -d -v time > shots/helper-logcat.txt
! grep -A20 "FATAL EXCEPTION" shots/helper-logcat.txt
