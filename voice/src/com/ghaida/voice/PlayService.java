package com.ghaida.voice;

import android.app.*;
import android.content.*;
import android.content.pm.ServiceInfo;
import android.media.*;
import android.net.Uri;
import android.os.*;

/** Owns the player and the saver, so both go on with the screen off. */
public class PlayService extends Service {
    static final Dsp.Params params = new Dsp.Params();
    static Player player;
    static Saver saver;
    static Uri uri;
    static String title = "";
    private final Handler ui = new Handler(Looper.getMainLooper());
    private PowerManager.WakeLock lock;
    private AudioFocusRequest focus;
    private final BroadcastReceiver unplugged = new BroadcastReceiver() { @Override public void onReceive(Context c, Intent i) { if (player != null) player.play(false); } };

    static void open(Context c, Uri u, String name) {
        if (player != null) player.quit();
        uri = u; title = name;
        player = new Player(c.getApplicationContext(), u, params);
        player.start();
    }
    static boolean saving() { return saver != null && !saver.finished; }
    static boolean busy() { return saving() || (player != null && player.playing()); }
    static void wake(Context c) { c.startForegroundService(new Intent(c, PlayService.class)); }

    @Override public IBinder onBind(Intent i) { return null; }
    @Override public void onCreate() {
        super.onCreate();
        getSystemService(NotificationManager.class).createNotificationChannel(new NotificationChannel("play", "التشغيل والحفظ", NotificationManager.IMPORTANCE_LOW));
        lock = getSystemService(PowerManager.class).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "voice:play");
        lock.acquire(10 * 3600 * 1000L);
        registerReceiver(unplugged, new IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY));
        focus = new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
            .setAudioAttributes(new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
            .setWillPauseWhenDucked(true)
            .setOnAudioFocusChangeListener(k -> { if (k < 0 && player != null) player.play(false); }).build();
    }
    @Override public void onDestroy() {
        super.onDestroy();
        ui.removeCallbacksAndMessages(null);
        unregisterReceiver(unplugged);
        getSystemService(AudioManager.class).abandonAudioFocusRequest(focus);
        if (lock.isHeld()) lock.release();
    }
    @Override public int onStartCommand(Intent i, int f, int id) {
        if (i != null && "pause".equals(i.getAction()) && player != null) player.play(false);
        boolean play = player != null && player.playing();
        startForeground(1, note(), (play || !saving() ? ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK : 0) | (saving() ? ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC : 0));
        if (play) getSystemService(AudioManager.class).requestAudioFocus(focus);
        ui.removeCallbacks(tick);
        ui.postDelayed(tick, 500);
        return START_NOT_STICKY;
    }
    private final Runnable tick = new Runnable() { public void run() {
        if (!busy()) { stopForeground(STOP_FOREGROUND_REMOVE); stopSelf(); return; }
        getSystemService(NotificationManager.class).notify(1, note());
        ui.postDelayed(this, 1000);
    } };
    private Notification note() {
        Notification.Builder b = new Notification.Builder(this, "play").setOngoing(true).setOnlyAlertOnce(true).setSmallIcon(android.R.drawable.ic_media_play)
            .setContentTitle(saving() ? "جاري الحفظ " + saver.percent + "%" : title)
            .setContentIntent(PendingIntent.getActivity(this, 0, new Intent(this, MainActivity.class), PendingIntent.FLAG_IMMUTABLE));
        if (saving()) b.setProgress(100, saver.percent, false);
        if (player != null && player.playing()) b.addAction(new Notification.Action.Builder(null, "إيقاف مؤقت",
            PendingIntent.getService(this, 1, new Intent(this, PlayService.class).setAction("pause"), PendingIntent.FLAG_IMMUTABLE)).build());
        return b.build();
    }
}
