"""All GTK clipboard operations run on the GTK main thread."""

import os
import subprocess
import threading
import time

import gi

gi.require_version("Gtk", "3.0")
from gi.repository import Gtk, Gdk, GdkPixbuf, GLib


def xdo(*args):
    return subprocess.check_output(["xdotool", *args], timeout=0.6, stderr=subprocess.DEVNULL).strip()


class Clipboard:
    def __init__(self):
        self.wayland = bool(os.getenv("WAYLAND_DISPLAY") or os.getenv("XDG_SESSION_TYPE") == "wayland")
        self.clip = Gtk.Clipboard.get(Gdk.SELECTION_CLIPBOARD)
        self.generation = 0
        self.clip.connect("owner-change", self.changed)

    def changed(self, *_):
        self.generation += 1

    def focus(self):
        if self.wayland:
            return None
        try:
            win = xdo("getwindowfocus", "-f")
            if int(win) < 2:
                return None
            top = xdo("getwindowfocus")
            name = xdo("getwindowname", top)
            if not name or any(
                w in name.lower() for w in (b"lock screen", b"meowgi camera", b"password")
            ):
                return None
            return win, top, name
        except (OSError, subprocess.SubprocessError, ValueError):
            return None

    def deliver(self, paths, focus=None, started=None, shortcut="ctrl+v", files=False):
        if not paths or not all(p.is_file() for p in paths):
            raise ValueError("File missing")
        image = not files and len(paths) == 1 and paths[0].suffix == ".jpg"
        pix = None
        if image:
            pix = GdkPixbuf.Pixbuf.new_from_file(str(paths[0])).apply_embedded_orientation()
        done = threading.Event()
        result = ["Saved · clipboard unavailable"]

        def paste():
            try:
                pointer = Gdk.Display.get_default().get_default_seat().get_pointer()
                mask = Gdk.get_default_root_window().get_device_position(pointer)[-1]
                held = (
                    Gdk.ModifierType.SHIFT_MASK
                    | Gdk.ModifierType.CONTROL_MASK
                    | Gdk.ModifierType.MOD1_MASK
                    | Gdk.ModifierType.MOD4_MASK
                    | Gdk.ModifierType.BUTTON1_MASK
                )
                if (
                    not mask & held
                    and time.monotonic() - started < 4
                    and focus == self.focus()
                    and self.generation == mark[0]
                    and not self.wayland
                ):
                    xdo("key", "--delay", "9", shortcut)
                    result[0] = "Paste requested"
            except (OSError, subprocess.SubprocessError):
                pass
            finally:
                done.set()

        def ready():
            mark[0] = self.generation
            GLib.timeout_add(45, paste)

        def publish():
            try:
                if started and time.monotonic() - started > 4:
                    result[0] = "Stored"
                    return
                if image and not self.wayland:
                    self.clip.set_image(pix)
                else:
                    if image:
                        data = pix.save_to_bufferv("png", ["compression"], ["1"])[1]
                        mime = "image/png"
                    else:
                        data = "".join(p.as_uri() + "\r\n" for p in paths).encode()
                        mime = "text/uri-list"
                    cmd = (
                        ["wl-copy", "--type", mime]
                        if self.wayland
                        else ["xclip", "-selection", "clipboard", "-in", "-target", mime]
                    )
                    subprocess.run(
                        cmd,
                        input=data,
                        check=True,
                        timeout=3,
                        stdout=subprocess.DEVNULL,
                        stderr=subprocess.DEVNULL,
                    )
                result[0] = "Image copied" if image else f"{len(paths)} file(s) copied"
                if focus and started and not self.wayland:
                    GLib.timeout_add(20, ready)
                    return
            except Exception as e:
                result[0] = f"Saved · clipboard error: {e}"
            finally:
                if not (focus and started and not self.wayland and "copied" in result[0]):
                    done.set()

        mark = [0]
        if threading.current_thread() is threading.main_thread():
            publish()
        else:
            GLib.idle_add(publish)
            done.wait(5)
        return result[0]
