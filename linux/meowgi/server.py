"""Version 1 LAN receiver. The authenticated lanes have independent flow control."""

import datetime as dt
import hashlib
import json
import logging
import os
from pathlib import Path
import re
import secrets
import socket
import ssl
import struct
import subprocess
import threading
import time

from cryptography import x509
from cryptography.hazmat.primitives import hashes, serialization as ser
from cryptography.hazmat.primitives.asymmetric import ec
from .audio import Microphone, Voice
from .webcam import CameraOutput, NAME, SIZE, label
from .storage import Store, bounded, identifier, sync_dir

PORT = 47437


def write_private(path, data):
    temp = path.with_suffix(".new")
    with open(temp, "wb") as f:
        os.fchmod(f.fileno(), 0o600)
        f.write(data)
        f.flush()
        os.fsync(f.fileno())
    temp.replace(path)
    sync_dir(path.parent)


def identity(state):
    path = state / "identity.pem"
    if not path.exists():
        key = ec.generate_private_key(ec.SECP256R1())
        name = x509.Name([x509.NameAttribute(x509.NameOID.COMMON_NAME, "Meowgi Camera")])
        now = dt.datetime.now(dt.timezone.utc)
        cert = (
            x509.CertificateBuilder()
            .subject_name(name)
            .issuer_name(name)
            .serial_number(x509.random_serial_number())
            .public_key(key.public_key())
            .not_valid_before(now - dt.timedelta(days=1))
            .not_valid_after(now + dt.timedelta(days=3650))
            .sign(key, hashes.SHA256())
        )
        write_private(
            path,
            cert.public_bytes(ser.Encoding.PEM)
            + key.private_bytes(ser.Encoding.PEM, ser.PrivateFormat.PKCS8, ser.NoEncryption()),
        )
    cert = x509.load_pem_x509_certificate(path.read_bytes())
    ctx = ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER)
    ctx.minimum_version = ssl.TLSVersion.TLSv1_2
    ctx.load_cert_chain(path)
    return ctx, cert.fingerprint(hashes.SHA256()).hex()


def read_bytes(s, n):
    buf = bytearray()
    while len(buf) < n:
        b = s.recv(n - len(buf))
        if not b:
            raise EOFError
        buf.extend(b)
    return bytes(buf)


def recv(s):
    (n,) = struct.unpack("!I", read_bytes(s, 4))
    data = json.loads(read_bytes(s, bounded(n, 2, 16384)))
    if not isinstance(data, dict):
        raise ValueError("Object required")
    return data


def send(s, **m):
    b = json.dumps(m, separators=(",", ":")).encode()
    s.sendall(struct.pack("!I", len(b)) + b)


def ffmpeg(rotation, device, fixed=False):
    if rotation not in (0, 90, 180, 270) or not re.fullmatch(r"/dev/video[0-9]+", device):
        raise ValueError("Invalid webcam settings")
    filters = {90: "transpose=clock,", 180: "hflip,vflip,", 270: "transpose=cclock,", 0: ""}
    filters_out = filters[rotation]
    if fixed:
        filters_out += ("scale=1280:720:force_original_aspect_ratio=decrease:force_divisible_by=2,"
                        "pad=1280:720:(ow-iw)/2:(oh-ih)/2,setsar=1,")
    return [
        "ffmpeg",
        "-nostdin",
        "-hide_banner",
        "-loglevel",
        "error",
        "-threads",
        "1",
        "-flags",
        "low_delay",
        "-probesize",
        "32",
        "-analyzeduration",
        "0",
        "-f",
        "h264",
        "-i",
        "pipe:0",
        "-an",
        "-vf",
        filters_out + "format=yuv420p",
        "-threads",
        "1",
        "-f",
        "rawvideo" if fixed else "v4l2",
        "pipe:1" if fixed else device,
    ]


