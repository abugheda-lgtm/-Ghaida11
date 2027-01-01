package com.ghaida.restore;

import android.content.Context;
import android.graphics.*;
import android.util.Log;
import com.google.android.gms.tasks.Tasks;
import com.google.mlkit.vision.common.InputImage;
import com.google.mlkit.vision.face.*;
import java.nio.FloatBuffer;
import java.util.*;

/** Old photo in, clean 4K photo out. Everything runs on the phone. */
final class Restorer implements AutoCloseable {
    static final int LONG = 3840;
    /** FAST: small model. BEST: large model, slower. GENTLE: keeps more of a photo that is already decent. */
    static final int FAST = 0, BEST = 1, GENTLE = 2;
    interface Progress { void at(double share, String what); }

    private final Context c;
    private Net fast, best, face;
    private FaceDetector eyes;
    volatile boolean cancel;
    int faces; // restored in the last photo

    Restorer(Context c) { this.c = c; }

    Bitmap run(Bitmap src, int mode, float faceStrength, boolean tone, Progress pr) throws Exception {
        faces = 0;
        boolean grey = grey(src);
        int iw = src.getWidth(), ih = src.getHeight(), m = Math.max(iw, ih);
        Bitmap base = src;
        int real = mode == GENTLE ? m : trueSize(src);
        pr.at(0.01, "تجهيز الصورة");
        if (real < 700) { // tiny or very blurred: repair at the size that still holds detail, then enlarge again
            Bitmap small = real < m ? scale(src, real) : src;
            base = enlarge(net(FAST), small, 1, x -> pr.at(0.01 + 0.06 * x, "تنظيف أولي"));
        }
        boolean gentle = mode == GENTLE && m > 960;
        int work = gentle ? LONG / 2 : LONG / 4;
        Bitmap in = scale(base, work);
        Bitmap out = enlarge(net(mode == BEST ? BEST : FAST), in, gentle ? 2 : 1, x -> pr.at(0.07 + 0.7 * x, "رفع الدقة إلى 4K"));
        if (in != base && in != src) in.recycle();
        if (base != src) base.recycle();
        if (faceStrength > 0) faces(real * 3 / 2 < m ? scale(src, real * 3 / 2) : src, out, faceStrength, grey, pr);
        if (tone || grey) {
            pr.at(0.97, "تصحيح الألوان");
            tone(out, tone, grey);
        }
        pr.at(1, "");
        return out;
    }
    /** The largest size at which the photo still looks crisp: a blurred 12 megapixel scan may really hold only 500 pixels. */
    private static int trueSize(Bitmap b) {
        int m = Math.max(b.getWidth(), b.getHeight());
        for (int s : new int[]{960, 720, 560, 420}) {
            if (s >= m) { if (s == 420) return m; continue; }
            Bitmap x = scale(b, s);
            int w = x.getWidth(), h = x.getHeight();
            if (w < 64 || h < 64) return Math.min(m, 960);
            int[] p = new int[w * h];
            x.getPixels(p, 0, w, 0, 0, w, h);
            if (Quality.of(p, w, h).sharp >= 0.08f) return s == 960 ? m : s;
        }
        return Math.min(m, 420);
    }
    private Net net(int mode) throws Exception {
        if (mode == BEST) { if (best == null) best = new Net(c, "best.onnx"); return best; }
        if (fast == null) fast = new Net(c, "fast.onnx");
        return fast;
    }
    private void check() throws InterruptedException { if (cancel) throw new InterruptedException(); }

    /** Shrinks in halves first, so that grain is averaged instead of skipped. */
    static Bitmap scale(Bitmap b, int longSide) {
        float k = longSide / (float) Math.max(b.getWidth(), b.getHeight());
        int w = Math.max(8, Math.round(b.getWidth() * k)), h = Math.max(8, Math.round(b.getHeight() * k));
        Bitmap x = b;
        while (x.getWidth() >= 2 * w && x.getHeight() >= 2 * h) { Bitmap y = Bitmap.createScaledBitmap(x, x.getWidth() / 2, x.getHeight() / 2, true); if (x != b) x.recycle(); x = y; }
        if (x.getWidth() == w && x.getHeight() == h) return x;
        Bitmap y = Bitmap.createScaledBitmap(x, w, h, true);
        if (x != b) x.recycle();
        return y;
    }

