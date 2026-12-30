#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/../.."
export SOURCE_DATE_EPOCH=1767225600
[[ $(dpkg --print-architecture) == amd64 ]] || { echo "Requires amd64" >&2; exit 1; }
src=linux/wingpanel
work=build/wingpanel
stage=$work/deb
lib=usr/lib/x86_64-linux-gnu
wp=${WINGPANEL_ROOT:-}
test -e "$wp/$lib/libwingpanel.so.8"
mkdir -p dist "$work"
rm -rf "$stage"
mkdir -p "$stage"/{DEBIAN,usr/share/icons/hicolor/scalable/status,usr/share/doc/meowgi-camera-wingpanel} "$stage/$lib/wingpanel"
valac --vapidir="$wp/usr/share/vala/vapi" --pkg wingpanel -C -d "$work" "$src/Indicator.vala" tests/wingpanel.vala
flags=$(pkg-config --cflags --libs gtk+-3.0 gee-0.8 gmodule-2.0)
compile() {
    # pkg-config reports a space-separated list of compiler options.
    # shellcheck disable=SC2086
    cc -O2 -fstack-protector-strong -D_FORTIFY_SOURCE=2 -Wl,-z,relro,-z,now,-z,defs \
        -I"$wp/usr/include/wingpanel" "$@" -L"$wp/$lib" -lwingpanel $flags
}
compile -shared -fPIC "$work/$src/Indicator.c" -o "$stage/$lib/wingpanel/libmeowgi-camera.so"
compile "$work/tests/wingpanel.c" -o "$work/check"
install -m644 "$src/control" "$stage/DEBIAN/"
install -m644 "$src/copyright" "$stage/usr/share/doc/meowgi-camera-wingpanel/"
install -m644 "$src/"*.svg "$stage/usr/share/icons/hicolor/scalable/status/"
find "$stage" -type d -exec chmod 755 {} +
find "$stage" -exec touch -h --date="@$SOURCE_DATE_EPOCH" {} +
dpkg-deb --build --root-owner-group -Zxz -z7 "$stage" dist/meowgi-camera-wingpanel_0.3.0-1_amd64.deb
