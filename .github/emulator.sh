#!/bin/bash
# Runs the on-device tests, then collects the screenshots they took.
mkdir -p shots
adb shell settings put global hide_error_dialogs 1
adb logcat -c
./gradlew :app:connectedDebugAndroidTest; code=$?
adb pull /sdcard/Download/. shots/ || true
adb logcat -d -v time > shots/logcat.txt
echo "--- device log"
grep -vE 'GoogleApi|Finsky|chatty' shots/logcat.txt | grep -E 'wadialer|DialerTest|TestRunner|FATAL|AndroidRuntime' | grep -vE 'dex2oat|PackageManager|ActivityManager: (Start|Kill)' | tail -${LOG_LINES:-150} | cut -c1-260
exit $code
