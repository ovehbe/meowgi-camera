"""One set of desktop actions for AppIndicator and elementary OS Wingpanel."""

from .desktop import GLib, Gtk, gi
from gi.repository import Gio

ICON = "dev.meowgi.Camera"
BUS = ICON + ".Receiver"
PANEL = ICON + ".Wingpanel"
PATH = "/dev/meowgi/Camera/Receiver"


class Tray:
    def __init__(self, window):
        self.host = False
        self.indicator = None
        self.title = ""
        self.actions = Gio.SimpleActionGroup()
        self.state = Gio.SimpleAction.new_stateful("status", None, GLib.Variant("s", "Waiting"))
        self.state.set_enabled(False)
        self.actions.add_action(self.state)
        self.menu = Gtk.Menu()
        self.status = Gtk.MenuItem(label="Waiting")
        self.status.set_sensitive(False)
        self.menu.append(self.status)
        for name, label, callback in (
            ("open", "Open Meowgi Camera", window.show),
            ("copy", "Copy latest", window.latest),
            ("folder", "Capture folder", lambda: window.open(window.r.store.root)),
            ("preferences", "Preferences…", window.show_preferences),
            ("quit", "Quit receiver", Gtk.main_quit),
        ):
            action = Gio.SimpleAction.new(name, None)
            action.connect("activate", lambda *_, fn=callback: fn())
            self.actions.add_action(action)
            if name in ("open", "preferences"):
                self.menu.append(Gtk.SeparatorMenuItem())
            item = Gtk.MenuItem(label=label)
            item.connect("activate", lambda _, a=action: a.activate(None))
            self.menu.append(item)
        self.menu.show_all()
        try:
            gi.require_version("AyatanaAppIndicator3", "0.1")
            from gi.repository import AyatanaAppIndicator3 as AI

            self.ai = AI
            self.indicator = AI.Indicator.new(ICON, ICON, AI.IndicatorCategory.APPLICATION_STATUS)
            self.indicator.set_title("Meowgi Camera")
            self.indicator.set_menu(self.menu)
            self.indicator.set_status(AI.IndicatorStatus.ACTIVE)
        except (ImportError, ValueError, GLib.Error):
            pass  # Running directly from source without the packaged dependency.
        try:
            # Session bus only. The optional native panel asks for simple actions,
            # never media, pairing credentials, or access to the receiver socket.
            self.bus = Gio.bus_get_sync(Gio.BusType.SESSION, None)
            self.export = self.bus.export_action_group(PATH, self.actions)
            self.owner = Gio.bus_own_name_on_connection(
                self.bus, BUS, Gio.BusNameOwnerFlags.DO_NOT_QUEUE, None, None
            )
            self.watcher = Gio.bus_watch_name_on_connection(
                self.bus, PANEL, Gio.BusNameWatcherFlags.NONE,
                lambda *_: self.native(True), lambda *_: self.native(False),
            )
        except GLib.Error:
            pass

    def native(self, active):
        self.host = active
        if self.indicator:
            status = self.ai.IndicatorStatus
            self.indicator.set_status(status.PASSIVE if active else status.ACTIVE)

    def available(self):
        return self.host or bool(self.indicator and self.indicator.props.connected)

    def update(self, title):
        if self.title != title:
            self.title = title
            self.state.set_state(GLib.Variant("s", title))
            self.status.set_label(title)
