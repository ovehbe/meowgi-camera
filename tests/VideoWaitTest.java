package dev.meowgi.camera;

import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.TimeUnit;

/** Reproduce a lens change during a timed wait without sleeps or camera hardware. */
final class VideoWaitTest {
  static void check(boolean start, boolean end, byte[] frame, byte[] expected) throws Exception {
    boolean[] switching = {start};
    ArrayBlockingQueue<byte[]> queue = new ArrayBlockingQueue<byte[]>(1) {
      @Override public byte[] poll(long timeout, TimeUnit unit) {
        if (unit.toMillis(timeout) != (start ? 350 : 2400))
          throw new AssertionError("Wrong frame wait");
        switching[0] = end;
        return frame;
      }
    };
    if (Wire.nextVideoPacket(queue, () -> switching[0]) != expected)
      throw new AssertionError("Packet mismatch during switch " + start + " -> " + end);
  }

  public static void main(String[] args) throws Exception {
    check(true, false, null, Wire.LIVE_FILLER);
    check(false, true, null, Wire.LIVE_FILLER);
    check(true, true, null, Wire.LIVE_FILLER);
    check(false, false, null, null);
    byte[] packet = {1, 2, 3};
    check(true, false, packet, packet);
    System.out.println("PASS: lens handoff heartbeat and ordinary webcam stall detection");
  }
}
