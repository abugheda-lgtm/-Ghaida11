package com.ghaida.film;

import android.content.Context;
import java.util.*;

/** The sound files one after another at 48 kHz stereo, repeated to the end of the film, with soft edges. */
final class Mixer implements AutoCloseable {
    static final int RATE = 48000;
    private final Context c;
    private final List<Film.Sound> list;
    private final long total;
    private int at = -1, bad;
    private Reader r;
    private Dsp d;
    private short[] q = new short[1 << 15];
    private int qN, qAt;
    private long given, inTrack, trackLen;

    Mixer(Context c, List<Film.Sound> l, double seconds) { this.c = c; list = l; total = Math.round(seconds * RATE); }
    long left() { return total - given; }

    /** Fills the whole block; silence when no file can be read. */
    void read(short[] out, int frames) {
        int n = 0;
        while (n < frames) {
            if (qAt >= qN && !more()) { Arrays.fill(out, n * 2, frames * 2, (short) 0); given += frames - n; return; }
            int k = Math.min(frames - n, qN - qAt);
            for (int i = 0; i < k; i++) {
                double g = Math.min(1, (total - given - i) / (3.0 * RATE)); // the film ends softly
                g *= Math.min(1, (inTrack + i) / (0.3 * RATE));
                if (trackLen > 0) g *= Math.max(0, Math.min(1, (trackLen - inTrack - i) / (1.0 * RATE)));
                g = Math.max(0, g);
                out[(n + i) * 2] = (short) (q[(qAt + i) * 2] * g);
                out[(n + i) * 2 + 1] = (short) (q[(qAt + i) * 2 + 1] * g);
            }
            n += k; qAt += k; given += k; inTrack += k;
        }
    }
    private boolean more() {
        qN = qAt = 0;
        while (qN == 0) {
            if (r == null) {
                if (bad >= list.size()) return false;
                at = (at + 1) % list.size();
                try {
                    r = new Reader(c, list.get(at).uri);
                    trackLen = r.durationUs * RATE / 1000000;
                    inTrack = 0;
                    d = null;
                } catch (Exception e) { r = null; bad++; continue; }
            }
            try {
                int n = r.read();
                if (n > 0) {
                    final int ch = r.ch;
                    if (d == null) d = new Dsp(new Dsp.Params(), r.rate, ch, RATE);
                    d.process(r.data, n, (s, f) -> add(s, f, ch));
                } else if (n < 0) {
                    if (d == null) bad++; else bad = 0;
                    r.close();
                    r = null;
                }
            } catch (Exception e) { r.close(); r = null; bad++; }
        }
        return true;
    }
    private void add(short[] s, int f, int ch) {
        if ((qN + f) * 2 > q.length) q = Arrays.copyOf(q, Math.max(q.length * 2, (qN + f) * 2));
        for (int i = 0; i < f; i++) { q[(qN + i) * 2] = s[i * ch]; q[(qN + i) * 2 + 1] = s[i * ch + ch - 1]; }
        qN += f;
    }
    @Override public void close() { if (r != null) r.close(); r = null; }
}
