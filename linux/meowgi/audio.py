"""Phone PCM -> private, per-call PipeWire-Pulse / PulseAudio input. No speakers."""
import contextlib
import fcntl
import logging
import os
from pathlib import Path
import secrets
import socket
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
    def __init__(self):
        self.temp = tempfile.TemporaryDirectory(prefix="meowgi-voice-", dir=os.getenv("XDG_RUNTIME_DIR") or None)
        self.fd = self.module = None
        try:
            path = Path(self.temp.name) / "voice"
            os.mkfifo(path, 0o600)
            module = pactl(
                "load-module", "module-pipe-source", "source_name=" + SOURCE,
                """source_properties='device.description="Meowgi Microphone"'""",
                "format=s16le", "channels=1", "channel_map=mono", "rate=48000", "file=" + str(path),
            )
            if not module.isdecimal():
                raise ValueError("Audio server returned an invalid module ID")
            self.module = module
            self.fd = os.open(path, os.O_WRONLY | os.O_NONBLOCK)
            # Bound queued samples if the graph is suspended. A block fits in PIPE_BUF.
            fcntl.fcntl(self.fd, fcntl.F_SETPIPE_SZ, 4096)
        except Exception:
            self.close()
            raise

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
                # Check the owner as module numbers can be reused after an audio-server restart.
                rows = pactl("list", "short", "modules").splitlines()
                if any(row.startswith(self.module + "\tmodule-pipe-source\t")
                       and self.temp.name + "/voice" in row for row in rows):
                    pactl("unload-module", self.module)
            except (OSError, subprocess.SubprocessError):
                logging.warning("Could not clean up the virtual microphone")
            self.module = None
        self.temp.cleanup()


class Voice:
    """A second authenticated socket is valid only for this device and video session."""

    def __init__(self, device):
        self.device = device
        self.id = secrets.token_hex(16)
        self.lock = threading.Lock()
        self.socket = self.source = None
        self.closed = False
        self.active = False
        self.samples = 0
        self.muted = threading.Event()
        self.done = threading.Event()

    def idle(self):
        # Keep a muted call on the same virtual input instead of causing applications
        # to switch to a physical mic. No silence is sent over the network.
        while not self.done.is_set():
            self.muted.wait()
            with self.lock:
                if self.closed:
                    break
                if self.source and not self.socket:
                    try:
                        self.source.push(SILENCE)
                    except OSError:
                        self.source.close()
                        self.source = None
                        self.muted.clear()
            self.done.wait(0.02)

    @staticmethod
    def shutdown(s):
        with contextlib.suppress(OSError):
            s.shutdown(socket.SHUT_RDWR)

    def close(self):
        with self.lock:
            self.closed = True
            self.done.set()
            self.muted.set()
            self.active = False
            if self.socket:
                self.shutdown(self.socket)
                self.socket = None
            if self.source:
                self.source.close()
                self.source = None

    def receive(self, s, device, stream, send, read):
        with self.lock:
            if self.closed or device != self.device or self.id != stream:
                raise ValueError("Mic requires matching video")
            if self.socket:
                raise ValueError("Mic busy")
            if not self.source:
                try:
                    self.source = Source()
                except (OSError, ValueError, subprocess.SubprocessError) as exc:
                    raise ValueError("Mic unavailable on Linux") from exc
                if not hasattr(self, "worker"):
                    self.worker = threading.Thread(target=self.idle, daemon=True)
                    self.worker.start()
            self.socket = s
            self.muted.clear()
        try:
            s.settimeout(2)
            send(s, ok=True)
            deadline = time.monotonic()
            while True:
                block = read(s, BLOCK)
                with self.lock:
                    if self.closed or self.socket is not s:
                        return
                    self.source.push(block)
                    self.active = True
                    self.samples += BLOCK // 2
                now = time.monotonic()
                deadline = max(deadline + 0.02, now - 0.08)
                if deadline > now + 0.08:
                    self.done.wait(deadline - now - 0.04)
        except BrokenPipeError:
            with self.lock:
                if self.source:
                    self.source.close()
                    self.source = None
            raise
        finally:
            with self.lock:
                self.active = False
                if self.socket is s:
                    self.socket = None
                    self.muted.set()
