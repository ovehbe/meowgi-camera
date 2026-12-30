package dev.meowgi.camera;

import android.app.Application;
import android.app.job.*;
import android.content.*;
import android.os.Build;
import android.os.SystemClock;
import java.io.*;
import java.util.*;
import java.util.concurrent.*;
import org.json.*;

public final class Link extends Application {
  static final int JOB = 4707;
  SharedPreferences prefs;
  Spool queue;

  volatile Target primary;
  final List<Target> targets = new CopyOnWriteArrayList<>();
  private Gallery gallery;
  private final ScheduledThreadPoolExecutor album = new ScheduledThreadPoolExecutor(1);
  private final java.util.concurrent.atomic.AtomicBoolean saving =
      new java.util.concurrent.atomic.AtomicBoolean();
  volatile boolean foreground, finalizing;
  volatile long jobUntil;
  volatile String notice = "", error = "", galleryError = "";
  volatile long noticeUntil;
  final Object wake = new Object();
  final Set<Wire> sockets = ConcurrentHashMap.newKeySet();
  final ExecutorService disk = Executors.newSingleThreadExecutor();
  final ExecutorService network = Executors.newCachedThreadPool();
  private String device;

  static class Command {
    final String id, action;
    final long time;
    final int count;
    final CountDownLatch ready = new CountDownLatch(1);
    volatile String ticket = "";

    Command(String key, String mode, int n) {
      id = key;
      action = mode;
      count = n;
      time = SystemClock.elapsedRealtime();
    }

    long age() {
      return SystemClock.elapsedRealtime() - time;
    }
  }

  @Override
  public void onCreate() {
    super.onCreate();
    prefs = getSharedPreferences("computer", MODE_PRIVATE);
    device = prefs.getString("device", Spool.id());
    prefs.edit().putString("device", device).commit();

    try {
      queue = new Spool(new File(getFilesDir(), "outbox"));
      gallery = new Gallery(this, queue);
      JSONArray data = new JSONArray(prefs.getString("computers", "[]"));
      for (int n = 0; n < data.length(); n++) {
        JSONObject d = data.getJSONObject(n);
        Target target =
            new Target(
                d.getString("host"),
                d.getString("pin"),
                d.getString("token"),
                d.optString("name", ""),
                d.optBoolean("receive", true));
        targets.add(target);
        if (target.peer.pin.equals(prefs.getString("main", ""))) primary = target;
      }
      if (targets.isEmpty() && prefs.contains("token")) {
        primary =
            new Target(
                prefs.getString("host", ""),
                prefs.getString("pin", ""),
                prefs.getString("token", ""),
                "",
                true);
        targets.add(primary);
        persist();
      }
      if (primary == null && !targets.isEmpty()) primary = targets.get(0);
      if (primary != null) primary.receive = true;
      reconcile();
    } catch (Exception e) {
      error = "Check storage and reopen";
      queue = null;
      return;
    }
    for (Target target : targets) target.start();
    publish();
    schedule();
  }

  private synchronized void reconcile() throws Exception {
    Set<String> pins = new HashSet<>();
    for (Target t : targets) pins.add(t.peer.pin);
    queue.reconcile(primary == null ? null : primary.peer.pin, pins);
  }

  private synchronized void persist() throws Exception {
    JSONArray data = new JSONArray();
    for (Target t : targets)
      data.put(
          new JSONObject()
              .put("host", t.peer.host)
              .put("pin", t.peer.pin)
              .put("token", t.peer.token)
              .put("receive", t.receive)
              .put("name", t.name));
    if (!prefs
        .edit()
        .putString("computers", data.toString())
        .putString("main", primary == null ? "" : primary.peer.pin)
        .remove("token")
        .remove("pin")
        .remove("host")
        .commit()) throw new IOException("Could not save computers");
  }

