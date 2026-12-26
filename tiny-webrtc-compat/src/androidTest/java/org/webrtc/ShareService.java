package org.webrtc;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.Intent;
import android.os.IBinder;
import java.util.concurrent.CompletableFuture;

/** The foreground service that Android wants of an app that shares the screen, as with Google's library */
public class ShareService extends Service {
  /** Done once it runs in the foreground */
  static CompletableFuture<Void> started = new CompletableFuture<>();

  @Override
  public IBinder onBind(Intent intent) {
    return null;
  }

  @Override
  public int onStartCommand(Intent intent, int flags, int startId) {
    getSystemService(NotificationManager.class).createNotificationChannel(new NotificationChannel("call", "Call", NotificationManager.IMPORTANCE_LOW));
    startForeground(1, new Notification.Builder(this, "call").setSmallIcon(android.R.drawable.ic_menu_share).build());
    started.complete(null);
    return START_NOT_STICKY;
  }
}
