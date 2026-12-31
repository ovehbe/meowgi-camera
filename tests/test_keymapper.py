"""The F22 Pro download must implement the documented keypad, only in Meowgi."""

import json
from pathlib import Path
import unittest
import zipfile

ROOT = Path(__file__).resolve().parents[1]
PACKAGE = "dev.meowgi.camera"
F22 = ROOT / "keymapper/f22-pro/Meowgi-Camera-F22-Pro-Key-Mapper.zip"


class KeyMapperTest(unittest.TestCase):
    def test_f22_profile(self):
        with zipfile.ZipFile(F22) as backup:
            self.assertEqual(backup.namelist(), ["data.json"])
            profile = json.loads(backup.read("data.json"))
        group, = profile["groups"]
        self.assertEqual(group["name"], "Meowgi Camera")
        rule, = group["constraints"]
        self.assertEqual(rule["type"], "constraint_app_foreground")
        self.assertFalse(rule["isNot"])
        self.assertEqual([e["data"] for e in rule["extras"] if e["id"] == "extra_package_name"],
                         [PACKAGE])

        # Android key codes and Key Mapper click types.
        keys = {i + 7: str(i) for i in range(10)}
        keys.update({17: "*", 18: "#", 19: "D-pad up", 20: "D-pad down",
                     21: "D-pad left", 22: "D-pad right", 23: "D-pad center"})
        bindings = {}
        for mapping in profile["keymap_list"]:
            self.assertEqual(mapping["group_uid"], group["uid"])
            self.assertTrue(mapping["isEnabled"])
            key, = mapping["trigger"]["keys"]
            button = keys[key["keyCode"]]
            self.assertIn(key["clickType"], (0, 1))
            if key["clickType"] == 1:
                button = "Long " + button.removeprefix("D-pad ")
            self.assertNotIn(button, bindings)
            action, = mapping["actionList"]
            self.assertEqual(action["type"], "APP_SHORTCUT")
            bindings[button] = action["data"]

        actions = (ROOT / "android/actions.tsv").read_text().splitlines()
        expected = {button: f"#Intent;component={PACKAGE}/.{alias};end"
                    for alias, label, button in (line.split("\t") for line in actions)
                    if button != "Unassigned"}
        self.assertEqual(bindings, expected)
        self.assertEqual(bindings["D-pad center"], f"#Intent;component={PACKAGE}/.CenterButton;end")
        self.assertEqual(len(bindings), 21)
