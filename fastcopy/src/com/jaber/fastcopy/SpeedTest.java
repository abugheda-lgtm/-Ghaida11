package com.jaber.fastcopy;

import java.io.*;
import java.nio.ByteBuffer;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;

/** Writes temporary data and waits until the drive has really stored it. */
final class SpeedTest {
    private static final int MB = 1 << 20;
    double big, small; // bytes per second

    void run(Node root) throws Exception {
        final Node dir = root.mkdir("fastcopy-test-" + System.currentTimeMillis());
        final List<Node> made = Collections.synchronizedList(new ArrayList<Node>());
        try {
            final byte[] noise = new byte[8 * MB];
            new Random(7).nextBytes(noise);
            Node f = dir.createFile("big.bin");
            made.add(f);
            long t = System.nanoTime(), n = 0;
            try (FileOutputStream o = f.openWrite()) {
                ByteBuffer b = ByteBuffer.allocateDirect(8 * MB);
                b.put(noise);
                while (n < 256L * MB && System.nanoTime() - t < 12e9) {
                    for (int i = 0; i < 4; i++) { b.clear(); while (b.hasRemaining()) n += o.getChannel().write(b); }
                    o.getFD().sync();
                }
            }
            big = n / ((System.nanoTime() - t) / 1e9);

            final AtomicLong sum = new AtomicLong();
            final long t2 = System.nanoTime();
            ExecutorService ex = Executors.newFixedThreadPool(4);
            List<Future<Void>> all = new ArrayList<>();
            final AtomicInteger id = new AtomicInteger();
            for (int w = 0; w < 4; w++) all.add(ex.submit(new Callable<Void>() { public Void call() throws Exception {
                int i;
                while ((i = id.getAndIncrement()) < 40 && System.nanoTime() - t2 < 12e9) {
                    Node x = dir.createFile("p" + i + ".bin");
                    made.add(x);
                    try (FileOutputStream o = x.openWrite()) { o.write(noise, 0, 3 * MB); o.getFD().sync(); }
                    sum.addAndGet(3 * MB);
                }
                return null;
            } }));
            ex.shutdown();
            try { for (Future<Void> x : all) x.get(); } finally { ex.awaitTermination(60, TimeUnit.SECONDS); }
            small = sum.get() / ((System.nanoTime() - t2) / 1e9);
        } finally {
            for (Node x : made) try { x.delete(); } catch (Exception ignored) { }
            dir.delete();
        }
    }
}
