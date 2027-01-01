package com.ghaida.restore;

import android.app.*;
import android.content.*;
import android.content.pm.ServiceInfo;
import android.os.*;

/** Keeps the restoring going with the screen off. */
public class WorkService extends Service {
    static Work work;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private PowerManager.WakeLock lock;
    static boolean busy() { return work != null && !work.finished; }

    @Override public IBinder onBind(Intent i) { return null; }
    @Override public int onStartCommand(Intent i, int f, int id) {
        getSystemService(NotificationManager.class).createNotificationChannel(new NotificationChannel("work", "ترميم الصور", NotificationManager.IMPORTANCE_LOW));
        startForeground(1, note(), ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC);
        if (lock == null) { lock = getSystemService(PowerManager.class).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "restore:work"); lock.acquire(6 * 3600 * 1000L); }
        ui.removeCallbacks(tick);
        ui.post(tick);
        return START_NOT_STICKY;
    }
    private final Runnable tick = new Runnable() { public void run() {
        NotificationManager nm = getSystemService(NotificationManager.class);
        if (busy()) { nm.notify(1, note()); ui.postDelayed(this, 1000); return; }
        stopForeground(STOP_FOREGROUND_REMOVE);
        if (work != null && !work.cancel) nm.notify(2, builder().setSmallIcon(android.R.drawable.stat_sys_download_done).setAutoCancel(true)
            .setContentTitle("انتهى ترميم الصور").build());
        stopSelf();
    } };
    private Notification.Builder builder() {
        return new Notification.Builder(this, "work").setContentIntent(PendingIntent.getActivity(this, 0, new Intent(this, MainActivity.class), PendingIntent.FLAG_IMMUTABLE));
    }
    private Notification note() {
        int p = work == null ? 0 : (int) ((work.at + work.share) * 100 / Math.max(1, work.items.size()));
        return builder().setSmallIcon(android.R.drawable.ic_menu_gallery).setOngoing(true).setOnlyAlertOnce(true).setContentTitle("جاري ترميم الصور " + p + "%").setProgress(100, p, false).build();
    }
    @Override public void onDestroy() { super.onDestroy(); ui.removeCallbacksAndMessages(null); if (lock != null && lock.isHeld()) lock.release(); }
}
