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
  private Surface input;
  private volatile boolean active, synced;
  private volatile Wire wire;
  private volatile Microphone voice;
  private final Link.Target destination;
  private volatile boolean wantsAudio;
  private volatile byte[] config;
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
    link = app;
    failed = onError;
    destination = app.primary;
    wantsAudio = Microphone.enabled(app, destination);
  }

  Surface prepare(Size size, int angle) throws Exception {
    rotation = angle;
    encoded = size;
    MediaFormat fmt = MediaFormat.createVideoFormat("video/avc", size.getWidth(), size.getHeight());
    fmt.setInteger(
        MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface);
    fmt.setInteger(MediaFormat.KEY_BIT_RATE, size.getHeight() >= 720 ? 3500000 : 1800000);
    fmt.setInteger(MediaFormat.KEY_FRAME_RATE, 30);
    fmt.setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1);
    if (Build.VERSION.SDK_INT >= 29) fmt.setInteger(MediaFormat.KEY_MAX_B_FRAMES, 0);
    codec = MediaCodec.createEncoderByType("video/avc");
    encoder = new HandlerThread("AVC drain");
    encoder.start();
    codec.setCallback(
        new MediaCodec.Callback() {
          @Override
          public void onInputBufferAvailable(MediaCodec c, int n) {}

          @Override
          public void onError(MediaCodec c, MediaCodec.CodecException ex) {
            if (active) main.post(() -> { if (active) failed.run(); });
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
              if (!active || info.size == 0) return;
              ByteBuffer b = c.getOutputBuffer(n);
              if (b == null) return;
              byte[] packet = new byte[info.size];
              b.position(info.offset);
              b.get(packet);
              if ((info.flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0) {
                config = packet;
                return;
              }
              Runnable resumed = firstFrame;
              if (resumed != null) {
                firstFrame = null;
                main.post(resumed);
              }
              if (wire == null) return;
              if ((info.flags & MediaCodec.BUFFER_FLAG_KEY_FRAME) != 0) {
                if (config != null) {
                  byte[] full = new byte[config.length + packet.length];
                  System.arraycopy(config, 0, full, 0, config.length);
                  System.arraycopy(packet, 0, full, config.length, packet.length);
                  packet = full;
                }
                synced = true;
              }
              if (synced && !queue.offer(packet)) {
                synced = false;
                queue.clear();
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
    firstFrame = null;
    queue.clear();
    queue.offer(FILLER);
  }

  // Reuse the direct camera -> codec path when both lenses agree. Otherwise one GL
  // pass preserves the original stream format without a CPU readback or a new socket.
  void attach(Size size, int angle, Consumer<Surface> ready, Runnable fault) {
    int delta = (angle - rotation + 360) % 360;
    boolean direct = delta == 0 && size.equals(encoded);
    if (render == null && direct) {
      ready.accept(input);
      return;
    }
    if (render == null) {
      HandlerThread worker = new HandlerThread("Webcam lens");
      worker.start();
      render = new Handler(worker.getLooper());
    }
    render.post(() -> {
      if (adapter != null) adapter.close();
      adapter = null;
      if (!active) return;
      try {
        if (!direct) adapter = new LensSurface();
        Surface target = direct ? input : adapter.connect(input, encoded, size, delta, render,
            () -> main.post(fault));
        main.post(() -> { if (active) ready.accept(target); });
      } catch (RuntimeException e) {
        android.util.Log.w("Meowgi", "Lens adapter failed", e);
        main.post(fault);
      }
    });
  }

  void resumeLens(Runnable done) {
    firstFrame = done;
    syncFrame();
  }

  void lensReady() {
    switching = false;
  }

  private void syncFrame() {
    Bundle b = new Bundle();
    b.putInt(MediaCodec.PARAMETER_KEY_REQUEST_SYNC_FRAME, 0);
    codec.setParameters(b);
  }

  void start() {
    active = true;
    codec.start();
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
              synced = false;
              queue.clear();
              wire = current;
              syncFrame();
              while (active && link.primary == destination) {
                byte[] data = queue.poll(switching ? 350 : 2400, TimeUnit.MILLISECONDS);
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
    firstFrame = null;
    if (render == null) releaseCodec();
    else render.post(() -> {
      if (adapter != null) adapter.close();
      releaseCodec();
      render.getLooper().quitSafely();
    });
  }

  private void releaseCodec() {
    if (codec != null) {
      try {
        codec.stop();
      } catch (Exception ignored) {
      }
      codec.release();
    }
    if (input != null) input.release();
    if (encoder != null) encoder.quitSafely();
  }
}
