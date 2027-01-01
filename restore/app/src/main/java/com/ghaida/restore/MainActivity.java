package com.ghaida.restore;

import android.app.*;
import android.content.*;
import android.content.pm.ApplicationInfo;
import android.database.Cursor;
import android.graphics.*;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.*;
import android.provider.OpenableColumns;
import android.view.*;
import android.widget.*;
import java.io.File;
import java.util.*;
import java.util.concurrent.*;

public class MainActivity extends Activity {
    private static final int MAIN = Color.rgb(15, 92, 110), PALE = Color.rgb(226, 241, 244), INK = Color.rgb(20, 36, 41), GREY = Color.rgb(86, 104, 110);
    private static final int PICK = 1;
    private static final String[] MODES = {"سريع (ثواني)", "أقصى ترميم (دقائق)", "خفيف للصور المقبولة"}, FACES = {"بدون", "خفيف", "متوسط", "قوي"};
    private static final float[] POWER = {0, 0.45f, 0.75f, 1};
    static boolean debug;
    private static List<Work.Item> items = new ArrayList<>();
    private static int shown;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private int mode, face;
    private boolean tone;
    private Compare view;
    private TextView info, status;
    private LinearLayout nav, working, after;
    private ProgressBar bar;
    private Button go, modeB, faceB, toneB, prev, next;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        debug = (getApplicationInfo().flags & ApplicationInfo.FLAG_DEBUGGABLE) != 0;
        SharedPreferences s = getPreferences(0);
        mode = s.getInt("mode", 1); face = s.getInt("face", 2); tone = s.getBoolean("tone", true);
        getWindow().setStatusBarColor(Color.WHITE);
        getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR);
        LinearLayout root = col();
        root.setBackgroundColor(Color.WHITE);
        root.setFitsSystemWindows(true);
        root.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
        view = new Compare(this);
        root.addView(view, new LinearLayout.LayoutParams(-1, 0, 1));
        info = text(15, GREY);
        info.setGravity(Gravity.CENTER);
        info.setPadding(dp(20), dp(8), dp(20), dp(2));
        root.addView(info);
        nav = row(root);
        prev = put(nav, button("السابقة", false));
        prev.setOnClickListener(v -> { shown--; show(); });
        next = put(nav, button("التالية", false));
        next.setOnClickListener(v -> { shown++; show(); });
        after = row(root);
        put(after, button("فتح الصورة", false)).setOnClickListener(v -> send(Intent.ACTION_VIEW));
        put(after, button("مشاركة", false)).setOnClickListener(v -> send(Intent.ACTION_SEND));
        modeB = setting(root, "قوة الترميم", v -> choose("قوة الترميم", MODES, mode, i -> mode = i));
        faceB = setting(root, "ترميم الوجوه", v -> choose("ترميم الوجوه", FACES, face, i -> face = i));
        toneB = setting(root, "تصحيح الألوان الباهتة", v -> { tone = !tone; changed(); });
        working = col();
        working.setPadding(dp(20), dp(6), dp(20), 0);
        status = text(15, INK);
        working.addView(status);
        bar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        bar.setMax(1000);
        working.addView(bar, new LinearLayout.LayoutParams(-1, dp(20)));
        root.addView(working);
        LinearLayout f = row(root);
        put(f, button("اختيار صور", false)).setOnClickListener(v -> {
            if (WorkService.busy()) { toast("انتظر حتى ينتهي الترميم"); return; }
            try { startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("image/*").putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true), PICK); }
            catch (ActivityNotFoundException e) { toast("لا يوجد مدير ملفات"); }
        });
        go = put(f, button("", true));
        go.setOnClickListener(v -> start());
        setContentView(root);
        if (Build.VERSION.SDK_INT >= 33) requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS"}, 9);
        if (b == null) incoming(getIntent());
        changed();
        show();
    }
    @Override protected void onNewIntent(Intent i) { super.onNewIntent(i); incoming(i); }
    @Override protected void onResume() { super.onResume(); ui.removeCallbacks(tick); ui.post(tick); }
    @Override protected void onPause() { super.onPause(); ui.removeCallbacks(tick); }
    @Override protected void onDestroy() { super.onDestroy(); io.shutdown(); }

    private void incoming(Intent i) {
        List<Uri> u = new ArrayList<>();
        if (Intent.ACTION_SEND.equals(i.getAction())) { Uri x = i.getParcelableExtra(Intent.EXTRA_STREAM); if (x != null && "content".equals(x.getScheme())) u.add(x); }
        if (Intent.ACTION_SEND_MULTIPLE.equals(i.getAction())) { List<Uri> l = i.getParcelableArrayListExtra(Intent.EXTRA_STREAM); if (l != null) for (Uri x : l) if ("content".equals(x.getScheme())) u.add(x); }
        if (debug && i.getBooleanExtra("test", false)) { mode = i.getIntExtra("mode", 0); File[] f = getExternalFilesDir(null).listFiles(); if (f != null) { Arrays.sort(f); for (File x : f) u.add(Uri.fromFile(x)); } changed(); }
        open(u);
    }
    @Override protected void onActivityResult(int rq, int rs, Intent d) {
        if (rq != PICK || rs != RESULT_OK || d == null) return;
        LinkedHashSet<Uri> u = new LinkedHashSet<>();
        if (d.getClipData() != null) for (int i = 0; i < d.getClipData().getItemCount(); i++) u.add(d.getClipData().getItemAt(i).getUri());
        if (d.getData() != null) u.add(d.getData());
        open(new ArrayList<>(u));
    }
    private void open(List<Uri> u) {
        if (u.isEmpty()) return;
        if (WorkService.busy()) { toast("انتظر حتى ينتهي الترميم"); return; }
        List<Work.Item> l = new ArrayList<>();
        for (Uri x : u) {
            Work.Item i = new Work.Item();
            i.src = x;
            if ("file".equals(x.getScheme())) i.name = x.getLastPathSegment();
            else try (Cursor c = getContentResolver().query(x, new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null)) { if (c != null && c.moveToFirst() && c.getString(0) != null) i.name = c.getString(0); } catch (RuntimeException ignored) { }
            l.add(i);
        }
        items = l;
        shown = 0;
        show();
    }
    private void start() {
        if (WorkService.busy()) { WorkService.work.cancel(); return; }
        if (items.isEmpty()) { toast("اختر صورة أولًا"); return; }
        for (Work.Item i : items) { i.done = null; i.error = null; }
        WorkService.work = new Work(getApplicationContext(), items, mode, POWER[face], tone);
        WorkService.work.start();
        startForegroundService(new Intent(this, WorkService.class));
        show();
        tick.run();
    }

    private Work.Item drawn;
    private Uri drawnDone;
    private void show() {
        Work.Item i = items.isEmpty() ? null : items.get(shown = Math.max(0, Math.min(items.size() - 1, shown)));
        nav.setVisibility(items.size() > 1 ? View.VISIBLE : View.GONE);
        after.setVisibility(i != null && i.done != null ? View.VISIBLE : View.GONE);
        prev.setEnabled(shown > 0); next.setEnabled(shown < items.size() - 1);
        prev.setAlpha(shown > 0 ? 1 : 0.4f); next.setAlpha(shown < items.size() - 1 ? 1 : 0.4f);
        say(info, i == null ? "اختر صورة قديمة أو مغبشة، أو شاركها للتطبيق من المعرض.\nكل الترميم داخل جوالك وبدون إنترنت."
            : (items.size() > 1 ? "صورة " + (shown + 1) + " من " + items.size() + "  ·  " : "")
            + (i.error != null ? "تعذّر ترميمها: " + i.error : i.done != null ? "محفوظة بدقة " + i.w + "×" + i.h + (i.faces > 0 ? "  ·  وجوه مرمّمة: " + i.faces : "") + "\nاسحب الخط للمقارنة، واضغط مرتين للتقريب" : i.name));
        if (i == drawn && (i == null || i.done == drawnDone)) return;
        drawn = i;
        drawnDone = i == null ? null : i.done;
        if (i == null) { view.show(null, null); return; }
        final Uri done = i.done;
        io.execute(() -> {
            Bitmap a = load(i.src, 2000), z = done == null ? null : load(done, 3840);
            ui.post(() -> { if (drawn == i && drawnDone == done) view.show(a, z); });
        });
    }
    private Bitmap load(Uri u, int max) {
        try {
            return ImageDecoder.decodeBitmap(ImageDecoder.createSource(getContentResolver(), u), (d, n, s) -> {
                int w = n.getSize().getWidth(), h = n.getSize().getHeight(), m = Math.max(w, h);
                if (m > max) d.setTargetSize(Math.max(1, (int) ((long) w * max / m)), Math.max(1, (int) ((long) h * max / m)));
            });
        } catch (Exception | OutOfMemoryError e) { return null; }
    }
    private Work told;
    private int seen = -1;
    private final Runnable tick = new Runnable() { public void run() {
        ui.removeCallbacks(this);
        ui.postDelayed(this, 400);
        Work w = WorkService.work;
        boolean on = WorkService.busy();
        if ((working.getVisibility() == View.VISIBLE) != on) working.setVisibility(on ? View.VISIBLE : View.GONE);
        say(go, on ? "إلغاء" : items.size() > 1 ? "رمّم " + items.size() + " صور" : "رمّم الصورة");
        if (on) {
            bar.setProgress((int) (w.share * 1000));
            say(status, (w.items.size() > 1 ? "صورة " + Math.min(w.items.size(), w.at + 1) + " من " + w.items.size() + "  ·  " : "") + w.what + "  " + (int) (w.share * 100) + "%\nتقدر تستخدم الجوال، ويكمل في الخلفية");
            if (seen != w.at) { seen = w.at; show(); }
        }
        if (w != null && w.finished && told != w) {
            told = w;
            seen = -1;
            WorkService.work = null;
            show();
            int n = 0;
            for (Work.Item i : w.items) if (i.done != null) n++;
            toast(w.cancel ? "أُلغي الترميم" : n + " صورة محفوظة في ألبوم «" + Work.FOLDER + "»");
        }
    } };
    private void send(String action) {
        Uri u = items.get(shown).done;
        if (u == null) return;
        Intent i = new Intent(action).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        if (action.equals(Intent.ACTION_VIEW)) i.setDataAndType(u, "image/jpeg"); else i.setType("image/jpeg").putExtra(Intent.EXTRA_STREAM, u);
        try { startActivity(action.equals(Intent.ACTION_VIEW) ? i : Intent.createChooser(i, null)); } catch (ActivityNotFoundException e) { toast("لا يوجد تطبيق مناسب"); }
    }
    private interface Pick { void at(int i); }
    private void choose(String t, String[] n, int now, Pick p) { new AlertDialog.Builder(this).setTitle(t).setSingleChoiceItems(n, now, (d, i) -> { d.dismiss(); p.at(i); changed(); }).show(); }
    private void changed() {
        modeB.setText(MODES[mode]);
        faceB.setText(FACES[face]);
        toneB.setText(tone ? "نعم" : "لا");
        getPreferences(0).edit().putInt("mode", mode).putInt("face", face).putBoolean("tone", tone).apply();
    }

    // ---------- helpers ----------
    private static void say(TextView v, String s) { if (!s.contentEquals(v.getText())) v.setText(s); }
    private int dp(int v) { return Math.round(v * getResources().getDisplayMetrics().density); }
    private void toast(String s) { Toast.makeText(this, s, Toast.LENGTH_LONG).show(); }
    private LinearLayout col() { LinearLayout l = new LinearLayout(this); l.setOrientation(LinearLayout.VERTICAL); return l; }
    private LinearLayout row(LinearLayout to) { LinearLayout l = new LinearLayout(this); l.setGravity(Gravity.CENTER_VERTICAL); l.setPadding(dp(16), dp(4), dp(16), dp(4)); to.addView(l); return l; }
    private TextView text(int sp, int c) { TextView t = new TextView(this); t.setTextSize(sp); t.setTextColor(c); return t; }
    private Button put(LinearLayout r, Button b) { LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, -2, 1); p.setMargins(dp(4), 0, dp(4), 0); r.addView(b, p); return b; }
    private Button setting(LinearLayout to, String label, View.OnClickListener l) {
        LinearLayout r = row(to);
        TextView t = text(16, INK);
        t.setText(label);
        r.addView(t, new LinearLayout.LayoutParams(0, -2, 1));
        Button b = button("", false);
        b.setOnClickListener(l);
        r.addView(b, new LinearLayout.LayoutParams(0, -2, 1));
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
