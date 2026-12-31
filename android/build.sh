#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
export LC_ALL=C.UTF-8
sdk=${ANDROID_HOME:-${ANDROID_SDK_ROOT:-$HOME/Android/Sdk}}
BT=${BT:-"$sdk/build-tools/35.0.0"}
ANDROID_JAR=${ANDROID_JAR:-"$sdk/platforms/android-35/android.jar"}
build="$PWD/build/android"
out="$PWD/dist/meowgi-camera-0.4.4.apk"
rm -rf "$build"
mkdir -p "$build"/{classes,dex} dist
python3 android/generate.py
"$BT/aapt2" compile --dir android/res -o "$build/resources.zip"
"$BT/aapt2" link -I "$ANDROID_JAR" --manifest "$build/AndroidManifest.xml" --java "$build" \
    -o "$build/resources.apk" "$build/resources.zip"
mapfile -t sources < <(find android/src "$build" -name '*.java' |sort)
java -m jdk.compiler/com.sun.tools.javac.Main -source 8 -target 8 -Xlint:-options -encoding UTF-8 \
   -g:source,lines -bootclasspath "$ANDROID_JAR:$BT/core-lambda-stubs.jar" -d "$build/classes" "${sources[@]}"
mapfile -t classes < <(find "$build/classes" -name '*.class' |sort)
"$BT/d8" --release --lib "$ANDROID_JAR" --min-api 26 --output "$build/dex" "${classes[@]}"
python3 - <<'PY'
import zipfile, pathlib
d=pathlib.Path('build/android')
with zipfile.ZipFile(d/'resources.apk') as src,zipfile.ZipFile(d/'raw.apk','w') as out:
    for i in sorted(src.namelist()):
        out.writestr(zipfile.ZipInfo(i),src.read(i))
    out.writestr(zipfile.ZipInfo('classes.dex'),(d/'dex/classes.dex').read_bytes())
PY
"$BT/zipalign" -f 4 "$build/raw.apk" "$build/unsigned.apk"
if [[ -z "${MEOWGI_KEYSTORE:-}" ]]; then
    echo 'Using local development key. Only APKs signed with the same key upgrade in place.'
    export MEOWGI_KEYSTORE="${XDG_CONFIG_HOME:-$HOME/.config}/meowgi-camera/dev.p12"
    export MEOWGI_PASSWORD=android
    if [[ ! -f "$MEOWGI_KEYSTORE" ]]; then
        mkdir -p "$(dirname "$MEOWGI_KEYSTORE")"
        ( umask 077; keytool -genkeypair -alias meowgi -keyalg RSA -keysize 3072 -validity 10000 \
           -keystore "$MEOWGI_KEYSTORE" -storepass:env MEOWGI_PASSWORD -dname "CN=Meowgi Development" )
    fi
fi
: "${MEOWGI_PASSWORD:?Set MEOWGI_PASSWORD for custom signing}"
"$BT/apksigner" sign --ks "$MEOWGI_KEYSTORE" --ks-key-alias meowgi --ks-pass env:MEOWGI_PASSWORD \
  --v4-signing-enabled false --out "$out" "$build/unsigned.apk"
"$BT/apksigner" verify --verbose --print-certs "$out"
"$BT/zipalign" -c 4 "$out"
