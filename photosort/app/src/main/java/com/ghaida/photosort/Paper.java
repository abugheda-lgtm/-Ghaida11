package com.ghaida.photosort;

/** Finds printed or written pages from pixels alone, so it also works for Arabic. */
final class Paper {
    /** Share of the picture covered by lines of ink on a pale plain background, 0..1. */
    static float score(int[] px, int w, int h) {
        int[] lum = new int[w * h];
        long[] sum = new long[(w + 1) * (h + 1)];
        for (int y = 0; y < h; y++) {
            long line = 0;
            for (int x = 0; x < w; x++) {
                int p = px[y * w + x], l = (((p >> 16) & 255) * 3 + ((p >> 8) & 255) * 6 + (p & 255)) / 10;
                lum[y * w + x] = l;
                line += l;
                sum[(y + 1) * (w + 1) + x + 1] = sum[y * (w + 1) + x + 1] + line;
            }
        }
        final int T = 24, R = 12;
        int tiles = 0, text = 0, blank = 0;
        for (int ty = 0; ty + T <= h; ty += T) for (int tx = 0; tx + T <= w; tx += T) {
            tiles++;
            int ink = 0, flips = 0, pale = 0;
            for (int y = ty; y < ty + T; y++) {
                boolean was = false;
                for (int x = tx; x < tx + T; x++) {
                    int x0 = Math.max(0, x - R), x1 = Math.min(w, x + R + 1), y0 = Math.max(0, y - R), y1 = Math.min(h, y + R + 1);
                    long s = sum[y1 * (w + 1) + x1] - sum[y0 * (w + 1) + x1] - sum[y1 * (w + 1) + x0] + sum[y0 * (w + 1) + x0];
                    int l = lum[y * w + x], p = px[y * w + x];
                    boolean dark = l * 100L * (x1 - x0) * (y1 - y0) < s * 88;
                    if (dark) ink++;
                    else {
                        int r = (p >> 16) & 255, g = (p >> 8) & 255, b = p & 255;
                        if (l > 105 && Math.max(r, Math.max(g, b)) - Math.min(r, Math.min(g, b)) < 60) pale++;
                    }
                    if (x > tx && dark != was) flips++;
                    was = dark;
                }
            }
            int all = T * T;
            boolean bg = pale > (all - ink) * 0.85f;
            if (bg && ink > all * 0.04f && ink < all * 0.42f && flips > T * 1.5f) text++;
            else if (bg && ink <= all * 0.04f) blank++;
        }
        if (tiles == 0 || text < tiles * 0.08f) return 0;
        return (text + Math.min(blank, text * 2)) / (float) tiles;
    }
}
