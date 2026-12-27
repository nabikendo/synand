#!/usr/bin/env bash
set -uo pipefail

adb="$ANDROID_HOME/platform-tools/adb"
app=io.github.nabikendo.synand
mkdir -p android-results

"$adb" install -r -g app/build/outputs/apk/debug/app-debug.apk || exit 1
"$adb" install -r -g app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk || exit 1
"$adb" logcat -c
"$adb" shell am instrument -w -r "$app.test/androidx.test.runner.AndroidJUnitRunner" | tee android-results/instrument.txt
"$adb" logcat -d > android-results/logcat.txt
"$adb" pull "/sdcard/Android/data/$app/files/screenshots" android-results/ || true

grep -E 'SynandTest|FATAL EXCEPTION|Synand  ' android-results/logcat.txt | tail -80
# O am instrument termina com sucesso mesmo quando um teste falha; o resultado está no texto.
grep -qE '^OK \([1-9]' android-results/instrument.txt
