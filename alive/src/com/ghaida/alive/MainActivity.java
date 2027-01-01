package com.ghaida.alive;

import android.app.*;
import android.content.*;
import android.content.pm.ApplicationInfo;
import android.graphics.*;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.*;
import android.provider.MediaStore;
import android.text.InputType;
import android.view.*;
import android.widget.*;
import java.io.IOException;
import java.util.Locale;

public class MainActivity extends Activity {
    private static final int MAIN = Color.rgb(15, 92, 92), PALE = Color.rgb(224, 241, 240), INK = Color.rgb(22, 38, 38), GREY = Color.rgb(84, 104, 104);
    private static final int PICK = 1;
    private static final String KEYS = "https://aistudio.google.com/apikey";
    /** Label, and the movement as the model reads it. */
    private static final String[][] MOVES = {
        {"ابتسامة", "the people slowly break into a warm, natural smile and look toward the camera."},
        {"تلويح باليد", "the people raise a hand and wave at the camera in a friendly way, smiling."},
        {"التفات", "the people gently turn their heads, look around, then look back at the camera."},
        {"ضحك", "the people laugh together naturally and happily."},
        {"مشي", "the people walk forward calmly and naturally for a few steps, and the camera follows softly."},
        {"سلام بينهم", "the people turn to each other, shake hands warmly and smile. If there is only one person, that person nods in greeting to the camera."},
        {"نسيم خفيف", "the people stay in place, breathing and blinking, while a light breeze moves their clothes and hair."},
    };
    private static final int[] TIMES = {4, 6, 8, 10};
    private static final String[] SIZES = {"360p", "720p", "1080p"}, SIZE_NAMES = {"عادية", "عالية", "عالية جدًا"};
    /** Riyals per second, from Google's listed $0.023, $0.07 and $0.104. */
    private static final double[] PRICE = {0.023 * 3.75, 0.07 * 3.75, 0.104 * 3.75};

