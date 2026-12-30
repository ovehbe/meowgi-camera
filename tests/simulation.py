import os
import socket
import tempfile
import json
import threading
import time
from pathlib import Path
import subprocess
from PIL import Image
from meowgi.app import Window, Gtk, Gdk, GLib
from meowgi.desktop import Clipboard, gi, xdo
from meowgi.server import Receiver
from meowgi.api import API

gi.require_version("GdkX11", "3.0")
from gi.repository import GdkX11


def main():
    with tempfile.TemporaryDirectory() as d:
        root = Path(d)
        img = Image.effect_noise((3264, 2448), 28).convert("RGB")
        img.save(root / "sample.jpg", quality=94)
        subprocess.run(
            [
                "ffmpeg",
                "-v",
                "error",
                "-f",
                "lavfi",
                "-i",
                "testsrc2=s=640x360:r=30:d=1",
                "-c:v",
                "libx264",
                "-threads",
                "2",
                str(root / "test.mp4"),
            ],
            check=True,
        )
        print("Photo bytes", (root / "sample.jpg").stat().st_size, flush=True)
        receiver = Receiver(root / "receiver", Clipboard(), root / "Meowgi Camera")
        receiver.start("127.0.0.1")
        window = Window(receiver)
        window.show()
        pressed = []
        target = Gtk.Window(title="Attach a picture")
        target.set_default_size(260, 180)

        def key(_, e):
            if e.keyval == Gdk.KEY_v and e.state & Gdk.ModifierType.CONTROL_MASK:
                receiver.desktop.clip.request_image(
                    lambda c, pix, *unused: pressed.append((pix.get_width(), pix.get_height()))
                )
                return True

        target.connect("key-press-event", key)
        target.move(920, 50)
        target.show_all()
        # The AppIndicator can also own an invisible X window called Meowgi Camera.
        # Use the two exact GTK window IDs, obtained on the main thread.
        input_xid = str(GdkX11.X11Window.get_xid(target.get_window()))
        gallery_xid = str(GdkX11.X11Window.get_xid(window.win.get_window()))
        Gdk.Display.get_default().sync()
        errors = []

        def exercise():
            try:
                xdo("windowfocus", "--sync", input_xid)
                assert receiver.desktop.focus()
                p = subprocess.Popen(
                    ["java", "-cp", os.environ["CP"], "dev.meowgi.camera.SimPhone", d, receiver.pin],
                    stdin=subprocess.PIPE,
                    stdout=subprocess.PIPE,
                    text=True,
                )
                p.stdin.write(receiver.open_pairing() + "\n")
                p.stdin.close()
                assert p.stdout.readline().strip() == "Batch ready"
                refs = subprocess.check_output(
                    ["xclip", "-selection", "clipboard", "-o", "-target", "text/uri-list"], timeout=3
                )
                uris = refs.decode().splitlines()
                assert len(uris) == 3 and "%20" in uris[0] and uris[1].endswith("/002.mp4"), uris
                for line in p.stdout:
                    print(line.strip(), flush=True)
                assert p.wait(timeout=8) == 0
                for _ in range(40):
                    if pressed:
                        break
                    time.sleep(0.05)
                assert pressed == [(3264, 2448)], pressed
                assert len(receiver.store.items()) == 9
                group = receiver.store.groups()[0]
                assert group["n"] == 3
                assert (Path(group["folder"]) / "002.mp4").read_bytes() == (
                    root / "test.mp4"
                ).read_bytes()
                assert (Path(group["folder"]) / "003.jpg").read_bytes() == (
                    root / "sample.jpg"
                ).read_bytes()
                a, b = socket.socketpair()
                api = API(receiver, None)
                with b:
                    b.sendall(b'{"op":"recent","limit":2}\n')
                    api.client(a)
                    assert len(json.loads(b.recv(8192))["data"]) == 2
                previous = receiver.desktop.focus()
                assert previous is not None
                xdo("windowfocus", "--sync", gallery_xid)
                assert int(xdo("getwindowfocus", "-f")) == int(gallery_xid)
                assert receiver.desktop.focus() is None
                assert (
                    receiver.desktop.deliver([root / "sample.jpg"], previous, time.monotonic())
                    == "Image copied"
                )
                assert len(pressed) == 1
                time.sleep(1)
                print("PASS: GTK paste, focus guard, batch URIs, indexed files, same-UID API")
            except BaseException as e:
                errors.append(e)
            finally:
                GLib.idle_add(Gtk.main_quit)

        threading.Thread(target=exercise, daemon=True).start()
        GLib.timeout_add_seconds(55, lambda: (errors.append(TimeoutError()), Gtk.main_quit())[-1])
        Gtk.main()
        w = window.win.get_window()
        Gdk.pixbuf_get_from_window(w, 0, 0, w.get_width(), w.get_height()).savev(
            "build/gallery.png", "png", [], []
        )
        if errors:
            raise errors[0]


if __name__ == "__main__":
    main()
