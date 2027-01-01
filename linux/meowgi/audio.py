"""One local PipeWire-Pulse / PulseAudio input, with a fresh grant per video call."""
import contextlib
import fcntl
import logging
import os
from pathlib import Path
import secrets
import socket
import stat
import subprocess
import tempfile
import threading
import time

SOURCE = "meowgi_camera_mic"
BLOCK = 1920  # 20 ms at 48000 Hz, mono, signed 16-bit little-endian
SILENCE = bytes(BLOCK)


def pactl(*args):
    return subprocess.check_output(
        ["pactl", *args], text=True, timeout=3, stderr=subprocess.PIPE
    ).strip()


class Source:
    """Own exactly one private FIFO and its module. Never change the default mic."""

    def __init__(self):
        self.fd = self.module = self.guard = self.temp = None
        runtime = os.environ.get("XDG_RUNTIME_DIR")
        if runtime:
            root = Path(runtime) / "meowgi-voice"
            root.mkdir(mode=0o700, exist_ok=True)
        else:
            self.temp = tempfile.TemporaryDirectory(prefix="meowgi-voice-")
            root = Path(self.temp.name)
        self.path = root / "voice"
        try:
            self.guard = os.open(root, os.O_RDONLY | os.O_DIRECTORY | os.O_NOFOLLOW)
            info = os.fstat(self.guard)
            if info.st_uid != os.getuid() or info.st_mode & 0o077:
                raise OSError("Unsafe microphone directory")
            fcntl.flock(self.guard, fcntl.LOCK_EX | fcntl.LOCK_NB)
            # Reuse our module after an unclean receiver exit. A module number
            # alone is never sufficient, since the server can recycle it.
            self.module = self._owner()
            if self.module is None:
                if self.path.is_fifo():
                    self.path.unlink()
                # PulseAudio creates the FIFO itself and rejects an existing
                # path. PipeWire-Pulse can also create it in this private dir.
                module = pactl(
                    "load-module", "module-pipe-source", "source_name=" + SOURCE,
                    """source_properties='device.description="Meowgi Microphone" priority.session=1'""",
                    "format=s16le", "channels=1", "channel_map=mono", "rate=48000",
                    "file=" + str(self.path),
                )
                if not module.isdecimal():
                    raise ValueError("Audio server returned an invalid module ID")
                self.module = module
            self.fd = os.open(self.path, os.O_WRONLY | os.O_NONBLOCK | os.O_NOFOLLOW)
            if not stat.S_ISFIFO(os.fstat(self.fd).st_mode):
                raise OSError("Invalid audio pipe")
            os.fchmod(self.fd, 0o600)
            # Bound buffered speech if the audio graph is suspended.
            fcntl.fcntl(self.fd, fcntl.F_SETPIPE_SZ, 4096)
            self.flush()
        except Exception:
            self.close()
            raise

    def _owner(self):
        for row in pactl("list", "short", "modules").splitlines():
            fields = row.split("\t")
            if len(fields) < 3 or fields[1] != "module-pipe-source" or not fields[0].isdecimal():
                continue
            args = fields[2].split()
            if "file=" + str(self.path) in args and "source_name=" + SOURCE in args:
                return fields[0]
        return None

    def flush(self):
        # Don't leave two blocks of speech in a suspended FIFO across calls.
        with contextlib.suppress(OSError):
            reader = os.open(self.path, os.O_RDONLY | os.O_NONBLOCK | os.O_NOFOLLOW)
            try:
                os.read(reader, 4096)
            finally:
                os.close(reader)

    def push(self, block):
        try:
            os.write(self.fd, block)
        except BlockingIOError:
            pass  # Never stall the camera or accumulate speech.

    def close(self):
        if self.fd is not None:
            os.close(self.fd)
            self.fd = None
        if self.module is not None:
            try:
                if self._owner() == self.module:
                    pactl("unload-module", self.module)
            except (OSError, subprocess.SubprocessError):
                logging.warning("Could not clean up the virtual microphone")
            self.module = None
        if self.guard is not None:
            os.close(self.guard)
            self.guard = None
        if self.temp is not None:
            self.temp.cleanup()


