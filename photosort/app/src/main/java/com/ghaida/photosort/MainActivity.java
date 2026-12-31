package com.ghaida.photosort;

import android.app.*;
import android.content.*;
import android.content.pm.ApplicationInfo;
import android.database.Cursor;
import android.graphics.*;
import android.graphics.drawable.GradientDrawable;
import android.media.MediaScannerConnection;
import android.net.Uri;
import android.os.*;
import android.provider.*;
import android.util.*;
import android.view.*;
import android.widget.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;

public class MainActivity extends Activity {
    private static final int BLUE = Color.rgb(31, 78, 140), PALE = Color.rgb(228, 236, 247),
        INK = Color.rgb(27, 34, 44), GREY = Color.rgb(92, 102, 115);
    private static final int WORKERS = 3;

    private final Handler ui = new Handler(Looper.getMainLooper());
    private final ExecutorService bg = Executors.newSingleThreadExecutor(), thumbs = Executors.newFixedThreadPool(4);
    private final LruCache<Long, Bitmap> cache = new LruCache<Long, Bitmap>(48 << 20) {
        @Override protected int sizeOf(Long k, Bitmap b) { return b.getByteCount(); }
    };
    private Mover mover;
    private volatile boolean stop;
    private boolean busy;
    private int cat;
    private List<Photo> photos = new ArrayList<>();
    private List<Photo> shown = new ArrayList<>();
    private final Set<Photo> picked = new HashSet<>();

