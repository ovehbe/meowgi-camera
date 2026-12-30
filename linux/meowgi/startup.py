"""Per-user XDG Autostart preferences. Never change the packaged login entry."""

import os
from pathlib import Path
import tempfile

from gi.repository import GLib

ENTRY = "Desktop Entry"
FILE = Path("autostart/dev.meowgi.Camera.desktop")
DISABLED = """[Desktop Entry]
Type=Application
Name=Meowgi Camera receiver
Exec=meowgi-camera --background
TryExec=meowgi-camera
Hidden=true
X-GNOME-Autostart-enabled=false
"""


def local_path():
    root = Path(os.environ.get("XDG_CONFIG_HOME") or Path.home() / ".config")
    return (root if root.is_absolute() else Path.home() / ".config") / FILE


def system_path():
    for directory in (os.environ.get("XDG_CONFIG_DIRS") or "/etc/xdg").split(":"):
        candidate = Path(directory) / FILE
        if candidate.is_absolute() and candidate.is_file():
            return candidate
    return None


def read(path):
    entry = GLib.KeyFile()
    entry.load_from_file(
        str(path), GLib.KeyFileFlags.KEEP_COMMENTS | GLib.KeyFileFlags.KEEP_TRANSLATIONS
    )
    return entry


def enabled(path=None):
    if path is None:
        path = local_path()
        if not path.is_file():
            path = system_path()
    if path is None:
        return False
    entry = read(path)
    keys = entry.get_keys(ENTRY)[0]
    if "Hidden" in keys and entry.get_boolean(ENTRY, "Hidden"):
        return False
    return "X-GNOME-Autostart-enabled" not in keys or entry.get_boolean(
        ENTRY, "X-GNOME-Autostart-enabled"
    )


def set_enabled(value):
    local = local_path()
    if enabled() == value:
        return
    if local.is_symlink():
        raise OSError("The login entry is a symbolic link. Change it in Startup Applications.")
    data = DISABLED
    if local.exists() or value:
        # Undo only an unmodified override we made ourselves. Preserve any login
        # command, per-desktop preferences, comments and translations edited elsewhere.
        system = system_path()
        if value and local.exists() and local.read_text() == DISABLED and system and enabled(system):
            local.unlink()
            return
        entry = read(local) if local.exists() else GLib.KeyFile()
        keys = entry.get_keys(ENTRY)[0] if entry.has_group(ENTRY) else []
        for key, default in (
            ("Type", "Application"), ("Name", "Meowgi Camera receiver"),
            ("Exec", "meowgi-camera --background"), ("TryExec", "meowgi-camera"),
        ):
            if key not in keys:
                entry.set_string(ENTRY, key, default)
        entry.set_boolean(ENTRY, "Hidden", not value)
        entry.set_boolean(ENTRY, "X-GNOME-Autostart-enabled", value)
        data = entry.to_data()[0]
    local.parent.mkdir(parents=True, exist_ok=True)
    with tempfile.NamedTemporaryFile(dir=local.parent, delete=False) as tmp:
        path = Path(tmp.name)
        try:
            tmp.write(data.encode())
            tmp.flush()
            os.fsync(tmp.fileno())
            path.replace(local)
        finally:
            path.unlink(missing_ok=True)
