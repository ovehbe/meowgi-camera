package dev.meowgi.camera;

import android.graphics.*;
import android.hardware.camera2.*;
import android.hardware.camera2.params.*;
import android.media.*;
import android.os.*;
import android.util.*;
import android.view.*;
import android.widget.FrameLayout;
import java.io.*;
import java.nio.ByteBuffer;
import java.util.*;

final class Camera {
  private final MainActivity ui;
  private final Link link;
  private final CameraManager manager;
  private final Handler main = new Handler(Looper.getMainLooper());
  private CameraCharacteristics info;
  private CameraDevice device, closing;
  private int previousLens, transition;
  private boolean switching;
  private CameraCaptureSession session;
  private ImageReader jpeg;
  private Surface preview, extra;
  private MediaRecorder recorder;
  private Live live;
  private Spool.Item still, movie;
  private boolean recording, changing, opening, front;
  private int epoch, configId, index, orientation, ev;
  private long started;
  private String[] ids;
  private float maxZoom = 1;
  private int af = -1;
  private Size photo, view;
  private Range<Integer> limits;
  boolean torch, document;
  float zoom = 1;
  String state = "Opening camera";

  Camera(MainActivity activity, Link a) {
    ui = activity;
    link = a;
    manager = activity.getSystemService(CameraManager.class);
    document = link.prefs.getBoolean("document", false);
  }

  void orientation(int deg) {
    if (deg >= 0) orientation = ((deg + 45) / 90 * 90) % 360;
  }

  int rotation() {
    return (info.get(CameraCharacteristics.SENSOR_ORIENTATION)
            + (front ? -orientation : orientation)
            + 360)
        % 360;
  }

  boolean busy() {
    return still != null || link.finalizing || changing || switching;
  }

  boolean video() {
    return recorder != null;
  }

  boolean streaming() {
    return live != null;
  }

  void setAudio(boolean enabled) {
    if (live != null) live.setAudio(enabled);
  }

  boolean lensReadout() {
    return session != null && !changing && !video() && !streaming();
  }

  String mode() {
    if (live != null)
      return "LIVE  ·  " + (switching ? "" : front ? "Front  ·  " : "Rear  ·  ") + live.badge();
    if (recording) {
      long sec = (SystemClock.elapsedRealtime() - started) / 1000;
      return String.format(Locale.US, "REC   %02d:%02d", sec / 60, sec % 60);
    }
    if (session == null || changing) return state;
    return String.format(Locale.US, "%s  %.1f×   EV %+d", document ? "DOC" : "", zoom, ev);
  }

  private static long area(Size s) {
    return (long) s.getWidth() * s.getHeight();
  }

  private static float ratio(Size s) {
    return (float) s.getWidth() / s.getHeight();
  }

  private static boolean has(int[] options, int mode) {
    if (options != null) for (int i : options) if (i == mode) return true;
    return false;
  }

  private Size previewSize(Size[] options, Size target) {
    Size best = null;
    double score = Double.MAX_VALUE;
    for (Size s : options) {
      double diff =
          (s.getWidth() > 1920 || s.getHeight() > 1080 ? 1000 : 0)
              + Math.abs(ratio(s) - ratio(target)) * 100
              + Math.abs(s.getWidth() - 960) / 960.0;
      if (diff < score) {
        score = diff;
        best = s;
      }
    }
    return best;
  }

  private Size movieSize(StreamConfigurationMap map, boolean stream) {
    Size[] options =
        stream ? map.getOutputSizes(MediaCodec.class) : map.getOutputSizes(MediaRecorder.class);
    if (options == null || options.length == 0)
      throw new IllegalStateException("Video unavailable");
    int cap = stream ? (link.prefs.getBoolean("small", false) ? 640 : 1280) : 1920;
    Size best = null;
    for (Size s : options) {
      if (s.getWidth() <= cap
          && s.getHeight() <= cap * 3 / 4
          && (best == null || area(s) > area(best))) best = s;
      if (s.getWidth() == cap && s.getHeight() == (cap == 640 ? 480 : cap * 9 / 16)) return s;
    }
    return best != null
        ? best
        : Collections.min(Arrays.asList(options), Comparator.comparingLong(Camera::area));
  }

