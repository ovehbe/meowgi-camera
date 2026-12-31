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
  private boolean dark;
  private int foreground, overlay, panel, shade;
  private int INK = 0xff0d191d,
      MINT = 0xff98edcc,
      SUB = 0xffbed2d4,
      RED = 0xffff987f;
  final Handler main = new Handler(Looper.getMainLooper());
  Link link;
  Camera camera;
  TextureView texture;
  Guides guides;
  FrameLayout stage;
  FrameLayout root;
  LinearLayout top, controls;
  boolean clean, showLens, showHint;
  TextView status, queue, mode, note, shutter, record, light, session;
  View blink;
  OrientationEventListener angles;
  boolean visible;
  private Link.Target grantingMic;
  int dialogs;
  private AlertDialog homePanel;
  private Runnable removeHomeBack;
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
    TextView t = label(text, size, solid ? INK : foreground);
    t.setSingleLine(true);
    t.setAutoSizeTextTypeUniformWithConfiguration(
        Math.min(9, size), size, 1, android.util.TypedValue.COMPLEX_UNIT_SP);
    t.setPadding(dp(3), 0, dp(3), 0);
    GradientDrawable bg = shape(solid ? MINT : panel, solid ? 42 : 20);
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

    root = new FrameLayout(this);
    root.setBackgroundColor(Color.BLACK);
    stage = new FrameLayout(this);
    root.addView(stage, new FrameLayout.LayoutParams(-1, -1));
    texture = new TextureView(this);
    texture.setSurfaceTextureListener(this);
    texture.setOnClickListener(v -> action("Focus"));
    texture.setOnLongClickListener(
        v -> {
          clean = !clean;
          chrome();
          return true;
        });
    stage.addView(texture);
    guides = new Guides();
    stage.addView(guides);
    top = line(false);
    top.setBackground(
        new GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM, new int[] {shade, shade & 0xffffff}));
    status = key("Pair Linux", "Connect", 12, false);
    queue = key("Outbox", "Queue", 12, false);
    add(top, status, 1.18f, 38);
    add(top, queue, 1, 38);
    TextView menu = key("•••", "Menu", 16, false);
    menu.setContentDescription("Camera menu");
    add(top, menu, .5f, 38);
    root.addView(top, new FrameLayout.LayoutParams(-1, -2, Gravity.TOP));
    mode = label("", 12, foreground);
    mode.setBackground(shape(overlay, 18));
    mode.setPadding(dp(11), dp(6), dp(11), dp(6));
    mode.setOnClickListener(
        v -> {
          if (!camera.streaming()) toggleFrame();
          else if (Microphone.enabled(link, link.primary)) setMicrophone(false);
          else webcamSettings();
        });
    mode.setOnLongClickListener(
        v -> {
          clean = !clean;
          chrome();
          return true;
        });
    FrameLayout.LayoutParams badge =
        new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.CENTER_HORIZONTAL);
    mode.setMaxWidth(getResources().getDisplayMetrics().widthPixels - dp(16));
    mode.setMaxLines(2);
    root.addView(mode, badge);
    blink = new View(this);
    blink.setBackgroundColor(Color.WHITE);
    blink.setAlpha(0);
    stage.addView(blink, new FrameLayout.LayoutParams(-1, -1));
    stage.addOnLayoutChangeListener(
        (v, l, t, r, b, ol, ot, or, ob) -> {
          if (camera != null && (r - l != or - ol || b - t != ob - ot)) camera.resize();
        });
    controls = line(true);
    controls.setBackground(
        new GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM, new int[] {shade & 0xffffff, shade}));
    root.addView(controls, new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM));
    note = label("", 11, foreground);
    note.setSingleLine(true);
    note.setEllipsize(android.text.TextUtils.TruncateAt.END);
    if (dark) note.setShadowLayer(4, 0, 1, Color.BLACK);
    note.setBackground(shape(overlay, 12));
    note.setPadding(dp(9), 0, dp(9), 0);
    controls.addView(note, new LinearLayout.LayoutParams(-2, dp(23)));
    LinearLayout tools = line(false);
    tools.setPadding(0, dp(4), 0, 0);
    light = key("Light", "Torch", 12, false);
    session = key("Session", "Session", 12, false);
    add(tools, light, 1.2f, 38);
    add(tools, key("−", "ZoomOut", 20, false), .75f, 38);
    add(tools, key("+", "ZoomIn", 20, false), .75f, 38);
    add(tools, session, 1.5f, 38);
    controls.addView(tools);
    LinearLayout bottom = line(false);
    bottom.setPadding(0, dp(7), 0, 0);
    record = key("Video", "Record", 13, false);
    record.setOnClickListener(v -> action(camera.streaming() ? "SwitchCamera" : "Record"));
    shutter = key("", "CenterButton", 16, true);
    shutter.setOnLongClickListener(
        v -> {
          action("CaptureSave");
          return true;
        });
    add(bottom, record, 1, 48);
    add(bottom, shutter, 1.55f, 57);
    add(bottom, key("Copy", "CaptureCopy", 13, false), 1, 48);
    controls.addView(bottom);
    safe(0, 0, 0, 0);
    root.setOnApplyWindowInsetsListener(
        (v, insets) -> {
          int l = 0, t = 0, r = 0, b = 0;
          if (Build.VERSION.SDK_INT >= 28 && insets.getDisplayCutout() != null) {
            DisplayCutout d = insets.getDisplayCutout();
            l = d.getSafeInsetLeft();
            t = d.getSafeInsetTop();
            r = d.getSafeInsetRight();
            b = d.getSafeInsetBottom();
          }
          safe(l, t, r, b);
          return insets;
        });
    setContentView(root);
  }

  int insetTop;

  void readViewfinderSettings() {
    clean = !link.prefs.getBoolean("showControls", true);
    showLens = link.prefs.getBoolean("showLens", true);
    showHint = link.prefs.getBoolean("showHint", true);
  }

  void safe(int l, int t, int r, int b) {
    insetTop = t;
    top.setPadding(l + dp(5), t + dp(6), r + dp(5), dp(7));
    controls.setPadding(l + dp(6), 0, r + dp(6), b + dp(8));
    chrome();
  }

  void chrome() {
    top.setVisibility(clean ? View.GONE : View.VISIBLE);
    controls.setVisibility(clean ? View.GONE : View.VISIBLE);
    FrameLayout.LayoutParams p = (FrameLayout.LayoutParams) mode.getLayoutParams();
    p.topMargin = insetTop + dp(clean ? 6 : 50);
    mode.setLayoutParams(p);
    render();
  }

  void toggleFrame() {
    boolean fit = !link.prefs.getBoolean("fit", false);
    link.prefs.edit().putBoolean("fit", fit).apply();
    camera.resize();
    link.message(fit ? "Full frame · all edges visible" : "Fill screen · preview crop only");
    render();
  }

  void immersive() {
    if (Build.VERSION.SDK_INT >= 30) {
      getWindow().setDecorFitsSystemWindows(false);
      WindowInsetsController c = getWindow().getInsetsController();
      if (c != null) {
        c.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
        c.hide(WindowInsets.Type.systemBars());
      }
    } else {
      getWindow()
          .getDecorView()
          .setSystemUiVisibility(
              View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                  | View.SYSTEM_UI_FLAG_FULLSCREEN
                  | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                  | View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                  | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                  | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION);
    }
  }

  @Override
  public void onWindowFocusChanged(boolean focus) {
    super.onWindowFocusChanged(focus);
    if (focus && root != null) immersive();
  }

  // Avoid emitting a stream of redundant accessibility events on an idle viewfinder.
  private static void display(TextView view, String value) {
    if (!value.contentEquals(view.getText())) view.setText(value);
  }

  private static void color(TextView view, int value) {
    if (view.getCurrentTextColor() != value) view.setTextColor(value);
  }

  private ShutterAction centerButton() {
    return ShutterAction.resolve(
        camera.streaming(), camera.video(), link.queue.active(), link.connected());
  }

  void render() {
    Spool q = link.queue;
    display(status, link.status());
    color(status, link.connected() ? MINT : SUB);
    display(
        queue,
        q.interrupted() > 0
            ? "!  Review"
            : q.size() == 0 ? "Outbox" : "↑  " + q.size() + " queued");
    display(session, q.active() ? "End  ·  " + q.count() : "Session");
    color(session, q.active() ? MINT : foreground);
    color(light, camera.torch ? MINT : foreground);
    // Only the idle cards are optional. Keep camera faults, REC and LIVE visible even
    // with every control hidden. In that case the top badge also carries brief feedback.
    boolean notice = SystemClock.elapsedRealtime() < link.noticeUntil;
    boolean active = camera.video() || camera.streaming();
    boolean feedback = clean && !active && notice;
    boolean badge = showLens || !camera.lensReadout() || countdown > 0 || feedback;
    mode.setVisibility(badge ? View.VISIBLE : View.GONE);
    if (badge) {
      display(
          mode,
          countdown > 0 && !active
              ? "Timer   " + countdown
              : feedback
                  ? link.notice
                  : camera.mode() + (link.prefs.getBoolean("fit", false) ? "  ·  Fit" : ""));
      color(mode, active ? RED : foreground);
    }
    display(shutter, centerButton().label);
    display(record, camera.streaming() ? "Flip" : camera.video() ? "Stop" : "Video");
    color(record, camera.video() ? RED : foreground);

    // Review belongs to the queue button. An interrupted file can stay there
    // across restarts, but must never make an unrelated idle hint visible.
    String text = notice ? link.notice : viewfinderNote(q);
    note.setVisibility(text.isEmpty() ? View.GONE : View.VISIBLE);
    display(note, text);
  }

  private String viewfinderNote(Spool q) {
    String galleryError = link.galleryError;
    if (!galleryError.isEmpty()) return "Gallery · " + galleryError;
    if (q.active()) return "Session  ·  " + q.count() + " saved  ·  originals only";
    if (camera.video()) return "Recording on phone";
    if (camera.streaming()) return "Live to primary PC";
    return showHint ? link.idleHint() : "";
  }

  @Override
  public void onCreate(Bundle state) {
    link = (Link) getApplication();
    dark = link.prefs == null || link.prefs.getBoolean("dark", true);
    foreground = dark ? Color.WHITE : 0xff10282c;
    panel = dark ? 0xc30b171c : 0xeaf6fbfa;
    shade = dark ? 0x94030a0f : 0x8cdef0ec;
    overlay = dark ? 0xae0b1417 : 0xe7fafdfc;
    if (!dark) {
      setTheme(R.style.CameraLightTheme);
      INK = Color.WHITE;
      MINT = 0xff00604d;
      SUB = 0xff3b595a;
      RED = 0xffaa281b;
    }
    super.onCreate(state);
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

    if (Build.VERSION.SDK_INT >= 28) {
      WindowManager.LayoutParams params = getWindow().getAttributes();
      params.layoutInDisplayCutoutMode =
          Build.VERSION.SDK_INT >= 30
              ? WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
              : WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
      getWindow().setAttributes(params);
    }
    readViewfinderSettings();
    layout();
    immersive();
    if (!allowed() || legacyStorageRequired()) permissions();
    shortcuts();
  }

  boolean legacyStorageRequired() {
    return Build.VERSION.SDK_INT < 29
        && checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE)
            != PackageManager.PERMISSION_GRANTED;
  }

  void permissions() {
    requestPermissions(
        legacyStorageRequired()
            ? new String[] {Manifest.permission.CAMERA, Manifest.permission.WRITE_EXTERNAL_STORAGE}
            : new String[] {Manifest.permission.CAMERA},
        77);
  }

  boolean allowed() {
    return checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED;
  }

  @Override
  public void onRequestPermissionsResult(int request, String[] p, int[] results) {
    super.onRequestPermissionsResult(request, p, results);
    if (request == 78) {
      if (grantingMic != null && grantingMic == link.primary) {
        setMicrophone(Microphone.allowed(link));
        if (!Microphone.allowed(link)) link.message("Mic off · allow in App permissions");
      }
      grantingMic = null;
      return;
    }
    link.publish();
    if (allowed()) camera.open();
    else camera.state = "Tap to allow camera";
  }

  @Override
  protected void onNewIntent(Intent intent) {
    super.onNewIntent(intent);
    // Repeated Home presses return to the existing viewfinder without restarting Camera2.
    if (Intent.ACTION_MAIN.equals(intent.getAction()) && intent.hasCategory(Intent.CATEGORY_HOME)
        && homePanel != null) homePanel.dismiss();
  }

  @Override
  public void onStart() {
    super.onStart();
    if (camera == null) return;
    current = new WeakReference<>(this);
    visible = true;
    // Long-press is temporary. Reopening the camera restores the chosen layout.
    readViewfinderSettings();
    chrome();
    link.setForeground(true);
    angles.enable();
    camera.open();
    main.removeCallbacks(tick);
    tick.run();
  }

  @Override
  protected void onResume() {
    super.onResume();
    // Recheck after returning from Android's Home settings. Dialogs and the IME
    // keep their own Back handling above the viewfinder.
    if (Build.VERSION.SDK_INT >= 33 && camera != null && HomeApps.selected(this))
      removeHomeBack = registerHomeBack();
  }

  @android.annotation.TargetApi(33)
  private Runnable registerHomeBack() {
    android.window.OnBackInvokedDispatcher dispatcher = getOnBackInvokedDispatcher();
    android.window.OnBackInvokedCallback callback = this::onBackPressed;
    dispatcher.registerOnBackInvokedCallback(
        android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT, callback);
    return () -> dispatcher.unregisterOnBackInvokedCallback(callback);
  }

  @Override
  protected void onPause() {
    if (removeHomeBack != null) {
      removeHomeBack.run();
      removeHomeBack = null;
    }
    super.onPause();
  }

  @Override
  public void onBackPressed() {
    if (camera == null || !HomeApps.selected(this)) super.onBackPressed();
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
    // Resolve at press time, including when the viewfinder controls are hidden.
    if ("CenterButton".equals(id)) id = centerButton().action;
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
                  : link.connected() ? "Sending originals" : "Queued for Linux");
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
    dialog.setOnDismissListener(d -> {
      dialogs--;
      if (homePanel == dialog) homePanel = null;
    });
    dialog.show();
    return dialog;
  }

  Switch option(LinearLayout list, String title, boolean value) {
    Switch toggle = new Switch(this);
    toggle.setText(title);
    toggle.setTextColor(foreground);
    toggle.setTextSize(15);
    toggle.setSwitchPadding(dp(10));
    toggle.setChecked(value);
    toggle.setMinHeight(dp(48));
    list.addView(toggle, new LinearLayout.LayoutParams(-1, -2));
    return toggle;
  }

  void viewfinderSettings() {
    ScrollView scroll = new ScrollView(this);
    LinearLayout list = line(true);
    list.setPadding(dp(20), dp(6), dp(20), dp(6));
    scroll.addView(list);
    Switch launch = option(list, "Show controls on launch", link.prefs.getBoolean("showControls", true));
    Switch lens = option(list, "Show zoom and EV", showLens);
    Switch hint = option(list, "Show focus hint", showHint);
    Switch theme = option(list, "Dark mode", dark);
    boolean canSwitch = !camera.streaming() && !camera.busy() && !camera.video();
    theme.setEnabled(canSwitch);
    theme.setAlpha(canSwitch ? 1f : .55f);
    TextView help = label(canSwitch ? "Hold the preview to show or hide controls."
        : "Finish capturing before changing the theme.", 12, SUB);
    help.setPadding(0, dp(5), 0, dp(4));
    list.addView(help);
    show(
        new AlertDialog.Builder(this)
            .setTitle("Viewfinder")
            .setView(scroll)
            .setNegativeButton("Cancel", null)
            .setPositiveButton(
                "Save",
                (dialog, which) -> {
                  boolean change = theme.isChecked() != dark && !camera.streaming()
                      && !camera.busy() && !camera.video();
                  link.prefs
                      .edit()
                      .putBoolean("dark", change ? !dark : dark)
                      .putBoolean("showControls", launch.isChecked())
                      .putBoolean("showLens", lens.isChecked())
                      .putBoolean("showHint", hint.isChecked())
                      .apply();
                  readViewfinderSettings();
                  chrome();
                  if (change) recreate();
                }));
  }

  void setMicrophone(boolean on) {
    Link.Target pc = link.primary;
    if (pc == null) return;
    if (on && !Microphone.allowed(link)) {
      grantingMic = pc;
      requestPermissions(new String[] {Manifest.permission.RECORD_AUDIO}, 78);
      return;
    }
    link.prefs.edit().putBoolean("mic." + pc.peer.pin, on).apply();
    camera.setAudio(on);
    link.message(on ? "Webcam mic enabled" : "Webcam mic off");
    render();
  }

  void webcamSettings() {
    ScrollView scroll = new ScrollView(this);
    LinearLayout list = line(true);
    list.setPadding(dp(20), dp(5), dp(20), dp(5));
    scroll.addView(list);
    Link.Target pc = link.primary;
    boolean enabled = Microphone.enabled(link, pc);
    Switch mic = option(list, "Use phone microphone", enabled);
    mic.setEnabled(pc != null);
    TextView hint = label(
        pc == null ? "Pair a computer to enable audio."
            : "Only while live to " + pc.label()
                + ". Tap LIVE to mute. Choose Meowgi Microphone in your call.", 12, SUB);
    hint.setPadding(0, 0, 0, dp(6));
    list.addView(hint);
    Switch small = option(list, "Use 480p instead of 720p", link.prefs.getBoolean("small", false));
    list.addView(label("Resolution applies on the next stream.", 12, SUB));
    Switch restart = option(list, "Restart webcam on flip",
        link.prefs.getBoolean("restartOnFlip", false));
    list.addView(label("Try this if you see stripes after flipping. Audio reconnects too. "
        + "Check the selected mic in your call.", 12, SUB));
    show(new AlertDialog.Builder(this)
        .setTitle("Webcam settings")
        .setView(scroll)
        .setNegativeButton("Cancel", null)
        .setPositiveButton("Save", (d, n) -> {
          link.prefs.edit().putBoolean("small", small.isChecked())
              .putBoolean("restartOnFlip", restart.isChecked()).apply();
          if (pc != null && pc == link.primary && enabled != mic.isChecked())
            setMicrophone(mic.isChecked());
        }));
  }

  void menu(boolean pin) {
    boolean home = !pin && HomeApps.selected(this);
    List<String> names = new ArrayList<>(Arrays.asList(Actions.LABELS));
    if (!pin) {
      names.add(0, link.prefs.getBoolean("fit", false) ? "Fill screen" : "Show full frame");
      names.add(1, "Computers");
      names.add(2, "Viewfinder settings");
      names.add(3, "Webcam settings");
      if (!home) names.add("Pin an action to home screen");
    }
    AlertDialog.Builder menu = new AlertDialog.Builder(this);
    if (home) menu.setNeutralButton("Apps", (d, n) -> homePanel = HomeApps.open(this));
    AlertDialog dialog = show(
        menu.setTitle(pin ? "Pin shortcut" : "Camera actions")
            .setItems(
                names.toArray(new String[0]),
                (d, n) -> {
                  if (!pin) {
                    if (n == 0) {
                      toggleFrame();
                      return;
                    }
                    if (n == 1) {
                      connection();
                      return;
                    }
                    if (n == 2) {
                      viewfinderSettings();
                      return;
                    }
                    if (n == 3) {
                      webcamSettings();
                      return;
                    }
                    n -= 4;
                  }
                  if (n == Actions.IDS.length) {
                    menu(true);
                    return;
                  }
                  if (pin) {
                    ShortcutManager sm = getSystemService(ShortcutManager.class);
                    if (sm.isRequestPinShortcutSupported())
                      sm.requestPinShortcut(shortcut(n), null);
                    else link.message("Launcher cannot pin shortcuts");
                  } else action(Actions.IDS[n]);
                }));
    if (home) homePanel = dialog;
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
      List<String> ids = Arrays.asList(Actions.IDS);
      for (String id : new String[] {"CenterButton", "CaptureCopy", "Record", "Session"})
        if (list.size() < sm.getMaxShortcutCountPerActivity()) list.add(shortcut(ids.indexOf(id)));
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
    text.append("Phone gallery · ").append(link.queue.galleryCount()).append(" pending\n");
    if (!link.galleryError.isEmpty()) text.append(link.galleryError).append("\n");
    for (Link.Target t : link.targets)
      text.append(t.label()).append(" · ").append(t.pending()).append(" pending\n");
    if (link.queue.unassigned() > 0)
      text.append(link.queue.unassigned()).append(" waiting for first PC\n");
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
    List<String> interrupted = link.queue.interruptedIds();
    AlertDialog.Builder b =
        new AlertDialog.Builder(this)
            .setTitle("Transfer queue")
            .setPositiveButton(
                "Retry",
                (d, which) -> {
                  if (legacyStorageRequired()) permissions();
                  link.restart();
                  link.schedule();
                })
            .setNegativeButton("Close", null);
    if (link.queue.size() > 0 || !interrupted.isEmpty())
      b.setNeutralButton(
          "Export",
          (d, which) -> {
            startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE), 81);
          });
    if (interrupted.isEmpty()) {
      show(b.setMessage(text));
      return;
    }

    // Keep the recovery action above the transfer list on small screens.
    ScrollView scroll = new ScrollView(this);
    LinearLayout list = line(true);
    list.setPadding(dp(20), dp(8), dp(20), dp(4));
    scroll.addView(list);
    int count = interrupted.size();
    list.addView(label(count == 1 ? "1 interrupted capture" : count + " interrupted captures",
        16, foreground));
    TextView help = label("Export copies what is available. Retry sends completed captures only.",
        13, SUB);
    help.setPadding(0, dp(5), 0, dp(6));
    list.addView(help);
    Button discard = new Button(this, null, android.R.attr.borderlessButtonStyle);
    discard.setText("Discard interrupted…");
    discard.setAllCaps(false);
    discard.setTextColor(RED);
    discard.setMinHeight(dp(48));
    list.addView(discard, new LinearLayout.LayoutParams(-1, -2));
    for (String key : interrupted)
      text.append("\nInterrupted · ").append(key.substring(0, Math.min(8, key.length())));
    TextView details = label(text.toString(), 14, foreground);
    details.setGravity(Gravity.START);
    details.setPadding(0, dp(8), 0, dp(6));
    list.addView(details, new LinearLayout.LayoutParams(-1, -2));
    AlertDialog review = show(b.setView(scroll));
    discard.setOnClickListener(v -> confirmDiscard(review, interrupted));
  }

  private void confirmDiscard(AlertDialog review, List<String> interrupted) {
    int count = interrupted.size();
    String what = count == 1 ? "1 interrupted capture" : count + " interrupted captures";
    AlertDialog confirm = show(new AlertDialog.Builder(this)
        .setTitle("Discard " + what + "?")
        .setMessage("This permanently deletes the unfinished data on this phone. "
            + "Completed transfers, queued captures and gallery files are kept. "
            + "Cancel and choose Export first if you want a copy.")
        .setNegativeButton("Cancel", null)
        .setPositiveButton("Discard", (dialog, which) -> {
          review.dismiss();
          link.disk.execute(() -> {
            try {
              int removed = link.queue.discardInterrupted(interrupted);
              link.message(removed == count ? "Discarded " + what
                  : "Some items could not be removed · check Review");
            } catch (IOException | SecurityException e) {
              link.message("Could not confirm cleanup · check outbox");
            }
          });
        }));
    confirm.getButton(AlertDialog.BUTTON_POSITIVE).setTextColor(RED);
    confirm.getButton(AlertDialog.BUTTON_NEGATIVE).requestFocus();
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

  interface Setting {
    void apply() throws Exception;
  }

  void setting(Setting setting) {
    try {
      setting.apply();
      render();
    } catch (Exception e) {
      link.message(Link.shortError(e));
    }
  }

  void connection() {
    if (camera.streaming() || camera.video() || camera.busy()) {
      link.message("Finish capture first");
      return;
    }
    if (link.primary == null) {
      find();
      return;
    }
    ArrayList<Link.Target> all = new ArrayList<>(link.targets);
    List<String> choices = new ArrayList<>();
    choices.add("＋  Add computer");
    for (Link.Target t : all) {
      String role = t == link.primary ? "Primary" : t.receive ? "Mirror" : "Paired";
      choices.add(
          t.label()
              + "  ·  "
              + role
              + "\n"
              + (t.connected ? "Online" : "Offline")
              + "  ·  "
              + t.pending()
              + " queued  ·  "
              + t.peer.pin.substring(0, 4));
    }
    show(
        new AlertDialog.Builder(this)
            .setTitle("Computers")
            .setItems(
                choices.toArray(new String[0]),
                (d, i) -> {
                  if (i == 0) find();
                  else computer(all.get(i - 1));
                })
            .setNegativeButton("Close", null));
  }

  void computer(Link.Target t) {
    boolean primary = t == link.primary;
    List<String> ops = new ArrayList<>();
    if (!primary) {
      ops.add("Make primary");
      ops.add(t.receive ? "Stop mirroring new captures" : "Mirror new captures");
    }
    ops.add("Reconnect");
    ops.add("Forget this computer");
    String title = (t.name.isEmpty() ? "" : t.name + "  ·  ") + t.peer.host;
    LinearLayout header = line(true);
    header.setPadding(dp(8), dp(12), dp(8), dp(6));
    header.addView(label(title, 16, foreground));
    header.addView(label(formatPin(t.peer.pin), 12, MINT));
    header.addView(
        label(
            primary
                ? "Receives originals, clipboard actions and webcam"
                : t.receive ? "Receives originals only" : "Connected without new transfers",
            12,
            SUB));
    if (!t.error.isEmpty()) header.addView(label(t.error, 12, RED));
    show(
        new AlertDialog.Builder(this)
            .setCustomTitle(header)
            .setNegativeButton("Close", null)
            .setItems(
                ops.toArray(new String[0]),
                (d, n) -> {
                  if (!primary && n == 0) {
                    show(
                        new AlertDialog.Builder(this)
                            .setTitle("Use " + t.label() + " as primary?")
                            .setMessage(
                                "Copy, paste and webcam will go here. The previous primary will"
                                    + " keep receiving originals until you stop mirroring.")
                            .setPositiveButton("Switch", (a, b) -> setting(() -> link.select(t)))
                            .setNegativeButton("Cancel", null));
                    return;
                  }
                  if (!primary && n == 1) {
                    setting(() -> link.receive(t, !t.receive));
                    return;
                  }
                  if (n == ops.size() - 2) {
                    t.restart();
                    return;
                  }
                  String next = "";
                  if (primary)
                    for (Link.Target other : link.targets)
                      if (other != t) {
                        next = " " + other.label() + " will become primary.";
                        break;
                      }
                  show(
                      new AlertDialog.Builder(this)
                          .setTitle("Forget " + t.label() + "?")
                          .setMessage(
                              "Cancel "
                                  + t.pending()
                                  + " pending transfers to this PC. Phone gallery copies and other"
                                  + " computers are unaffected."
                                  + next)
                          .setPositiveButton("Forget", (a, b) -> setting(() -> link.forget(t)))
                          .setNegativeButton("Cancel", null));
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
                            if (address.length() == 0
                                && !address.isFocused()
                                && link.primary == null) address.setText(ip);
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
        link.primary != null
            ? "\nAdditional PCs receive new originals only."
            : link.queue.unassigned() > 0
                ? "\n" + link.queue.unassigned() + " pending files will be sent."
                : "";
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
