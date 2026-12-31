#!/bin/bash
set -euo pipefail
# Use fresh AVDs for both the legacy and Android 13+ Back dispatch paths.
case "${1:-}" in
    "") "$0" 34; "$0" 31; exit ;;
    31) image='system-images;android-31;default;x86_64' ;;
    34) image='system-images;android-34;google_apis;x86_64'; export MEOWGI_HOME_ONLY=1 ;;
    *) exit 2 ;;
esac
echo "Testing Android API $1"
export PATH="$ANDROID_HOME/emulator:$ANDROID_HOME/platform-tools:$ANDROID_HOME/cmdline-tools/latest/bin:$PATH"
export ANDROID_USER_HOME="$HOME/.android" ANDROID_AVD_HOME="$HOME/.android/avd"
mkdir -p "$ANDROID_AVD_HOME"
sdkmanager "emulator" "platform-tools" "$image" >/dev/null
echo no | avdmanager create avd --force -n handheld -k "$image" --device pixel_2 --path "$ANDROID_AVD_HOME/handheld.avd"
if ! test -s "$ANDROID_AVD_HOME/handheld.ini"; then
    test -s "$ANDROID_AVD_HOME/handheld.avd/config.ini"
    printf 'avd.ini.encoding=UTF-8\npath=%s/handheld.avd\ntarget=android-%s\n' "$ANDROID_AVD_HOME" "$1" >"$ANDROID_AVD_HOME/handheld.ini"
fi
config="$ANDROID_AVD_HOME/handheld.avd/config.ini"
sed -i -E '/^(disk.dataPartition.size|hw.keyboard|hw.lcd.width|hw.lcd.height|hw.lcd.density|hw.sdCard)\s*=/d' "$config"
printf 'disk.dataPartition.size=2048M\nhw.keyboard=yes\nhw.lcd.width=640\nhw.lcd.height=960\nhw.lcd.density=320\nhw.sdCard=no\n' >> "$config"
emulator -list-avds
# The hosted runner can reset the KVM ACL when the first emulator shuts down.
# Restore the workflow's per-user grant only on the disposable CI machine.
if [[ "${GITHUB_ACTIONS:-}" == true && "$ANDROID_HOME" == /usr/local/lib/android/sdk && ! -w /dev/kvm ]]; then
    sudo setfacl -m u:"$USER":rw /dev/kvm
fi
emulator -avd handheld -wipe-data -partition-size 2048 -no-metrics -no-window -no-boot-anim -no-snapshot -no-audio -camera-back emulated -camera-front emulated -gpu swiftshader -cores 2 >build/emulator.log 2>&1 &
pid=$!
trap 'kill "$pid" 2>/dev/null || true; wait "$pid" || true' EXIT
deadline=$((SECONDS+210))
while [ "$(adb shell getprop sys.boot_completed 2>/dev/null | tr -d '\r')" != "1" ]; do
    if ! kill -0 "$pid" 2>/dev/null || (( SECONDS > deadline )); then
        tail -60 build/emulator.log
        exit 1
    fi
    sleep 3
done
test "$(adb shell getprop ro.build.version.sdk | tr -d '\r')" = "$1"
adb shell input keyevent 82
PYTHONPATH=linux /usr/bin/python3 tests/emulator.py
