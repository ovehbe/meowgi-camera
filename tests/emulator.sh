#!/bin/bash
set -euo pipefail
image='system-images;android-31;default;x86_64'
export PATH="$ANDROID_HOME/emulator:$ANDROID_HOME/platform-tools:$ANDROID_HOME/cmdline-tools/latest/bin:$PATH"
sdkmanager "emulator" "platform-tools" "$image" >/dev/null
echo no | avdmanager create avd --force -n handheld -k "$image" --device pixel_2 >/dev/null
emulator -avd handheld -no-window -no-boot-anim -no-snapshot -no-audio -camera-back emulated -camera-front emulated -gpu swiftshader_indirect -cores 2 >build/emulator.log 2>&1 &
pid=$!
trap 'kill "$pid" || true' EXIT
timeout 240s bash -c 'while [ "$(adb shell getprop sys.boot_completed 2>/dev/null | tr -d "\r")" != "1" ]; do sleep 3; done' || { tail -40 build/emulator.log; exit 1; }
adb shell input keyevent 82
PYTHONPATH=linux /usr/bin/python3 tests/emulator.py
