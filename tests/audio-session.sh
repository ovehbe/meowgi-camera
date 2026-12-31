#!/bin/bash
# Isolated sound graph for the CI runner. No physical mics or speakers are used.
set -euo pipefail
test "$GITHUB_ACTIONS" = true
export XDG_RUNTIME_DIR=$(mktemp -d)
export PULSE_SERVER=unix:$XDG_RUNTIME_DIR/pulse/native
mkdir -p build
pipewire >build/pipewire.log 2>&1 &
pw=$!
wireplumber >build/wireplumber.log 2>&1 &
wp=$!
pipewire-pulse >build/pulse.log 2>&1 &
pulse=$!
trap 'kill "$wp" "$pulse" "$pw" 2>/dev/null || :; wait || :; rm -rf "$XDG_RUNTIME_DIR"' EXIT
for i in {1..40}; do
    if pactl info >/dev/null 2>&1; then break; fi
    sleep .2
done
pactl info
sleep 1
"$@" || { tail -n 25 build/{pipewire,wireplumber,pulse}.log; exit 1; }
