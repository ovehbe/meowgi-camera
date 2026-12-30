package dev.meowgi.camera;

import android.Manifest;
import android.content.*;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.media.MediaScannerConnection;
import android.net.Uri;
import android.os.*;
import android.provider.MediaStore;
import android.provider.MediaStore.MediaColumns;
import java.io.*;
import java.text.SimpleDateFormat;
import java.util.*;
import java.util.concurrent.*;

/** Independent local destination. A Linux receipt never deletes a gallery original. */
final class Gallery {
  private final Context context;
  private final ContentResolver resolver;
  private final Spool queue;

  Gallery(Context context, Spool queue) {
    this.context = context;
    this.queue = queue;
    resolver = context.getContentResolver();
  }

  private void copy(File source, FileOutputStream out) throws IOException {
    try (InputStream in = new FileInputStream(source)) {
      byte[] b = new byte[256 * 1024];
      for (int n; (n = in.read(b)) != -1; ) out.write(b, 0, n);
      out.flush();
      out.getFD().sync();
    }
  }

  void save(Spool.Item item) throws Exception {
    long taken = item.meta.getLong("taken");
    boolean video = "mp4".equals(item.ext);
    String stamp = new SimpleDateFormat("yyyyMMdd_HHmmss_SSS", Locale.US).format(new Date(taken));
    String name = (video ? "VID_" : "IMG_") + stamp + "_" + item.id + "." + item.ext;
    String mime = video ? "video/mp4" : "image/jpeg";
    if (Build.VERSION.SDK_INT < 29) legacy(item, name, mime, taken);
    else publish(item, name, mime, taken, video);
    queue.published(item);
  }

  private void publish(Spool.Item item, String name, String mime, long taken, boolean video)
      throws Exception {
    Uri collection =
        video
            ? MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
            : MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY);
    String path = Environment.DIRECTORY_DCIM + "/Meowgi Camera/";
    String saved = queue.galleryUri(item);
    Uri row = saved.isEmpty() ? null : Uri.parse(saved);
    if (row != null) {
      // Recover either side of a process death between publishing and retiring the outbox.
      try (Cursor c =
          resolver.query(
              row,
              new String[] {MediaColumns.IS_PENDING, MediaColumns.DISPLAY_NAME, MediaColumns.SIZE},
              null,
              null,
              null)) {
        if (c == null) throw new IOException("Gallery unavailable");
        if (!c.moveToFirst()) row = null;
        else if (c.getInt(0) == 0) {
          if (c.getLong(2) == item.bytes.length() && name.equals(c.getString(1))) return;
          // Never overwrite an unrelated or manually modified file.
          row = null;
        } else if (!c.getString(1).contains(item.id)) row = null;
      }
    }
    if (row == null) {
      ContentValues v = new ContentValues();
      v.put(MediaColumns.DISPLAY_NAME, name);
      v.put(MediaColumns.MIME_TYPE, mime);
      v.put(MediaColumns.RELATIVE_PATH, path);
      v.put(MediaColumns.DATE_TAKEN, taken);
      v.put(MediaColumns.IS_PENDING, 1);
      row = resolver.insert(collection, v);
      if (row == null) throw new IOException("Cannot create gallery entry");
      try {
        queue.galleryUri(item, row.toString());
      } catch (Exception e) {
        resolver.delete(row, null, null);
        throw e;
      }
    }
    ParcelFileDescriptor fd = resolver.openFileDescriptor(row, "rwt");
    if (fd == null) throw new IOException("Gallery storage offline");
    try (FileOutputStream out = new ParcelFileDescriptor.AutoCloseOutputStream(fd)) {
      copy(item.bytes, out);
    }
    ContentValues ready = new ContentValues();
    ready.put(MediaColumns.DATE_TAKEN, taken);
    ready.put(MediaColumns.IS_PENDING, 0);
    if (resolver.update(row, ready, null, null) != 1)
      throw new IOException("Gallery publication failed");
  }

  @SuppressWarnings("deprecation")
  private void legacy(Spool.Item item, String name, String mime, long taken) throws Exception {
    if (context.checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE)
        != PackageManager.PERMISSION_GRANTED) throw new IOException("Allow storage in Outbox");
    File dir =
        new File(
            Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DCIM),
            "Meowgi Camera");
    if (!dir.mkdirs() && !dir.isDirectory()) throw new IOException("Gallery storage offline");
    File dest = new File(dir, name), tmp = new File(dir, "." + name + ".writing");
    if (!dest.exists()) {
      try (FileOutputStream out = new FileOutputStream(tmp)) {
        copy(item.bytes, out);
      }
      tmp.setLastModified(taken);
      if (!tmp.renameTo(dest)) throw new IOException("Cannot publish to DCIM");
    } else if (!Wire.digest(dest).equals(Wire.digest(item.bytes)))
      throw new IOException("Gallery file changed");
    CountDownLatch scanned = new CountDownLatch(1);
    MediaScannerConnection.scanFile(
        context,
        new String[] {dest.getAbsolutePath()},
        new String[] {mime},
        (p, u) -> {
          if (u != null) scanned.countDown();
        });
    if (!scanned.await(20, TimeUnit.SECONDS)) throw new IOException("Waiting for gallery scan");
  }
}
