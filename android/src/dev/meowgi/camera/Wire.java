package dev.meowgi.camera;

import java.io.*;
import java.net.*;
import java.security.*;
import java.security.cert.CertificateException;
import java.security.cert.X509Certificate;
import java.util.concurrent.*;
import java.util.function.BooleanSupplier;
import javax.net.ssl.*;
import org.json.JSONObject;

/** Platform-neutral wire client, also run on the JVM against the GTK receiver. */
final class Wire implements Closeable {
  static final int PORT = 47437;
  static final ScheduledThreadPoolExecutor TIMEOUTS =
      new ScheduledThreadPoolExecutor(
          1,
          r -> {
            Thread t = new Thread(r, "meowgi-timeouts");
            t.setDaemon(true);
            return t;
          });

  static {
    TIMEOUTS.setRemoveOnCancelPolicy(true);
  }

  final SSLSocket socket;
  final DataOutputStream out;
  final DataInputStream in;
  final String pin;
  String liveId = "";

  // H.264 Annex B filler_data keeps the live lane open while Camera2 changes lenses.
  static final byte[] LIVE_FILLER = {0, 0, 0, 1, 12, (byte) 0xff, (byte) 0x80};

  static byte[] nextVideoPacket(BlockingQueue<byte[]> queue, BooleanSupplier switching)
      throws InterruptedException {
    // The first keyframe can clear the switch flag while we wait for frame two.
    // A 350 ms heartbeat expiring is never a full 2.4 second frame timeout.
    boolean heartbeat = switching.getAsBoolean();
    byte[] packet = queue.poll(heartbeat ? 350 : 2400, TimeUnit.MILLISECONDS);
    if (packet == null && (heartbeat || switching.getAsBoolean())) return LIVE_FILLER;
    return packet;
  }

  static String hex(byte[] b) {
    char[] a = new char[b.length * 2];
    String letters = "0123456789abcdef";
    for (int i = 0; i < b.length; ++i) {
      a[i * 2] = letters.charAt((b[i] >> 4) & 15);
      a[i * 2 + 1] = letters.charAt(b[i] & 15);
    }
    return new String(a);
  }

  static String digest(File file) throws Exception {
    MessageDigest hash = MessageDigest.getInstance("SHA-256");
    try (InputStream f = new FileInputStream(file)) {
      byte[] buffer = new byte[131072];
      for (int n; (n = f.read(buffer)) != -1; ) hash.update(buffer, 0, n);
    }
    return hex(hash.digest());
  }

  static String fingerprint(X509Certificate cert) throws GeneralSecurityException {
    return hex(MessageDigest.getInstance("SHA-256").digest(cert.getEncoded()));
  }

  // Discovery is untrusted. A probe reads only a self-signed certificate, then closes.
  static String probe(String host) throws Exception {
    try (Wire w = new Wire(host, PORT, null)) {
      return w.pin;
    }
  }

  private Wire(String host, int port, String expected) throws Exception {
    SSLContext context = SSLContext.getInstance("TLS");
    context.init(
        null,
        new TrustManager[] {
          new X509TrustManager() {
            public void checkClientTrusted(X509Certificate[] c, String type)
                throws CertificateException {
              throw new CertificateException("Client certificates unsupported");
            }

            public X509Certificate[] getAcceptedIssuers() {
              return new X509Certificate[0];
            }

            public void checkServerTrusted(X509Certificate[] c, String type)
                throws CertificateException {
              try {
                if (c == null || c.length != 1) throw new CertificateException("Unexpected chain");
                c[0].checkValidity();
                c[0].verify(c[0].getPublicKey());
                if (expected != null && !expected.equals(fingerprint(c[0])))
                  throw new CertificateException("Computer ID changed");
              } catch (GeneralSecurityException ex) {
                throw new CertificateException(ex);
              }
            }
          }
        },
        null);
    socket = (SSLSocket) context.getSocketFactory().createSocket();
    try {
      socket.setTcpNoDelay(true);
      socket.connect(new InetSocketAddress(host, port), 2200);
      socket.setSoTimeout(5000);
      socket.startHandshake();
      pin = fingerprint((X509Certificate) socket.getSession().getPeerCertificates()[0]);
      if (expected != null && !expected.equals(pin)) throw new IOException("Wrong computer");
      in = new DataInputStream(socket.getInputStream());
      out = new DataOutputStream(socket.getOutputStream());
    } catch (Exception e) {
      close();
      throw e;
    }
  }

