#!/bin/bash
# Extract only the pinned Wingpanel 8 development files for the Ubuntu runner.
set -euo pipefail
sdk="$PWD/build/panel-sdk"
mkdir -p "$sdk"
cd "$sdk"
url=https://ppa.launchpadcontent.net/elementary-os/stable/ubuntu/pool/main/i/io.elementary.wingpanel
for name in libwingpanel-dev libwingpanel3; do
    curl --retry 3 -fsSL "$url/${name}_8.0.4+r765+pkg75~ubuntu8.1_amd64.deb" -o "$name.deb"
done
sha256sum -c <<'SUMS'
0f38c2001935ab88e74437e7910978054c1aa3ca568c9419f23e99dfbcf47e8f  libwingpanel-dev.deb
24127d093717f7e72916c4f16d09837d8349d733a07fa879ac2230e32f389265  libwingpanel3.deb
SUMS
dpkg-deb -x libwingpanel-dev.deb .
dpkg-deb -x libwingpanel3.deb .
