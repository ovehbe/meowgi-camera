# Building Meowgi Camera

The Android app uses Java, platform Camera2, MediaRecorder, MediaCodec, Android network service discovery and JobScheduler. It has no third-party runtime libraries. The Linux package contains Python sources and depends on distribution libraries. H.264 encoding and decoding use the operating systems' installed components. The apps are MIT licensed. The optional Wingpanel module is GPL-3.0-or-later. The Android SDK, Python, GTK, FFmpeg and other system packages retain their respective licenses.

## Rebuild

Use Linux with a JDK 17 or 21, Python 3.11 or newer, Android SDK command-line tools, platform 35 and Build Tools 35.0.0. Install SDK packages with your own accepted Android SDK terms. The Java compiler runs via its JDK module. No Gradle daemon or network dependency resolution runs during the app build.

```sh
export ANDROID_HOME="$HOME/Android/Sdk"
"$ANDROID_HOME/cmdline-tools/latest/bin/sdkmanager" 'platforms;android-35' 'build-tools;35.0.0'
android/build.sh
linux/build.sh
cp keymapper/f22-pro/Meowgi-Camera-F22-Pro-Key-Mapper.zip dist/
(cd dist && sha256sum meowgi-camera-0.4.7.apk meowgi-camera_0.4.0-1_all.deb meowgi-camera-webcam_0.4.0-1_all.deb Meowgi-Camera-F22-Pro-Key-Mapper.zip > SHA256SUMS)
```

The Linux build produces a receiver and a separate webcam setup package. The Wingpanel module has its own build and follows its own version. It is unchanged since 0.3.0. The build scripts take optional `BT` and `ANDROID_JAR` overrides. Ubuntu needs `dpkg-dev`, `xz-utils` and a JDK for these commands. `android/generate.py` produces the manifest, action arrays and suggested mapping in `build/android`. Fixed ZIP timestamps and sorted classes stabilize Android inputs. The Debian build uses a fixed timestamp and root ownership metadata, with no superuser privileges needed to build. Exact package bytes depend on tool versions and the signing key.

## Native panel module for elementary OS 8

Build on amd64 with the GTK 3 Wingpanel 8 SDK. On elementary OS 8 install `libwingpanel-dev`, `libgee-0.8-dev`, `libgtk-3-dev`, `valac`, `build-essential` and `pkg-config`, then run `linux/wingpanel/build.sh`. This produces the optional companion package and a small loader for testing it. The generic receiver ships separately so other desktops have no Wingpanel dependency.

On Ubuntu 24.04 install the same build dependencies except `libwingpanel-dev`. The following commands reproduce the CI setup using the two pinned elementary OS 8.0.4 development and library packages. The helper verifies their SHA-256 hashes before unpacking them under `build`. It leaves your system package sources unchanged. Run from a clean checkout after building the receiver.

```sh
tests/panel-sdk.sh
export WINGPANEL_ROOT="$PWD/build/panel-sdk"
export LD_LIBRARY_PATH="$WINGPANEL_ROOT/usr/lib/x86_64-linux-gnu"
linux/wingpanel/build.sh
export XDG_DATA_DIRS="$PWD/build/wingpanel/deb/usr/share:$PWD/build/deb/usr/share:/usr/local/share:/usr/share"
PYTHONPATH=linux dbus-run-session -- xvfb-run -a /usr/bin/python3 tests/desktop.py
cp keymapper/f22-pro/Meowgi-Camera-F22-Pro-Key-Mapper.zip dist/
(cd dist && sha256sum meowgi-camera-0.4.7.apk meowgi-camera_0.4.0-1_all.deb meowgi-camera-webcam_0.4.0-1_all.deb meowgi-camera-wingpanel_0.3.0-1_amd64.deb Meowgi-Camera-F22-Pro-Key-Mapper.zip > SHA256SUMS)
```

## Android upgrades

The public APK keeps the dedicated RSA signing identity used since the first preview. Its certificate SHA-256 is

```text
1bf5aa5ba85e0876589e94938297a904aa2bb216a1b99bbef0a83c15c70ea5c6
```

Keep the private signing kit offline, outside the checkout. Neither the kit nor its password is in Git or the release. Preserve the package ID and certificate and increase `android:versionCode` for each upgrade. Update the affected build scripts, manifest, Debian control files, Python version and emulator test. The custom keystore must have alias `meowgi` and use the same password for the store and key.

```sh
export MEOWGI_KEYSTORE="$HOME/.local/private/meowgi/meowgi.p12"
export MEOWGI_PASSWORD="$(cat "$HOME/.local/private/meowgi/password.txt")"
android/build.sh
unset MEOWGI_PASSWORD
"$ANDROID_HOME/build-tools/35.0.0/apksigner" verify --verbose --print-certs dist/meowgi-camera-0.4.7.apk
```

