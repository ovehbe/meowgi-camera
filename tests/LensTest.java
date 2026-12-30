package dev.meowgi.camera;

import java.nio.FloatBuffer;

final class LensTest {
  static void expect(FloatBuffer actual, float... wanted) {
    if (actual.remaining() != wanted.length) throw new AssertionError("coordinate count");
    for (float value : wanted)
      if (Math.abs(actual.get() - value) > .0001f) throw new AssertionError("lens geometry");
  }

  public static void main(String[] args) {
    FloatBuffer xy = FloatBuffer.allocate(8);
    LensGeometry.fit(xy, 640, 480, 1280, 720, 0);
    expect(xy, -.75f,-1, .75f,-1, -.75f,1, .75f,1);
    LensGeometry.fit(xy, 640, 480, 480, 640, 90);
    expect(xy, -1,1, -1,-1, 1,1, 1,-1);
    LensGeometry.fit(xy, 1280, 720, 1280, 720, 180);
    expect(xy, 1,1, -1,1, 1,-1, -1,-1);
    LensGeometry.fit(xy, 640, 480, 480, 640, 270);
    expect(xy, 1,-1, 1,1, -1,-1, -1,1);
    // Preview transform includes crop, axis swap and reflection.
    LensGeometry.sample(xy, new float[] {0,-.8f,0,0, -.6f,0,0,0, 0,0,1,0, .8f,.9f,0,1});
    expect(xy, .2f,.9f, .8f,.9f, .2f,.1f, .8f,.1f);
    System.out.println("PASS: lens rotation, fit and unmirrored camera crop");
  }
}