    private LinearLayout home, work, result;
    private Button allow, camera, everything, undo, main;
    private final Button[] tabs = new Button[4];
    private TextView intro, status, none;
    private ProgressBar bar;
    private GridView grid;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        Classifier.log = (getApplicationInfo().flags & ApplicationInfo.FLAG_DEBUGGABLE) != 0;
        mover = new Mover(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES), new File(getFilesDir(), "undo"));
        getWindow().setStatusBarColor(Color.WHITE);
        getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR);
        FrameLayout root = new FrameLayout(this);
        root.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
        root.setBackgroundColor(Color.WHITE);
        root.setFitsSystemWindows(true);

        home = col();
        home.setGravity(Gravity.CENTER_VERTICAL);
        TextView t = text(28, INK);
        t.setText("فرز الصور");
        t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setPadding(dp(20), 0, dp(20), dp(8));
        home.addView(t);
        intro = text(16, GREY);
        intro.setPadding(dp(20), 0, dp(20), dp(16));
        home.addView(intro);
        allow = add(home, "السماح بالوصول للصور", true, v -> askAccess());
        camera = add(home, "فرز صور الكاميرا", true, v -> scan(true));
        everything = add(home, "فرز كل صور الجوال", false, v -> scan(false));
        undo = add(home, "التراجع عن آخر فرز", false, v -> confirmUndo());
        root.addView(home);

        work = col();
        work.setGravity(Gravity.CENTER);
        status = text(18, INK);
        status.setGravity(Gravity.CENTER);
        work.addView(status);
        bar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        work.addView(bar, margin());
        add(work, "إيقاف", false, v -> stop = true);
        root.addView(work);

        result = col();
        LinearLayout row = new LinearLayout(this);
        row.setPadding(dp(8), dp(4), dp(8), dp(4));
        for (int i = 0; i < 4; i++) {
            final int c = i;
            tabs[i] = button("", false);
            tabs[i].setTextSize(13);
            tabs[i].setPadding(dp(2), dp(4), dp(2), dp(4));
            tabs[i].setOnClickListener(v -> { cat = c; picked.clear(); show(); grid.setSelection(0); });
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, dp(56), 1);
            p.setMargins(dp(3), dp(3), dp(3), dp(3));
            row.addView(tabs[i], p);
        }
        result.addView(row);
        none = text(16, GREY);
        none.setGravity(Gravity.CENTER);
        none.setPadding(dp(20), dp(8), dp(20), dp(8));
        result.addView(none);
        grid = new GridView(this);
        grid.setNumColumns(3);
        grid.setHorizontalSpacing(dp(3));
        grid.setVerticalSpacing(dp(3));
        grid.setFastScrollEnabled(true);
        grid.setAdapter(adapter);
        grid.setOnItemClickListener((a, v, i, id) -> { Photo p = shown.get(i); if (!picked.remove(p)) picked.add(p); show(); });
        grid.setOnItemLongClickListener((a, v, i, id) -> { preview(shown.get(i)); return true; });
        result.addView(grid, new LinearLayout.LayoutParams(-1, 0, 1));
        main = add(result, "", true, v -> { if (picked.isEmpty()) confirmRun(); else recategorize(); });
        root.addView(result);
        setContentView(root);
        page(home);
    }
    @Override protected void onResume() { super.onResume(); refreshHome(); }
    @Override protected void onDestroy() { super.onDestroy(); stop = true; bg.shutdown(); thumbs.shutdownNow(); }
    @Override public void onBackPressed() {
        if (busy) moveTaskToBack(true);
        else if (!picked.isEmpty()) { picked.clear(); show(); }
        else if (result.getVisibility() == View.VISIBLE) page(home);
        else moveTaskToBack(true);
    }
    private void page(View p) {
        for (View v : new View[]{home, work, result}) v.setVisibility(v == p ? View.VISIBLE : View.GONE);
        if (p == home) refreshHome();
        if (p == work) getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        else getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
    }
    private void refreshHome() {
        boolean ok = Environment.isExternalStorageManager();
        intro.setText(ok ? "يتعرّف على صورك داخل الجوال وبدون إنترنت، ثم يعرض لك النتيجة لتراجعها قبل نقل أي صورة."
            : "فعّل الوصول لجميع الملفات ثم ارجع للتطبيق.");
        allow.setVisibility(ok ? View.GONE : View.VISIBLE);
        camera.setVisibility(ok ? View.VISIBLE : View.GONE);
        everything.setVisibility(ok ? View.VISIBLE : View.GONE);
        undo.setVisibility(ok && mover.canUndo() ? View.VISIBLE : View.GONE);
    }
    private void askAccess() {
        try { startActivity(new Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:" + getPackageName()))); }
        catch (ActivityNotFoundException e) { startActivity(new Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION)); }
    }

    // ---------- recognition ----------
    private List<Photo> query(boolean cameraOnly) {
        List<Photo> r = new ArrayList<>();
        String[] cols = {"_id", "_data", "_size", "date_modified"};
        try (Cursor c = getContentResolver().query(MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY), cols, null, null, "date_added DESC")) {
            while (c != null && c.moveToNext()) {
                Photo p = new Photo();
                p.id = c.getLong(0);
                p.path = c.getString(1);
                p.size = c.getLong(2);
                p.modified = c.getLong(3);
                if (p.path == null || mover.sorted(p.path) || (cameraOnly && !p.path.contains("/DCIM/Camera/"))) continue;
                r.add(p);
            }
        }
        return r;
    }
    private File memory() { return new File(getFilesDir(), "seen.txt"); }
    private Map<String, Integer> remembered() {
        Map<String, Integer> m = new HashMap<>();
        try {
            for (String l : Files.readAllLines(memory().toPath())) {
                int i = l.lastIndexOf(' ');
                if (i > 0) m.put(l.substring(0, i), Integer.parseInt(l.substring(i + 1)));
            }
        } catch (IOException | RuntimeException ignored) { }
        return m;
    }
    private void remember(Collection<Photo> ps) {
        StringBuilder b = new StringBuilder();
        for (Photo p : ps) b.append(p.key()).append(' ').append(p.cat).append('\n');
        synchronized (this) {
            try (FileOutputStream o = new FileOutputStream(memory(), true)) { o.write(b.toString().getBytes(StandardCharsets.UTF_8)); }
            catch (IOException ignored) { }
        }
    }
    private void begin(String s) {
        busy = true;
        stop = false;
        status.setText(s);
        bar.setIndeterminate(true);
        page(work);
    }
    private void scan(boolean cameraOnly) {
        begin("جاري البحث عن الصور");
        bg.execute(() -> {
            final List<Photo> all = query(cameraOnly), todo = new ArrayList<>();
            Map<String, Integer> old = remembered();
            for (Photo p : all) { Integer c = old.get(p.key()); if (c != null) p.cat = c; else todo.add(p); }
            final AtomicInteger next = new AtomicInteger(), done = new AtomicInteger();
            final long t0 = SystemClock.elapsedRealtime();
            String err = null;
            if (!todo.isEmpty()) try (Classifier ai = new Classifier()) {
                ExecutorService ex = Executors.newFixedThreadPool(WORKERS);
                for (int w = 0; w < WORKERS; w++) ex.execute(() -> {
                    int i;
                    while (!stop && (i = next.getAndIncrement()) < todo.size()) {
                        Photo p = todo.get(i);
                        try { p.cat = ai.classify(getContentResolver(), p); remember(Collections.singleton(p)); }
                        catch (Exception | OutOfMemoryError e) { p.cat = Photo.OTHER; if (Classifier.log) Log.w("PhotoSort", "FAILED " + p.path, e); }
                        done.incrementAndGet();
                    }
                });
                ex.shutdown();
                while (!ex.awaitTermination(400, TimeUnit.MILLISECONDS)) {
                    int d = done.get();
                    long left = d == 0 ? 0 : (SystemClock.elapsedRealtime() - t0) * (todo.size() - d) / d / 1000;
                    ui.post(() -> {
                        progress(d, todo.size());
                        status.setText("تعرّفت على " + d + " من " + todo.size() + " صورة\n" + (d < 5 ? "" : "المتبقي تقريبًا " + (left >= 60 ? left / 60 + " د " : "") + left % 60 + " ث") + "\nأبقِ التطبيق مفتوحًا");
                    });
                }
            } catch (Exception e) { err = String.valueOf(e.getMessage()); }
            final String fe = err;
            ui.post(() -> {
                busy = false;
                photos = new ArrayList<>();
                for (Photo p : all) if (p.cat >= 0) photos.add(p);
                picked.clear();
                cat = 0;
                if (Classifier.log) Log.i("PhotoSort", "DONE " + photos.size() + " in " + (SystemClock.elapsedRealtime() - t0) + "ms");
                if (fe != null) toast("تعذّر إكمال التعرّف: " + fe);
                if (photos.isEmpty()) { toast(all.isEmpty() ? "لا توجد صور جديدة للفرز" : "توقف قبل التعرّف على أي صورة"); page(home); }
                else { show(); page(result); }
            });
        });
    }
    private void progress(int d, int total) { bar.setIndeterminate(false); bar.setMax(total); bar.setProgress(d); }

    // ---------- review ----------
    private void show() {
        int[] n = new int[4];
        shown = new ArrayList<>();
        for (Photo p : photos) { n[p.cat]++; if (p.cat == cat) shown.add(p); }
        for (int i = 0; i < 4; i++) { tabs[i].setText(Photo.NAMES[i] + "\n" + n[i]); paint(tabs[i], i == cat); }
        none.setText(shown.isEmpty() ? "لا توجد صور في هذا القسم"
            : cat == Photo.OTHER ? "هذه الصور تبقى في مكانها. اضغط صورة لنقلها لقسم آخر"
            : "اضغط على أي صورة في غير مكانها لتغيير قسمها");
        int go = n[0] + n[1] + n[2];
        main.setText(picked.isEmpty() ? "تنفيذ الفرز (" + go + ")" : "تغيير قسم " + picked.size());
        main.setEnabled(!picked.isEmpty() || go > 0);
        main.setAlpha(main.isEnabled() ? 1f : 0.5f);
        adapter.notifyDataSetChanged();
    }
    private void recategorize() {
        new AlertDialog.Builder(this).setTitle("انقل المحدد إلى").setItems(Photo.NAMES, (d, w) -> {
            for (Photo p : picked) p.cat = w;
            remember(picked);
            picked.clear();
            show();
        }).show();
    }
    private void preview(Photo p) {
        ImageView v = new ImageView(this);
        v.setAdjustViewBounds(true);
        AlertDialog d = new AlertDialog.Builder(this).setView(v).setTitle(new File(p.path).getName()).setPositiveButton("إغلاق", null).show();
        thumbs.execute(() -> {
            try { Bitmap b = getContentResolver().loadThumbnail(p.uri(), new Size(1280, 1280), null); ui.post(() -> { if (d.isShowing()) v.setImageBitmap(b); }); }
            catch (IOException ignored) { }
        });
    }
    private final BaseAdapter adapter = new BaseAdapter() {
        public int getCount() { return shown.size(); }
        public Object getItem(int i) { return shown.get(i); }
        public long getItemId(int i) { return shown.get(i).id; }
        public View getView(int i, View v, ViewGroup g) {
            FrameLayout f = (FrameLayout) v;
            if (f == null) {
                f = new FrameLayout(MainActivity.this) {
                    @Override protected void onMeasure(int w, int h) { super.onMeasure(w, View.MeasureSpec.makeMeasureSpec(View.MeasureSpec.getSize(w), View.MeasureSpec.EXACTLY)); }
                };
                ImageView im = new ImageView(MainActivity.this);
                im.setScaleType(ImageView.ScaleType.CENTER_CROP);
                f.addView(im, new FrameLayout.LayoutParams(-1, -1));
                TextView k = text(28, Color.WHITE);
                k.setText("✓");
                k.setGravity(Gravity.CENTER);
                k.setBackgroundColor(Color.argb(170, 31, 78, 140));
                f.addView(k, new FrameLayout.LayoutParams(-1, -1));
            }
            final Photo p = shown.get(i);
            final ImageView im = (ImageView) f.getChildAt(0);
            f.getChildAt(1).setVisibility(picked.contains(p) ? View.VISIBLE : View.GONE);
            f.setContentDescription(new File(p.path).getName());
            im.setTag(p.id);
            Bitmap b = cache.get(p.id);
            if (b != null) im.setImageBitmap(b);
            else {
                im.setImageDrawable(null);
                im.setBackgroundColor(PALE);
                thumbs.execute(() -> {
                    if (!Long.valueOf(p.id).equals(im.getTag())) return;
                    try {
                        Bitmap x = getContentResolver().loadThumbnail(p.uri(), new Size(320, 320), null);
                        cache.put(p.id, x);
                        ui.post(() -> { if (Long.valueOf(p.id).equals(im.getTag())) im.setImageBitmap(x); });
                    } catch (IOException ignored) { }
                });
            }
            return f;
        }
    };

    // ---------- albums ----------
    private void confirmRun() {
        int own = 0;
        for (Photo p : photos) if (p.cat < Photo.OTHER && Mover.appOwned(p.path)) own++;
        String m = "تروح كل صورة لألبومها داخل مجلد Pictures، وتقدر تتراجع بعدها.\n\n"
            + "نقل: ما ياخذ مساحة إضافية، والصورة تطلع من مكانها الحالي.\nنسخ: الأصل يبقى مكانه وتاخذ الصور مساحة مضاعفة."
            + (own > 0 ? "\n\n" + own + " صورة من واتساب أو تطبيقات أخرى تُنسخ دائمًا حتى ما تختفي من المحادثات." : "");
        new AlertDialog.Builder(this).setTitle("تنفيذ الفرز").setMessage(m)
            .setPositiveButton("نقل", (d, w) -> apply(false)).setNegativeButton("نسخ", (d, w) -> apply(true))
            .setNeutralButton("إلغاء", null).show();
    }
    private void confirmUndo() {
        new AlertDialog.Builder(this).setTitle("التراجع عن آخر فرز؟").setMessage("ترجع الصور المنقولة لمكانها، وتُحذف النسخ التي أنشأها التطبيق.")
            .setPositiveButton("تراجع", (d, w) -> files(null, false)).setNegativeButton("إلغاء", null).show();
    }
    private void apply(boolean copy) { files(photos, copy); }
    private void files(List<Photo> list, boolean copy) {
        begin(list == null ? "جاري التراجع" : "جاري الفرز");
        bg.execute(() -> {
            Mover.Result r = null;
            try {
                Mover.Progress pr = n -> { if (n % 10 == 0) ui.post(() -> status.setText((list == null ? "جاري التراجع: " : "جاري الفرز: ") + n)); };
                r = list == null ? mover.undo(pr) : mover.run(list, copy, pr);
                for (int i = 0; i < r.changed.size(); i += 200)
                    MediaScannerConnection.scanFile(this, r.changed.subList(i, Math.min(r.changed.size(), i + 200)).toArray(new String[0]), null, null);
            } catch (IOException | RuntimeException e) { if (Classifier.log) Log.w("PhotoSort", e); }
            final Mover.Result f = r;
            ui.post(() -> {
                busy = false;
                photos.clear();
                page(home);
                String m = f == null ? "حدث خطأ ولم تكتمل العملية."
                    : list == null ? "رجعت " + f.moved + " صورة."
                    : (f.moved > 0 ? "نُقلت " + f.moved + " صورة. " : "") + (f.copied > 0 ? "نُسخت " + f.copied + " صورة. " : "")
                        + (f.skipped > 0 ? "موجودة من قبل: " + f.skipped + ". " : "") + "\nتلقاها في تطبيق الاستديو كألبومات.";
                if (f != null && f.failed > 0) m += "\nتعذّر: " + f.failed;
                new AlertDialog.Builder(this).setTitle("انتهى").setMessage(m).setPositiveButton("تم", null).show();
            });
        });
    }

    // ---------- helpers ----------
    private int dp(int v) { return Math.round(v * getResources().getDisplayMetrics().density); }
    private void toast(String s) { Toast.makeText(this, s, Toast.LENGTH_LONG).show(); }
    private LinearLayout col() { LinearLayout l = new LinearLayout(this); l.setOrientation(LinearLayout.VERTICAL); return l; }
    private TextView text(int sp, int c) { TextView t = new TextView(this); t.setTextSize(sp); t.setTextColor(c); return t; }
    private Button add(LinearLayout to, String s, boolean on, View.OnClickListener l) {
        Button b = button(s, on);
        b.setOnClickListener(l);
        to.addView(b, margin());
        return b;
    }
    private Button button(String s, boolean on) {
        Button b = new Button(this);
        b.setText(s);
        b.setAllCaps(false);
        b.setTextSize(16);
        b.setMinHeight(dp(52));
        paint(b, on);
        return b;
    }
    private void paint(Button b, boolean on) {
        GradientDrawable g = new GradientDrawable();
        g.setCornerRadius(dp(12));
        g.setColor(on ? BLUE : PALE);
        b.setBackground(g);
        b.setTextColor(on ? Color.WHITE : BLUE);
    }
    private LinearLayout.LayoutParams margin() {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1, -2);
        p.setMargins(dp(20), dp(6), dp(20), dp(10));
        return p;
    }
}
