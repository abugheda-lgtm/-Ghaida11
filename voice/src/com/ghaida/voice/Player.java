package com.ghaida.voice;

import android.content.Context;
import android.media.*;
import android.net.Uri;
import java.util.concurrent.atomic.AtomicLong;

/** Plays one file with the current settings; every change is heard at once. */
final class Player extends Thread {
    private final Context c;
    private final Uri uri;
    private final Dsp.Params p;
    private final AtomicLong seek = new AtomicLong(-1);
    private volatile boolean playing, quit;
    volatile long atUs, durationUs;
    volatile String error;

    Player(Context c, Uri u, Dsp.Params p) { super("player"); this.c = c; uri = u; this.p = p; }
    boolean playing() { return playing; }
    synchronized void play(boolean on) { playing = on; notifyAll(); }
    synchronized void seekTo(long us) { us = Math.max(0, durationUs > 0 ? Math.min(us, durationUs - 200000) : us); atUs = us; seek.set(us); notifyAll(); }
    synchronized void quit() { quit = true; playing = false; notifyAll(); }

    @Override public void run() {
        android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_AUDIO);
        final AudioTrack[] t = {null};
        try (Reader r = new Reader(c, uri)) {
            durationUs = r.durationUs;
            Dsp d = null;
            int rate = 0, ch = 0;
            Dsp.Out out = (s, n) -> {
                int at = 0, all = n * t[0].getChannelCount();
                while (at < all && !quit && seek.get() < 0) {
                    if (!playing) { t[0].pause(); idle(); if (!quit && seek.get() < 0) t[0].play(); continue; }
                    int w = t[0].write(s, at, Math.min(all - at, 4096), AudioTrack.WRITE_BLOCKING);
                    if (w < 0) throw new IllegalStateException("تعذّر تشغيل الصوت");
                    at += w;
                }
            };
            while (!quit) {
                long s = seek.getAndSet(-1);
                if (s >= 0) {
                    r.seek(s);
                    if (t[0] != null) { t[0].pause(); t[0].flush(); if (playing) t[0].play(); }
                    d = null;
                }
                if (!playing) { if (t[0] != null) t[0].pause(); idle(); if (t[0] != null && playing) t[0].play(); continue; }
                int n = r.read();
                if (n < 0) {
                    if (d != null) d.finish(out);
                    if (seek.get() >= 0 || quit) continue;
                    if (t[0] != null) { t[0].stop(); Thread.sleep(300); }
                    synchronized (this) { playing = false; }
                    atUs = 0;
                    seek.compareAndSet(-1, 0);
                    continue;
                }
                if (n == 0) continue;
                if (t[0] == null || rate != r.rate || ch != r.ch) {
                    rate = r.rate; ch = r.ch; d = null;
                    if (t[0] != null) t[0].release();
                    int mask = ch == 1 ? AudioFormat.CHANNEL_OUT_MONO : AudioFormat.CHANNEL_OUT_STEREO;
                    t[0] = new AudioTrack.Builder()
                        .setAudioAttributes(new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
                        .setAudioFormat(new AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT).setSampleRate(rate).setChannelMask(mask).build())
                        .setBufferSizeInBytes(Math.max(AudioTrack.getMinBufferSize(rate, mask, AudioFormat.ENCODING_PCM_16BIT), rate * ch * 2 / 5)).build();
                    t[0].play();
                }
                if (d == null) d = new Dsp(p, rate, ch, rate);
                d.process(r.data, n, out);
                if (seek.get() < 0) atUs = r.atUs;
            }
        } catch (InterruptedException ignored) {
        } catch (Exception e) {
            error = e.getMessage() == null ? "تعذّر فتح الملف" : e.getMessage();
        } finally {
            playing = false;
            if (t[0] != null) t[0].release();
        }
    }
    private synchronized void idle() { while (!playing && !quit && seek.get() < 0) try { wait(); } catch (InterruptedException e) { quit = true; } }
}
