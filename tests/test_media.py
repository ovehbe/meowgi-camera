"""Regression tests for an idle desktop with no phone or real camera."""
import struct
import time
import unittest
from unittest.mock import MagicMock, patch

from meowgi import webcam
from meowgi.audio import BLOCK, Microphone, SILENCE


class OutputTest(unittest.TestCase):
    def setUp(self):
        self.caps = 0x05200000  # 0.12.7 after the last plain-write client exits
        self.calls = []
        self.card = b"Meowgi Camera"
        self.legacy = self.enterContext(patch("meowgi.webcam.legacy_loopback", return_value=True))
        self.enterContext(patch("meowgi.webcam.os.open", return_value=123))
        self.close_fd = self.enterContext(patch("meowgi.webcam.os.close"))
        self.lock = self.enterContext(patch("meowgi.webcam.fcntl.flock"))
        self.enterContext(patch("meowgi.webcam.fcntl.ioctl", side_effect=self.ioctl))

    def ioctl(self, fd, op, data):
        self.assertEqual(fd, 123)
        self.calls.append(op)
        if op == webcam.QUERYCAP:
            struct.pack_into("16s32s", data, 0, b"v4l2 loopback", self.card)
            struct.pack_into("II", data, 84, self.caps | 0x80000000, self.caps)
        elif op in (webcam.STREAMON, webcam.STREAMOFF):
            self.assertEqual(data, struct.pack("I", 2))
            self.caps = 0x05200001 if op == webcam.STREAMON else 0x05200002
        else:
            self.assertEqual(op & 0xffff, 0x5605)
            self.assertEqual(struct.unpack_from("I", data)[0], 2)
            offset = struct.calcsize("@I0P")
            self.assertEqual(struct.unpack_from("II4s", data, offset), (1280, 720, b"YU12"))

    def test_legacy_lost_caps_and_reopen(self):
        for _ in range(2):
            writer = webcam.open_writer(webcam.DEFAULT)
            self.assertEqual(self.caps, 0x05200001)
            webcam.close_writer(*writer)
            self.assertEqual(self.caps, 0x05200002)
        self.assertEqual(self.calls.count(webcam.STREAMON), 2)
        self.assertEqual(self.calls.count(webcam.STREAMOFF), 2)
        self.assertEqual(self.close_fd.call_count, 2)

    def test_refuse_busy_foreign_and_unknown_devices(self):
        for caps, card in [(0x05200001, b"Meowgi Camera"), (0x05200000, b"DroidCam"),
                           (0x05200000, b"USB Camera"), (0, b"Meowgi Camera")]:
            self.caps, self.card = caps, card
            self.calls.clear()
            with self.assertRaises(OSError):
                webcam.open_writer(webcam.DEFAULT)
            self.assertEqual(self.calls, [webcam.QUERYCAP])
        self.lock.side_effect = BlockingIOError()
        self.calls.clear()
        with self.assertRaises(BlockingIOError):
            webcam.open_writer(webcam.DEFAULT)
        self.assertEqual(self.calls, [])
        self.assertEqual(self.close_fd.call_count, 5)

    def test_modern_write_path(self):
        self.legacy.return_value = False
        with self.assertRaises(OSError):
            webcam.open_writer(webcam.DEFAULT)
        self.caps |= 2
        webcam.close_writer(*webcam.open_writer(webcam.DEFAULT))
        self.assertNotIn(webcam.STREAMON, self.calls)
        self.assertNotIn(webcam.STREAMOFF, self.calls)


class SoundTest(unittest.TestCase):
    def setUp(self):
        self.create = self.enterContext(patch("meowgi.audio.Source"))
        self.mic = Microphone({}, default_standby=True)
        self.addCleanup(self.mic.close)

    def wait(self, test):
        until = time.monotonic() + 3
        while not test():
            if time.monotonic() >= until:
                self.fail("Timeout waiting for virtual microphone")
            time.sleep(0.01)

    def test_muted_disconnect_stale_session_and_opt_out(self):
        src = self.create.return_value
        self.mic.start()
        self.wait(lambda: src.push.called)
        src.push.assert_called_with(SILENCE)
        self.mic.attach("first")
        self.assertTrue(self.mic.push("first", b"x" * BLOCK))
        self.mic.silence("first", end=True)
        self.wait(lambda: src.push.call_args.args[0] == SILENCE)
        self.mic.attach("second")
        self.mic.silence("first", end=True)
        with self.assertRaises(ValueError):
            self.mic.push("first", b"y" * BLOCK)
        self.assertTrue(self.mic.push("second", b"z" * BLOCK))
        self.mic.cfg["mic_standby"] = False
        self.mic.silence("second")
        self.wait(lambda: src.push.call_args.args[0] == SILENCE)
        src.close.assert_not_called()
        self.mic.silence("second", end=True)
        self.wait(lambda: src.close.called)
        self.create.assert_called_once()
        src.close.assert_called_once()

    def test_recover_audio_service_and_block_disabled(self):
        dead, replacement = MagicMock(), MagicMock()
        dead.push.side_effect = BrokenPipeError()
        self.create.side_effect = [dead, replacement]
        self.mic.start()
        self.wait(lambda: replacement.push.called)
        dead.close.assert_called_once()
        replacement.push.assert_called_with(SILENCE)
        self.mic.cfg["allow_audio"] = False
        self.mic.start()
        self.wait(lambda: replacement.close.called)
        with self.assertRaises(ValueError):
            self.mic.attach("no-audio")
        self.assertEqual(self.mic.detail(), "Disabled")

    def test_photo_only_stays_quiet(self):
        photos = Microphone({})
        self.addCleanup(photos.close)
        photos.start()
        self.assertFalse(photos.wanted())
        self.assertFalse(photos.standby())
        self.create.assert_not_called()
