#!/bin/bash
# CI installs the actual optional setup package on the disposable Ubuntu host.
set -euo pipefail
test "$GITHUB_ACTIONS" = true
sudo apt-get install -y --no-install-recommends "linux-headers-$(uname -r)" ./dist/meowgi-camera-webcam_*_all.deb
systemctl is-enabled meowgi-webcam.service
sudo systemctl status --no-pager meowgi-webcam.service || sudo journalctl -u meowgi-webcam.service --no-pager
# Running the installed setup again must preserve an existing Meowgi camera.
sudo /usr/lib/meowgi-camera/setup-camera
sudo udevadm settle --timeout=30
test -c /dev/video42
test "$(cat /sys/class/video4linux/video42/name)" = 'Meowgi Camera'
# Hosted runners do not have an active desktop seat to issue the normal uaccess ACL.
sudo setfacl -m u:"$USER":rw /dev/video42
test -r /dev/video42 && test -w /dev/video42
v4l2-ctl --device=/dev/video42 --info
echo "MEOWGI_TEST_CAMERA=/dev/video42" >> "$GITHUB_ENV"
