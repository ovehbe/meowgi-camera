"""Run on a private session bus and Xvfb. No camera or user settings needed."""
import os
from pathlib import Path
import subprocess
import tempfile
import time

with tempfile.TemporaryDirectory() as home:
    config = Path(home) / "shared"
    os.environ.update(XDG_CONFIG_HOME=home + "/.config", XDG_CONFIG_DIRS=str(config),
                      GSETTINGS_BACKEND="memory", NO_AT_BRIDGE="1")
    from meowgi.app import Receiver, Clipboard, Gtk, GLib, Window
    from meowgi import startup
    from gi.repository import Gio

    system = config / startup.FILE
    system.parent.mkdir(parents=True)
    system.write_bytes(Path("linux/packaging/autostart.desktop").read_bytes())
    context = GLib.MainContext.default()

    def wait(condition, limit=8):
        end = time.monotonic() + limit
        while not condition():
            if time.monotonic() > end:
                raise TimeoutError("Desktop event timed out")
            context.iteration(False)
            time.sleep(.005)

    def children(widget):
        yield widget
        if isinstance(widget, Gtk.Container):
            for child in widget.get_children():
                yield from children(child)

    # A real D-Bus registration against a disposable StatusNotifierWatcher.
    bus = Gio.bus_get_sync(Gio.BusType.SESSION)
    seen = []
    interface = Gio.DBusNodeInfo.new_for_xml("""
        <node><interface name="org.kde.StatusNotifierWatcher">
          <method name="RegisterStatusNotifierItem"><arg type="s" direction="in"/></method>
        </interface></node>""").interfaces[0]

    def register(bus, sender, path, iface, method, params, invocation):
        seen.append(params.unpack()[0])
        invocation.return_value(None)

    bus.register_object("/StatusNotifierWatcher", interface, register, None, None)
    watcher = Gio.bus_own_name_on_connection(
        bus, "org.kde.StatusNotifierWatcher", Gio.BusNameOwnerFlags.NONE, None, None
    )
    receiver = Receiver(Path(home) / "state", Clipboard(), Path(home) / "gallery")
    window = Window(receiver)
    tray = window.tray
    theme = Gtk.IconTheme.get_default()
    for icon in ("dev.meowgi.Camera", "dev.meowgi.Camera-symbolic"):
        info = theme.lookup_icon(icon, 16, Gtk.IconLookupFlags.FORCE_SIZE)
        assert info and info.load_icon().get_width() == 16, icon
    window.show()
    wait(lambda: seen and tray.available())
    assert tray.indicator.get_icon() == "dev.meowgi.Camera"
    assert tray.status.get_label() == "Waiting for your phone"
    window.win.close()
    wait(lambda: not window.win.get_visible())
    items = {i.get_label(): i for i in tray.menu.get_children()}
    items["Open Meowgi Camera"].activate()
    wait(window.win.get_visible)

    def is_dark():
        return Gtk.Settings.get_default().get_property("gtk-application-prefer-dark-theme")

    assert is_dark()
    def login_toggle(response, expected, keep=True):
        old_theme = is_dark()
        old_mic = receiver.microphone.standby()
        checked = []
        def toggle():
            dialog = next(w for w in Gtk.Window.list_toplevels()
                          if isinstance(w, Gtk.Dialog) and w.get_title() == "Preferences")
            try:
                login = next(w for w in children(dialog) if isinstance(w, Gtk.CheckButton)
                             and w.get_label().startswith("Start Meowgi"))
                theme = next(w for w in children(dialog) if isinstance(w, Gtk.CheckButton)
                             and w.get_label() == "Dark mode")
                assert theme.get_active() == old_theme
                theme.set_active(not old_theme)
                checked.append(login.get_active())
                login.set_active(not login.get_active())
                close = next(w for w in children(dialog) if isinstance(w, Gtk.CheckButton)
                             and w.get_label().startswith("Keep receiving"))
                close.set_active(keep)
                buttons = {w.get_label(): w for w in children(dialog)
                           if isinstance(w, Gtk.CheckButton)}
                mic = buttons["Keep Meowgi Microphone visible between calls"]
                audio = buttons["Allow microphone audio from a live phone"]
                assert mic.get_active() == old_mic
                mic.set_active(not old_mic)
                audio.set_active(False)
                assert not mic.get_sensitive()
                audio.set_active(True)
                assert mic.get_sensitive()
                assert buttons["Keep Meowgi Camera visible between calls"].get_active()
            finally:
                dialog.response(response)
            return False

        GLib.timeout_add(150, toggle)
        items["Preferences…"].activate()
        assert checked == [expected]
        assert is_dark() == (not old_theme if response == 1 else old_theme)
        assert receiver.cfg.get("dark", True) == is_dark()
        assert receiver.microphone.standby() == (not old_mic if response == 1 else old_mic)
        assert startup.enabled() == (not expected if response == 1 else expected)

    login_toggle(0, True, keep=False)
    assert receiver.cfg.get("keep_running", True)
    login_toggle(1, True)
    login_toggle(1, False)
    assert receiver.cfg["keep_running"]
    print("PASS: AppIndicator registration, close, restore, Preferences, dark/light, cancel, login off and on", flush=True)

    window.win.close()
    wait(lambda: not window.win.get_visible())
    module = next(Path("build/wingpanel/deb").rglob("libmeowgi-camera.so"))
    with subprocess.Popen(["build/wingpanel/check", str(module)]) as panel:
        try:
            wait(lambda: tray.host and window.win.get_visible())
            assert tray.indicator.get_status() == tray.ai.IndicatorStatus.PASSIVE
            Gio.bus_unown_name(tray.owner)
            wait(lambda: panel.poll() is not None and not tray.host)
            assert panel.returncode == 0, panel.returncode
            assert tray.indicator.get_status() == tray.ai.IndicatorStatus.ACTIVE
        finally:
            if panel.poll() is None:
                panel.terminate()
    print("PASS: native Wingpanel session icon, restore, receiver exit and generic tray fallback")
    Gio.bus_unown_name(watcher)
    wait(lambda: not tray.available())
    # No window manager runs in bare Xvfb. Check the request to the dock.
    from unittest.mock import patch
    with patch.object(window.win, "iconify") as minimize:
        window.win.close()
        wait(lambda: minimize.called)
    login_toggle(1, True, keep=False)
    assert not Receiver(Path(home) / "state", receiver.desktop).cfg["keep_running"]
    with patch.object(Gtk, "main_quit") as quit_receiver:
        window.win.close()
        wait(lambda: quit_receiver.called)
    print("PASS: both icons resolve, dock fallback and optional quit on close")
    receiver.close_media()
    window.win.destroy()
