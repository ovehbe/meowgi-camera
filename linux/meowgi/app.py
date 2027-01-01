import datetime as dt
import fcntl
import os
from pathlib import Path
import re
import shutil
import signal
import socket
import subprocess
import sys
import threading
import time
import zipfile

from . import api, startup
from .desktop import Clipboard, Gtk, Gdk, GLib, GdkPixbuf
from .server import Receiver, PORT
from .tray import ICON, Tray

CSS = b"""
#status {background:#132c32; color:#fafaf6; border-radius:15px; padding:17px 20px;}
#status .sub {color:#b2d5ce;}
#status .connected {color:#7de2bd;}
#status button {color:#102f2c; background:#9ce7c5; border:0; box-shadow:none; text-shadow:none; padding:7px 16px;}
.head {font-weight:700; font-size:15pt;}
.sub {font-size:10pt;}
#code {font-size:27pt; font-weight:700; letter-spacing:4px;}
#stage {border-radius:12px;}
iconview {padding:3px; border-radius:9px;}
iconview:selected {border-radius:8px;}
"""


def appearance(dark):
    # This GTK setting belongs only to this process. Leave the desktop and panel alone.
    settings = Gtk.Settings.get_default()
    settings.set_property("gtk-application-prefer-dark-theme", dark)


def label(text, style="", center=False):
    l = Gtk.Label(label=text, xalign=0.5 if center else 0)
    if style:
        l.get_style_context().add_class(style)
    return l


def button(text, fn, icon=None):
    b = Gtk.Button.new_with_label(text)
    if icon:
        b.set_image(Gtk.Image.new_from_icon_name(icon, Gtk.IconSize.BUTTON))
        b.set_always_show_image(True)
    b.connect("clicked", lambda *_: fn())
    return b


def box(vertical=False, spacing=10):
    return Gtk.Box(
        orientation=Gtk.Orientation.VERTICAL if vertical else Gtk.Orientation.HORIZONTAL, spacing=spacing
    )


def addresses():
    try:
        ips = subprocess.check_output(["hostname", "-I"], timeout=2).decode().split()
        return "   /   ".join(i for i in ips if "." in i and not i.startswith("127.")) or "Check Wi-Fi"
    except Exception:
        return socket.gethostname() + ".local"


