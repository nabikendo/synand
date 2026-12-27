#!/usr/bin/env bash
set -euo pipefail

# O avdmanager e o emulador procuram perfis em pastas diferentes quando XDG_CONFIG_HOME existe, como no CI.
export ANDROID_AVD_HOME="$HOME/.android/avd"
mkdir -p "$ANDROID_AVD_HOME"

# Libera a aceleração de hardware para o usuário do CI.
echo 'KERNEL=="kvm", GROUP="kvm", MODE="0666", OPTIONS+="static_node=kvm"' | sudo tee /etc/udev/rules.d/99-kvm.rules
sudo udevadm control --reload-rules
sudo udevadm trigger --name-match=kvm

tools="$ANDROID_HOME/cmdline-tools/latest/bin"
adb="$ANDROID_HOME/platform-tools/adb"
yes 2> /dev/null | "$tools/sdkmanager" --licenses > /dev/null || true
"$tools/sdkmanager" --install emulator platform-tools "$IMAGE" > /dev/null
echo no | "$tools/avdmanager" create avd --name teste --package "$IMAGE" --device pixel_6

nohup "$ANDROID_HOME/emulator/emulator" -avd teste -no-window -no-audio -no-boot-anim -no-snapshot \
  -gpu swiftshader_indirect -memory 4096 -cores 4 > emulator.log 2>&1 &
emulator=$!

for _ in $(seq 200); do
  if [ "$("$adb" shell getprop sys.boot_completed 2> /dev/null | tr -d '\r')" = 1 ]; then
    echo "Android $("$adb" shell getprop ro.build.version.release) pronto"
    exit 0
  fi
  # Se o emulador fechou sozinho, não adianta esperar.
  kill -0 "$emulator" 2> /dev/null || break
  sleep 3
done
echo "O emulador não iniciou"
tail -50 emulator.log
exit 1
