package com.ghaida.alive;

import android.content.*;
import android.graphics.*;
import android.net.Uri;
import android.os.*;
import android.provider.MediaStore;
import android.util.Base64;
import java.io.*;
import java.text.SimpleDateFormat;
import java.util.*;
import java.util.regex.*;
import org.json.*;

/** Sends one photo and brings back one video, saved in the gallery. The photo itself is never changed. */
final class Maker extends Thread {
    static final String FOLDER = "حرّك الصور";
    private final Context c;
    private final String key, motion, size;
    private final Bitmap photo;
    private final int seconds;
    final long began = SystemClock.elapsedRealtime();
    volatile boolean cancel, finished;
    volatile String error, stage = "تجهيز الصورة";
    volatile Uri result;

    Maker(Context c, String key, Bitmap photo, String motion, int seconds, String size) {
        super("maker");
        this.c = c; this.key = key; this.photo = photo; this.motion = motion; this.seconds = seconds; this.size = size;
    }

    @Override public void run() {
        boolean sent = false;
        try {
            boolean wide = photo.getWidth() > photo.getHeight();
            ByteArrayOutputStream jpg = new ByteArrayOutputStream();
            frame(photo, wide).compress(Bitmap.CompressFormat.JPEG, 92, jpg);
            JSONObject body = new JSONObject().put("model", Api.MODEL).put("store", false)
                .put("input", new JSONArray()
                    .put(new JSONObject().put("type", "image").put("mime_type", "image/jpeg").put("data", Base64.encodeToString(jpg.toByteArray(), Base64.NO_WRAP)))
                    .put(new JSONObject().put("type", "text").put("text", prompt())))
                .put("response_format", new JSONObject().put("type", "video").put("aspect_ratio", wide ? "16:9" : "9:16")
                    .put("resolution", size).put("duration", seconds + "s").put("delivery", "uri"))
                .put("generation_config", new JSONObject().put("video_config", new JSONObject().put("task", "image_to_video")));
            halt();
            stage = "الذكاء الاصطناعي يحرّك الصورة";
            sent = true;
            JSONObject a = Api.post("/v1beta/interactions", key, body);
            JSONObject v = video(a);
            stage = "حفظ الفيديو";
            if (v == null) throw new Api.Refused("ما رجع فيديو من قوقل. غالبًا رفضت الصورة أو الحركة حسب سياسة الأمان. جرّب حركة أو صورة ثانية.");
            save(v);
        } catch (Api.Refused e) { error = e.getMessage();
        } catch (InterruptedException e) { error = "أُلغي";
        } catch (Exception e) {
            String m = String.valueOf(e.getMessage());
            error = m.contains("ENOSPC") || m.contains("No space") ? "لا توجد مساحة كافية في الجوال."
                : sent ? "انقطع الاتصال قبل وصول الفيديو. ممكن تكون قوقل حسبت تكلفته، فتأكد من النت قبل تعيد.\n\n" + m
                : "تعذّر الاتصال. تأكد من النت.\n\n" + m;
        } catch (OutOfMemoryError e) { error = "ذاكرة الجوال ما كفت. جرّب مدة أقصر أو دقة أقل.";
        } finally { finished = true; }
    }
    private void halt() throws InterruptedException { if (cancel) throw new InterruptedException(); }

