package com.ghaida.film;

import android.app.*;
import android.content.*;
import android.content.pm.ApplicationInfo;
import android.database.Cursor;
import android.graphics.*;
import android.graphics.drawable.GradientDrawable;
import android.media.*;
import android.net.Uri;
import android.os.*;
import android.provider.DocumentsContract;
import android.provider.OpenableColumns;
import android.util.Size;
import android.view.*;
import android.widget.*;
import java.io.InputStream;
import java.text.SimpleDateFormat;
import java.util.*;
import java.util.concurrent.*;

public class MainActivity extends Activity implements SurfaceHolder.Callback {
    private static final int MAIN = Color.rgb(91, 42, 134), PALE = Color.rgb(241, 232, 249), INK = Color.rgb(36, 26, 46), GREY = Color.rgb(104, 92, 116);
    private static final int PHOTOS = 1, FOLDER = 2, SOUNDS = 3;
    static boolean debug;
    private static final Film film = new Film();
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final ExecutorService io = Executors.newSingleThreadExecutor(), thumbs = Executors.newFixedThreadPool(3);
    private SurfaceView screen;
    private boolean surface;
    private Preview preview;
    private double resumeAt;
    private TextView clock, photoCount, sum, status;
    private LinearLayout strip, songs, body, working;
    private Button play, trans, style, secs, quality, title, order, make;
    private ProgressBar bar;
    private Maker told;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        debug = (getApplicationInfo().flags & ApplicationInfo.FLAG_DEBUGGABLE) != 0;
        SharedPreferences s = getPreferences(0);
        film.transitions = s.getInt("transitions", 0); film.style = s.getInt("style", 1); film.seconds = s.getFloat("seconds", 5);
        film.fit = s.getBoolean("fit", false); film.uhd = s.getBoolean("uhd", true);
        getWindow().setStatusBarColor(Color.WHITE);
        getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR);
        LinearLayout root = col();
        root.setBackgroundColor(Color.WHITE);
        root.setFitsSystemWindows(true);
        root.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);

        FrameLayout stage = new FrameLayout(this) {
            @Override protected void onMeasure(int w, int h) {
                int W = View.MeasureSpec.getSize(w);
                super.onMeasure(w, View.MeasureSpec.makeMeasureSpec(Math.min(W * 9 / 16, getResources().getDisplayMetrics().heightPixels / 2), View.MeasureSpec.EXACTLY));
            }
        };
        stage.setBackgroundColor(Color.BLACK);
        screen = new SurfaceView(this);
        screen.getHolder().addCallback(this);
        stage.addView(screen, new FrameLayout.LayoutParams(-1, -1));
        root.addView(stage);

        ScrollView scroll = new ScrollView(this);
        body = col();
        body.setPadding(0, dp(4), 0, dp(20));
        scroll.addView(body);
        LinearLayout r = row(body);
        play = put(r, button("معاينة", false), 1);
        play.setOnClickListener(v -> { if (preview != null) { resumeAt = preview.at; stopPreview(); } else startPreview(); });
        Button again = put(r, button("من البداية", false), 1);
        again.setOnClickListener(v -> { stopPreview(); resumeAt = 0; startPreview(); });
        clock = text(14, GREY);
        clock.setGravity(Gravity.CENTER);
        r.addView(clock, new LinearLayout.LayoutParams(0, -2, 1));

        photoCount = head("الصور");
        r = row(body);
        put(r, button("اختيار صور", true), 1).setOnClickListener(v -> pick(PHOTOS));
        put(r, button("ألبوم كامل", true), 1).setOnClickListener(v -> pick(FOLDER));
        HorizontalScrollView hs = new HorizontalScrollView(this);
        strip = new LinearLayout(this);
        strip.setPadding(dp(12), dp(4), dp(12), dp(4));
        hs.addView(strip);
        body.addView(hs);
        r = row(body);
        order = put(r, button("ترتيب الصور", false), 1);
        order.setOnClickListener(v -> sort());
        put(r, button("مسح الصور", false), 1).setOnClickListener(v -> {
            if (film.shots.isEmpty()) return;
            new AlertDialog.Builder(this).setMessage("تشيل كل الصور من الفيلم؟ صورك في الجوال ما تتأثر.").setPositiveButton("نعم", (d, w) -> { film.shots.clear(); photosChanged(); }).setNegativeButton("لا", null).show();
        });

        head("الصوت");
        songs = col();
        body.addView(songs);
        r = row(body);
        put(r, button("إضافة ملفات صوت", true), 1).setOnClickListener(v -> pick(SOUNDS));

        head("الشكل");
        trans = setting("الانتقالات", v -> choose("الانتقالات", Film.TRANSITIONS, film.transitions, i -> film.transitions = i));
        style = setting("المؤثرات والألوان", v -> choose("المؤثرات والألوان", Film.STYLES, film.style, i -> film.style = i));
        secs = setting("مدة كل صورة", v -> {
            final double[] o = {3, 4, 5, 6, 8, 10};
            String[] n = new String[o.length + 1];
            int at = 0;
            for (int i = 0; i < o.length; i++) { n[i] = (int) o[i] + " ثواني"; if (o[i] == film.seconds) at = i; }
            n[o.length] = "حسب طول الصوت";
            choose("مدة كل صورة", n, film.fit ? o.length : at, i -> { film.fit = i == o.length; if (i < o.length) film.seconds = o[i]; else if (film.sounds.isEmpty()) toast("أضف ملف صوت أولًا، وبتتوزع الصور على طوله"); });
        });
        title = setting("عنوان البداية", v -> {
            EditText e = new EditText(this);
            e.setText(film.title);
            e.setHint("مثال: رحلتنا إلى أبها");
            new AlertDialog.Builder(this).setTitle("عنوان يظهر أول الفيلم").setView(e).setPositiveButton("حفظ", (d, w) -> { film.title = e.getText().toString().trim(); resumeAt = 0; changed(); })
                .setNegativeButton("بدون عنوان", (d, w) -> { film.title = ""; changed(); }).show();
        });
        quality = setting("الدقة", v -> choose("الدقة", new String[]{"4K للتلفزيون ويوتيوب", "Full HD أسرع وأصغر"}, film.uhd ? 0 : 1, i -> film.uhd = i == 0));
        sum = text(15, INK);
        sum.setPadding(dp(20), dp(12), dp(20), dp(4));
        body.addView(sum);
        root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));

        working = col();
        working.setPadding(dp(20), dp(4), dp(20), 0);
        status = text(15, INK);
        working.addView(status);
        bar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        bar.setMax(1000);
        working.addView(bar, new LinearLayout.LayoutParams(-1, dp(20)));
        root.addView(working);
        LinearLayout foot = row(root);
        make = put(foot, button("", true), 1);
        make.setOnClickListener(v -> make());
        setContentView(root);
        if (Build.VERSION.SDK_INT >= 33) requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS"}, 9);
        if (b == null) incoming(getIntent());
        showSongs();
        photosChanged();
    }
    @Override protected void onNewIntent(Intent i) { super.onNewIntent(i); incoming(i); }
    @Override protected void onResume() { super.onResume(); ui.removeCallbacks(tick); ui.post(tick); }
    @Override protected void onPause() { super.onPause(); if (preview != null) resumeAt = preview.at; stopPreview(); ui.removeCallbacks(tick); }
    @Override protected void onDestroy() { super.onDestroy(); io.shutdown(); thumbs.shutdownNow(); }
    @Override public void surfaceCreated(SurfaceHolder h) { }
    @Override public void surfaceChanged(SurfaceHolder h, int f, int w, int y) { surface = true; }
    @Override public void surfaceDestroyed(SurfaceHolder h) { surface = false; stopPreview(); }

    // ---------- choosing files ----------
    private void pick(int what) {
        Intent i = what == FOLDER ? new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE)
            : new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType(what == PHOTOS ? "image/*" : "audio/*").putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
        if (what != FOLDER) toast("اضغط مطولًا على أول ملف، ثم حدّد الباقي أو «تحديد الكل»");
        try { startActivityForResult(i, what); } catch (ActivityNotFoundException e) { toast("لا يوجد مدير ملفات"); }
    }
    private static List<Uri> uris(Intent d) {
        LinkedHashSet<Uri> r = new LinkedHashSet<>();
        if (d.getClipData() != null) for (int i = 0; i < d.getClipData().getItemCount(); i++) if (d.getClipData().getItemAt(i).getUri() != null) r.add(d.getClipData().getItemAt(i).getUri());
        if (d.getData() != null) r.add(d.getData());
        return new ArrayList<>(r);
    }
    private void incoming(Intent i) {
        if (!Intent.ACTION_SEND.equals(i.getAction()) && !Intent.ACTION_SEND_MULTIPLE.equals(i.getAction())) return;
        List<Uri> u = new ArrayList<>();
        if (Intent.ACTION_SEND.equals(i.getAction())) { Uri x = i.getParcelableExtra(Intent.EXTRA_STREAM); if (x != null) u.add(x); }
        else { List<Uri> l = i.getParcelableArrayListExtra(Intent.EXTRA_STREAM); if (l != null) u.addAll(l); }
        addPhotos(u);
    }
    @Override protected void onActivityResult(int rq, int rs, Intent d) {
        if (rs != RESULT_OK || d == null) return;
        if (rq == PHOTOS) addPhotos(uris(d));
        if (rq == SOUNDS) addSounds(uris(d));
        if (rq == FOLDER && d.getData() != null) {
            final Uri tree = d.getData();
            io.execute(() -> {
                List<Uri> u = new ArrayList<>();
                Uri kids = DocumentsContract.buildChildDocumentsUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree));
                try (Cursor c = getContentResolver().query(kids, new String[]{"document_id", "mime_type"}, null, null, null)) {
                    while (c != null && c.moveToNext()) if (String.valueOf(c.getString(1)).startsWith("image/")) u.add(DocumentsContract.buildDocumentUriUsingTree(tree, c.getString(0)));
                } catch (RuntimeException ignored) { }
                ui.post(() -> { if (u.isEmpty()) toast("لا توجد صور مباشرة داخل هذا المجلد"); else addPhotos(u); });
            });
        }
    }
    private void addPhotos(List<Uri> u) {
        if (u.isEmpty()) return;
        toast("جاري إضافة " + u.size() + " صورة");
        io.execute(() -> {
            List<Film.Shot> l = new ArrayList<>();
            int broken = 0;
            for (Uri x : u) {
                if (!"content".equals(x.getScheme())) continue;
                BitmapFactory.Options o = new BitmapFactory.Options();
                o.inJustDecodeBounds = true;
                try (InputStream in = getContentResolver().openInputStream(x)) { BitmapFactory.decodeStream(in, null, o); } catch (Exception ignored) { }
                if (o.outWidth <= 0) { broken++; continue; }
                Film.Shot s = new Film.Shot();
                s.uri = x;
                try (Cursor c = getContentResolver().query(x, null, null, null, null)) {
                    if (c != null && c.moveToFirst()) {
                        int n = c.getColumnIndex(OpenableColumns.DISPLAY_NAME), t = c.getColumnIndex("datetaken"), m = c.getColumnIndex("last_modified");
                        if (n >= 0 && c.getString(n) != null) s.name = c.getString(n);
                        if (t >= 0) s.time = c.getLong(t);
                        if (s.time == 0 && m >= 0) s.time = c.getLong(m);
                    }
                } catch (RuntimeException ignored) { }
                try (InputStream in = getContentResolver().openInputStream(x)) {
                    String d = new ExifInterface(in).getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL);
                    if (d != null) s.time = new SimpleDateFormat("yyyy:MM:dd HH:mm:ss", Locale.US).parse(d).getTime();
                } catch (Exception ignored) { }
                l.add(s);
            }
            Collections.sort(l, (a, b) -> Long.compare(a.time, b.time));
            final int f = broken;
            ui.post(() -> { film.shots.addAll(l); photosChanged(); if (f > 0) toast(f + " صورة تالفة ما انضافت"); });
        });
    }
    private void addSounds(List<Uri> u) {
        io.execute(() -> {
            List<Film.Sound> l = new ArrayList<>();
            int bad = 0;
            for (Uri x : u) {
                Film.Sound s = new Film.Sound();
                s.uri = x;
                s.name = "ملف صوت";
                try (Cursor c = getContentResolver().query(x, new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null)) { if (c != null && c.moveToFirst() && c.getString(0) != null) s.name = c.getString(0); } catch (RuntimeException ignored) { }
                try (Reader r = new Reader(this, x)) { s.seconds = r.durationUs / 1e6; l.add(s); } catch (Exception e) { bad++; }
            }
            final int f = bad;
            ui.post(() -> { film.sounds.addAll(l); if (f > 0) toast("تعذّر فتح " + f + " ملف صوت"); showSongs(); changed(); });
        });
    }

    // ---------- the lists ----------
    private void photosChanged() {
        strip.removeAllViews();
        for (Film.Shot s : film.shots) {
            ImageView v = new ImageView(this);
            v.setScaleType(ImageView.ScaleType.CENTER_CROP);
            v.setBackgroundColor(PALE);
            v.setContentDescription(s.name);
            v.setOnClickListener(x -> photo(s));
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(dp(96), dp(64));
            p.setMargins(dp(2), 0, dp(2), 0);
            strip.addView(v, p);
            thumbs.execute(() -> {
                try { Bitmap b = ImageDecoder.decodeBitmap(ImageDecoder.createSource(getContentResolver(), s.uri), (d, i, y) -> {
                    int m = Math.max(1, Math.min(i.getSize().getWidth() / 200, i.getSize().getHeight() / 130));
                    d.setTargetSampleSize(m);
                }); ui.post(() -> v.setImageBitmap(b)); } catch (Exception | OutOfMemoryError ignored) { }
            });
        }
        photoCount.setText("الصور (" + film.shots.size() + ")");
        changed();
    }
    private void photo(Film.Shot s) {
        int i = film.shots.indexOf(s);
        new AlertDialog.Builder(this).setTitle("صورة " + (i + 1) + " من " + film.shots.size())
            .setItems(new String[]{"عاينها في الفيلم", "خلّها أول صورة", "قدّمها خطوة", "أخّرها خطوة", "شيلها من الفيلم"}, (d, w) -> {
                if (w == 0) { for (Film.Scene x : film.scenes()) if (!x.title && x.shot == i) { stopPreview(); resumeAt = x.start; startPreview(); } return; }
                film.shots.remove(s);
                if (w < 4) film.shots.add(w == 1 ? 0 : Math.max(0, Math.min(film.shots.size(), w == 2 ? i - 1 : i + 1)), s);
                photosChanged();
            }).show();
    }
    private void sort() {
        new AlertDialog.Builder(this).setTitle("ترتيب الصور").setItems(new String[]{"من الأقدم للأحدث", "من الأحدث للأقدم", "حسب الاسم", "عشوائي"}, (d, w) -> {
            if (w == 3) Collections.shuffle(film.shots);
            else Collections.sort(film.shots, (a, b) -> w == 0 ? Long.compare(a.time, b.time) : w == 1 ? Long.compare(b.time, a.time) : a.name.compareToIgnoreCase(b.name));
            photosChanged();
        }).show();
    }
    private void showSongs() {
        songs.removeAllViews();
        for (Film.Sound s : film.sounds) {
            LinearLayout r = row(songs);
            TextView t = text(15, INK);
            t.setText(s.name + "  ·  " + time(s.seconds));
            t.setMaxLines(2);
            r.addView(t, new LinearLayout.LayoutParams(0, -2, 1));
            Button x = button("إزالة", false);
            x.setOnClickListener(v -> { film.sounds.remove(s); showSongs(); changed(); });
            r.addView(x, new LinearLayout.LayoutParams(dp(84), dp(48)));
        }
    }
    private interface Pick { void at(int i); }
    private void choose(String t, String[] n, int now, Pick p) {
        new AlertDialog.Builder(this).setTitle(t).setSingleChoiceItems(n, now, (d, i) -> { d.dismiss(); p.at(i); changed(); }).show();
    }
    private void changed() {
        boolean was = preview != null;
        if (was) { resumeAt = preview.at; stopPreview(); }
        trans.setText(Film.TRANSITIONS[film.transitions]);
        style.setText(Film.STYLES[film.style]);
        secs.setText(film.fit ? "حسب طول الصوت" : (int) film.seconds + " ثواني");
        title.setText(film.title.isEmpty() ? "بدون" : film.title);
        quality.setText(film.uhd ? "4K" : "Full HD");
        double len = film.length(), sl = film.soundLength();
        double gb = (film.bitrate() + 192000.0) * len / 8 / 1e9;
        sum.setText(film.shots.isEmpty() ? "ابدأ باختيار الصور. تقدر تشاركها للتطبيق من المعرض مباشرة."
            : "مدة الفيلم " + time(len) + "  ·  الحجم حتى " + (gb >= 1 ? String.format(Locale.US, "%.1f ج.ب", gb) : Math.max(1, Math.round(gb * 1000)) + " م.ب")
            + (film.sounds.isEmpty() ? "\nبدون صوت" : sl < len - 2 ? "\nالصوت أقصر من الفيلم، وبيتكرر للنهاية" : sl > len + 2 ? "\nالصوت أطول من الفيلم، وبيتوقف بهدوء مع النهاية" : ""));
        getPreferences(0).edit().putInt("transitions", film.transitions).putInt("style", film.style).putFloat("seconds", (float) film.seconds).putBoolean("fit", film.fit).putBoolean("uhd", film.uhd).apply();
        if (resumeAt > len - 2) resumeAt = 0;
        if (was) startPreview();
    }

    // ---------- preview ----------
    private void startPreview() {
        if (film.shots.isEmpty()) { toast("اختر الصور أولًا"); return; }
        if (FilmService.busy()) { toast("المعاينة تتوقف أثناء صنع الفيلم"); return; }
        if (!surface) return;
        stopPreview();
        preview = new Preview(this, film, screen.getHolder().getSurface(), screen.getWidth(), screen.getHeight(), resumeAt);
        preview.start();
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        play.setText("إيقاف");
    }
    private void stopPreview() {
        if (preview == null) return;
        Preview p = preview;
        preview = null;
        p.quit();
        play.setText("معاينة");
        getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
    }

    // ---------- making ----------
    private void make() {
        if (FilmService.busy()) { FilmService.maker.cancel = true; return; }
        if (film.shots.isEmpty()) { toast("اختر الصور أولًا"); return; }
        stopPreview();
        double need = (film.bitrate() + 192000.0) * film.length() / 8;
        if (new StatFs(Environment.getExternalStorageDirectory().getPath()).getAvailableBytes() < need * 1.05) { toast("المساحة الفاضية في الجوال ما تكفي لهذا الفيلم"); return; }
        int h = debug ? getIntent().getIntExtra("h", film.uhd ? 2160 : 1080) : film.uhd ? 2160 : 1080;
        String n = film.title.replaceAll("[\\\\/:*?\"<>|\\n]", " ").trim();
        FilmService.maker = new Maker(getApplicationContext(), film, h, (n.isEmpty() ? "فيلم" : n) + " " + new SimpleDateFormat("yyyy-MM-dd HH-mm", Locale.US).format(new Date()));
        FilmService.maker.start();
        startForegroundService(new Intent(this, FilmService.class));
        tick.run();
    }
    private final Runnable tick = new Runnable() { public void run() {
        ui.removeCallbacks(this);
        ui.postDelayed(this, 400);
        Maker m = FilmService.maker;
        boolean on = FilmService.busy();
        if ((working.getVisibility() == View.VISIBLE) != on) working.setVisibility(on ? View.VISIBLE : View.GONE);
        say(make, on ? "إلغاء" : "اصنع الفيلم");
        if (on) {
            bar.setProgress((int) (m.done * 1000));
            say(status, "جاري صنع الفيلم " + (int) (m.done * 100) + "%" + (m.leftSeconds >= 0 ? "  ·  المتبقي " + time(m.leftSeconds) : "") + "\nتقدر تستخدم الجوال، ويكمل في الخلفية");
        }
        if (m != null && m.finished && told != m) { told = m; FilmService.maker = null; over(m); }
        if (preview != null) {
            if (preview.error != null) { toast("تعذّرت المعاينة: " + preview.error); if (debug) android.util.Log.e("Film", "PREVIEW " + preview.error); stopPreview(); }
            else if (preview.over) { stopPreview(); resumeAt = 0; }
        }
        say(clock, film.shots.isEmpty() ? "" : time(preview != null ? preview.at : resumeAt) + " / " + time(film.length()));
    } };
    private void over(Maker m) {
        AlertDialog.Builder d = new AlertDialog.Builder(this).setPositiveButton("تم", null);
        if (m.error != null) { d.setTitle(m.cancel ? "أُلغي صنع الفيلم" : "لم يكتمل الفيلم"); if (!m.cancel) d.setMessage(m.error); }
        else d.setTitle("الفيلم جاهز").setMessage("تلقاه في المعرض، وفي مجلد Movies داخل «" + Maker.FOLDER + "»." + (m.broken > 0 ? "\n\nما انفتحت " + m.broken + " صورة وظهرت مكانها خلفية سادة." : ""))
            .setNegativeButton("مشاهدة", (x, w) -> go(new Intent(Intent.ACTION_VIEW).setDataAndType(m.result, "video/mp4").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)))
            .setNeutralButton("مشاركة", (x, w) -> go(Intent.createChooser(new Intent(Intent.ACTION_SEND).setType("video/mp4").putExtra(Intent.EXTRA_STREAM, m.result).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), null)));
        d.show();
    }
    private void go(Intent i) { try { startActivity(i); } catch (ActivityNotFoundException e) { toast("لا يوجد تطبيق مناسب"); } }

    // ---------- helpers ----------
    private static void say(TextView v, String s) { if (!s.contentEquals(v.getText())) v.setText(s); }
    private static String time(double x) { long s = Math.round(x); return s >= 3600 ? String.format(Locale.US, "%d:%02d:%02d", s / 3600, s / 60 % 60, s % 60) : String.format(Locale.US, "%d:%02d", s / 60, s % 60); }
    private int dp(int v) { return Math.round(v * getResources().getDisplayMetrics().density); }
    private void toast(String s) { Toast.makeText(this, s, Toast.LENGTH_LONG).show(); }
    private LinearLayout col() { LinearLayout l = new LinearLayout(this); l.setOrientation(LinearLayout.VERTICAL); return l; }
    private LinearLayout row(LinearLayout to) { LinearLayout l = new LinearLayout(this); l.setGravity(Gravity.CENTER_VERTICAL); l.setPadding(dp(16), dp(4), dp(16), dp(4)); to.addView(l); return l; }
    private TextView text(int sp, int c) { TextView t = new TextView(this); t.setTextSize(sp); t.setTextColor(c); return t; }
    private TextView head(String s) { TextView t = text(18, INK); t.setText(s); t.setTypeface(Typeface.DEFAULT_BOLD); t.setPadding(dp(20), dp(14), dp(20), dp(2)); body.addView(t); return t; }
    private Button put(LinearLayout r, Button b, float w) { LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, -2, w); p.setMargins(dp(4), 0, dp(4), 0); r.addView(b, p); return b; }
    private Button setting(String label, View.OnClickListener l) {
        LinearLayout r = row(body);
        TextView t = text(16, INK);
        t.setText(label);
        r.addView(t, new LinearLayout.LayoutParams(0, -2, 1));
        Button b = button("", false);
        b.setMaxLines(1);
        b.setEllipsize(android.text.TextUtils.TruncateAt.END);
        b.setContentDescription(null);
        b.setOnClickListener(l);
        r.addView(b, new LinearLayout.LayoutParams(0, -2, 1.1f));
        return b;
    }
    private Button button(String s, boolean on) {
        Button b = new Button(this);
        b.setText(s);
        b.setAllCaps(false);
        b.setTextSize(15);
        b.setMinWidth(0);
        b.setMinimumWidth(0);
        b.setMinHeight(dp(48));
        GradientDrawable g = new GradientDrawable();
        g.setCornerRadius(dp(12));
        g.setColor(on ? MAIN : PALE);
        b.setBackground(g);
        b.setTextColor(on ? Color.WHITE : MAIN);
        return b;
    }
}
