package com.ghaida.photosort;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;

/** Nearest town for a coordinate, without internet. Names: GeoNames, CC BY 4.0. */
final class Places {
    private static final class P { float lat, lon; int pop; String name, code; }
    private static final Locale AR = new Locale("ar");
    private final Map<Integer, List<P>> grid = new HashMap<>();

    Places(InputStream in) throws IOException {
        try (BufferedReader r = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8))) {
            for (String l; (l = r.readLine()) != null; ) {
                String[] s = l.split("\t");
                P p = new P();
                p.lat = Float.parseFloat(s[0]);
                p.lon = Float.parseFloat(s[1]);
                p.pop = Integer.parseInt(s[2]);
                p.name = s[3];
                p.code = s[4];
                grid.computeIfAbsent(cell(p.lat, p.lon), k -> new ArrayList<>()).add(p);
            }
        }
    }
    private static int cell(double lat, double lon) { return (int) Math.floor(lat) * 1000 + Math.floorMod((int) Math.floor(lon), 360); }

    /** Big cities reach further than villages, so a suburb is named after its city. */
    void name(Photo photo) {
        double lat = photo.lat, lon = photo.lon;
        if (Double.isNaN(lat) || Double.isNaN(lon)) return;
        P best = null;
        double top = Double.MAX_VALUE, far = 0;
        Map<String, Double> land = new HashMap<>();
        for (int a = -1; a <= 1; a++) for (int o = -2; o <= 2; o++) {
            List<P> l = grid.get(cell(lat + a, lon + o));
            if (l != null) for (P p : l) {
                double dy = (p.lat - lat) * 111.2, dl = Math.abs(p.lon - lon), dx = Math.min(dl, 360 - dl) * 111.2 * Math.cos(Math.toRadians(lat));
                double km = Math.hypot(dx, dy), s = km / Math.max(3, 0.012 * Math.sqrt(p.pop));
                land.merge(p.code, km, Math::min);
                if (s < top) { top = s; best = p; far = km; }
            }
        }
        // far from any town the nearest one may be across a border: only name the country when it is clear
        boolean sure = best != null;
        if (sure && far > 110) for (Map.Entry<String, Double> e : land.entrySet()) if (!e.getKey().equals(best.code) && e.getValue() < far * 1.6) sure = false;
        if (sure) photo.country = new Locale("", best.code).getDisplayCountry(AR);
        if (best == null || far > 110) photo.place = "خارج المدن";
        else photo.place = far > Math.max(20, 0.02 * Math.sqrt(best.pop)) ? "قرب " + best.name : best.name;
    }
}
