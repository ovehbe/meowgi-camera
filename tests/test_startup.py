import os
from pathlib import Path
import tempfile
import unittest
from unittest.mock import patch

from meowgi import startup


class StartupTest(unittest.TestCase):
    def setUp(self):
        root = tempfile.TemporaryDirectory()
        self.addCleanup(root.cleanup)
        d = Path(root.name)
        env = patch.dict(os.environ, XDG_CONFIG_HOME=str(d / "me"), XDG_CONFIG_DIRS=str(d / "shared"))
        env.start()
        self.addCleanup(env.stop)
        self.local = startup.local_path()
        self.shared = d / "shared" / startup.FILE
        self.shared.parent.mkdir(parents=True)
        self.default = Path("linux/packaging/autostart.desktop").read_text()
        self.shared.write_text(self.default)

    def test_override_is_local_and_reversible(self):
        self.assertTrue(startup.enabled())
        startup.set_enabled(False)
        self.assertFalse(startup.enabled())
        self.assertIn("Hidden=true", self.local.read_text())
        self.assertIn("X-GNOME-Autostart-enabled=false", self.local.read_text())
        startup.set_enabled(True)
        self.assertTrue(startup.enabled())
        self.assertFalse(self.local.exists())
        self.assertEqual(self.default, self.shared.read_text())

    def test_honor_external_startup_preferences(self):
        self.local.parent.mkdir(parents=True)
        self.local.write_text(self.default.replace("enabled=true", "enabled=false") + "X-Custom=yes\n")
        self.assertFalse(startup.enabled())
        startup.set_enabled(True)
        self.assertTrue(startup.enabled())
        startup.set_enabled(False)
        self.assertIn("X-Custom=yes", self.local.read_text())
        self.assertFalse(startup.enabled())

    def test_absent_system_entry(self):
        self.shared.unlink()
        self.assertFalse(startup.enabled())
        startup.set_enabled(True)
        self.assertTrue(startup.enabled())
        self.assertIn("Exec=meowgi-camera --background", self.local.read_text())

    def test_no_symlink_overwrite(self):
        self.local.parent.mkdir(parents=True)
        self.local.symlink_to(self.shared)
        with self.assertRaises(OSError):
            startup.set_enabled(False)
        self.assertTrue(self.local.is_symlink())
        self.assertEqual(self.default, self.shared.read_text())
