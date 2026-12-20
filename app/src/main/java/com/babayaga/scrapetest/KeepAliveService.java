package com.babayaga.scrapetest;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.IBinder;
import android.os.PowerManager;

/**
 * Keeps BABAYAGA alive while other apps are used: a foreground service (its quiet notification is what Android requires)
 * and a wake lock so the phone's processor keeps running the walk and the bets. MainActivity starts it once the user
 * is logged in and stops it when the app is closed.
 */
public class KeepAliveService extends Service {

  private static final String CHANNEL_RUN = "babayaga_run";
  private static final int ID_RUN = 7;
  private PowerManager.WakeLock lock;

  @Override
  public IBinder onBind(Intent intent) {
    return null;
  }

  @Override
  public int onStartCommand(Intent intent, int flags, int startId) {
    try {
      NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
      if (Build.VERSION.SDK_INT >= 26 && nm != null) {
        NotificationChannel ch = new NotificationChannel(CHANNEL_RUN, "BABAYAGA running", NotificationManager.IMPORTANCE_LOW);
        ch.setShowBadge(false);
        nm.createNotificationChannel(ch);
      }
      Intent open = new Intent(this, MainActivity.class);
      open.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_REORDER_TO_FRONT | Intent.FLAG_ACTIVITY_SINGLE_TOP);
      PendingIntent pi = PendingIntent.getActivity(this, 0, open, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
      Notification.Builder b = Build.VERSION.SDK_INT >= 26 ? new Notification.Builder(this, CHANNEL_RUN) : new Notification.Builder(this);
      b.setSmallIcon(R.drawable.babayaga_icon)
          .setContentTitle("BABAYAGA is running")
          .setContentText("Tap to open")
          .setContentIntent(pi)
          .setOngoing(true);
      Notification n = b.build();
      if (Build.VERSION.SDK_INT >= 34) {
        startForeground(ID_RUN, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
      } else {
        startForeground(ID_RUN, n);
      }
      if (lock == null) {
        PowerManager pm = (PowerManager) getSystemService(Context.POWER_SERVICE);
        if (pm != null) {
          lock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "babayaga:run");
          lock.setReferenceCounted(false);
          lock.acquire();
        }
      }
    } catch (Throwable t) {
      stopSelf();
    }
    return START_NOT_STICKY;
  }

  @Override
  public void onDestroy() {
    try {
      if (lock != null && lock.isHeld()) lock.release();
    } catch (Throwable t) { /* ignore */ }
    lock = null;
    super.onDestroy();
  }
}
