package com.jaber.fastcopy;

import java.io.*;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;

/**
 * Copy engine. Ordinary files go through several workers at once, and the number of workers
 * follows what the drive really handles best. Very big files go one at a time,
 * reading and writing simultaneously with large buffers.
 */
final class Engine {
    static final int SKIP = 0, REPLACE = 1, KEEP_BOTH = 2;
    static final long BIG = 64L << 20, TEMP = 4L << 20;
    private static final int WORKERS = 8, SMALL_BUF = 1 << 20, BIG_BUF = 8 << 20, BIG_COUNT = 4;
    private static final String TMP = ".fcpart";

    interface Listener { void copied(Node dst); }

    final AtomicLong doneBytes = new AtomicLong(), written = new AtomicLong();
    final AtomicInteger doneFiles = new AtomicInteger(), copied = new AtomicInteger(),
        skipped = new AtomicInteger(), failed = new AtomicInteger();
    volatile long totalBytes;
    volatile int totalFiles;
    volatile int limit = 4;
    volatile long started, ended;
    volatile String current = "";
    volatile boolean scanning = true, syncing, cancelled;
    volatile String fatal;
    final List<String> errors = Collections.synchronizedList(new ArrayList<String>());

    private final List<Node> sources;
    private final Node dest;
    private final int mode;
    private final Listener listener;
    private final AtomicInteger failStreak = new AtomicInteger();
    private final List<Task> small = new ArrayList<>(), big = new ArrayList<>();
    private final ThreadLocal<ByteBuffer> buf = new ThreadLocal<ByteBuffer>() {
        @Override protected ByteBuffer initialValue() { return ByteBuffer.allocateDirect(SMALL_BUF); }
    };

    Engine(List<Node> sources, Node dest, int mode, Listener l) {
        this.sources = sources; this.dest = dest; this.mode = mode; this.listener = l;
    }

    private static final class Task {
        final Node src; final DestDir dir;
        Task(Node s, DestDir d) { src = s; dir = d; }
    }
    private static final class Claim { String name; Node replace; boolean skip; }

    /** A destination folder, created and listed only when first needed. */
    private final class DestDir {
        final DestDir parent; final String want;
        Node node;
        Map<String, Node> kids;
        DestDir(DestDir p, String w, Node n) { parent = p; want = w; node = n; }

        synchronized Node get() throws IOException {
            if (kids != null) return node;
            boolean fresh = false;
            if (node == null) {
                Node[] made = parent.child(want);
                node = made[0];
                fresh = made[1] == null;
            }
            Map<String, Node> m = new HashMap<>();
            if (!fresh) for (Node n : node.list()) m.put(key(n.name()), n);
            kids = m;
            return node;
        }
        /** {folder, folder-if-it-already-existed}. */
        synchronized Node[] child(String raw) throws IOException {
            Node me = get();
            String n = me.clean(raw);
            Node ex = kids.get(key(n));
            if (ex != null && ex.isDir()) return new Node[]{ex, ex};
            if (kids.containsKey(key(n))) n = unique(n);
            Node d = me.mkdir(n);
            kids.put(key(n), d);
            return new Node[]{d, null};
        }
        synchronized Claim claim(Node src) throws IOException {
            Node me = get();
            Claim c = new Claim();
            c.name = me.clean(src.name());
            Node ex = kids.get(key(c.name));
            if (kids.containsKey(key(c.name))) {
                boolean file = ex != null && !ex.isDir();
                if (mode == SKIP && file && ex.size() == src.size()) { c.skip = true; return c; }
                if (mode == REPLACE && file) c.replace = ex;
                else c.name = unique(c.name);
            }
            kids.put(key(c.name), null);
            return c;
        }
        synchronized void release(Claim c) {
            if (c.replace != null) kids.put(key(c.name), c.replace); else kids.remove(key(c.name));
        }
        synchronized void dropStale(String tmp) throws IOException {
            Node s = kids.remove(key(tmp));
            if (s != null && !s.isDir()) s.delete();
        }
        private String unique(String n) {
            int dot = n.lastIndexOf('.');
            String a = dot > 0 ? n.substring(0, dot) : n, b = dot > 0 ? n.substring(dot) : "";
            for (int i = 1; ; i++) {
                String t = a + " (" + i + ")" + b;
                if (!kids.containsKey(key(t))) return t;
            }
        }
    }
    private static String key(String n) { return n.toLowerCase(Locale.ROOT); }

