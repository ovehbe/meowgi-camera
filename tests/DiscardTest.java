package dev.meowgi.camera;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;

/** Verify discard against the same private outbox implementation used on Android. */
final class DiscardTest {
  private static void check(boolean result) {
    if (!result) throw new AssertionError("Interrupted capture isolation failed");
  }

  private static Spool.Item partial(Spool q) throws Exception {
    Spool.Item i = q.begin("mp4");
    Files.write(i.draft.toPath(), new byte[] {1, 2, 3, 4, 5});
    return i;
  }

  private static void run(File dir) throws Exception {
    Spool q = new Spool(dir);
    q.toggle();
    String session = q.sid();
    Spool.Item saved = q.begin("jpg", Arrays.asList("desktop", "laptop"));
    Files.write(saved.draft.toPath(), new byte[] {1, 2, 3, 4});
    q.finish(saved);
    q.published(saved);
    q.ack(saved, "desktop");
    byte[] ticket = Files.readAllBytes(saved.info.toPath());

    Spool.Item first = partial(q);
    q.abort(first);
    Spool.Item second = partial(q);
    q = new Spool(dir); // Process death while writing the second item.
    List<String> confirmed = q.interruptedIds();
    check(confirmed.size() == 2 && first.draft.isFile() && second.draft.isFile());
    Spool.Item newer = partial(q);
    q.abort(newer);
    Spool.Item recording = partial(q);
    check(q.discardInterrupted(Arrays.asList(saved.id, recording.id, "../other")) == 0);
    check(q.discardInterrupted(confirmed) == 2);
    check(q.discardInterrupted(confirmed) == 0);
    check(!first.draft.exists() && !first.info.exists() && !second.draft.exists() && !second.info.exists());
    check(newer.draft.isFile() && recording.draft.isFile());
    check(q.interruptedIds().equals(Collections.singletonList(newer.id)));
    q.finish(recording);
    check(q.discardInterrupted(q.interruptedIds()) == 1);
    q = new Spool(dir);
    check(q.interrupted() == 0 && q.size() == 2 && q.galleryCount() == 1);
    check(q.active() && session.equals(q.sid()) && q.count() == 2);
    check(q.countFor("desktop") == 0 && q.countFor("laptop") == 1);
    check(saved.bytes.length() == 4 && recording.bytes.length() == 5);
    check(Arrays.equals(ticket, Files.readAllBytes(saved.info.toPath())));

    // A damaged sidecar must never cause discard to orphan a finalized original.
    Files.write(saved.info.toPath(), new byte[] {0});
    q = new Spool(dir);
    check(q.interrupted() == 1 && q.discardInterrupted(q.interruptedIds()) == 0);
    check(q.interrupted() == 1 && saved.info.exists() && saved.bytes.length() == 4);
    System.out.println("PASS: confirmed discard, restart, active session, original files and pending mirrors");
  }

  public static void main(String[] args) throws Exception {
    Path dir = Files.createTempDirectory("meowgi-discard");
    try {
      run(dir.toFile());
    } finally {
      try (java.util.stream.Stream<Path> files = Files.list(dir)) {
        for (Path file : (Iterable<Path>) files::iterator) Files.delete(file);
      }
      Files.delete(dir);
    }
  }
}
