package dev.meowgi.camera;

import android.Manifest;
import android.app.*;
import android.content.*;
import android.content.pm.*;
import android.graphics.*;
import android.graphics.drawable.*;
import android.graphics.drawable.Icon;
import android.net.nsd.*;
import android.net.wifi.WifiManager;
import android.os.*;
import android.text.InputType;
import android.view.*;
import android.widget.*;
import java.io.*;
import java.lang.ref.WeakReference;
import java.util.*;

public final class MainActivity extends Activity implements TextureView.SurfaceTextureListener {
  static WeakReference<MainActivity> current = new WeakReference<>(null);
  static final int INK = 0xff0d191d,
      MINT = 0xff98edcc,
      PANEL = 0xff21363c,
      SUB = 0xffbed2d4,
      RED = 0xffff987f;
  final Handler main = new Handler(Looper.getMainLooper());
  Link link;
  Camera camera;
  TextureView texture;
  Guides guides;
  FrameLayout stage;
  LinearLayout root;
  TextView status, queue, mode, note, shutter, record, light, session;
  View blink;
  OrientationEventListener angles;
  boolean visible;
  int dialogs;
  long reticleUntil;
  int countdown;
  final Runnable tick =
      new Runnable() {
        public void run() {
          if (!visible) return;
          render();
          main.postDelayed(this, 180);
        }
      };

  int dp(float x) {
    return Math.round(x * getResources().getDisplayMetrics().density);
  }

  LinearLayout line(boolean vertical) {
    LinearLayout l = new LinearLayout(this);
    l.setOrientation(vertical ? LinearLayout.VERTICAL : LinearLayout.HORIZONTAL);
    l.setGravity(Gravity.CENTER);
    return l;
  }

  GradientDrawable shape(int color, float radius) {
    GradientDrawable d = new GradientDrawable();
    d.setColor(color);
    d.setCornerRadius(dp(radius));
    return d;
  }

  TextView label(String text, int size, int color) {
    TextView t = new TextView(this);
    t.setText(text);
    t.setTextColor(color);
    t.setTextSize(size);
    t.setGravity(Gravity.CENTER);
    t.setIncludeFontPadding(false);
    t.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
    return t;
  }

  TextView key(String text, String id, int size, boolean solid) {
    TextView t = label(text, size, solid ? INK : Color.WHITE);
    GradientDrawable bg = shape(solid ? MINT : PANEL, solid ? 42 : 14);
    t.setBackground(
        new RippleDrawable(android.content.res.ColorStateList.valueOf(0x44ffffff), bg, null));
    t.setOnClickListener(v -> action(id));
    t.setFocusable(true);
    return t;
  }