    void cancel() { cancelled = true; }
    private boolean stop() { return cancelled || fatal != null; }

    void run() {
        started = System.nanoTime();
        try {
            DestDir root = new DestDir(null, null, dest);
            root.get();
            for (Node s : sources) scan(s, root);
            scanning = false;
            runSmall();
            if (!small.isEmpty() || !big.isEmpty()) {
                ByteBuffer[] bufs = null;
                for (Task t : big) {
                    if (stop()) break;
                    if (bufs == null) {
                        bufs = new ByteBuffer[BIG_COUNT];
                        for (int i = 0; i < BIG_COUNT; i++) bufs[i] = ByteBuffer.allocateDirect(BIG_BUF);
                    }
                    one(t, bufs);
                }
            }
        } catch (Exception e) {
            if (fatal == null) fatal = msg(e);
        } finally {
            scanning = false;
        }
        syncing = true;
        try { new ProcessBuilder("sync").start().waitFor(); } catch (Exception ignored) { }
        // a drive that was pulled out loses data silently, so make sure it is still there
        if (!stop()) try { dest.list(); } catch (Exception e) { fatal = "انقطع الاتصال بالذاكرة قبل تثبيت البيانات، أعد النسخ"; }
        ended = System.nanoTime();
        syncing = false;
    }

    private void scan(Node s, DestDir into) {
        if (stop()) return;
        current = s.name();
        if (!s.isDir()) {
            (s.size() >= BIG ? big : small).add(new Task(s, into));
            totalFiles++;
            totalBytes += s.size();
            return;
        }
        try {
            DestDir d = new DestDir(into, s.name(), null);
            List<Node> kids = s.list();
            if (kids.isEmpty()) d.get();
            for (Node k : kids) scan(k, d);
        } catch (Exception e) {
            fail(s.name(), e);
        }
    }

    /** Finds the number of parallel files that gives the best speed on this drive. */
    static final class Tuner {
        private static final int[] STEPS = {1, 2, 3, 4, 6, 8};
        private int at = 3, dir = 1;
        private double last = -1;
        int now() { return STEPS[at]; }
        int next(double rate) {
            if (last >= 0 && rate < last * 0.95) dir = -dir;
            last = rate;
            if (at + dir < 0 || at + dir >= STEPS.length) dir = -dir;
            at += dir;
            return now();
        }
    }

    private void runSmall() throws InterruptedException {
        if (small.isEmpty()) return;
        limit = new Tuner().now();
        ExecutorService ex = Executors.newFixedThreadPool(WORKERS);
        final AtomicInteger next = new AtomicInteger();
        for (int i = 0; i < WORKERS; i++) { final int me = i; ex.execute(new Runnable() {
            public void run() {
                int n;
                while (!stop() && next.get() < small.size()) {
                    if (me >= limit) {
                        try { Thread.sleep(20); } catch (InterruptedException e) { return; }
                        continue;
                    }
                    if ((n = next.getAndIncrement()) < small.size()) one(small.get(n), null);
                }
            }
        }); }
        ex.shutdown();
        Tuner tuner = new Tuner();
        long b0 = doneBytes.get(), t0 = System.nanoTime();
        int f0 = doneFiles.get();
        while (!ex.awaitTermination(3, TimeUnit.SECONDS)) {
            long b = doneBytes.get(), t = System.nanoTime();
            int f = doneFiles.get();
            // creating a file costs about as much as writing 256 KB
            limit = tuner.next(((b - b0) + (f - f0) * 262144.0) / (t - t0));
            b0 = b; t0 = t; f0 = f;
        }
    }

