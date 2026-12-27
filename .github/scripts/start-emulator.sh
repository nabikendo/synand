#!/usr/bin/env bash
set -euo pipefail

# Libera a aceleração de hardware para o usuário do CI.
echo 'KERNEL=="kvm", GROUP="kvm", MODE="0666", OPTIONS+="static_node=kvm"' | sudo tee /etc/udev/rules.d/99-kvm.rules
sudo udevadm control --reload-rules
sudo udevadm trigger --name-match=kvm

tools="$ANDROID_HOME/cmdline-tools/latest/bin"
yes | "$tools/sdkmanager" --licenses > /dev/null || true
"$tools/sdkmanager" --install emulator platform-tools "$IMAGE" > /dev/null
echo no | "$tools/avdmanager" create avd --name teste --package "$IMAGE" --device pixel_6

nohup "$ANDROID_HOME/emulator/emulator" -avd teste -no-window -no-audio -no-boot-anim -no-snapshot \
  -gpu swiftshader_indirect -memory 4096 -cores 4 > emulator.log 2>&1 &

if ! timeout 600 "$ANDROID_HOME/platform-tools/adb" wait-for-device shell \
  'while [ "$(getprop sys.boot_completed)" != 1 ]; do sleep 2; done'; then
  tail -50 emulator.log
  exit 1
fi
"$ANDROID_HOME/platform-tools/adb" shell getprop ro.build.version.release
