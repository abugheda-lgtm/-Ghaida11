package com.ghaida.film;

import android.content.Context;
import android.media.*;
import android.os.SystemClock;
import android.view.Surface;

/** Plays the film live on the screen, with its sound, before anything is made. */
final class Preview extends Thread {
    private final Context c;
    private final Film film;
    private final Surface s;
    private final int w, h;
    private final double from;
    private volatile boolean quit;
    volatile double at;
    volatile String error;
    volatile boolean over;

    Preview(Context c, Film f, Surface s, int w, int h, double from) { super("preview"); this.c = c; film = f.copy(); this.s = s; this.w = w; this.h = h; this.from = from; }
    void quit() { quit = true; try { join(3000); } catch (InterruptedException ignored) { } }

    @Override public void run() {
        Thread sound = null;
        try (Painter p = new Painter(c, film, s, w, h, false)) {
            p.draw(from, -1);
            long t0 = SystemClock.elapsedRealtimeNanos();
            if (!film.sounds.isEmpty()) (sound = new Thread(this::sound, "preview-sound")).start();
            while (!quit) {
                double t = from + (SystemClock.elapsedRealtimeNanos() - t0) / 1e9;
                if (t >= film.length() - 0.02) break;
                at = t;
                p.draw(t, -1);
            }
        } catch (Exception | OutOfMemoryError e) {
            if (!quit) error = String.valueOf(e.getMessage());
        } finally {
            over = quit = true;
            if (sound != null) try { sound.join(2000); } catch (InterruptedException ignored) { }
        }
    }
    private void sound() {
        AudioTrack t = null;
        try (Mixer m = new Mixer(c, film.sounds, film.length())) {
            short[] b = new short[4096];
            for (long skip = Math.round(from * Mixer.RATE); skip > 0 && !quit; skip -= b.length / 2) m.read(b, (int) Math.min(skip, b.length / 2));
            t = new AudioTrack.Builder().setAudioAttributes(new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MOVIE).build())
                .setAudioFormat(new AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT).setSampleRate(Mixer.RATE).setChannelMask(AudioFormat.CHANNEL_OUT_STEREO).build())
                .setBufferSizeInBytes(Mixer.RATE).build();
            t.play();
            while (!quit && m.left() > 0) { int n = (int) Math.min(m.left(), b.length / 2); m.read(b, n); if (t.write(b, 0, n * 2) < 0) break; }
        } catch (Exception ignored) {
        } finally { if (t != null) { t.pause(); t.release(); } }
    }
}