    private void one(Task t, ByteBuffer[] bufs) {
        Node src = t.src, out = null;
        Claim c = null;
        long[] n = {0};
        boolean ok = false;
        current = src.name();
        try {
            c = t.dir.claim(src);
            if (c.skip) {
                skipped.incrementAndGet();
            } else {
                boolean tmp = src.size() >= TEMP || c.replace != null;
                if (tmp) t.dir.dropStale(c.name + TMP);
                out = t.dir.get().createFile(tmp ? c.name + TMP : c.name);
                try (FileInputStream in = src.openRead(); FileOutputStream os = out.openWrite()) {
                    FileChannel a = in.getChannel(), b = os.getChannel();
                    long expect = a.size();
                    if (bufs == null) copySmall(a, b, n); else copyBig(a, b, bufs, n);
                    if (cancelled) throw new InterruptedIOException("أُلغي");
                    if (n[0] != expect) throw new IOException("لم يُنسخ الملف كاملًا");
                    if (bufs != null) b.force(false);
                }
                Node done = out;
                if (c.replace != null) {
                    c.replace.delete();
                    c.replace = null;
                    out = null; // the old file is gone: never delete the new one from here on
                }
                if (tmp) done = done.rename(c.name);
                out = null;
                done.setTime(src.time());
                copied.incrementAndGet();
                listener.copied(done);
            }
            ok = true;
            failStreak.set(0);
        } catch (Exception e) {
            if (out != null) try { out.delete(); } catch (Exception ignored) { }
            if (c != null) t.dir.release(c);
            if (!cancelled) {
                String extra = src.size() >= (4L << 30) - 1 ? " (إذا كان الفلاش FAT32 فهو لا يقبل ملفًا أكبر من 4 جيجا)" : "";
                fail(src.name() + extra, e);
                if (noSpace(String.valueOf(e.getMessage()))) fatal = "المساحة امتلأت";
                else if (failStreak.incrementAndGet() >= 25) fatal = "توقف النسخ لتكرار الأخطاء، تأكد من توصيل الذاكرة";
            }
        }
        if (ok || !cancelled) {
            doneBytes.addAndGet(src.size() - n[0]);
            doneFiles.incrementAndGet();
        }
    }

    private void copySmall(FileChannel a, FileChannel b, long[] n) throws IOException {
        ByteBuffer x = buf.get();
        for (;;) {
            if (cancelled) return;
            x.clear();
            if (a.read(x) < 0) return;
            x.flip();
            write(b, x, n);
        }
    }
    private void write(FileChannel b, ByteBuffer x, long[] n) throws IOException {
        while (x.hasRemaining()) {
            int w = b.write(x);
            n[0] += w;
            written.addAndGet(w);
            doneBytes.addAndGet(w);
        }
    }

    /** One thread reads ahead while this one writes. */
    private void copyBig(final FileChannel a, FileChannel b, ByteBuffer[] bufs, long[] n) throws IOException {
        final BlockingQueue<ByteBuffer> free = new ArrayBlockingQueue<>(BIG_COUNT),
            full = new ArrayBlockingQueue<>(BIG_COUNT + 1);
        final ByteBuffer end = ByteBuffer.allocate(0);
        final AtomicReference<IOException> err = new AtomicReference<>();
        free.addAll(Arrays.asList(bufs));
        Thread r = new Thread("reader") {
            @Override public void run() {
                try {
                    for (;;) {
                        ByteBuffer x = free.take();
                        x.clear();
                        int k = 0;
                        while (x.hasRemaining() && (k = a.read(x)) >= 0) { }
                        x.flip();
                        if (x.hasRemaining()) full.put(x);
                        if (k < 0) break;
                    }
                } catch (IOException e) {
                    err.set(e);
                } catch (InterruptedException e) {
                    return;
                }
                full.offer(end);
            }
        };
        r.start();
        try {
            while (!cancelled) {
                ByteBuffer x = full.take();
                if (x == end) break;
                write(b, x, n);
                free.put(x);
            }
        } catch (InterruptedException e) {
            throw new InterruptedIOException("أُلغي");
        } finally {
            r.interrupt();
            boolean again = false;
            while (r.isAlive()) try { r.join(); } catch (InterruptedException e) { again = true; }
            if (again) Thread.currentThread().interrupt();
        }
        if (err.get() != null && !cancelled) throw err.get();
    }

    private void fail(String what, Exception e) {
        failed.incrementAndGet();
        if (errors.size() < 200) errors.add(what + ": " + msg(e));
    }
    private static boolean noSpace(String m) { return m.contains("ENOSPC") || m.contains("No space left"); }
    private static String msg(Exception e) {
        String m = e.getMessage();
        if (m == null) return e.getClass().getSimpleName();
        if (noSpace(m)) return "لا توجد مساحة كافية";
        if (m.contains("EFBIG") || m.contains("File too large")) return "الملف أكبر من المسموح في نظام ملفات الذاكرة";
        if (m.contains("EIO") || m.contains("ENODEV") || m.contains("Input/output error") || m.contains("No such device")) return "انقطع الاتصال بالذاكرة";
        return m;
    }
}
