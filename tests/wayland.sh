#!/usr/bin/env bash
# A private headless wlroots compositor on the temporary Ubuntu runner.
set -euo pipefail
export XDG_RUNTIME_DIR="$(mktemp -d)"
export WLR_BACKENDS=headless WLR_LIBINPUT_NO_DEVICES=1 WLR_RENDERER=pixman
export XDG_SESSION_TYPE=wayland GDK_BACKEND=wayland
unset DISPLAY WAYLAND_DISPLAY
echo 'output * resolution 800x600' > "$XDG_RUNTIME_DIR/config"
sway -c "$XDG_RUNTIME_DIR/config" >build/compositor.log 2>&1 &
pid=$!
trap 'kill "$pid" 2>/dev/null || true; wait "$pid" || true; rm -rf "$XDG_RUNTIME_DIR"' EXIT
for i in {1..100}; do
    socket="$(find "$XDG_RUNTIME_DIR" -name 'wayland-*' -type s -print -quit)"
    if [ -n "$socket" ]; then break; fi
    sleep .1
done
if [ -z "$socket" ]; then
    tail -20 build/compositor.log
    exit 1
fi
export WAYLAND_DISPLAY="$(basename "$socket")"
PYTHONPATH=linux /usr/bin/python3 - <<'PY'
from pathlib import Path
import subprocess
import io
import time
import tempfile
from PIL import Image
from meowgi.desktop import Clipboard
with tempfile.TemporaryDirectory() as d:
    p=Path(d)/'wayland sample.jpg'
    Image.new('RGB',(753,591),(8,128,96)).save(p)
    clip=Clipboard()
    assert clip.wayland and clip.focus() is None
    result=clip.deliver([p],clip.focus(),time.monotonic())
    assert result=='Image copied',result
    raw=subprocess.check_output(['wl-paste','--no-newline','--type','image/png'],timeout=5)
    assert Image.open(io.BytesIO(raw)).size==(753,591)
    assert clip.deliver([p],files=True)=='1 file(s) copied'
    raw=subprocess.check_output(['wl-paste','--no-newline','--type','text/uri-list'],timeout=5)
    assert raw.decode().strip()==p.as_uri()
    print('PASS: Wayland PNG and URI list readback, no key injection')
PY