  void add(LinearLayout row, View button, float weight, int height) {
    LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, dp(height), weight);
    p.setMargins(dp(3), 0, dp(3), 0);
    row.addView(button, p);
  }

  void layout() {
    root = line(true);
    root.setBackgroundColor(INK);
    root.setPadding(dp(6), dp(3), dp(6), dp(6));
    if (Build.VERSION.SDK_INT >= 35)
      root.setOnApplyWindowInsetsListener(
          (v, insets) -> {
            android.graphics.Insets b =
                insets.getInsets(
                    WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
            root.setPadding(dp(6) + b.left, dp(3) + b.top, dp(6) + b.right, dp(6) + b.bottom);
            return insets;
          });
    LinearLayout top = line(false);
    status = key("Pair phone", "Connect", 12, false);
    queue = key("Outbox", "Queue", 12, false);
    add(top, status, 1.15f, 38);
    add(top, queue, 1, 38);
    add(top, key("•••", "Menu", 16, false), .5f, 38);
    root.addView(top);
    stage = new FrameLayout(this);
    stage.setBackground(shape(Color.BLACK, 16));
    stage.setClipToOutline(true);
    texture = new TextureView(this);
    texture.setSurfaceTextureListener(this);
    texture.setOnClickListener(v -> action("Focus"));
    stage.addView(texture);
    guides = new Guides();
    stage.addView(guides);
    mode = label("", 12, Color.WHITE);
    mode.setBackground(shape(0xa40b1417, 12));
    mode.setPadding(dp(10), dp(5), dp(10), dp(5));
    FrameLayout.LayoutParams badge =
        new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.CENTER_HORIZONTAL);
    badge.topMargin = dp(8);
    stage.addView(mode, badge);
    blink = new View(this);
    blink.setBackgroundColor(Color.WHITE);
    blink.setAlpha(0);
    stage.addView(blink);
    LinearLayout.LayoutParams flexible = new LinearLayout.LayoutParams(-1, 0, 1);
    flexible.setMargins(dp(3), dp(7), dp(3), 0);
    root.addView(stage, flexible);
    stage.addOnLayoutChangeListener(
        (v, l, t, r, b, ol, ot, or, ob) -> {
          if (camera != null && (r - l != or - ol || b - t != ob - ot)) camera.resize();
        });
    note = label("", 12, SUB);
    note.setSingleLine(true);
    note.setEllipsize(android.text.TextUtils.TruncateAt.END);
    root.addView(note, new LinearLayout.LayoutParams(-1, dp(28)));
    LinearLayout tools = line(false);
    light = key("Light", "Torch", 12, false);
    session = key("Session", "Session", 12, false);
    add(tools, light, 1.2f, 38);
    add(tools, key("−", "ZoomOut", 20, false), .75f, 38);
    add(tools, key("+", "ZoomIn", 20, false), .75f, 38);
    add(tools, session, 1.5f, 38);
    root.addView(tools);
    LinearLayout bottom = line(false);
    bottom.setPadding(0, dp(7), 0, 0);
    record = key("Video", "Record", 13, false);
    shutter = key("Paste", "CapturePaste", 16, true);
    shutter.setOnClickListener(
        v -> action(camera.streaming() ? "Webcam" : camera.video() ? "Record" : "CapturePaste"));
    shutter.setOnLongClickListener(
        v -> {
          action("CaptureSave");
          return true;
        });
    add(bottom, record, 1, 48);
    add(bottom, shutter, 1.55f, 57);
    add(bottom, key("Copy", "CaptureCopy", 13, false), 1, 48);
    root.addView(bottom);
    setContentView(root);
  }

  // Avoid emitting a stream of redundant accessibility events on an idle viewfinder.
  private static void display(TextView view, String value) {
    if (!value.contentEquals(view.getText())) view.setText(value);
  }

  private static void color(TextView view, int value) {
    if (view.getCurrentTextColor() != value) view.setTextColor(value);
  }

  void render() {
    Spool q = link.queue;
    display(status, link.peer == null ? "Pair Linux" : link.connected ? "●  Online" : "○  Offline");
    color(status, link.connected ? MINT : SUB);
    display(
        queue,
        q.interrupted() > 0
            ? "!  Review"
            : q.size() == 0 ? "Outbox" : "↑  " + q.size() + " queued");
    display(session, q.active() ? "End  ·  " + q.count() : "Session");
    color(session, q.active() ? MINT : Color.WHITE);
    color(light, camera.torch ? MINT : Color.WHITE);
    display(mode, countdown > 0 ? "Timer   " + countdown : camera.mode());
    color(mode, camera.video() || camera.streaming() ? RED : Color.WHITE);
    display(
        shutter,
        camera.streaming()
            ? "End live"
            : camera.video() ? "Stop" : q.active() ? "Capture" : link.connected ? "Paste" : "Save");
    display(record, camera.video() ? "Stop" : "Video");
    color(record, camera.video() ? RED : Color.WHITE);
    String info = link.videoProgress;
    if (info.isEmpty())
      info =
          q.active()
              ? "Session  ·  " + q.count() + " saved  ·  originals only"
              : link.peer == null
                  ? "Tap Pair Linux  ·  capture offline anytime"
                  : link.error.isEmpty()
                      ? (link.connected
                          ? "Tap to focus  ·  hold shutter to save"
                          : "Waiting for Linux  ·  saving locally")
                      : link.error;
    display(note, SystemClock.elapsedRealtime() < link.noticeUntil ? link.notice : info);
  }

  @Override
  public void onCreate(Bundle state) {
    super.onCreate(state);
    link = (Link) getApplication();
    if (link.queue == null) {
      setContentView(label(link.error, 16, RED));
      return;
    }
    current = new WeakReference<>(this);
    getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
    camera = new Camera(this, link);
    angles =
        new OrientationEventListener(this) {
          public void onOrientationChanged(int a) {
            camera.orientation(a);
          }
        };
    layout();
    if (getResources().getConfiguration().screenHeightDp < 520) {
      getWindow()
          .getDecorView()
          .setSystemUiVisibility(
              View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                  | View.SYSTEM_UI_FLAG_FULLSCREEN
                  | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION);
    }
    if (!allowed()) requestPermissions(new String[] {Manifest.permission.CAMERA}, 77);
    shortcuts();
  }

  boolean allowed() {
    return checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED;
  }

  @Override
  public void onRequestPermissionsResult(int request, String[] p, int[] results) {
    super.onRequestPermissionsResult(request, p, results);
    if (allowed()) camera.open();
    else camera.state = "Tap to allow camera";
  }

  @Override
  public void onStart() {
    super.onStart();
    if (camera == null) return;
    current = new WeakReference<>(this);
    visible = true;
    link.setForeground(true);
    angles.enable();
    camera.open();
    main.removeCallbacks(tick);
    tick.run();
  }

  @Override
  public void onStop() {
    if (camera != null) {
      visible = false;
      countdown = 0;
      angles.disable();
      main.removeCallbacks(tick);
      camera.close();
      link.setForeground(false);
    }
    super.onStop();
  }

  @Override
  public void onSurfaceTextureAvailable(SurfaceTexture t, int w, int h) {
    camera.open();
  }

  @Override
  public void onSurfaceTextureSizeChanged(SurfaceTexture t, int w, int h) {}

  @Override
  public void onSurfaceTextureUpdated(SurfaceTexture t) {}

  @Override
  public boolean onSurfaceTextureDestroyed(SurfaceTexture t) {
    camera.close();
    return true;
  }

  void ready() {
    render();
  }

  void flash() {
    blink.animate().cancel();
    blink.setAlpha(.65f);
    blink.animate().alpha(0).setDuration(170).start();
  }

  void reticle() {
    reticleUntil = SystemClock.elapsedRealtime() + 900;
    guides.invalidate();
    main.postDelayed(() -> guides.invalidate(), 920);
  }

  final class Guides extends View {
    Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);

    Guides() {
      super(MainActivity.this);
      p.setStyle(Paint.Style.STROKE);
    }

    @Override
    protected void onDraw(Canvas c) {
      int w = getWidth(), h = getHeight();
      if (camera.document) {
        p.setStrokeWidth(dp(1));
        p.setColor(0x80ffffff);
        for (int n = 1; n <= 2; n++) {
          c.drawLine(n * w / 3, 0, n * w / 3, h, p);
          c.drawLine(0, n * h / 3, w, n * h / 3, p);
        }
        p.setColor(MINT);
        p.setStrokeWidth(dp(2));
        for (int x : new int[] {1, -1})
          for (int y : new int[] {1, -1}) {
            c.save();
            c.scale(x, y, w / 2f, h / 2f);
            int pad = dp(14), end = dp(36);
            c.drawLine(pad, pad, end, pad, p);
            c.drawLine(pad, pad, pad, end, p);
            c.restore();
          }
      }
      if (SystemClock.elapsedRealtime() < reticleUntil) {
        p.setColor(MINT);
        p.setStrokeWidth(dp(2));
        int r = dp(24);
        c.drawRoundRect(w / 2 - r, h / 2 - r, w / 2 + r, h / 2 + r, dp(7), dp(7), p);
      }
    }
  }

  void action(String id) {
    if (!visible) return;
    root.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
    try {
      switch (id) {
        case "Menu":
          menu(false);
          return;
        case "Connect":
          connection();
          return;
        case "Queue":
          outbox();
          return;
        case "Timer":
          if (countdown == 0) {
            countdown = 2;
            main.postDelayed(this::timer, 1000);
          }
          return;
        case "Session":
          if (camera.busy() || camera.video()) {
            link.message("Finish the capture first");
            return;
          }
          link.queue.toggle();
          link.message(
              link.queue.active() ? "Session started" : "Session ended · " + link.queue.count());
          break;
        case "CopySession":
        case "PasteSession":
          if (!camera.video() && !camera.busy()) link.batch(id.equals("PasteSession"));
          else link.message("Finish the capture first");
          break;
        case "SendSession":
          link.signal();
          link.schedule();
          link.message(
              link.queue.size() == 0
                  ? "All delivered"
                  : link.connected ? "Sending originals" : "Queued for Linux");
          break;
        default:
          if (!allowed()) {
            requestPermissions(new String[] {Manifest.permission.CAMERA}, 77);
            return;
          }
          camera.action(id);
      }
    } catch (Exception e) {
      link.message(Link.shortError(e));
    }
    render();
  }

  void timer() {
    if (!visible || countdown == 0) return;
    if (--countdown > 0) main.postDelayed(this::timer, 1000);
    else if (dialogs == 0 && !camera.video() && !camera.streaming()) action("CapturePaste");
  }

  AlertDialog show(AlertDialog.Builder builder) {
    AlertDialog dialog = builder.create();
    dialogs++;
    dialog.setOnDismissListener(d -> dialogs--);
    dialog.show();
    return dialog;
  }

  void menu(boolean pin) {
    List<String> names = new ArrayList<>(Arrays.asList(Actions.LABELS));
    if (!pin) {
      names.add("Pin an action to home screen");
      names.add(
          link.prefs.getBoolean("small", false)
              ? "Webcam · 480p (change)"
              : "Webcam · 720p (change)");
    }
    show(
        new AlertDialog.Builder(this)
            .setTitle(pin ? "Pin shortcut" : "Camera actions")
            .setItems(
                names.toArray(new String[0]),
                (d, n) -> {
                  if (n == Actions.IDS.length) {
                    menu(true);
                    return;
                  }
                  if (n > Actions.IDS.length) {
                    link.prefs
                        .edit()
                        .putBoolean("small", !link.prefs.getBoolean("small", false))
                        .apply();
                    link.message("Applies on next stream");
                    return;
                  }
                  if (pin) {
                    ShortcutManager sm = getSystemService(ShortcutManager.class);
                    if (sm.isRequestPinShortcutSupported())
                      sm.requestPinShortcut(shortcut(n), null);
                    else link.message("Launcher cannot pin shortcuts");
                  } else action(Actions.IDS[n]);
                }));
  }

  ShortcutInfo shortcut(int n) {
    String id = Actions.IDS[n];
    return new ShortcutInfo.Builder(this, id)
        .setShortLabel(Actions.LABELS[n])
        .setIcon(Icon.createWithResource(this, R.drawable.ic_meowgi))
        .setIntent(new Intent(Intent.ACTION_VIEW).setClassName(this, getPackageName() + "." + id))
        .setActivity(getComponentName())
        .build();
  }

  void shortcuts() {
    try {
      ShortcutManager sm = getSystemService(ShortcutManager.class);
      List<ShortcutInfo> list = new ArrayList<>();
      for (int i : new int[] {0, 5, 9, 12})
        if (list.size() < sm.getMaxShortcutCountPerActivity()) list.add(shortcut(i));
      if (!sm.isRateLimitingActive()) sm.setDynamicShortcuts(list);
    } catch (RuntimeException ignored) {
    }
  }

  void outbox() {
    StringBuilder text = new StringBuilder();
    text.append(link.queue.size())
        .append(" pending · ")
        .append(link.queue.dir.getUsableSpace() / 1048576)
        .append(" MB free\n");
    if (!link.error.isEmpty()) text.append(link.error).append('\n');
    int n = 0;
    for (Spool.Item i : link.queue.list()) {
      if (++n > 50) {
        text.append("…");
        break;
      }
      text.append("\n")
          .append(i.ext.toUpperCase(Locale.US))
          .append("   ")
          .append(android.text.format.DateFormat.format("MMM d  HH:mm:ss", i.meta.optLong("taken")))
          .append(i.meta.optInt("seq") > 0 ? "   #" + i.meta.optInt("seq") : "")
          .append("   ")
          .append(android.text.format.Formatter.formatShortFileSize(this, i.bytes.length()));
    }
    for (String key : link.queue.interruptedIds())
      text.append("\nInterrupted · ").append(key.substring(0, Math.min(8, key.length())));
    AlertDialog.Builder b =
        new AlertDialog.Builder(this)
            .setTitle("Transfer queue")
            .setMessage(text)
            .setPositiveButton(
                "Retry",
                (d, which) -> {
                  link.restart();
                  link.schedule();
                })
            .setNegativeButton("Close", null);
    if (link.queue.size() + link.queue.interrupted() > 0)
      b.setNeutralButton(
          "Export",
          (d, which) -> {
            startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE), 81);
          });
    show(b);
  }

  @Override
  protected void onActivityResult(int request, int result, Intent data) {
    super.onActivityResult(request, result, data);
    if (request != 81 || result != RESULT_OK || data == null) return;
    final android.net.Uri tree = data.getData();
    link.disk.execute(
        () -> {
          int n = 0;
          try {
            ContentResolver resolver = getContentResolver();
            android.net.Uri parent =
                android.provider.DocumentsContract.buildDocumentUriUsingTree(
                    tree, android.provider.DocumentsContract.getTreeDocumentId(tree));
            ArrayList<File> files = new ArrayList<>();
            for (Spool.Item i : link.queue.list()) files.add(i.bytes);
            for (String id : link.queue.interruptedIds())
              files.add(new File(link.queue.dir, id + ".writing"));
            for (File f : files) {
              String key = f.getName().split("\\.")[0];
              File metadata = new File(link.queue.dir, key + ".json");
              if (!metadata.exists() || !f.exists()) continue;
              try (InputStream in = new FileInputStream(f)) {
                String ext =
                    new org.json.JSONObject(
                            new String(
                                java.nio.file.Files.readAllBytes(metadata.toPath()), "UTF-8"))
                        .getString("ext");
                android.net.Uri dest =
                    android.provider.DocumentsContract.createDocument(
                        resolver,
                        parent,
                        ext.equals("jpg") ? "image/jpeg" : "video/mp4",
                        key + "." + ext);
                try (OutputStream out = resolver.openOutputStream(dest)) {
                  byte[] buf = new byte[65536];
                  for (int k; (k = in.read(buf)) != -1; ) out.write(buf, 0, k);
                }
                n++;
              }
            }
            link.message(n + " exported · queue unchanged");
          } catch (Exception e) {
            link.message("Export paused · " + n + " copied");
          }
        });
  }

  void connection() {
    if (camera.streaming() || camera.video()) {
      link.message("Stop video first");
      return;
    }
    if (link.peer == null) {
      find();
      return;
    }
    String id = formatPin(link.peer.pin);
    show(
        new AlertDialog.Builder(this)
            .setTitle("Paired computer")
            .setMessage(
                link.peer.host
                    + "\n"
                    + id
                    + "\n\n"
                    + "Forgetting keeps pending captures on this phone. A new computer will receive"
                    + " them.")
            .setNegativeButton("Close", null)
            .setPositiveButton("Reconnect", (d, n) -> link.restart())
            .setNeutralButton(
                "Forget",
                (d, n) -> {
                  link.forget();
                  link.message("Computer removed");
                }));
  }

  String formatPin(String pin) {
    return pin.substring(0, 20).toUpperCase(Locale.US).replaceAll("(.{4})(?!$)", "$1 ");
  }

  void find() {
    LinearLayout panel = line(true);
    panel.setPadding(dp(14), dp(4), dp(14), dp(6));
    panel.addView(label("Tap Pair phone on Linux.\nChoose a computer or type its IP.", 13, SUB));
    EditText address = new EditText(this);
    address.setSingleLine(true);
    address.setHint("192.168.1.10");
    address.setInputType(InputType.TYPE_CLASS_PHONE);
    panel.addView(address, new LinearLayout.LayoutParams(-1, -2));
    TextView found = label("Searching on Wi-Fi…", 13, MINT);
    found.setPadding(dp(6), dp(10), dp(6), dp(10));
    panel.addView(found);
    AlertDialog dialog =
        show(
            new AlertDialog.Builder(this)
                .setTitle("Pair Linux")
                .setView(panel)
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Check ID", null));
    dialog
        .getButton(AlertDialog.BUTTON_POSITIVE)
        .setOnClickListener(
            v -> {
              String host = address.getText().toString().trim();
              if (!host.matches("[0-9]{1,3}(\\.[0-9]{1,3}){3}")) {
                address.setError("Use an IPv4 address");
                return;
              }
              v.setEnabled(false);
              found.setText("Checking…");
              link.network.execute(
                  () -> {
                    try {
                      String fingerprint = Wire.probe(host);
                      runOnUiThread(
                          () -> {
                            if (!dialog.isShowing() || isFinishing()) return;
                            dialog.dismiss();
                            verify(host, fingerprint);
                          });
                    } catch (Exception e) {
                      runOnUiThread(
                          () -> {
                            v.setEnabled(true);
                            found.setText("Check IP, Wi-Fi and firewall");
                          });
                    }
                  });
            });
    NsdManager nsd = getSystemService(NsdManager.class);
    WifiManager.MulticastLock lock =
        getApplicationContext()
            .getSystemService(WifiManager.class)
            .createMulticastLock("Meowgi discovery");
    NsdManager.DiscoveryListener scan =
        new NsdManager.DiscoveryListener() {
          @Override
          public void onServiceFound(NsdServiceInfo s) {
            if (!s.getServiceType().contains("_meowgi._tcp")) return;
            try {
              nsd.resolveService(
                  s,
                  new NsdManager.ResolveListener() {
                    public void onResolveFailed(NsdServiceInfo s, int code) {}

                    public void onServiceResolved(NsdServiceInfo service) {
                      if (service.getHost() == null
                          || !(service.getHost() instanceof java.net.Inet4Address)) return;
                      runOnUiThread(
                          () -> {
                            if (!dialog.isShowing()) return;
                            String ip = service.getHost().getHostAddress();
                            found.setText(service.getServiceName() + " · " + ip);
                            found.setOnClickListener(v -> address.setText(ip));
                            if (address.length() == 0) address.setText(ip);
                          });
                    }
                  });
            } catch (Exception ignored) {
            }
          }

          public void onServiceLost(NsdServiceInfo s) {}

          public void onDiscoveryStarted(String type) {}

          public void onDiscoveryStopped(String type) {}

          public void onStartDiscoveryFailed(String type, int code) {}

          public void onStopDiscoveryFailed(String type, int code) {}
        };
    dialog.setOnDismissListener(
        d -> {
          dialogs--;
          try {
            nsd.stopServiceDiscovery(scan);
          } catch (Exception ignored) {
          }
          if (lock.isHeld()) lock.release();
        });
    try {
      lock.acquire();
      nsd.discoverServices("_meowgi._tcp.", NsdManager.PROTOCOL_DNS_SD, scan);
    } catch (Exception e) {
      found.setText("Use manual IP");
    }
  }

  void verify(String host, String pin) {
    EditText code = new EditText(this);
    code.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_VARIATION_PASSWORD);
    code.setHint("8 digits");
    code.setGravity(Gravity.CENTER);
    String pending =
        link.queue.size() > 0 ? "\n" + link.queue.size() + " pending files will be sent." : "";
    AlertDialog dialog =
        show(
            new AlertDialog.Builder(this)
                .setTitle("Check computer ID")
                .setMessage(formatPin(pin) + "\nEnter the code only if both IDs match." + pending)
                .setView(code)
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Pair", null));
    dialog
        .getButton(AlertDialog.BUTTON_POSITIVE)
        .setOnClickListener(
            v -> {
              String value = code.getText().toString();
              if (value.length() != 8) {
                code.setError("8 digits required");
                return;
              }
              v.setEnabled(false);
              link.network.execute(
                  () -> {
                    try {
                      link.pair(host, pin, value);
                      runOnUiThread(
                          () -> {
                            dialog.dismiss();
                            link.message("Paired with Linux");
                          });
                    } catch (Exception ex) {
                      runOnUiThread(
                          () -> {
                            code.setError("Reopen pairing and try again");
                            v.setEnabled(true);
                          });
                    }
                  });
            });
  }
}
