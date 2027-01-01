package com.ghaida.photosort;

import java.util.*;

/** Sharpness, darkness and a visual fingerprint of a picture. Pure Java. */
final class Quality {
    static final int G = 16;
    float sharp;      // how crisp the crispest parts are
    int mean, bright; // average light, and the light of the brightest 2%
    int detail;       // spread of light; tiny for a plain wall
    long[] hash = new long[4];
    byte[] color = new byte[48]; // average colour of a 4x4 grid

    static Quality of(int[] px, int w, int h) {
        Quality q = new Quality();
        int[] l = new int[w * h], hist = new int[256];
        long sum = 0, sq = 0;
        for (int i = 0; i < l.length; i++) {
            int p = px[i], v = (((p >> 16) & 255) * 3 + ((p >> 8) & 255) * 6 + (p & 255)) / 10;
            l[i] = v; hist[v]++; sum += v; sq += v * v;
        }
        q.mean = (int) (sum / l.length);
        q.detail = (int) Math.sqrt(Math.max(0, sq / (double) l.length - (double) sum / l.length * sum / l.length));
        int left = l.length / 50;
        for (q.bright = 255; q.bright > 0 && (left -= hist[q.bright]) > 0; q.bright--) { }

        // Edge energy that survives compared with a coarser scale: blur removes the fine part first.
        int N = 8;
        List<Float> across = new ArrayList<>(), down = new ArrayList<>();
        for (int ty = 0; ty < N; ty++) for (int tx = 0; tx < N; tx++) {
            double fx = 0, cx = 0, fy = 0, cy = 0;
            int n = 0;
            for (int y = Math.max(3, ty * h / N); y < Math.min(h - 3, (ty + 1) * h / N); y++)
                for (int x = Math.max(3, tx * w / N); x < Math.min(w - 3, (tx + 1) * w / N); x++) {
                    int i = y * w + x;
                    int a = l[i + 1] - l[i], b = l[i + w] - l[i], c = l[i + 3] - l[i - 3], d = l[i + 3 * w] - l[i - 3 * w];
                    fx += a * a; fy += b * b;
                    cx += c * c; cy += d * d;
                    n++;
                }
            if (n > 0 && cx / n > 30) across.add((float) (fx / cx));
            if (n > 0 && cy / n > 30) down.add((float) (fy / cy));
        }
        // a shaken photo is smeared in one direction only, so the weaker direction decides
        q.sharp = Math.min(crisp(across), crisp(down));

        int[] g = new int[(G + 1) * G];
        for (int y = 0; y < G; y++) for (int x = 0; x <= G; x++) g[y * (G + 1) + x] = avg(l, w, x * w / (G + 1), (x + 1) * w / (G + 1), y * h / G, (y + 1) * h / G);
        for (int y = 0, k = 0; y < G; y++) for (int x = 0; x < G; x++, k++)
            if (g[y * (G + 1) + x] > g[y * (G + 1) + x + 1]) q.hash[k >> 6] |= 1L << (k & 63);
        for (int y = 0, k = 0; y < 4; y++) for (int x = 0; x < 4; x++) {
            long r = 0, gr = 0, b = 0; int n = 0;
            for (int j = y * h / 4; j < (y + 1) * h / 4; j++) for (int i = x * w / 4; i < (x + 1) * w / 4; i++) {
                int p = px[j * w + i]; r += (p >> 16) & 255; gr += (p >> 8) & 255; b += p & 255; n++;
            }
            q.color[k++] = (byte) (r / Math.max(1, n)); q.color[k++] = (byte) (gr / Math.max(1, n)); q.color[k++] = (byte) (b / Math.max(1, n));
        }
        return q;
    }
    private static float crisp(List<Float> t) {
        if (t.size() < 4) return 1;
        Collections.sort(t);
        return t.get(t.size() * 85 / 100);
    }
    private static int avg(int[] l, int w, int x0, int x1, int y0, int y1) {
        long s = 0; int n = 0;
        for (int y = y0; y < y1; y++) for (int x = x0; x < x1; x++) { s += l[y * w + x]; n++; }
        return n == 0 ? 0 : (int) (s * 16 / n);
    }
    static float BLUR = 0.058f;
    boolean dark() { return mean < 38 && bright < 120; }
    boolean blurry() { return sharp < BLUR; }

    /** Nearly the same picture. Photos taken minutes apart may differ more than unrelated ones. */
    static boolean alike(Quality a, Quality b, long apartMs) {
        if (a.detail < 8 || b.detail < 8) return false;
        boolean close = Math.abs(apartMs) < 10 * 60000L;
        int d = 0, max = close ? 56 : 22;
        for (int i = 0; i < 4; i++) if ((d += Long.bitCount(a.hash[i] ^ b.hash[i])) > max) return false;
        int c = 0;
        for (int i = 0; i < 48; i++) c += Math.abs((a.color[i] & 255) - (b.color[i] & 255));
        return c < 48 * (close ? 24 : 14);
    }
    String save() {
        StringBuilder s = new StringBuilder().append(sharp).append(';').append(mean).append(';').append(bright).append(';').append(detail);
        for (long x : hash) s.append(';').append(Long.toHexString(x));
        s.append(';');
        for (byte x : color) s.append(String.format(Locale.US, "%02x", x));
        return s.toString();
    }
    static Quality load(String t) {
        String[] s = t.split(";");
        Quality q = new Quality();
        q.sharp = Float.parseFloat(s[0]); q.mean = Integer.parseInt(s[1]); q.bright = Integer.parseInt(s[2]); q.detail = Integer.parseInt(s[3]);
        for (int i = 0; i < 4; i++) q.hash[i] = Long.parseUnsignedLong(s[4 + i], 16);
        for (int i = 0; i < 48; i++) q.color[i] = (byte) Integer.parseInt(s[8].substring(2 * i, 2 * i + 2), 16);
        return q;
    }
}
