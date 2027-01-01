package com.ghaida.alive;

import android.app.*;
import android.content.*;
import android.content.pm.ServiceInfo;
import android.os.*;

/** Keeps the work going while the screen is off or another app is open. */
public class WorkService extends Service {
    static Maker maker;
    static boolean watching;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private PowerManager.WakeLock lock;

    static boolean busy() { return maker != null && !maker.finished; }
    static void start(Context c, Maker m) { maker = m; m.start(); c.startForegroundService(new Intent(c, WorkService.class)); }

    @Override public IBinder onBind(Intent i) { return null; }
    @Override public void onCreate() {
        super.onCreate();
        NotificationManager n = getSystemService(NotificationManager.class);
        n.createNotificationChannel(new NotificationChannel("work", "جاري التحريك", NotificationManager.IMPORTANCE_LOW));
        n.createNotificationChannel(new NotificationChannel("done", "الفيديو جاهز", NotificationManager.IMPORTANCE_DEFAULT));
        lock = getSystemService(PowerManager.class).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "alive:work");
        lock.acquire(20 * 60 * 1000L);
    }
    @Override public void onDestroy() { super.onDestroy(); ui.removeCallbacksAndMessages(null); if (lock.isHeld()) lock.release(); }
    @Override public int onStartCommand(Intent i, int f, int id) {
        startForeground(1, note("work", "جاري تحريك الصورة", true), ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC);
        ui.removeCallbacks(tick);
        ui.postDelayed(tick, 500);
        return START_NOT_STICKY;
    }
    private final Runnable tick = new Runnable() { public void run() {
        if (busy()) { ui.postDelayed(this, 1000); return; }
        if (!watching && maker != null) getSystemService(NotificationManager.class).notify(2, note("done", maker.error == null ? "الفيديو جاهز" : "ما اكتمل التحريك", false));
        stopForeground(STOP_FOREGROUND_REMOVE);
        stopSelf();
    } };
    private Notification note(String ch, String s, boolean on) {
        Notification.Builder b = new Notification.Builder(this, ch).setOngoing(on).setAutoCancel(!on).setSmallIcon(android.R.drawable.ic_media_play).setContentTitle(s)
            .setContentIntent(PendingIntent.getActivity(this, 0, new Intent(this, MainActivity.class), PendingIntent.FLAG_IMMUTABLE));
        if (on) b.setProgress(0, 0, true);
        return b.build();
    }
}
