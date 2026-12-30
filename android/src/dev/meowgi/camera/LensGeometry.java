package dev.meowgi.camera;

import java.nio.FloatBuffer;

/** Camera2 preview buffers can include a rotation and a selfie mirror transform.
 * Keep the producer crop, then apply the relative encoder rotation exactly once. */
final class LensGeometry {
  static void sample(FloatBuffer uv, float[] m) {
    float left = m[12] + Math.min(0, m[0]) + Math.min(0, m[4]);
    float top = m[13] + Math.min(0, m[1]) + Math.min(0, m[5]);
    float right = left + Math.abs(m[0]) + Math.abs(m[4]);
    float bottom = top + Math.abs(m[1]) + Math.abs(m[5]);
    uv.clear();
    uv.put(left).put(bottom).put(right).put(bottom).put(left).put(top).put(right).put(top);
    uv.flip();
  }

  static void fit(FloatBuffer xy, int w, int h, int outW, int outH, int angle) {
    boolean swap = angle == 90 || angle == 270;
    float ratio = (swap ? (float) h / w : (float) w / h) * outH / outW;
    float scaleX = Math.min(1, ratio), scaleY = Math.min(1, 1 / ratio);
    xy.clear();
    for (int y = -1; y <= 1; y += 2) {
      for (int x = -1; x <= 1; x += 2) {
        int u = swap ? y : x, v = swap ? -x : y;
        if (angle >= 180) { u = -u; v = -v; }
        xy.put(u * scaleX).put(v * scaleY);
      }
    }
    xy.flip();
  }
}