  synchronized void pair(String host, String pin, String code) throws Exception {
    Wire.Peer probe = new Wire.Peer(host, Wire.PORT, device, pin, "");
    String token = probe.pair(Build.MODEL, code);
    Target old = null;
    for (Target t : targets) if (pin.equals(t.peer.pin)) old = t;
    Target next = new Target(host, pin, token, probe.computer, old == null || old.receive);
    if (old != null) {
      old.stop();
      targets.remove(old);
    }
    if (primary == null || primary == old) primary = next;
    targets.add(next);
    persist();
    reconcile();
    next.start();
    signal();
    schedule();
  }

  synchronized void select(Target t) throws Exception {
    if (!targets.contains(t)) return;
    Target old = primary;
    if (old != null && old != t) old.restart();
    primary = t;
    t.receive = true;
    persist();
    signal();
  }

  synchronized void receive(Target t, boolean accept) throws Exception {
    if (!targets.contains(t) || t == primary) return;
    t.receive = accept;
    persist();
    signal();
  }

  synchronized void forget(Target t) throws Exception {
    t.stop();
    targets.remove(t);
    prefs.edit().remove("mic." + t.peer.pin).apply();
    if (t == primary) {
      primary = targets.isEmpty() ? null : targets.get(0);
      if (primary != null) primary.receive = true;
    }
    persist();
    reconcile();
    signal();
  }

  boolean connected() {
    Target t = primary;
    return t != null && t.connected;
  }

  int online() {
    int n = 0;
    for (Target t : targets) if (t.connected) n++;
    return n;
  }

  String status() {
    Target main = primary;
    if (main == null) return "Pair Linux";
    if (targets.size() == 1) return main.connected ? "●  Online" : "○  Offline";
    return (main.connected ? "●  " : "○  ") + online() + " / " + targets.size() + " PCs";
  }

  String detail() {
    if (!galleryError.isEmpty()) return "Gallery · " + galleryError;
    Target t = primary;
    if (t == null) return "Saved on phone  ·  tap Pair Linux";
    if (!t.videoProgress.isEmpty()) return t.videoProgress;
    if (!t.error.isEmpty()) return t.error;
    if (!t.connected) return "Waiting for " + t.label() + "  ·  saving locally";
    return targets.size() == 1
        ? "Tap to focus  ·  hold preview to hide controls"
        : "Primary  ·  " + t.label();
  }

  synchronized Spool.Item begin(String ext) throws Exception {
    ArrayList<String> to = new ArrayList<>();
    for (Target t : targets) if (t.receive) to.add(t.peer.pin);
    return queue.begin(ext, to);
  }

  void publish() {
    if (queue == null || !saving.compareAndSet(false, true)) return;
    album.execute(
        () -> {
          boolean failed = false;
          try {
            for (Spool.Item i : queue.galleryQueue()) {
              try {
                gallery.save(i);
              } catch (Exception e) {
                failed = true;
                galleryError = shortError(e);
                if (e instanceof IOException || e instanceof SecurityException) break;
              }
            }
            if (!failed) galleryError = "";
          } finally {
            saving.set(false);
            if (queue.galleryCount() > 0) {
              if (!failed) publish();
              else if (foreground || jobUntil > SystemClock.elapsedRealtime())
                album.schedule(this::publish, 20, TimeUnit.SECONDS);
            }
            signal();
          }
        });
  }

  void restart() {
    for (Target t : targets) t.restart();
    for (Wire w : sockets) network.execute(w::close);
    publish();
    signal();
  }

  boolean pendingWork() {
    if (queue == null) return false;
    if (queue.galleryCount() > 0) return true;
    return primary != null && queue.size() > 0;
  }

  void arm(Spool.Item item, String action) {
    Target t = primary;
    if (t != null) t.arm(item, action);
  }

  void batch(boolean paste) {
    Target t = primary;
    if (t != null) t.batch(paste);
    else message("Pair Linux first");
  }

