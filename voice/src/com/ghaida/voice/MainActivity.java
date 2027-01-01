package com.ghaida.voice;

import android.app.*;
import android.content.*;
import android.database.Cursor;
import android.graphics.*;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.*;
import android.provider.OpenableColumns;
import android.text.TextUtils;
import android.view.*;
import android.widget.*;
import java.util.Locale;

public class MainActivity extends Activity {
    private static final int MAIN = Color.rgb(138, 59, 18), PALE = Color.rgb(250, 235, 225), INK = Color.rgb(43, 30, 24), GREY = Color.rgb(112, 96, 88);
    private static final int PICK = 1;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private TextView name, now, total, hint;
    private Button play, save;
    private SeekBar seek;
    private boolean dragging;
    private LinearLayout panel;
    private Dial speed, pitch, clarity, volume;
    private final double[] PRESETS = {1, 1.25, 1.5, 1.75, 2, 2.5};
    private final Button[] chips = new Button[PRESETS.length];

    /** One setting: label, value, minus, slider, plus. */
    private final class Dial {
        final double lo, hi, step;
        final TextView value;
        final SeekBar bar;
        final java.util.function.DoubleFunction<String> show;
        final java.util.function.DoubleConsumer set;
        Dial(LinearLayout to, String label, double lo, double hi, double step, double at, java.util.function.DoubleFunction<String> show, java.util.function.DoubleConsumer set) {
            this.lo = lo; this.hi = hi; this.step = step; this.show = show; this.set = set;
            LinearLayout top = new LinearLayout(MainActivity.this);
            top.setPadding(dp(20), dp(14), dp(20), 0);
            TextView l = text(16, INK);
            l.setText(label);
            l.setTypeface(Typeface.DEFAULT_BOLD);
            top.addView(l, new LinearLayout.LayoutParams(0, -2, 1));
            value = text(16, MAIN);
            top.addView(value);
            to.addView(top);
            LinearLayout r = new LinearLayout(MainActivity.this);
            r.setGravity(Gravity.CENTER_VERTICAL);
            r.setPadding(dp(12), 0, dp(12), 0);
            bar = new SeekBar(MainActivity.this);
            bar.setMax((int) Math.round((hi - lo) / step));
            bar.setContentDescription(label);
            Button less = button("−", false), more = button("+", false);
            less.setContentDescription("إنقاص " + label);
            more.setContentDescription("زيادة " + label);
            less.setOnClickListener(v -> put(get() - step));
            more.setOnClickListener(v -> put(get() + step));
            r.addView(less, new LinearLayout.LayoutParams(dp(52), dp(48)));
            r.addView(bar, new LinearLayout.LayoutParams(0, dp(48), 1));
            r.addView(more, new LinearLayout.LayoutParams(dp(52), dp(48)));
            to.addView(r);
            bar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
                public void onProgressChanged(SeekBar s, int p, boolean user) { apply(); }
                public void onStartTrackingTouch(SeekBar s) { }
                public void onStopTrackingTouch(SeekBar s) { keep(); }
            });
            bar.setProgress((int) Math.round((at - lo) / step));
            value.setText(show.apply(get()));
        }
        double get() { return lo + bar.getProgress() * step; }
        void put(double v) { bar.setProgress((int) Math.round((Math.max(lo, Math.min(hi, v)) - lo) / step)); keep(); }
        void apply() { set.accept(get()); value.setText(show.apply(get())); if (volume != null) times(); }
    }

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        SharedPreferences s = getPreferences(0);
        final Dsp.Params p = PlayService.params;
        p.speed = s.getFloat("speed", 1.5f); p.semitones = s.getFloat("pitch", 0); p.clarity = s.getFloat("clarity", 0); p.volume = s.getFloat("volume", 1);
        getWindow().setStatusBarColor(Color.WHITE);
        getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR);
        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(Color.WHITE);
        scroll.setFitsSystemWindows(true);
        scroll.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
        LinearLayout root = col();
        root.setPadding(0, dp(12), 0, dp(24));
        scroll.addView(root);

        Button pick = button("اختيار ملف صوت أو فيديو", false);
        pick.setOnClickListener(v -> {
            Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*").putExtra(Intent.EXTRA_MIME_TYPES, new String[]{"audio/*", "video/*"});
            try { startActivityForResult(i, PICK); } catch (ActivityNotFoundException e) { toast("لا يوجد مدير ملفات"); }
        });
        root.addView(pick, margin());
        hint = text(16, GREY);
        hint.setPadding(dp(20), dp(12), dp(20), 0);
        hint.setText("اختر تسجيلًا أو محاضرة، وعدّل السرعة والطبقة وأنت تسمع، ثم احفظ النسخة الجديدة. الملف الأصلي ما يتغير.");
        root.addView(hint);

        panel = col();
        name = text(18, INK);
        name.setTypeface(Typeface.DEFAULT_BOLD);
        name.setMaxLines(2);
        name.setEllipsize(TextUtils.TruncateAt.MIDDLE);
        name.setPadding(dp(20), dp(8), dp(20), dp(8));
        panel.addView(name);
        seek = new SeekBar(this);
        seek.setMax(1000);
        seek.setContentDescription("موضع التشغيل");
        seek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            public void onProgressChanged(SeekBar x, int v, boolean user) { if (user && PlayService.player != null) now.setText(time(PlayService.player.durationUs / 1000000 * v / 1000)); }
            public void onStartTrackingTouch(SeekBar x) { dragging = true; }
            public void onStopTrackingTouch(SeekBar x) { dragging = false; if (PlayService.player != null) PlayService.player.seekTo(PlayService.player.durationUs / 1000 * x.getProgress()); }
        });
        panel.addView(seek, new LinearLayout.LayoutParams(-1, dp(40)));
        LinearLayout t = new LinearLayout(this);
        t.setPadding(dp(20), 0, dp(20), 0);
        now = text(14, GREY);
        t.addView(now, new LinearLayout.LayoutParams(0, -2, 1));
        total = text(14, GREY);
        t.addView(total);
        panel.addView(t);
        LinearLayout k = new LinearLayout(this);
        k.setPadding(dp(16), dp(8), dp(16), dp(4));
        Button back = button("رجوع 10 ث", false), fwd = button("تقديم 10 ث", false);
        play = button("تشغيل", true);
        back.setTextSize(14);
        fwd.setTextSize(14);
        back.setOnClickListener(v -> jump(-10));
        fwd.setOnClickListener(v -> jump(10));
        play.setOnClickListener(v -> toggle());
        for (Button x : new Button[]{back, play, fwd}) { LinearLayout.LayoutParams q = new LinearLayout.LayoutParams(0, dp(56), x == play ? 1.3f : 1); q.setMargins(dp(4), 0, dp(4), 0); k.addView(x, q); }
        panel.addView(k);

        speed = new Dial(panel, "السرعة", 0.5, 3, 0.05, p.speed, v -> fmt(v) + "x", v -> p.speed = v);
        LinearLayout c = new LinearLayout(this);
        c.setPadding(dp(12), dp(6), dp(12), 0);
        for (int i = 0; i < chips.length; i++) {
            final double v = PRESETS[i];
            chips[i] = button(fmt(v) + "x", false);
            chips[i].setTextSize(13);
            chips[i].setPadding(0, 0, 0, 0);
            chips[i].setOnClickListener(x -> speed.put(v));
            LinearLayout.LayoutParams q = new LinearLayout.LayoutParams(0, dp(48), 1);
            q.setMargins(dp(3), 0, dp(3), 0);
            c.addView(chips[i], q);
        }
        panel.addView(c);
        pitch = new Dial(panel, "حدة الصوت (الطبقة)", -8, 8, 0.5, p.semitones, v -> v == 0 ? "طبيعي" : (v > 0 ? "أحدّ " : "أغلظ ") + fmt(Math.abs(v)), v -> p.semitones = v);
        clarity = new Dial(panel, "وضوح الكلام", 0, 12, 1, p.clarity, v -> v == 0 ? "طبيعي" : "+" + fmt(v), v -> p.clarity = v);
        volume = new Dial(panel, "رفع الصوت", 1, 4, 0.25, p.volume, v -> Math.round(v * 100) + "%", v -> p.volume = v);
        Button reset = button("رجّع الإعدادات الطبيعية", false);
        reset.setOnClickListener(v -> { speed.put(1); pitch.put(0); clarity.put(0); volume.put(1); });
        panel.addView(reset, margin());
        save = button("حفظ نسخة جديدة", true);
        save.setOnClickListener(v -> save());
        panel.addView(save, margin());
        root.addView(panel);
        setContentView(scroll);
        if (Build.VERSION.SDK_INT >= 33) requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS"}, 2);
        if (b == null) incoming(getIntent());
        refresh();
    }
    @Override protected void onNewIntent(Intent i) { super.onNewIntent(i); incoming(i); }
    @Override protected void onResume() { super.onResume(); ui.removeCallbacks(tick); ui.post(tick); }
    @Override protected void onPause() { super.onPause(); ui.removeCallbacks(tick); keep(); }

    private void incoming(Intent i) {
        Uri u = Intent.ACTION_SEND.equals(i.getAction()) ? (Uri) i.getParcelableExtra(Intent.EXTRA_STREAM) : Intent.ACTION_VIEW.equals(i.getAction()) ? i.getData() : null;
        if (u != null) open(u);
    }
    @Override protected void onActivityResult(int rq, int rs, Intent d) { if (rq == PICK && rs == RESULT_OK && d != null && d.getData() != null) open(d.getData()); }
    private void open(Uri u) {
        if (!"content".equals(u.getScheme())) { toast("افتح الملف من زر الاختيار"); return; }
        if (PlayService.saving()) { toast("انتظر حتى ينتهي الحفظ"); return; }
        String n = "ملف صوت";
        try (Cursor c = getContentResolver().query(u, new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null)) { if (c != null && c.moveToFirst() && c.getString(0) != null) n = c.getString(0); }
        catch (RuntimeException ignored) { }
        PlayService.open(this, u, n);
        refresh();
    }
    private void refresh() {
        boolean on = PlayService.player != null;
        panel.setVisibility(on ? View.VISIBLE : View.GONE);
        hint.setVisibility(on ? View.GONE : View.VISIBLE);
        name.setText(PlayService.title);
        times();
    }
    private void toggle() {
        Player p = PlayService.player;
        if (p == null) return;
        if (!p.isAlive()) { PlayService.open(this, PlayService.uri, PlayService.title); p = PlayService.player; }
        p.play(!p.playing());
        if (p.playing()) PlayService.wake(this);
        tick.run();
    }
    private void jump(int s) { Player p = PlayService.player; if (p != null) p.seekTo(p.atUs + s * 1000000L); }

    private Saver told;
    private void save() {
        if (PlayService.saving()) { PlayService.saver.cancel = true; return; }
        if (PlayService.uri == null) return;
        String n = PlayService.title;
        int dot = n.lastIndexOf('.');
        if (dot > 0) n = n.substring(0, dot);
        PlayService.saver = new Saver(getApplicationContext(), PlayService.uri, PlayService.params, n.replaceAll("[\\\\/:*?\"<>|]", " ") + " - " + fmt(speed.get()) + "x");
        told = null;
        PlayService.saver.start();
        PlayService.wake(this);
        tick.run();
    }
    private final Runnable tick = new Runnable() { public void run() {
        ui.removeCallbacks(this);
        ui.postDelayed(this, 300);
        Player p = PlayService.player;
        if (p != null) {
            say(play, p.playing() ? "إيقاف مؤقت" : "تشغيل");
            if (!dragging && p.durationUs > 0) { seek.setProgress((int) (p.atUs * 1000 / p.durationUs)); say(now, time(p.atUs / 1000000)); }
            times();
            if (p.error != null) { String e = p.error; p.error = null; new AlertDialog.Builder(MainActivity.this).setMessage("تعذّر فتح الملف.\n" + e).setPositiveButton("تم", null).show(); }
        }
        Saver s = PlayService.saver;
        say(save, PlayService.saving() ? "جاري الحفظ " + s.percent + "%  (اضغط للإلغاء)" : "حفظ نسخة جديدة");
        if (s != null && s.finished && told != s) {
            told = s;
            PlayService.saver = null;
            AlertDialog.Builder d = new AlertDialog.Builder(MainActivity.this).setPositiveButton("تم", null);
            if (s.error != null) d.setTitle(s.cancel ? s.error : "لم يُحفظ الملف").setMessage(s.cancel ? null : s.error);
            else d.setTitle("تم الحفظ").setMessage("الملف في مجلد Music ثم «" + Saver.FOLDER + "».").setNegativeButton("مشاركة", (x, w) ->
                startActivity(Intent.createChooser(new Intent(Intent.ACTION_SEND).setType("audio/mp4").putExtra(Intent.EXTRA_STREAM, s.result).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), null)));
            d.show();
        }
    } };
    private void times() {
        Player p = PlayService.player;
        if (p != null && p.durationUs > 0) say(total, time(p.durationUs / 1000000) + "  ←  " + time((long) (p.durationUs / 1000000 / speed.get())));
        for (int i = 0; i < chips.length; i++) {
            Boolean on = Math.abs(speed.get() - PRESETS[i]) < 0.01;
            if (!on.equals(chips[i].getTag())) { chips[i].setTag(on); paint(chips[i], on); }
        }
    }
    private void keep() {
        Dsp.Params p = PlayService.params;
        getPreferences(0).edit().putFloat("speed", (float) p.speed).putFloat("pitch", (float) p.semitones).putFloat("clarity", (float) p.clarity).putFloat("volume", (float) p.volume).apply();
    }

    // ---------- helpers ----------
    /** Redraws only what changed, so an idle screen costs no battery. */
    private static void say(TextView v, String s) { if (!s.contentEquals(v.getText())) v.setText(s); }
    private static String fmt(double v) { String s = String.format(Locale.US, "%.2f", v); return s.replaceAll("0+$", "").replaceAll("\\.$", ""); }
    private static String time(long s) { return s >= 3600 ? String.format(Locale.US, "%d:%02d:%02d", s / 3600, s / 60 % 60, s % 60) : String.format(Locale.US, "%d:%02d", s / 60, s % 60); }
    private int dp(int v) { return Math.round(v * getResources().getDisplayMetrics().density); }
    private void toast(String s) { Toast.makeText(this, s, Toast.LENGTH_LONG).show(); }
    private LinearLayout col() { LinearLayout l = new LinearLayout(this); l.setOrientation(LinearLayout.VERTICAL); return l; }
    private TextView text(int sp, int c) { TextView t = new TextView(this); t.setTextSize(sp); t.setTextColor(c); return t; }
    private Button button(String s, boolean on) {
        Button b = new Button(this);
        b.setText(s);
        b.setAllCaps(false);
        b.setTextSize(16);
        b.setMinWidth(0);
        b.setMinimumWidth(0);
        b.setMinHeight(dp(48));
        paint(b, on);
        return b;
    }
    private void paint(Button b, boolean on) {
        GradientDrawable g = new GradientDrawable();
        g.setCornerRadius(dp(12));
        g.setColor(on ? MAIN : PALE);
        b.setBackground(g);
        b.setTextColor(on ? Color.WHITE : MAIN);
    }
    private LinearLayout.LayoutParams margin() { LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1, -2); p.setMargins(dp(20), dp(8), dp(20), dp(4)); return p; }
}
