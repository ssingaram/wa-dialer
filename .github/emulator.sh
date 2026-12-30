#!/bin/bash
# Runs the on-device tests, then collects the screenshots they took.
mkdir -p shots
adb shell settings put global hide_error_dialogs 1
adb logcat -c
# The tests log commands for the modem; pass them on so calls really arrive.
(adb logcat -v raw -s GSMTEST:I | while read -r line; do case "$line" in call*|cancel*) echo "modem: $line"; adb emu gsm $line </dev/null;; esac; done) &
FEED=$!
./gradlew :app:connectedDebugAndroidTest; code=$?; kill $FEED
adb pull /sdcard/Download/. shots/ || true
adb logcat -d -v time > shots/logcat.txt
echo "--- device log"
grep -vE 'GoogleApi|Finsky|chatty' shots/logcat.txt | grep -E 'wadialer|DialerTest|TestRunner|FATAL|AndroidRuntime' | grep -vE 'dex2oat|PackageManager|ActivityManager: (Start|Kill)' | tail -${LOG_LINES:-150} | cut -c1-260
echo "--- calls"
grep -E 'Background activity|START u0.*InCall|ActivityTaskManager.*InCall|DISCONNECT|disconnectCause' shots/logcat.txt | tail -60 | cut -c1-300
exit $code
