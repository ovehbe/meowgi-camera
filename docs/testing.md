# Meowgi Camera verification

## Automated checks

- The APK, Linux receiver, webcam add-on and unchanged Wingpanel package were built twice locally with the same tools. Each pair matched byte for byte. The published APK uses the same certificate as 0.3.0 and 0.4.0. Android Build Tools 35 verified APK Signature Schemes v2 and v3 and ZIP alignment. All 22 aliases in the packaged binary manifest matched the suggested mapping. The extracted Linux Python files matched the checkout.
- The Ubuntu 24.04 job installed the .deb with apt, launched the installed per-user background process under Xvfb, checked the socket permissions and CLI queries, then opened the running window with a second invocation.
- The receiver tests cover one-use pairing, failed credentials, device revocation, disconnect and resume, duplicate receipts, conflicting IDs, integrity failures, unsafe paths, stale clipboard requests, out-of-order session entries, index restart, video/photo concurrency, unavailable video nodes and encrypted H.264 decoding with rotation.
- The JVM simulation compiles the same `Spool.java` and `Wire.java` as the APK. It checks the pinned identity, restarts the phone outbox mid-session, delivers JPEG/MP4/JPEG, replays a receipt, reads back a multi-file URI list and requests a real GTK paste. The GTK recipient verifies 3264 × 2448 pixels. A second target takes focus in a negative test and the paste is suppressed.
- An earlier independent local X11 test pasted an 875 × 502 test JPEG into GIMP 3.0.4. GIMP created an 875 × 502 single-layer image. It did not receive a text filename.

### 0.4.8 · Linux receiver