class Window:
    def __init__(self, receiver):
        self.r = receiver
        appearance(receiver.cfg.get("dark", True))
        style = Gtk.CssProvider()
        style.load_from_data(CSS)
        Gtk.StyleContext.add_provider_for_screen(
            Gdk.Screen.get_default(), style, Gtk.STYLE_PROVIDER_PRIORITY_APPLICATION
        )
        self.win = Gtk.Window(title="Meowgi Camera")
        self.win.set_icon_name(ICON)
        self.win.set_default_size(810, 588)
        self.win.connect("delete-event", self.hide)
        header = Gtk.HeaderBar(title="Meowgi Camera", show_close_button=True)
        header.pack_start(button("Folder", self.folder, "folder-open-symbolic"))
        settings = Gtk.Button.new_from_icon_name("emblem-system-symbolic", Gtk.IconSize.BUTTON)
        settings.set_tooltip_text("Preferences and trusted phones")
        settings.connect("clicked", lambda *_: self.preferences())
        header.pack_end(settings)
        self.win.set_titlebar(header)
        body = box(True, 15)
        body.set_border_width(18)
        self.win.add(body)
        status = box()
        status.set_name("status")
        info = box(True, 4)
        self.title = label("Waiting for your phone", "head")
        self.title.set_ellipsize(3)
        self.detail = label("Ready for a direct connection", "sub")
        info.add(self.title)
        info.add(self.detail)
        status.pack_start(info, True, True, 0)
        self.pair_button = button("Pair phone", self.pair)
        self.pair_button.set_valign(Gtk.Align.CENTER)
        status.pack_end(self.pair_button, False, False, 0)
        body.add(status)
        row = box()
        self.filter = Gtk.ComboBoxText()
        self.filter.set_size_request(190, -1)
        self.filter.append("all", "Recent captures")
        self.filter.set_active(0)
        self.filter.connect("changed", lambda *_: self.refresh())
        row.pack_start(self.filter, False, False, 0)
        row.pack_start(button("Select all", lambda: self.grid.select_all()), False, False, 0)
        self.preview_btn = Gtk.ToggleButton(label="Preview")
        self.preview_btn.set_active(receiver.cfg.get("preview", False))
        self.preview_btn.connect("toggled", self.preview_changed)
        row.pack_start(self.preview_btn, False, False, 0)
        self.count = label("", "dim-label")
        row.pack_end(self.count, False, False, 0)
        body.add(row)
        self.model = Gtk.ListStore(GdkPixbuf.Pixbuf, str, str, str)
        self.grid = Gtk.IconView.new_with_model(self.model)
        self.grid.set_pixbuf_column(0)
        self.grid.set_text_column(1)
        for cell in self.grid.get_cells():
            if isinstance(cell, Gtk.CellRendererText):
                cell.set_property("size-points", 10.0)
        self.grid.set_tooltip_column(3)
        self.grid.set_selection_mode(Gtk.SelectionMode.MULTIPLE)
        self.grid.set_item_width(100)
        self.grid.set_item_padding(6)
        self.grid.set_row_spacing(3)
        self.grid.set_spacing(5)
        self.grid.set_column_spacing(6)
        self.grid.connect("item-activated", lambda g, p: self.open(Path(self.model[p][2])))
        self.grid.enable_model_drag_source(
            Gdk.ModifierType.BUTTON1_MASK,
            [Gtk.TargetEntry.new("text/uri-list", 0, 1)],
            Gdk.DragAction.COPY,
        )
        self.grid.connect(
            "drag-data-get", lambda g, c, data, *_: data.set_uris([p.as_uri() for p in self.selected()])
        )
        sc = Gtk.ScrolledWindow()
        sc.set_policy(Gtk.PolicyType.NEVER, Gtk.PolicyType.AUTOMATIC)
        sc.add(self.grid)
        self.stack = Gtk.Stack()
        self.stack.set_name("stage")
        gallery = box(False, 14)
        gallery.pack_start(sc, True, True, 0)
        self.preview = box(True, 8)
        self.preview.set_size_request(255, -1)
        self.preview.set_no_show_all(True)
        self.preview_image = Gtk.Image()
        self.preview.pack_start(self.preview_image, True, True, 0)
        self.preview_name = label("", "sub", True)
        self.preview_name.set_max_width_chars(28)
        self.preview_name.set_ellipsize(2)
        self.preview.add(self.preview_name)
        self.preview.add(button("Open original", self.open_preview))
        self.preview_key = None
        gallery.pack_end(self.preview, False, False, 0)
        self.stack.add_named(gallery, "gallery")
        empty = box(True, 9)
        empty.set_valign(Gtk.Align.CENTER)
        empty.add(Gtk.Image.new_from_icon_name("camera-photo-symbolic", Gtk.IconSize.DIALOG))
        empty.add(label("Ready for your first shot", "head", True))
        empty.add(
            label(
                "Pair your phone, then press the shutter.\nYour photos and videos will appear here.",
                "dim-label",
                True,
            )
        )
        self.stack.add_named(empty, "empty")
        body.pack_start(self.stack, True, True, 0)
        footer = box()
        self.note = label("Ready", "dim-label")
        self.note.set_ellipsize(3)
        footer.pack_start(self.note, True, True, 0)
        self.actions = [
            button("Share", self.share, "send-to-symbolic"),
            button("Copy files", lambda: self.copy(True)),
            button("Copy", lambda: self.copy(False), "edit-copy-symbolic"),
        ]
        self.actions[-1].get_style_context().add_class("suggested-action")
        for b in self.actions:
            footer.add(b)
        self.grid.connect("selection-changed", self.selection)
        body.add(footer)
        self.last_change = -1
        self.changing = False
        self.notice = ""
        self.serial = 0
        self.tray = Tray(self)
        GLib.timeout_add(450, self.tick)
        self.tick()

    def hide(self, *_):
        if not self.r.cfg.get("keep_running", True):
            Gtk.main_quit()
            return True
        if not self.tray.available():
            # No status area on this desktop. Leave a way back via the dock.
            self.win.iconify()
            return True
        self.serial += 1
        self.last_change = -1
        self.win.hide()
        return True

    def present_dialog(self):
        for dialog in Gtk.Window.list_toplevels():
            if isinstance(dialog, Gtk.Dialog) and dialog.get_visible() and dialog.get_modal():
                dialog.present()
                return True
        return False

    def show(self):
        if self.present_dialog():
            return False
        self.win.show_all()
        self.win.deiconify()
        self.set_preview()
        self.tick()
        self.win.present()
        return False

    def tick(self):
        r = self.r
        connected = dict(r.online.copy().values())
        devices = r.cfg["devices"].copy()
        self.pair_button.set_label("Add phone" if devices else "Pair phone")
        title = (
            ("Webcam + mic · " if getattr(r.voice, "active", False) else "Webcam · ")
            + devices.get(r.live, {}).get("name", "Phone")
            + (f"   ·   {len(connected)} phones online" if len(connected) > 1 else "")
            if r.live
            else (
                ", ".join(r.cfg["devices"].get(d, {}).get("name", "Phone") for d in connected)
                + " connected"
            )
            if connected
            else "Waiting for your phone"
        )
        if len(connected) > 1 and not r.live:
            title = f"{len(connected)} phones connected"
        self.title.set_text(title[:66])
        peers = [
            f"{devices.get(device, {}).get('name', 'Phone')} · {device[:6]}   /   {count} queued"
            for device, count in connected.items()
        ]
        self.title.set_tooltip_text("\n".join(peers) or "No phones online")
        self.detail.set_tooltip_text("\n".join(peers) or None)
        self.title.get_style_context().add_class(
            "connected"
        ) if connected else self.title.get_style_context().remove_class("connected")
        progress = "   ·   ".join(
            f"{n}   {int(a * 100 / b)}%" for n, a, b in r.store.progress.copy().values()
        )
        self.detail.set_text(
            progress
            or (
                "    /    ".join(peers)
                if len(connected) > 1
                else f"{sum(connected.values())} queued   ·   Encrypted LAN"
                if connected
                else (
                    "Paired phones reconnect automatically"
                    if r.cfg["devices"]
                    else "Connect over your local network"
                )
            )
        )
        self.detail.set_ellipsize(3)
        self.tray.update(title)
        if self.notice != r.notice:
            self.notice = r.notice
            self.note.set_text(self.notice)
        if self.last_change != r.change and self.win.get_visible():
            self.last_change = r.change
            current = self.filter.get_active_id()
            self.changing = True
            self.filter.remove_all()
            self.filter.append("all", "Recent captures")
            for device, info in devices.items():
                self.filter.append(device, f"{info['name'][:18]} · {device[:6]}")
            for group in r.store.groups():
                self.filter.append(
                    group["device"] + group["sid"], Path(group["folder"]).name + f"   ({group['n']})"
                    + (" · " + group["device"][:6] if len(devices) > 1 else "")
                )
            if not self.filter.set_active_id(current or "all"):
                self.filter.set_active(0)
            self.changing = False
            self.refresh()
        return True

    def refresh(self):
        if self.changing:
            return
        active = self.filter.get_active_id() or "all"
        devices = self.r.cfg["devices"].copy()
        rows = (
            self.r.store.items()
            if active == "all"
            else self.r.store.items(device=active)
            if len(active) == 32
            else self.r.store.items(session=active[32:], device=active[:32])
        )
        selected = set(self.selected())
        self.serial += 1
        generation = self.serial
        self.model.clear()
        self.preview_key = None
        self.stack.set_visible_child_name("gallery" if rows else "empty")

        def load():
            for row in rows:
                if generation != self.serial:
                    return
                path = Path(row["path"])
                pix = None
                if row["ext"] == "jpg":
                    try:
                        pix = GdkPixbuf.Pixbuf.new_from_file_at_scale(
                            str(path), 144, 104, True
                        ).apply_embedded_orientation()
                    except GLib.Error:
                        pass
                GLib.idle_add(add, row, path, pix)

        def add(row, path, pix):
            if generation != self.serial:
                return
            when = dt.datetime.fromtimestamp(row["taken"] / 1000).strftime("%d %b   %H:%M:%S")
            title = (f"#{row['seq']:03}  " if row["sid"] else "") + (
                "MP4" if row["ext"] == "mp4" else "JPG"
            )
            if not pix:
                pix = self.win.render_icon(
                    Gtk.STOCK_MEDIA_PLAY if path.exists() else Gtk.STOCK_MISSING_IMAGE,
                    Gtk.IconSize.DIALOG,
                )
            dev = row["device"]
            name = devices.get(dev, {}).get("name", "Phone")
            if active == "all" and len(devices) > 1:
                title += " · " + name[:11]
            tip = f"{name} · {dev[:6]}\n{path}"
            it = self.model.append(
                [pix, title + "\n" + when, str(path), GLib.markup_escape_text(tip)]
            )
            if path in selected:
                self.grid.select_path(self.model.get_path(it))
            self.selection()

        self.selection()
        threading.Thread(target=load, daemon=True).start()

    def selected(self):
        return [
            Path(self.model[p][2])
            for p in sorted(self.grid.get_selected_items(), key=lambda x: x.get_indices()[0])
        ]

    def preview_changed(self, *_):
        self.r.cfg["preview"] = self.preview_btn.get_active()
        self.r.save()
        self.set_preview()

    def set_preview(self):
        self.preview_key = None
        if self.preview_btn.get_active():
            for child in self.preview.get_children():
                child.show_all()
            self.preview.show()
            self.update_preview()
        else:
            self.preview.hide()

    def open_preview(self):
        if self.preview_key:
            self.open(self.preview_key)

    def update_preview(self):
        if not self.preview_btn.get_active() or not len(self.model):
            return
        selected = self.selected()
        path = selected[0] if selected else Path(self.model[0][2])
        if self.preview_key == path:
            return
        self.preview_key = path
        self.preview_name.set_text(path.name)
        if path.suffix == ".mp4":
            self.preview_image.set_from_icon_name("media-playback-start-symbolic", Gtk.IconSize.DIALOG)
            return

        def display(pix):
            if self.preview_key == path:
                self.preview_image.set_from_pixbuf(pix)

        def read():
            try:
                pix = GdkPixbuf.Pixbuf.new_from_file_at_scale(
                    str(path), 248, 248, True
                ).apply_embedded_orientation()
            except GLib.Error:
                pix = None
            GLib.idle_add(display, pix)

        threading.Thread(target=read, daemon=True).start()

    def selection(self, *_):
        self.update_preview()
        count = len(self.grid.get_selected_items())
        for b in self.actions:
            b.set_sensitive(bool(count))
        self.count.set_text(f"{count} selected" if count else f"{len(self.model)} items")

    def open(self, path):
        try:
            if path == self.r.store.root:
                path.mkdir(parents=True, exist_ok=True)
            Gtk.show_uri_on_window(self.win, path.as_uri(), Gdk.CURRENT_TIME)
        except Exception as e:
            self.note.set_text(str(e))

    def folder(self):
        files = self.selected()
        active = self.filter.get_active_id()
        self.open(
            files[0].parent
            if files
            else Path(self.model[0][2]).parent
            if active and len(active) == 64 and len(self.model)
            else self.r.store.root
        )

    def latest(self):
        items = self.r.store.items(1)
        if items:
            self.run(lambda: self.r.desktop.deliver([Path(items[0]["path"])]))

    def run(self, fn):
        def job():
            try:
                msg = fn()
            except Exception as e:
                msg = str(e)
            GLib.idle_add(self.note.set_text, msg)

        threading.Thread(target=job, daemon=True).start()

    def copy(self, files):
        paths = self.selected()
        self.run(lambda: self.r.desktop.deliver(paths, files=files))

    def share(self):
        paths = self.selected()
        d = Gtk.Dialog(title="Share selection", transient_for=self.win, modal=True)
        d.add_buttons("Cancel", 0, "Create ZIP…", 1, "Draft email", 2)
        area = d.get_content_area()
        area.set_border_width(22)
        area.add(label(f"Share {len(paths)} original file(s)", "head"))
        area.add(label("You choose the destination. Email opens a draft."))
        d.show_all()
        choice = d.run()
        d.destroy()
        if choice == 2:
            subprocess.Popen(["xdg-email", *[arg for p in paths for arg in ("--attach", str(p))]])
        if choice == 1:
            dialog = Gtk.FileChooserDialog(
                title="Export originals", transient_for=self.win, action=Gtk.FileChooserAction.SAVE
            )
            dialog.add_buttons("Cancel", 0, "Export", 1)
            dialog.set_current_name("Meowgi-" + dt.datetime.now().strftime("%Y%m%d-%H%M%S") + ".zip")
            if dialog.run() == 1:
                target = Path(dialog.get_filename())

                def export():
                    with zipfile.ZipFile(target, "x") as z:
                        for n, path in enumerate(paths, 1):
                            z.write(path, f"{n:03d}-{path.name}")
                    return "Exported " + target.name

                self.run(export)
            dialog.destroy()

    def pair(self):
        r = self.r
        code = r.open_pairing()
        d = Gtk.Dialog(title="Pair a phone", transient_for=self.win, modal=True)
        d.add_button("Close", 0)
        area = d.get_content_area()
        area.set_border_width(24)
        area.set_spacing(9)
        area.add(label("Choose this computer on your phone", "head", True))
        area.add(label(f"{socket.gethostname()}   ·   {addresses()}", "", True))
        area.add(label("Compare the computer ID before entering the code.", "dim-label", True))
        area.add(label(" ".join(r.pin[i : i + 4].upper() for i in range(0, 20, 4)), "", True))
        l = label(code[:4] + " " + code[4:], "", True)
        l.set_name("code")
        area.add(l)
        left = label("", "dim-label", True)
        area.add(left)

        def tick():
            left.set_text(f"{max(0, int(r.until - time.monotonic()))} seconds remaining")
            if time.monotonic() >= r.until or not r.tries:
                d.response(0)
                return False
            return True

        d.show_all()
        timer = GLib.timeout_add(350, tick)
        d.run()
        if GLib.MainContext.default().find_source_by_id(timer):
            GLib.source_remove(timer)
        d.destroy()
        r.until = r.tries = 0
        r.pair_code = ""

    def show_preferences(self):
        if not self.present_dialog():
            self.show()
            self.preferences()

    def preferences(self):
        r, cfg = self.r, self.r.cfg
        d = Gtk.Dialog(title="Preferences", transient_for=self.win, modal=True)
        d.add_buttons("Quit receiver", 2, "Cancel", 0, "Save", 1)
        tabs = Gtk.Notebook()
        tabs.set_show_border(False)
        d.get_content_area().pack_start(tabs, True, True, 0)

        def page(title):
            scroll = Gtk.ScrolledWindow()
            scroll.set_policy(Gtk.PolicyType.NEVER, Gtk.PolicyType.AUTOMATIC)
            scroll.set_propagate_natural_height(True)
            scroll.set_max_content_height(440)
            content = box(True, 12)
            content.set_border_width(20)
            scroll.add(content)
            tabs.append_page(scroll, Gtk.Label(label=title))
            return content

        area = page("Desktop")
        area.add(label("Appearance and startup", "head"))
        theme = Gtk.CheckButton(label="Dark mode")
        theme.set_active(cfg.get("dark", True))
        area.add(theme)
        login = Gtk.CheckButton(label="Start Meowgi Camera at login")
        try:
            login.set_active(startup.enabled())
        except GLib.Error:
            login.set_sensitive(False)
            area.add(label("Could not read the desktop startup entry.", "dim-label"))
        area.add(login)
        keep = Gtk.CheckButton(label="Keep receiving when I close the window")
        keep.set_active(cfg.get("keep_running", True))
        area.add(keep)
        hint = label("", "dim-label")

        def explain(*_):
            hint.set_text(
                "Closing quits the receiver." if not keep.get_active()
                else "Closing sends Meowgi to the system tray." if self.tray.available()
                else "No tray detected. Closing minimizes to the dock."
            )

        keep.connect("toggled", explain)
        explain()
        area.add(hint)
        area.add(Gtk.Separator())
        area.add(label("Save new captures in"))
        folder = Gtk.FileChooserButton(title="Capture folder", action=Gtk.FileChooserAction.SELECT_FOLDER)
        folder.set_filename(cfg["root"])
        area.add(folder)
        paste = Gtk.CheckButton(label="Allow paste when the same X11 window stays focused")
        paste.set_active(cfg["paste"])
        paste.set_sensitive(not r.desktop.wayland)
        area.add(paste)
        if r.desktop.wayland:
            area.add(label("Wayland uses the clipboard. Press Ctrl+V in the target app.", "dim-label"))
        key = Gtk.ComboBoxText()
        key.append("ctrl+v", "Ctrl + V")
        key.append("ctrl+shift+v", "Ctrl + Shift + V")
        key.set_active_id(cfg["shortcut"])
        area.add(key)
        area = page("Webcam")
        area.add(label("Meowgi Camera", "head"))
        diagnosis = label(r.camera.detail(), "dim-label")
        diagnosis.set_line_wrap(True)
        diagnosis.set_max_width_chars(43)
        area.add(diagnosis)
        standby = Gtk.CheckButton(label="Keep Meowgi Camera visible between calls")
        standby.set_active(cfg.get("standby", True))
        area.add(standby)
        area.add(Gtk.Separator())
        area.add(label("Meowgi Microphone", "head"))
        audio_state = label(r.microphone.detail(), "dim-label")
        audio_state.set_line_wrap(True)
        audio_state.set_max_width_chars(43)
        area.add(audio_state)
        voice = Gtk.CheckButton(label="Allow microphone audio from a live phone")
        voice.set_active(cfg.get("allow_audio", True))
        area.add(voice)
        mic_standby = Gtk.CheckButton(label="Keep Meowgi Microphone visible between calls")
        mic_standby.set_active(r.microphone.standby())
        mic_standby.set_sensitive(voice.get_active())
        voice.connect("toggled", lambda v: mic_standby.set_sensitive(v.get_active()))
        area.add(mic_standby)
        hint_voice = label("Standby sends silence. For live audio, enable the\nphone mic in ••• → Webcam settings.", "dim-label")
        area.add(hint_voice)
        area.add(Gtk.Separator())
        auto = Gtk.CheckButton(label="Find the Meowgi camera automatically")
        auto.set_active(not cfg.get("manual_camera", cfg["camera"] != "/dev/video42"))
        area.add(auto)
        cam = Gtk.Entry(text=r.camera.path())
        cam.set_tooltip_text("Custom V4L2 loopback device")
        cam.set_sensitive(not auto.get_active())
        auto.connect("toggled", lambda _: cam.set_sensitive(not auto.get_active()))
        area.add(cam)
        setup = Gtk.LinkButton.new_with_label(
            "https://github.com/ovehbe/meowgi-camera#webcam",
            "Get the webcam add-on and setup instructions ↗")
        setup.set_halign(Gtk.Align.START)
        area.add(setup)
        if cfg["devices"]:
            area = page("Phones")
            area.add(label("Trusted phones", "head"))
        forget = {}
        for device, info in cfg["devices"].copy().items():
            forget[device] = Gtk.CheckButton(label="Forget " + info["name"] + " · " + device[:8])
            area.add(forget[device])
        d.show_all()
        error = label("", "error")
        error.set_line_wrap(True)
        error.set_max_width_chars(48)
        d.get_content_area().add(error)

        def refresh_media():
            diagnosis.set_text(r.camera.detail())
            audio_state.set_text(r.microphone.detail())
            return True

        monitor = GLib.timeout_add_seconds(1, refresh_media)
        d.connect("destroy", lambda *_: GLib.source_remove(monitor))
        while True:
            response = d.run()
            if response == 2:
                Gtk.main_quit()
            if response != 1:
                break
            try:
                if not auto.get_active() and not re.fullmatch("/dev/video[0-9]+", cam.get_text()):
                    raise ValueError("Use a device such as /dev/video42")
                if login.get_sensitive():
                    startup.set_enabled(login.get_active())
                cfg.update(
                    keep_running=keep.get_active(),
                    dark=theme.get_active(),
                    root=folder.get_filename() or cfg["root"],
                    paste=paste.get_active(),
                    shortcut=key.get_active_id(),
                    camera="/dev/video42" if auto.get_active() else cam.get_text(),
                    manual_camera=not auto.get_active(),
                    standby=standby.get_active(),
                    allow_audio=voice.get_active(),
                )
                # A photo user saving unrelated settings can install the
                # webcam add-on later and still get its standby default.
                if mic_standby.get_active() != r.microphone.standby():
                    cfg["mic_standby"] = mic_standby.get_active()
                for device, widget in forget.items():
                    if widget.get_active():
                        r.forget(device)
                r.save()
                appearance(cfg["dark"])
                current_voice = r.voice
                if current_voice and not voice.get_active():
                    current_voice.close()
                r.microphone.start()
                break
            except (OSError, ValueError, GLib.Error) as exc:
                error.set_text(str(exc))
                error.show()
        d.destroy()