  void open() {
    if (opening || device != null || closing != null
        || !ui.visible || !ui.texture.isAvailable() || !ui.allowed())
      return;
    try {
      if (ids == null) {
        ids = manager.getCameraIdList();
        if (ids.length == 0) {
          state = "No camera found";
          return;
        }
        for (int i = 0; i < ids.length; i++)
          if (manager.getCameraCharacteristics(ids[i]).get(CameraCharacteristics.LENS_FACING)
              == CameraCharacteristics.LENS_FACING_BACK) {
            index = i;
            break;
          }
      }
      info = manager.getCameraCharacteristics(ids[index]);
      front =
          info.get(CameraCharacteristics.LENS_FACING) == CameraCharacteristics.LENS_FACING_FRONT;
      limits = info.get(CameraCharacteristics.CONTROL_AE_COMPENSATION_RANGE);
      Float max = info.get(CameraCharacteristics.SCALER_AVAILABLE_MAX_DIGITAL_ZOOM);
      maxZoom = max == null ? 1 : max;
      int token = ++epoch;
      opening = true;
      state = "Opening camera";
      manager.openCamera(
          ids[index],
          new CameraDevice.StateCallback() {
            @Override
            public void onOpened(CameraDevice d) {
              if (epoch != token || !ui.visible) {
                d.close();
                return;
              }
              opening = false;
              device = d;
              configure(switching ? 2 : 0);
            }

            @Override
            public void onClosed(CameraDevice d) {
              // Hardware may allow only one open lens at a time.
              if (closing == d) {
                closing = null;
                open();
              }
            }

            private void lost(CameraDevice d) {
              d.close();
              if (epoch != token) return;
              if (switching) {
                retryLens();
                return;
              }
              close();
              state = "Camera busy · retrying";
              main.postDelayed(Camera.this::open, 1800);
            }

            @Override
            public void onDisconnected(CameraDevice d) {
              lost(d);
            }

            @Override
            public void onError(CameraDevice d, int code) {
              lost(d);
            }
          },
          main);
    } catch (Exception e) {
      opening = false;
      state = "Camera unavailable";
      if (switching) retryLens();
      else link.message(Link.shortError(e));
    }
  }

  private int nextLiveLens() {
    int desired = front ? CameraCharacteristics.LENS_FACING_BACK
                        : CameraCharacteristics.LENS_FACING_FRONT;
    for (int i = 1; i < ids.length; ++i) {
      int candidate = (index + i) % ids.length;
      try {
        Integer facing = manager.getCameraCharacteristics(ids[candidate])
            .get(CameraCharacteristics.LENS_FACING);
        if (facing != null && facing == desired) return candidate;
      } catch (CameraAccessException | IllegalArgumentException ignored) {
      }
    }
    return (index + 1) % ids.length;
  }

  private void switchTo(int lens) {
    int step = ++transition;
    ++epoch;
    opening = false;
    switching = true;
    live.changingLens();
    reset(true);
    if (link.prefs.getBoolean("restartOnFlip", false)) live = live.restart();
    ev = 0;
    zoom = 1;
    torch = false;
    index = lens;
    closing = device;
    device = null;
    if (closing != null) {
      closing.close();
      main.postDelayed(() -> {
        if (transition == step && closing != null) {
          closing = null;
          open();
        }
      }, 1250);
    } else {
      main.post(() -> { if (transition == step && switching) open(); });
    }
    main.postDelayed(() -> {
      if (transition == step && switching) retryLens();
    }, 5000);
    ui.ready();
  }

  private void retryLens() {
    if (index != previousLens) {
      link.message("Camera unavailable · switching back");
      switchTo(previousLens);
    } else {
      close();
      link.message("Webcam stopped · camera unavailable");
      main.postDelayed(this::open, 400);
    }
  }

  void resize() {
    if (view == null || ui.stage.getWidth() == 0 || ui.stage.getHeight() == 0) return;
    boolean swap = info.get(CameraCharacteristics.SENSOR_ORIENTATION) % 180 != 0;
    float aspect = swap ? 1 / ratio(view) : ratio(view);
    int width = ui.stage.getWidth(), height = ui.stage.getHeight();
    boolean fit = link.prefs.getBoolean("fit", false);
    int w =
        fit
            ? Math.min(width, Math.round(height * aspect))
            : Math.max(width, Math.round(height * aspect));
    int h = Math.round(w / aspect);
    // Keep the sensor aspect. Overscan is clipped by the full-screen stage only.
    ui.texture.setLayoutParams(new FrameLayout.LayoutParams(w, h, Gravity.CENTER));
    ui.guides.setLayoutParams(
        new FrameLayout.LayoutParams(Math.min(w, width), Math.min(h, height), Gravity.CENTER));
  }

