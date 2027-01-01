"""Android emulator hardware and launcher checks. Run only on a fresh test AVD."""

from collections import Counter
import os
import re
import subprocess
import tempfile
import time
import xml.etree.ElementTree as ET
from pathlib import Path
from meowgi.server import Receiver

PACKAGE = "dev.meowgi.camera"
LATEST = "dist/meowgi-camera-0.4.7.apk"


class FakeDesktop:
    def __init__(self):
        self.paste_requests = 0

    def focus(self):
        self.paste_requests += 1
        return None

    def deliver(self, paths, focus, started, shortcut, files):
        assert all(p.exists() for p in paths)
        return "Files copied" if files else "Image copied"


def adb(*args):
    return subprocess.check_output(["adb", *args], timeout=35).decode(errors="replace")


def action(which):
    print("Testing", which, flush=True)
    adb("shell", "am", "start", "-n", PACKAGE + "/." + which)
    time.sleep(0.65)


def wait(test, timeout=20):
    until = time.monotonic() + timeout
    while time.monotonic() < until:
        if test():
            return
        time.sleep(0.4)
    raise TimeoutError("Emulator condition not met")


def screen(name):
    with open("build/" + name + ".png", "wb") as f:
        subprocess.run(["adb", "exec-out", "screencap", "-p"], stdout=f, check=True)