class Microphone:
    """The receiver owns the desktop source. Only the current stream may feed it."""

    def __init__(self, cfg, default_standby=False):
        self.cfg = cfg
        self.default_standby = default_standby
        self.condition = threading.Condition()
        self.source = self.worker = self.session = None
        self.closed = self.failed = self.speaking = False
        self.last = 0.0

    def standby(self):
        return self.cfg.get("mic_standby", self.default_standby)

    def wanted(self):
        return (not self.closed and self.cfg.get("allow_audio", True)
                and (self.standby() or self.session is not None))

    def detail(self):
        if not self.cfg.get("allow_audio", True):
            return "Disabled"
        if not self.wanted():
            return "Available during calls"
        if self.failed:
            return "Reconnecting · check PipeWire or PulseAudio"
        if self.source is None:
            return "Connecting to the audio service…"
        return "Live" if self.speaking else "Standby · silent"

    def start(self):
        with self.condition:
            if self.worker is None and not self.closed:
                self.worker = threading.Thread(target=self._run, daemon=True)
                self.worker.start()
            self.condition.notify_all()

    def _run(self):
        # All pactl operations run here, never in GTK or a video thread.
        while True:
            with self.condition:
                if self.source is not None and (self.failed or not self.wanted()):
                    old, self.source = self.source, None
                else:
                    old = None
                    if self.closed:
                        return
                    if not self.wanted():
                        self.failed = False
                        self.condition.wait()
                        continue
                    if self.source is not None:
                        # A stalled socket must not hold up a meeting app's audio clock.
                        if self.speaking and time.monotonic() - self.last < 0.1:
                            self.condition.wait(0.05)
                            continue
                        self.speaking = False
                        try:
                            self.source.push(SILENCE)
                        except OSError:
                            self.failed = True
                            continue
                        self.condition.wait(0.02)
                        continue
            if old is not None:
                old.close()
                continue
            try:
                source = Source()
            except (OSError, ValueError, subprocess.SubprocessError):
                with self.condition:
                    if not self.closed:
                        self.failed = True
                        self.condition.notify_all()
                        self.condition.wait(2)
            else:
                with self.condition:
                    self.source = source
                    self.failed = False
                    self.condition.notify_all()

    def attach(self, session):
        with self.condition:
            if self.closed or not self.cfg.get("allow_audio", True):
                raise ValueError("Mic disabled on Linux")
            if self.session not in (None, session):
                raise ValueError("Mic busy")
            self.session = session
            self.start()
            self.condition.wait_for(lambda: self.source or self.closed or self.failed, timeout=4)
            if self.source is None or self.failed or not self.wanted():
                self.session = None
                self.condition.notify_all()
                raise ValueError("Mic unavailable on Linux")

    def push(self, session, block):
        with self.condition:
            if session != self.session or not self.wanted():
                raise ValueError("Microphone session ended")
            if self.source is None or self.failed:
                return False
            try:
                self.source.push(block)
            except OSError:
                self.speaking = False
                self.failed = True
                self.condition.notify_all()
                return False
            self.last = time.monotonic()
            self.speaking = True
            return True

    def silence(self, session, *, end=False):
        with self.condition:
            if self.session != session:
                return
            self.speaking = False
            if self.source is not None:
                self.source.flush()
            if end:
                self.session = None
            self.condition.notify_all()

    def close(self):
        with self.condition:
            self.closed = True
            self.session = None
            self.speaking = False
            self.condition.notify_all()
        if self.worker:
            self.worker.join(timeout=7)


class Voice:
    """A second authenticated socket is valid only for this device and video session."""

    def __init__(self, device, microphone):
        self.device = device
        self.microphone = microphone
        self.id = secrets.token_hex(16)
        self.lock = threading.Lock()
        self.socket = None
        self.closed = False
        self.active = False
        self.samples = 0
        self.done = threading.Event()

    @staticmethod
    def shutdown(s):
        with contextlib.suppress(OSError):
            s.shutdown(socket.SHUT_RDWR)

    def close(self):
        with self.lock:
            self.closed = True
            self.done.set()
            self.active = False
            if self.socket:
                self.shutdown(self.socket)
                self.socket = None
            self.microphone.silence(self.id, end=True)

    def receive(self, s, device, stream, send, read):
        with self.lock:
            if self.closed or device != self.device or self.id != stream:
                raise ValueError("Mic requires matching video")
            if self.socket:
                raise ValueError("Mic busy")
            self.microphone.attach(self.id)
            self.socket = s
        try:
            s.settimeout(2)
            send(s, ok=True)
            deadline = time.monotonic()
            while True:
                block = read(s, BLOCK)
                with self.lock:
                    if self.closed or self.socket is not s:
                        return
                    self.active = self.microphone.push(self.id, block)
                    self.samples += BLOCK // 2
                now = time.monotonic()
                deadline = max(deadline + 0.02, now - 0.08)
                if deadline > now + 0.08:
                    self.done.wait(deadline - now - 0.04)
        finally:
            with self.lock:
                self.active = False
                if self.socket is s:
                    self.socket = None
                    self.microphone.silence(self.id)
