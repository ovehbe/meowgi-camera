package dev.meowgi.camera;

import java.io.*;
import java.nio.file.*;
import java.util.*;
import org.json.JSONObject;

/** Exercise exactly the client and filesystem queue compiled into the APK. */
public final class SimPhone {
  static void check(boolean ok) {
    if (!ok) throw new AssertionError();
  }

  static void stage(Spool q, File source, String ext) throws Exception {
    Spool.Item i = q.begin(ext);
    Files.copy(source.toPath(), i.draft.toPath());
    q.finish(i);
  }

  public static void main(String[] args) throws Exception {
    String host = "127.0.0.1", pin = Wire.probe(host), device = Spool.id();
    File dir = new File(args[0], "queue"),
        photo = new File(args[0], "sample.jpg"),
        video = new File(args[0], "test.mp4");
    check(pin.equals(args[1]));
    String code = new BufferedReader(new InputStreamReader(System.in)).readLine();
    try {
      new Wire.Peer(host, Wire.PORT, device, "0".repeat(64), "").pair("test", code);
      throw new AssertionError("Changed peer accepted");
    } catch (javax.net.ssl.SSLException expected) {
    }
    String token = new Wire.Peer(host, Wire.PORT, device, pin, "").pair("Simulated F22", code);
    Wire.Peer pc = new Wire.Peer(host, Wire.PORT, device, pin, token);
    Spool q = new Spool(dir);
    q.toggle();
    String session = q.sid();
    stage(q, photo, "jpg");
    stage(q, video, "mp4");
    q = new Spool(dir);
    check(q.active() && q.count() == 2 && q.sid().equals(session));
    stage(q, photo, "jpg");
    q.toggle();
    q = new Spool(dir);
    check(!q.active() && q.count() == 3 && q.size() == 3);
    try (Wire ctl = pc.open("control", 0);
        Wire lane = pc.open("photo", 0)) {
      ctl.ask(new JSONObject().put("op", "ping").put("pending", q.size()));
      for (Spool.Item i : q.list()) {
        i.hash();
        if (i.ext.equals("mp4")) {
          try (Wire other = pc.open("video", 0)) {
            other.upload(i.meta, i.bytes, "", (a, b) -> {});
          }
        } else {
          check(lane.upload(i.meta, i.bytes, "", (a, b) -> {}).equals("Stored"));
          check(
              lane.upload(
                      i.meta,
                      i.bytes,
                      "",
                      (a, b) -> {
                        throw new AssertionError("Repeated bytes");
                      })
                  .equals("Stored"));
        }
        q.ack(i);
      }
      check(new Spool(dir).size() == 0);
      String batch =
          ctl.ask(new JSONObject().put("op", "batch").put("session", session).put("count", 3))
              .getString("result");
      check(batch.contains("3 file"));
      System.out.println("Batch ready");
      System.out.flush();
      Thread.sleep(550);
      for (int j = 0; j < 6; j++) {
        long ns = System.nanoTime();
        Spool.Item item = q.begin("jpg");
        String ticket =
            ctl.ask(
                    new JSONObject()
                        .put("op", "arm")
                        .put("id", item.id)
                        .put("action", j == 5 ? "paste" : "copy"))
                .getString("ticket");
        Files.copy(photo.toPath(), item.draft.toPath());
        q.finish(item);
        item.hash();
        String result = lane.upload(item.meta, item.bytes, ticket, (a, b) -> {});
        System.out.println(result + " " + (System.nanoTime() - ns) / 1000000 + " ms");
        check(result.contains("copied") || result.contains("Paste"));
        q.ack(item);
      }
    }
    try (Wire reconnected = pc.open("control", 0)) {
      reconnected.ask(new JSONObject().put("op", "ping").put("pending", 0));
    }
    System.out.println("Reconnected");
  }
}
