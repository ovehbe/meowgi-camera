#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
export SOURCE_DATE_EPOCH=1767225600
stage=build/deb
rm -rf "$stage"
mkdir -p dist "$stage"/{DEBIAN,usr/bin,usr/lib/meowgi-camera/meowgi,usr/share/applications,usr/share/icons/hicolor/scalable/apps,etc/xdg/autostart,usr/share/doc/meowgi-camera}
install -m644 linux/meowgi/*.py "$stage/usr/lib/meowgi-camera/meowgi/"
install -m755 linux/packaging/{meowgi-camera,meowgictl} "$stage/usr/bin/"
install -m644 linux/packaging/dev.meowgi.Camera.desktop "$stage/usr/share/applications/"
install -m644 linux/packaging/dev.meowgi.Camera.svg "$stage/usr/share/icons/hicolor/scalable/apps/"
install -m644 linux/packaging/autostart.desktop "$stage/etc/xdg/autostart/dev.meowgi.Camera.desktop"
install -m644 LICENSE "$stage/usr/share/doc/meowgi-camera/copyright"
install -m644 linux/packaging/control "$stage/DEBIAN/"
echo /etc/xdg/autostart/dev.meowgi.Camera.desktop > "$stage/DEBIAN/conffiles"
find "$stage" -type d -exec chmod 755 {} +
find "$stage" -exec touch -h --date="@$SOURCE_DATE_EPOCH" {} +
dpkg-deb --build --root-owner-group -Zxz -z7 "$stage" dist/meowgi-camera_0.3.0-1_all.deb
dpkg-deb --info dist/meowgi-camera_0.3.0-1_all.deb
