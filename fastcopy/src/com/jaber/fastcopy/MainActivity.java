package com.jaber.fastcopy;

import android.app.*;
import android.content.*;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.hardware.usb.*;
import android.net.Uri;
import android.os.*;
import android.os.storage.*;
import android.provider.*;
import android.text.TextUtils;
import android.view.*;
import android.widget.*;
import java.io.File;
import java.util.*;
import java.util.concurrent.*;

public class MainActivity extends Activity {
    private static final int GREEN = Color.rgb(11, 110, 79), PALE = Color.rgb(226, 241, 235),
        INK = Color.rgb(28, 36, 33), GREY = Color.rgb(95, 107, 102);
    private static final int PICK = 7;

    private static final class Pane {
        final List<Node> path = new ArrayList<>();
        List<Node> items = new ArrayList<>();
        final Map<String, Node> sel = new LinkedHashMap<>();
        String error;
        int gen;
        Node dir() { return path.isEmpty() ? null : path.get(path.size() - 1); }
    }
    private final Pane[] panes = {new Pane(), new Pane()};
    private int side;
    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private final Handler ui = new Handler(Looper.getMainLooper());
    private Button[] tabs;
    private Button go, all, connect, cancel, speed;
    private boolean onlySaf;
    private TextView where, empty, status;
    private ListView list;
    private ProgressBar bar;
    private LinearLayout browse, progress;
    private Engine shown;

