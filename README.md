# Meowgi Camera

Use an Android phone as a pocket camera for a Linux desktop. Press a mapped key to send an original JPEG to the focused chat, gather photos and video into a folder, or turn the phone into a wireless webcam and microphone.

**[Latest release](https://github.com/ovehbe/meowgi-camera/releases/latest)** · [Downloads](#downloads) · [Home app](#optional-android-home-app) · [Key Mapper](#key-mapper) · [Webcam](#webcam) · [Automation](docs/protocol.md) · [Test report](docs/testing.md)

Android 8 or later, with full-screen previews for portrait phones like the Qin F22 Pro and square screens like the Zinwa Q25. The desktop package targets elementary OS 8 and Ubuntu 24.04. The two apps communicate directly over a trusted local network. No account, subscription, relay, root on the phone, or everyday ADB access is required.

## Downloads

| Download | When to install |
| --- | --- |
| [Android APK 0.4.7](https://github.com/ovehbe/meowgi-camera/releases/download/v0.4.8/meowgi-camera-0.4.7.apk) | On your phone |
| [Linux receiver 0.4.8](https://github.com/ovehbe/meowgi-camera/releases/download/v0.4.8/meowgi-camera_0.4.8-1_all.deb) | On each computer |
| [Webcam add-on 0.4.0](https://github.com/ovehbe/meowgi-camera/releases/download/v0.4.8/meowgi-camera-webcam_0.4.0-1_all.deb) | Optional [virtual camera setup](#webcam) |
| [Wingpanel add-on 0.3.0](https://github.com/ovehbe/meowgi-camera/releases/download/v0.4.8/meowgi-camera-wingpanel_0.3.0-1_amd64.deb) | Optional native panel icon on elementary OS 8 (amd64) |
| [F22 Pro Key Mapper ZIP](https://github.com/ovehbe/meowgi-camera/releases/download/v0.4.8/Meowgi-Camera-F22-Pro-Key-Mapper.zip) | Optional [one-group import](#key-mapper) for the physical keypad |

**Upgrading from 0.4.7?** Update just the Linux receiver. Quit Meowgi from its tray menu or **Preferences → Quit receiver**, install the package below in your download folder, then reopen Meowgi. Closing the window alone normally keeps the old process running. Keep the existing webcam add-on, phone app, panel and Key Mapper profile. Pairings and captures carry over.

```sh
sudo apt install ./meowgi-camera_0.4.8-1_all.deb
```

For older phone versions, install the 0.4.7 APK over your existing app. If you previously mapped Back to do nothing, disable that mapping so Back can close menus.

<details>
<summary>Updating from 0.1–0.3</summary>

For earlier previews, install the new APK over the existing one and open it. **Keep app data and leave the old app installed until Android updates it.** The package ID and signing certificate are unchanged. Existing pairing, active session and pending items migrate in place. The phone also publishes any pending originals to the gallery. Originals already delivered and removed by 0.1.0 remain on their original PC.

If your Linux receiver is older than 0.4.8, quit the running app from Preferences or the tray. Install the update for your desktop below, then reopen Meowgi. Its device trust list, index and files carry over. All 22 Key Mapper components remain available. Upgrade both apps for microphone support. The 0.3.0 Wingpanel add-on still works with the 0.4.8 receiver. The [webcam add-on](#webcam) is a separate download.

</details>

## First five minutes

1. Download the APK on your phone and the receiver on Linux. For the native panel icon on elementary OS 8 (amd64), download Wingpanel too. Run the command for your desktop below from your download folder.
2. Launch **Meowgi Camera** from Applications. Select **Pair phone**. Keep the ID and eight-digit code visible.
3. On Android, allow the downloaded APK to install from your chosen file manager or browser. Open it and allow Camera. On Android 8 or 9 also grant storage access for gallery copies. **Pair Linux** searches Wi-Fi. If necessary, type the computer's IPv4 address. Choose **Check ID**.
4. Compare **all five groups** of the computer ID on both screens. Only enter the one-use code if the IDs match. The code lasts two minutes, with five attempts. The phone remembers the address and certificate. A green **Online** badge means the control link is ready.
5. Put the cursor in an image-capable editor on the PC. Tap **Copy** on the phone, then paste manually as a first test. Try **Paste** on X11. You can keep the Linux window closed.

**elementary OS 8** on Intel or AMD PCs

```sh
sudo apt install ./meowgi-camera_0.4.8-1_all.deb ./meowgi-camera-wingpanel_0.3.0-1_amd64.deb
```

**Ubuntu 24.04** and other desktops with an AppIndicator host

```sh
sudo apt install ./meowgi-camera_0.4.8-1_all.deb
```

The release includes [SHA256SUMS](https://github.com/ovehbe/meowgi-camera/releases/download/v0.4.8/SHA256SUMS). To verify the files you downloaded, run `sha256sum --check --ignore-missing SHA256SUMS` in their folder. Check that all your downloads report OK.

Your pictures go to `~/Pictures/Meowgi Camera/`. The gear button sets the capture root, paste permission, paste chord and virtual camera device. New sessions use the new root. Existing sessions keep their original directory.

## On the phone

Dark mode is on by default. Under **••• → Viewfinder settings**, scroll to **Dark mode**, change the switch and tap **Save**. Finish a recording or live stream before changing the theme. The camera reopens with the new appearance. This setting affects only the controls and dialogs.

- Every completed photo and recorded MP4 goes into **DCIM/Meowgi Camera**. Your usual Gallery can see it, even without a PC. Save, copy, paste and session shots all keep an original. Live webcam frames are never recorded. Gallery apps with backup enabled may include this folder according to your phone settings.
- The default **Fill screen** preview uses the whole display behind the controls. Only the viewfinder is center-cropped. Tap the zoom and EV badge or choose **••• → Show full frame** to see every edge before photographing a document. Tap again to fill the screen. Your choice is remembered. **Long-press the picture** to hide the controls or bring them back. The mode badge stays available while recording or streaming.
- In **••• → Viewfinder settings**, switch off **Show controls on launch**, **Show zoom and EV** and **Show focus hint** for a clear picture when you open the camera. Each switch works independently. **Save** applies your changes now and on future launches. **Cancel** leaves your settings untouched.
- Hold the preview to bring the controls back temporarily. This works even with all three switches off. You can still change framing through **•••**. Tap to focus and the Key Mapper shortcuts always work. Short capture feedback, camera faults, the countdown and active REC or LIVE indicators can still appear.
- **Outbox** shows gallery work and delivery counts for each computer. Wait for gallery work to finish before clearing app data. Pending uploads use a private copy until every destination has confirmed storage, so an offline computer can temporarily double the space used. Editing or removing a gallery copy does not cancel its queued transfer. If saving fails, free some space or grant legacy storage permission, then tap **Retry**.

## Optional Android Home app

The normal camera icon still works. Meowgi never asks to become your launcher. On a dedicated phone, open **Android Settings → Apps → Default apps → Home app** and select **Meowgi Camera**. If your phone uses different names, search Settings for “Home app” or “Launcher”. Android may show its own chooser if no default is set.

- Press Home to return to the viewfinder. Returning Home does not take a photo, start a recording or switch on the webcam. The existing camera permission and screen lock still apply. As during ordinary use, the viewfinder keeps the screen awake. Use the power button to put the phone to sleep.
- **Back stays on the viewfinder** while Meowgi is your Home app. Back still closes the keyboard, menus and app list. With another launcher selected, Back works normally. No Key Mapper rule is needed.
- While Meowgi is the default, **••• → Apps** opens an alphabetical list of launchable apps in your profile, including Key Mapper if installed. Hold the preview to reveal hidden controls. The list stays on the phone. Leaving the camera for another app stops live streaming and finishes an active recording.
- To switch back, choose **••• → Apps → Android settings → Apps → Default apps → Home app** and select your old launcher. You can also open Android Settings from the notification shade. Your pairings and captures stay in place.

## Multiple computers and phones

1. On the next Linux PC choose **Pair phone**. On Android tap the connection badge or **••• → Computers**, then **Add computer**. Check its ID and enter its own code. Add each computer separately.
2. The first PC is **Primary**. It receives originals plus explicit clipboard and webcam actions. Additional PCs start as **Mirror** and receive new originals simultaneously, including video. Each retries independently. The dot on the badge shows primary connectivity and the count includes all connected PCs.
3. Tap a computer to make it primary, reconnect or stop mirroring new captures. Switching leaves the former primary as a mirror. Stopping mirroring leaves previously queued transfers intact. **Forget** cancels pending transfers to that PC after confirmation. Re-pair the same computer at its new address if its IP changes.
4. On any PC, use **Add phone** for another handset. Each phone has its own one-use pairing code and trust record. Leave both viewfinders open to see both online. Use the **Recent captures** dropdown to show just one phone or a session. Preferences can revoke phones individually. A single virtual camera node accepts one live stream at a time.

The first pairing receives photos and video taken before any PC was paired. Later PCs only receive new captures. Set destinations before starting a session if you want a complete batch everywhere. A PC missing part of a session refuses batch clipboard requests. Remote copy, paste and webcam never fall back to another PC while the primary is offline.

## Key Mapper

**F22 Pro quick setup** · [Download the ZIP](https://github.com/ovehbe/meowgi-camera/releases/download/v0.4.8/Meowgi-Camera-F22-Pro-Key-Mapper.zip) · [Key Mapper on GitHub](https://github.com/keymapperorg/KeyMapper) · [Profiles and contributions](keymapper/)

1. Open Meowgi Camera once. Install Key Mapper, enable its accessibility service and back up any existing mappings.
2. In Key Mapper choose **Import**, select the ZIP without extracting it, then choose **Append** if prompted. Import only once.
3. The 21 mappings share one **Meowgi Camera** group with **App is open → Meowgi Camera**. Disable overlapping older mappings. Try D-pad up and down to check zoom.

**D-pad center → Meowgi · Center button** (`dev.meowgi.camera/.CenterButton`) is the default in the ZIP and the recommended manual mapping. One press follows the on-screen middle button even with controls hidden. Hold center for the two-second timer.

| Camera state | One press |
|---|---|
| Connected to the primary PC | **Paste** takes a photo and requests paste on that PC. |
| Primary PC offline | **Save** saves a photo on the phone and queues delivery without a later paste. |
| Photo session | **Capture** adds a photo to the session and leaves the clipboard alone. |
| Recording a video | **Stop** finishes the MP4, including during a session. |
| Webcam active | **End live** stops the stream and any live microphone. |

### Manual setup and full keypad layout

Use this table for other phones or to customize the preset. **Capture & paste** is available as a separate unassigned action.

Open the camera once, grant permission and keep the viewfinder visible. If Android shows the full-screen tip, dismiss it once. In [Key Mapper](https://github.com/keymapperorg/KeyMapper) record a trigger, add an action that launches an **Activity**, choose Meowgi Camera and select the corresponding **Meowgi · …** entry. For a field expecting a class name, expand the leading dot with the package name. For example, `dev.meowgi.camera/.CenterButton` means package `dev.meowgi.camera` and class `dev.meowgi.camera.CenterButton`.

If an Activity picker omits aliases, use an explicit **start activity** intent with that component and action `dev.meowgi.camera.CenterButton`, substituting the action name in the last segment. The camera also publishes four launcher shortcuts where supported. Use **••• → Pin an action to home screen** for any of the 22 actions. Shortcut support depends on the launcher.

Use the camera-in-foreground constraint in Key Mapper, suppress the original button event there if it also navigates the UI, and disable repeat for center and toggles. Leave Back and Power unmapped. Meowgi never assigns keypad buttons itself.

| Suggested button | Action | Exact component |
|---|---|---|
| D-pad center | Center button | `dev.meowgi.camera/.CenterButton` |
| Unassigned | Capture & paste | `dev.meowgi.camera/.CapturePaste` |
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
- **Video** starts and stops silent H.264 MP4 recording. **Webcam** switches to a separate live mode. Finish one mode before using another. Hold the phone in the desired orientation before starting either. Leaving the viewfinder stops the stream and attempts to finalize recording. Optional microphone audio is for live calls only. MP4 files remain silent.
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

**! Review** stays on the transfer button while an interrupted capture is on the phone. Retry cannot finish a partial recording. You can keep taking pictures with the focus hint hidden.

- To save any recoverable bytes first, tap **! Review → Export**. Export leaves the originals in the queue.
- To clear the warning, tap **! Review → Discard interrupted…**. Check the count, then choose **Discard** to permanently remove those unfinished files. **Cancel** keeps them. The button returns to **Outbox** or the pending count once no interrupted items remain.
- Discard leaves completed captures, pending uploads, gallery files, pairings and the current session intact. If a file cannot be safely removed, it stays in Review. Avoid clearing app data.

**Outbox → Retry** reconnects immediately. **Export** copies recoverable pending bytes to a directory you select without removing them from the queue. An interruption during recording can leave an unfinished MP4 that will not play. Completed items have separate metadata and will retry automatically. Check free storage before long sessions. Uninstalling or clearing phone data removes the outbox and pairing records. Published gallery originals remain. A new mirror never inherits previously assigned items.

## On Linux

**Preferences → Desktop** has three independent switches. All default to on.

- **Dark mode** changes the appearance of the receiver and dialogs. Save to apply it. The setting is local to Meowgi and independent of your phone theme.
- **Start Meowgi Camera at login** launches the receiver quietly when you sign in. Changing this affects your own next login. It leaves the current process running and preserves other accounts’ choices.
- **Keep receiving when I close the window** sends Meowgi to the tray when you press **×**. The menu shows connection status and offers **Open Meowgi Camera**, **Copy latest**, **Capture folder**, **Preferences** and **Quit receiver**. Switch it off if you want **×** to quit.

On elementary OS 8 the optional native Wingpanel package adds a camera icon while the receiver is running. It suppresses the generic indicator to avoid duplicates. Log out and back in once if the icon is missing after installation. When there is no panel host, **×** requests minimization to the dock. Opening Meowgi from Applications or running `meowgictl show` brings back the same receiver. **Quit receiver** always stops transfers until the next launch.

- **Recent captures** lists the newest 120 items. Choose any session for the whole group in order. **Preview** shows a larger selected photo, or the first item when none is selected. Double-click to open in your usual viewer. Use **Folder** to browse the originals.
- **Copy** puts one JPEG on the image clipboard. **Copy files** and multi-select use `text/uri-list`. For chat tools that ignore file lists, drag the selection into the composer or use **Share → Create ZIP**. **Draft email** opens the system mail composer. Nothing is automatically emailed.
- **X11** sends the selected paste chord only for a fresh explicit request when the input window, top-level window and title match the initial check and modifier keys are clear. A changed target falls back to copy. The check cannot distinguish all text fields or tab changes inside a window. Disable automatic paste for sensitive applications.
- **Wayland** deliberately leaves paste to you. The companion uses `wl-copy`. If the compositor refuses background clipboard ownership, open Meowgi and use Copy or drag the file. No emulated keyboard devices, accessibility service or elevated desktop process is involved.

## Webcam

### Install on elementary OS 8 or Ubuntu 24.04

Download the **receiver** and **webcam** packages from [Downloads](#downloads). Quit the old receiver, open a terminal in the download folder and run this once.

```sh
sudo apt install "linux-headers-$(uname -r)" ./meowgi-camera_0.4.8-1_all.deb ./meowgi-camera-webcam_0.4.0-1_all.deb
```

The optional **Wingpanel** add-on supplies only the tray icon on elementary OS. You can keep the one you installed with 0.3. The webcam package brings in the distribution's v4l2loopback DKMS driver and v4l-utils. A one-shot system service registers **Meowgi Camera** at installation and at boot. It tries /dev/video42 first, then the next free number up to 63. The desktop receiver runs as your user. Install the receiver alone if you only want photos and recordings.

If Secure Boot requests key enrollment, finish Ubuntu's Machine Owner Key enrollment on reboot. Leave Secure Boot enabled. After any required reboot, start Meowgi Camera and open **Preferences → Webcam**. A working setup shows **Standby** and the device path, plus **Standby · silent** under the microphone.

### Choose both devices before your phone connects

Leave **Start Meowgi Camera at login** and **Keep receiving when I close the window** enabled. In **Preferences → Webcam**, the camera and microphone each have a **Keep … visible between calls** switch. Both default on with the webcam add-on. The camera supplies a standby picture and the microphone supplies local silence. You can select them in Chrome, OBS or a meeting app even with your phone switched off. You can also run `meowgictl media` to check the devices without showing your phone IDs or capture paths.

Keep the receiver running in the tray or dock. Choosing **Quit receiver** or signing out ends standby. Receiver-only installs for photography can leave the virtual microphone off.

### Use in a call

1. Pair the phone and make the intended computer primary. To include voice, open **••• → Webcam settings** on the phone, turn on **Use phone microphone**, tap **Save** and allow microphone access. This defaults off and is remembered separately for each primary computer. Your Android device may also have a system-wide microphone privacy switch.
2. Hold the phone in the orientation you want. Start **Webcam** using your mapped button (suggested **6**) or the camera actions menu. Keep the app visible. Look for **LIVE** and **MIC ON**. If you use PC speakers, try headphones to prevent echo.
3. Open or refresh your meeting app. Select **Meowgi Camera** for video and **Meowgi Microphone** separately for audio. Allow the website both permissions. Some camera apps offer video only. In Chrome check **Settings → Privacy and security → Site settings → Camera** and **Microphone**. A sandboxed app may require its own camera and microphone permissions.
4. To show an object and then return to your face, tap **Flip** at the lower left. It replaces **Video** during a call. If controls are hidden, hold the preview to reveal them or use your **Switch camera** mapping (`*` in the suggested layout, `dev.meowgi.camera/.SwitchCamera`). The **LIVE** badge shows **Rear** or **Front**. The picture may pause briefly. Your microphone stays on or muted as you left it.
5. Tap the **LIVE** badge to turn off the phone microphone. The virtual input goes silent. To re-enable it, tap the badge, enable the microphone and save. Mute persists for the next call. Stop streaming with your mapped button or **End live**. With standby enabled the same two inputs remain available after the phone disconnects. If you disable standby, check your meeting app’s chosen input when a call ends. Some apps switch to a physical mic when a virtual source disappears.

**When you flip.** Zoom returns to 1×, exposure compensation to zero and the torch switches off. Wait for the new picture before flipping again. If a lens fails to start, Meowgi tries to restore the previous one. You can use **End live** during the switch. For a local MP4, stop recording before changing lenses.

**If you see green lines after a flip**, open **••• → Webcam settings**, scroll down, turn on **Restart webcam on flip** and tap **Save**. Tap **Flip** to change cameras, then flip back if needed. This setting takes effect on the next flip and stays on until you disable it. It ends the stream and starts a fresh one on the selected camera, using the same primary computer. Expect a short pause or standby picture. The phone remembers your mute setting. The Linux receiver keeps the virtual microphone available with silence during this restart when microphone standby is enabled. Keep this switch off for continuous microphone audio.

**Privacy.** Selecting a standby device on Linux never starts a phone sensor. Only the phone can start a live stream. If you turn off **Allow microphone audio from a live phone**, Linux disconnects incoming audio and removes the virtual input. After re-enabling it, restart the stream. The live session sends audio and video only to the primary, with no media saved or queued.

**Quality.** The phone sends H.264 over a dedicated TLS connection. It requests 30 fps, one keyframe per second and a 3.5 Mbit/s or 1.8 Mbit/s target. Select 480p in **Webcam settings** for lower bandwidth. A separate encrypted connection carries mono PCM at 48 kHz. The Meowgi device keeps a stable 1280 × 720 frame for standby and video. Portrait and other aspect ratios fit without stretching. Lower capture resolutions stay lower-detail even when scaled to this output. Stop and restart after rotating the phone or changing resolution.

### Diagnose setup

```sh
meowgictl media
v4l2-ctl --list-devices
systemctl status meowgi-webcam.service --no-pager
dkms status
mokutil --sb-state
pactl info
pactl list short sources
```

- **Camera worked once, then disappeared.** Older receivers could incorrectly report “Another app is feeding this camera” on [v4l2loopback 0.12.7](https://bugs.debian.org/1040744). If `v4l2-ctl -d /dev/video42 -D` shows device caps `0x05200000` with neither video direction, quit the old receiver, install 0.4.8 and reopen it. It recovers the named Meowgi device without unloading a driver. Use the actual camera path if different. A separate message about a missing `/dev/video0` does not diagnose video42.
- **Already in capture mode.** Another producer may be active. Check `fuser -v /dev/video42` and close any other producer you recognize. Meowgi retries automatically and leaves occupied devices alone.
- **No device**. Check the kernel headers for the running kernel, DKMS build and any pending Secure Boot enrollment. After fixing the problem run `sudo systemctl restart meowgi-webcam.service`. If another camera already uses v4l2loopback, the service preserves it. A conflicting configuration may require a shared multi-device setup. Avoid unloading a module used by DroidCam, OBS or an active call.
- **Existing loopback**. If you already have a spare, writable V4L2 output device, you can skip the add-on. Under **Preferences → Webcam** turn off automatic discovery and enter that device path. Choose only a spare loopback you control. Custom devices with other names get video while live and keep their own format negotiation. The receiver supplies standby only to a verified Meowgi loopback.
- **Access denied**. Check the path from `meowgictl status` with `ls -l` and `getfacl` in the active desktop session. If it is your Meowgi device, a temporary per-user ACL can help. For example, for device 42 use `sudo setfacl -m u:"$USER":rw /dev/video42`. This permission lasts until the device is recreated. Never run the receiver as root.
- **Audio missing**. Check the phone permission, **MIC ON**, the primary computer, Linux's audio switch and the site's input selection. The session needs PipeWire with the PulseAudio compatibility service or a PulseAudio server with `module-pipe-source`. Check `pactl list short sources` for `meowgi_camera_mic`. A suspended input with no listeners is normal. If the audio service restarts, Meowgi tries to recreate the source. Reopen your meeting app’s audio picker if it does not rediscover the device.

## Troubleshooting

| Symptom | Check |
|---|---|
| PC is missing | Use the IPv4 address shown in Pair phone. Avoid guest Wi-Fi isolation. Avahi discovery uses mDNS. Restrict inbound TCP 47437 to your trusted LAN or phone in your existing firewall. Do not forward the port to the Internet. |
| ID mismatch | Cancel. Check that it is the intended PC. After an address change, pair again and compare IDs. After an OS reinstall, verify the new ID on the computer before trusting it. Review the old queue before forgetting the old ID. |
| Upload stalls | Start the receiver, check free space and write permission, then use Outbox → Retry. Keep the camera foregrounded for the test. Avoid moving a session folder during transfer. |
| Paste did nothing | Check `echo "$XDG_SESSION_TYPE"`, the paste switch, target focus and the destination's image support. Try normal Ctrl+V or file drag. Never assume multiple attachments work through paste. |
| Green lines only after switching camera | Use Android app 0.4.2 or later. If it happens again, enable **Restart webcam on flip** in [Webcam settings](#use-in-a-call). |
| Webcam missing | Check **Preferences → Webcam** and follow [Diagnose setup](#diagnose-setup). Refresh the app’s device picker after the camera appears. |
| Camera unavailable | Allow Camera in Android Settings, close other camera apps and tap the viewfinder. Check the hardware test list in [testing](docs/testing.md). |

## Development and removal

See [build and signing](docs/build.md), [transport, local API and CLI](docs/protocol.md), [verification](docs/testing.md) and [MIT license](LICENSE). The separate [Wingpanel module](linux/wingpanel/copyright) is GPL-3.0-or-later.

To uninstall, choose **Quit receiver**. If installed, remove the webcam add-on with `sudo apt purge meowgi-camera-webcam`. Its startup service goes away. The existing kernel device can remain until reboot. Other applications may use the driver, so the shared DKMS package is left installed. If installed, remove the panel add-on with `sudo apt purge meowgi-camera-wingpanel`. Then run `sudo apt purge meowgi-camera`. This removes the receiver and its system login entry. A per-user startup override in `~/.config/autostart/dev.meowgi.Camera.desktop` can remain if you disabled startup. Your photos, desktop index, private identity and trust settings under `${XDG_STATE_HOME:-~/.local/state}/meowgi-camera` remain yours. Remove any optional module configuration you added only if it is no longer needed. To revoke a phone, open Preferences, select its Forget checkbox, then Save.
