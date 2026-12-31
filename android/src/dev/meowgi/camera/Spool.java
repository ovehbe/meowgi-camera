package dev.meowgi.camera;

import java.io.*;
import java.nio.channels.FileChannel;
import java.nio.file.*;
import java.text.SimpleDateFormat;
import java.util.*;
import org.json.JSONArray;
import org.json.JSONObject;

/** A ticket exists before capture. Only finalized byte streams leave the phone. */
final class Spool {
  final File dir;
  private final File state;
  private JSONObject session;
  private final Map<String, Item> pending = new LinkedHashMap<>();
  private final Set<String> broken = new LinkedHashSet<>();

  static String id() {
    return UUID.randomUUID().toString().replace("-", "");
  }

  static final class Item {
    final String id, ext;
    final JSONObject meta;
    final File draft, bytes, info;
    final long start;
    // Private delivery state is kept out of the wire metadata.
    private final Set<String> due = new LinkedHashSet<>();
    private boolean waiting = true, published;
    private String uri = "";
    private JSONObject offer;

    Item(File dir, JSONObject data, long ns) throws Exception {
      start = ns;
      meta = data;
      JSONObject local = data.optJSONObject("_delivery");
      data.remove("_delivery");
      if (local != null) {
        waiting = local.getBoolean("waiting");
        published = local.getBoolean("gallery");
        uri = local.optString("uri", "");
        JSONArray a = local.getJSONArray("to");
        for (int n = 0; n < a.length(); n++) due.add(a.getString(n));
      }
      id = data.getString("id");
      ext = data.getString("ext");
      draft = new File(dir, id + ".writing");
      bytes = new File(dir, id + ".media");
      info = new File(dir, id + ".json");
    }

    synchronized JSONObject offer() throws Exception {
      if (offer == null)
        offer =
            new JSONObject(meta.toString())
                .put("size", bytes.length())
                .put("sha", Wire.digest(bytes));
      return offer;
    }

    JSONObject snapshot() throws Exception {
      JSONObject state =
          new JSONObject()
              .put("to", new JSONArray(due))
              .put("waiting", waiting)
              .put("gallery", published)
              .put("uri", uri);
      return new JSONObject(meta.toString()).put("_delivery", state);
    }
  }

  private static JSONObject read(File path) throws Exception {
    return new JSONObject(new String(Files.readAllBytes(path.toPath()), "UTF-8"));
  }

  private void sync() throws IOException {
    try (FileChannel c = FileChannel.open(dir.toPath(), StandardOpenOption.READ)) {
      c.force(true);
    }
  }

  private void write(File path, JSONObject m) throws Exception {
    File tmp = new File(dir, path.getName() + ".tmp");
    try (FileOutputStream f = new FileOutputStream(tmp)) {
      f.write(m.toString().getBytes("UTF-8"));
      f.getFD().sync();
    }
    if (!tmp.renameTo(path)) throw new IOException("Queue write failed");
    sync();
  }

  Spool(File path) throws Exception {
    dir = path;
    if (!dir.mkdirs() && !dir.isDirectory()) throw new IOException("Queue unavailable");
    state = new File(dir, "session");
    session = state.exists() ? read(state) : new JSONObject();
    File[] files = dir.listFiles();
    if (files == null) throw new IOException("Queue unavailable");
    Arrays.sort(files, Comparator.comparingLong(File::lastModified));
    for (File file : files) {
      String n = file.getName();
      if (n.endsWith(".json")) {
        try {
          Item i = new Item(dir, read(file), 0);
          if (!file.equals(i.info)) throw new IOException("Mismatched capture ID");
          if (i.bytes.isFile()) {
            pending.put(i.id, i);
            if (!sid().isEmpty()
                && sid().equals(i.meta.optString("session"))
                && count() < i.meta.getInt("seq")) {
              session.put("count", i.meta.getInt("seq"));
              write(state, session);
            }
          } else if (i.draft.length() > 0) broken.add(i.id);
          else file.delete();
        } catch (Exception e) {
          broken.add(n.substring(0, n.length() - 5));
        }
      } else if (n.endsWith(".media") && !new File(dir, n.replace(".media", ".json")).exists()) {
        file.delete(); // receipt committed before cleanup
      }
    }
  }

  synchronized boolean active() {
    return session.optBoolean("active");
  }

  synchronized int count() {
    return session.optInt("count");
  }

  synchronized String sid() {
    return session.optString("sid", "");
  }

  synchronized int size() {
    return pending.size();
  }

  synchronized int interrupted() {
    return broken.size();
  }

  synchronized List<String> interruptedIds() {
    return new ArrayList<>(broken);
  }

  // Only remove the exact interrupted IDs shown at confirmation. A stale
  // dialog must never discard newer failures or a finalized transfer.
  synchronized int discardInterrupted(Collection<String> confirmed) throws IOException {
    int removed = 0;
    for (String id : confirmed) {
      if (!broken.contains(id) || pending.containsKey(id) || !id.matches("[a-f0-9]{32}"))
        continue;
      Path base = dir.toPath();
      // Unreadable metadata can also raise Review. Protect any completed file
      // and its metadata even if it could not be loaded into pending.
      if (!Files.notExists(base.resolve(id + ".media"), LinkOption.NOFOLLOW_LINKS)) continue;
      try {
        // Remove the partial data first. On a crash, startup can clean up a
        // leftover empty ticket, whereas an orphaned draft would be invisible.
        Files.deleteIfExists(base.resolve(id + ".writing"));
        Files.deleteIfExists(base.resolve(id + ".json"));
        broken.remove(id);
        removed++;
      } catch (IOException | SecurityException e) {
        // Leave this item in Review and continue with the other confirmed IDs.
      }
    }
    if (removed > 0) sync();
    return removed;
  }

