#!/bin/bash
# Run on an isolated Ubuntu CI desktop after installing the .deb.
set -euo pipefail
state="$(mktemp -d)"
export XDG_STATE_HOME="$state" XDG_RUNTIME_DIR="$state" HOME="$state"
meowgi-camera --background &
pid=$!
trap 'kill "$pid" 2>/dev/null || true; wait "$pid" || true; rm -rf "$state"' EXIT
for i in {1..40}; do
    test -S "$state/meowgi-camera.sock" && break
    sleep .2
done
test "$(stat -c %a "$state/meowgi-camera.sock")" = 600
meowgictl status
meowgictl media
meowgictl sessions
meowgictl recent
meowgi-camera
timeout 8 xdotool search --onlyvisible --sync --name '^Meowgi Camera$'