    private String prompt() {
        return "Use the attached photo as the exact first frame of the video and bring the people in it to life. Movement: " + motion + "\n"
            + "Keep every person's face, age, hair, body and clothes exactly as in the photo, and keep the background the same. "
            + "The movement is natural, smooth and realistic, with blinking and gentle breathing. One continuous shot with a steady camera. "
            + "Do not add people, objects, captions or text. If the photo has soft blurred borders, leave them blurred and still. "
            + "Everyone stays fully dressed and the scene is suitable for a family. "
            + "Sound: only quiet natural background sound. Nobody speaks and there is no music.";
    }
    /** The service makes only 16:9 or 9:16, so the whole photo is fitted inside with a blurred border and no face is cut. */
    static Bitmap frame(Bitmap p, boolean wide) {
        int w = wide ? 1920 : 1080, h = wide ? 1080 : 1920;
        Bitmap out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        Canvas k = new Canvas(out);
        Paint q = new Paint(Paint.FILTER_BITMAP_FLAG | Paint.ANTI_ALIAS_FLAG);
        Bitmap soft = p;
        while (soft.getWidth() > 32 && soft.getHeight() > 32) soft = Bitmap.createScaledBitmap(soft, soft.getWidth() / 2, soft.getHeight() / 2, true);
        while (soft.getWidth() < w / 2) soft = Bitmap.createScaledBitmap(soft, soft.getWidth() * 2, soft.getHeight() * 2, true);
        put(k, soft, w, h, Math.max((float) w / soft.getWidth(), (float) h / soft.getHeight()), q);
        put(k, p, w, h, Math.min((float) w / p.getWidth(), (float) h / p.getHeight()), q);
        return out;
    }
    private static void put(Canvas k, Bitmap b, int w, int h, float s, Paint q) {
        float bw = b.getWidth() * s, bh = b.getHeight() * s;
        k.drawBitmap(b, null, new RectF((w - bw) / 2, (h - bh) / 2, (w + bw) / 2, (h + bh) / 2), q);
    }
    private static JSONObject video(JSONObject a) {
        JSONArray s = a.optJSONArray("steps");
        for (int i = s == null ? -1 : s.length() - 1; i >= 0; i--) {
            JSONArray k = s.optJSONObject(i) == null ? null : s.optJSONObject(i).optJSONArray("content");
            for (int j = 0; k != null && j < k.length(); j++) {
                JSONObject v = k.optJSONObject(j);
                if (v != null && "video".equals(v.optString("type")) && (v.has("uri") || v.has("data"))) return v;
            }
        }
        return null;
    }
    private void save(JSONObject v) throws Exception {
        ContentResolver cr = c.getContentResolver();
        ContentValues n = new ContentValues();
        n.put(MediaStore.MediaColumns.DISPLAY_NAME, "AI " + new SimpleDateFormat("yyyy-MM-dd HH-mm-ss", Locale.US).format(new Date()) + ".mp4");
        n.put(MediaStore.MediaColumns.MIME_TYPE, "video/mp4");
        n.put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_MOVIES + "/" + FOLDER);
        n.put(MediaStore.MediaColumns.IS_PENDING, 1);
        Uri dst = cr.insert(MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY), n);
        if (dst == null) throw new IOException("تعذّر إنشاء الملف");
        try {
            if (v.has("data")) try (OutputStream o = cr.openOutputStream(dst)) { o.write(Base64.decode(v.getString("data"), Base64.DEFAULT)); }
            else fetch(v.getString("uri"), cr, dst);
            n.clear();
            n.put(MediaStore.MediaColumns.IS_PENDING, 0);
            cr.update(dst, n, null, null);
            result = dst;
        } catch (Exception | OutOfMemoryError e) { cr.delete(dst, null, null); throw e; }
    }
    private void fetch(String uri, ContentResolver cr, Uri dst) throws Exception {
        Matcher m = Pattern.compile("files/([A-Za-z0-9_-]+)").matcher(uri);
        if (!m.find()) throw new IOException("bad file address");
        String file = Api.base + "/v1beta/files/" + m.group(1);
        // The video is already paid for, so a weak network gets several chances here.
        for (int i = 0, bad = 0; ; i++) {
            try {
                String s = Api.get(file, key).optString("state");
                if (s.equals("FAILED")) throw new Api.Refused("قوقل ما قدرت تجهّز ملف الفيديو. جرّب مرة ثانية.");
                if (s.equals("ACTIVE")) {
                    try (OutputStream o = cr.openOutputStream(dst, "wt")) { Api.download(file + ":download?alt=media", key, o); }
                    return;
                }
                if (i > 100) throw new Api.Refused("تأخر تجهيز الفيديو عند قوقل. جرّب بعد قليل.");
            } catch (Api.Refused e) { throw e;
            } catch (IOException e) { if (++bad > 8 || String.valueOf(e.getMessage()).contains("ENOSPC")) throw e; }
            Thread.sleep(3000);
        }
    }
}
