"""Only for a disposable Ubuntu runner with an isolated sound server and loopback.

Use Chrome's local media API with permission prompts auto-accepted for this test.
All camera frames come from the installed loopback. No synthetic browser devices.
"""
import array
from concurrent.futures import ThreadPoolExecutor
import http.server
import json
import math
import os
from pathlib import Path
import queue
import shutil
import subprocess
import tempfile
import threading
import time

from meowgi.audio import SOURCE, pactl
from meowgi.webcam import (
    CAP_CAPTURE, CAP_OUTPUT, SIZE, capabilities, close_writer, legacy_loopback,
    open_writer, set_format, standby_frame,
)
from test_receiver import ReceiverTest


PAGE = b"""<!doctype html><video muted playsinline></video><script>
(async function(){
  const done = value => fetch('/result',{method:'POST',body:JSON.stringify(value)});
  try {
    const media = navigator.mediaDevices;
    const probe = await media.getUserMedia({audio:true,video:true});
    const devices = await media.enumerateDevices();
    const names = devices.map(d => d.label);
    probe.getTracks().forEach(t=>t.stop());
    const id = (kind, name) => {
      const match = devices.find(d => d.kind == kind && d.label.includes(name));
      if(!match) throw Error('Missing ' + name + ' in ' + names.join(' / '));
      return {deviceId:{exact:match.deviceId}};
    };
    const stream = await media.getUserMedia({
      video:id('videoinput','Meowgi Camera'),
      audio:{...id('audioinput','Meowgi Microphone'),echoCancellation:false,
             autoGainControl:false,noiseSuppression:false}});
    const video = document.querySelector('video');
    video.srcObject=stream;
    await video.play();
    if (location.hash === '#flip') {
      const tracks = stream.getTracks();
      const start = video.currentTime;
      await fetch('/switch', {method:'POST'});
      const after = video.currentTime;
      for(let i=0;i<70 && video.currentTime<=after;i++)
        await new Promise(r=>setTimeout(r,100));
      await done({tracks:tracks.map(t=>t.label),width:video.videoWidth,height:video.videoHeight,
                  seconds:video.currentTime,advanced:after>start && video.currentTime>after,
                  retained:tracks.length===2 && tracks.every(t=>t.readyState==='live'
                     && stream.getTrackById(t.id)===t)});
      stream.getTracks().forEach(t=>t.stop());
      return;
    }
    const ctx = new AudioContext();
    await ctx.resume();
    const input=ctx.createMediaStreamSource(stream), meter=ctx.createAnalyser();
    input.connect(meter);
    const samples=new Float32Array(meter.fftSize);
    let max=0;
    for(let n=0;n<60;n++){
      await new Promise(r=>setTimeout(r,50));
      meter.getFloatTimeDomainData(samples);
      max=Math.max(max,...samples.map(Math.abs));
      if(max>0.02 && video.videoWidth && video.currentTime>0.25) break;
    }
    const result={tracks:stream.getTracks().map(t=>t.label),level:max,
                  width:video.videoWidth,height:video.videoHeight,seconds:video.currentTime};
    stream.getTracks().forEach(t=>t.stop());
    await ctx.close();
    await done(result);
  }catch(e){await done({error:String(e)});}
})();
</script>"""


def check_chrome(profile, switch=None, silent=False):
    finished = threading.Event()
    results = queue.Queue()

    class Page(http.server.BaseHTTPRequestHandler):
        def do_GET(self):
            self.send_response(200)
            self.send_header("Content-Type", "text/html")
            self.end_headers()
            self.wfile.write(PAGE)

        def do_POST(self):
            if self.path == "/switch":
                results.put("switch")
                finished.wait(80)
                self.send_response(204)
                self.end_headers()
                return
            size = int(self.headers["Content-Length"])
            results.put(json.loads(self.rfile.read(min(size, 8192))))
            self.send_response(204)
            self.end_headers()

    chrome = shutil.which("google-chrome") or shutil.which("chromium")
    assert chrome
    with http.server.HTTPServer(("127.0.0.1", 0), Page) as server:
        threading.Thread(target=server.serve_forever, daemon=True).start()
        with open("build/chrome.log", "w") as log, subprocess.Popen([
            chrome, "--headless=new", "--use-fake-ui-for-media-stream", "--no-first-run",
            "--disable-background-networking", "--disable-gpu", "--disable-dev-shm-usage",
            "--autoplay-policy=no-user-gesture-required", "--user-data-dir=" + str(profile),
            "http://127.0.0.1:%d/" % server.server_port + ("#flip" if switch else ""),
        ], stderr=log) as browser:
            try:
                result = results.get(timeout=30)
                if switch:
                    assert result == "switch", result
                    switch()
                    finished.set()
                    result = results.get(timeout=20)
                print("Chrome", result, flush=True)
                assert result.get("width") == 1280 and result.get("height") == 720
                assert result["seconds"] > 0
                if switch:
                    assert result["retained"] and result["advanced"]
                elif silent:
                    assert result["level"] < 0.001
                else:
                    assert result["level"] > 0.02
            except Exception:
                print(Path("build/chrome.log").read_text()[-2000:])
                raise
            finally:
                finished.set()
                browser.terminate()
                server.shutdown()
                browser.wait(timeout=10)


def sources():
    return pactl("list", "short", "sources")


def mic_ids():
    return [row.split()[0] for row in sources().splitlines()
            if row.split()[1].startswith(SOURCE)]