  synchronized List<Item> list() {
    return new ArrayList<>(pending.values());
  }

  synchronized void toggle() throws Exception {
    JSONObject m;
    if (active()) m = new JSONObject(session.toString()).put("active", false);
    else
      m =
          new JSONObject()
              .put("active", true)
              .put("sid", id())
              .put("count", 0)
              .put(
                  "stamp",
                  new SimpleDateFormat("yyyy-MM-dd_HH-mm-ss", Locale.US).format(new Date()));
    write(state, m);
    session = m;
  }

  synchronized Item begin(String ext) throws Exception {
    return begin(ext, Collections.emptyList());
  }

  synchronized Item begin(String ext, Collection<String> computers) throws Exception {
    long start = System.nanoTime();
    if (dir.getUsableSpace() < 32L * 1024 * 1024) throw new IOException("Storage low");
    JSONObject data =
        new JSONObject()
            .put("id", id())
            .put("taken", System.currentTimeMillis())
            .put("ext", ext)
            .put("session", active() ? sid() : "")
            .put("seq", active() ? count() + 1 : 0)
            .put("stamp", session.optString("stamp", ""));
    Item i = new Item(dir, data, start);
    i.due.addAll(computers);
    i.waiting = i.due.isEmpty();
    write(i.info, i.snapshot());
    return i;
  }

  synchronized void finish(Item i) throws Exception {
    if (i.draft.length() < 4) throw new IOException("Empty capture");
    try (RandomAccessFile f = new RandomAccessFile(i.draft, "rw")) {
      f.getFD().sync();
    }
    if (!i.draft.renameTo(i.bytes)) throw new IOException("Finalization failed");
    sync();
    if (!i.meta.getString("session").isEmpty() && sid().equals(i.meta.getString("session"))) {
      session.put("count", Math.max(count(), i.meta.getInt("seq")));
      write(state, session);
    }
    pending.put(i.id, i);
  }

  synchronized void abort(Item i) {
    if (i == null) return;
    if (i.bytes.exists()) pending.put(i.id, i);
    else if (i.draft.length() > 0) broken.add(i.id);
    else {
      i.draft.delete();
      i.info.delete();
    }
  }

  synchronized boolean needs(Item i, String pin) {
    return pending.get(i.id) == i && i.due.contains(pin);
  }

  synchronized int countFor(String pin) {
    int n = 0;
    for (Item i : pending.values()) if (i.due.contains(pin)) n++;
    return n;
  }

  synchronized int unassigned() {
    int n = 0;
    for (Item i : pending.values()) if (i.waiting) n++;
    return n;
  }

  synchronized int galleryCount() {
    int n = 0;
    for (Item i : pending.values()) if (!i.published) n++;
    return n;
  }

  synchronized List<Item> galleryQueue() {
    List<Item> items = new ArrayList<>();
    for (Item i : pending.values()) if (!i.published) items.add(i);
    return items;
  }

  // A 0.1 item has no routing metadata. Bind it only to its original or first PC.
  synchronized void reconcile(String primary, Set<String> trusted) throws Exception {
    for (Item i : list()) {
      if (i.waiting && primary != null) {
        i.waiting = false;
        i.due.add(primary);
        try {
          write(i.info, i.snapshot());
        } catch (Exception e) {
          i.waiting = true;
          i.due.remove(primary);
          throw e;
        }
      }
      for (String pin : new ArrayList<>(i.due)) if (!trusted.contains(pin)) ack(i, pin);
      retire(i);
    }
  }

  synchronized String galleryUri(Item i) {
    return i.uri;
  }

  synchronized void galleryUri(Item i, String value) throws Exception {
    String before = i.uri;
    i.uri = value;
    try {
      write(i.info, i.snapshot());
    } catch (Exception e) {
      i.uri = before;
      throw e;
    }
  }

  synchronized void published(Item i) throws Exception {
    if (pending.get(i.id) != i || i.published) return;
    i.published = true;
    try {
      write(i.info, i.snapshot());
    } catch (Exception e) {
      i.published = false;
      throw e;
    }
    retire(i);
  }

  synchronized void ack(Item i, String pin) throws Exception {
    if (pending.get(i.id) != i || !i.due.remove(pin)) return;
    try {
      write(i.info, i.snapshot());
    } catch (Exception e) {
      i.due.add(pin);
      throw e;
    }
    retire(i);
  }

  private void retire(Item i) throws IOException {
    if (pending.get(i.id) != i || !i.published || i.waiting || !i.due.isEmpty()) return;
    if (!i.info.delete()) throw new IOException("Cannot clear queue item");
    pending.remove(i.id);
    sync();
    i.bytes.delete();
  }
}
