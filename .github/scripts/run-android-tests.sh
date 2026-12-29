#!/usr/bin/env bash
set -uo pipefail

adb="$ANDROID_HOME/platform-tools/adb"
app=io.github.nabikendo.synand
mkdir -p android-results

"$adb" install -r -g app/build/outputs/apk/debug/app-debug.apk || exit 1
"$adb" install -r -g app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk || exit 1
"$adb" logcat -c
# Os testes procuram os textos em português, e o emulador vem em inglês.
"$adb" shell cmd locale set-app-locales "$app" --user 0 --locales pt-BR || exit 1
# Um aviso que abre por cima da tela recebe o toque do teste e cobre a imagem conferida. Ele continua na lista de avisos.
"$adb" shell settings put global heads_up_notifications_enabled 0 || exit 1
# O emulador simula um lugar escuro, e nele o Android 17 troca o protetor de tela do app pelo dele, às vezes fechando os dois.
"$adb" emu sensor set light 500 || exit 1
"$adb" emu sensor get light

# Um teste por vez: se o app cair, os outros ainda rodam.
runner="$app.test/$app.TestRunner"
discovery=$("$adb" shell am instrument -w -r -e log true "$runner" | tr -d '\r')
printf '%s\n' "$discovery" > android-results/discovery.txt
tests=$(printf '%s\n' "$discovery" |
  awk -F= '/STATUS: class=/{c=$2} /STATUS: test=/{print c "#" $2}' | sort -u)
echo "Testes descobertos: $(printf '%s' "$tests" | grep -c . || true)"
if [ -z "$tests" ]; then
  echo "Descoberta de testes vazia; saída bruta:"
  printf '%s\n' "$discovery" | head -60
fi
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

grep -E 'SynandTest|Synand  ' android-results/logcat.txt | tail -80 || true
# Stack completa de qualquer crash: é o que identifica a causa sem baixar o artefato.
if grep -q 'FATAL EXCEPTION' android-results/logcat.txt; then
  echo "Crash no logcat:"
  grep -A 40 'FATAL EXCEPTION' android-results/logcat.txt | head -90
  detail=$(grep -A 40 'FATAL EXCEPTION' android-results/logcat.txt | head -40 |
    sed 's/%/%25/g' | awk '{printf "%s%%0A", $0}')
  echo "::error title=Crash durante os testes::$detail"
fi
[ -n "$tests" ] && [ "$failed" = 0 ]
