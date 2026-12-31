package dev.meowgi.camera;

final class ShutterTest {
  static void expect(ShutterAction button, String label, String action) {
    if (!label.equals(button.label) || !action.equals(button.action))
      throw new AssertionError(label + " should dispatch " + action + ", got " + button);
  }

  public static void main(String[] args) {
    expect(ShutterAction.resolve(false, false, false, true), "Paste", "CapturePaste");
    expect(ShutterAction.resolve(false, false, false, false), "Save", "CaptureSave");
    for (boolean connected : new boolean[] {false, true}) {
      expect(ShutterAction.resolve(false, false, true, connected), "Capture", "CaptureSave");
      for (boolean session : new boolean[] {false, true}) {
        expect(ShutterAction.resolve(false, true, session, connected), "Stop", "Record");
        expect(ShutterAction.resolve(true, false, session, connected), "End live", "Webcam");
      }
    }
    System.out.println("PASS: center button label and action in all 12 camera states");
  }
}