Without these variables the script creates or reuses a developer key under `$XDG_CONFIG_HOME/meowgi-camera` or `~/.config/meowgi-camera` with a standard development password. CI uses an ephemeral development key. Those builds cannot update the published APK. If switching certificates without an Android signing lineage, export or deliver pending media before uninstalling. Distributors of independent builds should use their own securely managed keys.

## Verification

Use a clean machine or disposable VM for installation tests. Do not run the AVD script against a personal ADB session. It changes display settings, temporarily selects Meowgi as Home, restores the previous launcher and restarts the test app.

```sh
sudo apt install ./dist/meowgi-camera_0.4.0-1_all.deb xvfb python3-pil curl
dbus-run-session -- xvfb-run -a tests/installed.sh
dbus-run-session -- xvfb-run -a tests/run.sh
```

The second suite downloads one SHA-256-pinned JSON library for JVM tests. Android supplies its own JSON implementation at runtime. The GitHub Actions workflow also creates a disposable Android 12 x86_64 emulator with camera emulation. When DKMS is available it creates a temporary loopback camera on the hosted runner and tests reading a frame. Published packages contain no camera captures or test state.

For the upgrade test CI also builds the Android source at the 0.4.1 release with the same temporary CI key as the new build. It upgrades the app while a session is open and a photograph is queued. The release signing kit stays outside CI.

The Home check runs on Android 12 and 14 to cover both Back APIs. It checks menu dismissal, repeated Back with temporary hidden controls, and normal Back after restoring the previous launcher. Run `tests/emulator.sh 34` for the newer Home check alone. It opens Android settings from the app list and returns with the system Home key. It also launches the normal icon after restoring the original default. The emulator launches the Center button alias for an offline session capture, a paste request to the primary PC, stopping a recording and ending the webcam with hidden controls. The JVM test checks the shared shutter labels and actions across all 12 combinations of camera mode, session and connection.

The Android emulator drives both camera inputs. With Chrome using the Linux camera and microphone, the test switches via the Activity alias, mutes, then switches back via the on-screen button. It checks decoded frames, the stream identity, the mic connection before mute and the original Chrome tracks after the two flips. It then enables **Restart webcam on flip** and checks both directions with new session IDs, first muted and then with audio. The check saves the Linux receiver’s decoded starting frame and both views in each mode. `tests/test_picture.py` checks the color planes, row contrast and horizontal detail of the emulator pattern. It includes negative examples for banding, missing chroma and blank video. These checks only run against test frames. The local JVM tests cover rotation, crop and fitting mismatched sensor sizes.

The Ubuntu workflow installs the webcam package, checks the systemd service, and runs a disposable PipeWire session. The Chrome check exercises getUserMedia against the real loopback and a generated tone sent by the simulated phone. The test grants browser permission to its own temporary local page in an isolated profile. It does not use a fake browser camera. Keep these tests on disposable CI workers.

## API references

- [Android Back callbacks](https://developer.android.com/guide/navigation/custom-back/predictive-back-gesture)
- [Android Home and launcher intent categories](https://developer.android.com/reference/android/content/Intent#CATEGORY_HOME), [Home role](https://developer.android.com/reference/android/app/role/RoleManager#ROLE_HOME) and [scoped package visibility](https://developer.android.com/training/package-visibility/declaring)

- [Android AudioRecord](https://developer.android.com/reference/android/media/AudioRecord), [PipeWire Pulse pipe source](https://docs.pipewire.org/page_pulse_module_pipe_source.html), [V4L2 I/O](https://www.kernel.org/doc/html/latest/userspace-api/media/v4l/io.html) and [Chrome capture permissions](https://support.google.com/chrome/answer/2693767)

- [XDG Autostart overrides](https://specifications.freedesktop.org/autostart/latest/index.html), [Ubuntu's Ayatana bindings](https://packages.ubuntu.com/noble/gir1.2-ayatanaappindicator3-0.1) and the [Wingpanel 8 module loader](https://github.com/elementary/wingpanel/blob/8.0.4/lib/IndicatorManager.vala)
- [Android shared media storage](https://developer.android.com/training/data-storage/shared/media) and [camera preview framing](https://developer.android.com/media/camera/camera2/camera-preview)
- [Android Camera2 supported stream combinations](https://developer.android.com/reference/android/hardware/camera2/CameraDevice) and [JPEG orientation](https://developer.android.com/reference/android/hardware/camera2/CaptureResult#JPEG_ORIENTATION)
- [Android media format settings](https://developer.android.com/reference/android/media/MediaFormat), [persisted jobs](https://developer.android.com/reference/android/app/job/JobInfo.Builder#setPersisted(boolean)) and [network discovery](https://developer.android.com/reference/android/net/nsd/NsdManager)
- [Activity aliases](https://developer.android.com/guide/topics/manifest/activity-alias-element) and [Android app updates](https://developer.android.com/google/play/app-updates)
- [GTK clipboard](https://docs.gtk.org/gtk3/class.Clipboard.html), [v4l2loopback](https://github.com/v4l2loopback/v4l2loopback) and [Ubuntu Secure Boot](https://wiki.ubuntu.com/UEFI/SecureBoot)
