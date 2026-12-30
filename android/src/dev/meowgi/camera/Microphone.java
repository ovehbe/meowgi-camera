package dev.meowgi.camera;

import android.Manifest;
import android.content.pm.PackageManager;
import android.media.AudioFormat;
import android.media.AudioRecord;
import android.media.MediaRecorder;
import android.os.Process;
import android.os.SystemClock;
import java.io.IOException;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

/** One foreground webcam, one pinned primary and one short-lived live session. */
final class Microphone implements Runnable {
  private static final int RATE = 48000;
  private static final int CHUNK = RATE / 50 * 2; // mono signed PCM16, 20 ms
  private final Link app;
  private final Link.Target pc;
  private final String session;
  private volatile boolean active = true;
  private volatile Wire socket;
  volatile String status = "Mic starting";

  Microphone(Link app, Link.Target pc, String session) {
    this.app = app;
    this.pc = pc;
    this.session = session;
  }

  static boolean allowed(Link app) {
    return app.checkSelfPermission(Manifest.permission.RECORD_AUDIO)
        == PackageManager.PERMISSION_GRANTED;
  }

  static boolean enabled(Link app, Link.Target pc) {
    return pc != null && allowed(app) && app.prefs.getBoolean("mic." + pc.peer.pin, false);
  }

  void stop() {
    active = false;
    Wire w = socket;
    if (w != null) app.network.execute(w::close);
  }

  private boolean wanted() {
    return active && pc == app.primary && !pc.stopped;
  }

  private static AudioRecord recorder() throws IOException {
    int mono = AudioFormat.CHANNEL_IN_MONO;
    int format = AudioFormat.ENCODING_PCM_16BIT;
    int minimum = AudioRecord.getMinBufferSize(RATE, mono, format);
    if (minimum <= 0) throw new IOException("Mic unsupported");
    for (int input : new int[] {MediaRecorder.AudioSource.VOICE_COMMUNICATION, MediaRecorder.AudioSource.MIC}) {
      AudioRecord r = null;
      try {
        r = new AudioRecord(input, RATE, mono, format, Math.max(minimum * 2, CHUNK * 4));
        if (r.getState() == AudioRecord.STATE_INITIALIZED) {
          r.startRecording();
          if (r.getRecordingState() == AudioRecord.RECORDSTATE_RECORDING) return r;
        }
      } catch (IllegalArgumentException | IllegalStateException ignored) {
      }
      if (r != null) r.release();
    }
    throw new IOException("Mic busy");
  }

  @Override
  public void run() {
    if (session.isEmpty()) {
      status = "Update Linux for mic";
      return;
    }
    Process.setThreadPriority(Process.THREAD_PRIORITY_AUDIO);
    try {
      while (wanted()) {
        if (!enabled(app, pc)) {
          status = "Mic off";
          return;
        }
        AudioRecord audio = null;
        try (Wire w = pc.peer.open("mic", 0, session)) {
          socket = w;
          app.sockets.add(w);
          if (!wanted()) return;
          // Open the sensor only after Linux has accepted the matching live session.
          audio = recorder();
          byte[] block = new byte[CHUNK];
          while (wanted()) {
            int n = audio.read(block, 0, block.length, AudioRecord.READ_BLOCKING);
            if (n != CHUNK) throw new IOException("Mic interrupted");
            if (!wanted()) break;
            ScheduledFuture<?> timeout = Wire.TIMEOUTS.schedule(w::close, 1, TimeUnit.SECONDS);
            try {
              w.out.write(block);
              status = "MIC ON";
            } finally {
              timeout.cancel(false);
            }
          }
        } catch (SecurityException e) {
          status = "Mic permission";
          return;
        } catch (Exception e) {
          String detail = e.getMessage();
          status = detail != null && detail.startsWith("Mic ") && detail.length() <= 29
              ? detail : "Mic reconnecting";
        } finally {
          if (audio != null) audio.release();
          if (socket != null) app.sockets.remove(socket);
          socket = null;
        }
        if (wanted()) SystemClock.sleep(1800);
      }
    } finally {
      Process.setThreadPriority(Process.THREAD_PRIORITY_DEFAULT);
    }
  }
}
