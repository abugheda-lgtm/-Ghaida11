package com.ghaida.photosort;

import java.io.*;
import java.security.MessageDigest;
import java.util.*;

/** Finds identical files and look-alike photos, and picks the one worth keeping. */
final class Twins {
    /** Photos inside other apps' folders are left out: moving them would break chats. */
    static void find(List<Photo> all) {
        List<Photo> mine = new ArrayList<>();
        for (Photo p : all) { p.same = p.near = -1; p.keepSame = p.keepNear = false; if (!Mover.appOwned(p.path)) mine.add(p); }
        mine.sort((a, b) -> Long.compare(a.taken, b.taken));
        int set = 0;
        Map<Long, List<Photo>> size = new LinkedHashMap<>();
        for (Photo p : mine) size.computeIfAbsent(p.size, k -> new ArrayList<>()).add(p);
        for (List<Photo> l : size.values()) if (l.size() > 1) {
            Map<String, List<Photo>> m = new LinkedHashMap<>();
            for (Photo p : l) { String h = hash(p.path); if (h != null) m.computeIfAbsent(h, k -> new ArrayList<>()).add(p); }
            for (List<Photo> g : m.values()) if (g.size() > 1) {
                set++;
                Photo best = g.get(0); // prefer the camera folder, then the shorter name ("a.jpg" over "a (1).jpg")
                for (Photo p : g) { p.same = set; if (rank(p) < rank(best)) best = p; }
                best.keepSame = true;
            }
        }
        List<List<Photo>> sets = new ArrayList<>();
        for (Photo p : mine) {
            if (p.look == null || p.cat == Photo.DOCS || (p.same >= 0 && !p.keepSame)) continue; // two pages can look alike
            List<Photo> in = null;
            for (int i = sets.size() - 1; i >= 0 && in == null; i--) {
                Photo f = sets.get(i).get(0);
                if (f.cat == p.cat && Quality.alike(f.look, p.look, p.taken - f.taken)) in = sets.get(i);
            }
            if (in == null) sets.add(in = new ArrayList<>());
            in.add(p);
        }
        set = 0;
        for (List<Photo> g : sets) if (g.size() > 1) {
            set++;
            Photo best = g.get(0);
            for (Photo p : g) { p.near = set; if (worth(p) > worth(best)) best = p; }
            best.keepNear = true;
        }
    }
    private static int rank(Photo p) { return (p.path.contains("/DCIM/") ? 0 : 1000) + Math.min(999, new File(p.path).getName().length()); }
    private static double worth(Photo p) { return (p.look.dark() ? 0 : 1) + Math.min(0.5, p.look.sharp) * 4 + Math.log10(p.size + 10) * 0.3; }
    private static String hash(String path) {
        try (InputStream in = new FileInputStream(path)) {
            MessageDigest d = MessageDigest.getInstance("SHA-256");
            byte[] b = new byte[1 << 17];
            for (int n; (n = in.read(b)) > 0; ) d.update(b, 0, n);
            return Arrays.toString(d.digest());
        } catch (Exception e) { return null; }
    }
}
