#!/usr/bin/env bash
# A virtual TV like the smallest one in the house: Android 9, 32 bit, 2 GB of memory, 1920x1080.
set -euo pipefail
echo 'KERNEL=="kvm", GROUP="kvm", MODE="0666", OPTIONS+="static_node=kvm"' | sudo tee /etc/udev/rules.d/99-kvm.rules >/dev/null
sudo udevadm control --reload-rules && sudo udevadm trigger --name-match=kvm
sdk=$ANDROID_HOME; tools=$sdk/cmdline-tools/latest/bin
export ANDROID_AVD_HOME=$HOME/trial-avd; mkdir -p "$ANDROID_AVD_HOME"
image="system-images;android-28;android-tv;x86"
yes | $tools/sdkmanager --licenses >/dev/null || true
$tools/sdkmanager --install "$image" emulator platform-tools >/dev/null
echo no | $tools/avdmanager create avd -f -n tv -k "$image" -d tv_1080p
cat >> "$ANDROID_AVD_HOME/tv.avd/config.ini" <<C
hw.ramSize=2048
vm.heapSize=192
disk.dataPartition.size=4G
hw.lcd.width=1920
hw.lcd.height=1080
hw.lcd.density=320
hw.keyboard=yes
C
for try in 1 2; do
  nohup $sdk/emulator/emulator -avd tv -memory 2048 -cores 2 -gpu swiftshader_indirect -no-window -no-audio -no-boot-anim -no-snapshot -wipe-data > emulator.log 2>&1 &
  pid=$!
  for _ in $(seq 120); do
    [ "$(timeout 5 $sdk/platform-tools/adb shell getprop sys.boot_completed 2>/dev/null | tr -d '\r')" = 1 ] && exit 0
    kill -0 $pid 2>/dev/null || break
    sleep 2
  done
  echo "the virtual TV did not start (try $try)"; tail -20 emulator.log; kill $pid 2>/dev/null || true; sleep 5
done
exit 1
