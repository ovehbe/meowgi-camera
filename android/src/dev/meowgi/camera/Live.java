package dev.meowgi.camera;

import android.media.*;
import android.os.*;
import android.util.Size;
import android.view.Surface;
import java.io.*;
import java.nio.ByteBuffer;
import java.util.concurrent.*;
import java.util.function.Consumer;

/** Keep codec output separate from network back pressure. Drop through the next keyframe. */
final class Live {
  final Link link;
  final ArrayBlockingQueue<byte[]> queue = new ArrayBlockingQueue<>(6);
  private MediaCodec codec;
  // Only this encoder may publish. Retired callbacks can still arrive after close.
  private volatile MediaCodec publishing;
  private final Object packets = new Object();
  private Surface input;
  private volatile boolean active;
  private boolean synced;
  private volatile Wire wire;
  private volatile Microphone voice;
  private final Link.Target destination;
  private volatile boolean wantsAudio;
  volatile String status = "Starting";
  private int rotation;
  private Size encoded;
  private final Handler main = new Handler(Looper.getMainLooper());
  private Handler render;
  private LensSurface adapter;
  private volatile Runnable firstFrame;
  private volatile boolean switching;
  // Annex B filler_data keeps the existing video lane alive while Camera2 hands off.
  private static final byte[] FILLER = {0, 0, 0, 1, 12, (byte) 0xff, (byte) 0x80};
  private HandlerThread encoder;
  private final Runnable failed;

  Live(Link app, Runnable onError) {
    this(app, onError, app.primary);
  }

  private Live(Link app, Runnable onError, Link.Target pc) {
    link = app;
    failed = onError;
    destination = pc;
    wantsAudio = Microphone.enabled(app, destination);
  }

  Surface prepare(Size size, int angle) throws Exception {
    rotation = angle;
    encoded = size;
    encoder = new HandlerThread("AVC drain");
    encoder.start();
    return createCodec();
  }

  private Surface createCodec() throws IOException {
    Size size = encoded;
    MediaFormat fmt = MediaFormat.createVideoFormat("video/avc", size.getWidth(), size.getHeight());
    fmt.setInteger(
        MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface);
    fmt.setInteger(MediaFormat.KEY_BIT_RATE, size.getHeight() >= 720 ? 3500000 : 1800000);
    fmt.setInteger(MediaFormat.KEY_FRAME_RATE, 30);
    fmt.setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1);
    if (Build.VERSION.SDK_INT >= 29) fmt.setInteger(MediaFormat.KEY_MAX_B_FRAMES, 0);
    codec = MediaCodec.createEncoderByType("video/avc");
    codec.setCallback(
        new MediaCodec.Callback() {
          // Parameter sets belong to one encoder only.
          private byte[] config;

          @Override
          public void onInputBufferAvailable(MediaCodec c, int n) {}

          @Override
          public void onError(MediaCodec c, MediaCodec.CodecException ex) {
            if (publishing == c) main.post(() -> { if (publishing == c) failed.run(); });
          }

          @Override
          public void onOutputFormatChanged(MediaCodec c, MediaFormat f) {
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            for (String k : new String[] {"csd-0", "csd-1"}) {
              ByteBuffer b = f.getByteBuffer(k);
              if (b != null) {
                byte[] part = new byte[b.remaining()];
                b.get(part);
                bytes.write(part, 0, part.length);
              }
            }
            if (bytes.size() > 0) config = bytes.toByteArray();
          }

          @Override
          public void onOutputBufferAvailable(MediaCodec c, int n, MediaCodec.BufferInfo info) {
            try {
              if (publishing != c || info.size == 0) return;
              ByteBuffer b = c.getOutputBuffer(n);
              if (b == null) return;
              byte[] packet = new byte[info.size];
              b.position(info.offset);
              b.get(packet);
              if ((info.flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0) {
                config = packet;
                return;
              }
              boolean key = (info.flags & MediaCodec.BUFFER_FLAG_KEY_FRAME) != 0;
              if (key && config != null) {
                byte[] full = new byte[config.length + packet.length];
                System.arraycopy(config, 0, full, 0, config.length);
                System.arraycopy(packet, 0, full, config.length, packet.length);
                packet = full;
              }
              synchronized (packets) {
                if (publishing != c) return;
                if (key && firstFrame != null) {
                  main.post(firstFrame);
                  firstFrame = null;
                }
                if (wire == null) return;
                if (key) synced = true;
                if (synced && !queue.offer(packet)) {
                  synced = false;
                  queue.clear();
                }
              }
            } catch (IllegalStateException ignored) {
            } finally {
              try {
                c.releaseOutputBuffer(n, false);
              } catch (IllegalStateException ignored) {
              }
            }
          }
        },
        new Handler(encoder.getLooper()));
    codec.configure(fmt, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE);
    input = codec.createInputSurface();
    return input;
  }

  void changingLens() {
    switching = true;
    synchronized (packets) {
      publishing = null;
      firstFrame = null;
      synced = false;
      queue.clear();
      queue.offer(FILLER);
    }
  }

