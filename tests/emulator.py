"""Android 12 emulator hardware smoke test. Run only on a fresh test AVD."""

import os
import re
import subprocess
import tempfile
import time
import xml.etree.ElementTree as ET
from pathlib import Path
from meowgi.server import Receiver

PACKAGE = "dev.meowgi.camera"


class FakeDesktop:
    def focus(self):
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


def nodes():
    adb("shell", "rm", "-f", "/sdcard/screen.xml")
    adb("shell", "uiautomator", "dump", "/sdcard/screen.xml")
    return list(ET.fromstring(adb("shell", "cat", "/sdcard/screen.xml")).iter("node"))


def tap(value):
    for node in nodes():
        if value.casefold() == node.get("text", "").casefold() or node.get("class", "") == value:
            a, b, c, d = map(int, re.findall(r"\d+", node.get("bounds")))
            adb("shell", "input", "tap", str((a + c) // 2), str((b + d) // 2))
            time.sleep(0.7)
            return
    raise RuntimeError("Could not find " + value)


def test(root):
    global receiver
    receiver = Receiver(root / "state", FakeDesktop(), root / "media")
    receiver.start()
    adb("install", "-g", str(next(Path("dist").glob("*.apk"))))
    adb("shell", "settings", "put", "secure", "show_ime_with_hard_keyboard", "0")
    adb("shell", "wm", "size", "640x960")
    adb("shell", "wm", "density", "320")
    action("MainActivity")
    time.sleep(5)
    if any(n.get("text", "").casefold() == "got it" for n in nodes()):
        tap("GOT IT")
    screen("preview")
    action("Session")
    action("CaptureSave")
    time.sleep(3)
    adb("shell", "am", "force-stop", PACKAGE)
    action("MainActivity")
    time.sleep(4)
    action("CaptureCopy")
    time.sleep(3)
    action("Session")
    screen("offline")
    code = receiver.open_pairing()
    tap("Pair Linux")
    tap("android.widget.EditText")
    adb("shell", "input", "text", "10.0.2.2")
    if "mInputShown=true" in adb("shell", "dumpsys", "input_method"):
        adb("shell", "input", "keyevent", "KEYCODE_BACK")
    screen("address")
    tap("Check ID")
    time.sleep(2)
    # The test must verify the ID shown to a real user before sending the PIN.
    assert any(receiver.pin[:20] in n.get("text", "").replace(" ", "").lower() for n in nodes())
    tap("android.widget.EditText")
    adb("shell", "input", "text", code)
    if "mInputShown=true" in adb("shell", "dumpsys", "input_method"):
        adb("shell", "input", "keyevent", "KEYCODE_BACK")
    tap("Pair")
    wait(lambda: len(receiver.store.items()) >= 2, 35)
    group = receiver.store.groups()[0]
    assert group["n"] == 2
    assert sorted(p.name for p in Path(group["folder"]).glob("*.jpg")) == ["001.jpg", "002.jpg"]
    action("CapturePaste")
    wait(lambda: len(receiver.store.items()) == 3)
    screen("paired")
    action("Record")
    time.sleep(5)
    screen("recording")
    action("Record")
    wait(lambda: len(receiver.store.items()) == 4, 35)
    video = next((root / "media").glob("*.mp4"))
    subprocess.run(
        ["ffprobe", "-v", "error", "-show_entries", "stream=codec_name,width,height", str(video)],
        check=True,
    )
    if os.getenv("MEOWGI_TEST_CAMERA"):
        action("Webcam")
        wait(lambda: bool(receiver.live))
        time.sleep(3)
        screen("stream")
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
                    "CameraDevice-JV-0:W",
                    "MediaRecorder:E",
                    "*:S",
                )[-4000:]
            )
            raise
