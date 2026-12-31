package com.ghaida.photosort;

import java.util.*;

/** Groups faces of the same person. Pure Java. */
final class People {
    static float JOIN = 0.45f, MERGE = 0.55f;
    static final class Group {
        final float[] sum; int n; String name; float[] unit;
        Group(int d) { sum = new float[d]; }
        void add(float[] v) { for (int i = 0; i < v.length; i++) sum[i] += v[i]; n++; unit = null; }
        float[] unit() { if (unit == null) unit = People.unit(sum); return unit; }
    }
    static float[] unit(float[] v) {
        double s = 0;
        for (float x : v) s += x * x;
        s = Math.sqrt(s) + 1e-9;
        float[] r = new float[v.length];
        for (int i = 0; i < v.length; i++) r[i] = (float) (v[i] / s);
        return r;
    }
    static float[] unit(byte[] b) { float[] v = new float[b.length]; for (int i = 0; i < b.length; i++) v[i] = b[i]; return unit(v); }
    static float dot(float[] a, float[] b) { float s = 0; for (int i = 0; i < a.length; i++) s += a[i] * b[i]; return s; }

    /** Group index of every vector; known people come first and keep their index. */
    static int[] cluster(float[][] v, List<Group> known, List<Group> out) {
        List<Group> g = new ArrayList<>();
        for (Group k : known) { Group c = new Group(k.sum.length); c.name = k.name; c.add(k.unit()); g.add(c); }
        int[] at = new int[v.length];
        for (int i = 0; i < v.length; i++) {
            int b = best(v[i], g);
            if (b < 0) { b = g.size(); g.add(new Group(v[i].length)); }
            g.get(b).add(v[i]);
            at[i] = b;
        }
        for (int round = 0; round < 3; round++) {
            int[] to = new int[g.size()];
            for (int i = 0; i < to.length; i++) to[i] = i;
            for (boolean again = true; again; ) {
                again = false;
                float top = MERGE;
                int a = -1, b = -1;
                for (int i = 0; i < g.size(); i++) if (to[i] == i && g.get(i).n > 0) for (int j = i + 1; j < g.size(); j++) {
                    if (to[j] != j || g.get(j).n == 0 || (g.get(i).name != null && g.get(j).name != null && !g.get(i).name.equals(g.get(j).name))) continue;
                    float d = dot(g.get(i).unit(), g.get(j).unit());
                    // single faces need more certainty than groups with a settled average
                    if (Math.min(g.get(i).n, g.get(j).n) > 1) d += 0.05f;
                    if (d >= top) { top = d; a = i; b = j; }
                }
                if (a >= 0) {
                    Group x = g.get(a), y = g.get(b);
                    for (int k = 0; k < x.sum.length; k++) x.sum[k] += y.sum[k];
                    x.n += y.n;
                    x.unit = null;
                    y.n = 0;
                    if (x.name == null) x.name = y.name;
                    to[b] = a;
                    again = true;
                }
            }
            List<Group> fresh = new ArrayList<>();
            for (Group o : g) { Group c = new Group(o.sum.length); c.name = o.name; c.unit = o.n == 0 ? null : o.unit(); fresh.add(c); }
            List<Group> use = g;
            for (int i = 0; i < v.length; i++) {
                int b = bestAlive(v[i], use);
                if (b < 0) { b = at[i]; while (to[b] != b) b = to[b]; }
                at[i] = b;
            }
            for (int i = 0; i < v.length; i++) { Group c = fresh.get(at[i]); float[] u = c.unit; c.add(v[i]); c.unit = u; }
            for (int i = 0; i < fresh.size(); i++) { Group c = fresh.get(i); c.unit = null; if (c.name != null && i < known.size()) c.add(known.get(i).unit()); }
            g = fresh;
        }
        out.addAll(g);
        return at;
    }
    private static int best(float[] v, List<Group> g) {
        float t = JOIN; int b = -1;
        for (int i = 0; i < g.size(); i++) { float d = dot(v, g.get(i).unit()); if (d >= t) { t = d; b = i; } }
        return b;
    }
    private static int bestAlive(float[] v, List<Group> g) {
        float t = JOIN; int b = -1;
        for (int i = 0; i < g.size(); i++) { if (g.get(i).n == 0) continue; float d = dot(v, g.get(i).unit()); if (d >= t) { t = d; b = i; } }
        return b;
    }
}