    private final Handler ui = new Handler(Looper.getMainLooper());
    private static Bitmap photo;
    private static Uri shown;
    private static int move = 0, time = 1, size = 1;
    private ImageView still;
    private VideoView film;
    private TextView hint, status;
    private LinearLayout options, done, working;
    private final Button[] moves = new Button[MOVES.length], times = new Button[TIMES.length], sizes = new Button[SIZES.length];
    private EditText own;
    private CheckBox agree;
    private Button go;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        getWindow().setStatusBarColor(Color.WHITE);
        getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR);
        getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE | WindowManager.LayoutParams.SOFT_INPUT_STATE_HIDDEN);
        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(Color.WHITE);
        scroll.setFitsSystemWindows(true);
        scroll.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
        LinearLayout root = col();
        root.setPadding(0, dp(12), 0, dp(24));
        scroll.addView(root);

        root.addView(act("اختيار صورة", false, v -> pick()), margin());
        hint = text("اختر صورة فيها أشخاص، وحدد الحركة، والذكاء الاصطناعي يحوّلها فيديو. صورتك الأصلية ما تتغير.", 16, GREY);
        root.addView(hint, margin());

        FrameLayout stage = new FrameLayout(this);
        still = new ImageView(this);
        still.setAdjustViewBounds(true);
        still.setContentDescription("الصورة المختارة");
        stage.addView(still, new FrameLayout.LayoutParams(-1, -1, Gravity.CENTER));
        film = new VideoView(this);
        film.setVisibility(View.GONE);
        film.setOnPreparedListener(m -> { m.setLooping(true); film.start(); });
        film.setOnErrorListener((m, x, y) -> { toast("تعذّر عرض الفيديو هنا. افتحه من المعرض."); return true; });
        film.setOnClickListener(v -> { if (film.isPlaying()) film.pause(); else film.start(); });
        stage.addView(film, new FrameLayout.LayoutParams(-1, -1, Gravity.CENTER));
        LinearLayout.LayoutParams sp = margin();
        sp.height = dp(360);
        root.addView(stage, sp);

        working = col();
        working.setGravity(Gravity.CENTER_HORIZONTAL);
        working.addView(new ProgressBar(this));
        status = text("", 16, INK);
        status.setGravity(Gravity.CENTER);
        working.addView(status, margin());
        root.addView(working);

        done = col();
        done.addView(text("تم الحفظ في المعرض، ألبوم «" + Maker.FOLDER + "».", 16, INK), margin());
        done.addView(act("مشاركة الفيديو", true, v -> send(Intent.ACTION_SEND)), margin());
        done.addView(act("فتح في المعرض", false, v -> send(Intent.ACTION_VIEW)), margin());
        done.addView(act("حركة ثانية لنفس الصورة", false, v -> { shown = null; refresh(); }), margin());
        root.addView(done);

        options = col();
        options.addView(head("الحركة"));
        for (int i = 0; i < MOVES.length; ) {
            int n = Math.min(MOVES.length - i, 4), from = i;
            String[] l = new String[n];
            for (int j = 0; j < n; j++) l[j] = MOVES[from + j][0];
            row(l, moves, from, k -> { move = k; own.setText(""); });
            i += n;
        }
        own = new EditText(this);
        own.setHint("أو اكتب الحركة بنفسك، مثل: يشرب القهوة");
        own.setTextSize(16);
        own.setTextColor(INK);
        own.setHintTextColor(GREY);
        own.setMaxLines(3);
        own.setFilters(new android.text.InputFilter[]{new android.text.InputFilter.LengthFilter(400)});
        own.addTextChangedListener(new android.text.TextWatcher() {
            public void beforeTextChanged(CharSequence s, int a, int c, int d) { }
            public void onTextChanged(CharSequence s, int a, int c, int d) { }
            public void afterTextChanged(android.text.Editable s) { chips(); }
        });
        options.addView(own, margin());
        options.addView(head("مدة الفيديو"));
        String[] t = new String[TIMES.length];
        for (int i = 0; i < t.length; i++) t[i] = TIMES[i] + " ث";
        row(t, times, 0, k -> time = k);
        options.addView(head("الدقة"));
        row(SIZE_NAMES, sizes, 0, k -> size = k);
        agree = new CheckBox(this);
        agree.setText("كل من في الصورة بالغون (18+) وموافقون على تحريكها، وأوافق على إرسالها لقوقل لمعالجتها.");
        agree.setTextSize(15);
        agree.setTextColor(INK);
        agree.setMinHeight(dp(48));
        options.addView(agree, margin());
        go = act("", true, v -> make());
        go.setMinHeight(dp(56));
        options.addView(go, margin());
        root.addView(options);
        root.addView(act("مفتاح قوقل", false, v -> askKey(null)), margin());
        setContentView(scroll);

        if (Build.VERSION.SDK_INT >= 33) requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS"}, 2);
        if (b == null) incoming(getIntent());
        refresh();
    }
    @Override protected void onNewIntent(Intent i) { super.onNewIntent(i); incoming(i); }
    @Override protected void onResume() {
        super.onResume();
        WorkService.watching = true;
        getSystemService(NotificationManager.class).cancel(2);
        tick.run();
        if (film.getVisibility() == View.VISIBLE) film.start();
    }
    @Override protected void onPause() { super.onPause(); WorkService.watching = false; ui.removeCallbacks(tick); film.pause(); }

    // ---------- photo ----------
    private void pick() {
        if (WorkService.busy()) { toast("انتظر حتى ينتهي الفيديو الحالي"); return; }
        Intent i = Build.VERSION.SDK_INT >= 33 ? new Intent(MediaStore.ACTION_PICK_IMAGES).setType("image/*")
            : new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("image/*");
        try { startActivityForResult(i, PICK); } catch (ActivityNotFoundException e) { toast("لا يوجد معرض صور"); }
    }
    @Override protected void onActivityResult(int rq, int rs, Intent d) { if (rq == PICK && rs == RESULT_OK && d != null && d.getData() != null) load(d.getData()); }
    private void incoming(Intent i) {
        boolean debug = (getApplicationInfo().flags & ApplicationInfo.FLAG_DEBUGGABLE) != 0;
        if (debug && i.hasExtra("base")) Api.base = i.getStringExtra("base");
        if (debug && i.hasExtra("photo")) { load(Uri.fromFile(new java.io.File(getExternalFilesDir(null), i.getStringExtra("photo")))); return; }
        Uri u = Intent.ACTION_SEND.equals(i.getAction()) ? (Uri) i.getParcelableExtra(Intent.EXTRA_STREAM) : null;
        if (u != null && "content".equals(u.getScheme())) load(u);
    }
    private void load(Uri u) {
        if (WorkService.busy()) { toast("انتظر حتى ينتهي الفيديو الحالي"); return; }
        new Thread(() -> {
            Bitmap p = null;
            try {
                p = ImageDecoder.decodeBitmap(ImageDecoder.createSource(getContentResolver(), u), (d, info, s) -> {
                    d.setAllocator(ImageDecoder.ALLOCATOR_SOFTWARE);
                    int big = Math.max(info.getSize().getWidth(), info.getSize().getHeight());
                    if (big > 1920) d.setTargetSize(Math.max(1, info.getSize().getWidth() * 1920 / big), Math.max(1, info.getSize().getHeight() * 1920 / big));
                });
            } catch (IOException | RuntimeException | OutOfMemoryError ignored) { }
            Bitmap q = p;
            ui.post(() -> {
                if (q == null) { toast("تعذّر فتح الصورة"); return; }
                photo = q; shown = null;
                agree.setChecked(false);
                refresh();
            });
        }).start();
    }

    // ---------- making ----------
    private String key() { return getSharedPreferences("key", 0).getString("key", ""); }
    private void make() {
        if (WorkService.busy() || photo == null) return;
        if (!agree.isChecked()) { toast("ضع علامة على الموافقة أولًا"); return; }
        if (key().isEmpty()) { askKey(this::make); return; }
        String s = own.getText().toString().trim();
        String m = s.isEmpty() ? MOVES[move][1] : "\"" + s.replace('"', '\'') + "\" (this description may be in Arabic).";
        shown = null;
        told = null;
        WorkService.start(this, new Maker(getApplicationContext(), key(), photo, m, TIMES[time], SIZES[size]));
        refresh();
        tick.run();
    }
    private Maker told;
    private final Runnable tick = new Runnable() { public void run() {
        ui.removeCallbacks(this);
        Maker m = WorkService.maker;
        if (m == null) return;
        if (!m.finished) {
            long s = (SystemClock.elapsedRealtime() - m.began) / 1000;
            status.setText(m.stage + "… " + String.format(Locale.US, "%d:%02d", s / 60, s % 60) + "\nغالبًا ياخذ من دقيقة إلى ست دقائق. تقدر تطلع من التطبيق ويوصلك إشعار.");
            ui.postDelayed(this, 1000);
            return;
        }
        if (told == m) return;
        told = m;
        WorkService.maker = null;
        shown = m.result;
        refresh();
        if (m.error != null) new AlertDialog.Builder(MainActivity.this).setTitle("ما اكتمل التحريك").setMessage(m.error).setPositiveButton("تم", null).show();
    } };
    private void refresh() {
        boolean busy = WorkService.busy();
        hint.setVisibility(photo == null ? View.VISIBLE : View.GONE);
        ((View) still.getParent()).setVisibility(photo == null ? View.GONE : View.VISIBLE);
        still.setImageBitmap(photo);
        working.setVisibility(busy ? View.VISIBLE : View.GONE);
        done.setVisibility(!busy && shown != null ? View.VISIBLE : View.GONE);
        options.setVisibility(!busy && shown == null && photo != null ? View.VISIBLE : View.GONE);
        boolean play = !busy && shown != null;
        if (!play) film.stopPlayback();
        film.setVisibility(play ? View.VISIBLE : View.GONE);
        still.setVisibility(play ? View.INVISIBLE : View.VISIBLE);
        if (play) film.setVideoURI(shown);
        chips();
    }
    private void send(String action) {
        if (shown == null) return;
        Intent i = new Intent(action).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        if (action.equals(Intent.ACTION_SEND)) i = Intent.createChooser(i.setType("video/mp4").putExtra(Intent.EXTRA_STREAM, shown), null);
        else i.setDataAndType(shown, "video/mp4");
        try { startActivity(i); } catch (ActivityNotFoundException e) { toast("لا يوجد تطبيق يفتح الفيديو"); }
    }

    // ---------- key ----------
    private void askKey(Runnable then) {
        LinearLayout l = col();
        l.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
        l.addView(text("المفتاح يربط التطبيق بحسابك في قوقل. الخدمة مدفوعة: قوقل تحسب عليك كل فيديو.\n\n1. افتح صفحة المفاتيح وسجّل دخولك.\n2. فعّل الدفع، ثم أنشئ مفتاحًا وانسخه.\n3. الصقه هنا.\n\nالمفتاح ينحفظ في جوالك فقط. لا ترسله لأحد.", 15, INK), margin());
        l.addView(act("فتح صفحة المفاتيح", false, v -> { try { startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(KEYS))); } catch (ActivityNotFoundException e) { toast(KEYS); } }), margin());
        EditText e = new EditText(this);
        e.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        e.setHint(key().isEmpty() ? "الصق المفتاح هنا" : "محفوظ. الصق هنا لتغييره");
        e.setContentDescription("خانة المفتاح");
        l.addView(e, margin());
        ScrollView s = new ScrollView(this);
        s.addView(l);
        AlertDialog.Builder b = new AlertDialog.Builder(this).setTitle("مفتاح قوقل").setView(s).setPositiveButton("فحص وحفظ", null).setNegativeButton("إلغاء", null);
        if (!key().isEmpty()) b.setNeutralButton("مسح المفتاح", (x, w) -> { getSharedPreferences("key", 0).edit().clear().apply(); toast("انمسح المفتاح"); });
        AlertDialog d = b.show();
        Button ok = d.getButton(AlertDialog.BUTTON_POSITIVE);
        ok.setOnClickListener(v -> {
            String k = e.getText().toString().replaceAll("\\s", "");
            if (!k.matches("[\\x21-\\x7e]{10,}")) { e.setError("الصق المفتاح كاملًا"); return; }
            ok.setEnabled(false);
            ok.setText("جاري الفحص…");
            new Thread(() -> {
                String bad = null;
                try { Api.check(k); } catch (Api.Refused x) { bad = x.getMessage(); } catch (IOException x) { bad = "تعذّر الاتصال. تأكد من النت."; }
                String r = bad;
                ui.post(() -> {
                    if (isDestroyed() || !d.isShowing()) return;
                    ok.setEnabled(true);
                    ok.setText("فحص وحفظ");
                    if (r != null) { e.setError(r); e.requestFocus(); return; }
                    getSharedPreferences("key", 0).edit().putString("key", k).apply();
                    d.dismiss();
                    toast("المفتاح صحيح وانحفظ");
                    if (then != null) then.run();
                });
            }).start();
        });
    }

    // ---------- helpers ----------
    private void row(String[] labels, Button[] into, int from, java.util.function.IntConsumer set) {
        LinearLayout r = new LinearLayout(this);
        r.setPadding(dp(17), dp(4), dp(17), dp(2));
        for (int i = 0; i < labels.length; i++) {
            int k = from + i;
            Button x = act(labels[i], false, v -> { set.accept(k); chips(); });
            x.setTextSize(14);
            x.setPadding(dp(2), 0, dp(2), 0);
            LinearLayout.LayoutParams q = new LinearLayout.LayoutParams(0, dp(48), 1);
            q.setMargins(dp(3), 0, dp(3), 0);
            r.addView(x, q);
            into[k] = x;
        }
        options.addView(r);
    }
    private void chips() {
        if (go == null) return;
        boolean typed = own.getText().toString().trim().length() > 0;
        for (int i = 0; i < moves.length; i++) paint(moves[i], i == move && !typed);
        for (int i = 0; i < times.length; i++) paint(times[i], i == time);
        for (int i = 0; i < sizes.length; i++) paint(sizes[i], i == size);
        go.setText(String.format(Locale.US, "حرّك الصورة (حوالي %.1f ريال)", Math.max(0.1, TIMES[time] * PRICE[size])));
    }
    private int dp(int v) { return Math.round(v * getResources().getDisplayMetrics().density); }
    private void toast(String s) { Toast.makeText(this, s, Toast.LENGTH_LONG).show(); }
    private LinearLayout col() { LinearLayout l = new LinearLayout(this); l.setOrientation(LinearLayout.VERTICAL); return l; }
    private TextView text(String s, int sp, int c) { TextView t = new TextView(this); t.setText(s); t.setTextSize(sp); t.setTextColor(c); return t; }
    private TextView head(String s) { TextView t = text(s, 16, INK); t.setTypeface(Typeface.DEFAULT_BOLD); t.setPadding(dp(20), dp(12), dp(20), dp(2)); return t; }
    private Button act(String s, boolean on, View.OnClickListener l) {
        Button b = new Button(this);
        b.setText(s);
        b.setAllCaps(false);
        b.setTextSize(16);
        b.setMinWidth(0);
        b.setMinimumWidth(0);
        b.setMinHeight(dp(48));
        b.setOnClickListener(l);
        paint(b, on);
        return b;
    }
    private void paint(Button b, boolean on) {
        GradientDrawable g = new GradientDrawable();
        g.setCornerRadius(dp(12));
        g.setColor(on ? MAIN : PALE);
        b.setBackground(g);
        b.setTextColor(on ? Color.WHITE : MAIN);
        b.setSelected(on);
    }
    private LinearLayout.LayoutParams margin() { LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1, -2); p.setMargins(dp(20), dp(6), dp(20), dp(6)); return p; }
}
