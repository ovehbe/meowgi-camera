import hashlib
from pathlib import Path
import secrets
import socket
import ssl
import subprocess
import tempfile
import time
import unittest
import uuid
from unittest.mock import patch
from meowgi.server import Receiver, send, recv, ffmpeg


class Spy:
    def __init__(self):
        self.operations = []

    def focus(self):
        return 444

    def deliver(self, *args):
        self.operations.append(args)
        return "Copied"


class ReceiverTest(unittest.TestCase):
    def setUp(self):
        d = tempfile.TemporaryDirectory()
        self.addCleanup(d.cleanup)
        self.root = Path(d.name)
        self.desktop = Spy()
        self.r = Receiver(self.root / "settings", self.desktop, self.root / "library")
        self.port = self.r.start("127.0.0.1", 0)
        self.addCleanup(self.r.listener.close)
        self.addCleanup(self.r.store.db.close)
        self.dev = uuid.uuid4().hex
        self.token = ""
        self.image = b"\xff\xd8\xff" + secrets.token_bytes(155599) + b"\xff\xd9"
        self.code = self.r.open_pairing()
        conn, data = self.connect("pair", code=self.code)
        self.token = data["token"]
        conn.close()

    def connect(self, lane, **fields):
        context = ssl.SSLContext(ssl.PROTOCOL_TLS_CLIENT)
        context.check_hostname = False
        context.verify_mode = ssl.CERT_NONE
        s = context.wrap_socket(socket.create_connection(("127.0.0.1", self.port), timeout=5))
        self.addCleanup(s.close)
        self.assertEqual(hashlib.sha256(s.getpeercert(True)).hexdigest(), self.r.pin)
        send(s, v=1, device=self.dev, lane=lane, token=self.token, **fields)
        return s, recv(s)

    def meta(self, **values):
        data = dict(
            op="put",
            id=uuid.uuid4().hex,
            seq=0,
            session="",
            taken=1785654321456,
            ext="jpg",
            sha=hashlib.sha256(self.image).hexdigest(),
            size=len(self.image),
        )
        data.update(values)
        return data

    def put(self, m, data=None):
        s, result = self.connect("photo")
        self.assertTrue(result["ok"])
        send(s, **m)
        result = recv(s)
        if "offset" in result:
            s.sendall((data or self.image)[result["offset"] :])
            return result["offset"], recv(s)
        return None, result

    def test_two_phones_online_same_session_name(self):
        from concurrent.futures import ThreadPoolExecutor
        from meowgi.api import API
        first = self.dev
        control1, _ = self.connect("control")
        lane1, _ = self.connect("photo")
        self.dev = uuid.uuid4().hex
        _, identity = self.connect("pair", code=self.r.open_pairing(), name="F22 Pro")
        self.token = identity["token"]
        self.assertTrue(identity["computer"])
        control2, _ = self.connect("control")
        lane2, _ = self.connect("photo")
        api = API(self.r, None)
        status = api.run({"op": "status"})
        self.assertEqual(set(status["connected"]), {first, self.dev})
        self.assertNotIn(self.token, str(status))
        session = uuid.uuid4().hex

        def submit(lane):
            m = self.meta(session=session, seq=1, stamp="2026-12-30_15-00-00")
            send(lane, **m)
            self.assertEqual(recv(lane)["offset"], 0)
            lane.sendall(self.image)
            self.assertEqual(recv(lane)["stored"], m["id"])
            return m["id"]

        with ThreadPoolExecutor(2) as pool:
            one, two = list(pool.map(submit, [lane1, lane2]))
        self.assertEqual([v["id"] for v in api.run({"op":"recent", "device": first})], [one])
        self.assertEqual([v["id"] for v in self.r.store.items(device=self.dev)], [two])
        self.assertEqual(len({v["folder"] for v in self.r.store.groups()}), 2)
        self.r.forget(first)
        send(control2, op="ping", pending=0)
        self.assertTrue(recv(control2)["ok"])
        self.assertIn(self.dev, api.run({"op":"status"})["connected"])

    def test_single_use_code_wrong_token_and_forget(self):
        self.assertFalse(self.connect("pair", code=self.code)[1]["ok"])
        good = self.token
        self.token = "bad"
        self.assertFalse(self.connect("control")[1]["ok"])
        self.token = good
        self.assertNotIn(good, self.r.config.read_text())
        self.r.forget(self.dev)
        self.assertFalse(self.connect("photo")[1]["ok"])

    def test_resume_delivery_and_dedup(self):
        m = self.meta()
        s, _ = self.connect("photo")
        send(s, **m)
        self.assertEqual(recv(s)["offset"], 0)
        s.sendall(self.image[:90210])
        s.close()
        for _ in range(200):
            if not self.r.store.busy:
                break
            time.sleep(0.01)
        self.assertEqual(self.r.store.items(), [])
        self.assertFalse(list(self.r.store.root.glob("*.jpg")))
        offset, ack = self.put(m)
        self.assertGreater(offset, 0)
        self.assertEqual(ack["sha"], m["sha"])
        self.assertEqual(self.put(m)[0], None)
        self.assertEqual(len(self.r.store.items()), 1)
        self.assertEqual(self.desktop.operations, [])
        path = Path(self.r.store.items()[0]["path"])
        self.assertEqual(self.image, path.read_bytes())
        self.assertAlmostEqual(path.stat().st_mtime, m["taken"] / 1000, places=3)
        self.assertFalse(self.put({**m, "sha": "0" * 64})[1]["ok"])
        self.assertEqual(self.image, path.read_bytes())

    def test_integrity_and_no_traversal(self):
        bad = self.meta()
        self.assertFalse(self.put(bad, b"x" * len(self.image))[1]["ok"])
        self.assertFalse(self.put(self.meta(id="../name"))[1]["ok"])
        self.assertFalse(self.put(self.meta(session=self.dev, stamp="../etc", seq=1))[1]["ok"])
        self.assertEqual(self.r.store.items(), [])
        self.assertTrue(self.put(bad)[1]["ok"])

    def test_fresh_ticket_stale_ticket_duplicate(self):
        s, _ = self.connect("control")

        def prepare():
            m = self.meta()
            send(s, op="arm", id=m["id"], action="paste")
            m["ticket"] = recv(s)["ticket"]
            return m

        stale = prepare()
        arm = self.r.arms[self.dev, stale["id"]]
        self.r.arms[self.dev, stale["id"]] = (s, 0, *arm[2:])
        self.assertEqual(self.put(stale)[1]["result"], "Stored")
        live = prepare()
        self.assertTrue(self.put(live)[1]["ok"])
        self.put(live)
        self.assertEqual(len(self.desktop.operations), 1)
        self.assertEqual(self.desktop.operations[0][1], 444)

    def test_group_order_and_receiver_restart(self):
        sid = uuid.uuid4().hex
        for number in [2, 1]:
            self.assertTrue(
                self.put(self.meta(seq=number, session=sid, stamp="2026-12-30_14-32-08"))[1]["ok"]
            )
            self.r.store.root = self.root / "new"
        second = Receiver(self.root / "settings", self.desktop, self.root / "new")
        self.addCleanup(second.store.db.close)
        self.assertEqual(second.pin, self.r.pin)
        rows = second.store.items(session=sid, device=self.dev)
        self.assertEqual([Path(i["path"]).name for i in rows], ["001.jpg", "002.jpg"])
        self.assertEqual(Path(rows[1]["path"]).parent, Path(rows[0]["path"]).parent)
        self.assertEqual(second.store.groups()[0]["n"], 2)

    def test_video_in_progress_allows_photo(self):
        video = b"\x00\x00\x00\x20ftyp" + secrets.token_bytes(450000)
        m = self.meta(ext="mp4", sha=hashlib.sha256(video).hexdigest(), size=len(video))
        s, _ = self.connect("video")
        send(s, **m)
        self.assertEqual(recv(s)["offset"], 0)
        s.sendall(video[:24000])
        self.assertTrue(self.put(self.meta())[1]["ok"])
        self.assertEqual(len(self.r.store.items()), 1)
        s.sendall(video[24000:])
        self.assertTrue(recv(s)["ok"])
        self.assertEqual(len(self.r.store.items()), 2)

    def test_missing_camera_does_not_report_success(self):
        self.r.cfg["camera"] = "/dev/video982347"
        self.assertFalse(self.connect("live", rotation=0)[1]["ok"])
        self.assertEqual(self.r.live, "")

    def test_decode_live_path(self):
        # Replace only the unavailable V4L2 sink with raw output; keep real H.264, TLS and rotation.
        video = subprocess.check_output(
            [
                "ffmpeg",
                "-v",
                "error",
                "-f",
                "lavfi",
                "-i",
                "testsrc2=s=320x240:r=15:d=1",
                "-c:v",
                "libx264",
                "-threads",
                "1",
                "-tune",
                "zerolatency",
                "-f",
                "h264",
                "-",
            ]
        )
        output = self.root / "output.yuv"
        command = ffmpeg(90, "/dev/video42")
        self.r.cfg["manual_camera"] = True
        self.assertIn("transpose=clock,format=yuv420p", command)
        self.assertRaises(ValueError, ffmpeg, 0, "/etc/hosts")
        with (
            patch.object(Path, "is_char_device", return_value=True),
            patch("meowgi.server.ffmpeg", return_value=command[:-2] + ["rawvideo", str(output)]),
        ):
            s, r = self.connect("live", rotation=90)
            self.assertTrue(r["ok"])
            s.sendall(video)
            for _ in range(100):
                if output.exists() and output.stat().st_size >= 320 * 240 * 3 // 2:
                    break
                time.sleep(0.03)
            self.assertGreaterEqual(output.stat().st_size, 320 * 240 * 3 // 2)
            s.close()
            for _ in range(100):
                if not self.r.live:
                    break
                time.sleep(0.01)
            self.assertFalse(self.r.live)

    def test_mic_requires_current_session_and_stops_on_forget(self):
        from meowgi.audio import Voice, BLOCK
        self.assertFalse(self.connect("mic", stream="no-video")[1]["ok"])
        self.r.cfg["mic_standby"] = False
        voice = self.r.voice = Voice(self.dev, self.r.microphone)
        self.addCleanup(self.r.close_media)
        with patch("meowgi.audio.Source") as source:
            self.assertFalse(self.connect("mic", stream="stale")[1]["ok"])
            voice.device = uuid.uuid4().hex
            self.assertFalse(self.connect("mic", stream=voice.id)[1]["ok"])
            voice.device = self.dev
            self.r.cfg["allow_audio"] = False
            self.assertFalse(self.connect("mic", stream=voice.id)[1]["ok"])
            source.assert_not_called()
            self.r.cfg["allow_audio"] = True
            mic, ack = self.connect("mic", stream=voice.id)
            self.assertTrue(ack["ok"])
            self.assertFalse(self.connect("mic", stream=voice.id)[1]["ok"])
            mic.sendall(b"ab" * (BLOCK // 2))
            for _ in range(100):
                if voice.active:
                    break
                time.sleep(.01)
            self.assertTrue(voice.active)
            self.assertEqual(voice.samples, 960)
            self.r.forget(self.dev)
            for _ in range(100):
                if not voice.active:
                    break
                time.sleep(.01)
            self.assertFalse(voice.active)
            voice.close()
            self.r.microphone.close()
            source.return_value.close.assert_called_once()

    def test_standby_card_and_fixed_decoder(self):
        from meowgi.webcam import CameraOutput, SIZE, standby_frame
        idle = standby_frame()
        self.assertEqual(len(idle), SIZE)
        command = ffmpeg(90, "/dev/video42", True)
        movie = subprocess.check_output([
            "ffmpeg", "-v", "error", "-f", "lavfi", "-i", "testsrc2=s=320x240:r=10:d=0.4",
            "-c:v", "libx264", "-threads", "1", "-tune", "zerolatency", "-f", "h264", "-",
        ])
        raw = subprocess.check_output(command, input=movie)
        self.assertEqual(len(raw), 4 * SIZE)
        output = CameraOutput(self.r.cfg)
        with patch("meowgi.webcam.label", return_value="Meowgi Camera"), \
             patch("meowgi.webcam.open_writer", return_value=(12345, False)) as opened, \
             patch("meowgi.webcam.os.write", return_value=SIZE) as sent, \
             patch("meowgi.webcam.os.close"):
            output.card = idle
            self.assertTrue(output.begin("/dev/video42"))
            output.frame(raw[:SIZE])
            self.assertEqual(sent.call_args.args[1], raw[:SIZE])
            output.end()
            self.assertEqual(sent.call_args.args[1], idle)
            output.close()
            opened.assert_called_once()

    def test_camera_auto_does_not_take_other_devices(self):
        with patch("meowgi.webcam.discover",
                   return_value="/dev/video44"):
            self.assertEqual(self.r.camera.path(), "/dev/video44")
            self.r.cfg["manual_camera"] = True
            self.assertEqual(self.r.camera.path(), "/dev/video42")
            self.r.cfg["manual_camera"] = False
            with patch("meowgi.webcam.label", return_value="DroidCam"):
                with self.assertRaises(ValueError):
                    self.r.camera.begin("/dev/video42")
