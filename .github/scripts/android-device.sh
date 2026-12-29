#!/usr/bin/env bash
# Run only on a fresh CI emulator. Capture synthetic examples before the APK is uninstalled.
set -euo pipefail
./gradlew --no-daemon assembleDebug assembleDebugAndroidTest
adb shell wm size 780x1680
adb shell wm density 320
adb install -t app/build/outputs/apk/debug/app-debug.apk
adb install -t app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
adb shell am instrument -w -e screenshots true ru.jagernau.garage.debug.test/androidx.test.runner.AndroidJUnitRunner | tee device-tests.log
grep -Eq '^OK \([1-9][0-9]* tests?\)' device-tests.log
mkdir -p screenshots
for png in shop.png result.png compare.png; do
    adb pull "/sdcard/Android/data/ru.jagernau.garage.debug/files/$png" "screenshots/$png"
done
