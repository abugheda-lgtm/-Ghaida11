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
import android.util.Base64;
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
    private static final int WORKERS = Math.max(3, Math.min(5, Runtime.getRuntime().availableProcessors() - 2));

    private final Handler ui = new Handler(Looper.getMainLooper());
    private final ExecutorService bg = Executors.newSingleThreadExecutor(), thumbs = Executors.newFixedThreadPool(4);
    private final LruCache<Long, Bitmap> cache = new LruCache<Long, Bitmap>(48 << 20) {
        @Override protected int sizeOf(Long k, Bitmap b) { return b.getByteCount(); }
    };
    private Mover mover;
    private volatile boolean stop;
    private boolean busy;
    private int mode;
    private String group;
    private final Map<String, List<Photo>> groups = new LinkedHashMap<>();
    private final Set<Photo> excluded = new HashSet<>();
    private static final int CAMERA = 0, ALL = 1, ALBUMS = 2;
    private int source;
    private Set<String> dirs = new HashSet<>();
    private static final String[] MODES = {"النوع", "الوجوه", "المدينة", "الدولة", "التاريخ", "المكررة", "المتشابهة", "غير الواضحة", "منخفضة الدقة"},
        REST = {"أخرى", "بدون شخص", "بدون موقع", "بدون موقع", "بدون تاريخ", "", "", "صور سليمة", "دقة جيدة"};
    private static final String SAME = "صور مكررة", NEAR = "صور متشابهة", BLURRY = "مهزوزة أو غير واضحة", DARK = "مظلمة", LOW = "صور منخفضة الدقة";
    private List<Photo> photos = new ArrayList<>();
    private List<Photo> shown = new ArrayList<>();
    private final Set<Photo> picked = new HashSet<>();

    private LinearLayout home, work, result;
    private Button allow, albums, every, camera, everything, undo, main;
    private final Button[] tabs = new Button[MODES.length];
    private TextView intro, status, none;
    private LinearLayout chips, person;
    private HorizontalScrollView scroller;
    private ImageView avatar;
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
        albums = add(home, "فرز ألبومات أختارها", true, v -> pickAlbums());
        camera = add(home, "فرز صور الكاميرا", false, v -> ask(CAMERA));
        everything = add(home, "فرز كل صور الجوال", false, v -> ask(ALL));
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
        for (int i = 0; i < tabs.length; i++) {
            final int c = i;
            tabs[i] = button("", false);
            tabs[i].setTextSize(14);
            tabs[i].setPadding(dp(16), dp(4), dp(16), dp(4));
            tabs[i].setMinWidth(0);
            tabs[i].setMinimumWidth(0);
            tabs[i].setText(MODES[i]);
            tabs[i].setOnClickListener(v -> { mode = c; group = null; picked.clear(); excluded.clear(); regroup(); });
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-2, dp(48));
            p.setMargins(dp(3), dp(3), dp(3), dp(3));
            row.addView(tabs[i], p);
        }
        HorizontalScrollView bar2 = new HorizontalScrollView(this);
        bar2.setHorizontalScrollBarEnabled(false);
        bar2.addView(row);
        result.addView(bar2);
        bar2.addOnLayoutChangeListener((v, l, t1, r, b1, l2, t2, r2, b2) -> { if (r - l != r2 - l2) bar2.post(() -> bar2.scrollTo(row.getWidth(), 0)); });
        chips = new LinearLayout(this);
        chips.setPadding(dp(8), 0, dp(8), 0);
        scroller = new HorizontalScrollView(this);
        scroller.setHorizontalScrollBarEnabled(false);
        scroller.addView(chips);
        result.addView(scroller);
        person = new LinearLayout(this);
        person.setGravity(Gravity.CENTER_VERTICAL);
        person.setPadding(dp(16), dp(4), dp(8), 0);
        avatar = new ImageView(this);
        avatar.setScaleType(ImageView.ScaleType.CENTER_CROP);
        person.addView(avatar, new LinearLayout.LayoutParams(dp(64), dp(64)));
        Button name = button("تسمية هذا الشخص", false);
        name.setOnClickListener(v -> rename());
        LinearLayout.LayoutParams np = margin();
        person.addView(name, np);
        result.addView(person);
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
        LinearLayout two = new LinearLayout(this);
        two.setPadding(dp(12), dp(6), dp(12), dp(10));
        main = button("", true);
        main.setOnClickListener(v -> { if (picked.isEmpty()) confirmRun(group, null); else recategorize(); });
        every = button("", false);
        every.setOnClickListener(v -> { if (picked.isEmpty()) confirmRun(null, null); else confirmRun(group, new HashSet<>(picked)); });
        for (Button x : new Button[]{main, every}) {
            x.setTextSize(15);
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, -2, 1);
            p.setMargins(dp(4), 0, dp(4), 0);
            two.addView(x, p);
        }
        result.addView(two);
        root.addView(result);
        setContentView(root);
        page(home);
    }
    @Override protected void onResume() { super.onResume(); refreshHome(); }
    @Override protected void onDestroy() { super.onDestroy(); KeepAlive.stop(this); stop = true; bg.shutdown(); thumbs.shutdownNow(); }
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
        intro.setText(ok ? "يتعرّف على صورك داخل الجوال وبدون إنترنت، ثم يعرضها لك حسب النوع (جماعية، ثنائية، شخصية، وثائق، مناظر) والوجوه والمدينة والدولة والتاريخ، ويكشف المكررة والمتشابهة وغير الواضحة. لا تُنقل أي صورة قبل موافقتك.\n\nأسماء الأماكن من GeoNames"
            : "فعّل الوصول لجميع الملفات ثم ارجع للتطبيق.");
        allow.setVisibility(ok ? View.GONE : View.VISIBLE);
        albums.setVisibility(ok ? View.VISIBLE : View.GONE);
        camera.setVisibility(ok ? View.VISIBLE : View.GONE);
        everything.setVisibility(ok ? View.VISIBLE : View.GONE);
        undo.setVisibility(ok && mover.canUndo() ? View.VISIBLE : View.GONE);
    }
    private void askAccess() {
        try { startActivity(new Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:" + getPackageName()))); }
        catch (ActivityNotFoundException e) { startActivity(new Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION)); }
    }

    // ---------- recognition ----------
    /** Lets the person open only some albums instead of waiting for the whole phone. */
    private void pickAlbums() {
        bg.execute(() -> {
            source = ALL;
            Map<String, Integer> n = new HashMap<>();
            for (Photo p : query()) n.merge(new File(p.path).getParent(), 1, Integer::sum);
            List<String> l = new ArrayList<>(n.keySet());
            Collections.sort(l, (a, b) -> n.get(b) - n.get(a));
            String[] names = new String[l.size()];
            boolean[] on = new boolean[names.length];
            for (int i = 0; i < names.length; i++) { names[i] = new File(l.get(i)).getName() + "  (" + n.get(l.get(i)) + ")"; on[i] = dirs.contains(l.get(i)); }
            ui.post(() -> {
                if (names.length == 0) { toast("لا توجد صور"); return; }
                new AlertDialog.Builder(this).setTitle("اختر الألبومات").setMultiChoiceItems(names, on, (d, i, c) -> on[i] = c)
                    .setNegativeButton("إلغاء", null).setPositiveButton("ابدأ", (d, w) -> {
                        dirs = new HashSet<>();
                        for (int i = 0; i < on.length; i++) if (on[i]) dirs.add(l.get(i));
                        if (dirs.isEmpty()) toast("اختر ألبومًا واحدًا على الأقل"); else ask(ALBUMS);
                    }).show();
            });
        });
    }
    private void ask(int from) {
        source = from;
        // without this Android hides where a photo was taken
        if (checkSelfPermission("android.permission.ACCESS_MEDIA_LOCATION") == android.content.pm.PackageManager.PERMISSION_GRANTED) scan();
        else requestPermissions(new String[]{"android.permission.ACCESS_MEDIA_LOCATION",
            Build.VERSION.SDK_INT >= 33 ? "android.permission.READ_MEDIA_IMAGES" : "android.permission.READ_EXTERNAL_STORAGE", "android.permission.POST_NOTIFICATIONS"}, 5);
    }
    @Override public void onRequestPermissionsResult(int rq, String[] p, int[] r) { if (rq == 5 && !busy) scan(); }
    private List<Photo> query() {
        List<Photo> r = new ArrayList<>();
        Set<String> copies = mover.copies(), folders = mover.folders();
        String[] cols = {"_id", "_data", "_size", "date_modified", "datetaken", "width", "height"};
        try (Cursor c = getContentResolver().query(MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY), cols, null, null, "date_added DESC")) {
            while (c != null && c.moveToNext()) {
                Photo p = new Photo();
                p.id = c.getLong(0);
                p.path = c.getString(1);
                p.size = c.getLong(2);
                p.modified = c.getLong(3);
                p.taken = c.getLong(4) > 0 ? c.getLong(4) : p.modified * 1000;
                p.width = c.getInt(5);
                p.height = c.getInt(6);
                if (p.path == null || copies.contains(p.path)) continue;
                if (source == ALBUMS && !dirs.contains(new File(p.path).getParent())) continue;
                if (source == CAMERA && !p.path.contains("/DCIM/Camera/") && !folders.contains(new File(p.path).getParent())
                    && !(p.path.contains("/Pictures/") && Arrays.asList(Photo.NAMES).contains(new File(p.path).getParentFile().getName()))) continue;
                r.add(p);
            }
        }
        return r;
    }
    private File memory() { return new File(getFilesDir(), "seen3.txt"); }
    private Map<String, String[]> remembered() {
        Map<String, String[]> m = new HashMap<>();
        try (BufferedReader r = Files.newBufferedReader(memory().toPath())) {
            for (String l; (l = r.readLine()) != null; ) { String[] s = l.split("\t"); if (s.length >= 4) m.put(s[0], s); }
        } catch (IOException ignored) { }
        return m;
    }
    private void remember(Collection<Photo> ps) {
        StringBuilder b = new StringBuilder();
        for (Photo p : ps) b.append(p.save());
        synchronized (this) {
            try (FileOutputStream o = new FileOutputStream(memory(), true)) { o.write(b.toString().getBytes(StandardCharsets.UTF_8)); }
            catch (IOException ignored) { }
        }
    }
    private File namesFile() { return new File(getFilesDir(), "names.txt"); }
    /** Named people with the average of their faces, so they are recognised in later scans. */
    private List<People.Group> knownPeople() {
        List<People.Group> r = new ArrayList<>();
        try {
            for (String l : Files.readAllLines(namesFile().toPath(), StandardCharsets.UTF_8)) {
                String[] s = l.split("\t");
                float[] v = People.unit(Base64.decode(s[1], 0));
                People.Group g = new People.Group(v.length);
                g.name = s[0];
                g.add(v);
                r.add(g);
            }
        } catch (IOException | RuntimeException ignored) { }
        return r;
    }
    private void groupPeople(List<Photo> all) {
        List<Photo.Face> fs = new ArrayList<>();
        for (Photo p : all) for (Photo.Face f : p.faces) { f.group = f.force == null || f.force.equals("-") ? null : f.force; if (f.force == null) fs.add(f); }
        float[][] v = new float[fs.size()][];
        for (int i = 0; i < v.length; i++) v[i] = People.unit(fs.get(i).vec);
        List<People.Group> g = new ArrayList<>();
        int[] at = People.cluster(v, knownPeople(), g);
        int[] n = new int[g.size()];
        for (int a : at) n[a]++;
        Integer[] order = new Integer[n.length];
        for (int i = 0; i < n.length; i++) order[i] = i;
        Arrays.sort(order, (x, y) -> n[y] - n[x]);
        String[] names = new String[n.length];
        int k = 0;
        for (int i : order) names[i] = g.get(i).name != null ? g.get(i).name : n[i] >= 3 ? UNNAMED + ++k : null;
        for (int i = 0; i < at.length; i++) fs.get(i).group = names[at[i]];
    }
    private static final String UNNAMED = "شخص ";
    private static boolean unnamed(String g) { return g.matches(UNNAMED + "\\d+"); }
    private void begin(String s) {
        busy = true;
        stop = false;
        status.setText(s);
        bar.setIndeterminate(true);
        page(work);
    }
    private void scan() {
        begin("جاري البحث عن الصور");
        KeepAlive.start(this);
        bg.execute(() -> {
            final List<Photo> all = query(), todo = new ArrayList<>();
            Map<String, String[]> old = remembered();
            for (Photo p : all) {
                String[] c = old.get(p.key());
                try { if (c != null) p.load(c); } catch (RuntimeException e) { p.cat = -1; }
                if (p.cat < 0) todo.add(p);
            }
            final AtomicInteger next = new AtomicInteger(), done = new AtomicInteger();
            final long t0 = SystemClock.elapsedRealtime();
            String err = null;
            if (!todo.isEmpty()) try (Classifier ai = new Classifier(this)) {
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
                        status.setText("تعرّفت على " + d + " من " + todo.size() + " صورة\n" + (d < 5 ? "" : "المتبقي تقريبًا " + (left >= 60 ? left / 60 + " د " : "") + left % 60 + " ث") + "\nتقدر تستخدم الجوال، والفرز يكمل في الخلفية");
                        KeepAlive.show(this, d, todo.size());
                    });
                }
            } catch (Exception e) { err = String.valueOf(e.getMessage()); }
            final String fe = err;
            ui.post(() -> { bar.setIndeterminate(true); status.setText("جاري تجميع الأشخاص والأماكن"); });
            groupPeople(all);
            try (InputStream in = getAssets().open("places.tsv")) {
                Places pl = new Places(in);
                for (Photo p : all) pl.name(p);
            } catch (IOException ignored) { }
            Twins.find(all);
            if (Classifier.log) for (Photo p : all) { StringBuilder g = new StringBuilder(); for (Photo.Face f : p.faces) g.append(f.group).append(','); Log.i("PhotoSort", "GROUP " + p.path + " same=" + p.same + p.keepSame + " near=" + p.near + p.keepNear + " country=" + p.country + " place=" + p.place + " who=" + g); }
            ui.post(() -> {
                busy = false;
                KeepAlive.stop(this);
                photos = new ArrayList<>();
                for (Photo p : all) if (p.cat >= 0) photos.add(p);
                picked.clear();
                excluded.clear();
                mode = 0;
                group = null;
                if (Classifier.log) Log.i("PhotoSort", "DONE " + photos.size() + " in " + (SystemClock.elapsedRealtime() - t0) + "ms");
                if (fe != null) toast("تعذّر إكمال التعرّف: " + fe);
                if (photos.isEmpty()) { toast(all.isEmpty() ? "لا توجد صور جديدة للفرز" : "توقف قبل التعرّف على أي صورة"); page(home); }
                else { regroup(); page(result); }
            });
        });
    }
    private void progress(int d, int total) { bar.setIndeterminate(false); bar.setMax(total); bar.setProgress(d); }

    // ---------- review ----------
    /** Every group this photo belongs to in the current view, main one first. */
    private List<String> groupsOf(Photo p) {
        List<String> r = new ArrayList<>();
        if (!excluded.contains(p)) {
            if (mode == 0 && p.cat < Photo.OTHER) r.add(Photo.NAMES[p.cat]);
            if (mode == 1) {
                List<Photo.Face> f = new ArrayList<>(p.faces);
                Collections.sort(f, (x, y) -> Float.compare(y.w, x.w));
                for (Photo.Face x : f) if (x.group != null && !r.contains(x.group)) r.add(x.group);
            }
            if (mode == 2 && p.place != null) r.add(p.place);
            if (mode == 3 && p.country != null) r.add(p.country);
            if (mode == 5 && p.same >= 0) r.add(SAME);
            if (mode == 6 && p.near >= 0) r.add(NEAR);
            if (mode == 7 && p.look != null && !Mover.appOwned(p.path)) { if (p.look.dark()) r.add(DARK); else if (p.look.blurry()) r.add(BLURRY); }
            if (mode == 8 && p.low() && !Mover.appOwned(p.path)) r.add(LOW);
            if (mode == 4) r.add(new java.text.SimpleDateFormat("yyyy-MM", Locale.US).format(new Date(p.taken)));
        }
        return r;
    }
    private void regroup() {
        groups.clear();
        Map<String, List<Photo>> m = new HashMap<>();
        List<Photo> rest = new ArrayList<>();
        for (Photo p : photos) {
            List<String> g = groupsOf(p);
            if (g.isEmpty()) rest.add(p);
            for (String x : g) m.computeIfAbsent(x, k -> new ArrayList<>()).add(p);
        }
        List<String> names = new ArrayList<>(m.keySet());
        if (mode == 0) names = new ArrayList<>(Arrays.asList(Photo.NAMES).subList(0, Photo.OTHER));
        else if (mode == 4) Collections.sort(names, Collections.reverseOrder());
        else Collections.sort(names, (a, b) -> {
            boolean x = unnamed(a), y = unnamed(b);
            return x != y ? (x ? 1 : -1) : m.get(b).size() - m.get(a).size();
        });
        for (String n : names) groups.put(n, m.getOrDefault(n, new ArrayList<>()));
        if (pairs()) {
            groups.clear();
            List<Photo> l = m.getOrDefault(mode == 5 ? SAME : NEAR, new ArrayList<>());
            Collections.sort(l, (a, b) -> set(a) != set(b) ? set(a) - set(b) : Boolean.compare(keep(b), keep(a)));
            groups.put(mode == 5 ? SAME : NEAR, l);
        } else if (!rest.isEmpty() || groups.isEmpty() || mode == 0) groups.put(REST[mode], rest);
        if (!groups.containsKey(group) || groups.get(group).isEmpty()) { // open on something to look at
            group = groups.keySet().iterator().next();
            for (Map.Entry<String, List<Photo>> e : groups.entrySet()) if (!e.getValue().isEmpty()) { group = e.getKey(); break; }
        }
        final View tab = tabs[mode];
        tab.postDelayed(() -> tab.requestRectangleOnScreen(new Rect(0, 0, tab.getWidth(), tab.getHeight())), 120);
        chips.removeAllViews();
        for (Map.Entry<String, List<Photo>> e : groups.entrySet()) {
            Button b = button(e.getKey() + "  " + e.getValue().size(), false);
            b.setTextSize(14);
            b.setTag(e.getKey());
            b.setPadding(dp(14), 0, dp(14), 0);
            b.setMinWidth(0);
            b.setMinimumWidth(0);
            b.setOnClickListener(v -> { group = e.getKey(); picked.clear(); show(); grid.setSelection(0); });
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-2, dp(48));
            p.setMargins(dp(3), dp(3), dp(3), dp(3));
            chips.addView(b, p);
        }
        scroller.postDelayed(() -> { // right-to-left: the first group is at the far right
            View v = chips.findViewWithTag(group);
            if (v != null) scroller.scrollTo(Math.max(0, v.getRight() + dp(12) - scroller.getWidth()), 0);
        }, 80);
        show();
        grid.setSelection(0);
    }
    private boolean pairs() { return mode == 5 || mode == 6; }
    private int set(Photo p) { return mode == 5 ? p.same : p.near; }
    private boolean keep(Photo p) { return mode == 5 ? p.keepSame : p.keepNear; }
    private boolean rest() { return REST[mode].equals(group); }
    private void show() {
        shown = groups.get(group);
        for (int i = 0; i < tabs.length; i++) paint(tabs[i], i == mode);
        for (int i = 0; i < chips.getChildCount(); i++) paint((Button) chips.getChildAt(i), group.equals(chips.getChildAt(i).getTag()));
        person.setVisibility(mode == 1 && !rest() ? View.VISIBLE : View.GONE);
        if (mode == 1 && !rest()) showFace();
        none.setText(shown.isEmpty() ? (mode == 5 ? "لا توجد صور مكررة" : mode == 6 ? "لا توجد صور متشابهة" : "لا توجد صور في هذا القسم")
            : pairs() ? "تبقى أفضل صورة من كل مجموعة، والزائدة تنتقل لألبوم «" + group + "» لتراجعها وتحذفها بنفسك"
            : rest() ? "هذه الصور تبقى في مكانها"
            : mode == 1 ? "يُنشأ ألبوم لمن سمّيته فقط. إذا تكرر الشخص، أعطه نفس الاسم"
            : "اضغط على أي صورة في غير مكانها لتعديلها");
        int here = jobs(false, group, null).size(), go = jobs(false, null, null).size();
        int chosen = picked.isEmpty() ? 0 : jobs(false, group, picked).size();
        main.setVisibility(picked.isEmpty() && here == 0 ? View.GONE : View.VISIBLE);
        main.setText(!picked.isEmpty() ? (pairs() ? "تبديل: تبقى / زائدة (" : "تعديل المحدد (") + picked.size() + ")" : "نقل هذا القسم (" + here + ")");
        // with one section, "all" would only repeat the first button
        every.setVisibility(picked.isEmpty() ? (go > here || go == 0 ? View.VISIBLE : View.GONE) : chosen > 0 ? View.VISIBLE : View.GONE);
        every.setText(!picked.isEmpty() ? "نقل المحدد فقط (" + chosen + ")" : go > 0 ? "نقل كل الأقسام (" + go + ")" : mode == 1 ? "سمِّ شخصًا أولًا" : "لا يوجد ما يُنقل");
        every.setEnabled(!picked.isEmpty() || go > 0);
        every.setAlpha(every.isEnabled() ? 1f : 0.6f);
        adapter.notifyDataSetChanged();
    }
    private void showFace() {
        Photo best = null;
        Photo.Face face = null;
        for (Photo p : shown) for (Photo.Face f : p.faces) if (group.equals(f.group) && (face == null || f.w > face.w)) { face = f; best = p; }
        avatar.setImageDrawable(null);
        if (best == null) return;
        final Photo p = best;
        final Photo.Face f = face;
        final String g = group;
        thumbs.execute(() -> {
            try {
                Bitmap b = getContentResolver().loadThumbnail(p.uri(), new Size(1024, 1024), null);
                int s = Math.max(8, Math.min(Math.min(b.getWidth(), b.getHeight()), Math.round(f.w * b.getWidth() * 1.5f)));
                int x = Math.max(0, Math.min(b.getWidth() - s, Math.round(f.x * b.getWidth() - s / 2f))), y = Math.max(0, Math.min(b.getHeight() - s, Math.round(f.y * b.getHeight() - s / 2f)));
                Bitmap c = Bitmap.createBitmap(b, x, y, s, s);
                ui.post(() -> { if (g.equals(group)) avatar.setImageBitmap(c); });
            } catch (IOException | RuntimeException ignored) { }
        });
    }
    private void rename() {
        final String old = group;
        final EditText e = new EditText(this);
        e.setSingleLine(true);
        e.setHint("الاسم");
        if (!unnamed(old)) e.setText(old);
        new AlertDialog.Builder(this).setTitle("من هذا الشخص؟").setView(e).setNegativeButton("إلغاء", null).setPositiveButton("حفظ", (d, w) -> {
            String n = Mover.safe(e.getText().toString().replace('|', ' ').replace('\t', ' '));
            if (n.isEmpty() || n.equals("-") || unnamed(n) || Arrays.asList(REST).contains(n)) { toast("اكتب اسمًا آخر"); return; }
            Set<Photo> ch = new HashSet<>();
            for (Photo p : photos) for (Photo.Face f : p.faces) if (old.equals(f.group)) { f.group = n; if (old.equals(f.force)) { f.force = n; ch.add(p); } }
            remember(ch);
            saveNames();
            group = n;
            regroup();
        }).show();
    }
    private void saveNames() {
        Map<String, People.Group> m = new LinkedHashMap<>();
        for (Photo p : photos) for (Photo.Face f : p.faces) if (f.group != null && !unnamed(f.group))
            m.computeIfAbsent(f.group, k -> new People.Group(f.vec.length)).add(People.unit(f.vec));
        for (People.Group g : knownPeople()) if (!m.containsKey(g.name)) m.put(g.name, g);
        StringBuilder b = new StringBuilder();
        for (Map.Entry<String, People.Group> x : m.entrySet()) {
            float[] u = x.getValue().unit();
            byte[] v = new byte[u.length];
            for (int i = 0; i < u.length; i++) v[i] = (byte) Math.max(-127, Math.min(127, Math.round(u[i] * 254)));
            b.append(x.getKey()).append('\t').append(Base64.encodeToString(v, Base64.NO_WRAP)).append('\n');
        }
        try { Files.write(namesFile().toPath(), b.toString().getBytes(StandardCharsets.UTF_8)); } catch (IOException e) { toast("تعذّر حفظ الأسماء"); }
    }
    private void recategorize() {
        if (pairs()) {
            Set<Integer> sets = new HashSet<>();
            for (Photo p : picked) { boolean k = !keep(p); if (mode == 5) p.keepSame = k; else p.keepNear = k; sets.add(set(p)); }
            for (Photo p : shown) if (keep(p)) sets.remove(set(p));
            if (!sets.isEmpty()) { // never let a whole set go
                for (Photo p : picked) if (sets.contains(set(p))) { if (mode == 5) p.keepSame = true; else p.keepNear = true; }
                toast("لازم تبقى صورة واحدة على الأقل من كل مجموعة");
            }
            picked.clear();
            show();
            return;
        }
        if (mode >= 2) {
            if (rest()) excluded.removeAll(picked); else excluded.addAll(picked);
            picked.clear();
            regroup();
            return;
        }
        final List<String> to = new ArrayList<>();
        if (mode == 0) to.addAll(Arrays.asList(Photo.NAMES));
        else {
            for (String g : groups.keySet()) if (!g.equals(group) && !unnamed(g) && !g.equals(REST[1])) to.add(g);
            if (!rest()) to.add("ليس هذا الشخص");
        }
        if (to.isEmpty()) { toast("سمِّ شخصًا أولًا"); return; }
        final String from = group;
        new AlertDialog.Builder(this).setTitle("انقل المحدد إلى").setItems(to.toArray(new String[0]), (d, w) -> {
            for (Photo p : picked) {
                if (mode == 0) { p.cat = w; continue; }
                String n = to.get(w).equals("ليس هذا الشخص") ? "-" : to.get(w);
                Photo.Face t = null;
                for (Photo.Face f : p.faces) if (from.equals(f.group) || (from.equals(REST[1]) && (t == null || f.w > t.w))) t = f;
                if (t == null) { toast("لا يوجد وجه واضح في الصورة"); continue; }
                t.force = n;
                t.group = n.equals("-") ? null : n;
            }
            remember(picked);
            if (mode == 1) saveNames();
            picked.clear();
            regroup();
        }).show();
    }
    /** What a run would do. When moving, a photo of several people goes to the nearest face. */
    private List<Mover.Job> jobs(boolean copy, String only, Set<Photo> some) {
        List<Mover.Job> r = new ArrayList<>();
        Set<String> mine = mover.folders();
        for (Photo p : some != null ? some : photos) {
            boolean c = copy || Mover.appOwned(p.path);
            for (String g : groupsOf(p)) {
                if (only != null && !only.equals(g)) continue;
                if (mode == 1 && unnamed(g)) continue;
                if (pairs() && keep(p)) continue;
                if (g.equals(new File(p.path).getParentFile().getName()) && mine.contains(new File(p.path).getParent())) { if (c) continue; else break; }
                r.add(new Mover.Job(p.path, g, c));
                if (!c) break;
            }
        }
        return r;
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
                TextView t = text(12, Color.WHITE);
                t.setGravity(Gravity.CENTER);
                t.setPadding(0, dp(3), 0, dp(3));
                f.addView(t, new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM));
            }
            final Photo p = shown.get(i);
            final ImageView im = (ImageView) f.getChildAt(0);
            f.getChildAt(1).setVisibility(picked.contains(p) ? View.VISIBLE : View.GONE);
            TextView tag = (TextView) f.getChildAt(2);
            tag.setVisibility(pairs() ? View.VISIBLE : View.GONE);
            if (pairs()) {
                tag.setText(set(p) + (keep(p) ? " · تبقى" : " · زائدة"));
                tag.setBackgroundColor(keep(p) ? Color.argb(225, 22, 110, 70) : Color.argb(225, 160, 60, 20));
            }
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
    private void confirmRun(String only, Set<Photo> some) {
        int own = 0, n = 0;
        for (Mover.Job j : jobs(false, only, some)) { n++; if (j.copy) own++; }
        AlertDialog.Builder d = new AlertDialog.Builder(this).setTitle("نقل " + n + " صورة؟").setNeutralButton("إلغاء", null)
            .setPositiveButton("نقل", (x, w) -> files(jobs(false, only, some)));
        if (mode >= 5) d.setMessage("تنتقل لألبوم مستقل تراجعه وتحذف منه ما تريد بنفسك. التطبيق لا يحذف أي صورة، وتقدر تتراجع.");
        else d.setMessage("نقل: يتغير معرض الجوال نفسه، فتطلع الصورة من ألبومها الحالي وتدخل ألبومها الجديد." + (mode == 1 && only == null ? " الصورة الجماعية تروح لصاحب أقرب وجه." : "")
                + "\n\nنسخ: الأصل يبقى مكانه وتظهر الصورة مرتين في المعرض.\n\nتقدر تتراجع في الحالتين."
                + (own > 0 ? "\n\n" + own + " صورة من واتساب أو تطبيقات أخرى تُنسخ دائمًا حتى ما تختفي من المحادثات." : ""))
            .setNegativeButton("نسخ", (x, w) -> files(jobs(true, only, some)));
        d.show();
    }
    private void confirmUndo() {
        new AlertDialog.Builder(this).setTitle("التراجع عن آخر فرز؟").setMessage("ترجع الصور المنقولة لمكانها، وتُحذف النسخ التي أنشأها التطبيق.")
            .setPositiveButton("تراجع", (d, w) -> files(null)).setNegativeButton("إلغاء", null).show();
    }
    /** Waits until the phone's own gallery knows about every change. */
    private void tellGallery(List<String> paths) {
        if (paths.isEmpty()) return;
        ui.post(() -> status.setText("جاري تحديث معرض الجوال"));
        CountDownLatch left = new CountDownLatch(paths.size());
        for (int i = 0; i < paths.size(); i += 200)
            MediaScannerConnection.scanFile(this, paths.subList(i, Math.min(paths.size(), i + 200)).toArray(new String[0]), null, (p, u) -> left.countDown());
        try { left.await(20 + paths.size() / 20, TimeUnit.SECONDS); } catch (InterruptedException ignored) { }
    }
    private void openGallery() {
        try { startActivity(Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_GALLERY).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); }
        catch (ActivityNotFoundException e) { toast("افتح المعرض من الشاشة الرئيسية"); }
    }
    private void files(List<Mover.Job> list) {
        begin(list == null ? "جاري التراجع" : "جاري الفرز");
        bg.execute(() -> {
            Mover.Result r = null;
            try {
                Mover.Progress pr = n -> { if (n % 10 == 0) ui.post(() -> status.setText((list == null ? "جاري التراجع: " : "جاري الفرز: ") + n)); };
                r = list == null ? mover.undo(pr) : mover.run(list, pr);
                tellGallery(r.changed);
            } catch (IOException | RuntimeException e) { if (Classifier.log) Log.w("PhotoSort", e); }
            final Mover.Result f = r;
            ui.post(() -> {
                busy = false;
                // stay on the results, so the next section can follow straight away
                List<Photo> left = new ArrayList<>();
                if (list != null) for (Photo p : photos) if (f == null || !f.gone.contains(p.path)) left.add(p);
                photos = left;
                picked.clear();
                if (left.isEmpty()) page(home); else { regroup(); page(result); }
                String m = f == null ? "حدث خطأ ولم تكتمل العملية."
                    : list == null ? "رجعت " + f.moved + " صورة."
                    : (f.moved > 0 ? "نُقلت " + f.moved + " صورة. " : "") + (f.copied > 0 ? "نُسخت " + f.copied + " صورة. " : "")
                        + (f.skipped > 0 ? "موجودة من قبل: " + f.skipped + ". " : "") + "\nتلقاها الآن في معرض الجوال كألبومات.";
                if (f != null && f.failed > 0) m += "\nتعذّر: " + f.failed;
                new AlertDialog.Builder(this).setTitle("انتهى").setMessage(m).setPositiveButton("تم", null).setNegativeButton("فتح المعرض", (d, w) -> openGallery()).show();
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
