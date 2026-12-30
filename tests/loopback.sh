#!/bin/bash
# Optional CI-only setup. No persistence or changes to an existing desktop.
set -euo pipefail
test "$GITHUB_ACTIONS" = true
if sudo apt-get install -y --no-install-recommends v4l2loopback-dkms v4l-utils "linux-headers-$(uname -r)" &&
    sudo modprobe v4l2loopback video_nr=42 exclusive_caps=1 card_label="Meowgi Camera"; then
    # udev may still be applying the initial device ACL after modprobe returns.
    # Give only the runner account access, after those rules have finished.
    sudo udevadm settle --timeout=30
    test -c /dev/video42
    sudo setfacl -m u:"$USER":rw /dev/video42
    getfacl --absolute-names /dev/video42
    test -r /dev/video42 && test -w /dev/video42 || exit 1
    echo "MEOWGI_TEST_CAMERA=/dev/video42" >> "$GITHUB_ENV"
else
    echo "::warning::Kernel loopback unavailable on this runner. Retaining the FFmpeg file sink test."
fi