  void done(Spool.Item i) throws Exception {
    queue.finish(i);
    publish();
    signal();
    schedule();
    if (!connected()) message("Saved offline · " + queue.size() + " queued");
  }

  void abort(Spool.Item i) {
    queue.abort(i);
    if (i != null) for (Target t : targets) t.fresh.remove(i.id);
  }

  void message(String text) {
    notice = text;
    noticeUntil = SystemClock.elapsedRealtime() + 2400;
  }

  void setForeground(boolean state) {
    foreground = state;
    if (!state) schedule();
    else publish();
    signal();
  }

  void signal() {
    synchronized (wake) {
      wake.notifyAll();
    }
  }

  private void pause(long ms) {
    synchronized (wake) {
      try {
        wake.wait(ms);
      } catch (InterruptedException ignored) {
      }
    }
  }

  void schedule() {
    JobScheduler js = getSystemService(JobScheduler.class);
    if (!pendingWork() || js.getPendingJob(JOB) != null) return;
    JobInfo.Builder job =
        new JobInfo.Builder(JOB, new ComponentName(this, DeliveryJob.class))
            .setPersisted(true)
            .setMinimumLatency(3000)
            .setBackoffCriteria(15000, JobInfo.BACKOFF_POLICY_LINEAR);
    if (queue.galleryCount() == 0) job.setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY);
    js.schedule(job.build());
  }

  final class Target {
    final Wire.Peer peer;
    final String name;
    volatile boolean receive, connected, stopped;
    volatile int revision;
    volatile String error = "", videoProgress = "";
    final BlockingQueue<Command> commands = new LinkedBlockingQueue<>();
    final ConcurrentHashMap<String, Command> fresh = new ConcurrentHashMap<>();
    final Set<Wire> sockets = ConcurrentHashMap.newKeySet();
    final Map<String, Long> retry = new ConcurrentHashMap<>();

    Target(String host, String pin, String token, String computer, boolean receive) {
      peer = new Wire.Peer(host, Wire.PORT, device, pin, token);
      name = computer;
      this.receive = receive;
    }

    String label() {
      return name.isEmpty() ? peer.host : name;
    }

    int pending() {
      return queue.countFor(peer.pin);
    }

    void start() {
      network.execute(this::control);
      network.execute(() -> transfer("jpg"));
      network.execute(() -> transfer("mp4"));
    }

    void stop() {
      stopped = true;
      restart();
    }

    boolean working() {
      return !stopped
          && (foreground || (SystemClock.elapsedRealtime() < jobUntil && pending() > 0));
    }

    void restart() {
      connected = false;
      revision++;
      retry.clear();
      fresh.clear();
      commands.clear();
      for (Wire w : sockets) network.execute(w::close);
      signal();
    }

    void arm(Spool.Item item, String action) {
      if (!connected || action.equals("save") || queue.active()) return;
      Command c = new Command(item.id, action, 0);
      fresh.put(item.id, c);
      commands.offer(c);
    }

    void batch(boolean paste) {
      if (!connected) {
        message("Offline · originals queued");
        return;
      }
      if (queue.count() == 0) {
        message("No session captures");
        return;
      }
      commands.offer(new Command(queue.sid(), paste ? "attach" : "batch", queue.count()));
    }

    private void control() {
      while (!stopped) {
        if (!working()) {
          pause(10000);
          continue;
        }
        int rev = revision;
        Wire wire = null;
        try {
          wire = peer.open("control", 0);
          sockets.add(wire);
          if (!working() || rev != revision) continue;
          connected = true;
          error = "";
          signal();
          long last = 0;
          int pending = -1;
          while (working() && rev == revision) {
            long now = SystemClock.elapsedRealtime();
            if (pending() != pending || now - last > 3500) {
              pending = pending();
              last = now;
              wire.ask(new JSONObject().put("op", "ping").put("pending", pending));
            }
            Command c = commands.poll(300, TimeUnit.MILLISECONDS);
            if (c == null) continue;
            try {
              if (primary != this || c.age() > 900) continue;
              if (c.count > 0) {
                JSONObject r =
                    wire.ask(
                        new JSONObject()
                            .put("op", "batch")
                            .put("session", c.id)
                            .put("count", c.count)
                            .put("paste", c.action.equals("attach")));
                message(r.getString("result"));
              } else {
                JSONObject r =
                    wire.ask(
                        new JSONObject().put("op", "arm").put("id", c.id).put("action", c.action));
                c.ticket = r.getString("ticket");
              }
            } catch (IOException e) {
              if ("Session still uploading".equals(e.getMessage()))
                message("Still sending · retry batch");
              else throw e;
            } finally {
              c.ready.countDown();
            }
          }
        } catch (Exception e) {
          if (e instanceof javax.net.ssl.SSLException) error = "Verify computer ID · pair again";
          else if (e.getMessage() != null && e.getMessage().contains("authorization"))
            error = "Pair again on computer";
        } finally {
          connected = false;
          fresh.clear();
          if (wire != null) {
            sockets.remove(wire);
            wire.close();
          }
        }
        if (working()) pause(2000);
      }
    }

    private Spool.Item next(String ext) {
      Spool.Item result = null;
      long now = SystemClock.elapsedRealtime();
      for (Spool.Item i : queue.list()) {
        if (!queue.needs(i, peer.pin) || !ext.equals(i.ext) || retry.getOrDefault(i.id, 0L) > now)
          continue;
        if (fresh.containsKey(i.id)) return i;
        if (result == null) result = i;
      }
      return result;
    }

    private void transfer(String ext) {
      boolean video = ext.equals("mp4");
      while (!stopped) {
        if (!working() || !connected) {
          pause(10000);
          continue;
        }
        if (video && next(ext) == null) {
          pause(900);
          continue;
        }
        final int rev = revision;
        Wire wire = null;
        Spool.Item item = null;
        try {
          wire = peer.open(video ? "video" : "photo", 0);
          sockets.add(wire);
          long last = SystemClock.elapsedRealtime();
          while (working() && connected && rev == revision) {
            item = next(ext);
            if (item == null) {
              if (video) break;
              if (SystemClock.elapsedRealtime() - last > 8000) {
                wire.ask(new JSONObject().put("op", "ping"));
                last = SystemClock.elapsedRealtime();
              }
              pause(350);
              continue;
            }
            JSONObject offer = item.offer();
            Command c = fresh.remove(item.id);
            if (c != null) c.ready.await(600, TimeUnit.MILLISECONDS);
            String ticket = c != null && c.age() < 3200 ? c.ticket : "";
            String result =
                wire.upload(
                    offer,
                    item.bytes,
                    ticket,
                    (n, total) -> {
                      if (revision != rev || !working()) throw new IOException("Paused");
                      if (video) videoProgress = "Video " + (100 * n / total) + "%";
                    });
            queue.ack(item, peer.pin);
            retry.remove(item.id);
            videoProgress = video ? "" : videoProgress;
            long ms = (System.nanoTime() - item.start) / 1000000L;
            if (primary == this && c != null && ms < 4500) message(result + " · " + ms + " ms");
            else if (primary == this && queue.size() == 0) message("All delivered");
            last = SystemClock.elapsedRealtime();
            item = null;
          }
        } catch (Exception e) {
          if (item != null) {
            retry.put(item.id, SystemClock.elapsedRealtime() + 5000);
            if (connected && working()) message(label() + " · " + shortError(e));
          }
          pause(1200);
        } finally {
          if (video) videoProgress = "";
          if (wire != null) {
            sockets.remove(wire);
            wire.close();
          }
        }
      }
    }
  }

  static String shortError(Exception e) {
    String m = e.getMessage();
    if (m == null || m.length() > 60) return "Check connection & storage";
    return m;
  }
}
