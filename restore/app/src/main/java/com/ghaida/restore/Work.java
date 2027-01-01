package com.ghaida.restore;

import android.content.*;
import android.graphics.*;
import android.media.ExifInterface;
import android.net.Uri;
import android.os.*;
import android.provider.MediaStore;
import android.util.Log;
import java.io.*;
import java.text.SimpleDateFormat;
import java.util.*;

/** Restores the chosen photos one by one and saves each as a new file. */
final class Work extends Thread {
    static final String FOLDER = "صور مرمّمة";
    static final class Item { Uri src, done; String name = "", error; int faces, w, h; }
    final List<Item> items;
    private final Context c;
    private final int mode;
    private final float faceStrength;
    private final boolean tone;
    volatile int at;
    volatile double share;
    volatile String what = "";
    volatile boolean cancel, finished;
    private Restorer r;

    Work(Context c, List<Item> items, int mode, float faceStrength, boolean tone) {
        super(null, null, "restore", 8 << 20);
        this.c = c; this.items = items; this.mode = mode; this.faceStrength = faceStrength; this.tone = tone;
    }
    void cancel() { cancel = true; Restorer x = r; if (x != null) x.cancel = true; }

    @Override public void run() {
        try (Restorer x = new Restorer(c)) {
            r = x;
            for (at = 0; at < items.size() && !cancel; at++) {
                Item i = items.get(at);
                share = 0;
                long t = SystemClock.elapsedRealtime();
                try {
                    Bitmap b = ImageDecoder.decodeBitmap(ImageDecoder.createSource(c.getContentResolver(), i.src), (d, info, s) -> {
                        int w = info.getSize().getWidth(), h = info.getSize().getHeight(), m = Math.max(w, h);
                        d.setAllocator(ImageDecoder.ALLOCATOR_SOFTWARE);
                        d.setTargetColorSpace(ColorSpace.get(ColorSpace.Named.SRGB));
                        if (m > 4000) d.setTargetSize(Math.max(1, (int) (w * 4000L / m)), Math.max(1, (int) (h * 4000L / m)));
                    });
                    if (b.getConfig() != Bitmap.Config.ARGB_8888) b = b.copy(Bitmap.Config.ARGB_8888, false);
                    if (Math.min(b.getWidth(), b.getHeight()) < 24) throw new IOException("الصورة صغيرة جدًا");
                    if (b.hasAlpha()) { Bitmap f = Bitmap.createBitmap(b.getWidth(), b.getHeight(), Bitmap.Config.ARGB_8888); Canvas k = new Canvas(f); k.drawColor(Color.WHITE); k.drawBitmap(b, 0, 0, null); b = f; }
                    int w = b.getWidth(), h = b.getHeight();
                    Bitmap o = x.run(b, mode, faceStrength, tone, (s, n) -> { share = s; what = n; });
                    i.faces = x.faces; i.w = o.getWidth(); i.h = o.getHeight();
                    i.done = save(i, o);
                    o.recycle();
                    if (MainActivity.debug) Log.i("Restore", "MADE " + i.name + " " + w + "x" + h + " -> " + i.w + "x" + i.h + " faces=" + i.faces + " mode=" + mode + " in " + (SystemClock.elapsedRealtime() - t) + "ms");
                } catch (InterruptedException e) { break; }
                catch (Exception | OutOfMemoryError e) {
                    if (cancel) break;
                    i.error = e instanceof OutOfMemoryError ? "الذاكرة لا تكفي لهذه الصورة" : String.valueOf(e.getMessage());
                    if (MainActivity.debug) Log.e("Restore", "FAILED " + i.name, e);
                }
            }
        } finally { finished = true; }
    }
    private Uri save(Item i, Bitmap b) throws IOException {
        int dot = i.name.lastIndexOf('.');
        String n = (dot > 0 ? i.name.substring(0, dot) : i.name.isEmpty() ? "صورة" : i.name).replaceAll("[\\\\/:*?\"<>|]", " ") + " - 4K.jpg";
        String when = null;
        try (InputStream in = c.getContentResolver().openInputStream(i.src)) { ExifInterface e = new ExifInterface(in); when = e.getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL); } catch (IOException | RuntimeException ignored) { }
        ContentResolver cr = c.getContentResolver();
        ContentValues v = new ContentValues();
        v.put(MediaStore.MediaColumns.DISPLAY_NAME, n);
        v.put(MediaStore.MediaColumns.MIME_TYPE, "image/jpeg");
        v.put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/" + FOLDER);
        v.put(MediaStore.MediaColumns.IS_PENDING, 1);
        Uri u = cr.insert(MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY), v);
        if (u == null) throw new IOException("تعذّر إنشاء الملف");
        try {
            try (OutputStream o = cr.openOutputStream(u, "w")) { if (!b.compress(Bitmap.CompressFormat.JPEG, 95, o)) throw new IOException("تعذّر الحفظ، تأكد من المساحة"); }
            if (when != null) try (ParcelFileDescriptor p = cr.openFileDescriptor(u, "rw")) { ExifInterface e = new ExifInterface(p.getFileDescriptor()); e.setAttribute(ExifInterface.TAG_DATETIME_ORIGINAL, when); e.saveAttributes(); } catch (IOException ignored) { }
            v.clear();
            v.put(MediaStore.MediaColumns.IS_PENDING, 0);
            cr.update(u, v, null, null);
            return u;
        } catch (IOException | RuntimeException e) { cr.delete(u, null, null); throw e; }
    }
}
