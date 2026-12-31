package dev.meowgi.camera;

/** The on-screen shutter and the Key Mapper alias share one label and action. */
enum ShutterAction {
  PASTE("Paste", "CapturePaste"),
  SAVE("Save", "CaptureSave"),
  CAPTURE("Capture", "CaptureSave"),
  STOP("Stop", "Record"),
  END_LIVE("End live", "Webcam");

  final String label, action;

  ShutterAction(String label, String action) {
    this.label = label;
    this.action = action;
  }

  static ShutterAction resolve(boolean live, boolean recording, boolean session, boolean connected) {
    if (live) return END_LIVE;
    if (recording) return STOP;
    if (session) return CAPTURE;
    return connected ? PASTE : SAVE;
  }
}