    private interface Share { void at(double x); }
    /** Runs the model over overlapping tiles. The result is 4x larger, or 2x when down is 2. */
    private Bitmap enlarge(Net net, Bitmap b, int down, Share pr) throws Exception {
        final int w = b.getWidth(), h = b.getHeight(), T = 160, P = 14, S = T + 2 * P, up = 4 / down;
        final Bitmap out = Bitmap.createBitmap(w * up, h * up, Bitmap.Config.ARGB_8888);
        int[] px = new int[w * h];
        b.getPixels(px, 0, w, 0, 0, w, h);
        int nx = (w + T - 1) / T, ny = (h + T - 1) / T, n = 0;
        int N = S * S, O = S * 4;
        float[] line = new float[3 * O * O];
        int[] tile = new int[T * up * T * up];
        for (int ty = 0; ty < ny; ty++) for (int tx = 0; tx < nx; tx++) {
            check();
            final int x0 = tx * T, y0 = ty * T, tw = Math.min(T, w - x0), th = Math.min(T, h - y0);
            FloatBuffer f = net.feed(3 * N);
            for (int y = 0; y < S; y++) for (int x = 0; x < S; x++) {
                int p = px[mirror(y0 - P + y, h) * w + mirror(x0 - P + x, w)], i = y * S + x;
                f.put(i, ((p >> 16) & 255) / 255f);
                f.put(N + i, ((p >> 8) & 255) / 255f);
                f.put(2 * N + i, (p & 255) / 255f);
            }
            net.run(S, S, o -> o.get(line));
            int W = tw * up, H = th * up;
            for (int y = 0; y < H; y++) for (int x = 0; x < W; x++) {
                int v = 0xff;
                for (int k = 0; k < 3; k++) {
                    float s = 0;
                    for (int j = 0; j < down; j++) for (int i = 0; i < down; i++) s += line[k * O * O + (P * 4 + y * down + j) * O + P * 4 + x * down + i];
                    v = v << 8 | Math.max(0, Math.min(255, Math.round(s * 255 / (down * down))));
                }
                tile[y * W + x] = v;
            }
            out.setPixels(tile, 0, W, x0 * up, y0 * up, W, H);
            pr.at(++n / (double) (nx * ny));
        }
        return out;
    }
    private static int mirror(int i, int n) { if (n == 1) return 0; i = Math.abs(i) % (2 * n - 2); return i < n ? i : 2 * n - 2 - i; }

