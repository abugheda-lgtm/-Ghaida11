package com.ghaida.photosort;

import android.util.Base64;
import java.util.*;

final class Photo {
    static final int GROUP = 0, PAIR = 1, PEOPLE = 2, DOCS = 3, VIEWS = 4, OTHER = 5;
    static final String[] NAMES = {"صور جماعية", "صور ثنائية", "صور شخصية", "وثائق", "مناظر", "أخرى"};

    static final class Face {
        final byte[] vec;           // unit vector * 127
        final float x, y, w;        // centre and width, as shares of the picture
        String force;               // a name the person chose, "-" for nobody
        String group;               // result of grouping
        Face(byte[] v, float x, float y, float w) { vec = v; this.x = x; this.y = y; this.w = w; }
    }
    long id, size, modified, taken;
    String path;
    volatile int cat = -1;
    double lat = Double.NaN, lon = Double.NaN;
    volatile List<Face> faces = new ArrayList<>();
    int width, height;
    String place, country;
    Quality look;
    int same = -1, near = -1;   // set of identical or look-alike photos
    boolean keepSame, keepNear; // the one that stays

    /** Under one megapixel: soft when printed or zoomed. */
    boolean low() { return width > 0 && height > 0 && (long) width * height < 1000000; }

    String key() { return id + ":" + size + ":" + modified; }
    android.net.Uri uri() {
        return android.content.ContentUris.withAppendedId(android.provider.MediaStore.Images.Media.EXTERNAL_CONTENT_URI, id);
    }
    /** One line that keeps everything learnt about the photo. */
    String save() {
        StringBuilder b = new StringBuilder(key()).append('\t').append(cat).append('\t').append(lat).append('\t').append(lon).append('\t').append(look == null ? "" : look.save());
        for (Face f : faces) b.append('\t').append(Base64.encodeToString(f.vec, Base64.NO_WRAP)).append('|').append(f.x).append('|').append(f.y)
            .append('|').append(f.w).append('|').append(f.force == null ? "" : f.force);
        return b.append('\n').toString();
    }
    void load(String[] s) {
        List<Face> l = new ArrayList<>();
        for (int i = 5; i < s.length; i++) {
            String[] a = s[i].split("\\|", -1);
            Face f = new Face(Base64.decode(a[0], 0), Float.parseFloat(a[1]), Float.parseFloat(a[2]), Float.parseFloat(a[3]));
            if (!a[4].isEmpty()) f.force = a[4];
            l.add(f);
        }
        lat = Double.parseDouble(s[2]);
        lon = Double.parseDouble(s[3]);
        faces = l;
        look = s[4].isEmpty() ? null : Quality.load(s[4]);
        cat = Integer.parseInt(s[1]);
    }
}
