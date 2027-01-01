package com.ghaida.voice;

/** Changes speed, pitch, clarity and loudness of 16-bit sound as it streams through. Pure Java. */
final class Dsp {
    /** Settings shared by the player and the file writer; may change while sound is running. */
    static final class Params {
        volatile double speed = 1;     // 0.5 .. 3
        volatile double semitones = 0; // pitch, -8 .. 8
        volatile double clarity = 0;   // 0 .. 12 dB of treble
        volatile double volume = 1;    // 1 .. 4
        Params copy() { Params p = new Params(); p.speed = speed; p.semitones = semitones; p.clarity = clarity; p.volume = volume; return p; }
    }
    interface Out { void write(short[] data, int frames) throws Exception; }

    private final Params p;
    private final int rate, ch, outRate, seq, seek, ov;
    private float[] in = new float[1 << 15];   // waiting for time change
    private int inN;
    private float[] mid;                       // tail of the last piece, blended into the next
    private boolean started, ending;
    private double skipRest;
    private float[] rs = new float[1 << 15];   // waiting for resampling
    private int rsN;
    private double rsPos = 1;
    private short[] res = new short[1 << 14];
    private int resN;
    private double owed;                       // frames the listener should have received so far
    private long given;
    private double clarityNow = -1;
    private final double[] hs = new double[5], hp = new double[5];
    private final double[][] z;
    private Out out;

    Dsp(Params p, int rate, int ch, int outRate) {
        this.p = p; this.rate = rate; this.ch = ch; this.outRate = outRate;
        seq = rate * 40 / 1000; seek = rate * 15 / 1000; ov = rate * 10 / 1000;
        mid = new float[ov * ch];
        z = new double[ch][4];
        rsN = 1; // one silent frame so that interpolation always has a past
    }

    void process(short[] d, int frames, Out o) throws Exception {
        out = o;
        need(frames);
        for (int i = 0; i < frames * ch; i++) in[inN * ch + i] = d[i] / 32768f;
        inN += frames;
        owed += frames / p.speed * outRate / rate;
        stretch();
    }
    /** Pushes the last bit of sound out and ends at the exact length. */
    void finish(Out o) throws Exception {
        out = o;
        ending = true;
        for (int guard = 0; given < Math.round(owed) && guard < 200; guard++) {
            need(seq);
            java.util.Arrays.fill(in, inN * ch, (inN + seq) * ch, 0);
            inN += seq;
            stretch();
        }
    }
    private void need(int frames) { if ((inN + frames) * ch > in.length) in = java.util.Arrays.copyOf(in, Math.max(in.length * 2, (inN + frames) * ch)); }

    private void stretch() throws Exception {
        int at = 0;
        while (true) {
            double ratio = Math.pow(2, p.semitones / 12), tempo = p.speed / ratio;
            double want = tempo * (seq - ov) + skipRest;
            int skip = (int) want;
            if (inN - at < Math.max(seek + seq, skip)) break;
            int off = started ? best(at) : 0;
            float[] piece = new float[(seq - ov) * ch];
            int base = (at + off) * ch;
            for (int i = 0; i < ov; i++) {
                float k = started ? i / (float) ov : 1;
                for (int c = 0; c < ch; c++) piece[i * ch + c] = mid[i * ch + c] * (1 - k) + in[base + i * ch + c] * k;
            }
            System.arraycopy(in, base + ov * ch, piece, ov * ch, (seq - 2 * ov) * ch);
            System.arraycopy(in, base + (seq - ov) * ch, mid, 0, ov * ch);
            started = true;
            skipRest = want - skip;
            at += skip;
            resample(piece, seq - ov, ratio * rate / outRate);
        }
        if (at > 0) { System.arraycopy(in, at * ch, in, 0, (inN - at) * ch); inN -= at; }
        emit();
    }
    /** Where the next piece continues the last one most smoothly. */
    private int best(int at) {
        int b = 0;
        double top = -1e9;
        for (int o = 0; o <= seek; o += 4) { double s = fit(at + o, 2); if (s > top) { top = s; b = o; } }
        int c = b;
        top = -1e9;
        for (int o = Math.max(0, c - 4); o <= Math.min(seek, c + 4); o++) { double s = fit(at + o, 1); if (s > top) { top = s; b = o; } }
        return b;
    }
    private double fit(int pos, int step) {
        double x = 0, e = 1e-9;
        for (int i = 0; i < ov; i += step) {
            float a = mid[i * ch], b = in[(pos + i) * ch];
            if (ch > 1) { a += mid[i * ch + 1]; b += in[(pos + i) * ch + 1]; }
            x += a * b;
            e += b * b;
        }
        return x / Math.sqrt(e);
    }