  // Compatibility mode is the same direct Camera2 path as ending and starting
  // the webcam. Never redirect a live call to another paired computer.
  Live restart() {
    stop();
    Live replacement = new Live(link, failed, destination);
    replacement.switching = true;
    replacement.wantsAudio = wantsAudio;
    return replacement;
  }

  boolean running() {
    return active;
  }

  // A codec input must have one producer for its lifetime. Replacing a Camera2
  // producer with EGL on a running surface can corrupt the hardware buffer layout.
  void attach(Size size, int angle, Consumer<Surface> ready, Runnable fault) {
    int delta = (angle - rotation + 360) % 360;
    boolean direct = delta == 0 && size.equals(encoded);
    if (render == null) {
      HandlerThread worker = new HandlerThread("Webcam lens");
      worker.start();
      render = new Handler(worker.getLooper());
    }
    render.post(() -> {
      if (!active) return;
      try {
        releaseCodec();
        if (!active) return;
        Surface input = createCodec();
        if (!direct) adapter = new LensSurface();
        Surface target = direct ? input : adapter.connect(input, encoded, size, delta, render,
            () -> main.post(fault));
        main.post(() -> { if (active) ready.accept(target); });
      } catch (IOException | RuntimeException e) {
        android.util.Log.w("Meowgi", "Cannot start lens encoder", e);
        main.post(fault);
      }
    });
  }

  void resumeLens(Runnable done) {
    firstFrame = done;
  }

  void lensReady() {
    switching = false;
  }

  private void connected(Wire next) {
    synchronized (packets) {
      synced = false;
      queue.clear();
      wire = next;
      MediaCodec current = publishing;
      if (current == null) return;
      Bundle b = new Bundle();
      b.putInt(MediaCodec.PARAMETER_KEY_REQUEST_SYNC_FRAME, 0);
      try {
        current.setParameters(b);
      } catch (IllegalStateException ignored) {
        // The next periodic keyframe will start the decoder.
      }
    }
  }

  void start() {
    boolean reconnect = !active;
    publishing = codec;
    codec.start();
    if (!reconnect) return;
    active = true;
    link.network.execute(
        () -> {
          while (active) {
            Wire current = null;
            try {
              status = "Connecting";
              if (destination == null || destination != link.primary) break;
              current = destination.peer.open("live", rotation);
              if (!active) break;
              link.sockets.add(current);
              connected(current);
              while (active && link.primary == destination) {
                byte[] data = queue.poll(switching ? 350 : 2400, TimeUnit.MILLISECONDS);
                if (!active) break;
                if (data == null && switching) data = FILLER;
                if (data == null) throw new IOException("Waiting for frames");
                ScheduledFuture<?> timeout =
                    Wire.TIMEOUTS.schedule(current::close, 2, TimeUnit.SECONDS);
                try {
                  current.out.write(data);
                } finally {
                  timeout.cancel(false);
                }
                if (data != FILLER && !"On air".equals(status)) {
                  status = "On air";
                  synchronized (this) {
                    if (active && wantsAudio) startVoice();
                  }
                }
              }
            } catch (Exception e) {
              status = Link.shortError(e);
            } finally {
              synchronized (this) {
                wire = null;
                stopVoice();
              }
              if (current != null) {
                link.sockets.remove(current);
                current.close();
              }
            }
            if (active) SystemClock.sleep(1400);
          }
        });
  }

  String badge() {
    Microphone mic = voice;
    return (switching ? "Switching…" : status) + "  ·  " + (mic != null ? mic.status : wantsAudio ? "Mic waiting" : "Mic off");
  }

  synchronized void setAudio(boolean on) {
    wantsAudio = on;
    if (!on) stopVoice();
    else if (active && wire != null && "On air".equals(status)) startVoice();
  }

  private void startVoice() {
    if (voice == null && wire != null) {
      voice = new Microphone(link, destination, wire.liveId);
      link.network.execute(voice);
    }
  }

  private void stopVoice() {
    if (voice != null) voice.stop();
    voice = null;
  }

  void stop() {
    active = false;
    synchronized (this) { stopVoice(); }
    Wire w = wire;
    if (w != null) link.network.execute(w::close);
    synchronized (packets) {
      publishing = null;
      firstFrame = null;
      queue.clear();
      queue.offer(FILLER);
    }
    if (render == null) {
      releaseCodec();
      if (encoder != null) encoder.quitSafely();
    } else {
      render.post(() -> {
        releaseCodec();
        encoder.quitSafely();
        render.getLooper().quitSafely();
      });
    }
  }

  private void releaseCodec() {
    if (adapter != null) {
      adapter.close();
      adapter = null;
    }
    if (codec != null) {
      try {
        codec.stop();
      } catch (IllegalStateException ignored) {
      }
      codec.release();
      codec = null;
    }
    if (input != null) {
      input.release();
      input = null;
    }
  }
}
