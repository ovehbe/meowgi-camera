"""Check both entry points and the private scope of the app drawer."""

from pathlib import Path
import unittest
import xml.etree.ElementTree as ET

ANDROID = "{http://schemas.android.com/apk/res/android}"
MAIN = "android.intent.action.MAIN"
CATEGORY = "android.intent.category."


class LauncherTest(unittest.TestCase):
    def test_home_and_icon_share_only_the_camera(self):
        manifest = ET.parse(Path(__file__).resolve().parents[1] / "android/manifest.xml")
        entries = []
        for activity in manifest.findall("application/activity"):
            for rule in activity.findall("intent-filter"):
                if rule.find("action").get(ANDROID + "name") == MAIN:
                    self.assertEqual(activity.get(ANDROID + "exported"), "true")
                    self.assertEqual(activity.get(ANDROID + "launchMode"), "singleTask")
                    categories = {c.get(ANDROID + "name") for c in rule.findall("category")}
                    entries.append((activity.get(ANDROID + "name"), categories))
        self.assertCountEqual(entries, [
            (".MainActivity", {CATEGORY + "LAUNCHER"}),
            (".MainActivity", {CATEGORY + "HOME", CATEGORY + "DEFAULT"}),
        ])
        self.assertNotIn("android.permission.QUERY_ALL_PACKAGES", {
            p.get(ANDROID + "name") for p in manifest.findall("uses-permission")
        })
        query, = manifest.findall("queries/intent")
        self.assertEqual(query.find("action").get(ANDROID + "name"), MAIN)
        self.assertEqual(query.find("category").get(ANDROID + "name"), CATEGORY + "LAUNCHER")