  private void configure(int mode) {
    if (device == null) return;
    reset(mode == 2 && switching);
    final int token = ++configId;
    changing = true;
    state = mode == 0 ? "Starting preview" : "Starting video";
    try {
      StreamConfigurationMap map = info.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP);
      if (mode == 0) {
        Size[] photos = map.getOutputSizes(ImageFormat.JPEG);
        photo = Collections.max(Arrays.asList(photos), Comparator.comparingLong(Camera::area));
      }
      Size target = mode == 0 ? photo : movieSize(map, mode == 2);
      view = previewSize(map.getOutputSizes(SurfaceTexture.class), target);
      SurfaceTexture texture = ui.texture.getSurfaceTexture();
      if (texture == null) throw new IOException("Preview closed");
      texture.setDefaultBufferSize(view.getWidth(), view.getHeight());
      preview = new Surface(texture);
      resize();
      if (mode == 0) {
        jpeg = ImageReader.newInstance(photo.getWidth(), photo.getHeight(), ImageFormat.JPEG, 2);
        jpeg.setOnImageAvailableListener(
            reader -> {
              if (token == configId) receive(reader);
            },
            main);
        extra = jpeg.getSurface();
      } else if (mode == 1) {
        movie = link.begin("mp4");
        recorder = new MediaRecorder();
        recorder.setVideoSource(MediaRecorder.VideoSource.SURFACE);
        recorder.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4);
        recorder.setVideoEncoder(MediaRecorder.VideoEncoder.H264);
        recorder.setVideoSize(target.getWidth(), target.getHeight());
        recorder.setVideoFrameRate(30);
        recorder.setVideoEncodingBitRate(target.getHeight() > 720 ? 14000000 : 8000000);
        recorder.setOrientationHint(rotation());
        recorder.setOutputFile(movie.draft.getAbsolutePath());
        recorder.setMaxFileSize(Math.min(64000000000L, link.queue.dir.getUsableSpace() - 16000000));
        recorder.setOnInfoListener(
            (mr, what, extra) -> {
              if (what == MediaRecorder.MEDIA_RECORDER_INFO_MAX_FILESIZE_REACHED
                  && token == configId) configure(0);
            });
        recorder.setOnErrorListener(
            (mr, what, extra) -> {
              if (token == configId) {
                link.message("Recorder stopped");
                configure(0);
              }
            });
        recorder.prepare();
        extra = recorder.getSurface();
      } else if (switching && live.running()) {
        Size[] textures = map.getOutputSizes(SurfaceTexture.class);
        Size compatible = Arrays.asList(textures).contains(target) ? target : previewSize(textures, target);
        live.attach(compatible, rotation(), surface -> {
          if (token != configId || device == null) return;
          extra = surface;
          createSession(token, mode);
        }, () -> {
          if (token == configId) problem(new IOException("Cannot adapt this lens"), mode);
        });
        return;
      } else {
        if (!switching) {
          live = new Live(link, () -> {
            if (switching) {
              retryLens();
              return;
            }
            link.message("Encoder stopped");
            close();
            open();
          });
        }
        extra = live.prepare(target, rotation());
      }
      createSession(token, mode);
    } catch (Exception e) {
      problem(e, mode);
    }
  }

  private void createSession(int token, int mode) {
    try {
      device.createCaptureSession(
          Arrays.asList(preview, extra),
          new CameraCaptureSession.StateCallback() {
            @Override
            public void onConfigured(CameraCaptureSession s) {
              if (token != configId || device == null) {
                s.close();
                return;
              }
              session = s;
              try {
                changing = false;
                if (switching) {
                  live.resumeLens(() -> {
                    if (token != configId || !switching) return;
                    switching = false;
                    live.lensReady();
                    ui.ready();
                  });
                }
                repeat();
                if (recorder != null) {
                  recorder.start();
                  recording = true;
                  started = SystemClock.elapsedRealtime();
                }
                if (live != null) live.start();
                ui.ready();
              } catch (Exception e) {
                problem(e, mode);
              }
            }

            @Override
            public void onConfigureFailed(CameraCaptureSession s) {
              s.close();
              if (token == configId) problem(new IOException("Unsupported camera mode"), mode);
            }
          },
          main);
    } catch (Exception e) {
      problem(e, mode);
    }
  }

  private void problem(Exception e, int mode) {
    Log.w("Camera", "Configuration failed", e);
    if (switching) {
      retryLens();
      return;
    }
    link.message(Link.shortError(e));
    if (mode != 0) configure(0);
    else {
      reset();
      state = "Tap to retry";
    }
  }

  private void reset() {
    reset(false);
  }

  private void reset(boolean keepStream) {
    ++configId;
    if (session != null) {
      try {
        session.stopRepeating();
      } catch (Exception ignored) {
      }
      session.close();
      session = null;
    }
    if (recorder != null) {
      boolean ok = false;
      if (recording) {
        try {
          recorder.stop();
          ok = true;
        } catch (Exception ignored) {
        }
      }
      recorder.release();
      recorder = null;
      recording = false;
      if (ok) finish(movie, null);
      else {
        link.abort(movie);
        link.message("Recording interrupted");
      }
      movie = null;
    } else if (movie != null) {
      link.abort(movie);
      movie = null;
    }
    if (!keepStream && live != null) {
      live.stop();
      live = null;
    }
    if (jpeg != null) {
      jpeg.close();
      jpeg = null;
    }
    if (preview != null) {
      preview.release();
      preview = null;
    }
    if (still != null) {
      link.abort(still);
      still = null;
      link.message("Shot interrupted");
    }
    changing = false;
    af = -1;
  }

  void close() {
    ++transition;
    switching = false;
    closing = null;
    ++epoch;
    opening = false;
    reset();
    if (device != null) {
      device.close();
      device = null;
    }
    torch = false;
  }

  private CaptureRequest.Builder request(boolean shot) throws CameraAccessException {
    boolean motion = video() || streaming();
    int use =
        shot
            ? CameraDevice.TEMPLATE_STILL_CAPTURE
            : motion ? CameraDevice.TEMPLATE_RECORD : CameraDevice.TEMPLATE_PREVIEW;
    CaptureRequest.Builder b = device.createCaptureRequest(use);
    if (!shot) b.addTarget(preview);
    if (shot || motion) b.addTarget(extra);
    int[] modes = info.get(CameraCharacteristics.CONTROL_AF_AVAILABLE_MODES);
    int want =
        motion
            ? CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_VIDEO
            : CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE;
    if (af != -1) want = af;
    if (has(modes, want)) b.set(CaptureRequest.CONTROL_AF_MODE, want);
    else if (has(modes, CaptureRequest.CONTROL_AF_MODE_AUTO))
      b.set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_AUTO);
    b.set(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_ON);
    if (limits != null) b.set(CaptureRequest.CONTROL_AE_EXPOSURE_COMPENSATION, limits.clamp(ev));
    if (torch) b.set(CaptureRequest.FLASH_MODE, CaptureRequest.FLASH_MODE_TORCH);
    if (motion) {
      Range<Integer>[] ranges =
          info.get(CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES);
      if (ranges != null) {
        Range<Integer> fps = null;
        for (Range<Integer> r : ranges)
          if (r.getUpper() == 30 && (fps == null || r.getLower() > fps.getLower())) fps = r;
        if (fps != null) b.set(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, fps);
      }
    }
    Rect full = info.get(CameraCharacteristics.SENSOR_INFO_ACTIVE_ARRAY_SIZE);
    if (full != null && zoom > 1) {
      int dx = (int) (full.width() * (1 - 1 / zoom) / 2),
          dy = (int) (full.height() * (1 - 1 / zoom) / 2);
      Rect crop = new Rect(full);
      crop.inset(dx, dy);
      b.set(CaptureRequest.SCALER_CROP_REGION, crop);
    }
    if (shot) {
      b.set(CaptureRequest.JPEG_QUALITY, (byte) (document ? 100 : 98));
      b.set(CaptureRequest.JPEG_ORIENTATION, rotation());
      if (document
          && has(
              info.get(CameraCharacteristics.EDGE_AVAILABLE_EDGE_MODES),
              CaptureRequest.EDGE_MODE_HIGH_QUALITY))
        b.set(CaptureRequest.EDGE_MODE, CaptureRequest.EDGE_MODE_HIGH_QUALITY);
    }
    return b;
  }

  private void repeat() throws CameraAccessException {
    session.setRepeatingRequest(request(false).build(), null, main);
  }

  void action(String name) {
    if (switching) {
      if ("Webcam".equals(name)) {
        close();
        open();
      }
      return;
    }
    if (busy()) {
      link.message("Finishing capture");
      return;
    }
    if (session == null) {
      if (device != null) configure(0);
      else open();
      return;
    }
    try {
      switch (name) {
        case "Record":
        case "Webcam":
          boolean rec = name.equals("Record");
          if ((rec && streaming()) || (!rec && video())) {
            link.message("Stop current mode first");
            return;
          }
          if (!rec && !streaming() && !link.connected()) {
            link.message("Connect to Linux first");
            return;
          }
          configure(video() || streaming() ? 0 : rec ? 1 : 2);
          return;
        case "SwitchCamera":
          if (video()) {
            link.message("Stop video first");
            return;
          }
          if (ids.length < 2) {
            link.message("Only one camera");
            return;
          }
          if (streaming()) {
            previousLens = index;
            switchTo(nextLiveLens());
            return;
          }
          close();
          index = (index + 1) % ids.length;
          ev = 0;
          zoom = 1;
          open();
          return;
        case "Torch":
          if (!Boolean.TRUE.equals(info.get(CameraCharacteristics.FLASH_INFO_AVAILABLE))) {
            link.message("No torch");
            return;
          }
          torch = !torch;
          break;
        case "ZoomIn":
          zoom = Math.min(maxZoom, zoom + .5f);
          break;
        case "ZoomOut":
          zoom = Math.max(1, zoom - .5f);
          break;
        case "Brighter":
          if (limits != null) ev = limits.clamp(ev + 1);
          break;
        case "Darker":
          if (limits != null) ev = limits.clamp(ev - 1);
          break;
        case "Reset":
          ev = 0;
          zoom = 1;
          torch = false;
          break;
        case "Focus":
          focus();
          return;
        case "Document":
          document = !document;
          link.prefs.edit().putBoolean("document", document).apply();
          ui.guides.invalidate();
          link.message(document ? "Document guides · fine JPEG" : "Photo mode");
          break;
        case "CapturePaste":
        case "CaptureCopy":
        case "CaptureSave":
          if (jpeg == null) {
            link.message("Stop video first");
            return;
          }
          shoot(
              name.equals("CapturePaste") ? "paste" : name.equals("CaptureCopy") ? "copy" : "save");
          return;
        default:
          return;
      }
      repeat();
    } catch (Exception e) {
      link.message(Link.shortError(e));
    }
  }

  private void focus() throws Exception {
    if (!has(
        info.get(CameraCharacteristics.CONTROL_AF_AVAILABLE_MODES),
        CaptureRequest.CONTROL_AF_MODE_AUTO)) {
      link.message("Fixed or continuous focus");
      return;
    }
    final int token = configId;
    af = CaptureRequest.CONTROL_AF_MODE_AUTO;
    repeat();
    CaptureRequest.Builder b = request(false);
    b.set(CaptureRequest.CONTROL_AF_TRIGGER, CaptureRequest.CONTROL_AF_TRIGGER_CANCEL);
    session.capture(b.build(), null, main);
    b.set(CaptureRequest.CONTROL_AF_TRIGGER, CaptureRequest.CONTROL_AF_TRIGGER_START);
    session.capture(b.build(), null, main);
    ui.reticle();
    main.postDelayed(
        () -> {
          if (token != configId || session == null) return;
          try {
            af = -1;
            CaptureRequest.Builder cancel = request(false);
            cancel.set(CaptureRequest.CONTROL_AF_TRIGGER, CaptureRequest.CONTROL_AF_TRIGGER_CANCEL);
            session.capture(cancel.build(), null, main);
            repeat();
          } catch (Exception ignored) {
          }
        },
        1900);
  }

  private void shoot(String action) throws Exception {
    Spool.Item item = link.begin("jpg");
    still = item;
    link.arm(item, action);
    try {
      session.capture(
          request(true).build(),
          new CameraCaptureSession.CaptureCallback() {
            @Override
            public void onCaptureStarted(CameraCaptureSession s, CaptureRequest r, long t, long n) {
              ui.flash();
            }

            @Override
            public void onCaptureFailed(
                CameraCaptureSession s, CaptureRequest r, CaptureFailure f) {
              fail(item);
            }
          },
          main);
      main.postDelayed(
          () -> {
            if (still == item) {
              fail(item);
              configure(0);
            }
          },
          5500);
    } catch (Exception e) {
      fail(item);
      throw e;
    }
  }

  private void fail(Spool.Item i) {
    if (still == i) {
      still = null;
      link.abort(i);
      link.message("Shot failed · retry");
    }
  }

  private void receive(ImageReader reader) {
    try (Image im = reader.acquireNextImage()) {
      if (im == null || still == null) return;
      ByteBuffer b = im.getPlanes()[0].getBuffer();
      byte[] bytes = new byte[b.remaining()];
      b.get(bytes);
      Spool.Item item = still;
      still = null;
      finish(item, bytes);
    } catch (Exception e) {
      if (still != null) fail(still);
    }
  }

  private void finish(Spool.Item item, byte[] bytes) {
    link.finalizing = true;
    link.disk.execute(
        () -> {
          try {
            if (bytes != null)
              try (FileOutputStream f = new FileOutputStream(item.draft)) {
                f.write(bytes);
              }
            link.done(item);
          } catch (Exception e) {
            link.abort(item);
            link.message("Save error · check queue");
          } finally {
            link.finalizing = false;
          }
        });
  }
}
