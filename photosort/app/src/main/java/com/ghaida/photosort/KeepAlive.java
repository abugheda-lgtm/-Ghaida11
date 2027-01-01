package com.ghaida.photosort;

import android.app.*;
import android.content.*;
import android.content.pm.ServiceInfo;
import android.os.*;

/** Lets recognition go on with the screen off or another app open. */
public class KeepAlive extends Service {
    private static volatile boolean wanted;
    private PowerManager.WakeLock lock;

    static void start(Context c) {
        wanted = true;
        try { c.startForegroundService(new Intent(c, KeepAlive.class)); } catch (RuntimeException e) { wanted = false; }
    }
    static void stop(Context c) {
        if (!wanted) return;
        wanted = false;
        try { c.startService(new Intent(c, KeepAlive.class)); } catch (RuntimeException e) { c.stopService(new Intent(c, KeepAlive.class)); }
    }
    static void show(Context c, int done, int total) {
        if (wanted) c.getSystemService(NotificationManager.class).notify(1, note(c, done, total));
    }
    private static Notification note(Context c, int done, int total) {
        c.getSystemService(NotificationManager.class).createNotificationChannel(new NotificationChannel("scan", "التعرّف على الصور", NotificationManager.IMPORTANCE_LOW));
        return new Notification.Builder(c, "scan").setSmallIcon(android.R.drawable.ic_menu_gallery).setOngoing(true).setOnlyAlertOnce(true)
            .setContentTitle(total == 0 ? "جاري التعرّف على الصور" : "تعرّفت على " + done + " من " + total)
            .setProgress(total, done, total == 0)
            .setContentIntent(PendingIntent.getActivity(c, 0, new Intent(c, MainActivity.class), PendingIntent.FLAG_IMMUTABLE)).build();
    }
    @Override public IBinder onBind(Intent i) { return null; }
    @Override public void onDestroy() { if (lock != null && lock.isHeld()) lock.release(); super.onDestroy(); }
    @Override public int onStartCommand(Intent i, int f, int id) {
        // a stop can overtake the start, and the system insists on a notice after every start
        startForeground(1, note(this, 0, 0), ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC);
        if (!wanted) {
            if (lock != null && lock.isHeld()) lock.release();
            lock = null;
            stopForeground(STOP_FOREGROUND_REMOVE);
            stopSelf();
        } else if (lock == null) {
            lock = getSystemService(PowerManager.class).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "photosort:scan");
            lock.acquire(6 * 3600 * 1000L);
        }
        return START_NOT_STICKY;
    }
}
