package com.jaber.fastcopy;

import android.app.*;
import android.content.*;
import android.content.pm.ServiceInfo;
import android.media.MediaScannerConnection;
import android.os.*;
import java.util.*;

/** Keeps the copy running with the screen off or the app in the background. */
public class CopyService extends Service {
    static volatile Engine engine;
    static volatile boolean running;
    static volatile double speed;
    private static final String CH = "copy";
    private final Handler ui = new Handler(Looper.getMainLooper());
    private PowerManager.WakeLock lock;
    private long lastBytes, lastTime;

    static boolean start(final Context c, List<Node> src, Node dst, int mode) {
        if (running) return false;
        final Context app = c.getApplicationContext();
        final List<String> scan = new ArrayList<>();
        engine = new Engine(src, dst, mode, new Engine.Listener() {
            public void copied(Node n) {
                if (!(n instanceof FileNode)) return;
                synchronized (scan) {
                    scan.add(n.id());
                    if (scan.size() >= 200) flush(app, scan);
                }
            }
        });
        toScan = scan;
        speed = 0;
        running = true;
        try {
            c.startForegroundService(new Intent(c, CopyService.class));
        } catch (RuntimeException e) {
            running = false;
            throw e;
        }
        return true;
    }
    private static List<String> toScan;
    /** Lets the gallery see files that were copied to the phone. */
    private static void flush(Context app, List<String> scan) {
        synchronized (scan) {
            if (!scan.isEmpty()) MediaScannerConnection.scanFile(app, scan.toArray(new String[0]), null, null);
            scan.clear();
        }
    }

    @Override public IBinder onBind(Intent i) { return null; }

    @Override public int onStartCommand(Intent i, int flags, int id) {
        NotificationManager nm = getSystemService(NotificationManager.class);
        nm.createNotificationChannel(new NotificationChannel(CH, "النسخ", NotificationManager.IMPORTANCE_LOW));
        startForeground(1, note(), ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC);
        final Engine e = engine;
        if (e == null || lock != null) { if (e == null) stopSelf(); return START_NOT_STICKY; }
        lock = getSystemService(PowerManager.class).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "fastcopy:copy");
        lock.acquire(12 * 3600 * 1000L);
        lastBytes = 0;
        lastTime = SystemClock.elapsedRealtime();
        ui.postDelayed(tick, 500);
        new Thread("copy") {
            @Override public void run() {
                android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_FOREGROUND);
                try { e.run(); flush(getApplicationContext(), toScan); }
                finally { ui.post(new Runnable() { public void run() { finish(); } }); }
            }
        }.start();
        return START_NOT_STICKY;
    }

    private final Runnable tick = new Runnable() {
        public void run() {
            long now = SystemClock.elapsedRealtime(), b = engine.doneBytes.get();
            double s = (b - lastBytes) * 1000.0 / Math.max(1, now - lastTime);
            speed = speed == 0 ? s : speed * 0.7 + s * 0.3;
            lastBytes = b;
            lastTime = now;
            getSystemService(NotificationManager.class).notify(1, note());
            ui.postDelayed(this, 500);
        }
    };

    private void finish() {
        ui.removeCallbacks(tick);
        running = false;
        if (lock != null && lock.isHeld()) lock.release();
        lock = null;
        stopForeground(STOP_FOREGROUND_REMOVE);
        getSystemService(NotificationManager.class).notify(2, builder()
            .setSmallIcon(android.R.drawable.stat_sys_download_done)
            .setContentTitle(summary(engine)).setAutoCancel(true).build());
        stopSelf();
    }
    static String summary(Engine e) {
        String t = e.cancelled ? "أُلغي النسخ" : e.fatal != null ? "توقف النسخ" : e.failed.get() > 0 ? "انتهى مع أخطاء" : "اكتمل النسخ";
        t += ": نُسخ " + e.copied.get();
        if (e.skipped.get() > 0) t += "، تُخطي " + e.skipped.get();
        if (e.failed.get() > 0) t += "، فشل " + e.failed.get();
        return t;
    }
    private Notification.Builder builder() {
        return new Notification.Builder(this, CH).setContentIntent(PendingIntent.getActivity(this, 0,
            new Intent(this, MainActivity.class), PendingIntent.FLAG_IMMUTABLE));
    }
    private Notification note() {
        Engine e = engine;
        int p = e == null || e.totalBytes == 0 ? 0 : (int) (e.doneBytes.get() * 100 / e.totalBytes);
        return builder().setSmallIcon(android.R.drawable.stat_sys_download).setOngoing(true).setOnlyAlertOnce(true)
            .setContentTitle("جاري النسخ " + p + "%")
            .setContentText(MainActivity.size((long) speed) + "/ث")
            .setProgress(100, p, e == null || e.scanning || e.syncing).build();
    }
}
