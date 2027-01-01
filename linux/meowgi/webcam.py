"""Hold one exclusive-capabilities V4L2 writer open across standby and live video."""
import contextlib
import fcntl
import os
from pathlib import Path
import re
import struct
import threading
import time

NAME = "Meowgi Camera"
DEFAULT = "/dev/video42"
WIDTH, HEIGHT = 1280, 720
SIZE = WIDTH * HEIGHT * 3 // 2
QUERYCAP = 0x80685600
STREAMON, STREAMOFF = 0x40045612, 0x40045613
OUTPUT_TYPE = struct.pack("I", 2)  # V4L2_BUF_TYPE_VIDEO_OUTPUT
CAP_CAPTURE, CAP_OUTPUT = 1, 2
CAP_READWRITE, CAP_STREAMING, CAP_DEVICE_CAPS = 0x01000000, 0x04000000, 0x80000000


def label(path):
    if not re.fullmatch("/dev/video[0-9]+", path):
        return ""
    try:
        return (Path("/sys/class/video4linux") / Path(path).name / "name").read_text().strip()
    except OSError:
        return ""


def discover():
    for entry in sorted(Path("/sys/class/video4linux").glob("video*")):
        path = "/dev/" + entry.name
        if label(path) == NAME:
            return path
    return None


def standby_frame():
    from PIL import Image, ImageDraw, ImageFont

    image = Image.new("RGB", (WIDTH, HEIGHT), "#0d191d")
    draw = ImageDraw.Draw(image)
    mint = "#98edcc"
    draw.rounded_rectangle((570, 196, 710, 336), radius=36, fill="#183239")
    draw.polygon([(594, 230), (622, 245), (658, 245), (686, 230), (686, 276), (594, 276)], fill=mint)
    draw.rounded_rectangle((594, 254, 686, 308), radius=18, fill=mint)
    for r, color in [(28, "#132c32"), (19, mint), (13, "#132c32")]:
        draw.ellipse((640-r, 274-r, 640+r, 274+r), fill=color)
    draw.ellipse((642, 263, 649, 270), fill="white")
    for y, text, size, color in [
        (396, NAME, 44, "#f4f8f6"), (460, "Start Webcam on your phone", 27, "#adc8c6")
    ]:
        draw.text((640, y), text, font=ImageFont.truetype("DejaVuSans.ttf", size), fill=color, anchor="mm")
    y, cb, cr = image.convert("YCbCr").split()
    half = (WIDTH // 2, HEIGHT // 2)
    return y.tobytes() + cb.resize(half).tobytes() + cr.resize(half).tobytes()


def capabilities(fd):
    caps = bytearray(104)
    fcntl.ioctl(fd, QUERYCAP, caps)
    driver, card = struct.unpack_from("16s32s", caps)
    if driver.rstrip(b"\0") != b"v4l2 loopback" or card.rstrip(b"\0") != NAME.encode():
        raise OSError("Not a Meowgi loopback")
    all_caps, device_caps = struct.unpack_from("II", caps, 84)
    return device_caps if all_caps & CAP_DEVICE_CAPS else all_caps


def legacy_loopback(path):
    # QUERYCAP reports the kernel version on Ubuntu, not the DKMS version.
    try:
        return Path("/sys/module/v4l2loopback/version").read_text().strip().startswith("0.12.")
    except OSError:
        # 0.12.7 exports neither MODULE_VERSION nor the newer state attribute.
        return not (Path("/sys/class/video4linux") / Path(path).name / "state").exists() \
            and not Path("/dev/v4l2loopback").exists()


def set_format(fd):
    # Linux struct v4l2_format aligns its 200-byte union to pointer width.
    offset = struct.calcsize("@I0P")
    fmt = bytearray(offset + 200)
    fmt[:4] = OUTPUT_TYPE
    struct.pack_into("II4sIII", fmt, offset, WIDTH, HEIGHT, b"YU12", 1, WIDTH, SIZE)
    fcntl.ioctl(fd, 0xc0005605 | len(fmt) << 16, fmt)  # VIDIOC_S_FMT
    if struct.unpack_from("II4s", fmt, offset) != (WIDTH, HEIGHT, b"YU12"):
        raise OSError("Unexpected loopback format")


def close_writer(fd, streaming):
    try:
        if streaming:
            with contextlib.suppress(OSError):
                fcntl.ioctl(fd, STREAMOFF, OUTPUT_TYPE)
    finally:
        os.close(fd)


def open_writer(path):
    fd = os.open(path, os.O_RDWR | os.O_NONBLOCK | os.O_NOFOLLOW)
    streaming = False
    try:
        fcntl.flock(fd, fcntl.LOCK_EX | fcntl.LOCK_NB)
        caps = capabilities(fd)
        legacy = legacy_loopback(path)
        # A busy exclusive loopback advertises capture only. 0.12.7 can
        # instead lose BOTH directions after the last write-only client
        # exits (Debian #1040744). Negotiate output again only in that case.
        if not caps & CAP_OUTPUT:
            if caps & CAP_CAPTURE:
                raise OSError("Camera already in capture mode · check other video apps")
            if not (legacy and caps & CAP_READWRITE and caps & CAP_STREAMING):
                raise OSError("Loopback has no video output · check the driver")
        set_format(fd)
        if legacy:
            # In 0.12.x write(2) alone does not mark this opener as a
            # writer, so the driver's close path never restores OUTPUT.
            fcntl.ioctl(fd, STREAMON, OUTPUT_TYPE)
            streaming = True
            if not capabilities(fd) & CAP_CAPTURE:
                raise OSError("Loopback did not enter capture mode")
        return fd, streaming
    except Exception:
        close_writer(fd, streaming)
        raise


class CameraOutput:
    def __init__(self, cfg):
        self.cfg = cfg
        self.lock = threading.RLock()
        self.closed = threading.Event()
        self.live = False
        self.ready = ""
        self.error = ""
        self.last = 0.0
        self.fd = self.card = None
        self.streaming = False

    def path(self):
        chosen = self.cfg["camera"]
        if chosen == DEFAULT and not self.cfg.get("manual_camera"):
            return discover() or DEFAULT
        return chosen

    def detail(self):
        path = self.path()
        if self.error:
            return self.error
        if not Path(path).is_char_device():
            return "Camera missing · install the webcam add-on or check Secure Boot"
        if self.ready:
            return ("Live" if self.live else "Standby") + "  ·  " + self.ready
        if label(path) != NAME and not self.cfg.get("manual_camera", path != DEFAULT):
            return "Different camera at " + path + " · check your loopback setup"
        if not os.access(path, os.R_OK | os.W_OK):
            return "Camera access denied · check your desktop login"
        return "Ready to start  ·  " + path

    def _release(self):
        if self.fd is not None:
            close_writer(self.fd, self.streaming)
            self.fd = None
            self.streaming = False
        self.ready = ""

    def _write(self, frame):
        if self.closed.is_set() or self.fd is None:
            raise OSError("Camera closed")
        if len(frame) != SIZE or os.write(self.fd, frame) != SIZE:
            raise OSError("Short webcam frame")
        self.last = time.monotonic()
        self.error = ""

    def _standby(self):
        if self.card is None:
            self.card = standby_frame()
        self._write(self.card)

    def _open(self, path):
        if self.fd is None or self.ready != path:
            self._release()
            self.fd, self.streaming = open_writer(path)
            self.ready = path

    def idle(self):
        while not self.closed.is_set():
            delay = 0.2
            with self.lock:
                try:
                    if self.live:
                        # Do not leave a frozen last image on a stalled connection.
                        if self.fd is not None and time.monotonic() - self.last > 1.2:
                            self._standby()
                    elif not self.cfg.get("standby", True):
                        self._release()
                        self.error = ""
                        delay = 1
                    else:
                        path = self.path()
                        if label(path) != NAME:
                            self._release()
                            self.error = ""
                            delay = 2
                        else:
                            self._open(path)
                            self._standby()
                except (OSError, ValueError) as exc:
                    self._release()
                    self.error = "Camera unavailable · " + str(exc)
                    delay = 3
            self.closed.wait(delay)

    def begin(self, path):
        with self.lock:
            if self.closed.is_set():
                raise OSError("Camera closed")
            if label(path) != NAME:
                self._release()
                if not self.cfg.get("manual_camera", path != DEFAULT):
                    raise ValueError("Check webcam device in Preferences")
                self.live = True
                return False  # user-selected loopback, let FFmpeg negotiate its format
            try:
                self._open(path)
                self._standby()
            except OSError as exc:
                self._release()
                self.error = "Camera unavailable · " + str(exc)
                raise ValueError("Check webcam access on Linux") from exc
            self.live = True
            return True

    def frame(self, frame):
        with self.lock:
            if not self.live:
                return
            self._write(frame)

    def end(self):
        with self.lock:
            self.live = False
            if self.fd is not None:
                try:
                    self._standby()
                except OSError:
                    self._release()
                if not self.cfg.get("standby", True):
                    self._release()

    def close(self):
        self.closed.set()
        with self.lock:
            self._release()