    // ---------- faces ----------
    private static final int F = 512;
    private static final float[] REF = {192.98f, 239.95f, 318.90f, 240.19f, 201.26f, 371.41f, 313.09f, 371.15f}; // eyes and mouth corners
    private void faces(Bitmap src, Bitmap out, float strength, boolean grey, Progress pr) throws Exception {
        pr.at(0.78, "البحث عن الوجوه");
        if (eyes == null) eyes = FaceDetection.getClient(new FaceDetectorOptions.Builder().setPerformanceMode(FaceDetectorOptions.PERFORMANCE_MODE_ACCURATE)
            .setLandmarkMode(FaceDetectorOptions.LANDMARK_MODE_ALL).setMinFaceSize(0.03f).build());
        Bitmap look = scale(out, 1600); // faces are easier to find after the first repair
        List<Face> found = Tasks.await(eyes.process(InputImage.fromBitmap(look, 0)));
        float toSrc = src.getWidth() / (float) look.getWidth(), toOut = out.getWidth() / (float) src.getWidth();
        if (look != out) look.recycle();
        int i = 0;
        for (Face f : found) {
            check();
            pr.at(0.8 + 0.16 * i++ / found.size(), "ترميم الوجوه " + i + " من " + found.size());
            float[] s = new float[8];
            int[] ids = {FaceLandmark.RIGHT_EYE, FaceLandmark.LEFT_EYE, FaceLandmark.MOUTH_RIGHT, FaceLandmark.MOUTH_LEFT};
            boolean all = true;
            for (int k = 0; k < 4; k++) {
                FaceLandmark l = f.getLandmark(ids[k]);
                if (l == null) { all = false; break; }
                s[2 * k] = l.getPosition().x * toSrc;
                s[2 * k + 1] = l.getPosition().y * toSrc;
            }
            if (!all || Math.abs(f.getHeadEulerAngleY()) > 50) continue;
            float ex = s[2] - s[0], ey = s[3] - s[1], mx = s[4] + s[6] - s[0] - s[2], my = s[5] + s[7] - s[1] - s[3];
            if (ex * my - ey * mx < 0) for (int k : new int[]{0, 1, 4, 5}) { float t = s[k]; s[k] = s[k + 2]; s[k + 2] = t; }
            Matrix a = align(s);
            float k = a.mapRadius(1);
            if (k < 0.75f) continue; // already larger than the model's picture: it would only lose detail
            if (face == null) face = new Net(c, "face.onnx");
            paste(src, out, a, toOut, strength, grey);
            faces++;
        }
    }
    private void paste(Bitmap src, Bitmap out, Matrix a, float toOut, float strength, boolean grey) throws Exception {
        Bitmap crop = Bitmap.createBitmap(F, F, Bitmap.Config.ARGB_8888);
        Canvas cv = new Canvas(crop);
        cv.drawColor(Color.rgb(127, 127, 127));
        cv.drawBitmap(src, a, new Paint(Paint.FILTER_BITMAP_FLAG));
        final int N = F * F;
        int[] px = new int[N];
        crop.getPixels(px, 0, F, 0, 0, F, F);
        FloatBuffer f = face.feed(3 * N);
        for (int i = 0; i < N; i++) for (int k = 0; k < 3; k++) f.put(k * N + i, ((px[i] >> (16 - 8 * k)) & 255) / 127.5f - 1);
        float[] r = new float[3 * N];
        face.run(F, F, o -> o.get(r));
        // keep the photo's own skin tone: match the average and spread of each colour
        float[] add = new float[3], mul = new float[3];
        for (int k = 0; k < 3; k++) {
            double s1 = 0, q1 = 0, s2 = 0, q2 = 0; int n = 0;
            for (int y = 150; y < 420; y += 2) for (int x = 150; x < 362; x += 2) {
                int i = y * F + x;
                double u = (px[i] >> (16 - 8 * k)) & 255, v = Math.max(0, Math.min(255, (r[k * N + i] + 1) * 127.5));
                s1 += u; q1 += u * u; s2 += v; q2 += v * v; n++;
            }
            double d1 = Math.sqrt(Math.max(1, q1 / n - s1 / n * s1 / n)), d2 = Math.sqrt(Math.max(1, q2 / n - s2 / n * s2 / n));
            mul[k] = (float) Math.max(0.85, Math.min(1.1, d1 / d2));
            add[k] = (float) (s1 / n - s2 / n * mul[k]);
        }
        for (int y = 0; y < F; y++) for (int x = 0; x < F; x++) {
            int i = y * F + x, edge = Math.min(Math.min(x, F - 1 - x), Math.min(y, F - 1 - y));
            float t = Math.max(0, Math.min(1, (edge - 12) / 70f));
            int v = Math.round(255 * strength * t * t * (3 - 2 * t));
            for (int k = 0; k < 3; k++) v = v << 8 | Math.max(0, Math.min(255, Math.round((r[k * N + i] + 1) * 127.5f * mul[k] + add[k])));
            px[i] = v;
        }
        Bitmap done = Bitmap.createBitmap(px, F, F, Bitmap.Config.ARGB_8888);
        Matrix back = new Matrix();
        if (!a.invert(back)) return;
        back.postScale(toOut, toOut);
        new Canvas(out).drawBitmap(done, back, new Paint(Paint.FILTER_BITMAP_FLAG | Paint.ANTI_ALIAS_FLAG));
        crop.recycle();
        done.recycle();
    }
    private static Matrix align(float[] s) {
        float mx = 0, my = 0, ux = 0, uy = 0;
        for (int i = 0; i < 4; i++) { mx += s[2 * i] / 4; my += s[2 * i + 1] / 4; ux += REF[2 * i] / 4; uy += REF[2 * i + 1] / 4; }
        float a = 0, b = 0, d = 1e-6f;
        for (int i = 0; i < 4; i++) {
            float x = s[2 * i] - mx, y = s[2 * i + 1] - my, u = REF[2 * i] - ux, v = REF[2 * i + 1] - uy;
            a += x * u + y * v; b += x * v - y * u; d += x * x + y * y;
        }
        a /= d; b /= d;
        Matrix m = new Matrix();
        m.setValues(new float[]{a, -b, ux - a * mx + b * my, b, a, uy - b * mx - a * my, 0, 0, 1});
        return m;
    }