The [Ubuntu 24.04 release run](https://github.com/ovehbe/meowgi-camera/actions/runs/53209428588) opened the real loopback twice. Chrome selected both devices without a phone, measured silence, received live video and audio, and kept both tracks through disconnect. The same microphone then supplied silence. Removing the isolated PipeWire module triggered automatic recovery with one input. Quitting the receiver removed that input. Android emulator checks covered switching cameras with the microphone active and muted.

The release runner used the newer loopback path. A simulated 0.12.7 driver exercised the exact missing capabilities (`0x05200000`), capture-only devices, foreign camera labels and repeated opens. When the Ubuntu job detects a 0.12.x driver, it also performs the old write sequence and logs the resulting device capabilities. To check an affected PC, quit the old receiver, upgrade and reopen it without rebooting. Run `meowgictl media` with the phone off and check for **Standby** and **Standby · silent**.

### 0.4.7

The emulator test cancels a discard, checks that the interrupted capture remains, confirms discard and restarts the camera. It verifies the transfer button resets while the phone gallery, paired receiver and focus hint preference stay intact. The JVM test also covers two interrupted clips, a newer interruption, an active recording, a partially delivered session, repeated confirmation and a damaged metadata file beside a completed original.

### 0.4.6

The Android 12 test pairs with a receiver, turns off both idle cards and force-stops the camera during a recording. After relaunch, it checks **! Review** and the interrupted item in the outbox, toggles the focus hint on and off while the item remains, and checks that the partial recording reached neither the gallery nor Linux. The square-screen restart check also verifies both card settings.

### 0.4.5

The F22 Pro test reads the shipped ZIP, checks the foreground constraint and compares all 21 enabled triggers and components against the keypad table. The launcher checks use Android 12 and 14. They press Back in a menu, hide the controls temporarily and press Back twice. A restart would cause the controls to reappear. The checks then restore the original launcher and use Back from an ordinary icon launch.

An emulator run caught a reconnect during a live lens switch. A JVM regression test now changes the switch state during the packet wait. It checks that a short heartbeat timeout preserves the connection and that a full timeout outside a switch still signals a stalled camera. The Chrome test continues to require the same video session and microphone socket through a normal flip.

For a physical test, import the ZIP once with **Append**. Check center and long center, open another app and verify normal key behavior. With Meowgi set as Home, try both a physical Back key and a gesture where available. Confirm Back closes the Apps list and leaves a live viewfinder running. These physical checks and the Key Mapper import UI are outside CI.

### 0.4.4

Home and normal icon intents target the same camera activity through separate filters. The manifest test checks both, the launcher-only package query and the absence of broad package access. The Android 12 emulator test temporarily chooses Meowgi as Home, opens the local app list and Android settings, returns to the viewfinder, and restores its original Home app. Run this test only on the disposable emulator.

### 0.4.3

The JVM test checked the shared shutter label and action in photo, recording and live modes with the primary PC online and offline, both inside and outside a session. The two signed APK builds matched byte for byte. The packaged manifest adds one exported alias, `dev.meowgi.camera/.CenterButton`, and retains all 21 previous aliases and permissions. The certificate matches 0.4.2. The physical D-pad and Key Mapper still need a phone test.

### 0.4.1

The [Ubuntu 24.04 and Android 12 run](https://github.com/ovehbe/meowgi-camera/actions/runs/52862132411) passed. The update changes only the Android package. The receiver and webcam installer matched the 0.4.0 packages byte for byte. This release also includes the original 0.3.0 Wingpanel binary.

- **In-place upgrade.** The emulator upgraded from 0.4.0 with an open session and a queued photo. The session arrived intact. An attempt to switch during MP4 recording left the recording active.
- **Camera switch.** With the viewfinder controls hidden, the test launched the same SwitchCamera Activity used by Key Mapper. The camera changed from rear to front, PCM samples kept arriving through the same microphone connection and the Linux receiver decoded new video frames. The test muted the microphone, revealed the controls and tapped Flip. Rear camera frames arrived on the same live connection with the microphone still off.
- **Chrome.** A page held Meowgi Camera and Meowgi Microphone open throughout both switches. Chrome retained the original live MediaStreamTrack objects and its 1280 × 720 video continued to advance. FFmpeg read a frame back from /dev/video42. The browser test used the system devices. The phone cameras were emulated.
- **Local checks.** The geometry test checked four right-angle rotations, aspect ratio and sample crop. In a separate stress test, an authenticated synthetic sender paused the picture twice for 4.9 seconds while sending H.264 filler. The Linux receiver decoded the changed picture after each gap without a new handshake. This test used an in-memory video sink.

Actual switch delay, front-camera orientation and physical key behavior on the F22 Pro and Q25 still need a hands-on check. Neither the Key Mapper app itself nor a third-party meeting service was used in CI.

### 0.4.0

The [Ubuntu 24.04 and Android 12 run](https://github.com/ovehbe/meowgi-camera/actions/runs/52858770297) passed. The two new Debian packages match the CI copies byte for byte. The separate Wingpanel package is the same binary as 0.3.0.

- **Installation.** Apt installed the receiver and optional webcam package. Its systemd service registered the Meowgi card at /dev/video42. A second setup call kept the same device. CI grants a device ACL to the headless runner because it has no signed-in desktop seat. The installer makes no ACL changes.
- **Chrome.** A test page opened the actual V4L2 camera and PipeWire-Pulse microphone by their displayed names with getUserMedia. Chrome reported 1280 × 720 video and nonzero audio. The browser ran headless with automatic consent in a disposable profile. The simulated sender used a test pattern and 500 Hz tone over the same authenticated TLS connections as the phone. The idle frame matched the locally generated card before and after the call. Muting kept the input present and stopping video removed it.
- **Android.** The emulator updated from 0.3.0 with a queued capture and switched themes. It opted into microphone permission, sent PCM to the primary while video was active and muted without ending video. The second receiver got no audio. This confirms the audio transport. The emulated microphone is not a physical sound source.
- **Regression checks.** Sixteen Python tests include rejected mismatched microphone sessions, revoked credentials and device conflicts. GTK tests exercised dark/light settings, Cancel, login and both trays. Original file hashes, two simultaneous receivers, X11 paste, Wayland clipboard and live frame readback were also checked.

The Q25 and F22 Pro, actual voice quality, echo, lip sync over Wi-Fi, the elementary OS Camera app, full Wingpanel login, Secure Boot enrollment and coexistence with a working DroidCam setup still need hands-on testing. The audio test used PipeWire's PulseAudio service. Standalone PulseAudio was not verified.

### 0.3.0

The [0.3.0 source run](https://github.com/ovehbe/meowgi-camera/actions/runs/52855655306) passed on Ubuntu 24.04 and an Android 12 emulator. The release receiver matches the CI package byte for byte. The native add-on was compiled and tested on both build hosts with the elementary OS 8.0.4 SDK. Its binary differs between toolchains. CI used a temporary signing key for both Android versions.

- The packaged receiver registered with a test status area on a private session bus. Closing and restoring the window, opening Preferences, cancelling edits and disabling and re-enabling startup passed. The tests also checked preserving external login settings, the minimize request without a tray and opting out of background reception.
- A loader using the actual Wingpanel 8 library ran the native module. It checked the session icon, connection label, five menu actions, opening the hidden receiver, hiding the icon on receiver exit and suppressing the generic indicator while the native one was active. The module declined to load on the login screen.
- The emulator upgraded over 0.2.0 with a queued session photo. It toggled the two cards separately, cancelled an edit and relaunched at 720 × 720 with all three settings off. Long-press restored and hid the controls. REC and LIVE stayed visible with the zoom card disabled.
- The emulator paired with two independent receivers on the same test host. Both got new photos and video. The mirror received no history. Gallery originals matched the primary receiver after restart. The X11 paste and focus guard, Wayland clipboard and V4L2 frame readback were tested separately.

The panel test used a loader and virtual display. A complete elementary OS login, the Q25 and F22 Pro cameras and physical Key Mapper buttons still need hands-on testing.

### 0.2.0

The [0.2.0 source run](https://github.com/ovehbe/meowgi-camera/actions/runs/52765710345) passed on Ubuntu 24.04. The release Debian package matched the CI package byte for byte. The published APK uses the same signing certificate as the previous release. CI used its own temporary signing key for both sides of the upgrade.

- The Android 12 emulator upgraded over 0.1.0 with an open session and one pending picture. A second offline picture joined it and both arrived in order on the first receiver. A second receiver then paired and received only the new JPEG and MP4. Both receivers reconnected after a force-stop and relaunch.
- All four files in DCIM/Meowgi Camera were published in MediaStore and their SHA-256 hashes matched the first receiver after restart. Screenshots showed the camera filling 720 × 720 and 640 × 960 displays. The square view also ran with its controls hidden.
- A separate test connected two simulated phones concurrently to one receiver and checked that sessions with the same timestamp remained separate. GTK paste, Wayland clipboard and live V4L2 frame readback also passed.

The receivers ran on one test host. Physical Q25 and F22 Pro cameras, Android 8–9 legacy storage and the user's elementary OS desktop remain unverified.

### 0.1.0

The [v0.1.0 source run](https://github.com/ovehbe/meowgi-camera/actions/runs/52753642296) passed on Ubuntu 24.04. The CI Debian package matched the release byte for byte. CI uses a temporary Android signing identity. The installable APK uses the release identity.

- The 640 × 960 Android 12 emulator started a session, captured a JPEG, survived a force-stop and continued the same session with a second JPEG. After comparing the computer ID and pairing, Linux received 001.jpg and 002.jpg in the same folder. A third photo and a silent H.264 MP4 followed.
- The live camera test encoded with Android MediaCodec, streamed over TLS, decoded with FFmpeg and read a frame from a real V4L2 loopback device. The source camera was emulated. Browser and OBS selection remain physical acceptance tests.
- A separate headless Sway test read image and file clipboard data back through Wayland. The emulator uses a simulated clipboard recipient. Use the desktop tests for clipboard verification.

The tag job also exposed a race on a fresh hosted runner. Its device initially appeared but FFmpeg received a permission error when opening it. The current test setup waits for udev before granting and verifying access to the temporary device.

### Timing

A local warm-connection run with a synthetic 5,338,156-byte JPEG measured **468, 313, 344, 192 and 202 ms** for five copy requests and **563 ms** for a paste request. The interval starts at creation of a simulated capture, includes staging an already encoded JPEG, hashing, loopback TLS, storage, decoding, clipboard publication and return of the receipt. It excludes physical camera shutter lag, phone JPEG encoding, Wi-Fi and the destination's eventual processing. Results vary with CPU and storage contention.

## Physical acceptance checklist

1. Update in place on the Q25 and install on the F22 Pro. Check the square and portrait layouts, tap the zoom badge to compare framing and long-press to hide the controls. Grant camera permission and check the live preview, aspect ratio, rotation and legibility. Check rear and front camera focus on a printed label. Test continuous focus, manual refocus, EV, zoom, torch and document guides. Inspect a received JPEG's dimensions and EXIF.
2. Pair on your own LAN and map D-pad center to `dev.meowgi.camera/.CenterButton` with repeat disabled. Verify one press matches the middle button with controls shown and hidden. Try Paste, Save offline, Capture in a session, Stop during a video and End live during a webcam call. Look for one action per press and no preview restart when taking a photo.
3. Focus a new draft with no recipient selected. Try Copy, Paste and Save. Switch windows during a shot. Verify that the old target gets no paste and the new target receives no synthetic keystroke. Check automatic paste in your installed chat application separately. Try manual Ctrl+V in your Wayland session.
4. Shut the PC down. Capture a session containing two photos, a ten-second video and a last photo. Finish it, restart the phone, unlock and reopen. Start Linux. Expect one directory with files numbered 001 through 004 and an empty outbox. The old session should leave the clipboard alone.
5. Disconnect Wi-Fi during a large MP4. Reconnect and take another single shot. Inspect the final video with `ffprobe`, confirm it plays, check that there is only one copy and verify the concurrent photo arrived promptly.
6. Enable the virtual device and start live mode with the phone horizontal. Check the ordinary browser camera chooser and OBS, latency, rotation, reconnect and stop. Repeat in portrait. With microphone disabled, check there is no phone audio. Enable it in Webcam settings, select Meowgi Microphone in a test call and check speech and lip sync. Use the Switch camera shortcut while speaking. Read a printed label to check orientation, mirroring and focus. Tap LIVE to mute, flip back with the on-screen button, confirm silence and stop video. Check the standby picture and make sure your meeting app has not switched to another mic.
7. Take ten warm Copy shots with the phone stationary. Record the displayed millisecond receipts, plus a few slow autofocus shots separately. The one-second goal should be evaluated on that hardware and LAN.
8. On elementary OS 8 install the receiver and the Wingpanel package. Log out and back in. Confirm there is one icon. Press ×, send a picture, then reopen the window from the panel. Disable startup and sign in again to check that the receiver stays off. Re-enable it if desired. Check that Quit stops the receiver. Revoke trust and verify the phone cannot transfer again until re-paired.
9. Pair both phones to the same desktop. Add a second PC on one phone, disconnect it and capture a photo and a video. Look for both originals in Gallery and on the first PC. Reconnect the second PC and check that each file arrives once and its clipboard stays untouched.
10. On Android, switch off all three Viewfinder settings, save and reopen. Check that the picture is clear at idle. Hold to restore the buttons, then check focus, capture, REC and LIVE. Turn on each card separately.
11. Switch between light and dark on each device. Check the result after a restart and verify the captured pixels and viewfinder exposure are unaffected.
12. Confirm that opening Meowgi normally shows no Home request. On a dedicated phone, choose it in Android's Home app settings. Test Home from another app, after unlocking and after a reboot. Check **••• → Apps** with the controls initially hidden, open Key Mapper and return with Home. Use **Android settings** to restore your original launcher and check the normal icon again.
