"""Generate one explicit alias for every action from the mapping used by the README."""

from pathlib import Path
from xml.sax.saxutils import escape
import json

base = Path(__file__).resolve().parent
actions = [line.split("\t") for line in (base / "actions.tsv").read_text().splitlines()]
out = base.parent / "build/android"
out.mkdir(exist_ok=True, parents=True)
aliases = []
for name, label, key in actions:
    aliases.append(f"""        <activity-alias android:name=".{name}" android:targetActivity=".ActionActivity"
            android:exported="true" android:label="Meowgi · {escape(label)}">
            <intent-filter>
                <action android:name="dev.meowgi.camera.{name}" />
                <action android:name="android.intent.action.VIEW" />
                <action android:name="android.intent.action.MAIN" />
                <category android:name="android.intent.category.DEFAULT" />
            </intent-filter>
        </activity-alias>""")
(out / "AndroidManifest.xml").write_text(
    (base / "manifest.xml").read_text().replace("<!-- aliases -->", "\n".join(aliases))
)


def arr(col):
    return ",\n        ".join(json.dumps(a[col], ensure_ascii=False) for a in actions)


(out / "Actions.java").write_text(
    """package dev.meowgi.camera;
final class Actions {
    static final String[] IDS={
        """
    + arr(0)
    + """};
    static final String[] LABELS={
        """
    + arr(1)
    + """};
}
"""
)
(out / "mapping.md").write_text(
    "| Suggested button | Action | Exact component |\n|---|---|---|\n"
    + "".join(
        f"| {key} | {label} | " + chr(96) + f"dev.meowgi.camera/.{name}" + chr(96) + " |\n"
        for name, label, key in actions
    )
)