def tap_center(node):
    a, b, c, d = map(int, re.findall(r"\d+", node.get("bounds")))
    adb("shell", "input", "tap", str((a + c) // 2), str((b + d) // 2))
    time.sleep(0.7)


def window_nodes():
    # The window can have no root during the switch from Settings to Home.
    # Always delete the old XML, retry a missing dump and never use stale nodes.
    for attempt in range(3):
        adb("shell", "rm", "-f", "/sdcard/screen.xml")
        try:
            adb("shell", "uiautomator", "dump", "/sdcard/screen.xml")
            root = ET.fromstring(adb("shell", "cat", "/sdcard/screen.xml"))
            return list(root.iter("node"))
        except (subprocess.CalledProcessError, ET.ParseError):
            if attempt == 2:
                raise
            time.sleep(.5)


def nodes():
    # Android may display its first-run tip on relaunch after the upgrade.
    for attempt in range(2):
        tree = window_nodes()
        tip = next((n for n in tree if n.get("text", "").casefold() == "got it"), None)
        if attempt or tip is None or not any(n.get("text") == "Viewing full screen" for n in tree):
            return tree
        tap_center(tip)


def tap(value):
    for node in nodes():
        if (value.casefold() == node.get("text", "").casefold()
                or node.get("content-desc") == value or node.get("class", "") == value):
            tap_center(node)
            return
    raise RuntimeError("Could not find " + value)


def overlays(controls, lens, hint):
    labels = [n.get("text", "") for n in nodes()]
    assert ("Video" in labels) == controls, labels
    assert any("EV " in s for s in labels) == lens, labels
    assert any("Tap to focus" in s or "Primary  ·" in s for s in labels) == hint, labels


def settings(*options, save=True):
    tap("Camera menu")
    tap("Viewfinder settings")
    screen("viewfinder-settings")
    for option in options:
        tap(option)
    tap("Save" if save else "Cancel")


def check_interrupted_hint(receiver):
    # Simulate losing the app during a real recording. Leave the incomplete
    # video in place through both saves so the queue warning stays active.
    before = dcim()
    action("Record")
    wait(lambda: any("REC " in n.get("text", "") for n in nodes()))
    time.sleep(2)
    adb("shell", "am", "force-stop", PACKAGE)
    action("MainActivity")
    wait(lambda: bool(receiver.online))
    wait(lambda: any(n.get("text", "") == "Paste" for n in nodes()))
    review = "!  Review"
    assert any(n.get("text") == review for n in nodes())
    overlays(True, False, False)
    tap(review)
    assert any(n.get("text") == "1 interrupted capture" for n in nodes())
    screen("review")
    tap("Discard interrupted…")
    screen("discard-confirm")
    tap("Cancel")
    assert any(n.get("text") == "1 interrupted capture" for n in nodes())
    tap("Close")
    settings("Show focus hint")
    overlays(True, False, True)
    settings("Show focus hint")
    overlays(True, False, False)
    assert any(n.get("text") == review for n in nodes())
    assert dcim() == before
    assert len(receiver.store.items()) == 2
    print("PASS: focus hint follows its switch after interrupted recording with Review visible",
          flush=True)
    tap(review)
    tap("Discard interrupted…")
    tap("Discard")
    wait(lambda: any(n.get("text") == "Outbox" for n in nodes()))
    adb("shell", "am", "force-stop", PACKAGE)
    action("MainActivity")
    wait(lambda: any(n.get("text") == "Paste" for n in nodes()))
    assert any(n.get("text") == "Outbox" for n in nodes())
    overlays(True, False, False)
    assert dcim() == before and len(receiver.store.items()) == 2
    print("PASS: Cancel kept the draft, Discard reset Review across restart and kept photos", flush=True)


def dcim():
    names = adb("shell", "ls -1 '/sdcard/DCIM/Meowgi Camera' 2>/dev/null || true")
    return [name for name in names.splitlines() if re.fullmatch(r"(IMG|VID)_[a-zA-Z0-9_]+\.(jpg|mp4)",name)]


def pair(pc, address):
    code = pc.open_pairing()
    tap("android.widget.EditText")
    adb("shell", "input", "text", address)
    if "mInputShown=true" in adb("shell", "dumpsys", "input_method"):
        adb("shell", "input", "keyevent", "KEYCODE_BACK")
    screen("address")
    tap("Check ID")
    time.sleep(2)
    # The test must verify the ID shown to a real user before sending the PIN.
    assert any(pc.pin[:20] in n.get("text", "").replace(" ", "").lower() for n in nodes())
    tap("android.widget.EditText")
    adb("shell", "input", "text", code)
    if "mInputShown=true" in adb("shell", "dumpsys", "input_method"):
        adb("shell", "input", "keyevent", "KEYCODE_BACK")
    tap("Pair")


def home_component():
    result = adb("shell", "cmd", "package", "resolve-activity", "--brief",
                 "-a", "android.intent.action.MAIN", "-c", "android.intent.category.HOME")
    return result.strip().splitlines()[-1]


def initial_launcher():
    # The Google APIs image briefly uses a one-shot setup activity as Home.
    # Let it complete before recording the launcher that we must restore.
    if adb("shell", "getprop", "ro.boot.qemu").strip() != "1" and (
            adb("shell", "getprop", "ro.kernel.qemu").strip() != "1"):
        raise RuntimeError("Launcher test requires a disposable Android emulator")
    adb("shell", "input", "keyevent", "KEYCODE_HOME")

    def ready():
        component = home_component()
        return ("/" in component and "setup" not in component.lower()
                and not component.startswith("android/"))

    wait(ready, 60)
    original = home_component()
    print("Original Home", original, flush=True)
    return original


def set_home(component):
    # On a fresh Android 14 image the role service can still be starting.
    # Wait for the actual resolved activity, even if the command times out.
    def selected():
        return home_component() == component

    for attempt in range(3):
        try:
            adb("shell", "cmd", "package", "set-home-activity", component)
        except subprocess.CalledProcessError as error:
            print("Home command:", error.output.decode(errors="replace").strip(), flush=True)
        try:
            wait(selected, 6)
            return
        except TimeoutError:
            if attempt == 2:
                raise AssertionError(f"Expected {component} as Home, got {home_component()}")


def check_home(original):
    assert not home_component().startswith(PACKAGE + "/")
    tap("Camera menu")
    assert not any(n.get("text", "").lower() == "apps" for n in nodes())
    adb("shell", "input", "keyevent", "KEYCODE_BACK")
    before = dcim()
    try:
        set_home(PACKAGE + "/.MainActivity")
        adb("shell", "am", "start", "-W", "-a", "android.settings.SETTINGS")
        adb("shell", "input", "keyevent", "KEYCODE_HOME")
        wait(lambda: any(n.get("content-desc") == "Camera menu" for n in nodes()))
        # Back dismisses a dialog, then stays on Home. A temporary change to
        # the controls resets onStart, so it also catches a silent relaunch.
        tap("Camera menu")
        adb("shell", "input", "keyevent", "KEYCODE_BACK")
        wait(lambda: any(n.get("content-desc") == "Camera menu" for n in nodes()))
        hold = ("shell", "input", "swipe", "320", "440", "320", "440", "950")
        adb(*hold)
        assert not any(n.get("content-desc") == "Camera menu" for n in nodes())
        for _ in range(2):
            adb("shell", "input", "keyevent", "KEYCODE_BACK")
            view = nodes()
            assert any(n.get("package") == PACKAGE for n in view)
            assert not any(n.get("content-desc") == "Camera menu" for n in view)
        adb(*hold)
        tap("Camera menu")
        tap("Apps")
        wait(lambda: any(n.get("text", "").startswith("com.") for n in nodes()))
        screen("home-apps")
        tap("Android settings")
        wait(lambda: any(n.get("package") == "com.android.settings" for n in nodes()))
        adb("shell", "input", "keyevent", "KEYCODE_HOME")
        wait(lambda: any(n.get("content-desc") == "Camera menu" for n in nodes()))
        assert dcim() == before
    finally:
        set_home(original)
    adb("shell", "input", "keyevent", "KEYCODE_HOME")
    wait(lambda: any(n.get("package") == original.split("/")[0] for n in nodes()))
    # Launchers enumerate MAIN/LAUNCHER icons and start the selected component
    # explicitly. A package-only am start can require CATEGORY_DEFAULT.
    icon_intent = ("-a", "android.intent.action.MAIN", "-c", "android.intent.category.LAUNCHER")
    icons = adb("shell", "cmd", "package", "query-activities", "--components",
                *icon_intent, "-p", PACKAGE)
    matches = [s.strip() for s in icons.splitlines() if s.strip().startswith(PACKAGE + "/")]
    assert len(matches) == 1 and matches[0].endswith(".MainActivity"), icons
    result = adb("shell", "am", "start", "-W", *icon_intent, "-f", "0x10200000", "-n", matches[0])
    print("Normal icon launch", result.strip(), flush=True)
    assert "Status: ok" in result, result
    wait(lambda: any(n.get("content-desc") == "Camera menu" for n in nodes()))
    assert home_component() == original
    adb("shell", "input", "keyevent", "KEYCODE_BACK")
    wait(lambda: not any(n.get("package") == PACKAGE for n in nodes()))
    adb("shell", "am", "start", "-W", *icon_intent, "-f", "0x10200000", "-n", matches[0])
    wait(lambda: any(n.get("content-desc") == "Camera menu" for n in nodes()))
    print("PASS: Back dismissed menu, preserved Home viewfinder and left normal app on API",
          adb("shell", "getprop", "ro.build.version.sdk").strip(), flush=True)


def test(root):
    global receiver
    receiver = Receiver(root / "state", FakeDesktop(), root / "media")
    receiver.start()
    receiver.standby()
    original_home = initial_launcher()
    if os.environ.get("MEOWGI_HOME_ONLY") == "1":
        adb("install", LATEST)
        adb("shell", "pm", "grant", PACKAGE, "android.permission.CAMERA")
        action("MainActivity")
        wait(lambda: any(n.get("content-desc") == "Camera menu" for n in nodes()))
        check_home(original_home)
        return
    legacy = Path("build/legacy/dist/meowgi-camera-0.4.1.apk")
    adb("install", str(legacy) if legacy.exists() else LATEST)
    adb("shell", "pm", "grant", PACKAGE, "android.permission.CAMERA")
    adb("shell", "settings", "put", "secure", "show_ime_with_hard_keyboard", "0")
    adb("shell", "wm", "size", "640x960")
    adb("shell", "wm", "density", "320")
    action("MainActivity")
    time.sleep(5)
    nodes()  # dismiss the Android full-screen tip if it has already appeared
    screen("preview")
    action("Session")
    action("CaptureSave")
    time.sleep(3)
    adb("shell", "am", "force-stop", PACKAGE)
    if legacy.exists():
        assert "Success" in adb("install", "-r", LATEST)
        print("Updated 0.4.1 with offline session item in place", flush=True)
    action("MainActivity")
    time.sleep(4)
    screen("portrait")
    assert any(n.get("text") == "Capture" for n in nodes())
    action("CenterButton")
    time.sleep(3)
    action("Session")
    screen("offline")
    wait(lambda: len(dcim()) == 2)
    check_home(original_home)
    tap("Pair Linux")
    pair(receiver, "10.0.2.2")
    wait(lambda: len(receiver.store.items()) >= 2, 35)
    group = receiver.store.groups()[0]
    assert group["n"] == 2
    assert sorted(p.name for p in Path(group["folder"]).glob("*.jpg")) == ["001.jpg", "002.jpg"]
    time.sleep(3)
    overlays(True, True, True)
    settings("Dark mode")
    time.sleep(3)
    screen("light")
    overlays(True, True, True)
    settings("Dark mode")
    time.sleep(3)
    print("PASS: Android dark and light appearance", flush=True)
    settings("Show focus hint")
    overlays(True, True, False)
    settings("Show zoom and EV", save=False)
    overlays(True, True, False)
    settings("Show zoom and EV")
    overlays(True, False, False)
    check_interrupted_hint(receiver)
    # A separate Linux identity via the emulator loopback, no app test hooks.
    mirror = Receiver(root / "mirror", FakeDesktop(), root / "copies")
    mport = mirror.start("127.0.0.1", 0)
    adb("reverse", "tcp:47437", f"tcp:{mport}")
    action("Connect")
    screen("computers")
    tap("＋  Add computer")
    pair(mirror, "127.0.0.1")
    wait(lambda: bool(mirror.online) and bool(receiver.online))
    assert receiver.desktop.paste_requests == 0
    assert any(n.get("text") == "Paste" for n in nodes())
    action("CenterButton")
    wait(lambda: len(receiver.store.items()) == 3)
    assert receiver.desktop.paste_requests == 1 and mirror.desktop.paste_requests == 0
    wait(lambda: len(mirror.store.items()) == 1)
    assert mirror.store.items()[0]["id"] == receiver.store.items()[0]["id"]
    screen("paired")
    action("Record")
    time.sleep(2)
    action("SwitchCamera")
    time.sleep(2)
    screen("recording")
    assert any("REC " in n.get("text", "") for n in nodes())
    action("CenterButton")
    wait(lambda: len(receiver.store.items()) == 4, 35)
    print("PASS: CenterButton captured in session, requested paste and stopped recording", flush=True)
    video = next((root / "media").glob("*.mp4"))
    subprocess.run(
        ["ffprobe", "-v", "error", "-show_entries", "stream=codec_name,width,height", str(video)],
        check=True,
    )
    wait(lambda: len(mirror.store.items()) == 2 and len(dcim()) == 4, 45)
    assert {r["sha"] for r in mirror.store.items()} == {r["sha"] for r in receiver.store.items() if not r["sid"]}
    adb("shell", "am", "force-stop", PACKAGE)
    adb("shell", "wm", "size", "720x720")
    action("MainActivity")
    wait(lambda: bool(mirror.online) and bool(receiver.online))
    time.sleep(4)
    screen("square")
    overlays(True, False, False)
    assert len(dcim()) == 4
    local = Counter(adb("shell", "sha256sum '/sdcard/DCIM/Meowgi Camera/"+f+"'").split()[0] for f in dcim())
    assert local == Counter(r["sha"] for r in receiver.store.items())
    for kind in ("images", "video"):
        found = adb("shell", "content", "query", "--uri", "content://media/external/"+kind+"/media",
                    "--projection", "_display_name:is_pending")
        relevant = [f for f in dcim() if f.endswith(".jpg" if kind=="images" else ".mp4")]
        assert all(any(f in line and "is_pending=0" in line for line in found.splitlines()) for f in relevant)
    print("PASS: MediaStore JPEG + MP4 originals match Linux after restart, two simultaneous receivers",flush=True)
    if os.getenv("MEOWGI_TEST_CAMERA"):
        assert "android.permission.RECORD_AUDIO: granted=true" not in adb("shell","dumpsys","package",PACKAGE)
        tap("Camera menu")
        tap("Webcam settings")
        screen("webcam-options")
        toggle = next(n for n in nodes() if n.get("text") == "Use phone microphone")
        assert toggle.get("checked") == "false"
        tap("Use phone microphone")
        tap("Save")
        time.sleep(1)
        buttons = [n.get("text") for n in nodes() if "permission_allow_foreground" in n.get("resource-id","")]
        if buttons:
            tap(buttons[0])
        else:
            tap("While using the app")
        assert "android.permission.RECORD_AUDIO: granted=true" in adb("shell","dumpsys","package",PACKAGE)
    settings("Show controls on launch")
    overlays(False, False, False)
    adb("shell", "am", "force-stop", PACKAGE)
    action("MainActivity")
    wait(lambda: bool(mirror.online) and bool(receiver.online))
    time.sleep(3)
    overlays(False, False, False)
    screen("square-clean")
    adb("shell","input","swipe","360","335","360","335","950")
    overlays(True, False, False)
    adb("shell","input","swipe","360","335","360","335","950")
    overlays(False, False, False)
    print("PASS: separate cards, cancel, clean startup, long press and recording badge", flush=True)
    if os.getenv("MEOWGI_TEST_CAMERA"):
        from browser import check_chrome
        from test_picture import check_pattern
        stream = receiver.stream
        events = []

        def monitor(sock, device, hello):
            print("Webcam starting, rotation", hello["rotation"], flush=True)
            try:
                stream(sock, device, hello)
            except Exception as error:
                print("Webcam connection ended with", type(error).__name__, flush=True)
                raise
            finally:
                print("Webcam closed", receiver.notice[:80], flush=True)

        receiver.stream = monitor
        output = receiver.camera.frame
        frame_count = 0
        latest_frame = None

        def observe(frame):
            nonlocal frame_count, latest_frame
            try:
                output(frame)
            except OSError as error:
                print("Loopback write failed", error, flush=True)
                raise
            if not events or events[-1] is not receiver.voice:
                events.append(receiver.voice)
                print("Decoded session", len(events), "starts at frame", frame_count, flush=True)
            latest_frame = frame
            frame_count += 1

        receiver.camera.frame = observe
        action("Webcam")
        wait(lambda: bool(receiver.live))
        time.sleep(3)
        screen("stream")
        wait(lambda: getattr(receiver.voice,"samples",0) > 4800)
        assert mirror.voice is None
        # The center shortcut must still end a call with every control hidden.
        action("CenterButton")
        wait(lambda: not receiver.live and receiver.voice is None)
        wait(lambda: not any("LIVE " in n.get("text", "") for n in nodes()))
        assert len(dcim()) == 4 and receiver.desktop.paste_requests == 1
        print("PASS: CenterButton ended webcam and mic with controls hidden", flush=True)
        action("Webcam")
        wait(lambda: bool(receiver.live) and getattr(receiver.voice, "samples", 0) > 4800)
        voice = receiver.voice
        mic = voice.socket
        assert mic is not None

        def badge(lens, sound, shot, connection):
            def found():
                return any(all(word in n.get("text", "") for word in ("LIVE ", lens, sound, "On air"))
                           for n in nodes())
            wait(found, 20)
            count = frame_count
            wait(lambda: frame_count >= count + 6, 10)
            frame = latest_frame
            subprocess.run([
                "ffmpeg", "-v", "error", "-y", "-f", "rawvideo", "-s", "1280x720",
                "-pix_fmt", "yuv420p", "-i", "pipe:0", "-frames:v", "1", "-threads:v", "1",
                "build/decoded-" + shot + ".png"
            ], input=frame, check=True, timeout=12)
            stripes, detail = check_pattern(frame)
            print(f"PASS: {shot} decoded pattern, {stripes} high-contrast rows, "
                  f"{detail} rows with detail", flush=True)
            assert receiver.voice is connection, "Unexpected video session"

        def switches():
            badge("Rear", "MIC ON", "initial", voice)
            previous = voice.samples
            action("SwitchCamera")
            badge("Front", "MIC ON", "front", voice)
            assert voice.socket is mic and voice.samples > previous
            screen("front-live")
            print("PASS: Key Mapper flip, same video connection and active mic", flush=True)
            # Mute on the new camera and return via the touch button.
            title = next(n.get("text", "") for n in nodes() if "LIVE " in n.get("text",""))
            tap(title)
            wait(lambda: not voice.active)
            adb("shell","input","swipe","360","335","360","335","950")
            screen("flip-button")
            tap("Flip")
            badge("Rear", "Mic off", "rear", voice)
            assert not voice.active and voice.socket is None
            screen("rear-live")
            print("PASS: touch flip with mic muted, decoded frames from both cameras", flush=True)

        with tempfile.TemporaryDirectory(ignore_cleanup_errors=True) as profile:
            check_chrome(Path(profile), switches)
        print("PASS: Chrome kept both tracks open through two live camera switches",flush=True)
        subprocess.run(
            [
                "ffmpeg",
                "-v",
                "error",
                "-f",
                "v4l2",
                "-i",
                os.environ["MEOWGI_TEST_CAMERA"],
                "-frames:v",
                "1",
                "-threads",
                "1",
                "build/webcam.png",
            ],
            check=True,
            timeout=14,
        )
        # Compatibility mode should replace the entire stream, keeping mute
        # until deliberately enabled. Exercise the setting on a square display.
        tap("Camera menu")
        tap("Webcam settings")
        scroll = next((n for n in nodes() if n.get("class") == "android.widget.ScrollView"
                       and n.get("scrollable") == "true"), None)
        if scroll is not None:
            x1, y1, x2, y2 = map(int, re.findall(r"\d+", scroll.get("bounds")))
            x = str((x1+x2)//2)
            adb("shell", "input", "swipe", x, str(y2-12), x, str(y1+12), "450")
            time.sleep(.7)
        screen("restart-option")
        option = "Restart webcam on flip"
        assert next(n for n in nodes() if n.get("text") == option).get("checked") == "false"
        tap(option)
        tap("Save")
        action("SwitchCamera")
        wait(lambda: receiver.voice is not None and receiver.voice is not voice, 24)
        fresh = receiver.voice
        badge("Front", "Mic off", "restart-front", fresh)
        assert fresh.socket is None and not fresh.active
        tap("Camera menu")
        tap("Webcam settings")
        tap("Use phone microphone")
        tap("Save")
        wait(lambda: fresh.active and fresh.samples > 4800)
        tap("Flip")
        wait(lambda: receiver.voice is not None and receiver.voice is not fresh, 24)
        resumed = receiver.voice
        badge("Rear", "MIC ON", "restart-rear", resumed)
        assert resumed.active and resumed.samples > 4800 and mirror.voice is None
        print("PASS: restart on flip with mute preserved and mic reconnect", flush=True)
        action("Webcam")
        wait(lambda: not receiver.live)
        print("PASS: Android MediaCodec -> TLS -> FFmpeg -> /dev/video42 -> frame readback")
    print("PASS: session, process death, pairing, reconnect, 3 photos and MP4", flush=True)


if __name__ == "__main__":
    with tempfile.TemporaryDirectory() as d:
        try:
            test(Path(d))
        except Exception:
            screen("failure")
            try:
                print(
                    "Screen labels:",
                    [
                        n.get("text")
                        for n in nodes()
                        if n.get("class") != "android.widget.EditText" and n.get("text")
                    ],
                )
            except Exception:
                pass
            print("Stored count:", len(receiver.store.items()), "Connected:", bool(receiver.online))
            print(
                adb(
                    "logcat",
                    "-d",
                    "-t",
                    "350",
                    "AndroidRuntime:E",
                    "Camera:W",
                    "Meowgi:W",
                    "MediaCodec:I",
                    "CameraDevice:W",
                    "CameraDevice-JV-0:W",
                    "MediaRecorder:E",
                    "*:S",
                )[-4000:]
            )
            raise
        finally:
            if "receiver" in globals():
                receiver.close_media()
