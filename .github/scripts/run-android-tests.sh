#!/usr/bin/env bash
set -uo pipefail

adb="$ANDROID_HOME/platform-tools/adb"
app=io.github.nabikendo.synand
mkdir -p android-results

"$adb" install -r -g app/build/outputs/apk/debug/app-debug.apk || exit 1
"$adb" install -r -g app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk || exit 1
"$adb" logcat -c

# Um teste por vez: se o app cair, os outros ainda rodam.
runner="$app.test/androidx.test.runner.AndroidJUnitRunner"
tests=$("$adb" shell am instrument -w -r -e log true "$runner" | tr -d '\r' |
  awk -F= '/STATUS: class=/{c=$2} /STATUS: test=/{print c "#" $2}' | sort -u)
failed=0
for test in $tests; do
  output=$("$adb" shell am instrument -w -e class "$test" "$runner" | tr -d '\r')
  printf '%s\n' "$output" >> android-results/instrument.txt
  if grep -qE '^OK \([1-9]' <<< "$output"; then
    echo "PASSOU $test"
  else
    echo "FALHOU $test"
    printf '%s\n' "$output" | head -40
    # Anotação do job: é o que aparece na página de checks sem baixar o artefato.
    detail=$(printf '%s\n' "$output" | grep -vE '^INSTRUMENTATION_|^Time:' | head -25 | sed 's/%/%25/g' | awk '{printf "%s%%0A", $0}')
    echo "::error title=Teste falhou: $test::$detail"
    failed=1
  fi
done
"$adb" logcat -d > android-results/logcat.txt
"$adb" pull "/sdcard/Android/data/$app/files/screenshots" android-results/ || true

grep -E 'SynandTest|FATAL EXCEPTION|Synand  ' android-results/logcat.txt | tail -80
[ -n "$tests" ] && [ "$failed" = 0 ]