class Receiver:
    def __init__(self, state, desktop, root=None):
        state.mkdir(mode=0o700, parents=True, exist_ok=True)
        state.chmod(0o700)
        self.config = state / "settings.json"
        self.cfg = dict(
            root=str(root or Path.home() / "Pictures" / "Meowgi Camera"),
            paste=True,
            shortcut="ctrl+v",
            camera="/dev/video42",
            devices={},
        )
        if self.config.exists():
            self.cfg.update(json.loads(self.config.read_text()))
        self.store = Store(state, self.cfg["root"])
        self.ctx, self.pin = identity(state)
        self.desktop = desktop
        self.lock = threading.RLock()
        self.slots = threading.BoundedSemaphore(24)
        self.webcam = threading.Lock()
        self.camera = CameraOutput(self.cfg)
        # A photo-only installation should not add a desktop input. Installing
        # the webcam add-on enables standby even if the driver is still loading.
        self.microphone = Microphone(
            self.cfg, Path("/usr/lib/meowgi-camera/setup-camera").is_file()
            or label(self.camera.path()) == NAME or self.cfg.get("manual_camera", False)
        )
        self.voice = None
        self.clients = {}
        self.online = {}
        self.arms = {}
        self.pair_code = ""
        self.until = self.tries = 0
        self.live = ""
        self.notice = "Ready"
        self.change = 0
        self.listener = None

    def save(self):
        with self.lock:
            write_private(self.config, json.dumps(self.cfg, indent=2).encode())
            self.store.root = Path(self.cfg["root"])

    def open_pairing(self):
        with self.lock:
            self.pair_code = f"{secrets.randbelow(10**8):08d}"
            self.until = time.monotonic() + 120
            self.tries = 5
            return self.pair_code

    def forget(self, device):
        with self.lock:
            self.cfg["devices"].pop(device, None)
            self.change += 1
            self.save()
            for s, d in list(self.clients.items()):
                if d == device:
                    try:
                        s.shutdown(socket.SHUT_RDWR)
                    except OSError:
                        pass

    def start(self, host="0.0.0.0", port=PORT):
        self.listener = socket.create_server((host, port), backlog=12)

        def accept():
            while True:
                try:
                    s, _ = self.listener.accept()
                except OSError:
                    return
                if not self.slots.acquire(False):
                    s.close()
                    continue
                threading.Thread(target=self.handle, args=(s,), daemon=True).start()

        threading.Thread(target=accept, daemon=True).start()
        return self.listener.getsockname()[1]

    def handle(self, raw):
        try:
            raw.settimeout(6)
            raw.setsockopt(socket.IPPROTO_TCP, socket.TCP_NODELAY, 1)
            with self.ctx.wrap_socket(raw, server_side=True) as s:
                try:
                    self.authenticate(s)
                except (EOFError, ConnectionError, TimeoutError):
                    pass
                except Exception as e:
                    if s in self.clients:
                        self.notice = str(e)[:100]
                        logging.warning("Transfer: %s", self.notice)
                    send(
                        s,
                        ok=False,
                        error=self.notice if s in self.clients else "Pairing or authorization failed",
                    )
                finally:
                    with self.lock:
                        self.clients.pop(s, None)
                        self.online.pop(s, None)
                        self.arms = {k: v for k, v in self.arms.items() if v[0] is not s}
        except (OSError, EOFError):
            pass
        finally:
            raw.close()
            self.slots.release()

    def authenticate(self, s):
        hello = recv(s)
        if hello.get("v") != 1:
            raise ValueError()
        lane = hello["lane"]
        device = identifier(hello["device"])
        with self.lock:
            if lane == "pair":
                if self.tries <= 0 or time.monotonic() >= self.until:
                    raise ValueError()
                self.tries -= 1
                if not secrets.compare_digest(self.pair_code, str(hello["code"])):
                    raise ValueError()
                self.until = self.tries = 0
                self.pair_code = ""
                token = secrets.token_hex(32)
                self.forget(device)
                self.cfg["devices"][device] = {
                    "hash": hashlib.sha256(token.encode()).hexdigest(),
                    "name": str(hello.get("name", "Phone"))[:48],
                }
                self.save()
                self.change += 1
                send(s, ok=True, token=token, computer=socket.gethostname()[:32])
                return
            info = self.cfg["devices"].get(device)
            if not info or not secrets.compare_digest(
                info["hash"], hashlib.sha256(hello["token"].encode()).hexdigest()
            ):
                raise ValueError()
            self.clients[s] = device
            if lane == "control":
                self.online[s] = (device, 0)
        s.settimeout(25)
        if lane == "live":
            self.stream(s, device, hello)
            return
        if lane == "mic":
            voice = self.voice
            if voice is None or not self.cfg.get("allow_audio", True):
                raise ValueError("Mic disabled on Linux")
            voice.receive(s, device, hello.get("stream"), send, read_bytes)
            return
        if lane not in ("control", "photo", "video"):
            raise ValueError()
        send(s, ok=True)
        while True:
            m = recv(s)
            if m["op"] == "ping":
                if lane == "control":
                    self.online[s] = (device, bounded(m["pending"], 0, 10000000))
                send(s, ok=True)
            elif lane == "control":
                self.control(s, device, m)
            elif m["op"] == "put" and m["ext"] == ("jpg" if lane == "photo" else "mp4"):
                self.ingest(s, device, m)
            else:
                raise ValueError("Wrong lane")

    def control(self, s, device, m):
        now = time.monotonic()
        if m["op"] == "arm" and m["action"] in ("copy", "paste"):
            ticket = secrets.token_hex(16)
            focus = self.desktop.focus() if m["action"] == "paste" and self.cfg["paste"] else None
            with self.lock:
                self.arms = {k: v for k, v in self.arms.items() if now - v[1] < 4}
                if len(self.arms) >= 48:
                    raise ValueError("Too many requests")
                self.arms[(device, identifier(m["id"]))] = (s, now, focus, ticket)
            send(s, ok=True, ticket=ticket)
        elif m["op"] == "batch":
            focus = self.desktop.focus() if m.get("paste") and self.cfg["paste"] else None
            rows = self.store.items(session=identifier(m["session"]), device=device)
            if not rows or len(rows) != m["count"]:
                send(s, ok=False, error="Session still uploading")
                return
            result = self.desktop.deliver(
                [Path(r["path"]) for r in rows], focus, now, self.cfg["shortcut"], True
            )
            self.notice = result
            send(s, ok=True, result=result)
        else:
            raise ValueError("Unknown control")

    def ingest(self, s, device, m):
        key = device, identifier(m["id"])
        with self.store.receive(device, m) as (path, out, offset):
            if out is not None:
                send(s, ok=True, offset=offset)
                while offset < m["size"]:
                    b = s.recv(min(262144, m["size"] - offset))
                    if not b:
                        raise EOFError
                    out.write(b)
                    offset += len(b)
                    self.store.progress[key][1] = offset
        with self.lock:
            arm = self.arms.pop(key, None)
            self.change += 1
        result = "Stored"
        if (
            out is not None
            and arm
            and arm[0] in self.online
            and time.monotonic() - arm[1] < 4
            and arm[3] == m.get("ticket")
            and m["ext"] == "jpg"
        ):
            try:
                result = self.desktop.deliver([path], arm[2], arm[1], self.cfg["shortcut"], False)
            except Exception as e:
                result = "Stored · clipboard unavailable"
                logging.warning("Clipboard: %s", e)
        self.notice = f"{result} · {path.name}"
        send(s, ok=True, stored=m["id"], sha=m["sha"], result=result)

    def standby(self):
        threading.Thread(target=self.camera.idle, daemon=True).start()
        self.microphone.start()

    def close_media(self):
        self.camera.close()
        voice = self.voice
        if voice:
            voice.close()
        self.microphone.close()

    def stream(self, s, device, hello):
        target = self.camera.path()
        if not Path(target).is_char_device():
            raise ValueError("Install Linux webcam add-on · " + target)
        if not self.webcam.acquire(False):
            raise ValueError("Webcam busy")
        proc = reader = None
        voice = Voice(device, self.microphone)
        try:
            fixed = self.camera.begin(target)
            proc = subprocess.Popen(
                ffmpeg(hello["rotation"], target, fixed),
                stdin=subprocess.PIPE,
                stdout=subprocess.PIPE if fixed else subprocess.DEVNULL,
            )
            if fixed:
                def frames():
                    try:
                        while True:
                            frame = proc.stdout.read(SIZE)
                            if len(frame) != SIZE:
                                break
                            self.camera.frame(frame)
                    except OSError as exc:
                        self.notice = f"Webcam stopped · {exc}"
                    finally:
                        Voice.shutdown(s)

                reader = threading.Thread(target=frames, daemon=True)
                reader.start()
            self.live = device
            self.voice = voice
            send(s, ok=True, stream=voice.id)
            s.settimeout(4)
            while True:
                b = s.recv(65536)
                if not b:
                    return
                proc.stdin.write(b)
                proc.stdin.flush()
        finally:
            voice.close()
            self.voice = None
            self.live = ""
            if proc:
                try:
                    proc.terminate()
                    proc.wait(timeout=1)
                except subprocess.TimeoutExpired:
                    proc.kill()
                    proc.wait()
                if reader:
                    reader.join(timeout=1)
                    proc.stdout.close()
                try:
                    proc.stdin.close()
                except OSError:
                    pass
            self.camera.end()
            self.webcam.release()