    private void resample(float[] d, int frames, double step) {
        if ((rsN + frames) * ch > rs.length) rs = java.util.Arrays.copyOf(rs, Math.max(rs.length * 2, (rsN + frames) * ch));
        System.arraycopy(d, 0, rs, rsN * ch, frames * ch);
        rsN += frames;
        shape();
        float gain = (float) p.volume;
        while (rsPos + 2 < rsN) {
            int i = (int) rsPos;
            float f = (float) (rsPos - i);
            if ((resN + 1) * ch > res.length) res = java.util.Arrays.copyOf(res, res.length * 2);
            for (int c = 0; c < ch; c++) {
                float a = rs[(i - 1) * ch + c], b = rs[i * ch + c], e = rs[(i + 1) * ch + c], g = rs[(i + 2) * ch + c];
                double v = f == 0 ? b : b + 0.5f * f * (e - a + f * (2 * a - 5 * b + 4 * e - g + f * (3 * (b - e) + g - a)));
                if (clarityNow > 0) v = filter(hs, z[c], 2, filter(hp, z[c], 0, v));
                v *= gain;
                double m = Math.abs(v);
                if (m > 0.8) v = Math.signum(v) * (0.8 + 0.2 * Math.tanh((m - 0.8) / 0.2)); // loud parts are rounded, not cut
                res[resN * ch + c] = (short) Math.round(v * 32767);
            }
            resN++;
            rsPos += step;
        }
        int drop = Math.min((int) rsPos - 1, rsN);
        if (drop > 0) { System.arraycopy(rs, drop * ch, rs, 0, (rsN - drop) * ch); rsN -= drop; rsPos -= drop; }
    }
    private static double filter(double[] k, double[] z, int i, double x) {
        double y = k[0] * x + z[i];
        z[i] = k[1] * x - k[3] * y + z[i + 1];
        z[i + 1] = k[2] * x - k[4] * y;
        return y;
    }
    /** Lifts the consonants above 2.5 kHz and removes low rumble. */
    private void shape() {
        if (clarityNow == p.clarity) return;
        clarityNow = p.clarity;
        double a = Math.pow(10, clarityNow / 40), w = 2 * Math.PI * Math.min(2500, outRate * 0.3) / outRate, cs = Math.cos(w), al = Math.sin(w) / 2 * Math.sqrt(2), s = 2 * Math.sqrt(a) * al;
        set(hs, a * ((a + 1) + (a - 1) * cs + s), -2 * a * ((a - 1) + (a + 1) * cs), a * ((a + 1) + (a - 1) * cs - s),
            (a + 1) - (a - 1) * cs + s, 2 * ((a - 1) - (a + 1) * cs), (a + 1) - (a - 1) * cs - s);
        w = 2 * Math.PI * 100 / outRate; cs = Math.cos(w); al = Math.sin(w) / Math.sqrt(2);
        set(hp, (1 + cs) / 2, -(1 + cs), (1 + cs) / 2, 1 + al, -2 * cs, 1 - al);
    }
    private static void set(double[] k, double b0, double b1, double b2, double a0, double a1, double a2) {
        k[0] = b0 / a0; k[1] = b1 / a0; k[2] = b2 / a0; k[3] = a1 / a0; k[4] = a2 / a0;
    }
    private void emit() throws Exception {
        if (resN == 0) return;
        int n = ending ? (int) Math.max(0, Math.min(resN, Math.round(owed) - given)) : resN;
        resN = 0;
        if (n == 0) return;
        given += n;
        out.write(res, n);
    }
}