def main():
    os.umask(0o077)
    state = api.directory()
    state.mkdir(mode=0o700, parents=True, exist_ok=True)
    lock = open(state / "receiver.lock", "a")
    try:
        fcntl.flock(lock, fcntl.LOCK_EX | fcntl.LOCK_NB)
    except BlockingIOError:
        if "--background" not in sys.argv:
            api.call({"op": "show"})
        return
    GLib.set_application_name("Meowgi Camera")
    Gtk.init([])
    r = Receiver(state, Clipboard())
    r.start()
    r.standby()
    window = Window(r)
    local = api.API(r, lambda: GLib.idle_add(window.show))
    local.start()
    advert = None

    def publish():
        nonlocal advert
        if shutil.which("avahi-publish-service") and (not advert or advert.poll() is not None):
            advert = subprocess.Popen(
                [
                    "avahi-publish-service",
                    "Meowgi " + socket.gethostname()[:40],
                    "_meowgi._tcp",
                    str(PORT),
                    "v=1",
                ],
                stderr=subprocess.DEVNULL,
            )
        return True

    publish()
    GLib.timeout_add_seconds(20, publish)
    if "--background" not in sys.argv:
        window.show()
    GLib.unix_signal_add(GLib.PRIORITY_DEFAULT, signal.SIGTERM, Gtk.main_quit)
    try:
        Gtk.main()
    finally:
        r.close_media()
        if advert:
            advert.terminate()
        api.address().unlink(missing_ok=True)


if __name__ == "__main__":
    main()