  static final class Peer {
    final String host, device, pin, token;
    final int port;
    String computer = "";

    Peer(String h, int p, String d, String fingerprint, String credential) {
      host = h;
      port = p;
      device = d;
      pin = fingerprint;
      token = credential;
    }

    private Wire connect() throws Exception {
      if (pin == null || pin.length() != 64) throw new IOException("Pair again");
      return new Wire(host, port, pin);
    }

    String pair(String name, String code) throws Exception {
      try (Wire w = connect()) {
        JSONObject reply =
            w.ask(
                new JSONObject()
                    .put("v", 1)
                    .put("lane", "pair")
                    .put("device", device)
                    .put("code", code)
                    .put("name", name));
        computer = reply.optString("computer", "").replaceAll("[^a-zA-Z0-9._-]", "");
        if (computer.length() > 32) computer = computer.substring(0, 32);
        return reply.getString("token");
      }
    }

    Wire open(String lane, int rotation) throws Exception {
      return open(lane, rotation, null);
    }

    Wire open(String lane, int rotation, String stream) throws Exception {
      Wire w = connect();
      try {
        JSONObject reply = w.ask(
            new JSONObject()
                .put("v", 1)
                .put("lane", lane)
                .put("rotation", rotation)
                .put("stream", stream)
                .put("device", device)
                .put("token", token));
        if (lane.equals("live")) w.liveId = reply.optString("stream", "");
        w.socket.setSoTimeout(lane.equals("video") ? 300000 : 15000);
        return w;
      } catch (Exception e) {
        w.close();
        throw e;
      }
    }
  }

  JSONObject reply() throws Exception {
    int n = in.readInt();
    if (n < 2 || n > 16384) throw new IOException("Bad frame size");
    byte[] data = new byte[n];
    in.readFully(data);
    JSONObject r = new JSONObject(new String(data, "UTF-8"));
    if (!r.getBoolean("ok")) throw new IOException(r.optString("error", "Request failed"));
    return r;
  }

  JSONObject ask(JSONObject m) throws Exception {
    byte[] data = m.toString().getBytes("UTF-8");
    ScheduledFuture<?> timeout =
        TIMEOUTS.schedule(
            this::close, "mp4".equals(m.optString("ext")) ? 300 : 20, TimeUnit.SECONDS);
    try {
      out.writeInt(data.length);
      out.write(data);
      out.flush();
      return reply();
    } finally {
      timeout.cancel(false);
    }
  }

  interface Progress {
    void bytes(long sent, long total) throws IOException;
  }

  String upload(JSONObject m, File file, String ticket, Progress progress) throws Exception {
    JSONObject reply = ask(new JSONObject(m.toString()).put("op", "put").put("ticket", ticket));
    if (reply.has("offset")) {
      long offset = reply.getLong("offset"), size = file.length();
      if (offset < 0 || offset > size) throw new IOException("Bad resume offset");
      try (RandomAccessFile f = new RandomAccessFile(file, "r")) {
        f.seek(offset);
        byte[] b = new byte[131072];
        for (int n; (n = f.read(b)) != -1; ) {
          ScheduledFuture<?> timeout = TIMEOUTS.schedule(this::close, 20, TimeUnit.SECONDS);
          try {
            out.write(b, 0, n);
          } finally {
            timeout.cancel(false);
          }
          progress.bytes(offset += n, size);
        }
        out.flush();
      }
      reply = reply();
    }
    if (!reply.getString("stored").equals(m.getString("id"))
        || !reply.getString("sha").equals(m.getString("sha"))) throw new IOException("Bad receipt");
    return reply.getString("result");
  }

  @Override
  public void close() {
    try {
      socket.close();
    } catch (IOException ignored) {
    }
  }
}