    // ---------- colour ----------
    static boolean grey(Bitmap b) {
        Bitmap s = Bitmap.createScaledBitmap(b, 48, 48, true);
        int[] p = new int[48 * 48];
        s.getPixels(p, 0, 48, 0, 0, 48, 48);
        long d = 0;
        for (int v : p) { int r = (v >> 16) & 255, g = (v >> 8) & 255, l = v & 255; d += Math.max(r, Math.max(g, l)) - Math.min(r, Math.min(g, l)); }
        return d / p.length < 5;
    }
    /** Brings faded blacks and whites back, and eases a colour cast, without forcing photos that are fine. */
    private static void tone(Bitmap b, boolean on, boolean grey) {
        int w = b.getWidth(), h = b.getHeight();
        int[][] hist = new int[4][256], lut = new int[3][256];
        int[] row = new int[w * 16];
        long n = 0;
        for (int y = 0; y < h; y += 8) {
            b.getPixels(row, 0, w, 0, y, w, 1);
            for (int x = 0; x < w; x += 4) {
                int p = row[x], r = (p >> 16) & 255, g = (p >> 8) & 255, l = p & 255;
                hist[0][r]++; hist[1][g]++; hist[2][l]++; hist[3][(r * 3 + g * 6 + l) / 10]++; n++;
            }
        }
        double[] lo = new double[4], hi = new double[4];
        for (int k = 0; k < 4; k++) {
            long s = 0; int i = 0;
            while (i < 255 && (s += hist[k][i]) < n * 0.005) i++;
            lo[k] = i;
            s = 0; i = 255;
            while (i > 0 && (s += hist[k][i]) < n * 0.005) i--;
            hi[k] = i;
        }
        for (int k = 0; k < 3; k++) {
            double a = on ? 0.5 * lo[k] + 0.5 * lo[3] : 0, z = on ? 0.5 * hi[k] + 0.5 * hi[3] : 255;
            a = Math.min(a, 90) * 0.85;
            z = 255 - (255 - Math.max(z, 150)) * 0.85;
            for (int i = 0; i < 256; i++) lut[k][i] = (int) Math.max(0, Math.min(255, Math.round((i - a) * 255 / (z - a))));
        }
        for (int y = 0; y < h; y += 16) {
            int c = Math.min(16, h - y);
            b.getPixels(row, 0, w, 0, y, w, c);
            for (int i = 0; i < w * c; i++) {
                int p = row[i], r = (p >> 16) & 255, g = (p >> 8) & 255, l = p & 255;
                if (grey) r = g = l = (r * 3 + g * 6 + l) / 10; // a black and white photo stays black and white
                row[i] = 0xff000000 | lut[0][r] << 16 | lut[1][g] << 8 | lut[2][l];
            }
            b.setPixels(row, 0, w, 0, y, w, c);
        }
    }
    @Override public void close() { for (Net n : new Net[]{fast, best, face}) if (n != null) n.close(); if (eyes != null) eyes.close(); }
}