    // ---------- screen ----------
    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        onlySaf = (getApplicationInfo().flags & android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) != 0 && getIntent().getBooleanExtra("saf", false);
        LinearLayout root = col();
        root.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
        root.setBackgroundColor(Color.WHITE);
        root.setFitsSystemWindows(true);
        getWindow().setStatusBarColor(Color.WHITE);
        getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR);

        LinearLayout t = row();
        tabs = new Button[]{button("الجهاز"), button("الذاكرة الخارجية")};
        for (int i = 0; i < 2; i++) {
            final int s = i;
            tabs[i].setOnClickListener(new View.OnClickListener() { public void onClick(View v) { show(s); } });
            t.addView(tabs[i], weight());
        }
        root.addView(t);

        browse = col();
        LinearLayout tools = row();
        where = text(14, GREY);
        where.setSingleLine(true);
        where.setEllipsize(TextUtils.TruncateAt.START);
        tools.addView(where, weight());
        all = flat("تحديد الكل");
        all.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { selectAll(); } });
        tools.addView(all);
        Button nf = flat("مجلد جديد");
        nf.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { newFolder(); } });
        tools.addView(nf);
        browse.addView(tools);

        list = new ListView(this);
        list.setAdapter(adapter);
        list.setFastScrollEnabled(true);
        list.setOnItemClickListener(new AdapterView.OnItemClickListener() {
            public void onItemClick(AdapterView<?> p, View v, int i, long id) {
                Node n = panes[side].items.get(i);
                if (n.isDir()) { panes[side].path.add(n); load(side); } else toggle(n);
            }
        });
        browse.addView(list, fill());
        empty = text(16, GREY);
        empty.setGravity(Gravity.CENTER);
        empty.setPadding(dp(24), dp(24), dp(24), dp(12));
        browse.addView(empty);
        connect = button("");
        connect.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { connect(); } });
        browse.addView(connect, margin());
        speed = button("اختبار سرعة الذاكرة");
        paint(speed, false);
        speed.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { testSpeed(); } });
        browse.addView(speed, margin());
        go = button("");
        go.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { askCopy(); } });
        browse.addView(go, margin());
        root.addView(browse, fill());

        progress = col();
        progress.setGravity(Gravity.CENTER);
        progress.setPadding(dp(24), dp(24), dp(24), dp(24));
        status = text(18, INK);
        status.setGravity(Gravity.CENTER);
        progress.addView(status);
        bar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        bar.setMax(1000);
        LinearLayout.LayoutParams bp = margin();
        bp.height = dp(24);
        progress.addView(bar, bp);
        cancel = button("إلغاء");
        cancel.setOnClickListener(new View.OnClickListener() { public void onClick(View v) {
            if (CopyService.running && CopyService.engine != null) { CopyService.engine.cancel(); cancel.setEnabled(false); }
        } });
        progress.addView(cancel, margin());
        root.addView(progress, fill());
        setContentView(root);

        if (Build.VERSION.SDK_INT >= 33) requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS"}, 1);
    }
    @Override protected void onResume() {
        super.onResume();
        refresh(0);
        refresh(1);
        ui.removeCallbacks(tick);
        ui.post(tick);
        show(side);
    }
    @Override protected void onPause() { super.onPause(); ui.removeCallbacks(tick); }
    @Override protected void onDestroy() { super.onDestroy(); io.shutdown(); }

    @Override public void onBackPressed() {
        Pane p = panes[side];
        if (!CopyService.running && p.path.size() > 1) { p.path.remove(p.path.size() - 1); load(side); }
        else moveTaskToBack(true);
    }

    private void show(int s) {
        side = s;
        for (int i = 0; i < 2; i++) paint(tabs[i], i == s);
        render();
    }

    // ---------- storage ----------
    private void refresh(int s) {
        Pane p = panes[s];
        if (p.path.isEmpty()) {
            Node r = s == 0 ? phone() : external();
            if (r == null) { p.items = new ArrayList<>(); p.error = null; return; }
            p.path.add(r);
        }
        load(s);
    }
    private Node phone() {
        return Environment.isExternalStorageManager() ? new FileNode(Environment.getExternalStorageDirectory()) : null;
    }
    private StorageVolume usb() {
        for (StorageVolume v : getSystemService(StorageManager.class).getStorageVolumes())
            if (v.isRemovable() && Environment.MEDIA_MOUNTED.equals(v.getState())) return v;
        return null;
    }
    private Node external() {
        StorageVolume v = usb();
        if (v == null) return null;
        File d = v.getDirectory();
        if (!onlySaf && d != null && Environment.isExternalStorageManager() && d.canWrite() && d.list() != null) return new FileNode(d);
        String uuid = v.getUuid();
        for (UriPermission u : getContentResolver().getPersistedUriPermissions()) {
            if (!u.isWritePermission() || !DocumentsContract.isTreeUri(u.getUri())) continue;
            if (uuid == null || DocumentsContract.getTreeDocumentId(u.getUri()).startsWith(uuid + ":"))
                return SafNode.root(getContentResolver(), u.getUri(), "الذاكرة الخارجية");
        }
        return null;
    }
    private void connect() {
        try {
            if (side == 0) {
                startActivity(new Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:" + getPackageName())));
                return;
            }
            StorageVolume v = usb();
            if (v == null) { panes[1].path.clear(); refresh(1); render(); toast("وصّل الفلاش أو الهارد بمنفذ USB-C وانتظر ثواني"); return; }
            startActivityForResult(v.createOpenDocumentTreeIntent(), PICK);
        } catch (ActivityNotFoundException e) {
            toast("الجهاز لا يدعم فتح هذه الشاشة");
        }
    }
    @Override protected void onActivityResult(int rq, int rs, Intent d) {
        if (rq != PICK || rs != RESULT_OK || d == null || d.getData() == null) return;
        Uri u = d.getData();
        if (!"com.android.externalstorage.documents".equals(u.getAuthority())
            || DocumentsContract.getTreeDocumentId(u).startsWith("primary:")
            || DocumentsContract.getTreeDocumentId(u).startsWith("home:")) {
            toast("اختر الذاكرة الخارجية نفسها، وليس مجلدًا في الجهاز");
            return;
        }
        getContentResolver().takePersistableUriPermission(u,
            Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
        panes[1].path.clear();
        panes[1].path.add(SafNode.root(getContentResolver(), u, "الذاكرة الخارجية"));
        load(1);
    }

    private void load(final int s) {
        final Pane p = panes[s];
        final int g = ++p.gen;
        final Node d = p.dir();
        if (d == null) return;
        p.sel.clear();
        io.execute(new Runnable() { public void run() {
            List<Node> r = new ArrayList<>();
            String err = null;
            try {
                r.addAll(d.list());
                Collections.sort(r, new Comparator<Node>() { public int compare(Node a, Node b) {
                    return a.isDir() != b.isDir() ? (a.isDir() ? -1 : 1) : a.name().compareToIgnoreCase(b.name());
                } });
            } catch (Exception e) { err = String.valueOf(e.getMessage()); }
            final List<Node> fr = r;
            final String fe = err;
            ui.post(new Runnable() { public void run() {
                if (g != p.gen) return;
                p.items = fr;
                p.error = fe;
                if (fe != null && s == 1) { p.path.clear(); Node n = external(); if (n != null && !n.id().equals(d.id())) { p.path.add(n); load(1); return; } }
                render();
                if (s == side) list.setSelection(0);
            } });
        } });
    }

    // ---------- list ----------
    private final BaseAdapter adapter = new BaseAdapter() {
        public int getCount() { return panes[side].items.size(); }
        public Object getItem(int i) { return panes[side].items.get(i); }
        public long getItemId(int i) { return i; }
        public View getView(int i, View v, ViewGroup g) {
            if (v == null) {
                LinearLayout r = row();
                r.setMinimumHeight(dp(60));
                r.setDescendantFocusability(ViewGroup.FOCUS_BLOCK_DESCENDANTS);
                r.addView(new CheckBox(MainActivity.this), new LinearLayout.LayoutParams(dp(52), dp(52)));
                LinearLayout c = col();
                TextView n = text(16, INK);
                n.setMaxLines(2);
                n.setEllipsize(TextUtils.TruncateAt.MIDDLE);
                n.setTextAlignment(View.TEXT_ALIGNMENT_VIEW_START);
                c.addView(n);
                c.addView(text(13, GREY));
                r.addView(c, weight());
                v = r;
            }
            final Node n = panes[side].items.get(i);
            LinearLayout r = (LinearLayout) v, c = (LinearLayout) r.getChildAt(1);
            CheckBox k = (CheckBox) r.getChildAt(0);
            k.setChecked(panes[side].sel.containsKey(n.id()));
            k.setContentDescription("تحديد " + n.name());
            k.setOnClickListener(new View.OnClickListener() { public void onClick(View x) { toggle(n); } });
            ((TextView) c.getChildAt(0)).setText((n.isDir() ? "📁 " : "") + n.name());
            ((TextView) c.getChildAt(1)).setText(n.isDir() ? "مجلد" : size(n.size()));
            return v;
        }
    };
    private void toggle(Node n) {
        Map<String, Node> s = panes[side].sel;
        if (s.remove(n.id()) == null) s.put(n.id(), n);
        render();
    }
    private void selectAll() {
        Pane p = panes[side];
        boolean clear = p.sel.size() == p.items.size();
        p.sel.clear();
        if (!clear) for (Node n : p.items) p.sel.put(n.id(), n);
        render();
    }
    private static String pathOf(Pane p) {
        StringBuilder b = new StringBuilder();
        for (int i = 1; i < p.path.size(); i++) b.append(i > 1 ? "/" : "").append(p.path.get(i).name());
        return b.length() == 0 ? "المجلد الرئيسي" : b.toString();
    }
    private void render() {
        Pane p = panes[side], o = panes[1 - side];
        boolean ready = p.dir() != null;
        where.setText(pathOf(p));
        all.setText(!p.items.isEmpty() && p.sel.size() == p.items.size() ? "إلغاء التحديد" : "تحديد الكل");
        adapter.notifyDataSetChanged();
        connect.setVisibility(ready ? View.GONE : View.VISIBLE);
        connect.setText(side == 0 ? "السماح بالوصول للملفات" : "فتح الذاكرة الخارجية");
        empty.setVisibility(ready && !p.items.isEmpty() ? View.GONE : View.VISIBLE);
        empty.setText(ready ? (p.error != null ? p.error : "المجلد فارغ")
            : side == 0 ? "فعّل الوصول لجميع الملفات ثم ارجع للتطبيق"
            : "وصّل الذاكرة بمنفذ USB-C، ثم افتحها واضغط «استخدام هذا المجلد»\nإذا رفض النظام، أنشئ مجلدًا داخلها واختره");
        speed.setVisibility(ready && side == 1 ? View.VISIBLE : View.GONE);
        go.setVisibility(ready ? View.VISIBLE : View.GONE);
        go.setEnabled(!p.sel.isEmpty());
        go.setAlpha(p.sel.isEmpty() ? 0.5f : 1f);
        go.setText(p.sel.isEmpty() ? "حدّد ملفات أو مجلدات للنسخ"
            : "نسخ " + p.sel.size() + (side == 0 ? " إلى الذاكرة الخارجية" : " إلى الجهاز") + "\n" + pathOf(o));
    }

    // ---------- actions ----------
    private void newFolder() {
        final Node d = panes[side].dir();
        if (d == null) return;
        final int s = side;
        final EditText e = new EditText(this);
        e.setSingleLine(true);
        new AlertDialog.Builder(this).setTitle("اسم المجلد الجديد").setView(e).setNegativeButton("إلغاء", null)
            .setPositiveButton("إنشاء", new DialogInterface.OnClickListener() { public void onClick(DialogInterface x, int w) {
                final String n = e.getText().toString().trim();
                if (n.isEmpty() || n.contains("/") || n.startsWith(".")) { toast("اسم غير صالح"); return; }
                io.execute(new Runnable() { public void run() {
                    String err = null;
                    try { d.mkdir(d.clean(n)); } catch (Exception ex) { err = String.valueOf(ex.getMessage()); }
                    final String f = err;
                    ui.post(new Runnable() { public void run() { if (f != null) toast(f); load(s); } });
                } });
            } }).show();
    }
    private void askCopy() {
        final Pane p = panes[side], o = panes[1 - side];
        if (p.sel.isEmpty()) return;
        if (o.dir() == null) { show(1 - side); toast("افتح هذه الذاكرة أولًا ثم ارجع وانسخ"); return; }
        final List<Node> src = new ArrayList<>(p.sel.values());
        final Node dst = o.dir();
        new AlertDialog.Builder(this).setTitle("إذا كان الملف موجودًا هناك؟")
            .setItems(new String[]{"تخطي ما له نفس الاسم والحجم (الأسرع)", "استبدال القديم", "الاحتفاظ بالاثنين"},
                new DialogInterface.OnClickListener() { public void onClick(DialogInterface d, int which) {
                    try { CopyService.start(MainActivity.this, src, dst, which); }
                    catch (RuntimeException e) { toast("تعذّر بدء النسخ: " + e.getMessage()); }
                    cancel.setEnabled(true);
                    ui.removeCallbacks(tick);
                    ui.post(tick);
                } })
            .setNegativeButton("إلغاء", null).show();
    }

    // ---------- progress ----------
    private final Runnable tick = new Runnable() { public void run() {
        Engine e = CopyService.engine;
        boolean on = CopyService.running && e != null;
        browse.setVisibility(on ? View.GONE : View.VISIBLE);
        progress.setVisibility(on ? View.VISIBLE : View.GONE);
        for (Button b : tabs) b.setEnabled(!on);
        // the phone slows background work down when the screen is off
        if (on) getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        else getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        if (on) {
            shown = e;
            long done = e.doneBytes.get(), total = e.totalBytes;
            bar.setIndeterminate(e.scanning || e.syncing);
            bar.setProgress(total == 0 ? 0 : (int) (done * 1000 / total));
            if (e.scanning) status.setText("جاري حصر الملفات: " + e.totalFiles);
            else if (e.syncing) status.setText("جاري تثبيت البيانات على الذاكرة\nلا تفصلها الآن");
            else {
                double sp = CopyService.speed;
                long left = sp > 1000 ? (long) ((total - done) / sp) : -1;
                status.setText((total == 0 ? 0 : done * 100 / total) + "%   " + size((long) sp) + "/ث\n"
                    + size(done) + " من " + size(total) + "\n"
                    + e.doneFiles.get() + " من " + e.totalFiles + " ملف\n"
                    + (left < 0 ? "" : "المتبقي " + time(left)) + "\n" + e.current);
            }
        } else if (shown != null) {
            Engine d = shown;
            shown = null;
            refresh(0);
            refresh(1);
            render();
            StringBuilder m = new StringBuilder();
            if (d.fatal != null) m.append(d.fatal).append("\n\n");
            synchronized (d.errors) { for (int i = 0; i < Math.min(30, d.errors.size()); i++) m.append(d.errors.get(i)).append("\n"); }
            long sec = (d.ended - d.started) / 1000000000L;
            if (sec > 0 && d.copied.get() > 0 && !d.cancelled) m.insert(0, "متوسط السرعة " + size(d.written.get() / sec) + "/ث، المدة " + time(sec) + "\n\n");
            if (d.fatal == null && d.errors.isEmpty()) m.append("أخرج الذاكرة من إشعارات النظام قبل فصلها.");
            new AlertDialog.Builder(MainActivity.this).setTitle(CopyService.summary(d)).setMessage(m).setPositiveButton("تم", null).show();
        }
        ui.postDelayed(this, 400);
    } };

    // ---------- speed test ----------
    /** 1 = USB 2 link, 2 = USB 3 link, 0 = unknown. Read from the size of the drive's data packets. */
    private int link() {
        int r = 0;
        try {
            for (UsbDevice d : getSystemService(UsbManager.class).getDeviceList().values())
                for (int i = 0; i < d.getInterfaceCount(); i++) {
                    UsbInterface f = d.getInterface(i);
                    if (f.getInterfaceClass() != UsbConstants.USB_CLASS_MASS_STORAGE) continue;
                    for (int k = 0; k < f.getEndpointCount(); k++)
                        if (f.getEndpoint(k).getType() == UsbConstants.USB_ENDPOINT_XFER_BULK) r = Math.max(r, f.getEndpoint(k).getMaxPacketSize() >= 1024 ? 2 : 1);
                }
        } catch (RuntimeException ignored) { }
        return r;
    }
    private void testSpeed() {
        final Node d = panes[1].dir();
        if (d == null || CopyService.running) return;
        final AlertDialog wait = new AlertDialog.Builder(this).setTitle("جاري اختبار السرعة")
            .setMessage("يستغرق أقل من دقيقة غالبًا. لا تفصل الذاكرة.").setCancelable(false).show();
        io.execute(new Runnable() { public void run() {
            String t;
            try {
                SpeedTest s = new SpeedTest();
                s.run(d);
                int l = link();
                double top = Math.max(s.big, s.small);
                t = "ملف كبير: " + size((long) s.big) + "/ث\nصور وملفات متوسطة: " + size((long) s.small) + "/ث\nالتوصيل: "
                    + (l == 2 ? "USB 3 سريع" : l == 1 ? "USB 2 بطيء" : "غير معروف") + "\n\n"
                    + (top < 15 << 20 ? "الذاكرة نفسها تكتب بأقل من 15 م.ب/ث، فلن يتجاوزها أي تطبيق. تحتاج فلاش أو SSD أسرع."
                        : l == 1 ? "الذاكرة جيدة، لكن التوصيل بسرعة USB 2. كيبل أو قاعدة USB 3 قد ترفع السرعة."
                        : "الذاكرة تتحمل أكثر من 15 م.ب/ث.");
            } catch (Exception e) { t = "تعذّر الاختبار: " + e.getMessage(); }
            final String r = t;
            ui.post(new Runnable() { public void run() {
                if (isDestroyed()) return;
                wait.dismiss();
                new AlertDialog.Builder(MainActivity.this).setTitle("نتيجة الاختبار").setMessage(r).setPositiveButton("تم", null).show();
                load(1);
            } });
        } });
    }

    // ---------- helpers ----------
    static String size(long b) {
        if (b < 1024) return b + " بايت";
        double v = b;
        String[] u = {"ك.ب", "م.ب", "ج.ب", "ت.ب"};
        int i = -1;
        while (v >= 1024 && i < 3) { v /= 1024; i++; }
        return String.format(Locale.US, v < 10 ? "%.1f %s" : "%.0f %s", v, u[i]);
    }
    private static String time(long s) {
        return s >= 3600 ? s / 3600 + " س " + s % 3600 / 60 + " د" : s >= 60 ? s / 60 + " د " + s % 60 + " ث" : s + " ث";
    }
    private int dp(int v) { return Math.round(v * getResources().getDisplayMetrics().density); }
    private void toast(String s) { Toast.makeText(this, s, Toast.LENGTH_LONG).show(); }
    private LinearLayout col() { LinearLayout l = new LinearLayout(this); l.setOrientation(LinearLayout.VERTICAL); return l; }
    private LinearLayout row() {
        LinearLayout l = new LinearLayout(this);
        l.setGravity(Gravity.CENTER_VERTICAL);
        l.setPadding(dp(12), dp(4), dp(12), dp(4));
        return l;
    }
    private TextView text(int sp, int color) { TextView t = new TextView(this); t.setTextSize(sp); t.setTextColor(color); return t; }
    private Button flat(String s) {
        Button b = new Button(this, null, android.R.attr.borderlessButtonStyle);
        b.setText(s);
        b.setTextColor(GREEN);
        return b;
    }
    private Button button(String s) {
        Button b = new Button(this);
        b.setText(s);
        b.setAllCaps(false);
        b.setTextSize(16);
        b.setMinHeight(dp(52));
        paint(b, true);
        return b;
    }
    private void paint(Button b, boolean on) {
        GradientDrawable g = new GradientDrawable();
        g.setCornerRadius(dp(12));
        g.setColor(on ? GREEN : PALE);
        b.setBackground(g);
        b.setTextColor(on ? Color.WHITE : GREEN);
    }
    private LinearLayout.LayoutParams weight() {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1);
        p.setMargins(dp(4), dp(4), dp(4), dp(4));
        return p;
    }
    private LinearLayout.LayoutParams fill() { return new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1); }
    private LinearLayout.LayoutParams margin() {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        p.setMargins(dp(16), dp(8), dp(16), dp(12));
        return p;
    }
}
