#!/bin/bash
# Optional CI-only setup. No persistence or changes to an existing desktop.
set -euo pipefail
test "$GITHUB_ACTIONS" = true
if sudo apt-get install -y --no-install-recommends v4l2loopback-dkms v4l-utils "linux-headers-$(uname -r)" &&
    sudo modprobe v4l2loopback video_nr=42 exclusive_caps=1 card_label="Meowgi Camera" &&
    sudo setfacl -m u:"$USER":rw /dev/video42; then
    echo "MEOWGI_TEST_CAMERA=/dev/video42" >> "$GITHUB_ENV"
else
    echo "::warning::Kernel loopback unavailable on this runner. Retaining the FFmpeg file sink test."
fi
