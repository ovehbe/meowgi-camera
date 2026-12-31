#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
export PYTHONPATH="$PWD/linux"
mkdir -p build/jvm
if [ ! -f build/json.jar ]; then
    curl -fsSL --retry 3 https://repo.maven.apache.org/maven2/org/json/json/20240303/json-20240303.jar -o build/json.jar
fi
echo '3cf6cd6892e32e2b4c1c39e0f52f5248a2f5b37646fdfbb79a66b46b618414ed  build/json.jar' | sha256sum -c -
export CP="$PWD/build/json.jar:$PWD/build/jvm"
java -m jdk.compiler/com.sun.tools.javac.Main -cp "$CP" -d build/jvm \
    tests/SimPhone.java tests/LensTest.java tests/ShutterTest.java tests/VideoWaitTest.java tests/DiscardTest.java android/src/dev/meowgi/camera/{Wire,Spool,LensGeometry,ShutterAction}.java
java -cp "$CP" dev.meowgi.camera.LensTest
java -cp "$CP" dev.meowgi.camera.ShutterTest
java -cp "$CP" dev.meowgi.camera.VideoWaitTest
java -cp "$CP" dev.meowgi.camera.DiscardTest
/usr/bin/python3 -m unittest discover -v tests
/usr/bin/python3 tests/simulation.py