def check_loopback(path):
    # On this disposable runner, reproduce a pre-0.4.8 plain-write exit.
    # Some distributions already fixed the kernel side. Check both paths.
    if legacy_loopback(path):
        fd = os.open(path, os.O_RDWR | os.O_NONBLOCK | os.O_NOFOLLOW)
        try:
            if capabilities(fd) & CAP_OUTPUT:
                set_format(fd)
                assert os.write(fd, standby_frame()) == SIZE
        finally:
            os.close(fd)
        with open(path, "r+b", buffering=0) as probe:
            print("Device caps after legacy writer exit:", hex(capabilities(probe)), flush=True)
    for _ in range(2):
        fd, streaming = open_writer(path)
        try:
            assert os.write(fd, standby_frame()) == SIZE
            assert capabilities(fd) & CAP_CAPTURE
        finally:
            close_writer(fd, streaming)
        with open(path, "r+b", buffering=0) as probe:
            assert capabilities(probe) & CAP_OUTPUT
    print("PASS: loopback opened twice without a driver reload", flush=True)


def wait(test, timeout=6):
    deadline = time.monotonic() + timeout
    while not test():
        if time.monotonic() > deadline:
            raise TimeoutError("Timeout waiting for webcam or microphone")
        time.sleep(.1)


def test():
    assert os.environ["GITHUB_ACTIONS"] == "true"
    client = ReceiverTest()
    client.setUp()
    pc = client.r
    check_loopback(os.environ["MEOWGI_TEST_CAMERA"])
    pc.standby()
    stop = threading.Event()
    try:
        wait(lambda: pc.camera.ready and pc.microphone.source and mic_ids())
        initial = mic_ids()
        assert len(initial) == 1 and not pc.online and pc.voice is None
        def read_frame():
            return subprocess.check_output([
                "ffmpeg", "-v", "error", "-f", "v4l2", "-i", pc.camera.ready,
                "-frames:v", "1", "-c:v", "copy", "-f", "rawvideo", "-",
            ], timeout=8)[:SIZE]
        idle = read_frame()
        assert idle == standby_frame()
        with tempfile.TemporaryDirectory(ignore_cleanup_errors=True) as tmp:
            check_chrome(Path(tmp), silent=True)
        print("PASS: Chrome opened standby video and silent mic without a phone", flush=True)
        live, reply = client.connect("live", rotation=0)
        assert reply["ok"], reply
        with subprocess.Popen([
            "ffmpeg", "-v", "error", "-re", "-f", "lavfi", "-i", "testsrc2=s=640x480:r=25",
            "-c:v", "libx264", "-threads", "1", "-preset", "ultrafast", "-tune", "zerolatency",
            "-f", "h264", "-",
        ], stdout=subprocess.PIPE) as video, ThreadPoolExecutor(max_workers=2) as sender:
            def frames():
                while not stop.is_set():
                    packet = video.stdout.read1(32768)
                    if not packet:
                        return
                    live.sendall(packet)

            def audio():
                samples = array.array("h", [int(math.sin(i*math.pi/48)*10000) for i in range(960)])
                next_block = time.monotonic()
                while not stop.is_set():
                    mic.sendall(samples.tobytes())
                    next_block += .020
                    stop.wait(max(0, next_block - time.monotonic()))

            try:
                frame_task = sender.submit(frames)
                assert mic_ids() == initial
                mic, ack = client.connect("mic", stream=reply["stream"])
                assert ack["ok"], ack
                audio_task = sender.submit(audio)
                wait(lambda: SOURCE in sources() and pc.voice.active)
                print(sources(), flush=True)
                print(pactl("list","short","modules").split("module-pipe-source")[-1][:220],flush=True)
                time.sleep(1)
                assert read_frame() != idle
                with tempfile.TemporaryDirectory(ignore_cleanup_errors=True) as tmp:
                    check_chrome(Path(tmp))
                print("PASS: Chrome received video and non-silent microphone samples via TLS", flush=True)

                def disconnect():
                    stop.set()
                    # A read or TLS write may still be in flight. Finish both
                    # senders and propagate any errors before closing sockets.
                    frame_task.result(timeout=6)
                    audio_task.result(timeout=6)
                    mic.close()
                    wait(lambda: not pc.voice.active)
                    assert mic_ids() == initial
                    live.close()
                    wait(lambda: not pc.live and not pc.camera.live)
                    assert mic_ids() == initial

                with tempfile.TemporaryDirectory(ignore_cleanup_errors=True) as tmp:
                    check_chrome(Path(tmp), switch=disconnect)
                print("PASS: Chrome kept both tracks through phone disconnect", flush=True)
            finally:
                stop.set()
                # Disconnect has stopped reading the synthetic H.264 pipe.
                # FFmpeg cannot flush a full pipe on SIGTERM. This disposable
                # generator has no recording or output file to finalize.
                video.kill()
                video.wait(timeout=4)
        assert read_frame() == idle
        with tempfile.TemporaryDirectory(ignore_cleanup_errors=True) as tmp:
            check_chrome(Path(tmp), silent=True)
        assert mic_ids() == initial
        # Simulate the audio service losing a module. Only unload our test input.
        source = pc.microphone.source
        assert source._owner() == source.module
        pactl("unload-module", source.module)
        wait(lambda: pc.microphone.source not in (None, source) and len(mic_ids()) == 1)
        print("PASS: silent after disconnect, automatic mic recovery without duplicates", flush=True)
    finally:
        pc.close_media()
        client.doCleanups()
    wait(lambda: not mic_ids())
    print("PASS: clean microphone removal on receiver quit", flush=True)


if __name__ == "__main__":
    test()
