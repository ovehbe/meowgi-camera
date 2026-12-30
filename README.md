# Meowgi Camera

Use an Android phone as a pocket camera for a Linux desktop. Press a mapped key to send an original JPEG to the focused chat, gather photos and video into a folder, or turn the phone into a silent webcam.

**[Install the private preview](https://github.com/ovehbe/meowgi-camera/releases/tag/v0.3.0)** · [Key Mapper](#key-mapper) · [Webcam](#webcam) · [Automation](docs/protocol.md) · [Test report](docs/testing.md)

Android 8 or later, with full-screen previews for portrait phones like the Qin F22 Pro and square screens like the Zinwa Q25. The desktop package targets elementary OS 8 and Ubuntu 24.04. The two apps communicate directly over a trusted local network. No account, subscription, relay, root on the phone, or everyday ADB access is required.

## Updating from 0.1 or 0.2

Install the new APK over the existing one and open it. **Keep app data and leave the old app installed until Android updates it.** The package ID and signing certificate are unchanged. Existing pairing, active session and pending items migrate in place. The phone also publishes any pending originals to the gallery. Originals already delivered and removed by 0.1.0 remain on their original PC.

If you previously installed the Linux receiver, quit the running app from Preferences or the tray. Install the update for your desktop below, then reopen Meowgi. Its device trust list, index and files carry over. The LAN protocol and all 21 Key Mapper components are unchanged.

## First five minutes

1. Sign into the GitHub account with access to this repository. Download the APK and the receiver package. For the native top panel icon on elementary OS 8 (amd64), download the Wingpanel package too. Use the command for your desktop in the download folder.
2. Launch **Meowgi Camera** from Applications. Select **Pair phone**. Keep the ID and eight-digit code visible.
3. On Android, allow the downloaded APK to install from your chosen file manager or browser. Open it and allow Camera. On Android 8 or 9 also grant storage access for gallery copies. **Pair Linux** searches Wi-Fi. If necessary, type the computer's IPv4 address. Choose **Check ID**.
4. Compare **all five groups** of the computer ID on both screens. Only enter the one-use code if the IDs match. The code lasts two minutes, with five attempts. The phone remembers the address and certificate. A green **Online** badge means the control link is ready.
5. Put the cursor in an image-capable editor on the PC. Tap **Copy** on the phone, then paste manually as a first test. Try **Paste** on X11. You can keep the Linux window closed.

**elementary OS 8** on Intel or AMD PCs

```sh
sudo apt install ./meowgi-camera_0.3.0-1_all.deb ./meowgi-camera-wingpanel_0.3.0-1_amd64.deb
```

**Ubuntu 24.04** and other desktops with an AppIndicator host

```sh
sudo apt install ./meowgi-camera_0.3.0-1_all.deb
```

The release includes `SHA256SUMS`. To verify the files you downloaded, run `sha256sum --check --ignore-missing SHA256SUMS` in their folder. Check that all your downloads report OK.

Your pictures go to `~/Pictures/Meowgi Camera/`. The gear button sets the capture root, paste permission, paste chord and virtual camera device. New sessions use the new root. Existing sessions keep their original directory.

## On the phone

- Every completed photo and recorded MP4 goes into **DCIM/Meowgi Camera**. Your usual Gallery can see it, even without a PC. Save, copy, paste and session shots all keep an original. Live webcam frames are never recorded. Gallery apps with backup enabled may include this folder according to your phone settings.
- The default **Fill screen** preview uses the whole display behind the controls. Only the viewfinder is center-cropped. Tap the zoom and EV badge or choose **••• → Show full frame** to see every edge before photographing a document. Tap again to fill the screen. Your choice is remembered. **Long-press the picture** to hide the controls or bring them back. The mode badge stays available while recording or streaming.
- In **••• → Viewfinder settings**, switch off **Show controls on launch**, **Show zoom and EV** and **Show focus hint** for a clear picture when you open the camera. Each switch works independently. **Save** applies your changes now and on future launches. **Cancel** leaves your settings untouched.
- Hold the preview to bring the controls back temporarily. This works even with all three switches off. You can still change framing through **•••**. Tap to focus and the Key Mapper shortcuts always work. Short capture feedback, camera faults, the countdown and active REC or LIVE indicators can still appear.
- **Outbox** shows gallery work and delivery counts for each computer. Wait for gallery work to finish before clearing app data. Pending uploads use a private copy until every destination has confirmed storage, so an offline computer can temporarily double the space used. Editing or removing a gallery copy does not cancel its queued transfer. If saving fails, free some space or grant legacy storage permission, then tap **Retry**.

## Multiple computers and phones

1. On the next Linux PC choose **Pair phone**. On Android tap the connection badge or **••• → Computers**, then **Add computer**. Check its ID and enter its own code. Add each computer separately.
2. The first PC is **Primary**. It receives originals plus explicit clipboard and webcam actions. Additional PCs start as **Mirror** and receive new originals simultaneously, including video. Each retries independently. The dot on the badge shows primary connectivity and the count includes all connected PCs.
3. Tap a computer to make it primary, reconnect or stop mirroring new captures. Switching leaves the former primary as a mirror. Stopping mirroring leaves previously queued transfers intact. **Forget** cancels pending transfers to that PC after confirmation. Re-pair the same computer at its new address if its IP changes.
4. On any PC, use **Add phone** for another handset. Each phone has its own one-use pairing code and trust record. Leave both viewfinders open to see both online. Use the **Recent captures** dropdown to show just one phone or a session. Preferences can revoke phones individually. A single virtual camera node accepts one live stream at a time.

The first pairing receives photos and video taken before any PC was paired. Later PCs only receive new captures. Set destinations before starting a session if you want a complete batch everywhere. A PC missing part of a session refuses batch clipboard requests. Remote copy, paste and webcam never fall back to another PC while the primary is offline.

## Key Mapper

[Printable F22 Pro layout](https://github.com/ovehbe/meowgi-camera/releases/download/v0.1.0/Meowgi-Camera-F22-Pro.pdf)

Open the camera once, grant permission and keep the viewfinder visible. If Android shows the full-screen tip, dismiss it once. In [Key Mapper](https://keymapperorg.github.io/KeyMapper/) record a trigger, add an action that launches an **Activity**, choose Meowgi Camera and select the corresponding **Meowgi · …** entry. For a field expecting a class name, expand the leading dot with the package name. For example, `dev.meowgi.camera/.CapturePaste` means package `dev.meowgi.camera` and class `dev.meowgi.camera.CapturePaste`.

If an Activity picker omits aliases, use an explicit **start activity** intent with that component and action `dev.meowgi.camera.CapturePaste`, substituting the action name in the last segment. The camera also publishes four launcher shortcuts where supported. Use **••• → Pin an action to home screen** for any of the 21 actions. Shortcut support depends on the launcher.

Use the camera-in-foreground constraint in Key Mapper, suppress the original button event there if it also navigates the UI, and disable key repeat for toggles. Leave Back and Power alone. These are suggestions. The app receives no physical key events on your behalf.

| Suggested button | Action | Exact component |
|---|---|---|
| D-pad center | Capture & paste | `dev.meowgi.camera/.CapturePaste` |
| D-pad up | Zoom in | `dev.meowgi.camera/.ZoomIn` |
| D-pad down | Zoom out | `dev.meowgi.camera/.ZoomOut` |
| D-pad left | Exposure down | `dev.meowgi.camera/.Darker` |
| D-pad right | Exposure up | `dev.meowgi.camera/.Brighter` |
| 1 | Capture & copy | `dev.meowgi.camera/.CaptureCopy` |
| 2 | Refocus | `dev.meowgi.camera/.Focus` |
| 3 | Capture & save | `dev.meowgi.camera/.CaptureSave` |
| 4 | Toggle torch | `dev.meowgi.camera/.Torch` |
| 5 | Start / stop recording | `dev.meowgi.camera/.Record` |
| 6 | Start / stop webcam | `dev.meowgi.camera/.Webcam` |
| 7 | Document mode | `dev.meowgi.camera/.Document` |
| 8 | Start / end session | `dev.meowgi.camera/.Session` |
| 9 | Send session | `dev.meowgi.camera/.SendSession` |
| * | Switch camera | `dev.meowgi.camera/.SwitchCamera` |
| 0 | Copy session | `dev.meowgi.camera/.CopySession` |
| # | Paste session | `dev.meowgi.camera/.PasteSession` |
| Long 0 | Show transfers | `dev.meowgi.camera/.Queue` |
| Long 2 | Reset lens settings | `dev.meowgi.camera/.Reset` |
| Long 9 | Pair / connection | `dev.meowgi.camera/.Connect` |
| Long center | Two-second shutter | `dev.meowgi.camera/.Timer` |

All entries are exported Activity aliases of one no-display dispatcher. The labels and aliases come from [actions.tsv](android/actions.tsv), which is compiled into the manifest. The suggested button column is documentation only. Keep these actions enabled only on an unlocked, dedicated phone with trusted apps. Like other exported Android shortcuts, a different installed app could invoke one while the viewfinder is open. With the camera closed a shortcut opens the viewfinder first. Press again when ready. App pinning, launcher restrictions and Key Mapper's permission to start activities vary by ROM.

## Taking photos and video

- Tap the viewfinder to refocus at the center. Continuous autofocus runs where supported. **Light** toggles the torch. **− / +** change zoom in 0.5× steps. Exposure uses the camera's compensation steps. Use **•••** for all controls without mapping a key.
- For a board or label, start at 1×. Move back slightly if the print looks soft. Document mode adds framing guides and asks for high-quality sharpening where available. It keeps the original frame and requests JPEG quality 100. Ordinary photos request 98. The app chooses the largest advertised standard Camera2 JPEG size. The phone's camera software controls the actual encoding.
- The mint shutter requests paste when the primary is online. Hold it for save only. **Copy** requests a real clipboard image. JPEG bytes on disk stay unchanged, including EXIF. The clipboard image is decoded with orientation applied. On a metered or slow link, the original can arrive after the four-second clipboard window closes.
- **Video** starts and stops silent H.264 MP4 recording. **Webcam** switches to a separate live mode. Finish one mode before using another. Hold the phone in the desired orientation before starting either. Leaving the viewfinder stops the stream and attempts to finalize recording. The app never requests the microphone.
- A white blink marks capture. When connected, the time reported next to a copy or paste result runs from creating the shutter request to receiving the desktop receipt. It includes camera, storage, transfer and clipboard processing. A paste result means the shortcut was issued. Only the receiving app knows whether it accepted the attachment.

## Sessions and offline capture

Press **8**, take photos using any capture action, optionally press **5** to start and stop video, then **8** to end. While a session is active, all photo buttons send originals without changing the clipboard. The desktop groups by a persistent session ID and numbers by capture order, even when a video uploads last.

```text
~/Pictures/Meowgi Camera/2026-12-30_14-32-08/
    001.jpg
    002.mp4
    003.jpg
```

**9** wakes delivery. Transfers already happen automatically. **0** copies the files in the current or most recently finished session. **#** requests paste of those files. Wait for the queue to drain before either batch action. An incomplete batch never triggers a deferred paste. For older groups use the desktop session selector.

The phone retains a private outbox copy until the gallery has published the file and every assigned computer has confirmed its ID and SHA-256. The queue and current session survive ordinary process death. HTTP, a Proxmox service and a cloud account play no part in delivery. Keep the camera open for fastest reconnection. A persisted Android job retries while the UI is closed when scheduling, battery settings and network availability permit. Force-stop suspends Android jobs until the app is opened again. A powered-off or locked-after-reboot device may need unlocking.

**Outbox → Retry** reconnects immediately. **Export** copies recoverable pending bytes to a directory you select without removing them from the queue. An interruption during recording can leave an unfinished MP4 that will not play. Completed items have separate metadata and will retry automatically. Check free storage before long sessions. Uninstalling or clearing phone data removes the outbox and pairing records. Published gallery originals remain. A new mirror never inherits previously assigned items.

## On Linux

**Preferences → Desktop** has two independent switches. Both default to on.

- **Start Meowgi Camera at login** launches the receiver quietly when you sign in. Changing this affects your own next login. It leaves the current process running and preserves other accounts’ choices.
- **Keep receiving when I close the window** sends Meowgi to the tray when you press **×**. The menu shows connection status and offers **Open Meowgi Camera**, **Copy latest**, **Capture folder**, **Preferences** and **Quit receiver**. Switch it off if you want **×** to quit.

On elementary OS 8 the optional native Wingpanel package adds a camera icon while the receiver is running. It suppresses the generic indicator to avoid duplicates. Log out and back in once if the icon is missing after installation. When there is no panel host, **×** requests minimization to the dock. Opening Meowgi from Applications or running `meowgictl show` brings back the same receiver. **Quit receiver** always stops transfers until the next launch.

- **Recent captures** lists the newest 120 items. Choose any session for the whole group in order. **Preview** shows a larger selected photo, or the first item when none is selected. Double-click to open in your usual viewer. Use **Folder** to browse the originals.
- **Copy** puts one JPEG on the image clipboard. **Copy files** and multi-select use `text/uri-list`. For chat tools that ignore file lists, drag the selection into the composer or use **Share → Create ZIP**. **Draft email** opens the system mail composer. Nothing is automatically emailed.
- **X11** sends the selected paste chord only for a fresh explicit request when the input window, top-level window and title match the initial check and modifier keys are clear. A changed target falls back to copy. The check cannot distinguish all text fields or tab changes inside a window. Disable automatic paste for sensitive applications.
- **Wayland** deliberately leaves paste to you. The companion uses `wl-copy`. If the compositor refuses background clipboard ownership, open Meowgi and use Copy or drag the file. No emulated keyboard devices, accessibility service or elevated desktop process is involved.

## Webcam

This feature is optional. On a machine without an existing loopback setup, install matching headers and the loopback module once, then create a camera for the current boot. The desktop process itself stays unprivileged.

```sh
sudo apt install linux-headers-$(uname -r) v4l2loopback-dkms v4l-utils
sudo modprobe v4l2loopback video_nr=42 card_label="Meowgi Camera" exclusive_caps=1
v4l2-ctl --list-devices
```

If Secure Boot prompts you to enroll a Machine Owner Key during installation, finish that enrollment in the firmware screen at reboot, then retry the module command. Check `mokutil --sb-state` and `dkms status` if the kernel rejects it. Leave Secure Boot enabled. If another loopback module is already loaded, select an available loopback node in Preferences. Avoid unloading a device used by OBS. Check `ls -l /dev/video42` and your session's camera permissions. Never run the companion as root.

If FFmpeg reports a permission error, wait for the device using `udevadm settle` and run `v4l2-ctl --list-devices`. Confirm that `/dev/video42` is your Meowgi loopback before changing any permissions. To grant only your login access to this device until it is recreated, use `sudo setfacl -m u:"$USER":rw /dev/video42` (from the `acl` package). Stop and restart streaming.

For optional persistence on a system with no conflicting module configuration, use `v4l2loopback` as a line in `/etc/modules-load.d/meowgi.conf` and `options v4l2loopback video_nr=42 card_label="Meowgi Camera" exclusive_caps=1` in `/etc/modprobe.d/meowgi.conf`. Check for conflicts before creating either file.

Press **6** after pairing. Wait for **On air** before opening the browser, OBS or meeting app's camera list. With exclusive caps the device advertises capture once its producer is running. Select **Meowgi Camera**. Stop with **6** or the mint button. Orientation is sampled at stream start. Choose the 720p or smaller 480p profile from **•••** and restart streaming to apply. The phone requests AVC over a dedicated TLS connection at 30 fps, with a one-second keyframe interval and 3.5 or 1.8 Mbit/s target. Actual dimensions and rate depend on the hardware. A blocked encoder or unavailable camera node can prevent success even if the socket connects. Check the desktop status and `v4l2-ctl -d /dev/video42 --all`.

## Troubleshooting

| Symptom | Check |
|---|---|
| PC is missing | Use the IPv4 address shown in Pair phone. Avoid guest Wi-Fi isolation. Avahi discovery uses mDNS. Restrict inbound TCP 47437 to your trusted LAN or phone in your existing firewall. Do not forward the port to the Internet. |
| ID mismatch | Cancel. Check that it is the intended PC. After an address change, pair again and compare IDs. After an OS reinstall, verify the new ID on the computer before trusting it. Review the old queue before forgetting the old ID. |
| Upload stalls | Start the receiver, check free space and write permission, then use Outbox → Retry. Keep the camera foregrounded for the test. Avoid moving a session folder during transfer. |
| Paste did nothing | Check `echo "$XDG_SESSION_TYPE"`, the paste switch, target focus and the destination's image support. Try normal Ctrl+V or file drag. Never assume multiple attachments work through paste. |
| Webcam missing | Start the producer before the consumer. Check the chosen device, kernel module and permissions, then try the lower-resolution profile. |
| Camera unavailable | Allow Camera in Android Settings, close other camera apps and tap the viewfinder. Check the hardware test list in [testing](docs/testing.md). |

## Development and removal

See [build and signing](docs/build.md), [transport, local API and CLI](docs/protocol.md), [verification](docs/testing.md) and [MIT license](LICENSE). The separate [Wingpanel module](linux/wingpanel/copyright) is GPL-3.0-or-later.

To uninstall, choose **Quit receiver**. If installed, remove the panel add-on with `sudo apt purge meowgi-camera-wingpanel`. Then run `sudo apt purge meowgi-camera`. This removes the receiver and its system login entry. A per-user startup override in `~/.config/autostart/dev.meowgi.Camera.desktop` can remain if you disabled startup. Your photos, desktop index, private identity and trust settings under `${XDG_STATE_HOME:-~/.local/state}/meowgi-camera` remain yours. Remove any optional module configuration you added only if it is no longer needed. To revoke a phone, open Preferences, select its Forget checkbox, then Save.
