package dev.meowgi.camera;

import android.app.job.*;
import android.os.*;

public final class DeliveryJob extends JobService {
  private final Handler handler = new Handler(Looper.getMainLooper());
  private Link link;

  @Override
  public boolean onStartJob(JobParameters job) {
    link = (Link) getApplication();
    if (!link.pendingWork()) return false;
    link.jobUntil = SystemClock.elapsedRealtime() + 8 * 60000;
    link.publish();
    link.signal();
    long start = SystemClock.elapsedRealtime();
    handler.postDelayed(
        new Runnable() {
          public void run() {
            long now = SystemClock.elapsedRealtime();
            if (!link.pendingWork()
                || now >= link.jobUntil
                || (link.online() == 0 && now - start > 25000)) {
              link.jobUntil = 0;
              link.signal();
              jobFinished(job, link.pendingWork());
            } else handler.postDelayed(this, 1500);
          }
        },
        1500);
    return true;
  }

  @Override
  public boolean onStopJob(JobParameters job) {
    handler.removeCallbacksAndMessages(null);
    if (link != null) {
      link.jobUntil = 0;
      link.signal();
    }
    return true;
  }
}
