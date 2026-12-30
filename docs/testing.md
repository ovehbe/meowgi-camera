# Private preview verification

## Automated checks

- Both release packages were built locally twice with the same tools and signing key. The two APKs matched byte for byte, as did the Debian packages. Android Build Tools 35 verified APK Signature Schemes v2 and v3 and ZIP alignment. All 21 aliases in the packaged binary manifest matched the suggested mapping. The extracted Linux Python files matched the checkout.
- The Ubuntu 24.04 job installed the .deb with apt, launched the installed per-user background process under Xvfb, checked the socket permissions and CLI queries, then opened the running window with a second invocation.
- The receiver tests cover one-use pairing, failed credentials, device revocation, disconnect and resume, duplicate receipts, conflicting IDs, integrity failures, unsafe paths, stale clipboard requests, out-of-order session entries, index restart, video/photo concurrency, unavailable video nodes and encrypted H.264 decoding with rotation.
- The JVM simulation compiles the same `Spool.java` and `Wire.java` as the APK. It checks the pinned identity, restarts the phone outbox mid-session, delivers JPEG/MP4/JPEG, replays a receipt, reads back a multi-file URI list and requests a real GTK paste. The GTK recipient verifies 3264 × 2448 pixels. A second target takes focus in a negative test and the paste is suppressed.
- An independent local X11 test pasted an 875 × 502 test JPEG into GIMP 3.0.4. GIMP created an 875 × 502 single-layer image. It did not receive a text filename.

### 0.2.0

The [0.2.0 source run](https://github.com/ovehbe/meowgi-camera/actions/runs/52765710345) passed on Ubuntu 24.04. The release Debian package matched the CI package byte for byte. The private preview APK uses the same signing certificate as the previous release. CI used its own temporary signing key for both sides of the upgrade.

- The Android 12 emulator upgraded over 0.1.0 with an open session and one pending picture. A second offline picture joined it and both arrived in order on the first receiver. A second receiver then paired and received only the new JPEG and MP4. Both receivers reconnected after a force-stop and relaunch.
- All four files in DCIM/Meowgi Camera were published in MediaStore and their SHA-256 hashes matched the first receiver after restart. Screenshots showed the camera filling 720 × 720 and 640 × 960 displays. The square view also ran with its controls hidden.
- A separate test connected two simulated phones concurrently to one receiver and checked that sessions with the same timestamp remained separate. GTK paste, Wayland clipboard and live V4L2 frame readback also passed.

The receivers ran on one test host. Physical Q25 and F22 Pro cameras, Android 8–9 legacy storage and the user's elementary OS desktop remain unverified.

### 0.1.0

The [v0.1.0 source run](https://github.com/ovehbe/meowgi-camera/actions/runs/52753642296) passed on Ubuntu 24.04. The CI Debian package matched the release byte for byte. CI uses a temporary Android signing identity. The installable test APK uses the private preview identity.

- The 640 × 960 Android 12 emulator started a session, captured a JPEG, survived a force-stop and continued the same session with a second JPEG. After comparing the computer ID and pairing, Linux received 001.jpg and 002.jpg in the same folder. A third photo and a silent H.264 MP4 followed.
- The live camera test encoded with Android MediaCodec, streamed over TLS, decoded with FFmpeg and read a frame from a real V4L2 loopback device. The source camera was emulated. Browser and OBS selection remain physical acceptance tests.
- A separate headless Sway test read image and file clipboard data back through Wayland. The emulator uses a simulated clipboard recipient. Use the desktop tests for clipboard verification.

The tag job also exposed a race on a fresh hosted runner. Its device initially appeared but FFmpeg received a permission error when opening it. The current test setup waits for udev before granting and verifying access to the temporary device.

### Timing

A local warm-connection run with a synthetic 5,338,156-byte JPEG measured **468, 313, 344, 192 and 202 ms** for five copy requests and **563 ms** for a paste request. The interval starts at creation of a simulated capture, includes staging an already encoded JPEG, hashing, loopback TLS, storage, decoding, clipboard publication and return of the receipt. It excludes physical camera shutter lag, phone JPEG encoding, Wi-Fi and the destination's eventual processing. Results vary with CPU and storage contention.

## Physical acceptance checklist

1. Update in place on the Q25 and install on the F22 Pro. Check the square and portrait layouts, tap the zoom badge to compare framing and long-press to hide the controls. Grant camera permission and check the live preview, aspect ratio, rotation and legibility. Check rear and front camera focus on a printed label. Test continuous focus, manual refocus, EV, zoom, torch and document guides. Inspect a received JPEG's dimensions and EXIF.
2. Pair on your own LAN and connect the center button to `dev.meowgi.camera/.CapturePaste`. Verify the launcher you use and Key Mapper do not pause or restart preview. Assign the rest after confirming the first shortcut. Verify repeated presses will not accidentally toggle modes.
3. Focus a new draft with no recipient selected. Try Copy, Paste and Save. Switch windows during a shot. Verify that the old target gets no paste and the new target receives no synthetic keystroke. Check automatic paste in your installed chat application separately. Try manual Ctrl+V in your Wayland session.
4. Shut the PC down. Capture a session containing two photos, a ten-second video and a last photo. Finish it, restart the phone, unlock and reopen. Start Linux. Expect one directory with files numbered 001 through 004 and an empty outbox. The old session should leave the clipboard alone.
5. Disconnect Wi-Fi during a large MP4. Reconnect and take another single shot. Inspect the final video with `ffprobe`, confirm it plays, check that there is only one copy and verify the concurrent photo arrived promptly.
6. Enable the virtual device and start live mode with the phone horizontal. Check the ordinary browser camera chooser and OBS, latency, rotation, reconnect and stop. Repeat in portrait. Confirm there is no microphone feed.
7. Take ten warm Copy shots with the phone stationary. Record the displayed millisecond receipts, plus a few slow autofocus shots separately. The one-second goal should be evaluated on that hardware and LAN.
8. Test login auto-start and your panel indicator after reboot. Check that Quit stops the receiver. Revoke trust and verify the phone cannot transfer again until re-paired.
9. Pair both phones to the same desktop. Add a second PC on one phone, disconnect it and capture a photo and a video. Look for both originals in Gallery and on the first PC. Reconnect the second PC and check that each file arrives once and its clipboard stays untouched.
