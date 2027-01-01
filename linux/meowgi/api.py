import json
import os
from pathlib import Path
import socket
import struct
import threading

from .storage import identifier


def directory():
    return Path(os.environ.get("XDG_STATE_HOME", Path.home() / ".local/state")) / "meowgi-camera"


def address():
    d = Path(os.environ.get("XDG_RUNTIME_DIR", directory()))
    return d / "meowgi-camera.sock"


def call(query):
    with socket.socket(socket.AF_UNIX) as s:
        s.settimeout(10)
        s.connect(str(address()))
        s.sendall(json.dumps(query).encode() + b"\n")
        return json.loads(s.makefile("rb").readline())


class API:
    def __init__(self, receiver, show):
        self.r = receiver
        self.show = show

    def start(self):
        path = address()
        path.unlink(missing_ok=True)  # process lock is already held
        self.server = socket.socket(socket.AF_UNIX)
        self.server.bind(str(path))
        path.chmod(0o600)
        self.server.listen(6)

        def serve():
            while True:
                s, _ = self.server.accept()
                threading.Thread(target=self.client, args=(s,), daemon=True).start()

        threading.Thread(target=serve, daemon=True).start()

    def client(self, s):
        with s:
            s.settimeout(8)
            if (
                struct.unpack("3i", s.getsockopt(socket.SOL_SOCKET, socket.SO_PEERCRED, 12))[1]
                != os.getuid()
            ):
                return
            try:
                data = self.run(json.loads(s.makefile("rb").readline(16384)))
                reply = dict(ok=True, data=data)
            except Exception as e:
                reply = dict(ok=False, error=str(e))
            s.sendall(json.dumps(reply).encode() + b"\n")

    def run(self, m):
        cmd, r = m["op"], self.r
        if cmd == "show":
            self.show()
            return "Opened"
        if cmd in ("status", "media"):
            media = dict(
                microphone=bool(getattr(r.voice, "active", False)),
                microphone_status=r.microphone.detail(),
                microphone_standby=r.microphone.standby(),
                camera=r.camera.path(),
                camera_status=r.camera.detail(),
                camera_standby=r.cfg.get("standby", True),
            )
            if cmd == "media":
                return media
            return dict(
                **media,
                connected=dict(r.online.copy().values()),
                phones={d: info["name"] for d, info in r.cfg["devices"].copy().items()},
                live=r.live,
                root=str(r.store.root),
                transfers=list(r.store.progress.copy().values()),
                notice=r.notice,
            )
        if cmd == "sessions":
            return r.store.groups()
        if cmd == "recent":
            return r.store.items(m.get("limit", 20), device=m.get("device", ""))
        if cmd == "session":
            return r.store.items(session=identifier(m["id"]), device=identifier(m["device"]))
        if cmd == "copy":
            ids = m.get("ids", [])
            rows = [r.store.lookup(i) for i in ids] if ids else r.store.items(1)
            return r.desktop.deliver([Path(i["path"]) for i in rows], files=m.get("files", False))
        if cmd == "copy-session":
            rows = r.store.items(session=identifier(m["id"]), device=identifier(m["device"]))
            return r.desktop.deliver([Path(i["path"]) for i in rows], files=True)
        raise ValueError("Unknown operation")


def cli():
    import argparse

    p = argparse.ArgumentParser(description="Meowgi Camera · local automation")
    sub = p.add_subparsers(dest="op", required=True)
    for c in ("status", "media", "sessions", "show"):
        sub.add_parser(c)
    recent = sub.add_parser("recent")
    recent.add_argument("--limit", type=int, default=20)
    recent.add_argument("--device", default="")
    copy = sub.add_parser("copy")
    copy.add_argument("ids", nargs="*")
    copy.add_argument("--files", action="store_true")
    for c in ("session", "copy-session"):
        q = sub.add_parser(c)
        q.add_argument("device")
        q.add_argument("id")
    try:
        response = call(vars(p.parse_args()))
    except OSError:
        p.exit(1, "Open Meowgi Camera first.\n")
    if not response["ok"]:
        p.exit(1, response["error"] + "\n")
    print(json.dumps(response["data"], indent=2, ensure_ascii=False))


if __name__ == "__main__":
    cli()
