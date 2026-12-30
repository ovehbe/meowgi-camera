#!/bin/bash
set -euo pipefail
image='system-images;android-31;default;x86_64'
export PATH="$ANDROID_HOME/emulator:$ANDROID_HOME/platform-tools:$ANDROID_HOME/cmdline-tools/latest/bin:$PATH"
export ANDROID_USER_HOME="$HOME/.android" ANDROID_AVD_HOME="$HOME/.android/avd"
mkdir -p "$ANDROID_AVD_HOME"
sdkmanager "emulator" "platform-tools" "$image" >/dev/null
echo no | avdmanager create avd --force -n handheld -k "$image" --device pixel_2 --path "$ANDROID_AVD_HOME/handheld.avd"
if ! test -s "$ANDROID_AVD_HOME/handheld.ini"; then
    test -s "$ANDROID_AVD_HOME/handheld.avd/config.ini"
    printf 'avd.ini.encoding=UTF-8\npath=%s/handheld.avd\ntarget=android-31\n' "$ANDROID_AVD_HOME" >"$ANDROID_AVD_HOME/handheld.ini"
fi
config="$ANDROID_AVD_HOME/handheld.avd/config.ini"
sed -i -E '/^(disk.dataPartition.size|hw.keyboard|hw.lcd.width|hw.lcd.height|hw.lcd.density|hw.sdCard)\s*=/d' "$config"
printf 'disk.dataPartition.size=2048M\nhw.keyboard=yes\nhw.lcd.width=640\nhw.lcd.height=960\nhw.lcd.density=320\nhw.sdCard=no\n' >> "$config"
emulator -list-avds
emulator -avd handheld -partition-size 2048 -no-metrics -no-window -no-boot-anim -no-snapshot -no-audio -camera-back emulated -camera-front emulated -gpu swiftshader -cores 2 >build/emulator.log 2>&1 &
pid=$!
trap 'kill "$pid" 2>/dev/null || true' EXIT
deadline=$((SECONDS+210))
while [ "$(adb shell getprop sys.boot_completed 2>/dev/null | tr -d '\r')" != "1" ]; do
    if ! kill -0 "$pid" 2>/dev/null || (( SECONDS > deadline )); then
        tail -60 build/emulator.log
        exit 1
    fi
    sleep 3
done
adb shell input keyevent 82
PYTHONPATH=linux /usr/bin/python3 tests/emulator.py
